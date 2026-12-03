package com.ddalkkak.eq.tune

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.dsp.Fitting
import com.ddalkkak.eq.dsp.Fr
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * 개인화 (내 귀 vs 더미 귀) — PC app/core/calibration.py · bandmatch.py · sweep.py 와 같은 규칙.
 * 대역 노이즈 크기 비교: 기준(1kHz, 초고역은 8kHz) vs 테스트 대역. 평균 귀라면 같은 크기로 들리게 미리 맞춰 틀고
 * 사용자가 '어느 쪽이 큰지' 답함 → 테스트 레벨 x → 필터 게인.
 */
object Loud {
    private val ISO_F = doubleArrayOf(20.0, 25.0, 31.5, 40.0, 50.0, 63.0, 80.0, 100.0, 125.0, 160.0, 200.0, 250.0, 315.0, 400.0,
        500.0, 630.0, 800.0, 1000.0, 1250.0, 1600.0, 2000.0, 2500.0, 3150.0, 4000.0, 5000.0, 6300.0, 8000.0, 10000.0, 12500.0)
    private val ISO_AF = doubleArrayOf(0.532, 0.506, 0.480, 0.455, 0.432, 0.409, 0.387, 0.367, 0.349, 0.330, 0.315, 0.301, 0.288,
        0.276, 0.267, 0.259, 0.253, 0.250, 0.246, 0.244, 0.243, 0.243, 0.243, 0.242, 0.242, 0.245, 0.254, 0.271, 0.301)
    private val ISO_LU = doubleArrayOf(-31.6, -27.2, -23.0, -19.1, -15.9, -13.0, -10.3, -8.1, -6.2, -4.5, -3.1, -2.0, -1.1, -0.4,
        0.0, 0.3, 0.5, 0.0, -2.7, -4.1, -1.0, 1.7, 2.5, 1.2, -2.1, -7.1, -11.2, -10.7, -3.1)
    private val ISO_TF = doubleArrayOf(78.5, 68.7, 59.5, 51.1, 44.0, 37.5, 31.5, 26.5, 22.1, 17.9, 14.4, 11.4, 8.6, 6.2, 4.4, 3.0,
        2.2, 2.4, 3.5, 1.7, -1.3, -4.2, -6.0, -5.4, -1.5, 6.0, 12.6, 13.9, 12.3)
    private val LX = DoubleArray(ISO_F.size) { log10(ISO_F[it]) }

    /** 원음 전체 레벨(dB SPL) 가정 — PC LISTEN_LEVELS */
    val LISTEN_LEVELS = linkedMapOf("작게" to 65.0, "보통" to 75.0, "크게" to 85.0)
    const val REF_BELOW_LISTEN_DB = 15.0
    const val REF_DBFS = -30.0
    const val REF_FC = 1000.0

    private fun iso(f: Double): DoubleArray {
        val lf = log10(f.coerceIn(ISO_F.first(), ISO_F.last()))
        return doubleArrayOf(Fr.interp(lf, LX, ISO_AF), Fr.interp(lf, LX, ISO_LU), Fr.interp(lf, LX, ISO_TF))
    }

    fun phonAt(f: Double, spl: Double): Double {
        val (af, lu, tf) = iso(f).let { Triple(it[0], it[1], it[2]) }
        val a = (0.4 * 10.0.pow((spl + lu) / 10 - 9)).pow(af)
        val b = (0.4 * 10.0.pow((tf + lu) / 10 - 9)).pow(af)
        return 40 * log10(max(a - b + 0.005135, 1e-12)) + 94
    }

    fun splForPhon(f: Double, phon: Double): Double {
        val (af, lu, tf) = iso(f).let { Triple(it[0], it[1], it[2]) }
        val a = 4.47e-3 * (10.0.pow(0.025 * phon) - 1.15) + (0.4 * 10.0.pow((tf + lu) / 10 - 9)).pow(af)
        return 10 / af * log10(a) - lu + 94
    }

