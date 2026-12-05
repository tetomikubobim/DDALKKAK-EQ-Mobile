package com.ddalkkak.eq.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.ParcelFileDescriptor
import com.ddalkkak.eq.shell.IShellCapture
import android.util.Log
import com.ddalkkak.eq.dsp.Convolver
import com.ddalkkak.eq.dsp.SpatialIir
import com.ddalkkak.eq.dsp.SpatialModel
import kotlin.math.sqrt

/**
 * 컨볼루션 모드: 다른 앱의 재생 소리를 가져와서 → IR 컨볼루션 → 우리 트랙으로 다시 재생.
 * 소리는 Shizuku 셸 권한 도우미(ShellCaptureService)가 원래 출력 대신 자기 녹음으로 돌려서 파이프로 넘겨 줌
 * (48 kHz 스테레오 16비트). 캡처 동의가 필요 없고 캡처를 막은 앱(스포티파이 등)도 잡힘.
 * 원래 소리는 출력으로 안 나가서 음소거도 필요 없음.
 * - 제외한 앱·우리 앱은 도우미가 안 가져감 → 원래대로 들림
 * - HRTF 크로스피드(IIR, 좌우 섞기)·리버브(FIR)는 컨볼루션 앞에서: 입력 → 크로스피드 (+ 리버브) → IR(PEQ·좌우·프리앰프) → 리미터 → 재생
 * - 크로스피드가 더하는 만큼 프리앰프를 미리 내리지 않고, 넘칠 때만 리미터(2ms 미리 보기, -1 dBFS)가 줄임
 */
class ConvEngine(private val ctx: Context, private val shell: IShellCapture) {
    /** 도우미 파이프 (16비트 → float) */
    private class PipeInput(val shell: IShellCapture, val pfd: ParcelFileDescriptor) {
        private val inp = java.io.FileInputStream(pfd.fileDescriptor)
        private var bytes = ByteArray(0)
        /** len 개(좌우 섞인 샘플)를 다 채우거나, 끝나면 -1 */
        fun read(buf: FloatArray, len: Int): Int {
            if (bytes.size != len * 2) bytes = ByteArray(len * 2)
            var got = 0
            while (got < bytes.size) {
                val r = try { inp.read(bytes, got, bytes.size - got) } catch (e: java.io.IOException) { -1 }
                if (r <= 0) return -1
                got += r
            }
            for (i in 0 until len) buf[i] = ((bytes[2 * i].toInt() and 0xff) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768f
            return len
        }
        // 도우미가 쓰는 쪽을 닫으면 read 가 끝남
        fun interrupt() { runCatching { shell.stop() } }
        fun close() { runCatching { inp.close() }; runCatching { pfd.close() } }
    }

    /** 입력이 저절로 끝나면 (도우미가 죽음 등) — 서비스가 일반 EQ 로 돌아감 */
    @Volatile var onEnded: (() -> Unit)? = null

    private val fs = 48000
    private val block = 512
    @Volatile private var conv: Convolver? = null
    @Volatile private var running = false
    private var thread: Thread? = null
    private var input: PipeInput? = null
    private var track: AudioTrack? = null
    /** 최근 입력 크기 (RMS, 진단: 계속 0 이면 들어오는 소리가 없음) */
    @Volatile var inputRms = 0f
        private set

    val outputSession: Int get() = track?.audioSessionId ?: 0


    /** IR 을 바꾸면 예전 것에서 새 것으로 0.3초 동안 크로스페이드 (프리앰프가 바뀌어도 툭 튀지 않게) */
    fun setIr(irs: List<FloatArray>) { conv = Convolver(irs, block) }
    // 오디오 스레드만
    private var convCur: Convolver? = null
    private var convOld: Convolver? = null
    private var irMix = 1f
    private val irStep = 1f / (0.3f * fs)
    private val outOld = FloatArray(block * 2)

    /** 처음 소리가 들어오면 한 번 (서비스가 재생 앱 세션의 EQ 효과를 뗌 — 두 번 걸리지 않게) */
    @Volatile var onFirstSignal: (() -> Unit)? = null
    private var gotSignal = false
    private var outGain = 0f
    // 원래 소리는 경로가 바뀌는 순간 바로 사라지니 딸깍만 없게 짧게
    private val outStep = 1f / (0.02f * fs)
    private var startedExcl: Set<Int>? = null

