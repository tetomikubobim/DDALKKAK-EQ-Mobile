package com.ddalkkak.eq.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 좌우 밸런스용: 1/3 옥타브 대역 노이즈를 [소리 0.45초][쉼 0.25초] 로 반복 (모노 → 양쪽 똑같이).
 * 자기 세션에 지금 EQ + 좌우 보정을 직접 걸어서 들려 줌 (전역 세션 모드면 거기서 이미 걸리므로 안 붙임).
 */
class NoisePlayer {
    private val fs = 48000
    @Volatile private var fc = 1000.0
    @Volatile private var running = false
    private var thread: Thread? = null
    private var track: AudioTrack? = null
    val engine = EqEngine("NoisePlayer", AppState.dpFrameMs.value)

    val playing: Boolean get() = running

    fun setBand(hz: Double) { fc = hz }

    fun start(attachOwn: Boolean, params: EngineParams) {
        if (running) return
        val minBuf = AudioTrack.getMinBufferSize(fs, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(fs).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
            .setBufferSizeInBytes(maxOf(minBuf, fs / 10 * 8))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        AppState.ownSessions += t.audioSessionId
        if (attachOwn) {
            engine.attach(t.audioSessionId)
            engine.update(params)
        }
        running = true
        t.play()
        thread = Thread({ loop(t) }, "noise").apply { start() }
    }

    fun update(params: EngineParams) = engine.update(params)

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        engine.releaseAll()
        track?.let { AppState.ownSessions -= it.audioSessionId; runCatching { it.stop(); it.release() } }
        track = null
    }

    private fun loop(t: AudioTrack) {
        val rnd = Random(1)
        val n = 960                                  // 20ms
        val buf = FloatArray(n * 2)
        val on = (0.45 * fs).toInt(); val period = on + (0.25 * fs).toInt(); val ramp = (0.01 * fs).toInt()
        var level = 0.0
        var pos = 0
        // 2단 RBJ 대역통과 (피크 0dB, Q 4.32 ≈ 1/3 옥타브)
        val z = DoubleArray(4)
        var curFc = -1.0
        var c = DoubleArray(5)
        while (running) {
            if (fc != curFc) {
                curFc = fc; c = bpf(curFc); z.fill(0.0)
                // 흰 노이즈를 거른 거라 대역이 높을수록 커짐 → 대역마다 RMS 약 -20 dBFS 로
                level = 2.0 * (1000.0 / curFc).pow(0.5)
            }
            for (i in 0 until n) {
                val x = rnd.nextDouble() * 2 - 1
                // 1단
                val y1 = c[0] * x + z[0]; z[0] = c[1] * x - c[3] * y1 + z[1]; z[1] = c[2] * x - c[4] * y1
                val y2 = c[0] * y1 + z[2]; z[2] = c[1] * y1 - c[3] * y2 + z[3]; z[3] = c[2] * y1 - c[4] * y2
                val ph = pos % period
                val env = if (ph >= on) 0.0 else min(1.0, min(ph, on - ph).toDouble() / ramp)
                val v = (y2 * env * level).toFloat()
                buf[2 * i] = v; buf[2 * i + 1] = v
                pos++
            }
            t.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
        }
    }

    private fun bpf(f0: Double): DoubleArray {
        val w0 = 2 * PI * f0 / fs
        val alpha = sin(w0) / (2 * 4.32)
        val a0 = 1 + alpha
        return doubleArrayOf(alpha / a0, 0.0, -alpha / a0, -2 * cos(w0) / a0, (1 - alpha) / a0)
    }
}
