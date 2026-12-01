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
        // PC 프로그램이 내보낸 txt: 좌우 블록은 건너뜀
        val r = ApoParser.parse("""
            # DDALKKAK EQ export
            Preamp: -4.1 dB
            Filter 1: ON PK Fc 32.8 Hz Gain -0.5 dB Q 0.50
            # L/R balance
            Channel: L
            Preamp: -1.0 dB
            Filter 2: ON PK Fc 3000 Hz Gain -1.2 dB Q 1.40
            Channel: all
            Filter 3: ON BP Fc 1000 Hz
        """.trimIndent())
        assertEquals(-4.1, r.preamp!!, 1e-9)
        assertEquals(1, r.filters.size)
        assertEquals(1, r.skippedChannel)
        assertEquals(1, r.skipped)
    }
}
