package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.DeepBass
import com.ddalkkak.eq.dsp.DeepBassFx
import com.ddalkkak.eq.dsp.DeepBassSettings
import com.ddalkkak.eq.dsp.DeepBassStage
import com.ddalkkak.eq.dsp.DspCurve
import com.ddalkkak.eq.dsp.DspHeadroom
import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.dsp.Tube
import com.ddalkkak.eq.dsp.TubeProcessor
import com.ddalkkak.eq.dsp.TubeSettings
import com.ddalkkak.eq.dsp.TubeStage
import com.ddalkkak.eq.model.vitalFromJson
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** 딸깍 진공관 · 딥 베이스가 PC 와 같은 값인지 (PC tools/make_dsp_golden.py) */
class TubeTest {
    private val root = JSONObject(javaClass.classLoader!!.getResource("golden_tube.json").readText())
    private val freqs = root.getJSONArray("freqs").doubles()
    private val w = 2 * PI / 48000
    private fun JSONArray.doubles() = DoubleArray(length()) { getDouble(it) }
    private fun JSONArray.each(f: (JSONObject) -> Unit) { for (i in 0 until length()) f(getJSONObject(i)) }

    private fun input(n: Int, level: Double) = FloatArray(2 * n) { k ->
        val i = k / 2
        (level * (if (k % 2 == 0) 0.3 * sin(w * 90 * i) + 0.2 * sin(w * 1234 * i) + 0.1 * sin(w * 7000 * i)
            else 0.2 * sin(w * 130 * i) + 0.15 * sin(w * 2500 * i) + 0.1 * sin(w * 15000 * i))).toFloat()
    }
    /** 엔진과 같은 512 프레임씩 */
    private fun run(d: TubeProcessor, x: FloatArray): FloatArray {
        val y = x.copyOf(); var at = 0; val n = y.size / 2
        while (at < n) { val f = minOf(512, n - at); val b = y.copyOfRange(2 * at, 2 * (at + f)); d.process(b, f); b.copyInto(y, 2 * at); at += f }
        return y
    }

    @Test fun tubeMatchesPc() {
        val n = root.getInt("n"); val step = root.getInt("step")
        root.getJSONArray("tube").each { c ->
            val s = TubeSettings(c.getInt("warm"), c.getInt("clear")); val g = c.getDouble("level")
            val y = run(TubeProcessor(s), input(n, g)); val want = c.getJSONArray("out"); var j = 0; var worst = 0.0
            for (i in 0 until n step step) for (e in 0..1) worst = maxOf(worst, abs(y[2 * i + e] - want.getDouble(j++)))
            assertEquals(want.length(), j); assertTrue("$s 오차 $worst", worst < 2e-6 * maxOf(g, 0.1))
            val r = c.getJSONArray("response_db").doubles(); val got = Tube.responseDb(s, freqs)
            for (i in r.indices) assertEquals("$s ${freqs[i]} Hz", r[i], got[i], 1e-5)
            val d = c.getJSONArray("distortion")
            for (i in 0 until d.length()) assertEquals("$s 왜곡", d.getJSONArray(i).getDouble(1), Tube.distortion(s, d.getJSONArray(i).getDouble(0)), 1e-5)
        }
    }

    @Test fun deepBassMatchesPc() = root.getJSONArray("deep").each { c ->
        val s = DeepBassSettings(c.getInt("amount"), c.getInt("hz")); val r = c.getJSONArray("response_db").doubles(); val got = DeepBass.responseDb(s, freqs)
        for (i in r.indices) assertEquals("$s ${freqs[i]} Hz", r[i], got[i], 1e-3)
    }