    /** 곡선(dB, GRID)의 1/3옥타브 파워 평균 */
    fun bandMeanDb(curve: DoubleArray, fc: Double): Double {
        val lo = fc / 2.0.pow(1.0 / 6); val hi = fc * 2.0.pow(1.0 / 6)
        var s = 0.0; var n = 0
        for (i in Fr.GRID.indices) if (Fr.GRID[i] >= lo && Fr.GRID[i] <= hi) { s += 10.0.pow(curve[i] / 10); n++ }
        return 10 * log10(s / n)
    }

    /** 테스트 노이즈를 기준보다 몇 dB 크게 틀어야 평균 귀에 같은 크기인지. field: 음장 기준 레벨 곡선 (보정 결과 − DF) */
    fun predictedOffsetDb(field: DoubleArray, testFc: Double, refSpl: Double, refFc: Double = REF_FC): Double {
        val eRef = bandMeanDb(field, refFc); val eTest = bandMeanDb(field, testFc)
        val p = phonAt(refFc, refSpl)
        val lt = splForPhon(testFc, p)
        return (lt - refSpl) - (eTest - eRef)
    }

    /** 밴드에서 x dB 바뀌게 하는 필터 게인 (셸프는 밴드에서 일부만 걸려서 더 커짐) */
    fun filterGainFor(kind: FilterType, fc: Double, q: Double, testFc: Double, x: Double, lim: Pair<Double, Double> = -12.0 to 12.0): Double {
        fun band(g: Double) = bandMeanDb(Fitting.chainDb(listOf(Filter(kind, fc, g, q))), testFc)
        var lo = lim.first; var hi = lim.second
        if (x >= band(hi)) return hi
        if (x <= band(lo)) return lo
        repeat(40) { val mid = (lo + hi) / 2; if (band(mid) < x) lo = mid else hi = mid }
        return (lo + hi) / 2
    }
}

data class CalStep(
    val key: String, val title: String, val kind: FilterType, val fc: Double, val q: Double,
    val lo: Double, val hi: Double, val band: Double, val ref: Double = 1000.0,
    val steps: List<Double> = listOf(3.0, 2.0, 1.0), val rough: Boolean = false,
    val movable: Boolean = false, val optional: Boolean = false, val fixedOrder: Boolean = false,
)

object Calib {
    val NEIGHBOR_CHAIN = listOf("3.5k", "6k", "8k", "10k")
    const val NEIGHBOR_MAX_DIFF_DB = 6.0
    const val AIR_BOOST_MAX_DB = 4.0
    const val AIR_PREAMP_NOTE_DB = 2.0
    const val EAR_SUM_LIMIT_DB = 6.0
    const val EAR_BOOST_LIMIT_DB = 3.0
    val HIGH_BAND = 2500.0 to 14000.0
    val HIGH_KEYS = setOf("6k", "8k", "10k")
    const val FILL_MIN_CUT_DB = 2.0
    const val FILL_MAX_DB = 6.0
    const val FILL_MIN_OCT = 0.15
    val FILL_BAND = 4000.0 to 13000.0
    /** 초고역은 소리가 작게 들려서 두 소리 다 이만큼 크게 (예측도 같이) */
    val LEVEL_UP_DB = mapOf("air" to 6.0)
    const val UNCERTAIN_DB = 2.0
    const val PASS2_START_LIM = 7.0
    val PASS2_STARTS = listOf(-3.0, -2.0, 2.0, 3.0)
    const val AUTO_KEEP_DB = 0.5

    val STEPS: List<CalStep> = listOf(
        CalStep("3.5k", "이어 게인 3.5kHz", FilterType.PK, 3500.0, 1.4, -6.0, 3.0, band = 3500.0),
        CalStep("6k", "고역 피크 6kHz", FilterType.PK, 6000.0, 2.5, -6.0, 3.0, band = 6000.0, movable = true),
        CalStep("8k", "고역 피크 8kHz", FilterType.PK, 8000.0, 2.5, -6.0, 3.0, band = 8000.0, movable = true),
        CalStep("10k", "고역 피크 10kHz", FilterType.PK, 10000.0, 2.0, -6.0, 3.0, band = 10000.0, movable = true),
        CalStep("fill", "AutoEQ 컷 되돌리기", FilterType.PK, 8000.0, 2.5, 0.0, 0.0, band = 8000.0, optional = true),
        CalStep("air", "초고역 (12kHz~)", FilterType.HSC, Targets.AIR_FC, Targets.AIR_Q, -4.0, AIR_BOOST_MAX_DB,
            band = 12500.0, ref = 8000.0, steps = listOf(2.0), rough = true, fixedOrder = true),
    )

