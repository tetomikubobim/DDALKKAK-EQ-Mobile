package com.ddalkkak.eq.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.ddalkkak.eq.engine.AppState

fun isIgnoringBattery(ctx: Context): Boolean =
    ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

/** 배터리 최적화 제외 요청 창 (시스템 창, 사용자가 허용/거부) */
@SuppressLint("BatteryLife")
fun requestIgnoreBattery(ctx: Context) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
    }
}

/** 앱 정보 화면 (삼성: 배터리 → '제한 없음', 절전 앱 해제) */
fun openAppDetails(ctx: Context, pkg: String = ctx.packageName) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    }
}

/** 패키지 → 앱 이름 (못 읽으면 패키지 이름) */
fun appLabel(ctx: Context, pkg: String): String = runCatching {
    val pm = ctx.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

/**
 * EQ 켜고 끄기. 켤 때 처음 한 번: 알림 권한(안드로이드 13+) → 배터리 최적화 제외 요청.
 * 둘 다 거부해도 EQ 는 켜짐 (알림이 안 보이거나, 오래 두면 시스템이 멈출 수 있을 뿐).
 */
@Composable
fun rememberSetEnabled(): (Boolean) -> Unit {
    val ctx = LocalContext.current
    fun turnOn() {
        val store = AppState.store
        if (!store.askedBattery && !isIgnoringBattery(ctx)) {
            store.askedBattery = true
            requestIgnoreBattery(ctx)
        }
        AppState.setEnabled(true)
    }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { turnOn() }
    return { on ->
        if (!on) AppState.setEnabled(false)
        else if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notif.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else turnOn()
    }
}
