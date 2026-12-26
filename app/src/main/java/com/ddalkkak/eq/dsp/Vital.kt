package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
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

/**
 * Vital DSP 노브 값 (PC app/core/vital.py 의 PARAMS · SWITCHES 와 같은 이름 · 범위 · 처음 값).
 * bass: - = Soft, + = Tight. 0 은 50~60Hz 가 파인 소리, 원래 저음에 가까운 자리는 Soft 12.
 */
data class VitalSettings(
    val process: Double = 40.0,
    val bass: Double = -12.0,
    val bassComp: Double = 0.0,
    val midHi: Double = 2000.0,
    val lcFreq: Double = 8000.0,
    val lcGain: Double = 0.0,
    val expander: Double = 0.0,
    val drive: Double = 0.0,          // -100 ~ 100 = 필터로 들어가는 크기 -20.7 ~ +5.6 dB
    val split: Boolean = false,       // 저음을 두 단으로: Soft 단(앞) + Tight 단(뒤). 그동안 bass 대신 soft · tight 를 씀
    val soft: Double = 50.0,
    val tight: Double = 0.0,
    val harmonicsOn: Boolean = true,
    val bassOn: Boolean = true,
    val midHiOn: Boolean = true,
    val lcOn: Boolean = true,
    val expanderOn: Boolean = true,
) {
    /** 소리가 달라지는 게 있는지 (live() 한 값으로) */
    internal val active: Boolean get() = process > 0 || lcGain > 0 || expander > 0 || split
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
            expander = c(expander, 0.0, 100.0, 0.0), drive = c(drive, -100.0, 100.0, 0.0),
            soft = c(soft, 0.0, 100.0, d.soft), tight = c(tight, 0.0, 100.0, 0.0))
    }

    /** 실제로 걸리는 값: 끈 항목은 0, 저음을 나눴으면 bass 자리에 tight */
    fun live(): VitalSettings = clean().let {
        it.copy(drive = if (harmonicsOn) it.drive else 0.0, bass = if (!bassOn) 0.0 else if (split) it.tight else it.bass, split = split && bassOn, bassComp = if (bassOn) it.bassComp else 0.0,
            lcGain = if (lcOn) it.lcGain else 0.0, expander = if (expanderOn) it.expander else 0.0)
    }

    /** 소리 크기에 따라 달라지는 것(배음 · 저음 컴프레서)이 켜져 있는지 */
    val levelDependent: Boolean get() = live().let { (it.harmonicsOn && it.active) || (it.bassComp > 0 && it.process > 0) }
}

/** 복소수 */
internal class Cx(val re: Double, val im: Double = 0.0) {
    operator fun plus(o: Cx) = Cx(re + o.re, im + o.im)
    operator fun plus(k: Double) = Cx(re + k, im)
    operator fun minus(o: Cx) = Cx(re - o.re, im - o.im)
    operator fun times(o: Cx) = Cx(re * o.re - im * o.im, re * o.im + im * o.re)
    operator fun times(k: Double) = Cx(re * k, im * k)
    operator fun div(o: Cx): Cx { val d = o.re * o.re + o.im * o.im; return Cx((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d) }
    fun conj() = Cx(re, -im)
    fun abs() = hypot(re, im)
}
private fun polar(r: Double, w: Double) = Cx(r * cos(w), r * sin(w))
/** s² + a·s + b 의 두 근 (켤레면 위쪽 것이 앞) */
private fun roots(a: Double, b: Double): List<Cx> {
    val q = a * a / 4 - b; val d = sqrt(abs(q))
    return if (q < 0) listOf(Cx(-a / 2, d), Cx(-a / 2, -d)) else listOf(Cx(-a / 2 + d), Cx(-a / 2 - d))
}
private typealias T = VitalTables

/**
 * 노브 값 하나에서 정해지는 모양 = 선형 식 (PC app/core/vital.py · engine/core/Vital.cpp 와 같음 — 바꿀 때 PC 먼저). p: live() 한 값.
 *   out = (1 + 중역 덜기)·(1 + Drive·LC) + Drive·세기(Process)·(P − T·V),   앞에 3 Hz 고역통과 하나
 *   P · T = Mid-Hi Tune 만큼 달라지는 고음 쪽 필터, V = Bass 노브만큼 달라지는 저음 필터 (Bass Comp 는 V 안에 물린 저항)
 * 상수와 표(VitalTables)는 원본 기기에 시험 신호를 통과시켜 잰 응답에 맞춘 값.
 */
internal class VitalShape(val p: VitalSettings) {
    val drive = Vital.drive(p.drive)
    val rear = if (p.split) 1.0 else drive                       // 나눴으면 Drive 는 앞 단에만
    val amount = if (p.midHiOn || p.bassOn) rear * Vital.curve(T.PROCESS, p.process) else 0.0
    val lcGain = rear * Vital.curve(T.LC_KNOB, p.lcGain)
    private val dip = if (p.midHiOn) Vital.curve(T.DIP, p.process) else 0.0
    private val knob = 0.5 + p.bass / 200
    /** Mid-Hi Tune: 노브(Hz)의 자리는 로그로. 표는 22 kHz 부터 */
    val mid = Vital.mix(T.MID, (1 - Vital.find(DoubleArray(T.TUNE.size) { ln(T.TUNE[it]) }, ln(p.midHi)) / (T.TUNE.size - 1)) * (T.MID.size - 1))
    /** LC-EQ: 표는 원본 노브의 범위(2.4 ~ 3.4 kHz)만. 밖은 끝 모양을 그대로 옮김 */
    val lc = Vital.mix(T.LC, Vital.find(T.LC_HZ, p.lcFreq))
    val lcShift = p.lcFreq / p.lcFreq.coerceIn(T.LC_HZ.first(), T.LC_HZ.last())
    private val open = Vital.mix(T.OPEN, Vital.find(T.OPEN_AT, knob))
    /** Bass Comp 를 쓸 때의 저음: 낮은 극 쌍 (s² + a·s + b) | 임피던스 5 | 저항 앞 5 | 저항 뒤 7 | 닫힌 저음 7. 5 = 상수 · 낮은 쌍 둘 · 높은 극 둘, 7 = 거기에 52 Hz 공진 둘 */
    val bass = Vital.mix(T.BASS, Vital.find(T.BASS_AT, knob))
    private val soft = Vital.mix(T.SOFT, Vital.find(T.SOFT_AT, p.soft / 100))

