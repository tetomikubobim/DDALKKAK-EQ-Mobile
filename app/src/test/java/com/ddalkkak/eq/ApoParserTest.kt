package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.model.ApoParser
import org.junit.Assert.assertEquals
import org.junit.Test

class ApoParserTest {
    @Test fun autoEqFile() {
        val r = ApoParser.parse("""
            Preamp: -6.2 dB
            Filter 1: ON LSC Fc 105 Hz Gain 5.5 dB Q 0.70
            Filter 2: ON PK Fc 3000 Hz Gain -3.1 dB Q 1.41
            Filter 3: OFF PK Fc 8000 Hz Gain 2.0 dB Q 2.00
            Filter 4: ON HS Fc 10000 Hz Gain -2 dB
        """.trimIndent())
        assertEquals(-6.2, r.preamp!!, 1e-9)
        assertEquals(listOf(
            Filter(FilterType.LSC, 105.0, 5.5, 0.70),
            Filter(FilterType.PK, 3000.0, -3.1, 1.41),
            Filter(FilterType.PK, 8000.0, 2.0, 2.0, enabled = false),
            Filter(FilterType.HSC, 10000.0, -2.0, 0.71),
        ), r.filters)
        assertEquals(0, r.skipped)
    }

    @Test fun pcExportWithChannels() {
        // PC 프로그램이 내보낸 txt: L · R 블록은 채널별 필터 · 게인으로, 그 밖의 채널은 건너뜀
        val r = ApoParser.parse("""
            # DDALKKAK EQ export
            Preamp: -4.1 dB
            Filter 1: ON PK Fc 32.8 Hz Gain -0.5 dB Q 0.50
            # L/R balance
            Channel: L
            Preamp: -1.0 dB
            Filter 2: ON PK Fc 3000 Hz Gain -1.2 dB Q 1.40
            Channel: R
            Filter 3: ON PK Fc 8000 Hz Gain -0.8 dB Q 1.40
            Channel: C
            Filter 4: ON PK Fc 100 Hz Gain 3 dB Q 1.00
            Channel: all
            Filter 5: ON BP Fc 1000 Hz
        """.trimIndent())
        assertEquals(-4.1, r.preamp!!, 1e-9)
        assertEquals(1, r.filters.size)
        assertEquals(listOf(3000.0), r.filtersL.map { it.fc })
        assertEquals(listOf(8000.0), r.filtersR.map { it.fc })
        assertEquals(-1.0, r.gainL, 1e-9)
        assertEquals(0.0, r.gainR, 1e-9)
        assertEquals(1, r.skippedChannel)
        assertEquals(1, r.skipped)
    }

    @Test fun channelFiltersInProfile() {
        // 채널별 필터는 좌우 밸런스 위에 더해지고, 자동 프리앰프는 더 큰 채널 기준
        val base = com.ddalkkak.eq.model.Profile(id = "t", name = "t",
            filters = listOf(com.ddalkkak.eq.dsp.Filter(com.ddalkkak.eq.dsp.FilterType.PK, 1000.0, 2.0, 1.0)))
        assertEquals(null, base.channels())
        assertEquals(-2.0, base.preamp, 1e-9)
        val p = base.copy(filtersR = listOf(com.ddalkkak.eq.dsp.Filter(com.ddalkkak.eq.dsp.FilterType.PK, 1000.0, 3.0, 1.0)),
            gainL = -0.5)
        val (l, r) = p.channels()!!
        assertEquals(-0.5, l.preamp, 1e-9)
        assertEquals(1, r.filters.size)
        assertEquals(-5.0, p.preamp, 1e-9)              // 오른쪽 2 + 3 dB
        assertEquals(0.0, p.clipOverDb, 1e-9)
        // 내보내기 → 다시 읽기: 채널별 필터 · 게인이 그대로
        val back = ApoParser.parse(com.ddalkkak.eq.model.ApoExport.text(p))
        assertEquals(1, back.filtersR.size)
        assertEquals(-0.5, back.gainL, 1e-9)
    }

    /** '+' 부호가 붙은 게인 · 프리앰프 */
    @Test fun plusSign() {
        val r = ApoParser.parse("Preamp: +1.5 dB\nFilter 1: ON PK Fc 100 Hz Gain +3.0 dB Q 1.0\nFilter 2: ON PK Fc 200 Hz Gain -3.0 dB Q 1.0")
        assertEquals(listOf(3.0, -3.0), r.filters.map { it.gain })
        assertEquals(1.5, r.preamp!!, 1e-9)
        assertEquals(0, r.skipped)
    }
}
