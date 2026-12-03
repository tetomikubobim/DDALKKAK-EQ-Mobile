package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 리버브 양 조절 (폰에서 계산) — PC app/core/spatial.py `_reverb_paths_cached` 와 같은 식.
 * PC 는 양 100% 방 IR(R100, 직접음 제외)만 보내고, 폰이 양에 맞춰
 *   R = g·R100,  fix = 1/3 옥타브 파워로 정한 음색 맞춤(최소 위상 FIR),  out = fix*(D + R) − D
 * 를 만듦 (D = 크로스피드 IIR 임펄스 응답). out 을 크로스피드 출력에 더하면 = fix × (크로스피드 + 방 울림).
 */
object RoomReverb {
    const val FS = 48000

    /** 양 % → 직접음 대비 리버브 (dB): 100% = drr100, 0% = drr100 + span */
    fun drrDb(amount: Double, drr100: Double = 9.0, span: Double = 12.0): Double = drr100 + span * (1 - amount / 100)

    /** 양 % → R100 에 곱할 배율 */
    fun gain(amount: Double, drr100: Double = 9.0, span: Double = 12.0): Double {
        // PC 는 drr 를 소수 셋째 자리로 반올림해서 씀 (reverb_paths)
        val drr = Math.round(drrDb(amount, drr100, span) * 1000) / 1000.0
        return 10.0.pow(-(drr - drr100) / 20)
    }

    /** PC fr.GRID: 20Hz·2^(k/48), k = 1 … ceil(log2(1000)·48) */
    val GRID: DoubleArray = run {
        val n = ceil(log2(20000.0 / 20) * 48).toInt()
        DoubleArray(n) { 20.0 * 2.0.pow((it + 1) / 48.0) }
    }

    /**
     * room100[s][e]: 스피커 s → 귀 e (양 100%). 결과 [입력 s][출력 e] (길이 n) — Reverb(fromL, fromR) 에 그대로 넣음.
     */
    fun paths(model: SpatialModel, room100: List<List<FloatArray>>, amount: Double, drr100: Double = 9.0,
              span: Double = 12.0, n: Int = room100[0][0].size): List<List<FloatArray>> {
        val g = gain(amount, drr100, span)
        val room = List(2) { s -> List(2) { e -> DoubleArray(n) { i -> room100[s][e].getOrElse(i) { 0f } * g } } }
        // 직접음: 크로스피드 IIR 에 한쪽 임펄스
        val direct = List(2) { s ->
            val x = FloatArray(2 * n).also { it[s] = 1f }
            val y = FloatArray(2 * n)
            SpatialIir(model, FS).process(x, y, n)
            List(2) { e -> DoubleArray(n) { y[2 * it + e].toDouble() } }
        }
        val fix = minPhaseFir(fixDb(room, n))
        // (D + R) * fix, 앞 n 만 — FFT 컨볼루션
        val m = Fir.pow2(n + fix.size)
        val fft = Fft(m)
        val fRe = DoubleArray(m); val fIm = DoubleArray(m)
        fix.copyInto(fRe)
        fft.transform(fRe, fIm)
        val fade = n / 16
        return List(2) { s ->
            List(2) { e ->
                val re = DoubleArray(m); val im = DoubleArray(m)
                for (i in 0 until n) re[i] = direct[s][e][i] + room[s][e][i]
                fft.transform(re, im)
                for (k in 0 until m) {
                    val a = re[k] * fRe[k] - im[k] * fIm[k]
                    im[k] = re[k] * fIm[k] + im[k] * fRe[k]; re[k] = a
                }
                fft.transform(re, im, inverse = true)
                FloatArray(n) { i ->
                    var v = re[i] - direct[s][e][i]
                    if (i >= n - fade) v *= 0.5 * (1 + cos(PI * (i - (n - fade)) / (fade - 1)))
                    v.toFloat()
                }
            }
        }
    }