    fun limitToNeighbors(key: String, value: Double, gains: Map<String, Double>): Double {
        val i = NEIGHBOR_CHAIN.indexOf(key)
        if (i < 0) return value
        var v = value
        for (j in listOf(i - 1, i + 1)) if (j in NEIGHBOR_CHAIN.indices) {
            val n = gains[NEIGHBOR_CHAIN[j]] ?: 0.0
            v = min(max(v, n - NEIGHBOR_MAX_DIFF_DB), n + NEIGHBOR_MAX_DIFF_DB)
        }
        return v
    }

    fun movedStep(st: CalStep, fc: Double) = st.copy(fc = fc, band = fc, title = "고역 피크 %.1fkHz".format(fc / 1000).replace(".0kHz", "kHz"))

    fun fillStep(st: CalStep, fill: Triple<Double, Double, Double>) =
        st.copy(fc = fill.first, q = fill.second, band = fill.first, hi = fill.third, title = "AutoEQ 컷 되돌리기 %.1fkHz".format(fill.first / 1000))

    /** 스윕으로 옮긴 피크 + 단계 위치 + 기기 보정 → 되돌리기 후보 (fc, Q, 상한) */
    fun fillCandidate(moved: List<Double>, positions: List<Double>, deviceFit: List<Filter>, maxOct: Double = Sweep.MAX_MOVE_OCT): Triple<Double, Double, Double>? {
        if (moved.isEmpty()) return null
        var best: Filter? = null
        for (f in deviceFit) {
            if (!(f.enabled && f.type == FilterType.PK && f.gain <= -FILL_MIN_CUT_DB && f.fc in FILL_BAND.first..FILL_BAND.second)) continue
            if (moved.minOf { abs(log2(it / f.fc)) } > maxOct) continue
            if ((positions + moved).minOf { abs(log2(it / f.fc)) } < FILL_MIN_OCT) continue
            if (best == null || f.gain < best.gain) best = f
        }
        val b = best ?: return null
        return Triple(b.fc, b.q, Math.rint(min(-b.gain, FILL_MAX_DB) * 10) / 10)
    }

    /**
     * 여러 바퀴 결과 → (쓸 값, 불확실, 뺀 바퀴, 규칙). PC tab_calibration.combine_detail 과 같음.
     */
    data class Combined(val x: Double, val unc: Boolean, val dropped: Int?, val rule: String)

    fun combine(trials: Map<Int, Double>): Combined {
        val xs = trials.values.toList()
        if (xs.isEmpty()) return Combined(0.0, false, null, "")
        val spread = xs.max() - xs.min()
        if (spread <= UNCERTAIN_DB + 1e-9) return Combined(xs.average(), false, null, if (xs.size > 1) "평균" else "1바퀴 값")
        if (xs.size >= 3) {
            val med = median(xs)
            val drop = trials.keys.maxWith(compareBy({ abs(trials.getValue(it) - med) }, { it }))
            val rest = trials.filterKeys { it != drop }.values
            if (rest.max() - rest.min() <= UNCERTAIN_DB + 1e-9) return Combined(rest.average(), false, drop, "${drop}바퀴가 혼자 튀어서 빼고 평균")
        }
        if (xs.min() < 0 && 0 < xs.max()) return Combined(0.0, true, null, "방향이 달라 0")
        return Combined(xs.minBy { abs(it) }, true, null, "많이 달라 작은 쪽")
    }

    fun median(v: List<Double>): Double { val s = v.sorted(); val n = s.size; return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2 }
}

