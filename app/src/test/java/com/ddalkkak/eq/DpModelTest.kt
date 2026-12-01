package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.DpModel
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.dsp.geomspace
import com.ddalkkak.eq.engine.EqEngine
import com.ddalkkak.eq.model.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 폰 EQ 엔진(AOSP DPFrequency) 재현과 대역 배치. 기준값은 PC 에서 numpy 로 같은 처리를 돌린 결과 */
class DpModelTest {
    @Test fun blockSize() {
        assertEquals(512, DpModel.blockSize(10f, 48000))      // 480 → 512
        assertEquals(1024, DpModel.blockSize(20f, 48000))
        assertEquals(4096, DpModel.blockSize(85f, 48000))
    }

    @Test fun flatIsTransparent() {
        val n = 512
        val g = DoubleArray(n / 2 + 1) { 1.0 }
        val r = DpModel.response(g, n, 48000, doubleArrayOf(50.0, 1000.0, 15000.0))
        for (v in r) assertEquals(0.0, v, 0.01)               // √Hann 50% 겹침 = 그대로 복원
    }

    private fun maxBassErr(flt: List<Filter>, frame: Float): Double {
        val lay = DpModel.BandLayout(frame)
        val prm = EqEngine.render(Profile(id = "t", name = "t", filters = flt), true, false, false, false, lay)
        val g = DpModel.binGains(prm.cutoffs, prm.bandsL, lay.n, lay.fs)
        val f = geomspace(20.0, 200.0, 16)
        val got = DpModel.response(g, lay.n, lay.fs, f)
        val want = Biquad.chainDb(flt, f)
        return f.indices.maxOf { abs(got[it] - want[it]) }
    }

    @Test fun bassShelfAccuracy() {
        val harman = listOf(Filter(FilterType.LSC, 105.0, 8.0, 0.7))
        // PC numpy 재현: 개선 배치 10ms 1.1dB, 20ms 0.3dB, 40ms 0.1dB
        assertTrue(maxBassErr(harman, 10f) < 1.3)
        assertTrue(maxBassErr(harman, 20f) < 0.45)
        assertTrue(maxBassErr(harman, 40f) < 0.2)
    }

    @Test fun layoutCoversAllBins() {
        for (ms in listOf(10f, 20f, 40f, 85f)) {
            val lay = DpModel.BandLayout(ms)
            assertTrue(lay.size <= 128)
            assertEquals(48000f / 2, lay.cutoffs.last(), 1f)   // 마지막 대역이 나이퀴스트까지
            // 칸 경계가 순서대로
            for (i in 1 until lay.size) assertTrue(lay.cutoffs[i] > lay.cutoffs[i - 1])
        }
    }

    private fun maxErr(flt: List<Filter>, frame: Float, lo: Double, hi: Double): Double {
        val lay = DpModel.BandLayout(frame)
        val prm = EqEngine.render(Profile(id = "t", name = "t", filters = flt), true, false, false, false, lay)
        val g = DpModel.binGains(prm.cutoffs, prm.bandsL, lay.n, lay.fs)
        val f = geomspace(lo, hi, 40)
        val got = DpModel.response(g, lay.n, lay.fs, f)
        val want = Biquad.chainDb(flt, f)
        return f.indices.maxOf { abs(got[it] - want[it]) }
    }

    @Test fun trebleAccuracyLongFrames() {
        // 고정 배치일 때 40·85ms 에서 고음 높은 Q 피크가 0.3~0.8dB 틀렸음 → 프로필 맞춤 배치
        val flt = listOf(
            Filter(FilterType.LSC, 63.1, -6.1, 0.67), Filter(FilterType.PK, 131.0, 3.7, 1.7),
            Filter(FilterType.PK, 1000.0, 6.0, 6.0), Filter(FilterType.PK, 4788.0, -3.4, 3.0),
            Filter(FilterType.PK, 6947.0, -6.2, 2.32), Filter(FilterType.PK, 8000.0, 6.0, 6.0),
            Filter(FilterType.PK, 9750.0, -3.0, 2.0), Filter(FilterType.HSC, 12000.0, 2.0, 0.71),
        )
        for (ms in listOf(20f, 40f, 85f)) {
            val e = maxErr(flt, ms, 700.0, 18000.0)
            println("treble err ${ms}ms = $e")
            assertTrue("${ms}ms $e", e < 0.2)
        }
        println("bass err 85ms = ${maxErr(flt, 85f, 20.0, 300.0)}")
    }
}
