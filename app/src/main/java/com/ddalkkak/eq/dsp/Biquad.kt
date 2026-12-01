package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** PC 와 같은 필터 종류 (EqualizerAPO PK / LSC / HSC). */
enum class FilterType { PK, LSC, HSC }

data class Filter(
    val type: FilterType,
    val fc: Double,
    val gain: Double,
    val q: Double,
    val enabled: Boolean = true,
) {
    val active: Boolean get() = enabled && abs(gain) >= 1e-6
}

/** RBJ Audio EQ Cookbook 바이쿼드 (PC app/core/filters.py 와 같은 식). */
object Biquad {
    const val FS = 48000.0

    /** 정규화된 계수 [b0, b1, b2, a1, a2] (a0 = 1). */
    fun coeffs(f: Filter, fs: Double = FS): DoubleArray {
        val a = 10.0.pow(f.gain / 40)
        val w0 = 2 * PI * min(f.fc, fs * 0.49) / fs
        val cw = cos(w0)
        val sw = sin(w0)
        val alpha = sw / (2 * f.q)
        val b0: Double; val b1: Double; val b2: Double
        val a0: Double; val a1: Double; val a2: Double
        when (f.type) {
            FilterType.PK -> {
                b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
                a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
            }
            FilterType.LSC -> {
                val s = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) - (a - 1) * cw + s); b1 = 2 * a * ((a - 1) - (a + 1) * cw); b2 = a * ((a + 1) - (a - 1) * cw - s)
                a0 = (a + 1) + (a - 1) * cw + s; a1 = -2 * ((a - 1) + (a + 1) * cw); a2 = (a + 1) + (a - 1) * cw - s
            }
            FilterType.HSC -> {
                val s = 2 * sqrt(a) * alpha
                b0 = a * ((a + 1) + (a - 1) * cw + s); b1 = -2 * a * ((a - 1) + (a + 1) * cw); b2 = a * ((a + 1) + (a - 1) * cw - s)
                a0 = (a + 1) - (a - 1) * cw + s; a1 = 2 * ((a - 1) - (a + 1) * cw); a2 = (a + 1) - (a - 1) * cw - s
            }
        }
        return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }

    /** 계수 [b0, b1, b2, a1, a2] 의 freq 에서의 크기 (dB). */
    fun coeffsDb(c: DoubleArray, freq: Double, fs: Double = FS): Double {
        val w = 2 * PI * freq / fs
        val c1 = cos(w); val s1 = sin(w); val c2 = cos(2 * w); val s2 = sin(2 * w)
        val nr = c[0] + c[1] * c1 + c[2] * c2
        val ni = -(c[1] * s1 + c[2] * s2)
        val dr = 1 + c[3] * c1 + c[4] * c2
        val di = -(c[3] * s1 + c[4] * s2)
        return 10 * log10((nr * nr + ni * ni) / (dr * dr + di * di) + 1e-60)
    }

    fun filterDb(f: Filter, freq: Double, fs: Double = FS): Double =
        if (abs(f.gain) < 1e-9) 0.0 else coeffsDb(coeffs(f, fs), freq, fs)

    fun chainDb(filters: List<Filter>, freq: Double, fs: Double = FS): Double {
        var s = 0.0
        for (f in filters) if (f.active) s += filterDb(f, freq, fs)
        return s
    }

    fun chainDb(filters: List<Filter>, freqs: DoubleArray, fs: Double = FS): DoubleArray {
        val act = filters.filter { it.active }.map { coeffs(it, fs) }
        return DoubleArray(freqs.size) { i -> act.sumOf { coeffsDb(it, freqs[i], fs) } }
    }
}

fun geomspace(start: Double, stop: Double, n: Int): DoubleArray =
    DoubleArray(n) { i -> start * (stop / start).pow(i.toDouble() / (n - 1)) }
