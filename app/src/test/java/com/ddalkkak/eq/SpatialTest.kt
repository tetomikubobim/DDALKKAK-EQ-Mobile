package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.SpatialIir
import com.ddalkkak.eq.dsp.SpatialModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 가상 스피커 IIR 이 PC(app/core/spatial.py)와 같은 출력인지 (docs/mobile/golden.json 의 spatial). */
class SpatialTest {
    private val root = JSONObject(javaClass.classLoader!!.getResource("golden.json").readText())
    private val g = root.getJSONObject("spatial")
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

    /** 머리 크기 맞춤: 앱 내장 heads 에서 고른 모델 = PC head_model 과 같은 출력 · 24개 모두 있고 지연이 한 샘플씩 */
    @Test fun headModelsMatchPc() {
        val b = JSONObject(java.io.File("src/main/assets/spatial/spatial_builtin.json").readText())
        val hv = b.getJSONObject("heads").getJSONObject("variants")
        assertEquals(24, hv.length())
        for (w in -2..2) for (s in -2..2) {
            if (w == 0 && s == 0) continue
            val v = SpatialModel.parse(hv.getJSONObject("$w,$s"))!!
            assertEquals("$w,$s", m.delaySamples(48000) + w, v.delaySamples(48000))
            assertEquals(m.contra.gainDb + 1.5 * s, v.contra.gainDb, 0.011)
            assertEquals(m.ipsi, v.ipsi)
        }
        val h = g.getJSONObject("head")
        val hm = SpatialModel.parse(hv.getJSONObject("${h.getInt("width")},${h.getInt("shadow")}"))!!
        assertEquals(h.getInt("delay_samples"), hm.delaySamples(48000))
        val n = g.getInt("n")
        val out = FloatArray(2 * n)
        SpatialIir(hm).process(input(n), out)
        val l = h.getJSONArray("out_L"); val r = h.getJSONArray("out_R")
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

    /** 앱에 내장한 모델·방 IR(assets/spatial) = PC 기준값 (PC 에서 모델을 바꾸면 assets 도 다시 복사해야 함) */
    @Test fun builtinMatchesPc() {
        val dir = java.io.File("src/main/assets/spatial")
        val b = JSONObject(java.io.File(dir, "spatial_builtin.json").readText())
        assertEquals(m, SpatialModel.parse(b.getJSONObject("model")))
        val room = com.ddalkkak.eq.dsp.RoomInfo.parse(b.getJSONObject("reverb"))
        assertNotNull(room)
        val rg = root.getJSONObject("reverb")
        assertTrue(room!!.taps == rg.getInt("taps") && room.drrDb == rg.getDouble("drr_db") && room.headroom.size == 11)
        for ((i, side) in listOf("L", "R").withIndex()) {
            val mine = com.ddalkkak.eq.dsp.Fir.parse(java.io.File(dir, "room_$side.wav").readBytes()).data.channels
            val gold = com.ddalkkak.eq.dsp.Fir.parse(javaClass.classLoader!!.getResource(rg.getJSONArray("room").getString(i)).readBytes()).data.channels
            assertTrue(mine.size == 2 && mine.indices.all { mine[it].contentEquals(gold[it]) })
        }
    }
}
