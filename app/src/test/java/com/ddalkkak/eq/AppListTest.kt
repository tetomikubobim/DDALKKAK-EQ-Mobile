package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.VitalSettings
import com.ddalkkak.eq.ui.splitApps
import com.ddalkkak.eq.ui.vitalWarning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppListTest {
    @Test fun onlyRealPlayersUpFront() {
        val seen = mapOf("spotify" to 5L, "kakao" to 9L, "laftel" to 3L, "game" to 1L, "systemui" to 8L, "bank" to 7L, "off" to 2L)
        val (main, rest) = splitApps(seen, excluded = setOf("off", "gone"), active = setOf("game"), long = setOf("laftel"),
            media = setOf("spotify"), launchable = seen.keys - "systemui")
        assertEquals(listOf("spotify", "laftel", "off", "game", "gone"), main)
        assertEquals(listOf("kakao", "bank"), rest)
    }

    @Test fun vitalWarnings() {
        assertEquals("", vitalWarning(VitalSettings(), crossfeedOn = true))
        assertTrue("달라지는 게 없어요" in vitalWarning(VitalSettings(process = 0.0), false))
        assertTrue("Drive" in vitalWarning(VitalSettings(process = 0.0, drive = 30.0), false))
        assertTrue("반대로" in vitalWarning(VitalSettings(expander = 30.0), true))
        assertEquals("", vitalWarning(VitalSettings(expander = 30.0), false))
    }
}
