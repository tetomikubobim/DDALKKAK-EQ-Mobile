package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/**
 * Vital DSP 노브 값 (PC app/core/vital.py 의 PARAMS · SWITCHES 와 같은 이름 · 범위 · 처음 값).
 * bass: - = Soft, + = Tight. 0 은 57Hz 가 파인 소리, 원래 저음에 가까운 자리는 Soft 30.
 */
data class VitalSettings(
    val process: Double = 50.0,
    val bass: Double = -30.0,
    val bassComp: Double = 0.0,
    val midHi: Double = 2000.0,
    val lcFreq: Double = 8000.0,
    val lcGain: Double = 0.0,
    val expander: Double = 0.0,
    val drive: Double = 0.0,
    val harmonicsOn: Boolean = true,
    val bassOn: Boolean = true,
    val midHiOn: Boolean = true,
    val lcOn: Boolean = true,
    val expanderOn: Boolean = true,
) {
    /** 켜 둔 항목이 하나라도 있는지 */
    val anyOn: Boolean get() = harmonicsOn || bassOn || midHiOn || lcOn || expanderOn

    companion object {
        /** 처음 쓸 때: 항목은 모두 꺼 두고 쓰는 사람이 골라 켬 (PC 도 켠 항목만 걸림) */
        val START = VitalSettings(harmonicsOn = false, bassOn = false, midHiOn = false, lcOn = false, expanderOn = false)
    }

    /** 범위 안으로 (이상한 값은 처음 값) */
    fun clean(): VitalSettings {
        val d = VitalSettings()
        fun c(v: Double, lo: Double, hi: Double, def: Double) = if (v.isFinite()) v.coerceIn(lo, hi) else def
        return copy(process = c(process, 0.0, 100.0, d.process), bass = c(bass, -100.0, 100.0, d.bass), bassComp = c(bassComp, 0.0, 100.0, 0.0),
            midHi = c(midHi, 1000.0, 22000.0, d.midHi), lcFreq = c(lcFreq, 2000.0, 20000.0, d.lcFreq), lcGain = c(lcGain, 0.0, 100.0, 0.0),
            expander = c(expander, 0.0, 100.0, 0.0), drive = c(drive, 0.0, 100.0, 0.0))
    }

    /** 실제로 걸리는 값: 끈 항목은 0 */
    fun live(): VitalSettings = clean().let {
        it.copy(drive = if (harmonicsOn) it.drive else 0.0, bass = if (bassOn) it.bass else 0.0, bassComp = if (bassOn) it.bassComp else 0.0,
            lcGain = if (lcOn) it.lcGain else 0.0, expander = if (expanderOn) it.expander else 0.0)
    }

    /** 소리 크기에 따라 달라지는 것(배음 · 저음 컴프레서)이 켜져 있는지 */
    val levelDependent: Boolean get() = live().let { it.drive > 0 || (it.bassComp > 0 && it.bass != 0.0 && it.process > 0) }
}

private class Cx(val re: Double, val im: Double = 0.0) {
    operator fun plus(o: Cx) = Cx(re + o.re, im + o.im)
    operator fun minus(o: Cx) = Cx(re - o.re, im - o.im)
    operator fun times(o: Cx) = Cx(re * o.re - im * o.im, re * o.im + im * o.re)
    operator fun times(k: Double) = Cx(re * k, im * k)
    operator fun div(o: Cx): Cx { val d = o.re * o.re + o.im * o.im; return Cx((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d) }
    fun abs() = hypot(re, im)
    /** 실수부(this · conj(o)) */
    fun dot(o: Cx) = re * o.re + im * o.im
}
private val ONE = Cx(1.0)
private fun expCx(a: Cx) = exp(a.re).let { Cx(it * cos(a.im), it * sin(a.im)) }
/** 실수의 제곱근 (음수면 허수) */
private fun sqrtCx(v: Double) = if (v >= 0) Cx(sqrt(v)) else Cx(0.0, sqrt(-v))

/** Vital DSP 의 선형 식 · 음량 맞춤 (PC app/core/vital.py 와 같은 값) */
object Vital {
    // 공개된 실물 녹음과 실측 곡선에 맞춘 값 (PC engine/core/Vital.cpp 와 같음 — 바꿀 때 PC 먼저)
    internal const val SIDE = 0.72
    private const val TOP = 14450.0
    private const val LEAD = 1.25
    private val TUNE = doubleArrayOf(1000.0, 1500.0, 2500.0, 3000.0, 5000.0, 8000.0, 14000.0, 22000.0)
    private val TUNE_Q = doubleArrayOf(0.245, 0.252, 0.262, 0.28, 0.37, 0.65, 0.745, 0.752)
    internal const val BASS = 57.0
    internal const val BASS_Q = 0.99
    internal const val DIP = 1.16
    internal const val SHELF = 131.0
    internal const val PEAK = 10.4
    internal const val SOFT = 0.45
    internal const val TIGHT = 0.33
    internal const val BASS_TAPER = 1.3
    internal const val LC = 0.92
    internal const val LC_Q = 0.79
    internal const val WIDE = 0.65
    internal const val BIAS = 0.35
    /** 보통 음악의 50Hz 근처 크기 (저음 컴프레서가 누르는 만큼을 어림할 때) */
    private const val BASS_DB = -25.0

