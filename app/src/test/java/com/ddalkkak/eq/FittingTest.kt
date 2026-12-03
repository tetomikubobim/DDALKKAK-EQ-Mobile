package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.AutoEqSettings
import com.ddalkkak.eq.dsp.Fitting
import com.ddalkkak.eq.dsp.Fr
import com.ddalkkak.eq.model.Profile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/** AutoEQ 피팅이 PC(docs/mobile/golden_phone.json, tools/make_phone_golden.py)와 같은 결과인지 */
class FittingTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden_phone.json").readText())

    private fun JSONArray.d() = DoubleArray(length()) { getDouble(it) }
    private fun JSONObject.arrOrNull(k: String) = if (isNull(k)) null else getJSONArray(k).d()

    @Test fun grid() {
        val o = g.getJSONObject("grid")
        assertEquals(o.getInt("n"), Fr.GRID.size)
        assertEquals(o.getDouble("first"), Fr.GRID.first(), 1e-9)
        assertEquals(o.getDouble("last"), Fr.GRID.last(), 1e-6)
    }

    /** 원하는 보정 곡선(스무딩·좁은 골 제한·상한·페이드)은 PC 와 같은 값 */
    @Test fun desiredCorrectionExact() {
        val cases = g.getJSONArray("fit")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val s = AutoEqSettings.fromJson(c.getJSONObject("settings"))
            val m = Fr.alignTo(c.getJSONArray("measurement").d(), c.getJSONArray("target").d())
            val t = c.getJSONArray("target").d()
            val e = Fitting.desiredCorrection(m, t, s, c.arrOrNull("extra"), c.arrOrNull("base"), c.arrOrNull("pref"))
            val want = c.getJSONArray("desired").d()
            val cap = Fitting.boostCap(s, c.arrOrNull("extra"), c.arrOrNull("base"), c.arrOrNull("pref"))
            val wantCap = c.getJSONArray("cap").d()
            for (j in e.indices) {
                assertEquals("${c.getString("name")} desired @${Fr.GRID[j]}", want[j], e[j], 1e-4)
                assertEquals("${c.getString("name")} cap @${Fr.GRID[j]}", wantCap[j], cap[j], 1e-4)
            }
        }
    }

    /**
     * 피팅 결과: 최적화 방식이 달라 필터 숫자는 다를 수 있음 → 같은 기준(원하는 보정 곡선, 범위 안 가중 RMS)으로
     * 폰 오차가 PC 오차 + 0.15dB 안이고, 두 보정 결과 곡선 차이가 작으면 통과.
     */
    @Test fun fitMatchesPc() {
        val cases = g.getJSONArray("fit")
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            val s = AutoEqSettings.fromJson(c.getJSONObject("settings"))
            val meas = c.getJSONArray("measurement").d(); val t = c.getJSONArray("target").d()
            val t0 = System.currentTimeMillis()
            val r = Fitting.fitPeq(meas, t, s, extra = c.arrOrNull("extra"), base = c.arrOrNull("base"), pref = c.arrOrNull("pref"))
            val ms = System.currentTimeMillis() - t0
            val pcF = Profile.parseFilters(c.getJSONArray("filters"))
            val pcAfter = c.getDouble("error_after")
            assertEquals("$name before", c.getDouble("error_before"), r.errorBefore, 1e-3)
            // 같은 원하는 곡선 대비 두 결과의 차이 (8k 아래 범위 안)
            val pcResp = Fitting.chainDb(pcF); val myResp = Fitting.chainDb(r.filters)
            val w = Fitting.weights(s); val ins = Fitting.inside(s)
            val wi = DoubleArray(w.size) { if (ins[it]) w[it] else 0.0 }
            val diff = Fitting.weightedRms(DoubleArray(w.size) { myResp[it] - pcResp[it] }, wi)
            println("  $name: PC ${"%.3f".format(pcAfter)} (${pcF.size}개) / 폰 ${"%.3f".format(r.errorAfter)} (${r.filters.size}개) " +
                "· 두 결과 차이 RMS ${"%.2f".format(diff)} dB · ${ms}ms")
            assertTrue("$name 폰 오차 ${r.errorAfter} > PC $pcAfter + 0.15", r.errorAfter <= pcAfter + 0.15)
            assertTrue("$name 결과 차이 $diff", diff < 0.6)
            assertTrue("$name 필터 수", r.filters.size <= s.nFilters)
            for (f in r.filters) {
                assertTrue("$name 범위 $f", f.gain in s.gLo..s.gHi && f.q in s.qLo - 1e-6..s.qHi + 1e-6)
            }
            // 극저역·중고역 상한: 결과 응답이 상한을 크게 넘지 않음
            val cap = Fitting.boostCap(s, c.arrOrNull("extra"), c.arrOrNull("base"), c.arrOrNull("pref"))
            val over = myResp.indices.maxOf { myResp[it] - cap[it] }
            val pcOver = pcResp.indices.maxOf { pcResp[it] - cap[it] }
            assertTrue("$name 상한 넘음 $over (PC $pcOver)", over <= maxOf(pcOver, 0.0) + 0.5)
        }
    }

    @Test fun readText() {
        val txt = "* comment\nFrequency\tdB\n" + (0 until 20).joinToString("\n") { "${100 * (it + 1)}, ${it * 0.5}" } + "\n100,9\n"
        val (f, d) = Fr.readText(txt)
        assertEquals(20, f.size)
        assertEquals(0.0, d[0], 1e-12)
        assertTrue((1 until f.size).all { f[it] > f[it - 1] })
        val y = Fr.toGrid(f, d)
        assertEquals(0.0, y[0], 1e-12)                  // 범위 밖 = 끝값
        assertEquals(9.5, y.last(), 1e-12)
        assertTrue(abs(Fr.at(y, 1000.0) - 4.5) < 0.05)
        val sm = Fr.smooth(DoubleArray(480) { if (it == 240) 1.0 else 0.0 }, 6.0)
        assertEquals(1.0, sm.sum(), 1e-9)
        assertEquals(1.0 / 9, sm[240], 1e-12)           // 1/6 옥타브 = 반폭 4 → 9칸
        assertTrue(sqrt(1.0) == 1.0)
    }
}
