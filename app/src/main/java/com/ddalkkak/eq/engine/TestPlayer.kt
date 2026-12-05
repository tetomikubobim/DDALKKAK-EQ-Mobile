package com.ddalkkak.eq.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.Fft
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.Fr
import com.ddalkkak.eq.tune.Sweep
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 개인화 테스트 소리 재생: 모노 신호를 반복 재생하면서 EQ(필터 목록)를 소프트웨어로 직접 걸어 양쪽으로 냄.
 * (PC 미리 듣기와 같은 소리 — 폰 EQ 엔진의 대역 근사 없이 정확한 필터 응답.) 재생 중엔 AppState.testing 으로
 * 전역 EQ 를 잠깐 꺼서 두 번 걸리지 않게 함. 자기 소리는 컨볼루션(Shizuku 도우미)에서도 빠짐.
 */
class TestPlayer {
    private val fs = 48000
    private val lock = Any()
    @Volatile private var running = false
    private var thread: Thread? = null
    private var track: AudioTrack? = null

    private var src: FloatArray = FloatArray(0)
    private var stereo = false                 // src 가 좌우 섞인 스테레오 (크로스피드 머리 크기 테스트)
    private var stateR = Array(0) { DoubleArray(4) }
    private var srcKey: String? = null
    private var pos = 0
    private var lead = 0                       // 새 소리 앞의 쉼 (샘플)
    private var loop = true
    private var coeffs: List<DoubleArray> = emptyList()
    private var state = Array(0) { DoubleArray(4) }
    private var gain = 1.0
    private var tone: Tone? = null             // 있으면 src 대신 (공진 찾기)
    @Volatile private var written = 0L        // 지금까지 쓴 샘플 (트랙 프레임)
    @Volatile private var srcStartFrame = 0L  // 지금 소리가 시작한 프레임

    val playing: Boolean get() = running

    /** 지금 소리의 재생 위치 (초, 실제로 나온 위치 — AudioTrack 재생 헤드 기준) */
    val positionSec: Double get() {
        val t = track ?: return 0.0
        val head = t.playbackHeadPosition.toLong() and 0xffffffffL
        return (head - srcStartFrame).toDouble() / fs
    }

    /** 소리 바꾸기. restart=false 이고 같은 key 면 그대로. leadS: 새 소리 앞에 쉼 */
    fun setSource(key: String, x: FloatArray, restart: Boolean = true, leadS: Double = 0.0, loop: Boolean = true) {
        synchronized(lock) {
            if (!restart && key == srcKey) return
            src = x; srcKey = key; pos = 0; this.loop = loop; tone = null; stereo = false
            lead = (leadS * fs).toInt()
            for (s in state) s.fill(0.0)
            srcStartFrame = written + lead
        }
    }

    /** 스테레오 소리 (좌우 섞인 배열, 크로스피드까지 미리 걸어 둔 것). EQ 는 좌우에 따로 걸림 */
    fun setStereoSource(key: String, x: FloatArray, restart: Boolean = true) {
        synchronized(lock) {
            if (!restart && key == srcKey) return
            src = x; srcKey = key; pos = 0; loop = true; tone = null; lead = 0; stereo = true
            for (s in state) s.fill(0.0)
            for (s in stateR) s.fill(0.0)
            srcStartFrame = written
        }
    }

    /** 톤 제너레이터를 소리로. 주파수는 tone.freq 로 바로 (끊김 없이 따라감) */
    fun setTone(t: Tone) {
        synchronized(lock) {
            tone = t; src = FloatArray(0); srcKey = null; pos = 0; lead = 0; stereo = false
            for (s in state) s.fill(0.0)
        }
    }

    /** 걸 EQ (필터 목록 + 게인 dB) */
    fun setFilters(filters: List<Filter>, gainDb: Double = 0.0) {
        val c = filters.filter { it.active }.map { Biquad.coeffs(it, fs.toDouble()) }
        synchronized(lock) {
            if (c.size != coeffs.size) { state = Array(c.size) { DoubleArray(4) }; stateR = Array(c.size) { DoubleArray(4) } }
            coeffs = c
            gain = 10.0.pow(gainDb / 20)
        }
    }

    fun start() {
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
        AppState.testing.value = true
        written = 0; srcStartFrame = lead.toLong()
        running = true
        t.play()
        thread = Thread({ run(t) }, "test-player").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        track?.let { AppState.ownSessions -= it.audioSessionId; runCatching { it.stop(); it.release() } }
        track = null
        AppState.testing.value = false
    }

    private fun run(t: AudioTrack) {
        val n = 960
        val buf = FloatArray(n * 2)
        while (running) {
            synchronized(lock) {
                if (stereo) for (i in 0 until n) {
                    if (pos >= src.size) pos = 0
                    var l = src[pos].toDouble(); var r = src[pos + 1].toDouble(); pos += 2
                    for ((k, c) in coeffs.withIndex()) {
                        val z = state[k]
                        val y = c[0] * l + z[0]
                        z[0] = c[1] * l - c[3] * y + z[1]
                        z[1] = c[2] * l - c[4] * y
                        l = y
                        val w = stateR[k]
                        val v = c[0] * r + w[0]
                        w[0] = c[1] * r - c[3] * v + w[1]
                        w[1] = c[2] * r - c[4] * v
                        r = v
                    }
                    buf[2 * i] = (l * gain).toFloat().coerceIn(-1f, 1f); buf[2 * i + 1] = (r * gain).toFloat().coerceIn(-1f, 1f)
                } else for (i in 0 until n) {
                    var x = 0.0
                    val tn = tone
                    if (tn != null) x = tn.next()
                    else if (lead > 0) lead--
                    else if (src.isNotEmpty()) {
                        if (pos >= src.size) { if (loop) pos = 0 }
                        if (pos < src.size) x = src[pos++].toDouble()
                    }
                    for ((k, c) in coeffs.withIndex()) {
                        val z = state[k]
                        val y = c[0] * x + z[0]
                        z[0] = c[1] * x - c[3] * y + z[1]
                        z[1] = c[2] * x - c[4] * y
                        x = y
                    }
                    val v = (x * gain).toFloat().coerceIn(-1f, 1f)
                    buf[2 * i] = v; buf[2 * i + 1] = v
                }
            }
            t.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
            written += n
        }
    }
}

