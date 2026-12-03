package com.ddalkkak.eq.dsp

import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 주파수 응답(FR) 데이터 — PC app/core/fr.py 와 같은 식.
 * 공통 격자: 20Hz ~ 20kHz, 1/48 옥타브 (480점, 끝 20186Hz). Squiglink / REW txt 형식.
 */
object Fr {
    const val POINTS_PER_OCT = 48
    val GRID: DoubleArray = run {
        val n = ceil(log2(20000.0 / 20) * POINTS_PER_OCT).toInt() + 1
        DoubleArray(n) { 20.0 * 2.0.pow(it.toDouble() / POINTS_PER_OCT) }
    }
    val LOG_GRID: DoubleArray = DoubleArray(GRID.size) { log10(GRID[it]) }

    private val SPLIT = Regex("[\\s,;]+")

    /** 텍스트 → (Hz, dB). 주석('*#/;' 또는 글자로 시작)은 건너뜀. 10줄 미만이면 오류 */
    fun readText(text: String): Pair<DoubleArray, DoubleArray> {
        val pts = ArrayList<Pair<Double, Double>>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line[0] in "*#/;" || line[0].isLetter()) continue
            val parts = line.split(SPLIT).filter { it.isNotEmpty() }
            if (parts.size < 2) continue
            val f = parts[0].toDoubleOrNull() ?: continue
            val d = parts[1].toDoubleOrNull() ?: continue
            if (f > 0 && d.isFinite()) pts += f to d
        }
        require(pts.size >= 10) { "주파수/dB 데이터를 찾지 못했어요 (10줄 미만)" }
        val s = pts.sortedBy { it.first }          // 안정 정렬 → 같은 주파수는 처음 것
        val keep = s.filterIndexed { i, p -> i == 0 || p.first > s[i - 1].first }
        return DoubleArray(keep.size) { keep[it].first } to DoubleArray(keep.size) { keep[it].second }
    }

    /** 로그 주파수 선형 보간 → GRID. 범위 밖은 끝값 */
    fun toGrid(f: DoubleArray, db: DoubleArray, grid: DoubleArray = GRID): DoubleArray {
        val lf = DoubleArray(f.size) { log10(f[it]) }
        return DoubleArray(grid.size) { interp(log10(grid[it]), lf, db) }
    }

    fun loadText(text: String): DoubleArray { val (f, d) = readText(text); return toGrid(f, d) }

    fun average(curves: List<DoubleArray>): DoubleArray =
        DoubleArray(curves[0].size) { i -> curves.sumOf { it[i] } / curves.size }

    /** np.convolve(np.pad(y, half, 'edge'), box, 'valid') */
    fun boxSmooth(y: DoubleArray, half: Int): DoubleArray {
        if (half <= 0) return y.copyOf()
        val n = y.size
        val w = 2 * half + 1
        return DoubleArray(n) { i ->
            var s = 0.0
            for (k in i - half..i + half) s += y[k.coerceIn(0, n - 1)]
            s / w
        }
    }

    /** 1/frac 옥타브 스무딩 */
    fun smooth(y: DoubleArray, frac: Double): DoubleArray =
        boxSmooth(y, pyRound(POINTS_PER_OCT / frac / 2))

    fun bandMean(y: DoubleArray, lo: Double, hi: Double, grid: DoubleArray = GRID): Double {
        var s = 0.0; var n = 0
        for (i in grid.indices) if (grid[i] >= lo && grid[i] <= hi) { s += y[i]; n++ }
        return s / n
    }

    /** 측정치를 타겟과 같은 레벨로 (300Hz~3kHz 평균) */
    fun alignTo(measure: DoubleArray, target: DoubleArray, lo: Double = 300.0, hi: Double = 3000.0): DoubleArray {
        val d = bandMean(target, lo, hi) - bandMean(measure, lo, hi)
        return DoubleArray(measure.size) { measure[it] + d }
    }

    fun normalizeAt(y: DoubleArray, freq: Double = 1000.0): DoubleArray {
        val v = interp(log10(freq), LOG_GRID, y)
        return DoubleArray(y.size) { y[it] - v }
    }

    /** scipy.ndimage.median_filter(y, size, mode="nearest") (1차원, size 홀수) */
    fun medianFilter(y: DoubleArray, size: Int): DoubleArray {
        val h = size / 2
        val n = y.size
        val buf = DoubleArray(size)
        return DoubleArray(n) { i ->
            for (k in 0 until size) buf[k] = y[(i - h + k).coerceIn(0, n - 1)]
            buf.sort()
            buf[h]
        }
    }

    /** np.interp (끝은 끝값) */
    fun interp(x: Double, xs: DoubleArray, ys: DoubleArray): Double {
        if (x <= xs[0]) return ys[0]
        if (x >= xs[xs.size - 1]) return ys[ys.size - 1]
        var lo = 0; var hi = xs.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) ushr 1; if (xs[mid] <= x) lo = mid else hi = mid }
        return ys[lo] + (ys[hi] - ys[lo]) * (x - xs[lo]) / (xs[hi] - xs[lo])
    }

    /** GRID 위 곡선을 임의 주파수에서 (로그 보간) */
    fun at(curve: DoubleArray, f: Double): Double = interp(log10(f), LOG_GRID, curve)

    /** 파이썬 round (짝수 쪽으로) */
    fun pyRound(x: Double): Int {
        val r = Math.rint(x)
        return r.roundToInt()
    }
}
