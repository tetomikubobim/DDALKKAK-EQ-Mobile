package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 안드로이드 DynamicsProcessing(AOSP DPFrequency) 의 EQ 동작 재현 — 폰 EQ 가 실제로 내는 응답 계산용.
 * - 처리 단위 N = (frameMs × fs / 1000) 이상의 2의 거듭제곱, 50% 겹침, 분석·합성 창 = √Hann
 * - 주파수 칸 k(간격 fs/N)마다 대역 게인을 '계단'으로 곱함. 대역 b 의 칸 = 앞 대역 끝+1 ~ round(cutoff_b × N / fs)
 * 앱이 이 칸 구조를 알고 대역을 배치(BandLayout)해서 오차를 줄임. 제조사가 엔진을 바꿨으면 실제와 다를 수 있음.
 */
object DpModel {
    fun blockSize(frameMs: Float, fs: Int): Int {
        val d = (frameMs * fs / 1000f).toInt().coerceAtLeast(8)
        return if (d and (d - 1) == 0) d else Integer.highestOneBit(d) shl 1
    }

    /** 대역(컷오프 Hz, 게인 dB) → 칸 게인 (선형). AOSP computeBinStartStop 과 같은 규칙 */
    fun binGains(cutoffs: FloatArray, gainsDb: FloatArray, n: Int, fs: Int): DoubleArray {
        val nb = n / 2 + 1
        val g = DoubleArray(nb) { 1.0 }
        var start = 0
        for (b in cutoffs.indices) {
            val stop = (0.5 + cutoffs[b].toDouble() * n / fs).toInt()
            val lin = 10.0.pow(gainsDb[b] / 20.0)
            for (k in start..minOf(stop, nb - 1)) g[k] = lin
            start = maxOf(start, stop + 1)
        }
        return g
    }

    /** 칸 게인 G 일 때 주파수 freqs 사인파의 실제 출력 크기 (dB). 시간 영역으로 그대로 돌려 봄 */
    fun response(g: DoubleArray, n: Int, fs: Int, freqs: DoubleArray): DoubleArray {
        val fft = Fft(n)
        val hop = n / 2
        val win = DoubleArray(n) { sqrt(0.5 - 0.5 * cos(2 * PI * it / n)) }
        val len = n * 8
        val re = DoubleArray(n); val im = DoubleArray(n)
        return DoubleArray(freqs.size) { fi ->
            val f = freqs[fi]
            val x = DoubleArray(len) { sin(2 * PI * f * it / fs) }
            val y = DoubleArray(len + n)
            var s = 0
            while (s + n <= len) {
                for (i in 0 until n) { re[i] = x[s + i] * win[i]; im[i] = 0.0 }
                fft.transform(re, im)
                for (k in 0..n / 2) {
                    re[k] *= g[k]; im[k] *= g[k]
                    if (k in 1 until n / 2) { re[n - k] = re[k]; im[n - k] = -im[k] }
                }
                fft.transform(re, im, inverse = true)
                for (i in 0 until n) y[s + i] += re[i] * win[i]
                s += hop
            }
            // 가운데(앞뒤 과도 구간 뺌)에서 sin·cos 최소제곱 → 크기
            var ss = 0.0; var cc = 0.0; var sc = 0.0; var ys = 0.0; var yc = 0.0
            for (i in n * 2 until len - n * 2) {
                val a = sin(2 * PI * f * i / fs); val c = cos(2 * PI * f * i / fs)
                ss += a * a; cc += c * c; sc += a * c; ys += y[i] * a; yc += y[i] * c
            }
            val det = ss * cc - sc * sc
            val a = (ys * cc - yc * sc) / det
            val b = (yc * ss - ys * sc) / det
            20 * log10(hypot(a, b) + 1e-12)
        }
    }

    /** 처리 단위에 맞춘 대역 배치. 저음은 칸마다 대역 하나, 대역이 모자라면 위쪽을 로그 간격으로 묶음 */
    class BandLayout(val frameMs: Float, val fs: Int = 48000, maxBands: Int = 128) {
        val n: Int = blockSize(frameMs, fs)
        /** 대역마다 (컷오프 Hz, 게인을 계산할 주파수 Hz) */
        val cutoffs: FloatArray
        val evalFreqs: DoubleArray