/** 개인화 값: 단계 키 → dB, 옮긴 중심 주파수, AutoEQ 컷 되돌리기 후보 */
data class EarOffsets(
    val gains: Map<String, Double> = emptyMap(),
    val fc: Map<String, Double> = emptyMap(),
    val fill: Triple<Double, Double, Double>? = null,
) {
    fun active(st: CalStep) = !st.optional || fill != null

    fun step(st: CalStep): CalStep {
        if (st.optional) return if (fill != null) Calib.fillStep(st, fill) else st
        val f = fc[st.key]
        return if (f != null && st.movable && abs(f - st.fc) >= 1) Calib.movedStep(st, f) else st
    }

    private fun raw(keys: Set<String>? = null, skip: Set<String> = emptySet()): List<Pair<CalStep, Double>> =
        Calib.STEPS.filter { (keys == null || it.key in keys) && it.key !in skip && active(it) && abs(gains[it.key] ?: 0.0) >= 0.05 }
            .map { step(it) to (gains[it.key] ?: 0.0) }

    /** 고역 피크 합계가 한도를 넘으면 줄이는 비율 (1 = 그대로). trebleRel: 고음 셸프의 타겟 기준 조정값 */
    fun highScale(trebleRel: Double = 0.0): Double {
        val items = raw(Calib.HIGH_KEYS)
        if (items.isEmpty()) return 1.0
        val idx = Fr.GRID.indices.filter { Fr.GRID[it] > Calib.HIGH_BAND.first && Fr.GRID[it] < Calib.HIGH_BAND.second }
        val r0 = Fitting.chainDb(items.map { (st, g) -> Filter(st.kind, st.fc, g, st.q) })
        val r = DoubleArray(idx.size) { r0[idx[it]] }
        val base = if (abs(trebleRel) >= 0.05) Fitting.chainDb(listOf(Filter(FilterType.HSC, Targets.TREBLE_FC, trebleRel, Targets.TREBLE_Q)))
            .let { b -> DoubleArray(idx.size) { b[idx[it]] } } else DoubleArray(idx.size)
        val upLim = max(Calib.EAR_BOOST_LIMIT_DB, base.max())
        for (i in 0..100) {
            val k = 1.0 - i / 100.0
            var mx = Double.NEGATIVE_INFINITY; var mn = Double.POSITIVE_INFINITY
            for (j in r.indices) { mx = max(mx, base[j] + k * r[j]); mn = min(mn, k * r[j]) }
            if (mx <= upLim + 1e-6 && mn >= -Calib.EAR_SUM_LIMIT_DB - 1e-6) return k
        }
        return 0.0
    }

    fun applied(key: String, trebleRel: Double = 0.0): Double {
        val g = gains[key] ?: 0.0
        return if (key in Calib.HIGH_KEYS) g * highScale(trebleRel) else g
    }

    fun filters(skip: Set<String> = emptySet(), trebleRel: Double = 0.0): List<Filter> {
        val k = highScale(trebleRel)
        return raw(skip = skip).map { (st, g) ->
            val v = if (st.key in Calib.HIGH_KEYS && k < 1.0) g * k else g
            Filter(st.kind, st.fc, Math.rint(v * 10) / 10, st.q)
        }
    }

    fun toJson(): JSONObject = JSONObject().put("gains", JSONObject(gains)).put("fc", JSONObject(fc))

    companion object {
        fun fromJson(gains: JSONObject?, fc: JSONObject?): EarOffsets = EarOffsets(
            gains?.keys()?.asSequence()?.associateWith { gains.getDouble(it) } ?: emptyMap(),
            fc?.keys()?.asSequence()?.associateWith { fc.getDouble(it) } ?: emptyMap(),
        )
    }
}

// ---------------- 계단 ----------------
interface Stair {
    val done: Boolean
    val rounds: Int
    fun choose(which: String)
    fun finish()
    fun canUndo(): Boolean
    fun undo(): Boolean
    val result: Double
}

