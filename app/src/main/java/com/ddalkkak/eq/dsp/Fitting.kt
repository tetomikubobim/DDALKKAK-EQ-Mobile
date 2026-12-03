package com.ddalkkak.eq.dsp

import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 측정치 → 타겟 자동 보정 (AutoEQ, PEQ 피팅) — PC app/core/fitting.py 와 같은 규칙.
 * 최적화만 다름: PC 는 scipy least_squares(trf), 폰은 범위 안 Levenberg-Marquardt (같은 잔차·범위·벌점).
 * 그래서 필터 숫자는 조금 다를 수 있고, 보정 결과(오차)가 PC 와 같은 수준인지를 golden 테스트로 확인.
 */
data class AutoEqSettings(
    val fLo: Double = 20.0, val fHi: Double = 8000.0,
    val gLo: Double = -12.0, val gHi: Double = 12.0,
    val qLo: Double = 0.5, val qHi: Double = 3.0,
    val nFilters: Int = 10,
) {
    fun sanitized(): AutoEqSettings {
        val fl = fLo.coerceIn(20.0, 19000.0)
        val fh = fHi.coerceIn(fl * 2, 20000.0)
        val ql = qLo.coerceIn(0.1, 10.0)
        return AutoEqSettings(fl, fh, gLo.coerceIn(-30.0, -0.5), gHi.coerceIn(0.5, 30.0), ql,
            qHi.coerceIn(ql + 0.05, 20.0), nFilters.coerceIn(Fitting.MIN_FILTERS, Fitting.MAX_FILTERS))
    }

    fun toJson(): JSONObject = JSONObject().put("f_lo", fLo).put("f_hi", fHi).put("g_lo", gLo).put("g_hi", gHi)
        .put("q_lo", qLo).put("q_hi", qHi).put("n_filters", nFilters)

    companion object {
        fun fromJson(o: JSONObject?): AutoEqSettings {
            if (o == null) return AutoEqSettings()
            val d = AutoEqSettings()
            return AutoEqSettings(o.optDouble("f_lo", d.fLo), o.optDouble("f_hi", d.fHi), o.optDouble("g_lo", d.gLo),
                o.optDouble("g_hi", d.gHi), o.optDouble("q_lo", d.qLo), o.optDouble("q_hi", d.qHi),
                o.optInt("n_filters", d.nFilters)).sanitized()
        }
    }
}

class FitResult(
    val filters: List<Filter>,
    val errorBefore: Double,
    val errorAfter: Double,
    val measurementAligned: DoubleArray,
    val target: DoubleArray,
)

object Fitting {
    const val HIGH_Q_MAX = 2.0
    const val HIGH_BOOST_MAX = 6.0
    const val NARROW_BOOST_MAX = 3.0
    private const val RAMP_LO = 1000.0; private const val RAMP_HI = 2000.0
    private const val NARROW_LO = 40.0; private const val NARROW_HI = 60.0
    const val BROAD_FRAC = 0.5
    private const val SHELF_Q_LO = 0.4; private const val SHELF_Q_HI = 1.0
    const val GAIN_REG = 0.3
    const val SUB_BOOST_MAX = 6.0
    private const val SUB_FULL = 40.0; private const val SUB_FREE = 80.0
    const val CAP_PENALTY = 6.0
    const val MERGE_OCT = 1.0 / 12
    const val RETRY_BLOCK_OCT = 1.0 / 3
    const val MIN_FILTERS = 3
    const val MAX_FILTERS = 30
    const val AUTOEQ_SAFE_HI = 8000.0
    const val OUTSIDE_WEIGHT = 0.5

    private val G = Fr.GRID
    private val LG = Fr.LOG_GRID

    private fun ramp(a: Double, b: Double) = DoubleArray(G.size) { ((LG[it] - log10(a)) / (log10(b) - log10(a))).coerceIn(0.0, 1.0) }

    fun qMax(fc: Double, s: AutoEqSettings): Double {
        val hi = min(HIGH_Q_MAX, s.qHi)
        if (fc <= 5000) return s.qHi
        if (fc >= 8000) return hi
        val t = (log10(fc) - log10(5000.0)) / (log10(8000.0) - log10(5000.0))
        return s.qHi + (hi - s.qHi) * t
    }

    fun weights(s: AutoEqSettings): DoubleArray {
        val r = ramp(8000.0, 12000.0)
        return DoubleArray(G.size) { i ->
            val f = G[i]
            var w = if (f < 30) 0.5 else 1.0
            w *= 1 - 0.7 * r[i]
            if (f < s.fLo || f > s.fHi) w = OUTSIDE_WEIGHT
            if (f > 18000) w = 0.0
            w
        }
    }

