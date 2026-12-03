package com.ddalkkak.eq.tune

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.dsp.Fitting
import com.ddalkkak.eq.dsp.Fr
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log2

/**
 * 타겟 — PC app/core/targets.py 와 같은 규칙.
 * 내장 파일: assets/targets/<장비>/<종류>/ 의 txt (PC assets/targets 그대로).
 * 타겟 = 기준 곡선 + 틸트 + 선호도 필터 3개 (저음 LSC 164 / 고음 HSC 4304 / 3k PK).
 * 5128 은 DF 로 만든 Harman 2025 MoA 평균·C1~C4 가 맨 앞.
 */
object Targets {
    val RIGS = listOf("5128", "GRAS", "711")
    val KINDS = listOf("IEM", "HP")
    val KIND_LABELS = mapOf("IEM" to "이어폰", "HP" to "헤드폰")

    const val BASS_FC = 164.0; const val BASS_Q = 0.4
    const val TREBLE_FC = 4304.0; const val TREBLE_Q = 0.41
    const val MID_FC = 3000.0; const val MID_Q = 2.0
    const val AIR_FC = 12000.0; const val AIR_Q = 0.71

    val MOA_AVG = Pref(5.6, -1.8, 0.0)
    const val MOA_NAME = "Harman 2025 MoA Average"

    /** (이름, DF 대비 저음/고음/3k, 설명) */
    val MOA_FAMILY: List<Triple<String, Pref, String>> = listOf(
        Triple(MOA_NAME, MOA_AVG, "청취자 36명 평균 · DF 대비 저음 +5.6 / 고음 -1.8"),
        Triple("C1 저음 조금 적게·고음 조금 어둡게", Pref(4.2, -3.4, 0.0),
            "청취자 36% · 평균 대비 저음 -1.4 / 고음 -1.6 (DF 대비 저음 +4.2 / 고음 -3.4)"),
        Triple("C2 저음 적게·고음 밝게", Pref(2.0, 0.0, 0.0),
            "청취자 31% · 평균 대비 저음 -3.6 / 고음 +1.8 (DF 대비 저음 +2.0 / 고음 0)"),
        Triple("C3 저음 많이·고음 밝게", Pref(8.6, 0.0, 0.0),
            "청취자 16.5% · 평균 대비 저음 +3.0 / 고음 +1.8 (DF 대비 저음 +8.6 / 고음 0)"),
        Triple("C4 저음 많이·고음 어둡게", Pref(9.0, -4.8, 0.0),
            "청취자 16.5% · 평균 대비 저음 +3.4 / 고음 -3.0 (DF 대비 저음 +9.0 / 고음 -4.8)"),
    )

    const val DEFAULT_TILT = -1.0
    val TILT_RANGE = -3.0..1.0
    const val TARGET_LEVEL_DB = 5.6
    const val TILT_PIVOT_HZ = 1000.0

    val BOUNDS_MOA = mapOf("bass" to (2.0 to 9.0), "treble" to (-5.0 to 2.0), "mid" to (-2.0 to 2.0))
    val BOUNDS_DF = mapOf("bass" to (0.0 to 9.0), "treble" to (-5.0 to 2.0), "mid" to (-2.0 to 2.0))
    val BOUNDS_FIXED = mapOf("bass" to (-3.5 to 3.5), "treble" to (-3.5 to 3.5), "mid" to (-2.0 to 2.0))

    fun tiltCurve(tilt: Double): DoubleArray = DoubleArray(Fr.GRID.size) { tilt * log2(Fr.GRID[it] / TILT_PIVOT_HZ) }

    private fun cleanName(stem: String, kind: String): String {
        var n = stem
        if (n.lowercase().endsWith(" target")) n = n.dropLast(" target".length)
        for (pre in listOf("$kind ", "IEM ", "HP ")) if (n.startsWith(pre)) n = n.drop(pre.length)
        return n
    }

