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
 * - HRTF 크로스피드(IIR, 좌우 섞기)·리버브(FIR)는 컨볼루션 앞에서: 캡처 → 크로스피드 (+ 리버브) → IR(PEQ·좌우·프리앰프) → 재생
 */
class ConvEngine(private val ctx: Context, private val projection: MediaProjection) {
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

    @Volatile private var spatial: SpatialIir? = null

    fun setIr(irs: List<FloatArray>) { conv = Convolver(irs, block) }

    @Volatile private var reverb: com.ddalkkak.eq.dsp.Reverb? = null
    private var reverbKey: Any? = null
    private val dry = FloatArray(block * 2)

    /** 크로스피드 켜기 (null = 끔). 같은 모델이면 상태를 유지. reverb: (fromL, fromR) FIR, key 가 같으면 그대로 */
    fun setSpatial(m: SpatialModel?, reverbIrs: Pair<List<FloatArray>, List<FloatArray>>? = null, key: Any? = null) {
        if (m == null) { spatial = null; reverb = null; reverbKey = null; return }
        if (spatial?.model != m) spatial = SpatialIir(m, fs)
        if (reverbIrs == null) { reverb = null; reverbKey = null }
        else if (reverb == null || key != reverbKey) { reverb = com.ddalkkak.eq.dsp.Reverb(reverbIrs.first, reverbIrs.second, block); reverbKey = key }
    }

    @SuppressLint("MissingPermission")
    fun start(excludedUids: Collection<Int>) {
        stop()
        val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .also { b -> b.excludeUid(android.os.Process.myUid()); excludedUids.forEach { b.excludeUid(it) } }
            .build()
        val fmt = AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build()
        val rec = AudioRecord.Builder().setAudioFormat(fmt).setAudioPlaybackCaptureConfig(cfg)
            .setBufferSizeInBytes(maxOf(AudioRecord.getMinBufferSize(fs, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_FLOAT), block * 8 * 4))
            .build()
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
        record = rec; track = trk
        running = true
        rec.startRecording()
        trk.play()
        thread = Thread({ loop(rec, trk) }, "conv").apply { priority = Thread.MAX_PRIORITY; start() }
        Log.i("ConvEngine", "시작 (제외 uid ${excludedUids.size}개)")
    }

    private fun loop(rec: AudioRecord, trk: AudioTrack) {
        val inb = FloatArray(block * 2)
        val outb = FloatArray(block * 2)
        var acc = 0.0; var cnt = 0
        while (running) {
            var got = 0
            while (got < inb.size && running) {
                val r = rec.read(inb, got, inb.size - got, AudioRecord.READ_BLOCKING)
                if (r <= 0) break
                got += r
            }
            if (!running || got < inb.size) break
            for (v in inb) acc += v * v
            cnt += inb.size
            if (cnt >= fs) {
                inputRms = sqrt(acc / cnt).toFloat(); acc = 0.0; cnt = 0
                Log.d("ConvEngine", "캡처 RMS %.5f".format(inputRms))
            }
            val sp = spatial
            if (sp != null) {
                val rv = reverb
                if (rv != null) inb.copyInto(dry)
                sp.process(inb, inb)
                rv?.addTo(dry, inb)
            }
            val c = conv
            if (c == null) inb.copyInto(outb) else c.process(inb, outb)
            for (i in outb.indices) outb[i] = outb[i].coerceIn(-1f, 1f)       // 혹시 넘어도 찢어지지 않게
            trk.write(outb, 0, outb.size, AudioTrack.WRITE_BLOCKING)
        }
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        thread?.join(500)
        thread = null
        record?.let { runCatching { it.release() } }
        track?.let { AppState.ownSessions -= it.audioSessionId; runCatching { it.stop(); it.release() } }
        record = null; track = null
    }
}