/** '현재값 vs 이웃' A/B (PC calibration.Staircase) */
class Staircase(lo: Double, hi: Double, start: Double = 0.0, steps: List<Double> = listOf(3.0, 2.0, 1.0),
                private val maxRounds: Int = 14, private val rng: Random = Random.Default) : Stair {
    val lo = lo; val hi = hi
    var x = start.coerceIn(lo, hi); private set
    private val stepsL = steps
    private var sMax = steps[0]
    var L = lo; var H = hi
    var d = 1
    override var rounds = 0; private set
    override var done = false; private set
    var neighbor = x; private set
    var pair = x to x; private set
    var step = steps[0]; private set
    private val snaps = ArrayList<List<Any>>()

    init { makePair() }

    private fun ok(n: Double): Boolean { val e = 1e-9; return n in lo - e..hi + e && n in L - e..H + e }
    private fun find(dir: Int): Double? = stepsL.firstOrNull { s -> s <= sMax + 1e-9 && ok(x + dir * s) }

    fun makePair() {
        if (rounds >= maxRounds) done = true
        var s: Double? = null
        if (!done) {
            s = find(d)
            if (s == null) { d = -d; s = find(d) }
            if (s == null) done = true
        }
        if (done) { neighbor = x; pair = x to x; return }
        step = s!!
        neighbor = Math.rint((x + d * s) * 1000) / 1000
        pair = if (rng.nextDouble() < 0.5) x to neighbor else neighbor to x
    }

    val valueA get() = pair.first
    val valueB get() = pair.second

    private fun state() = listOf(x, sMax, L, H, d, rounds, pair, neighbor, step, done)

    override fun choose(which: String) {
        if (done) return
        snaps += state()
        rounds++
        val n = neighbor; val s = step
        val mid = (x + n) / 2
        if (which == "same") {
            x = Math.rint(mid * 1000) / 1000
            L = max(L, mid - s / 2); H = min(H, mid + s / 2)
            val smaller = stepsL.filter { it < s - 1e-9 }
            if (smaller.isEmpty()) done = true else sMax = smaller[0]
        } else {
            val picked = if (which == "A") pair.first else pair.second
            if (abs(picked - n) < 1e-9) {
                if (d > 0) L = max(L, mid) else H = min(H, mid)
                x = n
            } else {
                if (d > 0) H = min(H, mid) else L = max(L, mid)
                d = -d
            }
        }
        makePair()
    }

    override fun finish() { if (!done) { snaps += state(); done = true } }
    override fun canUndo() = snaps.isNotEmpty()

    @Suppress("UNCHECKED_CAST")
    override fun undo(): Boolean {
        val s = snaps.removeLastOrNull() ?: return false
        x = s[0] as Double; sMax = s[1] as Double; L = s[2] as Double; H = s[3] as Double; d = s[4] as Int
        rounds = s[5] as Int; pair = s[6] as Pair<Double, Double>; neighbor = s[7] as Double; step = s[8] as Double; done = s[9] as Boolean
        return true
    }

    override val result: Double get() = Math.rint(x * 10) / 10
}

/** 테스트 레벨 x 를 움직이며 '같은 크기' 점 찾기 (PC bandmatch.BandStaircase) */
class BandStaircase(val lo: Double = -9.0, val hi: Double = 9.0, start: Double = 0.0, private val maxRounds: Int = 14,
                    steps: List<Double> = listOf(3.0, 2.0, 1.0), private val recheckSame: Boolean = true) : Stair {
    private val stepsL = steps
    var x = start.coerceIn(lo, hi); private set
    private val start0 = x
    private var sameAt: Double? = null
    private var L: Double? = null
    private var H: Double? = null
    override var rounds = 0; private set
    var step = steps[0]; private set
    override var done = false; private set
    private var final: Double? = null
    private val snaps = ArrayList<List<Any?>>()

    private fun state() = listOf(x, L, H, rounds, step, done, final, sameAt)

    private fun next(d: Int): Double? = stepsL.firstOrNull { s ->
        val n = x + d * s
        n in lo - 1e-9..hi + 1e-9 && (L == null || n > L!! + 1e-9) && (H == null || n < H!! - 1e-9)
    }

    /** which: 'high' (테스트가 더 큼) | 'low' (기준이 더 큼) | 'same' */
    override fun choose(which: String) {
        if (done) return
        snaps += state()
        rounds++
        if (which == "same") {
            val mirror = Math.rint(-start0 * 1000) / 1000
            if (recheckSame && rounds == 1 && abs(start0) > 1e-9 && sameAt == null && mirror in lo - 1e-9..hi + 1e-9) {
                sameAt = x; x = mirror; return
            }
            final = if (sameAt != null && rounds == 2) (sameAt!! + x) / 2 else x
            done = true
            return
        }
        val d = if (which == "high") -1 else 1
        if (d < 0) H = if (H == null) x else min(H!!, x) else L = if (L == null) x else max(L!!, x)
        val s = next(d)
        if (s == null || rounds >= maxRounds) {
            done = true
            final = if (L != null && H != null) (L!! + H!!) / 2 else x
            return
        }
        step = s
        x = Math.rint((x + d * s) * 1000) / 1000
    }

    override fun finish() { if (!done) { snaps += state(); final = x; done = true } }
    override fun canUndo() = snaps.isNotEmpty()

    override fun undo(): Boolean {
        val s = snaps.removeLastOrNull() ?: return false
        x = s[0] as Double; L = s[1] as Double?; H = s[2] as Double?; rounds = s[3] as Int; step = s[4] as Double
        done = s[5] as Boolean; final = s[6] as Double?; sameAt = s[7] as Double?
        return true
    }

    override val result: Double get() = Math.rint((final ?: x) * 2) / 2
}