        init {
            val nb = n / 2 + 1
            val ends = ArrayList<Int>()
            val single = minOf(nb, maxBands / 2)
            for (k in 0 until single - 1) ends += k
            val start = single - 1
            val rest = maxBands - ends.size
            val lo = maxOf(start, 1).toDouble()
            val hi = (nb - 1).toDouble()
            val log = (0 until rest).map { (lo * (hi / lo).pow(it.toDouble() / (rest - 1))).roundToInt() }
            for (e in log.distinct()) if (e >= start && (ends.isEmpty() || e > ends.last())) ends += e
            if (ends.last() != nb - 1) ends += nb - 1
            val binHz = fs.toDouble() / n
            cutoffs = FloatArray(ends.size) { (ends[it] * binHz).toFloat() }
            evalFreqs = DoubleArray(ends.size) { i ->
                val s = if (i == 0) 0 else ends[i - 1] + 1
                val f0 = maxOf(s * binHz, 10.0); val f1 = maxOf(ends[i] * binHz, 10.0)
                sqrt(f0 * f1)
            }
        }

        val size: Int get() = cutoffs.size

        /** 칸 k 의 주파수 (곡선을 칸마다 계산할 때). 0 Hz 칸은 10 Hz 로 */
        val binFreqs: DoubleArray by lazy { DoubleArray(n / 2 + 1) { maxOf(it * fs.toDouble() / n, 10.0) } }
    }

    /** 프로필에 맞춘 대역 배치 결과: 컷오프 + 곡선마다 대역 게인 (dB) */
    class Fit(val cutoffs: FloatArray, val gains: List<FloatArray>)

    /**
     * 프로필 곡선에 맞춰 대역 경계를 고름 (대역 수 = lay.size 그대로).
     * 칸마다 원하는 게인(binDb, 채널마다)을 '계단'으로 근사할 때 최대 오차가 가장 작아지게 칸을 묶음:
     * 곡선이 평평한 곳은 크게 묶고, 변하는 곳(고음의 좁은 피크 등)은 칸 하나씩.
     * 고정 배치(저음 칸마다 + 위쪽 로그)는 처리 단위가 길면(40·85ms) 고음 대역이 모자라 0.3~0.5dB 틀렸음.
     */
    fun fitBands(lay: BandLayout, binDb: List<DoubleArray>): Fit {
        val nb = lay.n / 2 + 1
        val bands = minOf(lay.size, nb)
        fun groups(tol: Double): List<Int> {           // 각 묶음의 끝 칸
            val ends = ArrayList<Int>()
            val lo = DoubleArray(binDb.size) { Double.MAX_VALUE }
            val hi = DoubleArray(binDb.size) { -Double.MAX_VALUE }
            for (k in 0 until nb) {
                var ok = true
                for (c in binDb.indices) {
                    val v = binDb[c][k]
                    if (maxOf(hi[c], v) - minOf(lo[c], v) > 2 * tol) { ok = false; break }
                }
                if (!ok) {
                    ends += k - 1
                    for (c in binDb.indices) { lo[c] = Double.MAX_VALUE; hi[c] = -Double.MAX_VALUE }
                }
                for (c in binDb.indices) { lo[c] = minOf(lo[c], binDb[c][k]); hi[c] = maxOf(hi[c], binDb[c][k]) }
            }
            ends += nb - 1
            return ends
        }
        // 대역 수 안에 드는 가장 작은 허용 오차 (이분 탐색)
        var a = 0.0; var b = 40.0
        repeat(40) { val m = (a + b) / 2; if (groups(m).size <= bands) b = m else a = m }
        val ends = groups(b).toMutableList()
        // 남는 대역은 가장 넓게 변하는 묶음을 반으로 나눠 채움 (대역 수는 효과를 만들 때 정해져서 그대로 맞춰야 함)
        fun range(i: Int): Double {
            val s = if (i == 0) 0 else ends[i - 1] + 1
            return binDb.maxOf { d -> var mn = Double.MAX_VALUE; var mx = -Double.MAX_VALUE
                for (k in s..ends[i]) { mn = minOf(mn, d[k]); mx = maxOf(mx, d[k]) }; mx - mn }
        }
        while (ends.size < bands) {
            val i = ends.indices.filter { (if (it == 0) 0 else ends[it - 1] + 1) < ends[it] }
                .maxByOrNull { range(it) * 1000 + (ends[it] - (if (it == 0) 0 else ends[it - 1] + 1)) } ?: break
            val s = if (i == 0) 0 else ends[i - 1] + 1
            ends.add(i, (s + ends[i]) / 2)
        }
        val binHz = lay.fs.toDouble() / lay.n
        val cut = FloatArray(ends.size) { (ends[it] * binHz).toFloat() }
        val gains = binDb.map { d ->
            FloatArray(ends.size) { i ->
                val s = if (i == 0) 0 else ends[i - 1] + 1
                var mn = Double.MAX_VALUE; var mx = -Double.MAX_VALUE
                for (k in s..ends[i]) { mn = minOf(mn, d[k]); mx = maxOf(mx, d[k]) }
                ((mn + mx) / 2).toFloat()
            }
        }
        return Fit(cut, gains)
    }
}