    // ----- 크로스피드 · 리버브: 다른 스레드가 정하고(want), 오디오 스레드가 부드럽게 따라감 (끊김·딸깍 없이) -----
    @Volatile private var spWant: SpatialIir? = null
    @Volatile private var spOn = false
    @Volatile private var rvWant: com.ddalkkak.eq.dsp.Reverb? = null
    private var reverbKey: Any? = null
    // 오디오 스레드만
    private var spCur: SpatialIir? = null
    private var spOld: SpatialIir? = null      // 머리 크기를 바꾸기 전 모델 (줄이면서 끝냄)
    private var spX = 1f                       // 0 = spOld, 1 = spCur
    private val wetOld = FloatArray(block * 2)
    private val limiter = com.ddalkkak.eq.dsp.Limiter(fs)
    private var mix = 0f                     // 0 = 원래(크로스피드 전), 1 = 크로스피드
    private var rvCur: com.ddalkkak.eq.dsp.Reverb? = null
    private var rvGain = 0f
    private var rvOld: com.ddalkkak.eq.dsp.Reverb? = null     // 바뀌기 전 리버브 (줄이면서 끝냄)
    private var rvOldGain = 0f
    private val fadeStep = 1f / (0.08f * fs)                  // 80ms
    private val dry = FloatArray(block * 2)
    private val wet = FloatArray(block * 2)

    /**
     * 크로스피드 켜기 (null = 끔, 부드럽게 줄임). 같은 모델이면 상태를 유지.
     * reverb: (fromL, fromR) FIR — key 가 같으면 그대로, 다르면 새 것으로 크로스페이드 (양 바꿀 때)
     */
    fun setSpatial(m: SpatialModel?, reverbIrs: Pair<List<FloatArray>, List<FloatArray>>? = null, key: Any? = null) {
        if (m == null) { spOn = false; return }
        if (spWant?.model != m) spWant = SpatialIir(m, fs)
        if (reverbIrs == null) { rvWant = null; reverbKey = null }
        else if (rvWant == null || key != reverbKey) { rvWant = com.ddalkkak.eq.dsp.Reverb(reverbIrs.first, reverbIrs.second, block); reverbKey = key }
        spOn = true
    }

    /** 크로스피드(+리버브)를 inb 에 제자리로 */
    private fun spatialBlock(inb: FloatArray) {
        val want = spWant
        if (want !== spCur) {
            // 모델이 바뀜 (머리 크기): 소리가 나는 중이면 예전 모델에서 80ms 동안 넘어감 (필터 상태가 달라 툭 튀지 않게)
            spOld = if (spCur != null && mix > 0f) spCur else null
            spX = if (spOld != null) 0f else 1f
            spCur = want
        }
        val sp = spCur ?: return
        val rw = rvWant
        if (rw !== rvCur) {
            if (rvCur != null && rvGain > 0f) { rvOld = rvCur; rvOldGain = rvGain }
            rvCur = rw; rvGain = 0f
            rw?.reset()
        }
        val tgt = if (spOn) 1f else 0f
        if (mix <= 0f && tgt <= 0f) return
        if (mix <= 0f) { rvCur?.reset(); rvGain = 0f; rvOld = null; spOld = null; spX = 1f }   // 다시 켤 때 예전 꼬리 없이
        inb.copyInto(dry)
        sp.process(dry, wet)
        spOld?.let { o ->
            o.process(dry, wetOld)
            for (i in 0 until block) {
                spX = minOf(1f, spX + fadeStep)
                for (k in 2 * i..2 * i + 1) wet[k] = wetOld[k] + (wet[k] - wetOld[k]) * spX
            }
            if (spX >= 1f) spOld = null
        }
        rvCur?.let { r ->
            val y = r.process(dry)
            for (i in 0 until block) {
                if (rvGain < 1f) rvGain = minOf(1f, rvGain + fadeStep)
                wet[2 * i] += y[2 * i] * rvGain; wet[2 * i + 1] += y[2 * i + 1] * rvGain
            }
        }
        rvOld?.let { r ->
            val y = r.process(dry)
            for (i in 0 until block) {
                rvOldGain = maxOf(0f, rvOldGain - fadeStep)
                wet[2 * i] += y[2 * i] * rvOldGain; wet[2 * i + 1] += y[2 * i + 1] * rvOldGain
            }
            if (rvOldGain <= 0f) rvOld = null
        }
        for (i in 0 until block) {
            mix = if (tgt > mix) minOf(tgt, mix + fadeStep) else maxOf(tgt, mix - fadeStep)
            for (c in 0..1) { val k = 2 * i + c; inb[k] = dry[k] + (wet[k] - dry[k]) * mix }
        }
    }

