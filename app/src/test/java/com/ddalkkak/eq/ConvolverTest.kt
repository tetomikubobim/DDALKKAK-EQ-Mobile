package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.Balance
import com.ddalkkak.eq.dsp.Convolver
import com.ddalkkak.eq.dsp.Fft
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.random.Random

class ConvolverTest {
    @Test fun fftRoundTrip() {
        val f = Fft(64)
        val r = Random(1)
        val re = DoubleArray(64) { r.nextDouble() }; val im = DoubleArray(64)
        val orig = re.copyOf()
        f.transform(re, im); f.transform(re, im, inverse = true)
        for (i in 0 until 64) assertEquals(orig[i], re[i], 1e-9)
    }

    @Test fun matchesDirectConvolution() {
        val r = Random(2)
        val ir = listOf(FloatArray(1300) { (r.nextDouble() - 0.5).toFloat() * 0.1f }, FloatArray(700) { if (it == 3) 1f else 0f })
        val conv = Convolver(ir, block = 128)
        val frames = 128 * 20
        val x = FloatArray(frames * 2) { (r.nextDouble() - 0.5).toFloat() }
        val y = FloatArray(frames * 2)
        val inb = FloatArray(256); val outb = FloatArray(256)
        for (b in 0 until 20) {
            x.copyInto(inb, 0, b * 256, b * 256 + 256)
            conv.process(inb, outb)
            outb.copyInto(y, b * 256)
        }
        // 직접 컨볼루션과 비교 (지연 없음: overlap-save 는 블록 안에서 바로 나옴)
        for (c in 0 until 2) for (i in listOf(0, 5, 300, 1299, 2000, frames - 1)) {
            var s = 0.0
            for (k in ir[c].indices) if (i - k >= 0) s += ir[c][k] * x[(i - k) * 2 + c]
            assertEquals("ch$c i$i", s, y[i * 2 + c].toDouble(), 1e-4)
        }
    }

    @Test fun irMatchesPeq() {
        val flt = listOf(Filter(FilterType.LSC, 105.0, 6.0, 0.7), Filter(FilterType.PK, 3000.0, -4.0, 1.4),
            Filter(FilterType.HSC, 10000.0, 3.0, 0.7))
        val ch = Balance.channels(mapOf("1k" to 1.0, "4k" to -1.0))!!
        val irs = Convolver.irFor(flt, -6.5, ch)
        assertTrue(irs[0].size in 1024..65536)
        // IR 의 주파수 응답 = PEQ + 프리앰프 + 그 채널 좌우 보정
        val n = Integer.highestOneBit(irs[0].size) shl 1
        val fft = Fft(n)
        for ((c, cq) in listOf(0 to ch.first, 1 to ch.second)) {
            val re = DoubleArray(n); val im = DoubleArray(n)
            for (i in irs[c].indices) re[i] = irs[c][i].toDouble()
            fft.transform(re, im)
            for (f in listOf(40.0, 105.0, 1000.0, 3000.0, 4000.0, 12000.0)) {
                val k = Math.round(f * n / 48000).toInt()
                val fk = k * 48000.0 / n
                val got = 20 * log10(hypot(re[k], im[k]))
                val want = Biquad.chainDb(flt, fk) - 6.5 + cq.responseDb(fk)
                assertTrue("ch$c ${f}Hz got $got want $want", abs(got - want) < 0.05)
            }
        }
    }
}
