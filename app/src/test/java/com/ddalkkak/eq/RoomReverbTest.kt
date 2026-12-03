package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Fir
import com.ddalkkak.eq.dsp.RoomReverb
import com.ddalkkak.eq.dsp.SpatialModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 폰이 100% 방 IR 로 계산한 리버브 4경로 = PC reverb_paths(양 30%) (golden_room_*.wav → golden_reverb30_*.wav) */
class RoomReverbTest {
    private val root = JSONObject(javaClass.classLoader!!.getResource("golden.json").readText())
    private val g = root.getJSONObject("reverb")
    private val m = SpatialModel.parse(root.getJSONObject("spatial").getJSONObject("model"))!!
    private val n = g.getInt("taps")

    private fun wav(name: String): List<FloatArray> {
        val ch = Fir.parse(javaClass.classLoader!!.getResource(name).readBytes()).data.channels
        assertEquals(2, ch.size)
        return ch.map { it.copyOf(n) }
    }

    @Test fun matchesPc() {
        val room = g.getJSONArray("room").let { a -> List(2) { wav(a.getString(it)) } }
        val want = g.getJSONArray("result").let { a -> List(2) { wav(a.getString(it)) } }
        val t0 = System.nanoTime()
        val got = RoomReverb.paths(m, room, g.getDouble("amount"), g.getDouble("drr_db"), g.getDouble("drr_span_db"), n)
        println("계산 ${(System.nanoTime() - t0) / 1e6} ms")
        val peak = g.getDouble("peak")
        var worst = 0.0
        for (s in 0..1) for (e in 0..1) for (i in 0 until n)
            worst = maxOf(worst, abs(got[s][e][i] - want[s][e][i]).toDouble())
        println("최대 차이 ${worst / peak} (peak 대비)")
        assertTrue("최대 차이 $worst (peak $peak)", worst < peak * 1e-4)
    }

    @Test fun headroomTable() {
        val t = listOf(0.0 to 3.0, 10.0 to 3.5, 20.0 to 3.2)
        assertEquals(3.0, RoomReverb.headroomAt(t, 0.0), 1e-9)
        assertEquals(3.5, RoomReverb.headroomAt(t, 5.0), 1e-9)
        assertEquals(3.5, RoomReverb.headroomAt(t, 15.0), 1e-9)
        assertEquals(3.2, RoomReverb.headroomAt(t, 20.0), 1e-9)
        assertEquals(3.2, RoomReverb.headroomAt(t, 90.0), 1e-9)
    }

    @Test fun gainMatchesDrr() {
        assertEquals(1.0, RoomReverb.gain(100.0), 1e-12)
        assertEquals(Math.pow(10.0, -6.0 / 20), RoomReverb.gain(50.0), 1e-12)
        assertEquals(RoomReverb.GRID.size, 479)
        assertEquals(20186.0, RoomReverb.GRID.last(), 1.0)
    }
}
