package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import com.ddalkkak.eq.dsp.TubeTables as T

/** 딸깍 진공관 값 (PC 와 같은 범위): 따뜻함 · 또렷함 0~100 */
data class TubeSettings(val warm: Int = 30, val clear: Int = 0) {
    fun clean() = TubeSettings(warm.coerceIn(0, 100), clear.coerceIn(0, 100))
    val active: Boolean get() = warm > 0 || clear > 0
}

/** 딸깍 진공관의 음색 곡선 · 왜곡 어림 (PC app/core/tube.py 와 같은 값) */
object Tube {
    internal const val DC_HZ = 7.5
    /** 왜곡이 이보다 작으면 괜찮음 · 조금 거칢, 넘으면 많이 거칢 (%) */
    const val LAMP_LOW = 6.0
    const val LAMP_HIGH = 15.0
    /** 소리가 안 나올 때 어림하는 크기 (보통 음악, dBFS) */
    const val USUAL_DB = -14.0

    internal fun resistance(clear: Double): Double {
        val pos = clear / 10; val i = min(pos.toInt(), 9)
        return exp(T.LN_R[i] + (T.LN_R[i + 1] - T.LN_R[i]) * (pos - i))
    }

    /** 음악이 지나갈 때 또렷함이 키우는 배율. corner 1.5 = 실제 크기, 3 = 귀에 들리는 크기 */
    internal fun coilGain(r: Double, corner: Double): Double {
        var sum = 0.0; var power = 0.0; var f = 0.05
        while (f < 16) {
            val w = 1 / (1 + (f / corner) * (f / corner))
            sum += w; power += w * coil2(r, f)
            f *= 2.0.pow(1.0 / 6)
        }
        return sqrt(power / sum)
    }
    private fun coil2(r: Double, khz: Double): Double {
        val x = khz * T.L - 1 / (khz * T.C)
        return ((r + 1) * (r + 1) + x * x) / (r * r + x * x)
    }

    /** 배음을 뺀 음색 (dB, 크기 맞춤 포함) */
    fun responseDb(settings: TubeSettings, freqs: DoubleArray): DoubleArray {
        val s = settings.clean()
        if (!s.active) return DoubleArray(freqs.size)
        val at = s.warm / 5.0; val i = min(at.toInt(), 19)
        val k = T.SOFT[i] + (T.SOFT[i + 1] - T.SOFT[i]) * (at - i)
        val r = resistance(s.clear.toDouble()); val heard = if (s.clear > 0) 20 * log10(coilGain(r, 3.0)) else 0.0
        return DoubleArray(freqs.size) { j ->
            val f = freqs[j]
            val soft = -10 * log10(1 + 4 * k / ((1 - k) * (1 - k)) * sin(PI * min(f, 24000.0) / 48000).pow(2)) - 10 * log10(1 + (DC_HZ / f) * (DC_HZ / f))
            if (s.clear > 0) soft + 10 * log10(coil2(r, f / 1000)) - heard else soft
        }
    }

    /** 평균 크기가 rmsDb (dBFS) 인 소리에서 생기는 왜곡 (%, 어림) */
    fun distortion(settings: TubeSettings, rmsDb: Double): Double {
        val s = settings.clean()
        if (s.warm == 0) return 0.0
        val db = rmsDb + if (s.clear > 0) 20 * log10(coilGain(resistance(s.clear.toDouble()), 1.5)) else 0.0
        val x = ((db + 40) / 5).coerceIn(0.0, 8.0)
        val k = min(s.warm / 5, 19); val i = min(x.toInt(), 7); val t = s.warm / 5.0 - k
        fun at(c: Int) = ln(T.DIST[k][c]).let { a -> a + (ln(T.DIST[k + 1][c]) - a) * t }
        return exp(at(i) + (at(i + 1) - at(i)) * (x - i))
    }
}

/**
 * 딸깍 진공관 (PC engine/core/Tube.cpp 를 그대로 옮김, 48 kHz 만): 코일(또렷함) → 고음 덜기 → 곡선(따뜻함, 4배 오버샘플) → 직류 빼기. 64샘플 늦음.
 * levelDb: 뒤에서 걸릴 프리앰프 (PC 는 프리앰프 뒤에서 걸려서, 곡선에 닿는 크기를 같게) · linear: 배음 없이 음색만 (그래프용)
 */
class TubeProcessor(settings: TubeSettings, levelDb: Double = 0.0, private val linear: Boolean = false) : BlockFx {
    private val s = settings.clean()
    private val bend = s.warm > 0 && !linear
    private val drive = if (bend) 10.0.pow(levelDb / 20) else 1.0
    private val soft: Double
    private val coil: DoubleArray?
    private val dc = exp(-2 * PI * Tube.DC_HZ / FS)
    private val curve: DoubleArray?
    private val gain: Double
    private val ch = Array(2) { Channel() }

    private class Channel {
        val up = DoubleArray(HIST + BLOCK)                      // 들어온 소리
        val down = DoubleArray(LEN + BLOCK * FACTOR)            // 4배로 올려 곡선을 지난 소리
        val z = DoubleArray(5)                                  // 코일 2 · 고음 덜기 · 직류 빼기 2
    }

