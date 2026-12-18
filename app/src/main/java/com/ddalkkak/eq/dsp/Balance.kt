package com.ddalkkak.eq.dsp

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToLong

/** 채널 하나의 좌우 보정 (프리앰프 + 피크 몇 개, 항상 0 이하). */
data class ChannelEq(val preamp: Double, val filters: List<Filter>) {
    val empty: Boolean get() = abs(preamp) < 0.05 && filters.isEmpty()
    fun responseDb(f: Double): Double = preamp + Biquad.chainDb(filters, f)
    fun responseDb(f: DoubleArray): DoubleArray = Biquad.chainDb(filters, f).also { r -> for (i in r.indices) r[i] += preamp }
}

/**
 * 좌우 밸런스 (PC app/core/balance.py 와 같은 계산, docs/mobile/protocol.md §4.4).
 * 대역 값 v (dB, + = 오른쪽을 더 크게) → 좌우 차이 곡선 → 큰 쪽을 깎는 채널별 프리앰프 + PK 최소제곱 피팅.
 */
object Balance {
    /** 순서 = 맞추는 순서 (1k 채널 전체 먼저, 그다음 낮은 쪽부터). 250 · 500 · 700 은 PC 2026-12-18 부터. */
    val BANDS = listOf("1k" to 1000.0, "250" to 250.0, "500" to 500.0, "700" to 700.0, "2k" to 2000.0, "3k" to 3000.0,
        "4k" to 4000.0, "6k" to 6000.0, "8k" to 8000.0, "10k" to 10000.0)
    val MODES = linkedMapOf(
        "detail" to listOf("1k", "250", "500", "700", "2k", "3k", "4k", "6k", "8k"),
        "detail10" to listOf("1k", "250", "500", "700", "2k", "3k", "4k", "6k", "8k", "10k"),
        "fast" to listOf("1k", "500", "4k", "8k"),
    )
    const val LIMIT = 4.0
    const val WARN = 3.0
    private const val HOLD_TO = 10000.0
    private const val RETURN_AT = 16000.0
    private val FIT_FC = doubleArrayOf(500.0, 700.0, 1500.0, 2000.0, 3000.0, 4000.0, 6000.0, 8000.0, 10000.0, 13000.0)
    private const val FIT_Q = 1.4
    private const val SHELF_FC = 300.0          // 250 아래를 그 값으로 유지하는 저음 셸프
    private const val SHELF_Q = 0.7
    private val F = geomspace(30.0, 18000.0, 320)
    private val MASK = F.indices.filter { F[it] >= 40 && F[it] <= 14000 }

    /** [셸프, 피크…] 게인 → 필터 (피팅 기저와 같은 순서) */
    private fun parts(g: DoubleArray): List<Filter> =
        listOf(Filter(FilterType.LSC, SHELF_FC, g[0], SHELF_Q)) + FIT_FC.indices.map { Filter(FilterType.PK, FIT_FC[it], g[it + 1], FIT_Q) }

    fun diffDb(bal: Map<String, Double>, f: Double): Double {
        val v1 = bal["1k"] ?: 0.0
        val pts = (listOf(1000.0 to v1) + BANDS.drop(1).filter { it.first in bal }.map { it.second to bal.getValue(it.first) })
            .sortedBy { it.first }
        val xs = DoubleArray(pts.size) { ln(pts[it].first) }
        val ys = DoubleArray(pts.size) { pts[it].second }
        val y = interpLog(f, xs, ys)
        val w = ((ln(f) - ln(HOLD_TO)) / (ln(RETURN_AT) - ln(HOLD_TO))).coerceIn(0.0, 1.0)
        return y * (1 - w) + v1 * w
    }

    /** 그 대역의 좌우 차이 (안 맞춘 대역은 이웃 사이 값). */
    fun bandValue(bal: Map<String, Double>, key: String): Double = diffDb(bal, BANDS.first { it.first == key }.second)

    private fun r2(x: Double) = (x * 100).roundToLong() / 100.0

    private fun fitChannel(cut: DoubleArray): ChannelEq {
        val lnF = DoubleArray(F.size) { ln(F[it]) }
        val pre = interpLog(1000.0, lnF, cut)
        val t = DoubleArray(MASK.size) { cut[MASK[it]] - pre }
        val preOut = if (abs(pre) >= 0.05) r2(pre) else 0.0
        if (t.maxOf { abs(it) } < 0.05) return ChannelEq(preOut, emptyList())
        val k = FIT_FC.size + 1
        val fm = DoubleArray(MASK.size) { F[MASK[it]] }
        val basis = Array(k) { j -> Biquad.chainDb(parts(DoubleArray(k) { if (it == j) 1.0 else 0.0 }), fm) }
        val g = DoubleArray(k)
        repeat(3) {
            val cur = Biquad.chainDb(parts(g), fm)
            val m = Array(k) { a -> DoubleArray(k) { b -> basis[a].indices.sumOf { basis[a][it] * basis[b][it] } + if (a == b) 0.02 else 0.0 } }
            val rhs = DoubleArray(k) { a -> basis[a].indices.sumOf { basis[a][it] * (t[it] - cur[it]) } }
            val dg = solve(m, rhs)
            for (j in 0 until k) g[j] += dg[j]
        }
        val flt = parts(g).filter { abs(it.gain) >= 0.1 }.map { it.copy(gain = r2(it.gain)) }
        return ChannelEq(preOut, flt)
    }

    /** (L, R). 밸런스가 0 이면 null. */
    fun channels(bal: Map<String, Double>): Pair<ChannelEq, ChannelEq>? {
        val d = DoubleArray(F.size) { diffDb(bal, F[it]) }
        if (d.maxOf { abs(it) } < 0.05) return null
        var l = fitChannel(DoubleArray(F.size) { -max(d[it], 0.0) })
        var r = fitChannel(DoubleArray(F.size) { -max(-d[it], 0.0) })
        // 피팅 오버슈트로 0dB 위로 나간 만큼 양쪽을 똑같이 낮춤 (부스트 없음)
        val over = maxOf(0.0, l.responseDb(F).max(), r.responseDb(F).max())
        if (over >= 0.05) {
            l = l.copy(preamp = floor((l.preamp - over) * 100) / 100)
            r = r.copy(preamp = floor((r.preamp - over) * 100) / 100)
        }
        if (l.empty && r.empty) return null
        return l to r
    }

    /** 가우스 소거 (부분 피벗). */
    private fun solve(a0: Array<DoubleArray>, b0: DoubleArray): DoubleArray {
        val n = b0.size
        val a = Array(n) { a0[it].copyOf() }
        val b = b0.copyOf()
        for (c in 0 until n) {
            var p = c
            for (r in c + 1 until n) if (abs(a[r][c]) > abs(a[p][c])) p = r
            val tr = a[c]; a[c] = a[p]; a[p] = tr
            val tb = b[c]; b[c] = b[p]; b[p] = tb
            for (r in c + 1 until n) {
                val m = a[r][c] / a[c][c]
                for (k in c until n) a[r][k] -= m * a[c][k]
                b[r] -= m * b[c]
            }
        }
        val x = DoubleArray(n)
        for (r in n - 1 downTo 0) {
            var s = b[r]
            for (k in r + 1 until n) s -= a[r][k] * x[k]
            x[r] = s / a[r][r]
        }
        return x
    }
}