    fun top(s: Cx): Cx { val x = s * 1e-4; return Cx(mid[1]) / (x * x + x * mid[0] + mid[1]) }                        // T
    private fun high(s: Cx): Cx { val x = s * 1e-4; return (((x * mid[4] + mid[5]) * x + mid[6]) * x + mid[7]) / ((x * x + x * mid[2] + mid[3]) * (x + Vital.TOP_POLE)) }   // P
    private fun lc(f: Double): Cx { val s = Vital.s(f, Vital.RATE / 2) * (1 / lcShift); return s * s * (s + lc[1]) * lc[0] / ((s + lc[5]) * (s * s + s * lc[2] + lc[3]) * (s * (1 / lc[4]) + 1.0)) }
    /** 극 아홉 개의 부분분수 (켤레 쌍은 두 줄: 실수 몫, 허수 몫) + 상수 */
    private fun summed(r: DoubleArray, dc: Double, s: Cx): Cx {
        var y = Cx(dc); var k = 0
        while (k < Vital.POLES.size) {
            val q = Vital.POLES[k]; val a = Cx(1.0) / (s - q)
            if (q.im == 0.0) y += a * r[k] else { val b = Cx(1.0) / (s - q.conj()); val d = a - b; y = y + (a + b) * r[k] + Cx(-d.im, d.re) * r[k + 1]; k++ }
            k++
        }
        return y
    }
    /** 저음 회로의 한 부분 */
    private fun part(at: Int, ring: Boolean, s: Cx): Cx {
        val y = Cx(bass[at]) + (s * bass[at + 1] + bass[at + 2]) / (s * s + s * bass[0] + bass[1]) + Cx(bass[at + 3]) / (s + T.HIGH[0]) + Cx(bass[at + 4]) / (s + T.HIGH[1])
        return if (ring) y + (s * bass[at + 5] + bass[at + 6]) / (s * s + s * T.RING[0] + T.RING[1]) else y
    }
    fun flat(s: Cx) = Cx((Vital.FLAT_LOW - T.OPEN_DC) * Vital.FLAT) / (s + Vital.FLAT) + T.OPEN_DC
    /** 저음 V. 컴프레서가 없을 때 */
    fun openBass(s: Cx) = if (p.bassOn) summed(open, T.OPEN_DC, s) else flat(s)
    /** 컴프레서의 저항이 다 닫혔을 때 / ohm 일 때 */
    fun shutBass(s: Cx) = part(SHUT, true, s)
    fun pressedBass(s: Cx, ohm: Double) = shutBass(s) + part(OUT, true, s) * part(IN, false, s) / (part(LOAD, false, s) + ohm)
    /** 뒤 단 (고역통과 빼고). bass: 저음 V */
    fun main(f: Double, bass: (Cx) -> Cx): Cx {
        val s = Vital.s(f); val x = Vital.s(min(f, 24000.0)) * 1e-4
        var y = if (lcGain > 0) lc(min(f, 24000.0)) * lcGain + 1.0 else Cx(1.0)
        if (p.midHiOn) y *= (x * 0.19298 - x * x * 0.10565 + 1.0) * dip + 1.0
        if (amount > 0) y += (if (p.midHiOn) high(s) - top(s) * bass(s) else flat(s) - bass(s)) * amount
        return y
    }
    /** 저음을 나눴을 때 앞에 걸리는 Soft 단 */
    fun first(f: Double): Cx {
        val s = Vital.s(f); val x = s * 1e-4; val t = T.SOFT_TOP
        val high = (x * x * t[4] + x * t[5] + t[6]) / (x * x + x * t[2] + t[3]); val top = Cx(t[1]) / (x * x + x * t[0] + t[1])
        return (high - top * summed(soft, T.SOFT_DC, s)) * drive + Vital.SOFT_DRY * (1 - drive)
    }

