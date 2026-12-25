package com.ddalkkak.eq

import com.ddalkkak.eq.engine.AudioInfo
import com.ddalkkak.eq.engine.SessionBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBookTest {
    private fun SessionBook.scan(alive: Set<Int>, now: Long, canSee: Boolean = true): Pair<List<Int>, List<Int>> {
        val o = toOpen(alive, alive); o.forEach { opened(it) }
        return o to toClose(alive, now, canSee)
    }

    @Test fun keepsThroughShortGaps() {
        val b = SessionBook()
        assertEquals(listOf(5) to emptyList<Int>(), b.scan(setOf(5), 0))
        assertEquals(emptyList<Int>() to emptyList<Int>(), b.scan(emptySet(), 1000))           // 앱이 재생을 새로 만드는 사이
        assertEquals("붙어 있으니 다시 붙이지 않음", emptyList<Int>() to emptyList<Int>(), b.scan(setOf(5), 2000))
        b.scan(emptySet(), 50_000)
        assertTrue(b.waiting)
        assertEquals(emptyList<Int>(), b.scan(emptySet(), 79_000).second)
        assertEquals(listOf(5), b.scan(emptySet(), 80_000).second)
        assertTrue(!b.waiting)
        assertEquals("뗀 뒤에 다시 나오면 붙임", listOf(5), b.scan(setOf(5), 90_000).first)
    }

    /** 동영상에서 뒤로 가기: '세션 닫음'을 알리고도 작은 화면에서 계속 재생 */
    @Test fun closeNoticeWhileStillPlaying() {
        val b = SessionBook()
        b.scan(setOf(7), 0)
        b.closed(7, 1000)
        for (t in 1000L..200_000L step 15_000) assertEquals(emptyList<Int>() to emptyList<Int>(), b.scan(setOf(7), t))
        b.closed(7, 200_000)                                                                  // 이번엔 정말 끝남
        assertEquals(listOf(7), b.scan(emptySet(), 230_000).second)
    }

    @Test fun reopenedWhileWaiting() {
        val b = SessionBook()
        b.closed(9, 0)                                                                         // 찾은 적 없이 알림으로만 온 세션
        b.opened(9)
        assertEquals(emptyList<Int>(), b.scan(emptySet(), 1000).second)
        b.closed(9, 2000)
        assertEquals("멈춘 재생을 못 보는 폰은 오래 기다림", emptyList<Int>(), b.scan(emptySet(), 40_000, canSee = false).second)
        assertEquals(listOf(9), b.scan(emptySet(), 602_000, canSee = false).second)
    }

    @Test fun lostEffectIsFoundAgain() {
        val b = SessionBook()
        b.scan(setOf(3), 0); b.forget(3)
        assertEquals(listOf(3), b.scan(setOf(3), 10).first)
        assertEquals(listOf(3), b.clear())
    }

    private fun line(state: String, s: Int, usage: String = "USAGE_MEDIA", type: String = "android.media.AudioTrack", uid: Int = 10227) =
        "  AudioPlaybackConfiguration piid:1 deviceIds:[3] type:$type u/pid:$uid/55 state:$state attr:AudioAttributes: usage=$usage content=X flags=0x0 tags= bundle=null sessionId:$s mutedState:none"

    @Test fun readsPlayers() {
        val t = listOf("PlaybackActivityMonitor dump time: 1", line("started", 1), line("stopped", 2), line("idle", 3), line("paused", 4),
            line("started", 5, usage = "USAGE_NOTIFICATION"), line("idle", 6, type = "android.media.SoundPool")).joinToString("\n")
        assertEquals(listOf(1 to "started", 2 to "stopped", 3 to "idle", 4 to "paused"), AudioInfo.parsePlayers(t)!!.map { it.session to it.state })
        assertEquals(listOf(1, 4), AudioInfo.parsePlayback(t).map { it.third })
        assertNull("못 읽은 것과 재생이 없는 것은 다름", AudioInfo.parsePlayers("Permission Denial: can't dump audio"))
        assertEquals(emptyList<AudioInfo.Player>(), AudioInfo.parsePlayers("PlaybackActivityMonitor dump time: 1\n\n  players:"))
    }
}