    /** Drive 노브 → 배음 세기 % / Bass Comp 를 미는 양 dB */
    fun harmonics(drive: Double) = 100 * (drive / 100).pow(2.75)
    fun pushDb(drive: Double) = 12.0 * drive / 100

    internal fun tuneQ(midHi: Double): Double {
        var k = 1
        while (k < TUNE.size - 1 && midHi > TUNE[k]) k++
        val at = ln(midHi / TUNE[k - 1]) / ln(TUNE[k] / TUNE[k - 1])
        return TUNE_Q[k - 1] * (TUNE_Q[k] / TUNE_Q[k - 1]).pow(at)
    }

    /** 2차 하이패스 / 밴드패스 (RBJ, 최대 0dB) */
    internal fun two(high: Boolean, f0: Double, q: Double, fs: Double): DoubleArray {
        val w = 2 * PI * min(f0, 0.45 * fs) / fs
        val c = cos(w); val a = sin(w) / (2 * q); val n = 1 + a
        return if (high) doubleArrayOf((1 + c) / 2 / n, -(1 + c) / n, (1 + c) / 2 / n, -2 * c / n, (1 - a) / n)
        else doubleArrayOf(a / n, 0.0, -a / n, -2 * c / n, (1 - a) / n)
    }

    internal fun one(high: Boolean, f: Double, fs: Double): DoubleArray {
        val t = tan(PI * min(f, 0.45 * fs) / fs); val a0 = 1 + t
        return doubleArrayOf((if (high) 1.0 else t) / a0, (if (high) -1.0 else t) / a0, 0.0, (t - 1) / a0, 0.0)
    }

    /** 거른 신호의 저역통과: 극은 그대로 옮기고 분자를 20kHz 까지 맞춤 */
    internal fun top(q: Double, fs: Double): DoubleArray {
        val w = 2 * PI * TOP / fs
        val r = sqrtCx(0.25 / (q * q) - 1)
        val p1 = expCx((Cx(-0.5 / q) + r) * w); val p2 = expCx((Cx(-0.5 / q) - r) * w)
        val a1 = -(p1 + p2).re; val a2 = (p1 * p2).re
        val s = 1 + a1 + a2
        var uu = 0.0; var vv = 0.0; var uv = 0.0; var uy = 0.0; var vy = 0.0
        for (i in 0 until 32) {
            val f = 200 * 100.0.pow(i / 31.0)
            val z = polar(f, fs); val z2 = z * z; val x = Cx(0.0, f / TOP)
            val t = (ONE + x * LEAD) / (x * x + x * (1 / q) + ONE)
            val a = ONE + z * a1 + z2 * a2
            val e = 1 / (a.abs() * ((ONE - t * SIDE).abs() + 0.02))
            val u = (ONE - z2) * e; val v = (z - z2) * e; val y = (t * a - z2 * s) * e
            uu += u.dot(u); vv += v.dot(v); uv += u.dot(v); uy += u.dot(y); vy += v.dot(y)
        }
        val d = uu * vv - uv * uv
        val b0 = (uy * vv - vy * uv) / d; val b1 = (vy * uu - uy * uv) / d
        return doubleArrayOf(b0, b1, s - b0 - b1, a1, a2)
    }