/** 위·아래에서 출발하는 계단 두 개를 무작위로 번갈아 (PC PairedBandStaircase) */
class PairedBandStaircase(lo: Double = -9.0, hi: Double = 9.0, start: Double = 0.0, steps: List<Double> = listOf(2.0),
                          spread: Double = 2.0, maxRounds: Int = 10, private val rng: Random = Random.Default) : Stair {
    val start = start.coerceIn(lo, hi)
    val tracks = listOf(1, -1).map { d ->
        BandStaircase(lo, hi, (this.start + d * spread).coerceIn(lo, hi), maxRounds, steps, recheckSame = false)
    }
    private val order = ArrayList<Int>()
    private val finished = ArrayList<List<Int>>()
    private var forcedDone = false
    var cur = rng.nextInt(2); private set

    val x: Double get() = tracks[cur].x
    override val rounds: Int get() = order.count { it >= 0 }
    override val done: Boolean get() = forcedDone || tracks.all { it.done }

    private fun pickNext() {
        val left = tracks.indices.filter { !tracks[it].done }
        if (left.isNotEmpty()) cur = left[rng.nextInt(left.size)]
    }

    override fun choose(which: String) {
        if (done) return
        order += cur
        tracks[cur].choose(which)
        pickNext()
    }

    override fun finish() {
        val open = tracks.indices.filter { !tracks[it].done }
        open.forEach { tracks[it].finish() }
        finished += open
        order += -1
    }

    override fun canUndo() = order.isNotEmpty()

    override fun undo(): Boolean {
        val i = order.removeLastOrNull() ?: return false
        if (i < 0) {
            val open = finished.removeLast()
            open.forEach { tracks[it].undo() }
            if (open.isNotEmpty()) cur = open[0]
        } else {
            tracks[i].undo(); cur = i
        }
        forcedDone = false
        return true
    }

    override val result: Double get() = Math.rint((tracks[0].result + tracks[1].result) / 2 * 2) / 2
}

// ---------------- 공진 위치 찾기 (스윕) ----------------
object Sweep {
    const val LO = 4000.0; const val HI = 13000.0
    const val RATE = 0.11
    val SWEEP_S: Double = Math.rint(log2(HI / LO) / RATE * 10) / 10
    const val PASSES = 3
    const val VOTE_MIN = 2
    const val GAP_S = 1.5; const val TAIL_S = 0.5; const val FADE_S = 0.05
    const val REACTION_S = 0.3
    const val MERGE_OCT = 0.15
    const val MAX_MOVE_OCT = 0.4
    const val MIN_SPACING_OCT = 0.2
    private val OCT = log2(HI / LO)
    private val R = OCT / SWEEP_S

    fun totalS() = PASSES * SWEEP_S + (PASSES - 1) * GAP_S + TAIL_S

    /** 재생 시각 → (회차 1~, 주파수). 쉬는 구간이면 null */
    fun freqAt(t: Double): Pair<Int, Double>? {
        if (t < 0) return null
        val period = SWEEP_S + GAP_S
        val k = (t / period).toInt()
        if (k >= PASSES) return null
        val t1 = t - k * period
        if (t1 >= SWEEP_S) return null
        return (k + 1) to LO * 2.0.pow(R * t1)
    }

