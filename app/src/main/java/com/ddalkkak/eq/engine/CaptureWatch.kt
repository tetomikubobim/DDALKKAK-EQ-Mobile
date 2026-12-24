package com.ddalkkak.eq.engine

/**
 * 컨볼루션 중 '캡처를 막은 앱' 가려내기 (판단만. 시간은 tick 한 번 = 1초).
 * 막은 앱은 재생 중인데 캡처가 비어 있음 → 원래 소리를 음소거해 두면 아무 소리도 안 나서, 찾아서 일반 EQ 로 돌려야 함.
 *  - 캡처가 비었을 때만, 점점 드물게 확인 (확인 = dumpsys 라 배터리를 씀). 재생 중인 앱이 없으면 1분에 한 번만
 *  - 처음 보는 앱: 두 번 이어서 걸리면 막은 앱으로 기억
 *  - 전에 캡처된 적이 있는 앱: 조용한 구간일 가능성이 커서 오래(20초) 기다리고, 이번 컨볼루션 동안만 일반 EQ 로
 */
class CaptureWatch {
    private var silent = 0
    private var wait = 0
    private var checks = 0
    private var playing: Set<String> = emptySet()
    private val proven = HashSet<String>()
    private val seen = HashMap<String, Int>()

    /** 컨볼루션이 꺼짐 */
    fun reset() { restart(); proven.clear(); playing = emptySet() }

    private fun restart() { silent = 0; wait = 0; checks = 0; seen.clear() }

    /** 1초마다. muted: 원래 소리를 꺼 둔 앱, now: 지금 재생 중인 앱. true = 지금 확인할 것 → judge */
    fun tick(rms: Float, muted: Set<String>, now: Set<String>): Boolean {
        if (rms >= SILENT) {
            if (now.size == 1) proven += now.filter { it in muted }      // 이 앱 소리가 캡처된 게 확실할 때만
            restart()
            return false
        }
        if (now != playing) { playing = now; restart() }
        if (muted.isEmpty()) { restart(); return false }
        silent++; wait++
        val gap = if (now.isEmpty()) MAX_GAP_S else if (checks == 0) FIRST_S else minOf(MAX_GAP_S, FIRST_S shl (minOf(checks, 6) - 1))
        if (wait < gap) return false
        wait = 0; checks++
        return true
    }

    /** started: 음소거했는데 재생 중(started)인 앱 → 일반 EQ 로 돌릴 앱과, 계속 기억할지 (false = 이번만) */
    fun judge(started: Set<String>): Map<String, Boolean> {
        seen.keys.retainAll(started)
        val out = LinkedHashMap<String, Boolean>()
        for (p in started) {
            val n = (seen[p] ?: 0) + 1
            seen[p] = n
            if (p in proven) { if (silent >= PROVEN_S) out[p] = false } else if (n >= 2) out[p] = true
        }
        return out
    }

    companion object {
        const val SILENT = 1e-6f
        const val FIRST_S = 3
        const val MAX_GAP_S = 60
        const val PROVEN_S = 20
    }
}