    private fun polar(f: Double, fs: Double) = (-2 * PI * f / fs).let { Cx(cos(it), sin(it)) }
    private fun at(c: DoubleArray, z: Cx): Cx { val z2 = z * z; return (Cx(c[0]) + z * c[1] + z2 * c[2]) / (ONE + z * c[3] + z2 * c[4]) }
    internal fun absAt(c: DoubleArray, f: Double, fs: Double) = at(c, polar(f, fs)).abs()

    /** 저음이 level dB 로 들어올 때 컴프레서가 더한 저음에 거는 배수 */
    private fun squeeze(boost: Double, comp: Double, level: Double): Double {
        val over = level + 20 * log10(boost + 1e-9) - (-12 - 28 * comp)
        if (over <= -5) return 1.0
        return 10.0.pow(-comp * (if (over < 5) (over + 5) * (over + 5) / 20 else over) / 20)
    }

    /** 같은 쪽 크기 응답 (dB, 음량 맞춤 · 좌우 넓히기 빼고). level: 이 크기(dB)의 저음에서 컴프레서가 누르는 만큼 넣음 */
    fun responseDb(settings: VitalSettings, freqs: DoubleArray, fs: Double = 48000.0, level: Double? = null): DoubleArray {
        val p = settings.live()
        val tone = p.midHiOn
        var side = SIDE * p.process / 100
        val rest = if (tone) 1 - side else 1.0
        if (!tone) side /= 1 - side
        val shelf = one(false, SHELF, fs); val band = two(false, BASS, BASS_Q, fs); val lc = two(true, p.lcFreq, LC_Q, fs)
        val top = top(tuneQ(p.midHi), fs)
        val bassUsed = p.bassOn && side != 0.0
        var g = 0.0
        if (bassUsed) {
            g = (if (p.bass > 0) TIGHT else -SOFT) * (abs(p.bass) / 100).pow(BASS_TAPER)
            val add = side * abs(g) * (1 + PEAK) * absAt(shelf, BASS, fs)
            val extra = if (p.bass < 0) add - side * DIP else add + side * DIP - 2 * rest
            val part = if (add != 0.0) (extra / add).coerceIn(0.0, 1.0) else 0.0
            if (level != null && part != 0.0) g *= 1 - part + part * squeeze(add * part / rest, p.bassComp / 100, level + pushDb(p.drive))
        }
        val lcGain = LC * p.lcGain / 100
        return DoubleArray(freqs.size) { i ->
            val z = polar(freqs[i], fs)
            var h = Cx(if (tone) 1.0 else 0.0)
            if (bassUsed) { val b = at(band, z); h = h + b * DIP + at(shelf, z) * g * (ONE + b * PEAK) }
            if (tone) h = h * at(top, z)
            var out = ONE - h * side
            if (lcGain != 0.0) out = out + at(lc, z) * lcGain
            20 * log10(out.abs() + 1e-12)
        }
    }

    /** 저음이 중역에 견줘 커진 만큼 */
    fun bassUpDb(p: VitalSettings): Double {
        val r = responseDb(p, doubleArrayOf(45.0, 60.0, 80.0, 500.0))
        return maxOf(r[0], r[1], r[2]) - r[3]
    }

    /** 켠 소리가 끈 소리와 같은 크기로 들리게 더할 dB */
    fun trimDb(p: VitalSettings): Double {
        val r = responseDb(p, Eq.LM_F, level = BASS_DB)
        var s = 0.0
        for (i in r.indices) s += Eq.LM_W[i] * 10.0.pow(r[i] / 10)
        return round(-10 * log10(s / Eq.LM_W.sum()) * 100) / 100
    }

    /** Stereo Expander 로 한쪽에만 있는 소리가 커지는 만큼 */
    fun wideDb(p: VitalSettings) = 20 * log10(1 + WIDE * p.live().expander / 100)

