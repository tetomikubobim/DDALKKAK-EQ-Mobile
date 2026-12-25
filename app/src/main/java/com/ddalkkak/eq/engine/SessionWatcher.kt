package com.ddalkkak.eq.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock

/**
 * 세션을 알려 주지 않는 재생 앱(유튜브 등)까지: 재생 목록에서 세션 번호를 직접 찾음.
 * 1) AudioPlaybackCallback 의 재생 정보 (기기·버전에 따라 세션 번호가 가려져 있음)
 * 2) DUMP 권한('adb shell pm grant com.ddalkkak.eq android.permission.DUMP')이 있으면 'dumpsys audio' 의 재생 목록 (멈춘 재생까지 보임)
 * 음악·영상(USAGE_MEDIA · GAME · UNKNOWN) 중 재생 중인 것만. 알림음·통화는 건드리지 않음.
 */
class SessionWatcher(
    private val ctx: Context,
    /** 붙였으면 true. false 면 다음 확인 때 다시 시도 */
    private val onFound: (session: Int, pkg: String, via: String) -> Boolean,
    private val onGone: (session: Int) -> Unit,
    /** 재생이 하나도 없게 됨(true) · 재생 중인 것에 다 붙였음(false) */
    private val onIdle: (Boolean) -> Unit = {},
) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    // dumpsys 실행이 수십 ms 걸려서 화면 스레드 말고 따로
    private val thread = HandlerThread("sessions").apply { start() }
    private val handler = Handler(thread.looper)
    private val book = SessionBook()
    private val ownUid = Process.myUid()
    private val SESSION = Regex("""sessionId:(\d+)""")

    /** 마지막으로 어떤 방법으로 찾았는지 (진단 표시) */
    var method: String = "-"
        private set

    val hasDump: Boolean get() = ctx.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED

    // 배터리: 재생 상태가 바뀔 때만 찾음 (+ 세션이 조금 늦게 잡히는 앱이 있어 1.5초 뒤 한 번 더).
    // 재생 중일 때만 15초마다 확인 (콜백 없이 세션만 바뀌는 경우 대비), 아무것도 재생 안 하면 멈춤
    private val rescan = Runnable { scan(am.activePlaybackConfigurations) }

    private val cb = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            scan(configs.orEmpty())
            handler.removeCallbacks(rescan)
            handler.postDelayed(rescan, 1500)
            schedulePoll()
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            scan(am.activePlaybackConfigurations)
            schedulePoll()
        }
    }

    private fun schedulePoll() {
        handler.removeCallbacks(poll)
        // 우리 소리(컨볼루션 출력 · 테스트 소리)는 빼고 셈 → 컨볼루션을 켜 두기만 했을 때 계속 확인하지 않게
        if (am.activePlaybackConfigurations.size > AppState.ownSessions.size) handler.postDelayed(poll, 15000)
    }

    fun start() {
        am.registerAudioPlaybackCallback(cb, handler)
        handler.post { scan(am.activePlaybackConfigurations); schedulePoll() }
    }

    /** 재생 앱이 세션을 닫았다고 알림: 실제로 끝났는지 재생 목록에서 확인하고 뗌 */
    fun closed(s: Int) = handler.post { book.closed(s, SystemClock.elapsedRealtime()); scan(am.activePlaybackConfigurations) }
    /** 재생 앱이 세션을 열었다고 알림 (이미 붙였음) */
    fun opened(s: Int) { openedAt = SystemClock.elapsedRealtime(); handler.post { book.opened(s) } }
    /** 붙여 둔 효과가 떨어져 나감 → 다시 찾아 붙임 */
    fun lost(s: Int) = handler.post { book.forget(s); scan(am.activePlaybackConfigurations) }

    fun stop() {
        am.unregisterAudioPlaybackCallback(cb)
        AppState.playingApps.value = emptySet()
        handler.removeCallbacks(poll)
        handler.removeCallbacks(rescan)
        handler.post {
            book.clear().forEach(onGone)
            thread.quitSafely()
        }
    }

    private fun mediaUsage(u: Int) = u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_GAME || u == AudioAttributes.USAGE_UNKNOWN

    private fun scan(configs: List<AudioPlaybackConfiguration>) {
        val idle = configs.isEmpty()
        if (idle) { handler.removeCallbacks(freed); freeing = false; onIdle(true) }
        // 1) 공개 API 의 재생 정보 (toString 에 sessionId 가 들어 있음, 가려져 있으면 0). 재생 중인 것만 나옴
        val pub = LinkedHashSet<Int>()
        for (c in configs) {
            if (!mediaUsage(c.audioAttributes.usage)) continue
            SESSION.find(c.toString())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { pub += it }
        }
        // 2) DUMP 권한으로 재생 목록 전체 (멈춘 것까지)
        val players = if (hasDump) AudioInfo.parsePlayers(AudioInfo.audioDump())?.filter { it.uid != ownUid && it.session > 0 } else null
        method = when {
            players != null -> "dumpsys (DUMP 권한)"
            pub.isNotEmpty() -> "재생 정보"
            hasDump -> "재생 목록을 읽지 못함 (다시 시도)"
            else -> "세션 번호가 가려져 있음 → DUMP 권한 필요"
        }
        AppState.detectMethod.value = method
        // 붙이는 것부터 (늦을수록 EQ 없는 소리가 샘)
        val alive = pub + players.orEmpty().map { it.session }
        val fresh = pub + players.orEmpty().filter { it.state != "idle" }.map { it.session }
        val uids = players.orEmpty().associate { it.session to it.uid }
        var failed = false
        for (s in book.toOpen(alive, fresh)) if (onFound(s, uids[s]?.let(::pkgOf).orEmpty(), method)) { book.opened(s); openedAt = SystemClock.elapsedRealtime() } else failed = true
        // 앱이 죽었다 살아나면 시스템에 남은 옛 효과 때문에 처음엔 거부됨 → 15초를 기다리지 않고 몇 번 바로 다시
        handler.removeCallbacks(retry)
        if (!failed) tries = 0 else if (tries < 5) { tries++; handler.postDelayed(retry, 500) }
        if (!idle && !freeing) { freeing = true; handler.postDelayed(freed, (openedAt + FREE_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0)) }
        AppState.playingApps.value = playingPkgs(configs, players).also(::noteLong)
        // 목록을 못 읽었으면 '사라짐'을 판단하지 않음 (한 번 실패했다고 모두 떼면 EQ 없는 큰 소리가 남)
        if (players != null || !hasDump) for (s in book.toClose(alive, SystemClock.elapsedRealtime(), players != null)) onGone(s)
        handler.removeCallbacks(cleanup)
        if (book.waiting) handler.postDelayed(cleanup, SessionBook.GRACE_MS + 500)
    }

    @Volatile private var openedAt = 0L      // 마지막으로 효과를 붙인 때
    private var tries = 0
    private val retry = Runnable { scan(am.activePlaybackConfigurations) }
    private var freeing = false
    private val freed = Runnable { onIdle(false) }

    /** 끝난 세션 정리 (재생이 다 멈춰서 더 확인하지 않을 때도) */
    private val cleanup = Runnable { scan(am.activePlaybackConfigurations) }

    private fun pkgOf(uid: Int): String = if (uid > 0) ctx.packageManager.getNameForUid(uid).orEmpty() else ""

    private val playingSince = HashMap<String, Long>()

    /** 끊기지 않고 1분 넘게 재생 중인 앱을 기억 (재생 중엔 15초마다 불림) */
    private fun noteLong(now: Set<String>) {
        val t = SystemClock.elapsedRealtime()
        playingSince.keys.retainAll(now)
        for (p in now) playingSince.getOrPut(p) { t }
        AppState.markLong(playingSince.filterValues { t - it >= 60_000 }.keys.toSet())
    }

    /** 지금 실제로 소리를 내는(started) 미디어 앱. 앱 번호가 가려져 있으면 재생 목록(DUMP 권한)에서 */
    private fun playingPkgs(configs: List<AudioPlaybackConfiguration>, players: List<AudioInfo.Player>?): Set<String> {
        if (players != null) return players.filter { it.state == "started" }.map { pkgOf(it.uid) }.filter { it.isNotEmpty() }.toSet()
        val uid = Regex("""u/pid:(-?\d+)/""")
        return configs.asSequence().map { it.toString() }
            .filter { it.contains("state:started") && !it.contains("SoundPool") &&
                (it.contains("USAGE_MEDIA") || it.contains("USAGE_GAME") || it.contains("USAGE_UNKNOWN")) }
            .mapNotNull { uid.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            .filter { it > 0 && it != ownUid }.map(::pkgOf).filter { it.isNotEmpty() }.toSet()
    }

    private companion object {
        /** 효과를 붙인 뒤 실제로 소리에 먹기까지 기다리는 시간 (잰 값 약 60ms) */
        const val FREE_MS = 80L
    }
}
