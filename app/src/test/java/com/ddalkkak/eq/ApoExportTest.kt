package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.model.ApoExport
import com.ddalkkak.eq.model.ApoParser
import com.ddalkkak.eq.model.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApoExportTest {
    private val flt = listOf(
        Filter(FilterType.LSC, 105.0, 4.0, 0.7),
        Filter(FilterType.PK, 32.8, -0.5, 0.5),
        Filter(FilterType.PK, 8000.0, 2.0, 2.5, enabled = false),
    )

    @Test fun roundTrip() {
        val p = Profile(id = "t", name = "IE200 폼팁", filters = flt)
        val txt = ApoExport.text(p)
        assertTrue(txt.contains("Filter 2: ON PK Fc 32.8 Hz Gain -0.5 dB Q 0.50"))
        assertTrue("한글 이름은 주석에서 빠짐", txt.lines()[1] == "# IE200")
        val r = ApoParser.parse(txt)
        assertEquals(flt, r.filters)
        assertEquals(p.preamp, r.preamp!!, 1e-9)
    }

    @Test fun balanceBlocks() {
        val p = Profile(id = "t", name = "x", filters = flt, balance = mapOf("1k" to 1.0, "3k" to -1.0))
        val txt = ApoExport.text(p)
        assertTrue(txt.contains("Channel: L") && txt.contains("Channel: R") && txt.trimEnd().endsWith("Channel: all"))
        // 가져오기는 좌우 블록을 건너뜀 → 본 필터만 그대로
        assertEquals(flt, ApoParser.parse(txt).filters)
        assertEquals("a_b ParametricEQ.txt", ApoExport.fileName(p.copy(name = "a/b")))
    }
}
