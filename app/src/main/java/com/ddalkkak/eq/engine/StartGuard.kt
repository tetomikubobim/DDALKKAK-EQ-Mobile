package com.ddalkkak.eq.engine

import android.media.audiofx.DynamicsProcessing
import android.util.Log

/**
 * 새 재생이 시작될 때 EQ 가 붙기 전(약 0.1초) 프리앰프가 빠진 큰 소리가 나지 않게, 아무것도 재생하지 않는 동안 전체 출력(세션 0)을 프리앰프만큼 낮춰 둠.
 * 재생이 시작되어 EQ 를 붙이고 나면 바로 풂. EQ 의 프리앰프는 그대로 두므로 안 되는 폰 · 안 먹는 소리(저지연 재생)에서는 예전과 같을 뿐 더 커지지 않음.
 * 늘 낮춰 두고 EQ 쪽 프리앰프를 빼는 방식은 쓰지 말 것: 저지연 재생에는 안 먹어서 계속 크게 나고, 알람은 작아짐 (2026-12-25 태블릿에서 잼).
 */
class StartGuard {
    private var fx: DynamicsProcessing? = null
    private var fails = 0
    /** 낮출 양 (dB, 0 이면 안 씀) */
    private var want = 0f
    private var idle = false
    private var now = 0f

    /** 프로필이 바뀜 · 켜고 끔. db: 프리앰프 (0 이상이면 필요 없음) */
    @Synchronized
    fun setGain(db: Float) { want = db.coerceIn(-24f, 0f); if (want == 0f) release() else if (idle) apply(want) }

    /** 재생하는 앱이 없음 → 낮춰 둠 */
    @Synchronized
    fun arm() { idle = true; if (want < 0f) apply(want) }

    /** 재생 중인 것에 EQ 를 다 붙였음 → 풂 (뚝 커지지 않게 몇 단계로) */
    @Synchronized
    fun disarm() {
        idle = false
        val from = now
        if (from == 0f) return
        for (k in 1..4) { apply(from * (4 - k) / 4); if (k < 4) Thread.sleep(5) }
    }

    private fun apply(db: Float) {
        if (fails >= 3 || db == now) return
        try {
            val e = fx ?: DynamicsProcessing(Int.MAX_VALUE, 0, DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2, false, 0, false, 0, false, 0, false).build()).also { fx = it }
            check(e.hasControl()) { "다른 앱이 쓰는 중" }
            e.setInputGainAllChannelsTo(db); e.enabled = db < 0f
            now = db
        } catch (e: Exception) { Log.w("EqService", "시작 보호를 쓸 수 없음", e); fails++; release() }      // 소리 서버가 다시 시작된 경우 등은 다음 번에 새로 만듦
    }

    @Synchronized
    fun release() { fx?.let { runCatching { it.enabled = false; it.release() } }; fx = null; now = 0f }
}
