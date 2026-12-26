package com.ddalkkak.eq.engine

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.util.Log
import com.ddalkkak.eq.dsp.Convolver
import com.ddalkkak.eq.dsp.SpatialIir
import com.ddalkkak.eq.dsp.SpatialModel
import kotlin.math.sqrt

/**
 * 컨볼루션 모드: 다른 앱의 재생 소리를 캡처(AudioPlaybackCapture) → IR 컨볼루션 → 우리 트랙으로 다시 재생.
 * 원래 소리는 서비스가 그 앱 세션에 '음소거' 효과(DynamicsProcessing 입력 게인 -100 dB)를 붙여서 끔.
 * 캡처는 효과 '전' 소리라 음소거와 상관없이 원음이 들어옴.
 * - 캡처를 막아 둔 앱(allowAudioPlaybackCapture=false)은 캡처가 안 되므로 '재생 앱별 EQ'에서 제외해야 소리가 남
 * - 제외한 앱은 캡처에서도 빼서(excludeUid) 원래대로 들림
 * - DSP 는 컨볼루션 앞에서 (PC 와 같은 차례): 캡처 → Vital DSP → 딥 베이스 → 딸깍 진공관 → 디에서 → HRTF 크로스피드(IIR, 좌우 섞기) (+ 리버브 FIR) → IR(PEQ·좌우·프리앰프) → 리미터 → 재생
 * - 크로스피드가 더할 수 있는 만큼(headroom) 프리앰프를 미리 내림 (EqService) → 음량이 바뀌지 않음.
 *   리미터는 혹시 0 dBFS 를 넘칠 때를 위한 안전장치일 뿐 (보통은 걸리지 않음, 설정의 '클리핑 방지 리미터'로 끔)
 * - projection 이 없으면 직접 캡처(PrivAudio): 원래 소리는 스피커로 안 나가고, 캡처를 막는 앱도 들어옴
 */
class ConvEngine(private val ctx: Context, private val projection: MediaProjection?) {
    val direct: Boolean get() = projection == null
    private var route: PrivAudio.Route? = null
    private val fs = 48000
    private val block = 512
    @Volatile private var conv: Convolver? = null
    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    /** 최근 입력 크기 (RMS, 진단: 계속 0 이면 캡처가 안 되는 앱) */
    @Volatile var inputRms = 0f
        private set

    val outputSession: Int get() = track?.audioSessionId ?: 0


    /** IR 을 바꾸면 예전 것에서 새 것으로 0.3초 동안 크로스페이드 (프리앰프가 바뀌어도 툭 튀지 않게) */
    fun setIr(irs: List<FloatArray>) { conv = Convolver(irs, block); holdUntil = 0 }

    /** 출력 기기가 바뀌어 프로필이 바뀔 때: 새 IR 이 올 때까지 소리를 줄여 둠 (예전 프로필의 큰 소리가 새 기기로 나가지 않게). 안 오면 1.5초 뒤 저절로 풀림 */
    fun hold() { holdUntil = android.os.SystemClock.elapsedRealtime() + 1500 }
    fun release() { holdUntil = 0 }
    @Volatile private var holdUntil = 0L
    // 오디오 스레드만
    private var convCur: Convolver? = null
    private var convOld: Convolver? = null
    private var irMix = 1f
    private val irStep = 1f / (0.3f * fs)
    private val outOld = FloatArray(block * 2)

    /** 처음 소리가 캡처되면 한 번 (서비스가 원래 소리를 천천히 줄이고, 여기선 같은 시간 동안 천천히 키움) */
    @Volatile var onFirstSignal: (() -> Unit)? = null
    /** 멈추라고 하지 않았는데 캡처·재생이 끊김 (이유). 오디오 스레드에서 한 번 부름 */
    @Volatile var onLost: ((String) -> Unit)? = null
    @Volatile private var runId: Any? = null
    private var gotSignal = false
    private var outGain = 0f
    private val outStep = 1f / (0.3f * fs)
    private val holdStep = 1f / (0.01f * fs)
    private var startedExcl: Set<Int>? = null

