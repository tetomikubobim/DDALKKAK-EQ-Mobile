package com.ddalkkak.eq.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 재부팅 뒤: '부팅 시 자동 시작'이 켜져 있고 EQ 를 켜 둔 상태였으면 다시 켬.
 * 앱 업데이트 뒤: 업데이트가 끈 것이므로 그 설정과 상관없이, EQ 를 켜 둔 상태였으면 다시 켬.
 * (AppState.init 이 enabled 를 보고 서비스를 시작함. 꺼져 있었으면 '쉬는 중' 알림만)
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val store = com.ddalkkak.eq.model.Store(ctx.applicationContext)
        val updated = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        if (!store.bootStart && !(updated && store.enabled)) return
        AppState.init(ctx)
    }
}
