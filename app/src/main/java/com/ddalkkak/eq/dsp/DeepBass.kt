package com.ddalkkak.eq.dsp

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** 딥 베이스 값 (PC 와 같은 범위): 세기 0~100 %, 어디까지 키울지 10 · 20 · 40 Hz */
data class DeepBassSettings(val amount: Int = 50, val hz: Int = 20) {
    fun clean() = DeepBassSettings(amount.coerceIn(0, 100), if (hz in DeepBass.FC) hz else 20)
}

/** 딥 베이스: 맨 밑의 저음만 올리는 완만한 셸프 (PC app/core/chains.py deepbass_line 과 같은 식) */
object DeepBass {
    /** 고르는 자리 → 셸프 가운데 (키우는 양이 절반인 주파수) */
    internal val FC = mapOf(10 to 17.9, 20 to 49.0, 40 to 106.7)
    private const val MOST = 12.4

    /** Q = √A/(1+A) 이면 2차 셸프가 정확히 1차 셸프가 됨 */
    fun filter(s: DeepBassSettings): Filter {
        val c = s.clean(); val g = MOST * c.amount / 100; val a = 10.0.pow(g / 40)
        return Filter(FilterType.LSC, FC.getValue(c.hz), g, sqrt(a) / (1 + a))
    }

    fun responseDb(s: DeepBassSettings, freqs: DoubleArray): DoubleArray = Biquad.chainDb(listOf(filter(s)), freqs)
}

class DeepBassFx(s: DeepBassSettings, fs: Double = 48000.0) : BlockFx {
    private val on = s.clean().amount > 0
    private val c = Biquad.coeffs(DeepBass.filter(s), fs)
    private val z = DoubleArray(4)

    override fun process(x: FloatArray, frames: Int) {
        if (!on) return
        for (ch in 0..1) {
            var z1 = z[2 * ch]; var z2 = z[2 * ch + 1]
            for (i in 0 until frames) {
                val v = x[2 * i + ch].toDouble(); val y = c[0] * v + z1
                z1 = c[1] * v - c[3] * y + z2; z2 = c[2] * v - c[4] * y
                x[2 * i + ch] = y.toFloat()
            }
            z[2 * ch] = if (abs(z1) < 1e-30) 0.0 else z1; z[2 * ch + 1] = if (abs(z2) < 1e-30) 0.0 else z2
        }
    }
}

class DeepBassStage(fs: Int, block: Int) : FadeStage(fs, block) {
    /** null 또는 세기 0 = 끔 */
    fun set(s: DeepBassSettings?) {
        val c = s?.clean()?.takeIf { it.amount > 0 }
        change(c) { DeepBassFx(c!!, fs.toDouble()) }
    }
}