    /**
     * Vital 때문에 프리앰프를 얼마나 더 내려야 0dB 를 안 넘는지 (0 이상, PC auto_preamp_db 와 같은 규칙).
     * curves: 채널마다의 EQ 크기 (dB, Eq.PREAMP_GRID 위, 프리앰프 빼고) · preamp: 지금 프리앰프 (저음 컴프레서가 보는 크기)
     */
    fun headroomDb(settings: VitalSettings, curves: List<DoubleArray>, preamp: Double): Double {
        val base = max(0.0, curves.maxOf { it.max() })
        val trim = trimDb(settings); val wide = wideDb(settings)
        val p = settings.live()
        var h = 0.0
        // 프리앰프를 내리면 저음 컴프레서가 덜 눌러서 다시 커짐 → 멈출 때까지
        repeat(if (p.bassComp > 0 && p.bass != 0.0) 8 else 1) {
            val v = responseDb(settings, Eq.PREAMP_GRID, level = preamp - h)
            val top = max(0.0, curves.maxOf { c -> c.indices.maxOf { c[it] + v[it] } } + trim + wide)
            val need = max(h, top - base)
            if (need - h < 0.1) return need
            h = need
        }
        return h
    }
}

/** 2배 올림 · 내림 (타원 반대역 IIR, 폴리페이즈 올패스 → 지연이 몇 샘플뿐) */
private class HalfBand(coefs: Int, transition: Double) {
    private val a = DoubleArray(coefs)
    private val x = DoubleArray(coefs)
    private val y = DoubleArray(coefs)

    init {
        var k = tan((1 - transition * 2) * PI / 4); k *= k
        val r = sqrt(sqrt(1 - k * k))
        val e = 0.5 * (1 - r) / (1 + r); val e4 = e * e * e * e
        val q = e * (1 + e4 * (2 + e4 * (15 + 150 * e4)))
        val order = coefs * 2 + 1
        for (c in 1..coefs) {
            var num = 0.0; var den = 0.5
            for (i in 0 until 12) {
                val sg = if (i % 2 == 1) -1 else 1
                num += sg * q.pow(i * (i + 1)) * sin((i * 2 + 1) * c * PI / order)
                if (i > 0) den += sg * q.pow(i * i) * cos(i * 2 * c * PI / order)
            }
            val w = q.pow(0.25) * num / den; val w2 = w * w
            val v = sqrt((1 - w2 * k) * (1 - w2 / k)) / (1 + w2)
            a[c - 1] = (1 - v) / (1 + v)
        }
    }

    private fun path(first: Int, input: Double): Double {
        var v = input
        var i = first
        while (i < a.size) {
            val o = (v - y[i]) * a[i] + x[i]
            x[i] = v
            y[i] = if (abs(o) < 1e-30) 0.0 else o
            v = o
            i += 2
        }
        return v
    }

    fun up(src: DoubleArray, dst: DoubleArray, n: Int) { for (i in 0 until n) { val v = src[i]; dst[2 * i] = path(0, v); dst[2 * i + 1] = path(1, v) } }
    fun down(src: DoubleArray, dst: DoubleArray, n: Int) { for (i in 0 until n) dst[i] = 0.5 * (path(0, src[2 * i + 1]) + path(1, src[2 * i])) }
}

/** TDF-II 한 단 */
private class Sos(c: DoubleArray) {
    private val b0 = c[0]; private val b1 = c[1]; private val b2 = c[2]; private val a1 = c[3]; private val a2 = c[4]
    private var z1 = 0.0; private var z2 = 0.0
    fun run(v: Double): Double {
        val y = b0 * v + z1
        z1 = b1 * v - a1 * y + z2
        z2 = b2 * v - a2 * y
        return y
    }
    fun clean() { if (abs(z1) < 1e-30) z1 = 0.0; if (abs(z2) < 1e-30) z2 = 0.0 }
}

/**
 * Vital DSP 처리 (PC engine/core/Vital.cpp 를 그대로 옮김, 48kHz 스테레오 · 배음은 4배 샘플레이트에서).
 * levelDb: PC 는 프리앰프가 걸린 '뒤'의 소리를 처리하는데 폰은 프리앰프가 뒤(컨볼루션 IR)에 있음
 *   → 소리가 levelDb 만큼 작게 들어온 것처럼 배음 · 저음 컴프레서를 맞춤 (선형 부분은 상관없음). PC 와 같은 소리가 되게.
 */
class VitalProcessor(settings: VitalSettings, levelDb: Double = 0.0, gainDb: Double = Vital.trimDb(settings), fs: Double = 48000.0) : BlockFx {
    private class Channel(topC: DoubleArray, highC: DoubleArray, bandC: DoubleArray, shelfC: DoubleArray, lcC: DoubleArray, dc1C: DoubleArray, dc2C: DoubleArray) {
        val top = Sos(topC); val high = Sos(highC); val band = Sos(bandC); val shelf = Sos(shelfC); val lc = Sos(lcC)
        val dc1 = Sos(dc1C); val dc2 = Sos(dc2C)
        val up1a = HalfBand(10, 0.03); val up2a = HalfBand(10, 0.03); val up3a = HalfBand(10, 0.03); val down1 = HalfBand(10, 0.03)
        val up1b = HalfBand(4, 0.14); val up2b = HalfBand(4, 0.14); val up3b = HalfBand(4, 0.14); val down2 = HalfBand(4, 0.14)
        val d = DoubleArray(CHUNK); val boost = DoubleArray(CHUNK); val hi = DoubleArray(CHUNK)
        val lcSig = DoubleArray(CHUNK); val side = DoubleArray(CHUNK)
    }

