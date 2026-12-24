package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.Convolver
import com.ddalkkak.eq.dsp.DpModel
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.dsp.Fir
import com.ddalkkak.eq.dsp.FirData
import com.ddalkkak.eq.dsp.geomspace
import com.ddalkkak.eq.engine.EqEngine
import com.ddalkkak.eq.model.Profile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** 사용자 FIR: wav 읽기 · 리샘플 · 크기 응답 · 컨볼루션 · 엔진 반영 */
class FirTest {
    private val flt = listOf(Filter(FilterType.LSC, 105.0, 6.0, 0.7), Filter(FilterType.PK, 3000.0, -4.0, 2.0),
        Filter(FilterType.HSC, 9000.0, 3.0, 0.7))

    /** PEQ 를 그대로 FIR 로 (최소 위상 IR) */
    private fun peqIr(fs: Int) = Convolver.irFor(flt, 0.0, null, fs)[0]

    private fun wav16(x: FloatArray, fs: Int, ch: Int = 1): ByteArray {
        val n = x.size
        val b = ByteBuffer.allocate(44 + n * 2 * ch).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2 * ch).put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(ch.toShort()).putInt(fs).putInt(fs * 2 * ch)
            .putShort((2 * ch).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2 * ch)
        // 16bit 에 들어가게 낮춤 (크기 응답은 dB 차이만 봄)
        for (v in x) repeat(ch) { b.putShort((v * 0.25f * 32767).toInt().toShort()) }
        return b.array()
    }

    private fun maxDiff(a: DoubleArray, b: DoubleArray) = a.indices.maxOf { abs(a[it] - b[it]) }

    @Test fun floatWavRoundTripAndMagnitude() {
        val ir = peqIr(48000)
        val d = Fir.parse(Fir.toWav(FirData(listOf(ir)))).data
        assertEquals(1, d.channels.size)
        assertArrayEquals(ir.copyOf(d.taps), d.ch(0), 1e-7f)
        assertTrue("끝의 0 만 잘림", ir.drop(d.taps).all { abs(it) < 1e-6f })
        val f = geomspace(30.0, 18000.0, 60)
        assertTrue("PEQ 와 같은 크기 응답", maxDiff(d.magDb(0, f), Biquad.chainDb(flt, f)) < 0.05)
        assertEquals(6.0, d.peakDb(), 0.3)
    }

    @Test fun pcm16StereoSameChannelsBecomeMono() {
        val d = Fir.parse(wav16(peqIr(48000), 48000, ch = 2)).data
        assertEquals(1, d.channels.size)
        val f = geomspace(30.0, 18000.0, 60)
        val m = d.magDb(0, f)
        val want = Biquad.chainDb(flt, f).map { it + 20 * kotlin.math.log10(0.25) }.toDoubleArray()
        assertTrue("${maxDiff(m, want)}", maxDiff(m, want) < 0.2)     // 16bit 양자화
    }

    @Test fun resample44kTo48k() {
        // 44.1k 에서 만든 PEQ IR → 48k 로 바꿔도 크기 응답이 같아야 함
        val r = Fir.parse(Fir.toWav(FirData(listOf(peqIr(44100)))).let { b ->
            // toWav 는 48k 로 적으니 레이트 칸만 44.1k 로 고쳐 씀
            ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(24, 44100).putInt(28, 44100 * 4); b
        })
        assertEquals(44100, r.srcRate)
        val f = geomspace(30.0, 16000.0, 60)
        val got = r.data.magDb(0, f); val w = Biquad.chainDb(flt, f, 44100.0); val e = maxDiff(got, w); assertTrue(f.indices.joinToString { "%.0f:%.2f".format(f[it], got[it] - w[it]) }, e < 0.15)
    }

    @Test fun convolveMatchesDirect() {
        val a = FloatArray(300) { ((it * 37) % 11 - 5) / 7f }
        val b = FloatArray(200) { ((it * 13) % 7 - 3) / 5f }
        val c = Fir.convolve(a, b)
        assertEquals(499, c.size)
        for (n in listOf(0, 1, 150, 299, 400, 498)) {
            var s = 0.0
            for (k in a.indices) { val j = n - k; if (j in b.indices) s += a[k] * b[j] }
            assertEquals(s, c[n].toDouble(), 1e-4)
        }
    }

    @Test fun engineUsesFirMagnitude() {
        // FIR 만(PEQ 없음) 프로필이 같은 모양의 PEQ 프로필과 같은 대역 게인이 나와야 함
        val lay = DpModel.BandLayout(40f)
        val fir = FirData(listOf(peqIr(48000)))
        val firOnly = Profile(id = "a", name = "a", filters = listOf(Filter(FilterType.PK, 500.0, 9.0, 1.0)),
            firName = "x.wav", firMode = "replace", firGainDb = -6.0, firRev = 1)
        val a = EqEngine.render(firOnly, true, false, false, false, lay, fir)
        val b = EqEngine.render(Profile(id = "b", name = "b", filters = flt), true, false, false, false, lay)
        assertTrue(a.bandsL.indices.all { abs(a.bandsL[it] - b.bandsL[it]) < 0.1 })
        assertEquals(-6f, a.gainL, 1e-4f)
        // PEQ 에 더해서: PEQ + FIR
        val add = EqEngine.render(firOnly.copy(firMode = "add"), true, false, false, false, lay, fir)
        val i = add.cutoffs.indexOfFirst { it > 500 }
        assertTrue(add.bandsL[i] > a.bandsL[i] + 7)
    }

    /** 원음 비교 음량: FIR 도 계산에 들어감 (-6 dB 짜리 FIR = 프리앰프를 6 dB 내린 것과 같음), 'FIR 만'이면 PEQ 는 빠짐 */
    @Test fun compareLoudnessIncludesFir() {
        val half = com.ddalkkak.eq.dsp.FirData(listOf(FloatArray(64).also { it[0] = 0.5f }))
        val flt = listOf(com.ddalkkak.eq.dsp.Filter(com.ddalkkak.eq.dsp.FilterType.LSC, 100.0, 6.0, 0.7))
        val p = com.ddalkkak.eq.model.Profile(id = "a", name = "a", filters = flt)
        val add = p.copy(firName = "x.wav", firMode = "add")
        org.junit.Assert.assertEquals(p.loudnessOffsetDb() - 6.0206, add.loudnessOffsetDb(half), 0.01)
        org.junit.Assert.assertEquals(-6.0206 - 2.0, add.copy(firMode = "replace", firGainDb = -2.0).loudnessOffsetDb(half), 0.01)
        org.junit.Assert.assertEquals(p.loudnessOffsetDb() - 3.0, p.loudnessOffsetDb(headroomDb = 3.0), 0.01)
    }
}
