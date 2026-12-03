package com.ddalkkak.eq.ui

import androidx.compose.foundation.clickable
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
    val compare by AppState.compare.collectAsState()
    val bypass by AppState.bypass.collectAsState()
    val output by AppState.output.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    val sessions by AppState.sessionCount.collectAsState()
    val deviceMap by AppState.deviceMap.collectAsState()
    val active = profiles.firstOrNull { it.id == activeId }
    val setEnabled = rememberSetEnabled()
    val processing by AppState.processing.collectAsState()

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LargeTitle("딸깍 EQ")

        // 켜짐 = 달리는 중, 꺼짐 = 자는 중. 눌러도 켜고 끔
        androidx.compose.animation.Crossfade(enabled, label = "eqImage") { on ->
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(if (on) com.ddalkkak.eq.R.drawable.eq_on else com.ddalkkak.eq.R.drawable.eq_off),
                contentDescription = if (on) "EQ 켜짐" else "EQ 꺼짐",
                modifier = Modifier.fillMaxWidth().height(240.dp)
                    .clickable(enabled = active != null) { setEnabled(!on) },
            )
        }
        Text(if (enabled) "열심히 일하는 중!" else "쿨쿨… EQ 꺼져 있어요",
            modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            fontSize = 14.sp, color = if (enabled) C.Accent else C.Text2)
        VSpace(4)

        Card {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("EQ", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Hint(if (enabled) "모든 앱 소리에 적용 중" else "꺼짐")
                }
                Switch(enabled, { setEnabled(it) }, enabled = active != null,
                    colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            }
            if (!processing) {
                VSpace(4)
                Hint("⚠ 설정에서 '오디오 처리'가 꺼져 있어서 지금은 소리를 건드리지 않아요 (다른 EQ 앱에 양보 중).", C.Orange)
            }
        }

        SectionLabel("지금")
        Card(onClick = onOpenProfiles) {
            KeyValue("출력", output?.name ?: "-")
            KeyValue("프로필", active?.name ?: "없음", if (active == null) C.Text2 else C.Text)
        }
        if (active == null) {
            Card {
                Hint("아직 프로필이 없어요. PC 프로그램 내보내기 탭의 '폰으로 보내기'로 받아 오세요.")
                VSpace()
                Button(onOpenLink, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("PC 에서 받기") }
            }
        }

        if (active != null) {
            val off = remember(active) { active.loudnessOffsetDb() }
            val clip = remember(active) { active.clipOverDb }
            // FIR 이 있으면 실제로 거는 게인 (FIR 만: FIR 게인, 더해서: 프리앰프 + FIR 게인)
            KeyValueCard(if (active.firOnly) active.firGainDb else active.preamp + (if (active.hasFir) active.firGainDb else 0.0), clip)

            SectionLabel("원음과 비교")
            Card {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("음량 맞춰 비교", fontSize = 16.sp)
                        Hint("큰 쪽을 낮춰 음량을 맞춘 채로 EQ ↔ 원음")
                    }
                    Switch(compare, { AppState.compare.value = it; if (!it) AppState.bypass.value = false }, enabled = enabled,
                        colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
                }
                if (compare && enabled) {
                    VSpace(10)
                    Segmented(listOf("eq" to "EQ", "orig" to "원음"), if (bypass) "orig" else "eq",
                        { AppState.bypass.value = it == "orig" })
                    VSpace(6)
                    val mag = "%.1f".format(kotlin.math.abs(off))
                    Hint(if (off < 0) "EQ 쪽이 $mag dB 작아서 원음을 $mag dB 낮춰 맞췄어요"
                         else "EQ 쪽이 $mag dB 커서 EQ 를 $mag dB 낮춰 맞췄어요")
                }
            }
        }

        if (active?.spatial != null) {
            SectionLabel("HRTF 크로스피드")
            SpatialCard(active, home = true)
        }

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
                    KeyValue("지금 적용 중", "재생 앱 ${sessions}개", if (sessions > 0) C.Green else C.Text2)
                }
            }
            "global" -> Hint("모든 소리에 한 번에 걸어요. 기기에 따라 안 될 수 있어요.")
            else -> {
                Hint("재생 소리를 캡처해 PEQ 를 그대로 걸어요. PC 와 똑같은 소리, 약 0.1초 지연.")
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
                    KeyValue("컨볼루션", "동작 중 · 재생 앱 ${sessions}개", C.Green)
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

@Composable
private fun KeyValueCard(preamp: Double, clip: Double) {
    Card {
        KeyValue("프리앰프", "${fmtDb(preamp)} dB")
        if (clip > 0.05) {
            Hint("⚠ 프리앰프가 부족해서 최대 ${"%.1f".format(clip)} dB 클리핑될 수 있어요. 프로필에서 자동 프리앰프를 켜 주세요.", C.Red)
        }
    }
}