    private val p = settings.live()
    private val tone = p.midHiOn
    private val side: Double
    private val dip = if (p.bassOn) Vital.DIP else 0.0
    private val lc = p.lcGain / 100 * Vital.LC
    private val gain = 10.0.pow(gainDb.coerceIn(-60.0, 30.0) / 20)
    private var bassFixed = 0.0
    private var bassBoost = 0.0
    private val bassRef: Double
    private val bassComp = p.bassComp / 100
    private val attack = 1 - exp(-1 / (0.010 * fs))
    private val release = 1 - exp(-1 / (0.015 * fs))
    private var env = 0.0
    private val threshold = -12 - 28 * bassComp - Vital.pushDb(p.drive).coerceIn(0.0, 24.0) - levelDb
    private val mix2 = p.expander / 100 * 0.5
    private val wide = p.expander / 100 * Vital.WIDE
    private val k1: Double
    private val k2: Double
    private val k3: Double
    private val ch: Array<Channel>
    // 배음 만들 때 쓰는 자리
    private val a = DoubleArray(CHUNK * 4); private val b = DoubleArray(CHUNK * 4); private val e = DoubleArray(CHUNK * 4)
    private val s1 = DoubleArray(CHUNK * 4); private val s2 = DoubleArray(CHUNK * 4); private val s3 = DoubleArray(CHUNK * 4)
    private val sum = DoubleArray(CHUNK * 4)

    init {
        require(fs == 48000.0)
        var sd = Vital.SIDE * p.process / 100
        val rest = if (tone) 1 - sd else 1.0
        if (!tone) sd /= 1 - sd
        side = sd
        bassRef = sd / rest
        val topC = Vital.top(Vital.tuneQ(p.midHi), fs)
        val highC = doubleArrayOf(1 - topC[0], topC[3] - topC[1], topC[4] - topC[2], topC[3], topC[4])
        val shelfC = Vital.one(false, Vital.SHELF, fs)
        if (p.bassOn && sd > 0 && p.bass != 0.0) {
            val g = (abs(p.bass) / 100).pow(Vital.BASS_TAPER) * (if (p.bass > 0) Vital.TIGHT else Vital.SOFT)
            val sign = if (p.bass > 0) 1 else -1
            val add = sd * g * (1 + Vital.PEAK) * Vital.absAt(shelfC, Vital.BASS, fs)
            val extra = if (p.bass > 0) add + sd * Vital.DIP - 2 * rest else add - sd * Vital.DIP
            val part = (extra / add).coerceIn(0.0, 1.0)
            bassFixed = sign * g * (1 - part)
            bassBoost = sign * g * part
        }
        val harm = Vital.harmonics(p.drive) / 100 * 10.0.pow(levelDb / 20)
        k1 = harm * 15; k2 = harm * 4; k3 = harm * 10
        ch = Array(2) {
            Channel(topC, highC, Vital.two(false, Vital.BASS, Vital.BASS_Q, fs), shelfC, Vital.two(true, p.lcFreq, Vital.LC_Q, fs),
                Vital.one(true, 0.4 * p.midHi, fs * 4), Vital.one(true, 20.0, fs * 4))
        }
    }

    /** x: 좌우 번갈아 (제자리) */
    override fun process(x: FloatArray, frames: Int) {
        var at = 0
        while (at < frames) {
            val n = min(CHUNK, frames - at)
            for (k in 0..1) { val d = ch[k].d; for (i in 0 until n) d[i] = x[2 * (at + i) + k].toDouble() }
            chunk(n)
            for (k in 0..1) { val d = ch[k].d; for (i in 0 until n) x[2 * (at + i) + k] = d[i].toFloat() }
            at += n
        }
    }

