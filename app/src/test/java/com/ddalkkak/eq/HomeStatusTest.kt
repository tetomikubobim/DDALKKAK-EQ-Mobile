package com.ddalkkak.eq

import com.ddalkkak.eq.ui.HomeState
import com.ddalkkak.eq.ui.Tone
import com.ddalkkak.eq.ui.homeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStatusTest {
    private val on = HomeState(enabled = true, profile = "HD600")
    private val yt = on.copy(live = mapOf(1 to "yt"), attached = setOf(1), playing = setOf("yt"))
    private fun check(tone: Tone, has: String, s: HomeState) {
        val (t, k) = homeStatus(s)
        assertTrue("'$t' 에 '$has' 없음", has in t); assertEquals(t, tone, k)
    }

    @Test fun notApplied() {
        check(Tone.OFF, "꺼짐", yt.copy(enabled = false))
        check(Tone.WARN, "프로필이 없어서", yt.copy(profile = null))
        check(Tone.WARN, "오디오 처리", yt.copy(processing = false))
        check(Tone.WARN, "쉬는 중", yt.copy(paused = true))
        check(Tone.WARN, "쉬는 중", yt.copy(paused = true, mode = "conv", convRunning = true))      // DSP 를 하나도 안 켬
        check(Tone.OK, "DSP 작동 중", yt.copy(paused = true, mode = "conv", convRunning = true, dsp = true))
        check(Tone.WAIT, "시작하는 중", yt.copy(running = false))
        check(Tone.WARN, "시작하지 못했어요", yt.copy(running = false, startFailed = true))
        check(Tone.WARN, "원음", yt.copy(original = true))
        check(Tone.WAIT, "음악을 틀면", on)
        check(Tone.WARN, "아직 안 걸렸어요", on.copy(playing = setOf("yt")))
        check(Tone.WARN, "일반 EQ 를 걸 수 없어요", on.copy(playing = setOf("yt"), refused = setOf("yt")))
        check(Tone.WARN, "아직 안 걸렸어요", on.copy(playing = setOf("yt", "sp"), refused = setOf("yt")))
        check(Tone.WARN, "아직 안 걸렸어요", yt.copy(live = mapOf(1 to "sp")))
        check(Tone.WAIT, "제외한 앱", on.copy(playing = setOf("yt"), excluded = setOf("yt")))
        check(Tone.WARN, "전역 모드가 안 걸렸어요", on.copy(mode = "global"))
    }

    @Test fun applied() {
        check(Tone.OK, "yt에 적용 중", yt)
        check(Tone.OK, "sp: 제외한 앱", yt.copy(playing = setOf("yt", "sp"), excluded = setOf("sp")))
        check(Tone.OK, "sp: 아직 안 걸림", yt.copy(playing = setOf("yt", "sp")))
        check(Tone.OK, "재생 앱 1개", on.copy(live = mapOf(1 to ""), attached = setOf(1), playing = setOf("yt")))
        check(Tone.OK, "재생 앱 1개", yt.copy(playing = emptySet()))                                  // 재생 상태를 모르는 폰
        check(Tone.WAIT, "yt에 걸려 있어요 (지금은 멈춤)", yt.copy(playing = emptySet(), playingKnown = true))
        check(Tone.OK, "모든 앱 소리", on.copy(mode = "global", attached = setOf(0)))
        check(Tone.OK, "컨볼루션으로", yt.copy(mode = "conv", convRunning = true))
        check(Tone.OK, "일반 EQ 로", yt.copy(mode = "conv", convRunning = false))
        check(Tone.OK, "일반 EQ 로", yt.copy(mode = "conv", convRunning = true, noCapture = setOf("yt")))
    }
}
