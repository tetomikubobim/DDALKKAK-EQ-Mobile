package com.ddalkkak.eq.ui

import androidx.compose.animation.core.animateFloat

import kotlin.math.roundToInt
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState

@Composable
fun HomeScreen(modifier: Modifier, onOpenProfiles: () -> Unit, onOpenLink: () -> Unit) {
    val profiles by AppState.profiles.collectAsState()
    val activeId by AppState.activeId.collectAsState()
    val enabled by AppState.enabled.collectAsState()
    val output by AppState.output.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    val sessions by AppState.sessionCount.collectAsState()
    val deviceMap by AppState.deviceMap.collectAsState()
    val active = profiles.firstOrNull { it.id == activeId }
    val setEnabled = rememberSetEnabled()
    val processing by AppState.processing.collectAsState()
    val paused by AppState.autoPaused.collectAsState()

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LargeTitle("딸깍 EQ")

        // 홈 그림 (켜고 끄기는 바로 아래 스위치로)
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.ddalkkak.eq.R.drawable.eq_home),
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().height(280.dp),
        )

        Card {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("EQ", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Hint(if (!enabled) "꺼짐" else if (paused) "쉬는 중" else "모든 앱 소리에 적용 중",
                        if (enabled && paused) C.Orange else C.Text2)
                }
                Switch(enabled, { setEnabled(it) }, enabled = active != null,
                    colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            }
            if (!processing) {
                VSpace(4)
                Hint("⚠ 설정에서 '오디오 처리'가 꺼져 있어서 지금은 소리를 건드리지 않아요 (다른 EQ 앱에 양보 중).", C.Orange)
            }
        }

        CrossfeedBanner(enabled)

        SectionLabel("지금")
        Card(onClick = onOpenProfiles) {
            KeyValue("출력", output?.name ?: "-")
            KeyValue("프로필", active?.name ?: "없음", if (active == null) C.Text2 else C.Text)
            if (active != null) {
                // FIR 이 있으면 실제로 거는 게인 (FIR 만: FIR 게인, 더해서: 프리앰프 + FIR 게인)
                KeyValue("프리앰프", "${fmtDb(if (active.firOnly) active.firGainDb else active.preamp + (if (active.hasFir) active.firGainDb else 0.0))} dB")
                val clip = remember(active) { active.clipOverDb }
                if (clip > 0.05) Hint("⚠ 프리앰프가 부족해서 최대 ${"%.1f".format(clip)} dB 클리핑될 수 있어요. 프로필에서 자동 프리앰프를 켜 주세요.", C.Red)
            }
        }
        if (active == null) {
            Card {
                Hint("아직 프로필이 없어요. PC 프로그램 내보내기 탭의 '폰으로 주고받기'로 받아 오세요.")
                VSpace()
                Button(onOpenLink, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("PC 에서 받기") }
            }
        }


        SectionLabel("공간 음장")
        SpatialCard()


        SectionLabel("적용 방식")
        ApplyModeCard(enabled, mode, sessions)
        VSpace(24)
    }
}

private const val NL_STR = "\n"

