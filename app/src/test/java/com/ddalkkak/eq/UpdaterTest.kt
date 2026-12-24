package com.ddalkkak.eq

import com.ddalkkak.eq.engine.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdaterTest {
    @Test fun comparesVersions() {
        assertTrue(Updater.isNewer("1.4.1", "1.4.0")); assertTrue(Updater.isNewer("1.10.0", "1.9.9")); assertTrue(Updater.isNewer("2.0", "1.9.9"))
        assertFalse(Updater.isNewer("1.4.0", "1.4.0")); assertFalse(Updater.isNewer("1.3.0", "1.4.0"))
    }

    @Test fun homeNoticeOnlyWhileNewer() {
        assertEquals("1.5.0", Updater.stillNew("1.5.0", "1.4.0"))
        assertNull("업데이트하고 나면 사라짐", Updater.stillNew("1.5.0", "1.5.0"))
        assertNull(Updater.stillNew(null, "1.4.0")); assertNull(Updater.stillNew("", "1.4.0"))
    }
}