    init {
        val at = s.warm / 5.0; val step = min(at.toInt(), STEPS - 2); val t = at - step
        soft = T.SOFT[step] + (T.SOFT[step + 1] - T.SOFT[step]) * t
        var level = MUSIC; var louder = 1.0; var g = 1.0
        if (s.clear > 0) {
            val pos = s.clear / 5.0; val i = min(pos.toInt(), STEPS - 2)
            coil = DoubleArray(5) { T.COIL[i][it] + (T.COIL[i + 1][it] - T.COIL[i][it]) * (pos - i) }
            val r = Tube.resistance(s.clear.toDouble()); val real = Tube.coilGain(r, 1.5); val heard = Tube.coilGain(r, 3.0)
            g = 1 / heard; level *= real; louder = heard / real
        } else coil = null
        if (bend) {
            // 노브 자리의 곡선을 고른 간격으로 (칸 사이는 매끄럽게 이어야 없던 배음이 안 생김)
            val a = T.CURVES[step]; val b = T.CURVES[step + 1]
            val row = DoubleArray(POINTS) { a[it].toDouble() + (b[it].toDouble() - a[it].toDouble()) * t }
            curve = DoubleArray(FINE + 1) { n ->
                val x = (2.0 * n / FINE - 1) * RANGE
                val u = ((asinh(x * BEND) / asinh(RANGE * BEND) + 1) / 2 * (POINTS - 1)).coerceIn(0.0, POINTS - 1.0)
                val k = min(u.toInt(), POINTS - 2); val v = u - k
                val p0 = row[max(0, k - 1)]; val p1 = row[k]; val p2 = row[k + 1]; val p3 = row[min(POINTS - 1, k + 2)]
                p1 + v / 2 * (p2 - p0 + v * (2 * p0 - 5 * p1 + 4 * p2 - p3 + v * (3 * (p1 - p2) + p3 - p0)))
            }
            // 정규분포 잡음이 지나갈 때의 크기 (직류는 뺌)
            var sw = 0.0; var m = 0.0; var e = 0.0
            for (i in -500..500) { val n = i / 100.0; val w = exp(-n * n / 2); val y = shape(curve, n * level); sw += w; m += w * y; e += w * y * y }
            m /= sw
            g = MUSIC / sqrt(max(1e-30, e / sw - m * m)) / louder
        } else curve = null
        gain = g / drive
    }

    private fun shape(c: DoubleArray, x: Double): Double {
        val pos = (x / RANGE + 1) / 2 * FINE
        if (!(pos > 0)) return c[0]
        if (pos >= FINE) return c[FINE]
        val i = pos.toInt()
        return c[i] + (c[i + 1] - c[i]) * (pos - i)
    }

    override fun process(x: FloatArray, frames: Int) {
        if (!s.active) return
        var at = 0
        while (at < frames) { val n = min(BLOCK, frames - at); for (c in 0..1) run(ch[c], x, 2 * at + c, n); at += n }
    }

    /** 한 채널 (from 부터 두 칸씩) */
    private fun run(c: Channel, x: FloatArray, from: Int, n: Int) {
        val z = c.z; val up = c.up; val down = c.down; val k = coil; val cv = curve; val h = FIR
        for (i in 0 until n) {
            val raw = x[from + 2 * i]
            var v = if (raw.isNaN()) 0.0 else (raw * drive).coerceIn(-1000.0, 1000.0)
            if (k != null) { val y = k[0] * v + z[0]; z[0] = k[1] * v - k[3] * y + z[1]; z[1] = k[2] * v - k[4] * y; v = y }
            z[2] = (1 - soft) * v + soft * z[2]
            up[HIST + i] = z[2]
        }
        for (i in 0 until n) for (ph in 0 until FACTOR) {
            var y = 0.0; var t = ph; var j = HIST + i
            while (t <= LEN) { y += h[t] * up[j]; t += FACTOR; j-- }
            y *= FACTOR
            down[LEN + i * FACTOR + ph] = if (cv != null) shape(cv, y) else y
        }
        val b = (1 + dc) / 2
        for (i in 0 until n) {
            val lo = i * FACTOR; val hi = lo + LEN
            var y = h[LEN / 2] * down[lo + LEN / 2]
            for (t in 0 until LEN / 2) y += h[t] * (down[lo + t] + down[hi - t])      // 거르기가 좌우 대칭
            val o = b * (y - z[3]) + dc * z[4]
            z[3] = y; z[4] = o
            x[from + 2 * i] = (o * gain).toFloat()
        }
        up.copyInto(up, 0, n, n + HIST)
        down.copyInto(down, 0, n * FACTOR, n * FACTOR + LEN)
        for (i in z.indices) if (abs(z[i]) < 1e-30) z[i] = 0.0
    }

    private companion object {
        const val FS = 48000.0
        const val MUSIC = 0.2                 // 크기를 맞추는 기준: 음악쯤 되는 잡음 (-14 dBFS)
        const val FINE = 8192
        const val STEPS = 21
        const val POINTS = 81
        const val RANGE = 4.0
        const val BEND = 4.0
        const val FACTOR = 4
        const val BLOCK = 256
        const val HIST = 64                   // 거르기 길이 (들어온 샘플)
        const val LEN = HIST * FACTOR
        val FIR = DoubleArray(LEN + 1) { i ->
            val t = i - LEN / 2.0; val c = 0.47 / FACTOR; val w = 2 * PI * i / LEN
            (if (t == 0.0) 2 * c else sin(2 * PI * c * t) / (PI * t)) * (0.42 - 0.5 * cos(w) + 0.08 * cos(2 * w))
        }.also { h -> val sum = h.sum(); for (i in h.indices) h[i] /= sum }
    }
}

class TubeStage(fs: Int, block: Int) : FadeStage(fs, block) {
    init { require(fs == 48000) { "진공관 표는 48 kHz 만" } }
    /** null 또는 둘 다 0 = 끔 */
    fun set(s: TubeSettings?, levelDb: Double = 0.0) {
        val c = s?.clean()?.takeIf { it.active }
        val lv = if (c != null && c.warm > 0) round(levelDb * 10) / 10 else 0.0
        change(c?.let { it to lv }) { TubeProcessor(c!!, lv) }
    }
}
