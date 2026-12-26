package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.DeepBassSettings
import com.ddalkkak.eq.dsp.TubeSettings
import com.ddalkkak.eq.dsp.VitalSettings
import com.ddalkkak.eq.engine.DspKind
import com.ddalkkak.eq.engine.dspOverlap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 같이 켜면 겹치는 DSP 알림 */
class DspOverlapTest {
    private val loud = VitalSettings(process = 100.0, bass = -100.0, midHi = 3000.0, lcGain = 80.0)

    @Test fun warnsOnlyWhenBothAreStrong() {
        val deep = DeepBassSettings(); val tube = TubeSettings(30, 60)
        assertTrue(dspOverlap(DspKind.DEEPBASS, loud, deep, null).contains("저음"))
        assertTrue(dspOverlap(DspKind.TUBE, loud, null, tube).contains("고음"))
        assertEquals(2, dspOverlap(DspKind.VITAL, loud, deep, tube).lines().size)
        assertEquals("", dspOverlap(DspKind.VITAL, loud, null, null))
        assertEquals("", dspOverlap(DspKind.TUBE, loud, null, TubeSettings()))
        assertEquals("", dspOverlap(DspKind.DEEPBASS, VitalSettings.START, deep, null))
        assertEquals("", dspOverlap(DspKind.DEEPBASS, null, deep, tube))
    }

    @Test fun everyKindIsInTheMenu() {
        assertTrue(DspKind.entries.all { it.group in DspKind.GROUPS && it.text.isNotEmpty() })
        assertEquals(DspKind.entries.size, DspKind.entries.map { it.key }.toSet().size)
    }
}
