package com.ddalkkak.eq.engine

import android.content.ComponentName
import android.content.Context
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** 빠른 설정(상단 바) 타일: 한 번 눌러 EQ 켜고 끔. 부제목에 지금 프로필. */
class EqTileService : TileService() {
    override fun onStartListening() {
        AppState.init(this)
        update()
    }

    override fun onClick() {
        AppState.init(this)
        if (AppState.active == null) {
            qsTile?.subtitle = "프로필 없음"
            qsTile?.updateTile()
            return
        }
        AppState.setEnabled(!AppState.enabled.value)
        update()
    }

    private fun update() {
        val t = qsTile ?: return
        val on = AppState.enabled.value
        t.state = when {
            AppState.active == null -> Tile.STATE_UNAVAILABLE
            on -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        t.label = "딸깍 EQ"
        t.subtitle = if (on) AppState.active?.name ?: "" else "꺼짐"
        t.updateTile()
    }

    companion object {
        /** 앱 · 알림에서 켜고 끄면 타일도 바로 바뀌게 */
        fun refresh(ctx: Context) {
            runCatching { requestListeningState(ctx, ComponentName(ctx, EqTileService::class.java)) }
        }
    }
}
