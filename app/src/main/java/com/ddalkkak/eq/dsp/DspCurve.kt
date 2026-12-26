package com.ddalkkak.eq.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/**
 * DSP 탭 그래프: 켠 DSP 를 실제 처리 코드(ConvEngine 과 같은 차례)에 왼쪽 임펄스로 통과시켜 잰 크기 응답. PC DSP 탭과 같은 것.
 * 소리에 따라 달라지는 것(Bass Comp · 배음 · 진공관의 곡선 · 디에서)은 빼고 잼. EQ · 프리앰프도 안 들어감.
 */
object DspCurve {
    val FREQ: DoubleArray = geomspace(20.0, 20000.0, 161)
    private const val FS = 48000
    private const val N = 32768
    private const val BLOCK = 512
    /** 반대쪽이 이보다 작으면 없는 것 (PC CROSS_FLOOR) */
    private const val FLOOR = -60.0

    /** center: 좌우에 똑같이 든 소리(보컬 등)가 한쪽 귀에 닿는 것, same: 왼→왼, cross: 왼→오 (좌우를 섞는 것이 없으면 null, 그때 center = same) */
    class Result(val center: DoubleArray, val same: DoubleArray, val cross: DoubleArray?)

    fun measure(vital: VitalSettings?, model: SpatialModel?, reverb: Pair<List<FloatArray>, List<FloatArray>>? = null,
                deep: DeepBassSettings? = null, tube: TubeSettings? = null): Result {
        // 울림은 주파수마다 촘촘히 오르내려서 1/6 옥타브로 고르게, 나머지는 그 주파수 그대로
        val smooth = reverb != null && model != null
        val x = run(vital, model, reverb, deep, tube, 0f)
        val same = db(x, 0, smooth)
        val cross = db(x, 1, smooth).takeIf { c -> c.max() > FLOOR } ?: return Result(same, same, null)
        return Result(db(run(vital, model, reverb, deep, tube, 1f), 0, smooth), same, cross)
    }

    /** 왼쪽 임펄스 1 · 오른쪽 임펄스 right 를 통과시킴 */
    private fun run(vital: VitalSettings?, model: SpatialModel?, reverb: Pair<List<FloatArray>, List<FloatArray>>?,
                    deep: DeepBassSettings?, tube: TubeSettings?, right: Float): FloatArray {
        val x = FloatArray(2 * N).also { it[0] = 1f; it[1] = right }
        if (vital != null) VitalProcessor(vital, gainDb = Vital.trimDb(vital), linear = true).process(x, N)
        if (deep != null) DeepBassFx(deep).process(x, N)
        if (tube != null) TubeProcessor(tube, linear = true).process(x, N)
        if (model != null) {
            val dry = x.copyOf()
            SpatialIir(model, FS).process(dry, x, N)
            if (reverb != null) {
                val rv = Reverb(reverb.first, reverb.second, BLOCK)
                val b = FloatArray(2 * BLOCK)
                for (s in 0 until 2 * N step 2 * BLOCK) {
                    dry.copyInto(b, 0, s, s + 2 * BLOCK)
                    val y = rv.process(b)
                    for (i in y.indices) x[s + i] += y[i]
                }
            }
        }
        return x
    }

    private fun db(x: FloatArray, ch: Int, smooth: Boolean): DoubleArray {
        if (!smooth) return DoubleArray(FREQ.size) { i -> 10 * log10(powerAt(x, ch, FREQ[i]) + 1e-20) }
        val re = DoubleArray(N) { x[2 * it + ch].toDouble() }; val im = DoubleArray(N)
        Fft(N).transform(re, im)
        val w = 2.0.pow(1.0 / 12)
        return DoubleArray(FREQ.size) { i ->
            val a = (FREQ[i] / w * N / FS).toInt().coerceIn(1, N / 2); val b = (FREQ[i] * w * N / FS).toInt().coerceIn(a, N / 2)
            var p = 0.0
            for (k in a..b) p += re[k] * re[k] + im[k] * im[k]
            10 * log10(p / (b - a + 1) + 1e-20)
        }
    }

    /** 한 주파수의 |H|² (돌려 가며 더함) */
    private fun powerAt(x: FloatArray, ch: Int, f: Double): Double {
        val w = 2 * PI * f / FS; val c = cos(w); val s = -sin(w)
        var pr = 1.0; var pi = 0.0; var re = 0.0; var im = 0.0
        for (i in 0 until N) {
            val v = x[2 * i + ch]
            re += v * pr; im += v * pi
            val t = pr * c - pi * s; pi = pr * s + pi * c; pr = t
        }
        return re * re + im * im
    }
}
