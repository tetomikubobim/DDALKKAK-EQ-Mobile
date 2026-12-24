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
import android.util.Log

/**
 * 세션을 알려 주지 않는 재생 앱(유튜브 등)까지: 재생 목록에서 세션 번호를 직접 찾음.
 * 1) AudioPlaybackCallback 의 재생 정보 (기기·버전에 따라 세션 번호가 가려져 있음)
 * 2) 가려져 있으면 DUMP 권한('adb shell pm grant com.ddalkkak.eq android.permission.DUMP')으로 'dumpsys audio' 를 읽음
 * 음악·영상(USAGE_MEDIA · GAME · UNKNOWN) 중 재생 중인 것만. 알림음·통화는 건드리지 않음.
 */
class SessionWatcher(
    private val ctx: Context,
    /** 붙였으면 true. false 면 다음 확인 때 다시 시도 */
    private val onFound: (session: Int, pkg: String, via: String) -> Boolean,
    private val onGone: (session: Int) -> Unit,
) {
    private val am = ctx.getSystemService(AudioManager::class.java)
    // dumpsys 실행이 수십 ms 걸려서 화면 스레드 말고 따로
    private val thread = HandlerThread("sessions").apply { start() }
    private val handler = Handler(thread.looper)
    private val known = HashSet<Int>()
    /** 붙이기 실패를 이미 기록한 세션 (같은 실패를 계속 기록하지 않게) */
    val failed = HashSet<Int>()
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

    fun stop() {
        am.unregisterAudioPlaybackCallback(cb)
        AppState.playingApps.value = emptySet()
        handler.removeCallbacks(poll)
        handler.removeCallbacks(rescan)
        handler.post {
            known.toList().forEach(onGone)
            known.clear()
            thread.quitSafely()
        }
    }

    private fun mediaUsage(u: Int) = u == AudioAttributes.USAGE_MEDIA || u == AudioAttributes.USAGE_GAME || u == AudioAttributes.USAGE_UNKNOWN

    private fun scan(configs: List<AudioPlaybackConfiguration>) {
        val found = LinkedHashMap<Int, String>()      // 세션 → 패키지
        // 1) 공개 API 의 재생 정보 (toString 에 sessionId 가 들어 있음, 가려져 있으면 0)
        for (c in configs) {
            if (!mediaUsage(c.audioAttributes.usage)) continue
            val s = SESSION.find(c.toString())?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (s > 0) found[s] = ""
        }
        if (found.isNotEmpty()) method = "재생 정보"
        // 2) DUMP 권한으로 dumpsys audio
        if (found.isEmpty() && hasDump) {
            found.putAll(dumpsysSessions())
            method = "dumpsys (DUMP 권한)"
        }
        if (found.isEmpty() && !hasDump) method = "세션 번호가 가려져 있음 → DUMP 권한 필요"
        AppState.detectMethod.value = method
        AppState.playingApps.value = playingPkgs(configs).also(::noteLong)
        for ((s, pkg) in found) if (s !in known && onFound(s, pkg, method)) known += s
        failed.retainAll(found.keys)
        for (s in known.filter { it !in found }) { known.remove(s); onGone(s) }
    }

    private val playingSince = HashMap<String, Long>()

    /** 끊기지 않고 1분 넘게 재생 중인 앱을 기억 (재생 중엔 15초마다 불림) */
    private fun noteLong(now: Set<String>) {
        val t = android.os.SystemClock.elapsedRealtime()
        playingSince.keys.retainAll(now)
        for (p in now) playingSince.getOrPut(p) { t }
        AppState.markLong(playingSince.filterValues { t - it >= 60_000 }.keys.toSet())
    }

    /** 지금 실제로 소리를 내는(started) 미디어 앱. 앱 번호가 가려져 있으면 DUMP 권한으로 dumpsys 에서 */
    private fun playingPkgs(configs: List<AudioPlaybackConfiguration>): Set<String> {
        val uid = Regex("""u/pid:(-?\d+)/""")
        fun pkgs(lines: Sequence<String>): Set<String> = lines
            .filter { it.contains("state:started") && !it.contains("SoundPool") &&
                (it.contains("USAGE_MEDIA") || it.contains("USAGE_GAME") || it.contains("USAGE_UNKNOWN")) }
            .mapNotNull { uid.find(it)?.groupValues?.get(1)?.toIntOrNull() }
            .filter { it > 0 && it != ownUid }
            .mapNotNull { ctx.packageManager.getNameForUid(it) }.toSet()
        val pub = configs.map { it.toString() }
        if (pub.none { it.contains("u/pid:-1/") } || !hasDump) return pkgs(pub.asSequence())
        return try {
            val p = ProcessBuilder("dumpsys", "audio").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().useLines { l -> pkgs(l.filter { it.contains("AudioPlaybackConfiguration") }) }.also { p.waitFor() }
        } catch (e: Exception) { emptySet() }
    }

    /** 'dumpsys audio' 의 재생 목록에서 미디어 재생(started/paused) 세션. 자기 앱은 뺌. */
    private fun dumpsysSessions(): Map<Int, String> {
        val out = LinkedHashMap<Int, String>()
        try {
            val p = ProcessBuilder("dumpsys", "audio").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!line.contains("AudioPlaybackConfiguration") || line.contains("SoundPool")) continue
                    if (!(line.contains("state:started") || line.contains("state:paused"))) continue
                    if (!(line.contains("USAGE_MEDIA") || line.contains("USAGE_GAME") || line.contains("USAGE_UNKNOWN"))) continue
                    val s = SESSION.find(line)?.groupValues?.get(1)?.toIntOrNull() ?: continue
                    if (s <= 0) continue
                    val uid = Regex("""u/pid:(\d+)/""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                    if (uid == ownUid) continue
                    out[s] = if (uid > 0) ctx.packageManager.getNameForUid(uid).orEmpty() else ""
                }
            }
            p.waitFor()
        } catch (e: Exception) {
            Log.w("SessionWatcher", "dumpsys 실패: $e")
        }
        return out
    }
}
