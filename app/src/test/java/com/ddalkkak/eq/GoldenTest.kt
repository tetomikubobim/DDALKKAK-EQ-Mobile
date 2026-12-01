package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Balance
import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.ChannelEq
import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.dsp.geomspace
import com.ddalkkak.eq.engine.EqEngine
import com.ddalkkak.eq.model.Profile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** PC 기준값(docs/mobile/golden.json)과 같은 계산인지. golden.json 은 PC 저장소에서 복사해 옴. */
class GoldenTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden.json").readText())
    private val freqs = g.getJSONArray("freqs").let { a -> DoubleArray(a.length()) { a.getDouble(it) } }

    @Test fun chains() {
        val chains = g.getJSONArray("chains")
        for (i in 0 until chains.length()) {
            val c = chains.getJSONObject(i)
            val flt = Profile.parseFilters(c.getJSONArray("filters"))
            val want = c.getJSONArray("response_db")
            for (j in freqs.indices) {
                val got = Biquad.chainDb(flt, freqs[j])
                assertEquals("chain $i @ ${freqs[j]}", want.getDouble(j), got, 0.01)
            }
            assertEquals("preamp $i", c.getDouble("preamp"), Eq.autoPreamp(flt), 1e-9)
            assertEquals("loudness $i", c.getDouble("bypass_match_db"), Eq.loudnessOffsetDb(flt, c.getDouble("preamp")), 0.05)
        }
    }

    @Test fun balance() {
        val bals = g.getJSONArray("balances")
        val f = geomspace(300.0, 18000.0, 240).filter { it in 700.0..14000.0 }
        for (i in 0 until bals.length()) {
            val b = bals.getJSONObject(i)
            val bands = b.getJSONObject("bands").let { o -> o.keys().asSequence().associateWith { o.getDouble(it) } }
            val want = b.getJSONArray("diff_db")
            for (j in freqs.indices) assertEquals("diff $i @ ${freqs[j]}", want.getDouble(j), Balance.diffDb(bands, freqs[j]), 1e-3)
            val (l, r) = Balance.channels(bands)!!
            var err = 0.0
            for (x in f) err = maxOf(err, abs((r.responseDb(x) - l.responseDb(x)) - Balance.diffDb(bands, x)))
            assertTrue("fit $i err $err", err < 0.7)
            // 깎기만
            for (x in f) assertTrue(l.responseDb(x) <= 1e-6 && r.responseDb(x) <= 1e-6)
        }
        assertNull(Balance.channels(emptyMap()))
        assertNull(Balance.channels(mapOf("1k" to 0.0)))
        val one = Balance.channels(mapOf("1k" to 1.0))!!
        assertEquals(ChannelEq(-1.0, emptyList()), one.first)
        assertEquals(ChannelEq(0.0, emptyList()), one.second)
    }

    @Test fun compareGainsNeverBoost() {
        // EQ 쪽이 4dB 작음 → 원음을 4dB 낮춤, EQ 는 그대로
        assertEquals(0.0 to -4.0, Eq.compareGains(-4.0))
        // EQ 쪽이 2dB 큼 → EQ 를 2dB 낮춤
        assertEquals(-2.0 to 0.0, Eq.compareGains(2.0))
    }

    @Test fun engineRender() {
        val b = JSONObject(javaClass.classLoader!!.getResource("golden.json").readText()).getJSONArray("chains").getJSONObject(3)
        val p = Profile(id = "t", name = "t", filters = Profile.parseFilters(b.getJSONArray("filters")),
            balance = mapOf("1k" to 1.0))
        assertEquals(EqEngine.render(p, false, false, false), com.ddalkkak.eq.engine.EngineParams.OFF)
        val lay = com.ddalkkak.eq.dsp.DpModel.BandLayout(20f)
        val on = EqEngine.render(p, true, false, false, layout = lay)
        // 대역 게인 = 그 대역이 덮는 칸들의 PEQ 응답 (최소·최대의 가운데), 대역 수는 배치 그대로
        assertEquals(lay.size, on.cutoffs.size)
        val binHz = lay.fs.toDouble() / lay.n
        val i = on.cutoffs.indexOfFirst { it > 3000 }
        val s0 = (on.cutoffs[i - 1] / binHz).toInt() + 1
        val s1 = (on.cutoffs[i] / binHz + 0.5).toInt()
        val v = (s0..s1).map { Biquad.chainDb(p.filters, it * binHz) }
        assertEquals((v.min() + v.max()) / 2, on.bandsL[i].toDouble(), 1e-3)
        assertEquals((p.preamp - 1.0).toFloat(), on.gainL, 1e-4f)
        assertEquals(p.preamp.toFloat(), on.gainR, 1e-4f)
        val by = EqEngine.render(p, true, true, true)
        assertTrue(by.bandsL.all { it == 0f } && by.gainL <= 0f)
    }
}
