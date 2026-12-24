package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Limiter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class LimiterTest {
    private fun run(lim: Limiter, x: FloatArray, block: Int = 512): FloatArray {
        val y = x.copyOf()
        var s = 0
        while (s < y.size / 2) {
            val f = minOf(block, y.size / 2 - s)
            val b = y.copyOfRange(2 * s, 2 * (s + f))
            lim.process(b, f)
            b.copyInto(y, 2 * s)
            s += f
        }
        return y
    }

    /** 넘지 않을 땐 늦춘 것 말고 샘플이 정확히 같음 */
    @Test fun transparentBelowCeiling() {
        val lim = Limiter()
        val n = 48000
        val x = FloatArray(2 * n) { i -> (0.85 * sin(i * 0.013 + (i % 2) * 0.7)).toFloat() }
        val y = run(lim, x)
        val d = lim.latency
        for (i in d until n) {
            assertEquals(x[2 * (i - d)], y[2 * i], 0f)
            assertEquals(x[2 * (i - d) + 1], y[2 * i + 1], 0f)
        }
    }

    /** 큰 소리 · 갑자기 튀는 소리: 출력이 ceiling 을 절대 넘지 않음 · 게인 변화가 매끈함 */
    @Test fun neverExceedsAndSmooth() {
        val lim = Limiter()
        val n = 48000
        val rnd = java.util.Random(5)
        val x = FloatArray(2 * n) { i ->
            val f = i / 2
            val base = 0.5 * sin(f * 0.05)
            val burst = if (f in 10000..10003 || f in 30000..34000) 1.8 else 1.0
            (base * burst * 2.2 + rnd.nextGaussian() * 0.05).toFloat()
        }
        val y = run(lim, x, 333)
        var maxStep = 0f
        var prevG = Float.NaN
        val d = lim.latency
        for (i in 0 until n) {
            assertTrue("[$i] ${y[2 * i]}", abs(y[2 * i]) <= Limiter.CEILING + 1e-6f)
            assertTrue(abs(y[2 * i + 1]) <= Limiter.CEILING + 1e-6f)
            if (i >= d) {
                val xi = x[2 * (i - d)]
                if (abs(xi) > 0.05f) {
                    val g = y[2 * i] / xi
                    if (!prevG.isNaN()) maxStep = maxOf(maxStep, abs(g - prevG))
                    prevG = g
                }
            }
        }
        assertTrue("게인이 한 샘플에 너무 크게 바뀜 $maxStep", maxStep < 0.05f)
    }

    /** 줄였다가 다시 조용해지면 게인이 정확히 1 로 돌아옴 */
    @Test fun recoversToUnity() {
        val lim = Limiter()
        val x = FloatArray(2 * 48000)
        for (i in 0 until 200) { x[2 * i] = 2f; x[2 * i + 1] = -2f }
        for (i in 200 until 48000) { x[2 * i] = 0.3f; x[2 * i + 1] = 0.3f }
        run(lim, x)
        assertEquals(1f, lim.gain, 0f)
    }

    /** 컨볼루션 설정 (0 dBFS): 0 을 넘지 않는 소리는 피크가 -1 dBFS 를 넘어도 그대로. 끄면 넘는 소리도 늦추기만 */
    @Test fun fullScaleAndOff() {
        val n = 24000
        for ((amp, on) in listOf(0.9886 to true, 1.8 to false)) {
            val lim = Limiter(ceiling = 1f).also { it.enabled = on }
            val x = FloatArray(2 * n) { i -> (amp * sin(2 * Math.PI * 100 * (i / 2) / 48000)).toFloat() }
            val y = run(lim, x)
            for (i in lim.latency until n) assertEquals(x[2 * (i - lim.latency)], y[2 * i], 0f)
        }
        val lim = Limiter(ceiling = 1f)
        val y = run(lim, FloatArray(2 * n) { i -> (1.8 * sin(2 * Math.PI * 100 * (i / 2) / 48000)).toFloat() })
        assertTrue(y.all { abs(it) <= 1f + 1e-6f })
    }
}