    /**
     * files: (장비, 종류) → 파일 이름 목록. read: 경로(targets/장비/종류/파일) → 텍스트.
     * PC scan_targets 와 같은 순서·이름 (사용자 타겟 폴더는 폰에 없음).
     */
    fun scan(files: (String, String) -> List<String>, read: (String) -> String): Map<Pair<String, String>, List<TargetSpec>> {
        val family = MOA_FAMILY.map { it.first }.toSet()
        val out = LinkedHashMap<Pair<String, String>, List<TargetSpec>>()
        for (rig in RIGS) for (kind in KINDS) {
            var specs = files(rig, kind).filter { it.endsWith(".txt") && !it.lowercase().startsWith("readme") }.sorted().map { f ->
                val name = cleanName(f.removeSuffix(".txt"), kind)
                val low = " ${name.lowercase()} "
                TargetSpec(rig, kind, name, "targets/$rig/$kind/$f", " df " in low && "warm" !in low, read = read)
            }
            specs = specs.filter { "warm" !in it.name.lowercase() && it.name !in family }
                .sortedWith(compareBy({ !it.isDf }, { it.name.lowercase() }))
            if (rig == "5128") {
                specs.firstOrNull { it.isDf }?.let { df ->
                    specs = MOA_FAMILY.map { (n, v, tip) -> TargetSpec(rig, kind, n, df.path, true, isMoa = true, preset = v, tooltip = tip, read = read) } + specs
                }
            }
            out[rig to kind] = specs
        }
        return out
    }

    // ---------- 점 편집 (고무줄 방식) ----------
    const val POINT_TAIL_MIN_OCT = 1.0
    const val POINT_TAIL_MAX_OCT = 1.5
    const val POINT_TAIL_MAX_SLOPE = 5.0

    fun tailWidthOct(g: Double) = (abs(g) * PI / (2 * POINT_TAIL_MAX_SLOPE)).coerceIn(POINT_TAIL_MIN_OCT, POINT_TAIL_MAX_OCT)

    /** 점 [(Hz, 타겟 대비 dB)] → 타겟에 더할 곡선 (PCHIP 기울기 + 반코사인 꼬리) */
    fun editOffset(points: List<Pair<Double, Double>>?): DoubleArray {
        val out = DoubleArray(Fr.GRID.size)
        if (points.isNullOrEmpty()) return out
        val pts = points.sortedBy { it.first }
        val xs = DoubleArray(pts.size) { log2(pts[it].first) }
        val gs = DoubleArray(pts.size) { pts[it].second }
        val x = DoubleArray(Fr.GRID.size) { log2(Fr.GRID[it]) }
        if (xs.size > 1) {
            val d = pchipSlopes(xs, gs)
            d[0] = 0.0; d[d.size - 1] = 0.0
            for (i in x.indices) {
                if (x[i] < xs[0] || x[i] > xs.last()) continue
                var k = 0
                while (k < xs.size - 2 && x[i] > xs[k + 1]) k++
                val h = xs[k + 1] - xs[k]
                val t = (x[i] - xs[k]) / h
                val h00 = 2 * t * t * t - 3 * t * t + 1; val h10 = t * t * t - 2 * t * t + t
                val h01 = -2 * t * t * t + 3 * t * t; val h11 = t * t * t - t * t
                out[i] = h00 * gs[k] + h10 * h * d[k] + h01 * gs[k + 1] + h11 * h * d[k + 1]
            }
        }
        for ((x0, g, side) in listOf(Triple(xs[0], gs[0], -1), Triple(xs.last(), gs.last(), 1))) {
            val w = tailWidthOct(g)
            for (i in x.indices) {
                val t = (x[i] - x0) * side / w
                if (t >= 0 && t < 1) out[i] = g * 0.5 * (1 + cos(PI * t))
            }
        }
        return out
    }

    /** scipy PchipInterpolator 의 점 기울기 (안쪽 점: 가중 조화 평균, 부호가 바뀌면 0) */
    internal fun pchipSlopes(x: DoubleArray, y: DoubleArray): DoubleArray {
        val n = x.size
        val h = DoubleArray(n - 1) { x[it + 1] - x[it] }
        val m = DoubleArray(n - 1) { (y[it + 1] - y[it]) / h[it] }
        val d = DoubleArray(n)
        if (n == 2) { d[0] = m[0]; d[1] = m[0]; return d }
        for (k in 1 until n - 1) {
            if (m[k - 1] == 0.0 || m[k] == 0.0 || (m[k - 1] > 0) != (m[k] > 0)) { d[k] = 0.0; continue }
            val w1 = 2 * h[k] + h[k - 1]; val w2 = h[k] + 2 * h[k - 1]
            d[k] = (w1 + w2) / (w1 / m[k - 1] + w2 / m[k])
        }
        fun edge(h0: Double, h1: Double, m0: Double, m1: Double): Double {
            var dd = ((2 * h0 + h1) * m0 - h0 * m1) / (h0 + h1)
            if (Math.signum(dd) != Math.signum(m0)) dd = 0.0
            else if (Math.signum(m0) != Math.signum(m1) && abs(dd) > abs(3 * m0)) dd = 3 * m0
            return dd
        }
        d[0] = edge(h[0], h[1], m[0], m[1])
        d[n - 1] = edge(h[n - 2], h[n - 3], m[n - 2], m[n - 3])
        return d
    }

