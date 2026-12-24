package com.ddalkkak.eq.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.EqService
import com.ddalkkak.eq.engine.PrivAudio

/**
 * 컨볼루션 시작: 녹음 권한(재생 캡처에 필요, 마이크는 안 씀) → 화면·소리 캡처 동의 → 서비스에 넘김.
 * 직접 캡처 권한(PrivAudio)이 있으면 캡처 동의 없이 바로 시작.
 * 캡처 동의는 안드로이드 규칙상 시작할 때마다 받아야 함 (재부팅·서비스 재시작 뒤엔 다시).
 */
@Composable
fun rememberConvStarter(onError: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val setEnabled = rememberSetEnabled()
    val capture = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        android.util.Log.i("ConvStart", "캡처 동의 결과 ${r.resultCode} data=${data != null}")
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            if (!AppState.enabled.value) setEnabled(true)
            // 알림 권한을 묻는 중이면 아직 안 켜졌음 → 먼저 켬 (꺼진 채로 넘기면 서비스가 바로 끝남)
            if (!AppState.enabled.value) AppState.setEnabled(true)
            ContextCompat.startForegroundService(ctx, Intent(ctx, EqService::class.java)
                .setAction(EqService.ACTION_CONV_START).putExtra("code", r.resultCode).putExtra("data", data))
        } else onError("캡처를 허용하지 않아서 컨볼루션을 시작하지 못했어요. 그동안은 일반 EQ 로 동작해요")
    }
    fun ask() {
        if (PrivAudio.granted(ctx)) {
            if (!AppState.enabled.value) setEnabled(true)
            if (!AppState.enabled.value) AppState.setEnabled(true)
            ContextCompat.startForegroundService(ctx, Intent(ctx, EqService::class.java).setAction(EqService.ACTION_CONV_START))
            return
        }
        val mpm = ctx.getSystemService(MediaProjectionManager::class.java)
        // 안드로이드 14+: '앱 하나만'을 고르면 그 앱 소리만 캡처돼서, 전체 화면으로 고정
        val i = if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else mpm.createScreenCaptureIntent()
        capture.launch(i)
    }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) ask() else onError("재생 소리를 캡처하려면 녹음 권한이 필요해요 (마이크로 녹음하진 않아요)")
    }
    return {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) ask()
        else mic.launch(Manifest.permission.RECORD_AUDIO)
    }
}
