package com.ddalkkak.eq.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import com.ddalkkak.eq.engine.ShizukuLink
import com.ddalkkak.eq.engine.ShizukuLink.Status
import kotlinx.coroutines.launch

/** Shizuku 켜는 법 (처음 한 번 · 재부팅 뒤) */
private val HOW_TO = listOf(
    "처음 한 번:",
    "1. 개발자 옵션 켜기 (설정 → 휴대전화 정보 → 소프트웨어 정보 → 빌드번호 7번)",
    "2. Wi-Fi 연결 → Shizuku 앱 → '무선 디버깅으로 시작' → 페어링",
    "3. 개발자 옵션 → 무선 디버깅 → '페어링 코드로 기기 페어링'의 6자리를 Shizuku 알림에 입력",
    "4. Shizuku 앱에서 '시작'",
    "",
    "재부팅한 뒤엔: Wi-Fi 연결 → Shizuku 앱에서 '시작'만 (페어링은 다시 안 해요)",
).joinToString("\n")

/**
 * Shizuku 상태 한 줄 + 할 일 버튼 (설치 · 열기 · 권한). 컨볼루션(크로스피드)에 필요.
 * 다른 화면(Shizuku 앱)에서 돌아오면 다시 확인.
 */
@Composable
fun ShizukuStatus() {
    val ctx = LocalContext.current
    val st by ShizukuLink.status.collectAsState()
    val scope = rememberCoroutineScope()
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) ShizukuLink.refresh()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val (text, color) = when (st) {
        Status.READY -> "켜짐 · 권한 있음" to C.Text
        Status.NO_PERMISSION -> "켜짐 · 권한 필요" to C.Orange
        Status.NOT_RUNNING -> "꺼짐 (재부팅하면 꺼져요)" to C.Orange
        Status.NOT_INSTALLED -> "설치 안 됨" to C.Orange
        Status.UNSUPPORTED -> "안드로이드 13 이상 필요" to C.Text2
    }
    KeyValue("Shizuku", text, color)
    when (st) {
        Status.NO_PERMISSION -> OutlinedButton({ scope.launch { ShizukuLink.requestPermission() } }) { Text("권한 허용", color = C.Accent) }
        Status.NOT_RUNNING -> OutlinedButton({
            ctx.packageManager.getLaunchIntentForPackage(ShizukuLink.PKG)?.let { runCatching { ctx.startActivity(it) } }
        }) { Text("Shizuku 열기", color = C.Accent) }
        Status.NOT_INSTALLED -> OutlinedButton({
            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${ShizukuLink.PKG}"))
            val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RikkaApps/Shizuku/releases"))
            runCatching { ctx.startActivity(market) }.onFailure { runCatching { ctx.startActivity(web) } }
        }) { Text("Shizuku 설치", color = C.Accent) }
        else -> {}
    }
    if (st != Status.UNSUPPORTED && st != Status.READY) More("Shizuku 켜는 법") { Hint(HOW_TO) }
}
