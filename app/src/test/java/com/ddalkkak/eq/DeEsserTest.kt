package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.DeEsser
import com.ddalkkak.eq.dsp.DeEsserSettings
import com.ddalkkak.eq.dsp.DeEsserStage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** 디에서가 PC 엔진(DeEsser.h)과 같은 값인지 (PC tools/make_dsp_golden.py) */
class DeEsserTest {
    private val root = JSONObject(javaClass.classLoader!!.getResource("golden_deesser.json").readText())
    private val w = 2 * PI / 48000

    private fun input(n: Int, level: Double) = FloatArray(2 * n) { k ->
        val i = k / 2; val s = if (i / 2400 % 2 == 1) 0.3 * sin(w * 7000 * i) else 0.0
        (level * (if (k % 2 == 0) 0.2 * sin(w * 1000 * i) + s else 0.1 * sin(w * 700 * i) + 0.5 * s)).toFloat()
    }
    private fun run(d: DeEsser, x: FloatArray): FloatArray {
        val y = x.copyOf(); var at = 0; val n = y.size / 2
        while (at < n) { val f = minOf(512, n - at); val b = y.copyOfRange(2 * at, 2 * (at + f)); d.process(b, f); b.copyInto(y, 2 * at); at += f }
        return y
    }

    @Test fun matchesPc() {
        val n = root.getInt("n"); val step = root.getInt("step"); val cases = root.getJSONArray("cases")
        for (k in 0 until cases.length()) {
            val c = cases.getJSONObject(k); val g = c.getDouble("level")
            val y = run(DeEsser(DeEsserSettings(c.getInt("amount"), c.getInt("freq"))), input(n, g))
            val want = c.getJSONArray("out"); var j = 0; var worst = 0.0
            for (i in 0 until n step step) for (e in 0..1) worst = maxOf(worst, abs(y[2 * i + e] - want.getDouble(j++)))
            assertEquals(want.length(), j)
            assertTrue("$k 오차 $worst", worst < 1e-6 * g + 1e-9)
        }
    }

    /** 튀는 순간만 줄고, 그 사이의 소리는 그대로 · 프리앰프가 뒤에 있어도 PC 와 같음 */
    @Test fun onlyBurstsAreReduced() {
        val x = input(48000, 1.0); val y = run(DeEsser(DeEsserSettings(100, 7000)), x)
        fun rms(a: FloatArray, from: Int, to: Int) = Math.sqrt((from until to).sumOf { a[2 * it].toDouble().pow(2) } / (to - from))
        assertTrue(rms(y, 2900, 4700) < rms(x, 2900, 4700) * 0.8)
        // 안 튀는 소리는 (막 시작한 순간이 지나면) 샘플까지 그대로
        val plain = FloatArray(96000) { k -> (0.2 * sin(w * 1000 * (k / 2)) + 0.01 * sin(w * 7000 * (k / 2))).toFloat() }
        val p = run(DeEsser(DeEsserSettings()), plain)
        for (k in 48000 until 96000) assertEquals(plain[k], p[k], 0f)
        val g = 10.0.pow(-20 / 20.0); val quiet = 0.004           // 프리앰프 -20 dB 를 거치면 -60 dB 아래
        val a = run(DeEsser(DeEsserSettings(100, 7000)), input(9600, quiet * g)); val b = run(DeEsser(DeEsserSettings(100, 7000), -20.0), input(9600, quiet))
        for (i in a.indices) assertEquals(a[i] / g, b[i].toDouble(), 1e-8)
    }

    @Test fun stageOffIsUntouched() {
        val st = DeEsserStage(48000, 512); val x = input(512, 1.0)
        val y = x.copyOf(); st.process(y); assertTrue(x.contentEquals(y))
        st.set(DeEsserSettings(0)); st.process(y); assertTrue(x.contentEquals(y))
        st.set(DeEsserSettings(100)); repeat(20) { st.process(x.copyOf()) }
        st.set(null); repeat(20) { st.process(x.copyOf()) }
        val z = x.copyOf(); st.process(z); assertTrue(x.contentEquals(z))
    }
}