    /** 가운데 소리에 리버브가 더하는 파워 (1/3 옥타브) → 그만큼 내리는 dB (GRID 위) */
    internal fun fixDb(room: List<List<DoubleArray>>, n: Int): DoubleArray {
        val nfft = Fir.pow2(2 * n)
        val fft = Fft(nfft)
        val bins = nfft / 2 + 1
        val p = DoubleArray(bins)
        for (s in 0 until 2) for (e in 0 until 2) {
            val re = DoubleArray(nfft); val im = DoubleArray(nfft)
            room[s][e].copyInto(re)
            fft.transform(re, im)
            for (k in 0 until bins) p[k] += (re[k] * re[k] + im[k] * im[k]) / 2      // 귀 두 개 평균
        }
        val cs = DoubleArray(bins + 1)
        for (k in 0 until bins) cs[k + 1] = cs[k] + p[k]
        val df = FS.toDouble() / nfft
        // np.searchsorted(fr, x) (왼쪽) = fr[k] >= x 인 첫 k = ceil(x / df)
        fun ss(x: Double): Int = min(bins, max(0, ceil(x / df - 1e-12).toInt()))
        return DoubleArray(GRID.size) { j ->
            val lo = ss(GRID[j] * 2.0.pow(-1.0 / 6))
            val hi = max(ss(GRID[j] * 2.0.pow(1.0 / 6)), lo + 1)
            val pg = (cs[min(hi, bins)] - cs[min(lo, bins - 1)]) / (hi - lo)
            -10 * log10(1 + pg)
        }
    }

    /** 크기(dB, GRID 위) → 최소 위상 FIR (켑스트럼). PC _minphase_fir 와 같음 */
    internal fun minPhaseFir(db: DoubleArray, taps: Int = 1024, nfft: Int = 16384): DoubleArray {
        val fft = Fft(nfft)
        val lg = DoubleArray(GRID.size) { log10(GRID[it]) }
        val half = nfft / 2
        val re = DoubleArray(nfft); val im = DoubleArray(nfft)
        for (k in 0..half) {
            val f = max(k * FS.toDouble() / nfft, 1.0)
            val v = ln(10.0.pow(interp(log10(f), lg, db) / 20))
            re[k] = v; if (k in 1 until half) re[nfft - k] = v
        }
        fft.transform(re, im, inverse = true)                 // 켑스트럼 (실수)
        val fold = DoubleArray(nfft); val fi = DoubleArray(nfft)
        fold[0] = re[0]
        for (i in 1 until half) fold[i] = 2 * re[i]
        fold[half] = re[half]
        fft.transform(fold, fi)
        // exp(스펙트럼) → 실수 역변환 (irfft: 0 · 나이퀴스트 칸의 허수는 버리고 대칭으로)
        val hr = DoubleArray(nfft); val hi = DoubleArray(nfft)
        for (k in 0..half) {
            val a = exp(fold[k])
            val b = if (k == 0 || k == half) 0.0 else fi[k]
            hr[k] = a * cos(b); hi[k] = a * sin(b)
            if (k in 1 until half) { hr[nfft - k] = hr[k]; hi[nfft - k] = -hi[k] }
        }
        fft.transform(hr, hi, inverse = true)
        val out = hr.copyOf(taps)
        val fade = taps / 8
        for (i in 0 until fade) out[taps - fade + i] *= 0.5 * (1 + cos(PI * i / (fade - 1)))
        return out
    }

    /** np.interp (끝은 끝 값) */
    private fun interp(x: Double, xs: DoubleArray, ys: DoubleArray): Double {
        if (x <= xs[0]) return ys[0]
        if (x >= xs[xs.size - 1]) return ys[ys.size - 1]
        var lo = 0; var hi = xs.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (xs[mid] <= x) lo = mid else hi = mid }
        return ys[lo] + (ys[hi] - ys[lo]) * (x - xs[lo]) / (xs[hi] - xs[lo])
    }

    /** 양별 headroom 표 → 이 양의 headroom (사이 값은 두 점 중 큰 값: 모자라지 않게) */
    fun headroomAt(table: List<Pair<Double, Double>>, amount: Double): Double {
        if (table.isEmpty()) return 0.0
        val t = table.sortedBy { it.first }
        if (amount <= t[0].first) return t[0].second
        for (i in 0 until t.size - 1) if (amount <= t[i + 1].first)
            return if (amount == t[i + 1].first) t[i + 1].second else max(t[i].second, t[i + 1].second)
        return t.last().second
    }
}