    // ----- 크로스피드 · 리버브: 다른 스레드가 정하고(want), 오디오 스레드가 부드럽게 따라감 (끊김·딸깍 없이) -----
    @Volatile private var spWant: SpatialIir? = null
    @Volatile private var spOn = false
    @Volatile private var rvWant: com.ddalkkak.eq.dsp.Reverb? = null
    private var reverbKey: Any? = null
    // 오디오 스레드만
    private var spCur: SpatialIir? = null
    private val limiter = com.ddalkkak.eq.dsp.Limiter(fs, ceiling = 1f)      // 0 dBFS 를 넘는 순간만 (그 아래는 건드리지 않음)
    var limiterOn: Boolean by limiter::enabled
    private var mix = 0f                     // 0 = 원래(크로스피드 전), 1 = 크로스피드
    private var rvCur: com.ddalkkak.eq.dsp.Reverb? = null
    private var rvGain = 0f
    private var rvOld: com.ddalkkak.eq.dsp.Reverb? = null     // 바뀌기 전 리버브 (줄이면서 끝냄)
    private var rvOldGain = 0f
    private val fadeStep = 1f / (0.08f * fs)                  // 80ms
    private val dry = FloatArray(block * 2)
    private val wet = FloatArray(block * 2)

    /** Vital DSP (null = 끔). levelDb: 뒤에서 걸릴 프리앰프 (배음 · 저음 컴프레서가 PC 와 같게) */
    fun setVital(s: com.ddalkkak.eq.dsp.VitalSettings?, levelDb: Double = 0.0) = vital.set(s, levelDb)
    private val vital = com.ddalkkak.eq.dsp.VitalStage(fs, block)
    /** 딥 베이스 (null = 끔) */
    fun setDeepBass(s: com.ddalkkak.eq.dsp.DeepBassSettings?) = deepBass.set(s)
    private val deepBass = com.ddalkkak.eq.dsp.DeepBassStage(fs, block)
    /** 딸깍 진공관 (null = 끔). levelDb: 뒤에서 걸릴 프리앰프 (배음이 PC 와 같게) */
    fun setTube(s: com.ddalkkak.eq.dsp.TubeSettings?, levelDb: Double = 0.0) = tube.set(s, levelDb)
    private val tube = com.ddalkkak.eq.dsp.TubeStage(fs, block)
    /** 디에서 (null = 끔) */
    fun setDeesser(s: com.ddalkkak.eq.dsp.DeEsserSettings?, levelDb: Double = 0.0) = deesser.set(s, levelDb)
    private val deesser = com.ddalkkak.eq.dsp.DeEsserStage(fs, block)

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
        if (want !== spCur) spCur = want
        val sp = spCur ?: return
        val rw = rvWant
        if (rw !== rvCur) {
            if (rvCur != null && rvGain > 0f) { rvOld = rvCur; rvOldGain = rvGain }
            rvCur = rw; rvGain = 0f
            rw?.reset()
        }
        val tgt = if (spOn) 1f else 0f
        if (mix <= 0f && tgt <= 0f) return
        if (mix <= 0f) { rvCur?.reset(); rvGain = 0f; rvOld = null }          // 다시 켤 때 예전 꼬리 없이
        inb.copyInto(dry)
        sp.process(dry, wet)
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

    fun isOpen(excludedUids: Collection<Int>) = running && startedExcl == excludedUids.toSet()

    /** 캡처·재생을 엶. 열지 못하면 정리하고 예외를 그대로 던짐 */
    fun start(excludedUids: Collection<Int>) {
        // 이미 같은 조건으로 돌고 있으면 다시 열지 않음 (다시 열면 소리가 잠깐 끊김)
        if (isOpen(excludedUids)) return
        stop()
        try { open(excludedUids) } catch (e: Exception) { stop(); throw e }
    }