    companion object { const val LOAD = 2; const val IN = 7; const val OUT = 12; const val SHUT = 19 }
}

/** Vital DSP 의 크기 응답 · 음량 맞춤 (PC app/core/vital.py 와 같은 값) */
object Vital {
    internal const val RATE = 192000.0                           // 원본이 안에서 계산하는 샘플레이트. LC-EQ 만 절반
    internal const val TOP_POLE = 3.3047                         // P 의 실수극 (10 kHz)
    internal const val FLAT_LOW = 0.48073                        // Bass 를 껐을 때의 V: 아래가 평평함
    internal const val FLAT = 1070.0
    internal const val SOFT_DRY = 0.9775                         // 저음을 나눴을 때 앞 단을 그냥 지나가는 원음 (원본대로 0.2 dB 작음)
    // Bass Comp: V 의 저음을 좌우 더해 152 Hz 아래로 들음 → 문턱을 넘은 만큼 × 노브 값이 다이오드로 축전기를 채우고 (옆 축전기와 주고받으며) 천천히 샘 (1/초).
    // 저항 = v / (1 − v). 원본은 64칸(0 ~ 63)으로 끊어 내림 → 평균 반 칸 낮춘 매끄러운 값
    internal const val HEAR = 37.673
    internal const val EAR = 151.8
    internal const val THRESHOLD = 0.9719
    internal const val RISE = 36.15
    internal const val SHARE = 10.51
    internal const val SHARE_BACK = 10.02
    internal const val HALF_STEP = 1.0 / 128
    internal const val MOST = 63.0 / 64
    internal fun leak(comp: Double) = 12.149 + 1.887 * comp
    internal val POLES = T.POLES.map { Cx(it[0], it[1]) }
    /** 보통 음악의 50Hz 근처 크기 (저음 컴프레서가 누르는 만큼을 어림할 때) */
    private const val BASS_DB = -25.0

    /** Drive 노브 → 필터로 들어가는 크기 (배수 / dB) */
    internal fun drive(v: Double) = curve(T.DRIVE, (v + 100) / 2)
    fun driveDb(v: Double) = 20 * log10(drive(v))

    /** (x, y) 점을 이은 선, 밖은 끝 값 */
    private fun interp(v: Double, x: DoubleArray, y: DoubleArray): Double {
        if (v <= x[0]) return y[0]
        for (i in 1 until x.size) if (v < x[i]) return y[i - 1] + (y[i] - y[i - 1]) * (v - x[i - 1]) / (x[i] - x[i - 1])
        return y.last()
    }
    /** 노브 0~100 → 곡선 값 */
    internal fun curve(t: DoubleArray, v: Double): Double {
        val at = v / 100 * (t.size - 1); val i = min(at.toInt(), t.size - 2)
        return t[i] + (t[i + 1] - t[i]) * (at - i)
    }
    /** 곡선 값 → 노브 (정수로) */
    private fun knob(t: DoubleArray, y: Double) = if (y > 0) round(100 * find(t, y) / (t.size - 1)) else 0.0
    /** 커지는 표에서 v 의 자리 (줄 번호, 소수). 밖은 끝, 같은 값이 둘이면 (거기서 표가 갈라짐) 뒤쪽 */
    internal fun find(x: DoubleArray, v: Double): Double {
        if (v < x[0]) return 0.0
        for (i in 1 until x.size) if (v < x[i]) return i - 1 + (v - x[i - 1]) / (x[i] - x[i - 1])
        return x.size - 1.0
    }
    /** 표 두 줄 사이 (at: 줄 번호, 소수) */
    internal fun mix(t: Array<DoubleArray>, at: Double): DoubleArray {
        val i = min(at.toInt(), t.size - 2)
        return DoubleArray(t[0].size) { t[i][it] + (t[i + 1][it] - t[i][it]) * (at - i) }
    }
    /** Bass Comp 노브 → 문턱을 넘은 만큼에 곱하는 값 (열 배씩 커지는 곡선이라 눈금 사이는 로그로) */
    internal fun comp(v: Double): Double {
        val c = T.COMP; val at = v / 100 * (c.size - 1)
        if (at < 1) return c[1] * at
        val i = min(at.toInt(), c.size - 2)
        return c[i] * (c[i + 1] / c[i]).pow(at - i)
    }
    /** 원본 안에서의 s (Hz, 쌍선형) */
    internal fun s(f: Double, rate: Double = RATE) = Cx(0.0, rate / PI * tan(PI * min(f, 0.46875 * rate) / rate))

    /** 밴드패스 (가운데가 0dB) — 디에서가 씀 */
    internal fun band(f0: Double, q: Double, fs: Double): DoubleArray {
        val w = 2 * PI * min(f0, 0.45 * fs) / fs; val a = sin(w) / (2 * q); val n = 1 + a
        return doubleArrayOf(a / n, 0.0, -a / n, -2 * cos(w) / n, (1 - a) / n)
    }