    fun start(excludedUids: Collection<Int>) {
        // 이미 같은 조건으로 돌고 있으면 다시 열지 않음 (다시 열면 소리가 잠깐 끊김)
        if (running && startedExcl == excludedUids.toSet()) return
        stop()
        startedExcl = excludedUids.toSet()
        val uids = (excludedUids + android.os.Process.myUid()).toIntArray()
        val inp = PipeInput(shell, shell.start(uids) ?: error("도우미가 파이프를 안 줌"))
        val trk = AudioTrack.Builder()
            // 우리 출력은 도우미가 다시 가져가지 않게 (자기 uid 제외)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT), block * 8 * 3))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        AppState.ownSessions += trk.audioSessionId
        input = inp; track = trk
        running = true
        trk.play()
        thread = Thread({
            loop(inp, trk)
            if (running) { Log.w("ConvEngine", "입력이 끊김"); onEnded?.invoke() }
        }, "conv").apply { priority = Thread.MAX_PRIORITY; start() }
        Log.i("ConvEngine", "시작 (제외 uid ${excludedUids.size}개)")
    }

    private fun loop(inp: PipeInput, trk: AudioTrack) {
        val inb = FloatArray(block * 2)
        val outb = FloatArray(block * 2)
        var acc = 0.0; var cnt = 0
        while (running) {
            if (inp.read(inb, inb.size) < inb.size || !running) break
            var blk = 0.0
            for (v in inb) blk += v * v
            acc += blk
            cnt += inb.size
            if (!gotSignal && blk / inb.size > 1e-9) { gotSignal = true; onFirstSignal?.invoke() }
            if (cnt >= fs) {
                inputRms = sqrt(acc / cnt).toFloat(); acc = 0.0; cnt = 0
                Log.d("ConvEngine", "입력 RMS %.5f".format(inputRms))
            }
            spatialBlock(inb)
            val c = conv
            if (c !== convCur) { convOld = convCur; convCur = c; irMix = if (convOld == null) 1f else 0f }
            if (c == null) inb.copyInto(outb) else c.process(inb, outb)
            convOld?.let { o ->
                o.process(inb, outOld)
                for (i in 0 until block) {
                    irMix = minOf(1f, irMix + irStep)
                    for (k in 2 * i..2 * i + 1) outb[k] = outOld[k] + (outb[k] - outOld[k]) * irMix
                }
                if (irMix >= 1f) convOld = null
            }
            // 시작: 첫 소리가 들어오면 짧게 키움 (딸깍 없게)
            if (outGain < 1f) for (i in 0 until block) {
                if (gotSignal) outGain = minOf(1f, outGain + outStep)
                outb[2 * i] *= outGain; outb[2 * i + 1] *= outGain
            }
            limiter.process(outb, block)                                       // 크로스피드 등으로 넘칠 때만 줄임
            for (i in outb.indices) outb[i] = outb[i].coerceIn(-1f, 1f)
            trk.write(outb, 0, outb.size, AudioTrack.WRITE_BLOCKING)
        }
    }

    fun stop() {
        running = false
        input?.interrupt()
        thread?.join(500)
        thread = null
        input?.close()
        track?.let { AppState.ownSessions -= it.audioSessionId; runCatching { it.stop(); it.release() } }
        input = null; track = null
        startedExcl = null
    }
}
