package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.SpatialIir
import com.ddalkkak.eq.dsp.SpatialModel
import com.ddalkkak.eq.model.Profile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 가상 스피커 IIR 이 PC(app/core/spatial.py)와 같은 출력인지 (docs/mobile/golden.json 의 spatial). */
class SpatialTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden.json").readText()).getJSONObject("spatial")
    private val m = SpatialModel.parse(g.getJSONObject("model"))!!

    private fun input(n: Int): FloatArray = FloatArray(2 * n).also { it[0] = 1f; it[2 * 3 + 1] = 0.5f }

    @Test fun matchesPc() {
        val n = g.getInt("n")
        assertEquals(g.getInt("delay_samples"), m.delaySamples(48000))
        val out = FloatArray(2 * n)
        SpatialIir(m).process(input(n), out)
        val l = g.getJSONArray("out_L"); val r = g.getJSONArray("out_R")
        for (i in 0 until n) {
            assertEquals("L[$i]", l.getDouble(i), out[2 * i].toDouble(), 1e-5)
            assertEquals("R[$i]", r.getDouble(i), out[2 * i + 1].toDouble(), 1e-5)
        }
    }

    @Test fun blocksAndInPlace() {
        val n = 64
        val whole = FloatArray(2 * n)
        SpatialIir(m).process(input(n), whole)
        val p = SpatialIir(m)
        val x = input(n)
        for (s in 0 until n step 10) {
            val f = minOf(10, n - s)
            val blk = x.copyOfRange(2 * s, 2 * (s + f))
            p.process(blk, blk, f)                       // 같은 배열에 덮어써도 됨 (ConvEngine 이 그렇게 씀)
            for (i in 0 until 2 * f) assertTrue(abs(blk[i] - whole[2 * s + i]) < 1e-7)
        }
    }

    /** 리버브: 입력마다 두 IR 로 컨볼루션해서 더한 것 = 직접 계산 (블록 여러 개에 걸쳐서) */
    @Test fun reverbAddsTrueStereo() {
        val b = 64
        val rnd = java.util.Random(3)
        fun ir(n: Int) = FloatArray(n) { (rnd.nextGaussian() * 0.1).toFloat() }
        val ll = ir(150); val lr = ir(150); val rl = ir(150); val rr = ir(150)
        val rv = com.ddalkkak.eq.dsp.Reverb(listOf(ll, lr), listOf(rl, rr), b)
        val frames = b * 5
        val x = FloatArray(frames * 2) { (rnd.nextGaussian() * 0.3).toFloat() }
        val got = FloatArray(frames * 2)
        for (k in 0 until frames / b) {
            val o = FloatArray(b * 2)
            rv.addTo(x.copyOfRange(2 * b * k, 2 * b * (k + 1)), o)
            o.copyInto(got, 2 * b * k)
        }
        for (i in 0 until frames) {
            var yl = 0.0; var yr = 0.0
            for (j in 0..minOf(i, 149)) {
                val xl = x[2 * (i - j)].toDouble(); val xr = x[2 * (i - j) + 1].toDouble()
                yl += xl * ll[j] + xr * rl[j]; yr += xl * lr[j] + xr * rr[j]
            }
            assertEquals("L[$i]", yl, got[2 * i].toDouble(), 1e-4)
            assertEquals("R[$i]", yr, got[2 * i + 1].toDouble(), 1e-4)
        }
    }

    @Test fun profileRoundTrip() {
        val b = JSONObject().put("format", "ddalkkak-mobile").put("version", 1)
            .put("profile", JSONObject().put("name", "x")).put("peq", JSONObject().put("preamp", -3.0).put("filters", org.json.JSONArray()))
            .put("spatial", g.getJSONObject("model"))
        val p = Profile.fromBundle(b, "pc")
        assertNotNull(p.spatial); assertTrue(p.spatialActive)
        assertTrue(!p.hasReverb && !p.reverbActive && kotlin.math.abs(p.spatialHeadroomDb - m.headroomDb) < 1e-9)
        b.getJSONObject("spatial").put("room", true).put("reverb", JSONObject().put("headroom_db", 3.8))
        val pr = Profile.fromBundle(b, "pc")
        assertTrue(pr.hasReverb && pr.reverbActive && pr.spatialHeadroomDb == 3.8)
        assertEquals(pr, Profile.fromJson(pr.toJson()))
        assertTrue(!pr.copy(spatialOn = false).reverbActive)
        assertEquals(p, Profile.fromJson(p.toJson()))
        // PC v1.3.1+: 100% 방 IR + 양별 headroom 표 → 폰에서 양 조절
        b.getJSONObject("spatial").getJSONObject("reverb").put("amount", 40)
            .put("room", JSONObject().put("taps", 19200).put("drr_db", 9.0).put("drr_span_db", 12.0))
            .put("headroom_table", org.json.JSONArray("[[0, 3.0], [10, 3.2], [50, 3.6], [100, 4.0]]"))
        val rm = Profile.fromBundle(b, "pc")
        assertTrue(rm.hasRoom && rm.roomAmount == 40.0 && rm.spatialHeadroomDb == 3.6)
        val rm2 = rm.copy(reverbAmount = 100.0)
        assertTrue(rm2.spatialHeadroomDb == 4.0)
        assertEquals(rm2, Profile.fromJson(rm2.toJson()))
        assertTrue(Profile.fromJson(rm2.toJson()).let { it.hasRoom && it.roomAmount == 100.0 && it.spatial!!.roomIr!!.headroom.size == 4 })
        assertTrue("양 0% = 리버브 끔", !rm.copy(reverbAmount = 0.0).reverbActive && rm.copy(reverbAmount = 0.0).spatialHeadroomDb == m.headroomDb)
        val old = Profile.fromBundle(b.also { it.remove("spatial") }, "pc")
        assertTrue(old.spatial == null && !old.spatialActive)
    }
}
