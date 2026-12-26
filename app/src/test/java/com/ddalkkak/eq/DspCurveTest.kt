package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.DspCurve
import com.ddalkkak.eq.dsp.SpatialModel
import com.ddalkkak.eq.dsp.Vital
import com.ddalkkak.eq.dsp.VitalSettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** DSP 탭 그래프: 처리 코드로 잰 곡선이 식으로 구한 응답과 같은지 */
class DspCurveTest {
    private val m = SpatialModel.parse(JSONObject(javaClass.classLoader!!.getResource("golden.json").readText()).getJSONObject("spatial").getJSONObject("model"))!!
    private fun same(what: String, want: DoubleArray, got: DoubleArray) {
        for (i in want.indices) assertEquals("$what ${DspCurve.FREQ[i]} Hz", want[i], got[i], 0.05)
    }

    @Test fun nothingIsFlat() {
        val r = DspCurve.measure(null, null)
        same("원음", DoubleArray(DspCurve.FREQ.size), r.same); assertNull(r.cross)
    }

    @Test fun vitalMatchesFormula() {
        for (v in listOf(VitalSettings(), VitalSettings(process = 80.0, bass = 60.0, midHi = 4000.0, lcGain = 50.0), VitalSettings(bass = -100.0, bassComp = 70.0, drive = 60.0),
            VitalSettings(split = true, soft = 70.0, tight = 40.0, drive = -40.0, bassComp = 30.0))) {
            val r = DspCurve.measure(v, null)
            val t = Vital.trimDb(v)
            same("Vital", Vital.responseDb(v, DspCurve.FREQ).map { it + t }.toDoubleArray(), r.same)
            assertNull("좌우를 안 섞음", r.cross)
        }
        assertTrue("넓히면 반대쪽에도", DspCurve.measure(VitalSettings(expander = 50.0), null).cross != null)
    }

    @Test fun centerIsBothEarsTogether() {
        val r = DspCurve.measure(null, m)
        // 가운데 소리 = 같은 쪽 + 늦게 온 반대쪽 (임펄스를 양쪽에 넣은 것과 식으로 더한 것)
        val n = 16384; val x = FloatArray(2 * n).also { it[0] = 1f; it[1] = 1f }; val y = FloatArray(2 * n)
        com.ddalkkak.eq.dsp.SpatialIir(m).process(x, y)
        for (k in DspCurve.FREQ.indices step 8) {
            val w = 2 * Math.PI * DspCurve.FREQ[k] / 48000; var re = 0.0; var im = 0.0
            for (i in 0 until n) { re += y[2 * i] * Math.cos(w * i); im -= y[2 * i] * Math.sin(w * i) }
            assertEquals("${DspCurve.FREQ[k]} Hz", 10 * Math.log10(re * re + im * im), r.center[k], 0.05)
        }
        for (k in DspCurve.FREQ.indices) if (DspCurve.FREQ[k] in 150.0..300.0) {
            assertTrue("한쪽만 보면 줄지만", r.same[k] < -4); assertEquals("가운데는 그대로", 0.0, r.center[k], 0.6)
        }
        val v = DspCurve.measure(VitalSettings(), null)
        assertTrue("안 섞으면 같은 곡선", v.center === v.same)
    }

    @Test fun restingProfileHasNoEq() {
        val p = com.ddalkkak.eq.model.Profile("a", "이어폰", filters = m.center.filters, manualPreamp = -9.0, autoPreamp = false, balance = mapOf("1000" to 2.0), firName = "x.wav", gainL = 3.0)
        val q = p.withoutEq()
        assertEquals(0.0, q.preamp, 0.0); assertEquals(0.0, q.appliedPreamp(null), 0.0); assertNull(q.channels()); assertTrue(!q.hasFir)
        for (c in q.curvesDb(null, DspCurve.FREQ)) assertTrue(c.all { it == 0.0 })
        val ir = com.ddalkkak.eq.dsp.Convolver.irFor(q.filters, q.preamp, q.channels())
        for (h in ir) { assertEquals(1f, h[0], 1e-6f); assertTrue(h.drop(1).all { kotlin.math.abs(it) < 1e-6f }) }
        assertEquals("다시 만들어도 같은 값 (IR 을 또 안 만듦)", q, p.withoutEq())
    }

    @Test fun crossfeedMatchesFilters() {
        val r = DspCurve.measure(null, m)
        val c = Biquad.chainDb(m.center.filters, DspCurve.FREQ); val i = Biquad.chainDb(m.ipsi.filters, DspCurve.FREQ); val x = Biquad.chainDb(m.contra.filters, DspCurve.FREQ)
        same("같은 쪽", DoubleArray(c.size) { c[it] + i[it] + m.center.gainDb + m.ipsi.gainDb }, r.same)
        same("반대쪽", DoubleArray(c.size) { c[it] + x[it] + m.center.gainDb + m.contra.gainDb }, r.cross!!)
    }
}