    private fun chunk(n: Int) {
        for (c in ch) {
            val d = c.d
            for (i in 0 until n) {
                val v = d[i]
                val l = lc * c.lc.run(v); val band = c.band.run(v); val bass = c.shelf.run(v + Vital.PEAK * band)
                d[i] = v + l
                c.hi[i] = side * c.high.run(v)
                c.lcSig[i] = l
                c.side[i] = (if (tone) v else 0.0) + dip * band + bassFixed * bass
                c.boost[i] = bassBoost * bass
            }
            c.high.clean(); c.band.clean(); c.shelf.clean(); c.lc.clean()
        }
        // 저음 컴프레서: 더한 저음만, 좌우가 같이 움직임
        val comp = bassComp > 0 && bassBoost != 0.0
        for (i in 0 until n) {
            var g = 1.0
            if (comp) {
                val peak = max(abs(ch[0].boost[i]), abs(ch[1].boost[i])) * bassRef
                env += (if (peak > env) attack else release) * (peak - env)
                val over = 20 * log10(env + 1e-9) - threshold
                if (over > -KNEE / 2) {
                    val o = if (over < KNEE / 2) (over + KNEE / 2) * (over + KNEE / 2) / (2 * KNEE) else over
                    g = 10.0.pow(-bassComp * o / 20)
                }
            }
            for (c in ch) {
                val s = c.side[i] + g * c.boost[i]
                c.d[i] -= side * (if (tone) c.top.run(s) else s)
            }
        }
        for (c in ch) c.top.clean()
        harmonics(n)
        if (wide > 0) {
            val l = ch[0].d; val r = ch[1].d
            for (i in 0 until n) { val s = wide * (l[i] - r[i]); l[i] += s; r[i] -= s }
        }
        if (gain != 1.0) for (c in ch) for (i in 0 until n) c.d[i] *= gain
    }

    /** 배음: 중고역 · 전체(Stereo Expander)의 진공관(비대칭 tanh), LC-EQ 의 코일(대칭 tanh). 새로 생긴 부분만 더함 */
    private fun harmonics(n: Int) {
        val tube1 = k1 > 0 && tone && side > 0; val tube2 = k2 > 0 && mix2 > 0; val coil = k3 > 0 && lc > 0
        if (!tube1 && !tube2 && !coil) return
        val n1 = NORM * k1; val n2 = NORM * k2
        for (c in ch) {
            // 쓰는 것만 올림 (안 쓰는 것은 결과에 안 들어감)
            if (tube1) { c.up1a.up(c.hi, a, n); c.up1b.up(a, s1, 2 * n) }
            if (tube2) { c.up2a.up(c.d, b, n); c.up2b.up(b, s2, 2 * n) }
            if (coil) { c.up3a.up(c.lcSig, e, n); c.up3b.up(e, s3, 2 * n) }
            for (i in 0 until 4 * n) {
                var s = 0.0
                if (tube1) { val u = s1[i]; s += c.dc1.run((tanh(k1 * u + Vital.BIAS) - OFF) / n1 - u) }
                if (tube2) { val u = s2[i]; s += c.dc2.run(mix2 * ((tanh(k2 * u + Vital.BIAS) - OFF) / n2 - u)) }
                if (coil) { val u = s3[i]; s += tanh(k3 * u) / k3 - u }
                sum[i] = s
            }
            c.down2.down(sum, a, 2 * n)
            c.down1.down(a, b, n)
            for (i in 0 until n) c.d[i] += b[i]
            c.dc1.clean(); c.dc2.clean()
        }
    }

    private companion object {
        const val CHUNK = 64
        const val KNEE = 10.0
        val OFF = tanh(Vital.BIAS)
        val NORM = 1 - OFF * OFF
    }
}

/** 값이 바뀌면 부드럽게 넘어가는 Vital DSP */
class VitalStage(fs: Int, block: Int) : FadeStage(fs, block) {
    /** null = 끔 */
    fun set(s: VitalSettings?, levelDb: Double = 0.0) {
        val lv = if (s != null && s.levelDependent) round(levelDb * 10) / 10 else 0.0
        change(s?.let { it.live() to lv }) { VitalProcessor(s!!, lv, fs = fs.toDouble()) }
    }
}
