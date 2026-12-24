package com.ddalkkak.eq

import com.ddalkkak.eq.link.RemoteCmd
import com.ddalkkak.eq.link.RemoteState
import com.ddalkkak.eq.ui.clock
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PC 리모컨: PC 가 준 상태 읽기 · 재생 위치 이어 가기 · 밀린 명령 정리 */
class RemoteTest {
    private val full = """{"version":1,"now":{"title":"곡","artist":"가수","playing":true,"pos":10.5,"duration":200,"rate":1.0,"can_seek":true,"can_prev":false,
        "can_next":true,"can_toggle":true,"cover":"abc"},"wait":false,"volume":{"level":42,"mute":false,"device":"DAC"},
        "modes":{"where":"모든 장치","on":"m1","list":[{"id":"m1","name":"헤드폰"},{"id":"m2","name":"끄기"}]}}"""

    @Test fun parses() {
        val s = RemoteState.parse(JSONObject(full), 1000)
        assertEquals("곡", s.now!!.title); assertTrue(s.now!!.canNext && !s.now!!.canPrev)
        assertEquals(RemoteState.Volume(42, false, "DAC"), s.volume)
        assertEquals(listOf("헤드폰", "끄기"), s.modes.list.map { it.name }); assertEquals("m1", s.modes.on)
        val none = RemoteState.parse(JSONObject("""{"now":null,"wait":true,"volume":null,"modes":{"where":"","on":"","list":[]}}"""), 0)
        assertNull(none.now); assertNull(none.volume); assertTrue(none.wait && none.modes.list.isEmpty())
        assertNull(RemoteState.parse(JSONObject("{}"), 0).now)
    }

    @Test fun repeatGoesThroughWhatTheAppCanDo() {
        val old = RemoteState.parse(JSONObject(full), 0).now!!
        assertTrue(!old.canShuffle && old.repeat == "off"); assertNull(old.nextRepeat)
        val n = RemoteState.parse(JSONObject(full.replace("\"cover\"", "\"shuffle\":true,\"can_shuffle\":true,\"repeat\":\"all\",\"repeats\":[\"off\",\"all\",\"one\"],\"cover\"")), 0).now!!
        assertTrue(n.shuffle && n.canShuffle)
        assertEquals(listOf("one", "off", "all"), listOf("all", "one", "off").map { n.copy(repeat = it).nextRepeat })
        assertEquals(listOf("one", "off"), listOf("off", "one").map { n.copy(repeats = listOf("off", "one"), repeat = it).nextRepeat })
    }

    @Test fun positionRunsOnlyWhilePlaying() {
        val s = RemoteState.parse(JSONObject(full), 1000)
        assertEquals(12.5, s.position(3000), 1e-9)
        assertEquals(200.0, s.position(10_000_000), 1e-9)
        assertEquals(10.5, s.copy(now = s.now!!.copy(playing = false)).position(9000), 1e-9)
    }

    @Test fun onlyLastVolumeIsSent() {
        val l = listOf(RemoteCmd("volume", 10), RemoteCmd("next"), RemoteCmd("volume", 12), RemoteCmd("next"), RemoteCmd("volume", 14), RemoteCmd("seek", 3.0))
        assertEquals(listOf(RemoteCmd("next"), RemoteCmd("next"), RemoteCmd("volume", 14), RemoteCmd("seek", 3.0)), RemoteCmd.squeeze(l))
    }

    @Test fun clockText() { assertEquals("3:07", clock(187.9)); assertEquals("1:02:03", clock(3723.0)); assertEquals("0:00", clock(-1.0)) }
}
