package com.ddalkkak.eq.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.EqService
import com.ddalkkak.eq.engine.ShizukuLink
import kotlinx.coroutines.launch

/**
 * 컨볼루션 시작: Shizuku 도우미로 재생 소리를 받음 (처음 한 번 Shizuku 권한).
 * Shizuku 가 꺼져 있거나 안드로이드 13 미만이면 안내만 (그동안은 일반 EQ).
 */
@Composable
fun rememberConvStarter(onError: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val setEnabled = rememberSetEnabled()
    val scope = rememberCoroutineScope()
    fun start() {
        if (!AppState.enabled.value) setEnabled(true)
        ContextCompat.startForegroundService(ctx, Intent(ctx, EqService::class.java).setAction(EqService.ACTION_CONV_START))
    }
    return {
        ShizukuLink.refresh()
        when (ShizukuLink.status.value) {
            ShizukuLink.Status.READY -> start()
            ShizukuLink.Status.NO_PERMISSION -> scope.launch {
                if (ShizukuLink.requestPermission()) start()
                else onError("Shizuku 권한을 허용해야 컨볼루션을 쓸 수 있어요. Shizuku 앱 → 앱 관리에서 딸깍 EQ 를 허용해 주세요")
            }
            ShizukuLink.Status.NOT_INSTALLED -> onError("컨볼루션에는 Shizuku 앱이 필요해요. 설치하고 켜는 법은 아래 'Shizuku' 를 보세요")
            ShizukuLink.Status.NOT_RUNNING -> onError("Shizuku 가 꺼져 있어요. Shizuku 앱에서 '시작'을 누른 뒤 다시 해 주세요 (재부팅하면 꺼져요)")
            ShizukuLink.Status.UNSUPPORTED -> onError("컨볼루션은 안드로이드 13 이상에서만 돼요")
        }
    }
}