    /** 50Hz 근처가 이 크기(dB)인 소리가 이어질 때 컴프레서의 저항 (차는 만큼 = 새는 만큼이 되는 자리) */
    private fun press(v: VitalShape, level: Double): Double {
        val s = s(50.0); val k = comp(v.p.bassComp); val ear = Cx(EAR) / (s + EAR)
        val amp = 2 * HEAR * 10.0.pow(level / 20) * (ear * ear).abs() * (if (v.p.split) v.first(50.0).abs() else v.drive)
        val wave = DoubleArray(32) { amp * sin(PI * (it + 0.5) / 64) }
        fun ohm(x: Double) = max(0.0, x - HALF_STEP).let { it / (1 - it) }
        var lo = 0.0; var hi = MOST + HALF_STEP
        repeat(24) {
            val x = (lo + hi) / 2; val seen = v.pressedBass(s, ohm(x)).abs()
            if (RISE * wave.sumOf { max(0.0, k * max(0.0, it * seen - THRESHOLD) - x) } / wave.size > leak(k) * x) lo = x else hi = x
        }
        return ohm(lo)
    }

    /** 같은 쪽 크기 응답 (dB, 음량 맞춤 · 좌우 넓히기 빼고). level: 이 크기(dB)의 저음에서 컴프레서가 누르는 만큼 넣음 */
    fun responseDb(settings: VitalSettings, freqs: DoubleArray, level: Double? = null): DoubleArray {
        val p = settings.live(); val v = VitalShape(p)
        if (v.amount <= 0 && v.lcGain <= 0 && !p.split) return DoubleArray(freqs.size)
        val ohm = if (level != null && p.bassComp > 0 && v.amount > 0) press(v, level) else null
        return DoubleArray(freqs.size) { i ->
            val f = freqs[i]; val s = s(f)
            var y = v.main(f) { if (ohm == null) v.openBass(it) else v.pressedBass(it, ohm) } * (s * s) / (s * s + s * (3 / 0.58) + 9.0)       // 뒤는 입력단의 3 Hz 고역통과
            if (p.split) y *= v.first(f)
            20 * log10(y.abs() + 1e-12)
        }
    }