/** 적용 방식 (앱 세션 · 전역 · 컨볼루션) + 컨볼루션 시작 */
@Composable
private fun ApplyModeCard(enabled: Boolean, mode: String, sessions: Int) {
    val convRunning by AppState.convRunning.collectAsState()
    val convRms by AppState.convInputRms.collectAsState()
    val live by AppState.liveSessions.collectAsState()
    var convMsg by remember { androidx.compose.runtime.mutableStateOf("") }
    val startConv = rememberConvStarter { convMsg = it }
    Card {
        Segmented(listOf("session" to "앱 세션 (권장)", "global" to "전역", "conv" to "컨볼루션"), mode, { AppState.setAttachMode(it) })
        VSpace(8)
        when (mode) {
            "session" -> {
                Hint("재생 앱이 알려 주는 소리에 걸려요. 켠 뒤 재생 앱에서 한 번 멈췄다 다시 재생하세요.")
                if (enabled) {
                    VSpace(4)
                    KeyValue("지금 적용 중", "재생 앱 ${sessions}개", if (sessions > 0) C.Text else C.Text2)
                }
            }
            "global" -> Hint("모든 소리에 한 번에 걸어요. 기기에 따라 안 될 수 있어요.")
            else -> {
                Hint("재생 소리를 캡처해 PEQ 를 그대로 걸어요. PC 와 똑같은 소리, 약 0.1초 지연. 크로스피드 · 리버브는 이 모드에서만 걸려요 (좌우를 섞어야 해서).")
                More("주의할 점") {
                    Hint(listOf(
                        "· 시작할 때마다 '화면·소리 캡처' 동의가 필요해요",
                        "· 캡처를 막는 앱(스포티파이 등)은 자동으로 일반 EQ 로 처리해요",
                        "· 원래 소리를 끄려면 DUMP 권한이 필요해요 (설정 → 진단)",
                        "· 안드로이드 15+: 캡처 중 알림 내용이 가려져요 → 개발자 옵션 '화면 공유 보호 사용 안 함'",
                    ).joinToString(NL_STR))
                }
                VSpace(6)
                if (convRunning) {
                    KeyValue("컨볼루션", "동작 중 · 재생 앱 ${sessions}개", C.Text)
                    if (convRms < 1e-5f && live.isNotEmpty()) Hint("지금 캡처되는 소리가 없어요")
                } else {
                    KeyValue("컨볼루션", "꺼짐 — 지금은 일반 EQ 로 동작", C.Orange)
                    OutlinedButton({ convMsg = ""; startConv() }) { Text("컨볼루션 시작", color = C.Accent) }
                }
                if (convMsg.isNotEmpty()) Hint(convMsg, C.Red)
            }
        }
    }
}

/**
 * 크로스피드가 지금 나오는 소리에 실제로 걸리는지 (캡처 입력 크기로 판단, 1초마다 갱신). 꺼져 있으면 안 보임.
 * 걸리는 중: 강조색 바탕 + 깜빡이는 점, 켜졌는데 소리 없음: 회색. 캡처가 막힌 앱이 열려 있으면 이름을 알려 줌.
 */
@Composable
private fun CrossfeedBanner(enabled: Boolean) {
    val spatialOn by AppState.spatialOn.collectAsState()
    val convOn by AppState.convRunning.collectAsState()
    val rms by AppState.convInputRms.collectAsState()
    val noCap by AppState.noCaptureApps.collectAsState()
    val playing by AppState.playingApps.collectAsState()
    val reverbOn by AppState.reverbOn.collectAsState()
    val reverbAmt by AppState.reverbAmount.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (!(enabled && spatialOn && convOn)) return
    val hearing = rms > 1e-4f
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "cf").animateFloat(
        0.35f, 1f, androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "dot")
    val bg by androidx.compose.animation.animateColorAsState(if (hearing) C.AccentSoft else C.Card, label = "bg")
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(bg)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (hearing) C.Accent.copy(alpha = pulse) else C.Text2.copy(alpha = 0.5f)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (hearing) "HRTF 크로스피드 적용 중" else "HRTF 크로스피드 대기 중",
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (hearing) C.Accent else C.Text)
                Hint((if (hearing) "지금 나오는 소리에 걸리고 있어요" else "캡처되는 소리가 없어요") +
                    (if (reverbOn) " · 리버브 ${reverbAmt.roundToInt()}%" else ""))
            }
        }
        // 지금 소리를 내는 앱만 (멈추거나 닫은 앱은 안 보임)
        val blocked = playing.filter { it in noCap }.sorted().map { appLabel(ctx, it) }
        if (blocked.isNotEmpty()) { VSpace(6); Hint("${blocked.joinToString(" · ")}: 캡처가 막힌 앱이라 크로스피드 없이 나와요", C.Orange) }
    }
}