    fun inside(s: AutoEqSettings) = BooleanArray(G.size) { G[it] >= s.fLo && G[it] <= s.fHi }

    private fun highBoostCap(s: AutoEqSettings): DoubleArray {
        val t = ramp(RAMP_LO, RAMP_HI)
        return DoubleArray(G.size) { s.gHi + (min(HIGH_BOOST_MAX, s.gHi) - s.gHi) * t[it] }
    }

    private fun smoothCorrection(e: DoubleArray): DoubleArray {
        val s6 = Fr.smooth(e, 6.0); val s4 = Fr.smooth(e, 4.0); val s3 = Fr.smooth(e, 3.0)
        val t1 = ramp(1500.0, 2500.0); val t2 = ramp(6000.0, 10000.0)
        return DoubleArray(e.size) { s6[it] * (1 - t1[it]) + s4[it] * t1[it] * (1 - t2[it]) + s3[it] * t2[it] }
    }

    /** 기기 보정이 각 주파수에서 올릴 수 있는 최대 (PC boost_cap) */
    fun boostCap(s: AutoEqSettings, extra: DoubleArray?, base: DoubleArray?, pref: DoubleArray?): DoubleArray {
        val t = ramp(SUB_FULL, SUB_FREE)
        val hb = highBoostCap(s)
        return DoubleArray(G.size) { i ->
            val total = s.gHi - (extra?.get(i) ?: 0.0)
            val sub = SUB_BOOST_MAX + (s.gHi - SUB_BOOST_MAX) * t[i]
            var fill = min(hb[i], sub)
            if (base != null) fill += base[i] * t[i]
            if (pref != null) fill -= max(pref[i], 0.0) * (1 - t[i])
            min(total, fill)
        }
    }

    fun desiredCorrection(measure: DoubleArray, target: DoubleArray, s: AutoEqSettings,
                          extra: DoubleArray? = null, base: DoubleArray? = null, pref: DoubleArray? = null): DoubleArray {
        var e = smoothCorrection(DoubleArray(G.size) { target[it] - measure[it] })
        val broad = Fr.smooth(Fr.medianFilter(e, (Fr.POINTS_PER_OCT / BROAD_FRAC).toInt() or 1), 3.0)
        val t = ramp(NARROW_LO, NARROW_HI)
        val cap = boostCap(s, extra, base, pref)
        val fadeHi = DoubleArray(G.size) { (1 - (LG[it] - log10(s.fHi)) / log10(2.0.pow(1.0 / 3))).coerceIn(0.0, 1.0) }
        val fadeLo = DoubleArray(G.size) { (1 - (log10(s.fLo) - LG[it]) / log10(2.0.pow(1.0 / 3))).coerceIn(0.0, 1.0) }
        e = DoubleArray(G.size) { i ->
            val narrow = broad[i] + NARROW_BOOST_MAX + (1 - t[i]) * 100.0
            var v = min(e[i], max(narrow, min(e[i], 0.0)))
            v = v.coerceIn(s.gLo, s.gHi)
            v = min(v, cap[i])
            if (extra != null) v = max(v, s.gLo - extra[i])
            v * min(fadeHi[i], fadeLo[i])
        }
        return e
    }

    fun weightedRms(x: DoubleArray, w: DoubleArray): Double {
        var sw = 0.0; var s = 0.0
        for (i in x.indices) if (w[i] > 0) { sw += w[i]; s += w[i] * x[i] * x[i] }
        return if (sw <= 0) 0.0 else sqrt(s / sw)
    }

    // ---------------- 빠른 응답 계산 (GRID 고정) ----------------
    private val C1 = DoubleArray(G.size) { cos(2 * PI * G[it] / Biquad.FS) }
    private val S1 = DoubleArray(G.size) { sin(2 * PI * G[it] / Biquad.FS) }
    private val C2 = DoubleArray(G.size) { cos(4 * PI * G[it] / Biquad.FS) }
    private val S2 = DoubleArray(G.size) { sin(4 * PI * G[it] / Biquad.FS) }