    // ---------- 취향 후보 ----------
    const val PRESET_MERGE_DB = 1.0

    fun presetLevels(values: List<Double>): List<Double> {
        val out = ArrayList<MutableList<Double>>()
        for (v in values.sorted()) if (out.isNotEmpty() && v - out.last().last() < PRESET_MERGE_DB) out.last() += v else out += mutableListOf(v)
        return out.map { Math.rint(it.sum() / it.size * 100) / 100 }
    }

    fun levelAt(levels: List<Double>, idx: Double): Double {
        val lo = idx.toInt(); val hi = minOf(lo + 1, levels.size - 1); val t = idx - lo
        return levels[lo] * (1 - t) + levels[hi] * t
    }
}

data class Pref(val bass: Double = 0.0, val treble: Double = 0.0, val mid: Double = 0.0) {
    fun clamped(b: Map<String, Pair<Double, Double>>) = Pref(bass.coerceIn(b.getValue("bass").first, b.getValue("bass").second),
        treble.coerceIn(b.getValue("treble").first, b.getValue("treble").second), mid.coerceIn(b.getValue("mid").first, b.getValue("mid").second))

    fun filters(): List<Filter> = listOf(
        Filter(FilterType.LSC, Targets.BASS_FC, r2(bass), Targets.BASS_Q),
        Filter(FilterType.HSC, Targets.TREBLE_FC, r2(treble), Targets.TREBLE_Q),
        Filter(FilterType.PK, Targets.MID_FC, r2(mid), Targets.MID_Q),
    )

    operator fun minus(o: Pref) = Pref(r2(bass - o.bass), r2(treble - o.treble), r2(mid - o.mid))
    fun toJson(): JSONObject = JSONObject().put("bass", bass).put("treble", treble).put("mid", mid)

    companion object {
        fun r2(v: Double) = Math.rint(v * 100) / 100
        fun fromJson(o: JSONObject?) = if (o == null) Pref() else Pref(o.optDouble("bass", 0.0), o.optDouble("treble", 0.0), o.optDouble("mid", 0.0))
    }
}

class TargetSpec(
    val rig: String, val kind: String, val name: String, val path: String, val isDf: Boolean,
    val isMoa: Boolean = false, val preset: Pref = Pref(), val tooltip: String = "",
    private val read: (String) -> String,
) {
    val tiltLocked: Boolean get() = isMoa
    val defaultTilt: Double get() = if (isDf && !isMoa) Targets.DEFAULT_TILT else 0.0
    fun defaultPref(): Pref = if (isMoa) preset else Pref()
    fun bounds() = if (isMoa) Targets.BOUNDS_MOA else if (isDf) Targets.BOUNDS_DF else Targets.BOUNDS_FIXED

    private var cached: DoubleArray? = null

    /** GRID 위 곡선. DF 가 아니면 300Hz~3kHz 평균을 5.6dB 로 맞춤 */
    fun curve(): DoubleArray {
        cached?.let { return it }
        var c = Fr.loadText(read(path))
        if (!isDf) {
            val m = Fr.bandMean(c, 300.0, 3000.0)
            c = DoubleArray(c.size) { c[it] - m + Targets.TARGET_LEVEL_DB }
        }
        cached = c
        return c
    }

    val modeLabel: String get() = when {
        isMoa -> "5128 DF + 저음 %+.1f / 고음 %+.1f (틸트 없음)".format(preset.bass, preset.treble)
        isDf -> "DF + 틸트 + 선호도 필터"
        else -> "고정 타겟 + 틸트"
    }

    override fun toString() = "$rig/$kind/$name"
}

/** 화면 그래프용: 측정 + 보정 → 결과 */
fun chainOnGrid(fs: List<Filter>): DoubleArray = Fitting.chainDb(fs)
