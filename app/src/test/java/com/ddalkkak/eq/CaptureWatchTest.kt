package com.ddalkkak.eq

import com.ddalkkak.eq.engine.CaptureWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureWatchTest {
    private val yt = setOf("yt")

    /** sec 초 동안 돌려서 확인(dumpsys)한 시각들과 일반 EQ 로 돌린 앱 */
    private fun CaptureWatch.run(sec: Int, rms: Float, now: Set<String>, started: Set<String> = now): Pair<List<Int>, Map<String, Boolean>> {
        val at = ArrayList<Int>(); val out = LinkedHashMap<String, Boolean>()
        for (t in 1..sec) if (tick(rms, yt, now)) { at += t; out += judge(started) }
        return at to out
    }

    @Test fun idleChecksRarely() {
        assertEquals("재생 중인 앱이 없으면 1분에 한 번", listOf(60, 120, 180), CaptureWatch().run(200, 0f, emptySet()).first)
    }

    @Test fun blockedAppIsFoundQuicklyAndRemembered() {
        val (at, out) = CaptureWatch().run(6, 0f, yt)
        assertEquals(listOf(3, 6), at)
        assertEquals(mapOf("yt" to true), out)
    }

    @Test fun oneSilentMomentIsNotEnough() {
        val w = CaptureWatch()
        assertTrue(w.run(5, 0f, yt).second.isEmpty())
        w.tick(0.1f, yt, yt)
        assertTrue(w.run(5, 0f, yt).second.isEmpty())
    }

    /** 캡처된 적이 있는 앱의 조용한 구간: 20초까지는 그대로, 넘으면 이번만 */
    @Test fun provenAppIsOnlySetAsideForNow() {
        val w = CaptureWatch()
        w.tick(0.1f, yt, yt)
        assertTrue(w.run(19, 0f, yt).second.isEmpty())
        assertEquals(mapOf("yt" to false), w.run(10, 0f, yt).second)
    }
}