    private fun respInto(type: FilterType, fc: Double, gain: Double, q: Double, out: DoubleArray) {
        if (abs(gain) < 1e-9) { out.fill(0.0); return }
        val c = Biquad.coeffs(Filter(type, fc, gain, q))
        for (i in out.indices) {
            val nr = c[0] + c[1] * C1[i] + c[2] * C2[i]
            val ni = -(c[1] * S1[i] + c[2] * S2[i])
            val dr = 1 + c[3] * C1[i] + c[4] * C2[i]
            val di = -(c[3] * S1[i] + c[4] * S2[i])
            out[i] = 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di) + 1e-60)
        }
    }

    fun chainDb(fs: List<Filter>): DoubleArray {
        val out = DoubleArray(G.size); val tmp = DoubleArray(G.size)
        for (f in fs) if (f.active) { respInto(f.type, f.fc, f.gain, f.q, tmp); for (i in out.indices) out[i] += tmp[i] }
        return out
    }

    // ---------------- 최적화 ----------------
    private fun shelfQ(s: AutoEqSettings): Pair<Double, Double> {
        val lo = max(s.qLo, SHELF_Q_LO)
        return lo to max(lo + 0.05, min(s.qHi, SHELF_Q_HI))
    }

    private fun bounds(kinds: List<FilterType>, s: AutoEqSettings): Pair<DoubleArray, DoubleArray> {
        val lo = ArrayList<Double>(); val hi = ArrayList<Double>()
        val sq = shelfQ(s)
        val fl = log10(s.fLo); val fh = log10(s.fHi)
        for (k in kinds) when (k) {
            FilterType.LSC -> { lo += listOf(max(log10(25.0), fl), s.gLo, log10(sq.first)); hi += listOf(min(log10(400.0), fh), s.gHi, log10(sq.second)) }
            FilterType.HSC -> { lo += listOf(max(log10(1000.0), fl), s.gLo, log10(sq.first)); hi += listOf(min(log10(10000.0), fh), s.gHi, log10(sq.second)) }
            FilterType.PK -> { lo += listOf(fl, s.gLo, log10(s.qLo)); hi += listOf(fh, s.gHi, log10(s.qHi)) }
        }
        return lo.toDoubleArray() to hi.toDoubleArray()
    }

    private fun unpack(p: DoubleArray, kinds: List<FilterType>) =
        kinds.mapIndexed { i, k -> Filter(k, 10.0.pow(p[3 * i]), p[3 * i + 1], 10.0.pow(p[3 * i + 2])) }

    /** 잔차 (PC _optimize.resid 와 같은 구성): sqrt(w)·(resp − e) · 상한 벌점 · 필터별 벌점 3개 */
    private class Problem(val kinds: List<FilterType>, val e: DoubleArray, w: DoubleArray, val s: AutoEqSettings,
                          val cap: DoubleArray?) {
        val sw = DoubleArray(w.size) { sqrt(w[it]) }
        val n = G.size
        val m = n + (if (cap != null) n else 0) + 3 * kinds.size
        val resp = Array(kinds.size) { DoubleArray(n) }

        fun filterResp(p: DoubleArray, i: Int, out: DoubleArray) =
            respInto(kinds[i], 10.0.pow(p[3 * i]), p[3 * i + 1], 10.0.pow(p[3 * i + 2]), out)

        fun residual(p: DoubleArray, resp: Array<DoubleArray>, out: DoubleArray) {
            val tot = DoubleArray(n)
            for (i in kinds.indices) { val r = resp[i]; for (j in 0 until n) tot[j] += r[j] }
            for (j in 0 until n) out[j] = sw[j] * (tot[j] - e[j])
            var o = n
            if (cap != null) { for (j in 0 until n) out[o + j] = CAP_PENALTY * max(0.0, tot[j] - cap[j]); o += n }
            for (i in kinds.indices) {
                val fc = 10.0.pow(p[3 * i]); val g = p[3 * i + 1]; val q = 10.0.pow(p[3 * i + 2])
                out[o + 3 * i] = if (kinds[i] == FilterType.PK) 10.0 * max(0.0, q - qMax(fc, s)) else 0.0
                out[o + 3 * i + 1] = if (fc > 10000 || (kinds[i] == FilterType.HSC && fc > 6000))
                    10.0 * max(0.0, g - min(HIGH_BOOST_MAX, s.gHi)) else 0.0
                out[o + 3 * i + 2] = GAIN_REG * g
            }
        }
    }

    private fun cost(r: DoubleArray): Double { var s = 0.0; for (v in r) s += v * v; return 0.5 * s }

    /** 범위 안 Levenberg-Marquardt (수치 미분 — 필터 하나의 값만 바뀌면 그 필터 응답만 다시 계산) */
    private fun optimize(p0: DoubleArray, kinds: List<FilterType>, e: DoubleArray, w: DoubleArray, s: AutoEqSettings,
                         cap: DoubleArray?, maxIter: Int = 150): DoubleArray {
        val (lo, hi) = bounds(kinds, s)
        val np = p0.size
        val p = DoubleArray(np) { p0[it].coerceIn(lo[it] + 1e-9, hi[it] - 1e-9) }
        val pr = Problem(kinds, e, w, s, cap)
        for (i in kinds.indices) pr.filterResp(p, i, pr.resp[i])
        val r = DoubleArray(pr.m)
        pr.residual(p, pr.resp, r)
        var c = cost(r)
        var lambda = 1e-3
        val jac = Array(np) { DoubleArray(pr.m) }
        val tmpResp = DoubleArray(G.size)
        val trial = DoubleArray(np)
        val rTrial = DoubleArray(pr.m)
        val respTrial = Array(kinds.size) { DoubleArray(G.size) }
        for (iter in 0 until maxIter) {
            // 야코비안 (전진 차분)
            for (k in 0 until np) {
                val fi = k / 3
                val h0 = 1e-6 * max(1.0, abs(p[k]))
                val h = if (p[k] + h0 > hi[k]) -h0 else h0
                val old = p[k]; p[k] = old + h
                pr.filterResp(p, fi, tmpResp)
                val saved = pr.resp[fi]; pr.resp[fi] = tmpResp
                pr.residual(p, pr.resp, rTrial)
                pr.resp[fi] = saved; p[k] = old
                val col = jac[k]
                for (j in 0 until pr.m) col[j] = (rTrial[j] - r[j]) / h
            }
            // 경계에 붙어 있고 밖으로 밀리는 변수는 고정
            val g = DoubleArray(np) { k -> var v = 0.0; val col = jac[k]; for (j in 0 until pr.m) v += col[j] * r[j]; v }
            val free = BooleanArray(np) { k ->
                !((p[k] <= lo[k] + 1e-9 && g[k] > 0) || (p[k] >= hi[k] - 1e-9 && g[k] < 0))
            }
            val jtj = Array(np) { DoubleArray(np) }
            for (a in 0 until np) for (b in a until np) {
                var v = 0.0; val ca = jac[a]; val cb = jac[b]
                for (j in 0 until pr.m) v += ca[j] * cb[j]
                jtj[a][b] = v; jtj[b][a] = v
            }
            val gNorm = (0 until np).filter { free[it] }.maxOfOrNull { abs(g[it]) } ?: 0.0
            if (gNorm < 1e-10) break
            var improved = false
            for (tries in 0 until 12) {
                val a = Array(np) { i -> DoubleArray(np) { j -> if (free[i] && free[j]) jtj[i][j] else 0.0 } }
                val b = DoubleArray(np) { if (free[it]) -g[it] else 0.0 }
                for (i in 0 until np) {
                    if (!free[i]) { a[i][i] = 1.0; continue }
                    a[i][i] += lambda * max(jtj[i][i], 1e-12)
                }
                val d = solve(a, b) ?: run { lambda *= 10; null } ?: continue
                for (k in 0 until np) trial[k] = (p[k] + d[k]).coerceIn(lo[k], hi[k])
                for (i in kinds.indices) pr.filterResp(trial, i, respTrial[i])
                pr.residual(trial, respTrial, rTrial)
                val ct = cost(rTrial)
                if (ct < c) {
                    val rel = (c - ct) / max(c, 1e-12)
                    trial.copyInto(p); rTrial.copyInto(r)
                    for (i in kinds.indices) respTrial[i].copyInto(pr.resp[i])
                    c = ct
                    lambda = max(lambda / 3, 1e-9)
                    improved = true
                    if (rel < 1e-10) return p
                    break
                }
                lambda *= 4
            }
            if (!improved) break
        }
        return p
    }

    /** 가우스 소거 (부분 피벗) */
    private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        for (col in 0 until n) {
            var piv = col
            for (r in col + 1 until n) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            if (abs(a[piv][col]) < 1e-300) return null
            if (piv != col) { val t = a[piv]; a[piv] = a[col]; a[col] = t; val tb = b[piv]; b[piv] = b[col]; b[col] = tb }
            for (r in col + 1 until n) {
                val f = a[r][col] / a[col][col]
                if (f == 0.0) continue
                for (k in col until n) a[r][k] -= f * a[col][k]
                b[r] -= f * b[col]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = b[r]
            for (k in r + 1 until n) s -= a[r][k] * x[k]
            x[r] = s / a[r][r]
        }
        return if (x.all { it.isFinite() }) x else null
    }

    private fun mergeTwins(p: DoubleArray, kinds: List<FilterType>): Pair<DoubleArray, List<FilterType>> {
        val rows = List(kinds.size) { i -> doubleArrayOf(p[3 * i], p[3 * i + 1], p[3 * i + 2]) }
        val keep = BooleanArray(kinds.size) { true }
        for (i in kinds.indices) for (j in i + 1 until kinds.size) {
            if (!(keep[i] && keep[j]) || kinds[i] != kinds[j]) continue
            val a = rows[i]; val b = rows[j]
            if (abs(a[0] - b[0]) * log2(10.0) < MERGE_OCT && abs(a[2] - b[2]) * ln(10.0) < 0.25) {
                a[1] += b[1]; keep[j] = false
            }
        }
        val out = ArrayList<Double>(); val ks = ArrayList<FilterType>()
        for (i in kinds.indices) if (keep[i]) { out += rows[i].toList(); ks += kinds[i] }
        return out.toDoubleArray() to ks
    }

    /**
     * measurement, target: GRID 위 dB. extra: 기기 보정 위에 얹히는 다른 단계(취향 차이·개인화) 응답,
     * base: 타겟에 미리 넣은 선호 셸프 응답, pref: 취향 차이 응답 (PC fit_peq 참고).
     */
    fun fitPeq(measurement: DoubleArray, target: DoubleArray, settings: AutoEqSettings = AutoEqSettings(),
               minGain: Double = 0.3, extra: DoubleArray? = null, base: DoubleArray? = null,
               pref: DoubleArray? = null): FitResult {
        val s = settings.sanitized()
        val m = Fr.alignTo(measurement, target)
        val e = desiredCorrection(m, target, s, extra, base, pref)
        val w = weights(s)
        val cap = boostCap(s, extra, base, pref)

        var kinds = listOf(FilterType.LSC, FilterType.HSC)
        var g0 = 0.0; var n0 = 0; var g1 = 0.0; var n1 = 0
        for (i in G.indices) {
            if (w[i] <= 0) continue
            if (G[i] < 100) { g0 += e[i]; n0++ }
            if (G[i] > 4000 && G[i] < 10000) { g1 += e[i]; n1++ }
        }
        g0 = if (n0 > 0) g0 / n0 else 0.0
        g1 = if (n1 > 0) g1 / n1 * 0.5 else 0.0
        val sq = shelfQ(s)
        val q0 = 0.7.coerceIn(sq.first, sq.second)
        var p = doubleArrayOf(log10(105.0), g0, log10(q0), log10(4000.0), g1, log10(q0))
        p = optimize(p, kinds, e, w, s, cap)

        val search = BooleanArray(G.size) { G[it] >= s.fLo && G[it] <= min(s.fHi, 12000.0) }
        val lg2 = DoubleArray(G.size) { log2(G[it]) }
        val blocked = BooleanArray(G.size)
        for (round in 0 until 2 * s.nFilters) {
            if (kinds.size >= s.nFilters) break
            val resp = chainDb(unpack(p, kinds))
            var bi = 0; var best = -1.0
            for (i in G.indices) {
                val sc = if (search[i] && !blocked[i]) abs(e[i] - resp[i]) * w[i] else 0.0
                if (sc > best) { best = sc; bi = i }
            }
            if (best < 0.4) break
            val fc = G[bi]
            val r = e[bi] - resp[bi]
            val g = r.coerceIn(s.gLo, min(s.gHi, max(cap[bi], 0.5)))
            val q = 1.0.coerceIn(s.qLo, qMax(fc, s))
            kinds = kinds + FilterType.PK
            p = p + doubleArrayOf(log10(fc), g, log10(q))
            p = optimize(p, kinds, e, w, s, cap)
            val after = chainDb(unpack(p, kinds))
            if (abs(e[bi] - after[bi]) * w[bi] > 0.7 * best) {
                for (i in G.indices) if (abs(lg2[i] - lg2[bi]) < RETRY_BLOCK_OCT) blocked[i] = true
            }
            val (mp, mk) = mergeTwins(p, kinds)
            if (mk.size < kinds.size) { kinds = mk; p = optimize(mp, mk, e, w, s, cap) }
        }

        val filters = unpack(p, kinds).filter { abs(it.gain) >= minGain }.sortedBy { it.fc }.map {
            Filter(it.type, if (it.fc >= 100) Math.rint(it.fc) else Math.rint(it.fc * 10) / 10,
                Math.rint(it.gain * 10) / 10, Math.rint(it.q * 100) / 100)
        }
        val ins = inside(s)
        val wi = DoubleArray(G.size) { if (ins[it]) w[it] else 0.0 }
        val before = weightedRms(e, wi)
        val resp = chainDb(filters)
        val after = weightedRms(DoubleArray(G.size) { e[it] - resp[it] }, wi)
        return FitResult(filters, before, after, m, target)
    }
}