    @SuppressLint("MissingPermission")
    private fun capture(projection: MediaProjection, excludedUids: Collection<Int>): AudioRecord {
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .also { b -> b.excludeUid(android.os.Process.myUid()); excludedUids.forEach { b.excludeUid(it) } }
            .build()
        val fmt = AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        return AudioRecord.Builder().setAudioFormat(fmt).setAudioPlaybackCaptureConfig(cfg)
            .setBufferSizeInBytes(maxOf(AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_FLOAT), block * 8 * 4))
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun open(excludedUids: Collection<Int>) {
        startedExcl = excludedUids.toSet()
        val rec = if (projection == null) PrivAudio.open(ctx, fs, excludedUids).also { route = it }.record else capture(projection, excludedUids)
        record = rec
        val trk = AudioTrack.Builder()
            // 우리 출력은 다시 캡처되지 않게 (자기 uid 제외와 함께 이중으로)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT), block * 8 * 3))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        AppState.ownSessions += trk.audioSessionId
        track = trk
        val id = Any()
        runId = id
        running = true
        rec.startRecording()
        trk.play()
        thread = Thread({
            val why = loop(rec, trk)
            if (running && runId === id) onLost?.invoke(why)
        }, "conv").apply { priority = Thread.MAX_PRIORITY; start() }
        Log.i("ConvEngine", "시작 (제외 uid ${excludedUids.size}개)")
    }

    /** 끝난 이유를 돌려줌 (멈추라고 해서 끝난 거면 의미 없음) */
    private fun loop(rec: AudioRecord, trk: AudioTrack): String {
        var err = 0
        val inb = FloatArray(block * 2)
        val outb = FloatArray(block * 2)
        var acc = 0.0; var cnt = 0
        while (running) {
            var got = 0
            while (got < inb.size && running) {
                val r = rec.read(inb, got, inb.size - got, AudioRecord.READ_BLOCKING)
                if (r <= 0) { err = r; break }
                got += r
            }
            if (!running || got < inb.size) return "캡처 $err"
            var blk = 0.0
            for (v in inb) blk += v * v
            acc += blk
            cnt += inb.size
            if (!gotSignal && blk / inb.size > 1e-9) { gotSignal = true; onFirstSignal?.invoke() }
            if (cnt >= fs) {
                inputRms = sqrt(acc / cnt).toFloat(); acc = 0.0; cnt = 0
                Log.d("ConvEngine", "캡처 RMS %.5f".format(inputRms))
            }
            vital.process(inb)
            deepBass.process(inb)
            tube.process(inb)
            deesser.process(inb)
            spatialBlock(inb)
            val c = conv
            if (c !== convCur) { convOld = convCur; convCur = c; if (outGain <= 0f) convOld = null; irMix = if (convOld == null) 1f else 0f }
            if (c == null) inb.copyInto(outb) else c.process(inb, outb)
            convOld?.let { o ->
                o.process(inb, outOld)
                for (i in 0 until block) {
                    irMix = minOf(1f, irMix + irStep)
                    for (k in 2 * i..2 * i + 1) outb[k] = outOld[k] + (outb[k] - outOld[k]) * irMix
                }
                if (irMix >= 1f) convOld = null
            }
            // 시작: 첫 소리가 들어오면 0.3초 동안 키움 (그 사이 원래 소리는 줄어듦 → 두 소리가 겹쳐 커지지 않음)
            val held = holdUntil != 0L && android.os.SystemClock.elapsedRealtime() < holdUntil
            if (held || outGain < 1f) for (i in 0 until block) {
                if (held) outGain = maxOf(0f, outGain - holdStep) else if (gotSignal) outGain = minOf(1f, outGain + outStep)
                outb[2 * i] *= outGain; outb[2 * i + 1] *= outGain
            }
            limiter.process(outb, block)                                       // 안전장치: headroom 을 넘는 드문 경우에만
            for (i in outb.indices) outb[i] = outb[i].coerceIn(-1f, 1f)
            val w = trk.write(outb, 0, outb.size, AudioTrack.WRITE_BLOCKING)
            if (w < 0) return "재생 $w"
        }
        return ""
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        thread?.join(500)
        thread = null
        record?.let { runCatching { it.release() } }
        route?.close(); route = null
        track?.let { AppState.ownSessions -= it.audioSessionId; runCatching { it.stop(); it.release() } }
        record = null; track = null
        startedExcl = null
    }
}