    @Test fun headroomMatchesPc() = root.getJSONArray("preamp").each { c ->
        val b = c.getJSONObject("blocks"); val d = b.optJSONObject("deepbass"); val t = b.optJSONObject("tube")
        val h = DspHeadroom.db(b.optJSONObject("vital")?.let(::vitalFromJson), d?.let { DeepBassSettings(it.getInt("amount"), it.getInt("hz")) },
            t?.let { TubeSettings(it.getInt("warm"), it.getInt("clear")) }, listOf(DoubleArray(Eq.PREAMP_GRID.size)), 0.0)
        // 폰은 10 Hz 까지 봄 (PC 는 20 Hz 까지) → 그 아래에서 더 커지는 딥 베이스는 조금 더 내림
        val more = if (d == null) 0.0 else 1.2
        assertTrue("$b: PC ${c.getDouble("db")} · 폰 $h", h > -c.getDouble("db") - 0.15 && h < -c.getDouble("db") + more + 0.15)
    }

    /** EQ 가 저음을 깎아 두었으면 그만큼은 안 내려도 됨 */
    @Test fun headroomUsesRoomLeftByEq() {
        val cut = DoubleArray(Eq.PREAMP_GRID.size) { if (Eq.PREAMP_GRID[it] < 300) -20.0 else 0.0 }
        assertTrue(DspHeadroom.db(null, DeepBassSettings(100, 20), null, listOf(cut), 0.0) < 0.5)
        assertTrue(DspHeadroom.db(null, DeepBassSettings(100, 20), null, listOf(cut, DoubleArray(cut.size)), 0.0) > 8)
        assertEquals(0.0, DspHeadroom.db(null, null, null, listOf(cut), 0.0), 0.0)
    }

    /** 프리앰프가 뒤에 있어도, 먼저 줄인 소리를 넣은 것(PC)과 같음 */
    @Test fun preampBehindIsTheSame() {
        val g = 10.0.pow(-9 / 20.0); val s = TubeSettings(60, 40)
        val a = run(TubeProcessor(s), input(9600, g)); val b = run(TubeProcessor(s, -9.0), input(9600, 1.0))
        for (i in a.indices) assertEquals(a[i] / g, b[i].toDouble(), 2e-6)
    }

    @Test fun graphMatchesFormula() {
        val d = DeepBassSettings(80, 40); val t = TubeSettings(70, 45)
        val r = DspCurve.measure(null, null, deep = d, tube = t); val a = DeepBass.responseDb(d, DspCurve.FREQ); val b = Tube.responseDb(t, DspCurve.FREQ)
        // 맨 위는 오버샘플 거르기, 또렷함은 식이 표의 어림이라 조금 다름
        for (i in a.indices) if (DspCurve.FREQ[i] < 18000) assertEquals("${DspCurve.FREQ[i]} Hz", a[i] + b[i], r.same[i], 0.3)
    }

    @Test fun edgesStayFinite() {
        for (s in listOf(TubeSettings(100, 100), TubeSettings(0, 100), TubeSettings(1, 0))) {
            val p = TubeProcessor(s, -20.0); val x = FloatArray(1024) { if (it % 7 == 0) Float.NaN else if (it % 5 == 0) Float.POSITIVE_INFINITY else 1e6f }
            p.process(x, 512); assertTrue("$s", x.all { it.isFinite() })
            var y = FloatArray(1024); repeat(200) { y = FloatArray(1024); p.process(y, 512) }
            assertTrue("$s 다시 조용해짐 ${y.maxOf { abs(it) }}", y.all { abs(it) < 1e-3f })
        }
    }

    @Test fun offIsUntouched() {
        val x = input(512, 1.0); val t = TubeStage(48000, 512); val d = DeepBassStage(48000, 512)
        fun both(y: FloatArray) { d.process(y); t.process(y) }
        t.set(TubeSettings(0, 0)); d.set(DeepBassSettings(0, 20))
        val y = x.copyOf(); both(y); assertTrue(x.contentEquals(y))
        t.set(TubeSettings(50, 50)); d.set(DeepBassSettings(100, 40)); repeat(20) { both(x.copyOf()) }
        val on = x.copyOf(); both(on); assertTrue(!x.contentEquals(on) && on.all { it.isFinite() })
        t.set(null); d.set(null); repeat(20) { both(x.copyOf()) }
        val off = x.copyOf(); both(off); assertTrue(x.contentEquals(off))
        val z = x.copyOf(); DeepBassFx(DeepBassSettings(0, 20)).process(z, 512); assertTrue(x.contentEquals(z))
    }
}
