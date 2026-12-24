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
        for (v in listOf(VitalSettings(), VitalSettings(process = 80.0, bass = 60.0, midHi = 4000.0, lcGain = 50.0), VitalSettings(bass = -100.0, bassComp = 70.0, drive = 60.0))) {
            val r = DspCurve.measure(v, null)
            val t = Vital.trimDb(v)
            same("Vital", Vital.responseDb(v, DspCurve.FREQ).map { it + t }.toDoubleArray(), r.same)
            assertNull("좌우를 안 섞음", r.cross)
        }
        assertTrue("넓히면 반대쪽에도", DspCurve.measure(VitalSettings(expander = 50.0), null).cross != null)
    }

    @Test fun crossfeedMatchesFilters() {
        val r = DspCurve.measure(null, m)
        val c = Biquad.chainDb(m.center.filters, DspCurve.FREQ); val i = Biquad.chainDb(m.ipsi.filters, DspCurve.FREQ); val x = Biquad.chainDb(m.contra.filters, DspCurve.FREQ)
        same("같은 쪽", DoubleArray(c.size) { c[it] + i[it] + m.center.gainDb + m.ipsi.gainDb }, r.same)
        same("반대쪽", DoubleArray(c.size) { c[it] + x[it] + m.center.gainDb + m.contra.gainDb }, r.cross!!)
    }
}