    /** 저장된 값의 눈금 판 (PC vital.REV). 4 = Drive 도 원본 방식, 3 = 원본의 응답 · 노브 곡선 (Drive 는 배음 양) */
    const val REV = 4
    /** 예전 눈금(2판)으로 저장된 값 → 소리가 가장 비슷한 지금 눈금 (PC vital._from_rev2 와 같은 값) */
    fun fromRev2(p: VitalSettings): VitalSettings {
        val o = p.clean(); val rest = 1 - 0.72 * o.process / 100                           // 예전엔 Process 만큼 중역을 줄이고 뒤에서 음량을 맞췄음
        return o.copy(
            process = knob(T.PROCESS, (1 - rest) / rest / 1.927),
            bass = round(interp(o.bass, doubleArrayOf(-100.0, -90.0, -80.0, -70.0, -60.0, -50.0, -40.0, -30.0, -20.0, -10.0, 0.0, 10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 100.0),
                doubleArrayOf(-100.0, -78.0, -57.0, -47.0, -38.0, -29.0, -20.0, -12.0, -2.0, 6.0, 11.0, 15.0, 21.0, 28.0, 38.0, 58.0, 100.0, 100.0))),
            bassComp = round(interp(o.bassComp, doubleArrayOf(0.0, 5.0, 10.0, 20.0, 30.0, 40.0, 50.0, 70.0, 100.0), doubleArrayOf(0.0, 4.0, 10.0, 15.0, 18.0, 21.0, 27.0, 75.0, 100.0))),
            midHi = round(interp(o.midHi, doubleArrayOf(1000.0, 2000.0, 2500.0, 3000.0, 4000.0, 5000.0, 6000.0, 7000.0, 8000.0, 10000.0, 14000.0, 22000.0),
                doubleArrayOf(1400.0, 1600.0, 1700.0, 1800.0, 2100.0, 2700.0, 5000.0, 6500.0, 7400.0, 7600.0, 8000.0, 8000.0)) / 100) * 100,
            lcGain = knob(T.LC_KNOB, 0.92 * o.lcGain / 100 / (if (o.midHiOn) rest else 1.0) / 1.2216),
            expander = knob(T.WIDE, 0.65 * o.expander / 100))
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
    fun wideDb(p: VitalSettings) = 20 * log10(1 + curve(T.WIDE, p.live().expander))

    /** 프리앰프를 볼 자리: PC 격자의 끝(20186Hz)까지, 그 위는 끝 값으로 (Mid-Hi 를 아주 높이면 20kHz 위가 크게 솟지만 거기엔 들리는 소리가 없음) */
    internal val PEAK_GRID = DoubleArray(Eq.PREAMP_GRID.size) { min(Eq.PREAMP_GRID[it], 20186.0) }

    /**
     * Vital 때문에 프리앰프를 얼마나 더 내려야 0dB 를 안 넘는지 (0 이상, PC auto_preamp_db 와 같은 규칙).
     * curves: 채널마다의 EQ 크기 (dB, Eq.PREAMP_GRID 위, 프리앰프 빼고. 다른 DSP 의 곡선을 더한 것이면 base 에 EQ 만의 꼭대기) · preamp: 지금 프리앰프 (저음 컴프레서가 보는 크기)
     */
    fun headroomDb(settings: VitalSettings, curves: List<DoubleArray>, preamp: Double, base: Double = max(0.0, curves.maxOf { it.max() })): Double {
        val trim = trimDb(settings); val wide = wideDb(settings)
        val p = settings.live()
        var h = 0.0
        // 프리앰프를 내리면 저음 컴프레서가 덜 눌러서 다시 커짐 → 멈출 때까지
        repeat(if (p.bassComp > 0) 8 else 1) {
            val v = responseDb(settings, PEAK_GRID, level = preamp - h)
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

/** 나란히 더하는 필터: 앞의 탭 셋 + 2차 단들 (b0 b1 b2 a1 a2) */
private class Bank(val tap: DoubleArray, val sec: List<DoubleArray>) {
    /** 들어온 것이 바로 나가는 몫 (탭을 하나만 쓰는 것에서) */
    val now get() = tap[0] + sec.sumOf { it[0] }
}

/** (n2·s² + n1·s + n0) / (d2·s² + d1·s + d0) 를 쌍선형으로 (s 는 Hz) */
private fun bilinear(n2: Double, n1: Double, n0: Double, d2: Double, d1: Double, d0: Double, fs: Double): DoubleArray {
    val g = fs / PI; val a = d2 * g * g + d1 * g + d0
    return doubleArrayOf((n2 * g * g + n1 * g + n0) / a, 2 * (n0 - n2 * g * g) / a, (n2 * g * g - n1 * g + n0) / a, 2 * (d0 - d2 * g * g) / a, (d2 * g * g - d1 * g + d0) / a)
}

/**
 * 응답 → 디지털 필터 (PC Vital.cpp 의 Fit 과 같음). 극은 정해 두고 나머지(탭 셋 · 극마다의 몫)를 가중 최소제곱으로 (QR).
 * 귀에는 크기만 같으면 되므로 아주 작은 지연(12 µs 까지)을 같이 풀고, 그다음 위상은 맞춘 필터의 것을 따라가며 크기만 다시 맞춤.
 */
private class Fitter(private val fs: Double) {
    private val poles = ArrayList<Cx>()

    /** 원본의 극(Hz) → z. 켤레는 위쪽만, 나이퀴스트를 살짝 넘는 것은 조금 안으로, 한참 넘거나 금방 사라지는 것은 버림 */
    fun pole(p: Cx, rate: Double = Vital.RATE) {
        if (p.im < 0) return
        val k = p * (PI / rate); val c = (k + 1.0) / (k * -1.0 + 1.0)
        var r = exp(ln(c.abs()) * rate / fs); var t = atan2(c.im, c.re) * rate / fs
        if (r < 0.1 || t > 1.3 * PI) return
        if (t > 0.97 * PI) { r = min(r, 0.95); t = 0.97 * PI }
        poles += if (t > 0) polar(r, t) else Cx(r)
    }
    /** s² + a·s + b 의 근 */
    fun pair(a: Double, b: Double, unit: Double, rate: Double = Vital.RATE) { for (q in roots(a, b)) pole(q * unit, rate) }

    /** phase: 비어 있으면 어긋난 위상을 적어 줌, 차 있으면 그대로 따라감 (서로 더할 필터끼리). knee: 이 위는 덜 중요 */
    fun fit(phase: ArrayList<Cx>, knee: Double = 1e9, want: (Double) -> Cx): Bank {
        val all = (if (fs < 60000) poles + listOf(Cx(-0.5), Cx(-0.85), polar(0.8, 2.9)) else poles).sortedBy { it.im == 0.0 }      // 켤레 먼저
        val m = 140; val top = min(20300.0, 0.46 * fs); val end = 0.499 * fs; val from = min(5000.0, 0.25 * fs)
        val n = 3 + all.sumOf { if (it.im != 0.0) 2L else 1L }.toInt()
        val q = Array(n) { DoubleArray(2 * m) }; val r = Array(n) { DoubleArray(n) }
        val y = DoubleArray(2 * m); val slide = DoubleArray(2 * m); val v = DoubleArray(n); val w = DoubleArray(m); val turn = DoubleArray(m)
        val h = Array(m) { i ->
            val f = if (i < 100) 3 * (end / 3).pow(i / 99.0) else from + (min(end, 24000.0) - from) * (i - 100) / 39
            val x = want(f); turn[i] = 2 * PI * f * 1e-6
            w[i] = (if (f <= top) 1.0 else 0.02) / (x.abs() + 0.03) / (1 + f / knee)
            val z = polar(1.0, -2 * PI * f / fs); var k = 0
            fun put(c: Cx) { q[k][i] = w[i] * c.re; q[k][m + i] = w[i] * c.im; k++ }
            put(Cx(1.0)); put(z); put(z * z)
            for (p in all) {
                val a = Cx(1.0) / (p * z * -1.0 + 1.0)
                if (p.im != 0.0) { val b = Cx(1.0) / (p.conj() * z * -1.0 + 1.0); val d = a - b; put(a + b); put(Cx(-d.im, d.re)) } else put(a)
            }
            x
        }
        fun dot(a: DoubleArray, b: DoubleArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }
        fun off(a: DoubleArray, b: DoubleArray, s: Double) { for (i in a.indices) a[i] -= s * b[i] }
        val size = DoubleArray(n) { sqrt(dot(q[it], q[it])) }
        for (k in 0 until n) {
            r[k][k] = sqrt(dot(q[k], q[k]))
            val same = r[k][k] < 1e-9 * size[k]                   // 앞의 것들과 겹치는 극 → 안 씀
            for (i in 0 until 2 * m) q[k][i] = if (same) 0.0 else q[k][i] / r[k][k]
            if (same) r[k][k] = 1.0
            for (j in k + 1 until n) { r[k][j] = dot(q[k], q[j]); off(q[j], q[k], r[k][j]) }
        }
        val first = phase.isEmpty()
        var late = 0.0                                            // µs
        for (pass in (if (first) 0 else 3)..3) {
            for (i in 0 until m) {
                val c = h[i] * w[i] * (if (first) polar(1.0, turn[i] * late) else phase[i])
                y[i] = c.re; y[m + i] = c.im; slide[i] = -c.im * turn[i]; slide[m + i] = c.re * turn[i]
            }
            for (k in 0 until n) { v[k] = dot(q[k], y); off(y, q[k], v[k]); off(slide, q[k], dot(q[k], slide)) }
            if (pass < 3) late = (late - dot(slide, y) / (dot(slide, slide) + 1e-12)).coerceIn(-12.0, 12.0)
        }
        if (first) repeat(12) {
            y.fill(0.0)
            for (k in 0 until n) off(y, q[k], -v[k])
            phase.clear()
            for (i in 0 until m) {
                val g = Cx(y[i], y[m + i]).let { it * (1 / (it.abs() + 1e-30)) }; val a = h[i].abs()
                y[i] = w[i] * a * g.re; y[m + i] = w[i] * a * g.im
                phase += g * h[i].conj() * (1 / (a + 1e-30))
            }
            for (k in 0 until n) v[k] = dot(q[k], y)
        }
        for (k in n - 1 downTo 0) { for (j in k + 1 until n) v[k] -= r[k][j] * v[j]; v[k] /= r[k][k] }
        val sec = ArrayList<DoubleArray>(); var k = 3; var i = 0
        while (i < all.size) {
            val p = all[i]
            if (p.im != 0.0) sec += doubleArrayOf(2 * v[k], -2 * (v[k] * p.re + v[k + 1] * p.im), 0.0, -2 * p.re, p.re * p.re + p.im * p.im)
            else {                                                // 실수극은 둘씩 묶음
                val two = i + 1 < all.size; val p2 = if (two) all[i + 1].re else 0.0; val v2 = if (two) v[k + 1] else 0.0
                sec += doubleArrayOf(v[k] + v2, -(v[k] * p2 + v2 * p.re), 0.0, -(p.re + p2), p.re * p2); i++
            }
            k += 2; i++
        }
        return Bank(doubleArrayOf(v[0], v[1], v[2]), sec)
    }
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

/** Bank 하나를 돌림 */
private class Lane(private val b: Bank) {
    private val z = DoubleArray(b.sec.size * 2)
    private var x1 = 0.0; private var x2 = 0.0
    fun run(src: DoubleArray, dst: DoubleArray, n: Int) {
        val t0 = b.tap[0]; val t1 = b.tap[1]; val t2 = b.tap[2]
        for (i in 0 until n) { val v = src[i]; dst[i] = t0 * v + t1 * x1 + t2 * x2; x2 = x1; x1 = v }
        for (k in b.sec.indices) {
            val c = b.sec[k]; val b0 = c[0]; val b1 = c[1]; val b2 = c[2]; val a1 = c[3]; val a2 = c[4]
            var z1 = z[2 * k]; var z2 = z[2 * k + 1]
            for (i in 0 until n) { val v = src[i]; val y = b0 * v + z1; z1 = b1 * v - a1 * y + z2; z2 = b2 * v - a2 * y; dst[i] += y }
            z[2 * k] = z1; z[2 * k + 1] = z2
        }
        clean()
    }
    /** 다음 입력이 0 이면 나올 값 (탭을 하나만 쓰는 것에서) */
    fun peek(): Double { var y = 0.0; var k = 0; while (k < z.size) { y += z[k]; k += 2 }; return y }
    fun push(v: Double) {
        for (k in b.sec.indices) {
            val c = b.sec[k]; val y = c[0] * v + z[2 * k]
            z[2 * k] = c[1] * v - c[3] * y + z[2 * k + 1]
            z[2 * k + 1] = c[2] * v - c[4] * y
        }
    }
    fun clean() { for (k in z.indices) if (abs(z[k]) < 1e-30) z[k] = 0.0 }
}

/**
 * Vital DSP 처리 (PC engine/core/Vital.cpp 를 그대로 옮김, 48kHz 스테레오 · 배음은 2배 샘플레이트에서).
 * levelDb: PC 는 프리앰프가 걸린 '뒤'의 소리를 처리하는데 폰은 프리앰프가 뒤(컨볼루션 IR)에 있음
 *   → 소리가 levelDb 만큼 작게 들어온 것처럼 배음 · 저음 컴프레서를 맞춤 (선형 부분은 상관없음). PC 와 같은 소리가 되게.
 */
class VitalProcessor(settings: VitalSettings, levelDb: Double = 0.0, gainDb: Double = Vital.trimDb(settings), fs: Double = 48000.0,
                     linear: Boolean = false) : BlockFx {
    /** soft: 앞 단, main: 뒤 단 (컴프레서가 있으면 저음 저항이 닫혔을 때), round: 배음에 거는 필터 */
    private class Channel(soft: Bank?, main: Bank?, circuit: Banks?, round: DoubleArray, fs: Double) {
        val d = DoubleArray(CHUNK)
        val rumble = Sos(bilinear(1.0, 0.0, 0.0, 1.0, 3 / 0.58, 9.0, fs))      // 입력단의 3 Hz 고역통과
        val soft = soft?.let(::Lane); val main = main?.let(::Lane); val circuit = circuit?.let(::Circuit)
        val up = HalfBand(10, 0.03); val down = HalfBand(10, 0.03); val round = Sos(round); val dc = Sos(bilinear(0.0, 1.0, 0.0, 0.0, 1.0, 5.2, fs))
    }
    /** 저음 컴프레서의 길: 저항 앞, 저항이 보는 임피던스, 저항 뒤, 듣는 닫힌 저음, 저항을 지나온 저음이 나가는 길 */
    private class Banks(val into: Bank, val load: Bank, val out: Bank, val heard: Bank, val tail: Bank)
    private class Circuit(b: Banks) {
        val into = Lane(b.into); val load = Lane(b.load); val out = Lane(b.out); val tail = Lane(b.tail)
        val front = DoubleArray(CHUNK); val back = DoubleArray(CHUNK)          // 저항 앞의 신호, 저항을 지나온 저음
    }

    private val p = settings.live()
    private val shape = VitalShape(p)
    private val gain = 10.0.pow(gainDb.coerceIn(-60.0, 30.0) / 20)
    private val wide = Vital.curve(VitalTables.WIDE, p.expander)
    private val on = shape.amount > 0 || shape.lcGain > 0
    private val warm = p.harmonicsOn && !linear && (on || wide > 0 || p.split)  // 걸리는 게 없으면 원음 그대로
    // 저음 컴프레서: 듣는 배수, 노브 값, 샘 (1/초), 한 샘플 (초), 제어 전압 (축전기 둘)
    private val hear = Vital.HEAR * shape.rear * 10.0.pow(levelDb / 20)
    private val comp = Vital.comp(p.bassComp)
    private val leak = Vital.leak(comp)
    private val step = 1 / fs
    private var volt = 0.0
    private var slow = 0.0
    private val heard: Lane?
    private val loadNow: Double                                   // 임피던스 · 저항 뒤를 바로 지나가는 몫
    private val outNow: Double
    private val ear = Sos(bilinear(0.0, 0.0, Vital.EAR * Vital.EAR, 1.0, 2 * Vital.EAR, Vital.EAR * Vital.EAR, fs))
    // 배음 = 나가는 소리의 제곱 · 세제곱 계수, 3차가 접히기 직전의 크기
    private val even: Double
    private val odd: Double
    private val limit: Double
    private val ch: Array<Channel>
    private val t = DoubleArray(CHUNK * 2); private val u = DoubleArray(CHUNK * 2)

    init {
        require(fs == 48000.0)
        val soft = if (p.split) Fitter(fs).run {
            pair(VitalTables.SOFT_TOP[0], VitalTables.SOFT_TOP[1], 1e4); pair(VitalTables.SOFT_TOP[2], VitalTables.SOFT_TOP[3], 1e4)
            Vital.POLES.forEach { pole(it) }
            fit(ArrayList()) { shape.first(it) }
        } else null
        val phase = ArrayList<Cx>()                               // 저항을 지나온 저음과 더하는 짝이라 같은 위상으로
        var main = if (on) design(if (p.bassOn) Vital.POLES else listOf(Cx(-Vital.FLAT)), phase, fs) { shape.openBass(it) } else null
        val circuit = if (p.bassComp > 0 && shape.amount > 0 && !linear) {
            val b = shape.bass; val h = VitalTables.HIGH; val r = VitalTables.RING
            fun part(k: Int, ring: Boolean) = Bank(doubleArrayOf(b[k], 0.0, 0.0), listOf(bilinear(0.0, b[k + 1], b[k + 2], 1.0, b[0], b[1], fs),
                bilinear(0.0, b[k + 3] + b[k + 4], b[k + 3] * h[1] + b[k + 4] * h[0], 1.0, h[0] + h[1], h[0] * h[1], fs)) +
                (if (ring) listOf(bilinear(0.0, b[k + 5], b[k + 6], 1.0, r[0], r[1], fs)) else emptyList()))
            main = design(roots(b[0], b[1]) + roots(r[0], r[1]) + listOf(Cx(-h[0]), Cx(-h[1])), phase, fs) { shape.shutBass(it) }
            Banks(part(VitalShape.IN, false), part(VitalShape.LOAD, false), part(VitalShape.OUT, true), part(VitalShape.SHUT, true), Fitter(fs).run {
                if (p.midHiOn) pair(shape.mid[0], shape.mid[1], 1e4)
                fit(phase, 200.0) { (if (p.midHiOn) shape.top(Vital.s(it)) else Cx(1.0)) * -shape.amount }
            })
        } else null
        heard = circuit?.let { Lane(it.heard) }; loadNow = circuit?.load?.now ?: 0.0; outNow = circuit?.out?.now ?: 0.0

        val g = 10.0.pow(levelDb / 20)
        val at = if (p.split) ((2 * p.bass - 100 - p.soft) / 100).coerceIn(-1.0, 1.0) else if (p.bassOn) p.bass / 100 else 0.0
        val much = p.process / 100; val by = abs(at)
        even = (0.0012 + much * by * (if (at > 0) 0.005046 else 0.00351) + 0.00064 * p.expander / 100) * g                 // 늘 있는 것 + Process 와 Bass 노브(Soft, Tight)만큼 + Expander 만큼
        odd = (0.00018 + much * by * (if (at > 0) 0.01448 else 0.038)) * g * g
        limit = 1 / sqrt(3 * odd)                                 // 원본은 이보다 큰 소리에서 3차가 접힘 → 거기서 멈춤
        val cut = if (p.split) 0.0 else 0.905 * by; val a = cut / (1 - cut); val b = a * (0.0108 + 0.0286 * by.pow(6))      // 배음은 Bass 노브만큼 5.2 kHz 근처가 조금 줄어듦
        val f = 5175.9; val q = 0.444
        val round = bilinear(1.0, q * f, f * f, 1 + b, (1 + a) * q * f, f * f, fs)
        ch = Array(2) { Channel(soft, main, circuit, round, fs) }
    }

    /** 뒤 단 전체를 필터 하나로 */
    private fun design(low: List<Cx>, phase: ArrayList<Cx>, fs: Double, bass: (Cx) -> Cx) = Fitter(fs).run {
        val m = shape.mid; val l = shape.lc; val k = shape.lcShift
        if (shape.amount > 0) {
            if (p.midHiOn) {
                pair(m[0], m[1], 1e4)
                if (abs(m[2] - m[0]) > 1e-9) pair(m[2], m[3], 1e4)     // P 와 T 의 극이 같은 자리도 있음
                pole(Cx(-Vital.TOP_POLE * 1e4))
            } else pole(Cx(-Vital.FLAT))
            low.forEach { pole(it) }
        }
        if (shape.lcGain > 0) { pole(Cx(-l[5] * k), Vital.RATE / 2); pair(l[2] * k, l[3] * k * k, 1.0, Vital.RATE / 2) }
        fit(phase) { shape.main(it, bass) }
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
        if (on || p.split) for (c in ch) {
            for (i in 0 until n) c.d[i] = c.rumble.run(c.d[i])
            c.rumble.clean()
            c.soft?.let { it.run(c.d, t, n); t.copyInto(c.d, 0, 0, n) }
        }
        if (heard != null) press(n)
        if (on) for (c in ch) {
            c.main!!.run(c.d, t, n); t.copyInto(c.d, 0, 0, n)
            c.circuit?.let { it.tail.run(it.back, t, n); for (i in 0 until n) c.d[i] += t[i]; it.load.clean(); it.out.clean() }
        }
        if (wide > 0) {                                           // 좌우가 다른 만큼을 반대쪽에 뒤집어서 (합 = 그대로라 모노 호환)
            val l = ch[0].d; val r = ch[1].d
            for (i in 0 until n) { val s = wide * (l[i] - r[i]); l[i] += s; r[i] -= s }
        }
        if (warm) for (c in ch) {
            c.up.up(c.d, t, n)
            for (i in 0 until 2 * n) { val v = t[i].coerceIn(-limit, limit); t[i] = v * v * (even - odd * v) }
            c.down.down(t, u, n)
            for (i in 0 until n) c.d[i] += c.dc.run(c.round.run(u[i]))
            c.round.clean(); c.dc.clean()
        }
        if (gain != 1.0) for (c in ch) for (i in 0 until n) c.d[i] *= gain
    }

    /** 저음 컴프레서. 저항 하나를 좌우가 같이 씀 (소리가 좌우로 흔들리지 않게): 더한 저음을 듣고 같이 움직임 */
    private fun press(n: Int) {
        val l = ch[0].circuit!!; val r = ch[1].circuit!!
        l.into.run(ch[0].d, l.front, n); r.into.run(ch[1].d, r.front, n)
        for (i in 0 until n) t[i] = ch[0].d[i] + ch[1].d[i]
        heard!!.run(t, u, n)
        for (i in 0 until n) {
            val v = (volt - Vital.HALF_STEP).coerceIn(0.0, Vital.MOST); val flow = (1 - v) / (v + (1 - v) * loadNow)              // 1 / (저항 + 임피던스)
            val push = comp * max(0.0, abs(ear.run(u[i] + through(l, i, flow) + through(r, i, flow))) * hear - Vital.THRESHOLD)
            val rise = if (push > volt) step * Vital.RISE else 0.0
            volt = (volt + step * Vital.SHARE * slow + rise * push) / (1 + step * (leak + Vital.SHARE) + rise)
            slow = (slow + step * Vital.SHARE_BACK * volt) / (1 + step * Vital.SHARE_BACK)
        }
        ear.clean()
        if (volt < 1e-9) { volt = 0.0; slow = 0.0 }
    }

    /** 저항을 지나온 저음 */
    private fun through(c: Circuit, i: Int, flow: Double): Double {
        val amp = (c.front[i] - c.load.peek()) * flow; val y = c.out.peek() + outNow * amp
        c.load.push(amp); c.out.push(amp); c.back[i] = y
        return y
    }

    private companion object {
        const val CHUNK = 64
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