    fun passAt(t: Double) = min((max(t, 0.0) / (SWEEP_S + GAP_S)).toInt() + 1, PASSES)

    /** level(f) = 그 주파수 사인의 디지털 RMS(dB). [올라가기][쉼] × PASSES 모노 */
    fun signal(level: (Double) -> Double, sr: Int = 48000): FloatArray {
        val n = (sr * SWEEP_S).toInt()
        val k = R * ln(2.0)
        val fs = DoubleArray(80) { LO * (HI / LO).pow(it / 79.0) }
        val lfs = DoubleArray(80) { ln(fs[it]) }
        val lv = DoubleArray(80) { level(fs[it]) }
        val m = (sr * FADE_S).toInt()
        val s = FloatArray(n) { i ->
            val t = i.toDouble() / sr
            val f = LO * exp(k * t)
            val amp = kotlin.math.sqrt(2.0) * 10.0.pow(Fr.interp(ln(f), lfs, lv) / 20)
            var v = kotlin.math.sin(2 * Math.PI * LO * (exp(k * t) - 1) / k) * amp
            if (i < m) v *= 0.5 - 0.5 * kotlin.math.cos(Math.PI * i / (m - 1))
            if (i >= n - m) v *= 0.5 - 0.5 * kotlin.math.cos(Math.PI * (n - 1 - i) / (m - 1))
            v.toFloat()
        }
        val gap = (sr * GAP_S).toInt(); val tail = (sr * TAIL_S).toInt()
        val out = FloatArray(PASSES * n + (PASSES - 1) * gap + tail)
        for (p in 0 until PASSES) s.copyInto(out, p * (n + gap))
        return out
    }

    /** 누른 위치들(회차, 주파수) → 공진 위치 (낮은 순) */
    fun estimate(marks: List<Pair<Int, Double>>): List<Double> {
        val lag = 2.0.pow(R * REACTION_S)
        val pts = marks.map { (p, f) -> f / lag to p }.sortedWith(compareBy({ it.first }, { it.second }))
        val groups = ArrayList<MutableList<Pair<Double, Int>>>()
        for ((f, p) in pts) if (groups.isNotEmpty() && log2(f / groups.last().last().first) <= MERGE_OCT) groups.last() += f to p else groups += mutableListOf(f to p)
        val out = ArrayList<Double>()
        for (g in groups) {
            val per = g.groupBy({ it.second }, { it.first })
            if (per.size < VOTE_MIN) continue
            val vals = per.values.map { v -> exp(v.map { ln(it) }.average()) }
            out += exp(Calib.median(vals.map { ln(it) }))
        }
        return out
    }

    /** 찾은 위치를 가까운 단계에 하나씩 → {키: 새 중심} */
    fun assign(found: List<Double>, steps: List<Pair<String, Double>>): Map<String, Double> {
        data class P(val dist: Double, val i: Int, val key: String)
        val pairs = found.flatMapIndexed { i, f -> steps.mapNotNull { (k, fc) -> val d = abs(log2(f / fc)); if (d <= MAX_MOVE_OCT) P(d, i, k) else null } }
            .sortedWith(compareBy({ it.dist }, { it.i }, { it.key }))
        val out = LinkedHashMap<String, Pair<Double, Double>>()
        val used = HashSet<Int>()
        for (p in pairs) {
            if (p.key in out || p.i in used) continue
            out[p.key] = Math.rint(found[p.i] / 50) * 50 to p.dist
            used += p.i
        }
        while (true) {
            val cur = steps.map { (k, fc) -> (out[k]?.first ?: fc) to k }
            var bad: String? = null
            for (j in 0 until cur.size - 1) {
                val (fa, ka) = cur[j]; val (fb, kb) = cur[j + 1]
                if (log2(fb / fa) < MIN_SPACING_OCT) {
                    val moved = listOf(ka, kb).filter { it in out }
                    if (moved.isEmpty()) break
                    bad = moved.maxBy { out.getValue(it).second }
                    break
                }
            }
            if (bad == null) {
                val dflt = steps.toMap()
                return out.filter { (k, v) -> abs(v.first - dflt.getValue(k)) >= 50 }.mapValues { it.value.first }
            }
            out.remove(bad)
        }
    }
}