/**
 * 끊김 없이 주파수를 바꿀 수 있는 사인 (PC app/core/sweep.py Tone). freq 는 UI 스레드에서 바꿔도 됨.
 * 로그 주파수가 목표로 GLIDE_S 시간 상수로 다가가고 위상은 이어서 → 슬라이더를 움직여도 딸깍 소리 없음.
 * level(f) = 그 주파수 사인의 디지털 RMS(dB).
 */
class Tone(level: (Double) -> Double, f: Double, private val sr: Int = 48000) {
    private val grid = DoubleArray(120) { ln(Sweep.LO) + it / 119.0 * ln(Sweep.HI / Sweep.LO) }
    private val lv = DoubleArray(120) { level(exp(grid[it])) }
    @Volatile var freq: Double = Sweep.clamp(f)
        set(v) { field = Sweep.clamp(v) }
    private var lf = ln(freq)
    private var phase = 0.0
    private var g = 0.0
    private val a = 1.0 - exp(-1.0 / (Sweep.GLIDE_S * sr))
    private val ga = 1.0 / (Sweep.FADE_S * sr)

    fun next(): Double {
        lf += (ln(freq) - lf) * a
        phase += 2 * PI * exp(lf) / sr
        if (phase > 2 * PI) phase -= 2 * PI
        g = min(g + ga, 1.0)
        return sin(phase) * sqrt(2.0) * 10.0.pow(Fr.interp(lf, grid, lv) / 20) * g
    }
}

/** 테스트 신호 (PC app/core/bandmatch.py · sweep.py 와 같은 모양) */
object Signals {
    const val SR = 48000
    const val PULSE_S = 0.15; const val PULSE_GAP_S = 0.06; const val PULSES = 3
    const val GAP_S = 0.35; const val TAIL_S = 0.85; const val RAMP_S = 0.02
    const val ROUND_LEAD_S = 0.4
    private val cache = HashMap<Pair<Double, Double>, FloatArray>()

    /** 1/3옥타브 고정 노이즈 한 토막 (RMS 1, 양끝 램프). 같은 주파수·길이면 늘 같은 소리 */
    @Synchronized
    fun bandNoise(fc: Double, dur: Double): FloatArray {
        cache[fc to dur]?.let { return it }
        val n = (SR * dur).toInt()
        var m = 1; while (m < n) m *= 2
        val rnd = Random(fc.toInt())
        val re = DoubleArray(m); val im = DoubleArray(m)
        val lo = fc / 2.0.pow(1.0 / 6); val hi = fc * 2.0.pow(1.0 / 6); val edge = 2.0.pow(1.0 / 24)
        for (k in 1 until m / 2) {
            val f = k.toDouble() * SR / m
            var mag = min((f - lo / edge) / (lo - lo / edge), (hi * edge - f) / (hi * edge - hi)).coerceIn(0.0, 1.0)
            mag = 0.5 - 0.5 * cos(PI * mag)
            val ph = rnd.nextDouble() * 2 * PI
            re[k] = mag * cos(ph); im[k] = mag * sin(ph)
            re[m - k] = re[k]; im[m - k] = -im[k]
        }
        Fft(m).transform(re, im, inverse = true)
        val x = DoubleArray(n) { re[it] }
        val r = (SR * RAMP_S).toInt()
        for (i in 0 until r) { val w = 0.5 - 0.5 * cos(PI * i / (r - 1)); x[i] *= w; x[n - 1 - i] *= w }
        val rms = sqrt(x.sumOf { it * it } / n) + 1e-12
        return FloatArray(n) { (x[it] / rms).toFloat() }.also { cache[fc to dur] = it }
    }

    private fun pulses(fc: Double, g: Double): FloatArray {
        val b = bandNoise(fc, PULSE_S); val gap = (SR * PULSE_GAP_S).toInt()
        val out = FloatArray(PULSES * b.size + (PULSES - 1) * gap)
        for (p in 0 until PULSES) for (i in b.indices) out[p * (b.size + gap) + i] = (b[i] * g).toFloat()
        return out
    }

    /** [기준 통통통][쉼][테스트 통통통][긴 쉼] (testFirst 면 테스트가 앞) */
    fun pair(testFc: Double, testDb: Double, refFc: Double, refDbfs: Double, testFirst: Boolean = false): FloatArray {
        var a = pulses(refFc, 10.0.pow(refDbfs / 20)); var b = pulses(testFc, 10.0.pow((refDbfs + testDb) / 20))
        if (testFirst) { val t = a; a = b; b = t }
        val gap = (SR * GAP_S).toInt(); val tail = (SR * TAIL_S).toInt()
        val out = FloatArray(a.size + gap + b.size + tail)
        a.copyInto(out); b.copyInto(out, a.size + gap)
        return out
    }
}
