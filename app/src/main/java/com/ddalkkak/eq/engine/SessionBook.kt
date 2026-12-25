package com.ddalkkak.eq.engine

/**
 * 어느 세션에 EQ 를 붙이고 뗄지 (판단만. 시각은 밖에서 줌).
 * 떼는 건 천천히: 멈췄다 다시 틀거나(정지 → 재생), 앱이 같은 세션으로 재생을 새로 만들거나, '세션 닫음'을 알리고도 계속 재생하면
 * (동영상에서 뒤로 가기 → 작은 화면) 떼었다 붙이는 사이 프리앰프가 빠진 큰 소리가 남.
 * 재생이 끝난 세션에 붙어 있는 효과는 소리에 영향이 없어서 잠깐 남겨 둬도 됨.
 */
class SessionBook {
    private val known = LinkedHashSet<Int>()
    private val goneAt = HashMap<Int, Long>()

    /** 새로 붙일 세션들 (alive: 재생 목록에 있는 세션, fresh: 그 가운데 재생을 시작한 적이 있는 것) */
    fun toOpen(alive: Set<Int>, fresh: Set<Int>): List<Int> { goneAt.keys -= alive; return fresh.filter { it !in known } }
    fun opened(s: Int) { known += s; goneAt -= s }
    /** 붙어 있던 것이 떨어져 나감 → 다음에 다시 붙임 */
    fun forget(s: Int) { known -= s; goneAt -= s }

    /** 앱이 '세션 닫음'을 알림. 바로 믿지 않고 재생 목록에서 사라진 뒤에 뗌 */
    fun closed(s: Int, now: Long) { known += s; goneAt.putIfAbsent(s, now) }

    /** 뗄 세션들. canSee: 재생 목록에서 멈춘 재생까지 볼 수 있음 (DUMP 권한) — 못 보면 오래 기다림 */
    fun toClose(alive: Set<Int>, now: Long, canSee: Boolean): List<Int> {
        for (s in known) if (s !in alive) goneAt.putIfAbsent(s, now)
        val out = goneAt.filterValues { now - it >= if (canSee) GRACE_MS else GRACE_BLIND_MS }.keys.toList()
        for (s in out) forget(s)
        return out
    }

    val waiting: Boolean get() = goneAt.isNotEmpty()
    fun clear(): List<Int> { val k = known.toList(); known.clear(); goneAt.clear(); return k }

    companion object {
        const val GRACE_MS = 30_000L
        const val GRACE_BLIND_MS = 600_000L
    }
}
