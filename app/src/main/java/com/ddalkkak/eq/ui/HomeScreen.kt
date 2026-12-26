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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState

@Composable
fun HomeScreen(modifier: Modifier, onOpenProfile: (String) -> Unit, onOpenProfiles: () -> Unit, onOpenLink: () -> Unit, onSquig: () -> Unit, onOpenDsp: () -> Unit) {
    val profiles by AppState.profiles.collectAsState()
    val activeId by AppState.activeId.collectAsState()
    val enabled by AppState.enabled.collectAsState()
    val output by AppState.output.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    val sessions by AppState.sessionCount.collectAsState()
    val active = profiles.firstOrNull { it.id == activeId }
    val setEnabled = rememberSetEnabled()
    val processing by AppState.processing.collectAsState()
    val paused by AppState.autoPaused.collectAsState()
    val guideDone by AppState.guideDone.collectAsState()

    // 홈을 떠나면 비교를 끝냄 (원음 쪽을 듣던 채로 잊고 두지 않게)
    DisposableEffect(Unit) { onDispose { AppState.compare.value = false; AppState.bypass.value = false } }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LargeTitle("딸깍 EQ")

        // 홈 그림 (켜고 끄기는 바로 아래 스위치로)
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.ddalkkak.eq.R.drawable.eq_home),
            contentDescription = null,
            modifier = Modifier.fillMaxWidth().height(280.dp),
        )

        UpdateBanner()
        if (!guideDone) GuideCard(profiles.isNotEmpty(), enabled, sessions, onTurnOn = { setEnabled(true) },
            onSquig = onSquig, onOpenLink = onOpenLink, onOpenProfiles = onOpenProfiles)

        Card {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("EQ", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    StatusLine(enabled, active?.name, processing, paused, output?.name, mode)
                }
                Switch(enabled, { setEnabled(it) }, enabled = active != null || enabled,
                    colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            }
        }

        DirectSetupBanner()
        DspStatus(enabled, onOpenDsp)

        if (active != null) {
            SectionLabel("원음과 비교")
            CompareCard(active, enabled && processing && !paused)
        }

        SectionLabel("지금")
        Card {
            KeyValue("출력", output?.name ?: "-")
            ProfilePicker(profiles, active, onOpenProfile)
            if (active != null) {
                // FIR 이 있으면 실제로 거는 게인 (FIR 만: FIR 게인, 더해서: 프리앰프 + FIR 게인)
                KeyValue("프리앰프", "${fmtDb(if (active.firOnly) active.firGainDb else active.preamp + (if (active.hasFir) active.firGainDb else 0.0))} dB")
                val clip = remember(active) { active.clipOverDb }
                if (clip > 0.05) Hint("⚠ 프리앰프가 부족해서 최대 ${"%.1f".format(clip)} dB 클리핑될 수 있어요. 프로필에서 자동 프리앰프를 켜 주세요.", C.Red)
            }
        }
        if (profiles.isEmpty() && guideDone) Card {
            Hint("아직 프로필이 없어요.")
            NewProfileRows(onSquig, onOpenLink, onOpenProfiles)
        }

        SectionLabel("적용 방식")
        ApplyModeCard(enabled, mode, sessions)
        VSpace(24)
    }
}

/** 새 버전이 있으면: 알림 + 바로 업데이트 */
@Composable
private fun UpdateBanner() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val found by com.ddalkkak.eq.engine.Updater.found.collectAsState()
    val status by com.ddalkkak.eq.engine.Updater.status.collectAsState()
    val busy by com.ddalkkak.eq.engine.Updater.busy.collectAsState()
    var pressed by remember { mutableStateOf(false) }
    val version = found ?: return
    Card {
        Text("새 버전 $version 이 있어요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Hint(if (pressed && status.isNotEmpty()) status else "지금 ${com.ddalkkak.eq.BuildConfig.VERSION_NAME}. 프로필과 설정은 그대로예요.",
            if (pressed && status.startsWith("⚠")) C.Red else C.Text2)
        Row {
            TextButton({
                pressed = true
                val app = ctx.applicationContext
                Thread({ com.ddalkkak.eq.engine.Updater.run(app, install = true, silent = false) }, "update").start()
            }, enabled = !busy) { Text("업데이트", color = if (busy) C.Gray else C.Accent) }
            TextButton({ com.ddalkkak.eq.engine.Updater.setFound(null) }, enabled = !busy) { Text("나중에", color = C.Text2) }
        }
    }
}

private const val NL_STR = "\n"

/** 지금 실제로 걸리고 있는지 한 줄 (homeStatus) */
@Composable
private fun StatusLine(enabled: Boolean, profile: String?, processing: Boolean, paused: Boolean, output: String?, mode: String) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val running by AppState.serviceRunning.collectAsState()
    val bypass by AppState.bypass.collectAsState()
    val convRunning by AppState.convRunning.collectAsState()
    val live by AppState.liveSessions.collectAsState()
    val attached by AppState.attachedSessions.collectAsState()
    val playing by AppState.playingApps.collectAsState()
    val excluded by AppState.excludedApps.collectAsState()
    val noCapSet by AppState.noCaptureApps.collectAsState()
    val direct by AppState.directCapture.collectAsState()
    val noCap = if (direct) emptySet() else noCapSet      // 직접 캡처면 막는 앱도 걸림
    val dump = remember { ctx.checkSelfPermission(android.Manifest.permission.DUMP) == android.content.pm.PackageManager.PERMISSION_GRANTED }
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(enabled, running) { late = false; if (enabled && !running) { kotlinx.coroutines.delay(2000); late = true } }
    val refused by AppState.refusedApps.collectAsState()
    val dsp by AppState.dspActive.collectAsState(AppState.dspActiveNow)
    val (text, tone) = homeStatus(HomeState(enabled, profile, processing, paused, output, running, late, bypass, mode, convRunning,
        live, attached, playing, dump, excluded, noCap, refused, dsp)) { appLabel(ctx, it) }
    Hint(text, when (tone) { Tone.OK -> C.Accent; Tone.WARN -> C.Orange; else -> C.Text2 })
}

/** 음량을 맞춘 채로 EQ ↔ 원음 */
@Composable
private fun CompareCard(p: com.ddalkkak.eq.model.Profile, can: Boolean) {
    val compare by AppState.compare.collectAsState()
    val bypass by AppState.bypass.collectAsState()
    Card {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("음량 맞춰 비교", fontSize = 16.sp)
                Hint("큰 쪽을 낮춰 음량을 맞춘 채로 EQ ↔ 원음")
            }
            Switch(compare, { AppState.compare.value = it; if (!it) AppState.bypass.value = false }, enabled = can || compare,
                colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
        }
        if (compare && can) {
            VSpace(10)
            Segmented(listOf("eq" to "EQ", "orig" to "원음"), if (bypass) "orig" else "eq", { AppState.bypass.value = it == "orig" })
            VSpace(6)
            // DSP 는 컨볼루션에서만 프리앰프를 더 내림
            val convOn by AppState.convRunning.collectAsState()
            val sp by AppState.spatialOn.collectAsState()
            val vtOn by AppState.vitalOn.collectAsState()
            val vt by AppState.vital.collectAsState()
            val rv by AppState.reverbOn.collectAsState()
            val amt by AppState.reverbAmount.collectAsState()
            val dbOn by AppState.deepBassOn.collectAsState()
            val db by AppState.deepBass.collectAsState()
            val tbOn by AppState.tubeOn.collectAsState()
            val tb by AppState.tube.collectAsState()
            val off = remember(p, convOn, sp, rv, amt, vtOn, vt, dbOn, db, tbOn, tb) { p.loudnessOffsetDb(AppState.fir(p), if (convOn) AppState.dspHeadroomDb(p) else 0.0) }
            val mag = "%.1f".format(kotlin.math.abs(off))
            Hint(if (kotlin.math.abs(off) < 0.05) "두 쪽 음량이 같아요"
                else if (off < 0) "EQ 쪽이 $mag dB 작아서 원음을 $mag dB 낮춰 맞췄어요"
                else "EQ 쪽이 $mag dB 커서 EQ 를 $mag dB 낮춰 맞췄어요")
        }
    }
}

/** 지금 프로필 · 누르면 펼쳐서 바로 바꾸기 */
@Composable
private fun ProfilePicker(profiles: List<com.ddalkkak.eq.model.Profile>, active: com.ddalkkak.eq.model.Profile?, onOpenProfile: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
        .clickable(enabled = profiles.isNotEmpty()) { open = !open }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("프로필", color = C.Text2, fontSize = 15.sp)
        Spacer(Modifier.width(12.dp))
        Text(active?.name ?: if (profiles.isEmpty()) "없음" else "골라 주세요", fontSize = 15.sp, fontWeight = FontWeight.Medium,
            color = if (active == null) C.Text2 else C.Text, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f))
        if (profiles.isNotEmpty()) androidx.compose.material3.Icon(
            if (open) androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp else androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown,
            if (open) "접기" else "프로필 바꾸기", tint = C.Accent)
    }
    if (open) {
        for (p in profiles) {
            val on = p.id == active?.id
            Row(Modifier.fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                .background(if (on) C.AccentSoft else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { if (!on) AppState.setActive(p.id); open = false }.padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, fontSize = 15.sp, color = if (on) C.Accent else C.Text, modifier = Modifier.weight(1f),
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal)
                if (on) Badge("사용 중")
            }
        }
        if (active != null) TextButton({ onOpenProfile(active.id) }) { Text("'${active.name}' 열어서 고치기", color = C.Accent) }
        Divider()
        VSpace(4)
    }
}

@Composable
private fun NewProfileRows(onSquig: () -> Unit, onOpenLink: () -> Unit, onOpenProfiles: () -> Unit) {
    ActionRow("내 이어폰 · 헤드폰 찾기 (추천)", "Squiglink 측정으로 폰에서 바로 만들어요", C.Accent, onSquig)
    Divider()
    ActionRow("PC 에서 받기", "PC 프로그램의 '폰으로 보정값 보내기'", onClick = onOpenLink)
    Divider()
    ActionRow("파일에서 가져오기 · 직접 만들기", "ParametricEQ.txt, FIR wav, 빈 프리셋", onClick = onOpenProfiles)
}

/** 처음 쓸 때: 프로필 → 켜기 → 재생. 실제로 걸리면 저절로 사라짐 */
@Composable
private fun GuideCard(hasProfile: Boolean, enabled: Boolean, sessions: Int, onTurnOn: () -> Unit,
                      onSquig: () -> Unit, onOpenLink: () -> Unit, onOpenProfiles: () -> Unit) {
    LaunchedEffect(hasProfile, enabled, sessions) { if (hasProfile && enabled && sessions > 0) AppState.finishGuide() }
    @Composable
    fun step(n: Int, title: String, done: Boolean, now: Boolean) = Text((if (done) "✔ " else "$n. ") + title, fontSize = 16.sp,
        fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal, color = if (now) C.Text else C.Text2,
        modifier = Modifier.padding(vertical = 4.dp))
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("처음이세요? 세 단계면 돼요", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton({ AppState.finishGuide() }) { Text("닫기", color = C.Text2) }
        }
        step(1, "프로필 만들기", hasProfile, !hasProfile)
        if (!hasProfile) NewProfileRows(onSquig, onOpenLink, onOpenProfiles)
        step(2, "EQ 켜기", hasProfile && enabled, hasProfile && !enabled)
        if (hasProfile && !enabled) Button(onTurnOn, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("EQ 켜기") }
        step(3, "음악 틀기", false, hasProfile && enabled)
        if (hasProfile && enabled) Hint("이미 재생 중이었다면 한 번 멈췄다가 다시 틀어 주세요. 소리에 걸리면 이 안내는 사라져요.")
    }
}

/** 적용 방식 (앱 세션 · 전역 · 컨볼루션) + 컨볼루션 시작 */
@Composable
private fun ApplyModeCard(enabled: Boolean, mode: String, sessions: Int) {
    val convRunning by AppState.convRunning.collectAsState()
    val convRms by AppState.convInputRms.collectAsState()
    val live by AppState.liveSessions.collectAsState()
    var convMsg by remember { androidx.compose.runtime.mutableStateOf("") }
    val startConv = rememberConvStarter { convMsg = it }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val direct by com.ddalkkak.eq.engine.DirectStart.state.collectAsState()
    val granted = direct == com.ddalkkak.eq.engine.DirectStart.State.ON
    LaunchedEffect(Unit) { com.ddalkkak.eq.engine.DirectStart.refresh(ctx) }
    Card {
        Segmented(listOf("session" to "앱 세션 (권장)", "global" to "전역", "conv" to "컨볼루션"), mode, {
            AppState.setAttachMode(it)
            if (it == "conv" && granted && enabled && !convRunning) startConv()      // 동의가 필요 없으니 바로
        })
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
                Hint("재생 소리를 캡처해 PEQ 를 그대로 걸어요. PC 와 똑같은 소리, 약 0.1초 지연. DSP(크로스피드 · 리버브)는 이 모드에서만 걸려요.")
                More("주의할 점") {
                    if (granted) Hint(listOf(
                        "· 스포티파이처럼 캡처를 막는 앱에도 걸려요 ('모든 앱 컨볼루션' 켜짐). 캡처 동의는 필요 없어요",
                        "· 컨볼루션을 끌 때 재생 중인 음악이 한 번 멈출 수 있어요",
                    ).joinToString(NL_STR)) else Hint(listOf(
                        "· 시작할 때마다 '화면·소리 캡처' 동의가 필요해요",
                        "· 캡처를 막는 앱(스포티파이 등)은 자동으로 일반 EQ 로 처리해요. 설정 → '모든 앱 컨볼루션'을 켜면 이런 앱도 걸리고 동의도 필요 없어요",
                        "· 원래 소리를 끄려면 DUMP 권한이 필요해요 (설정 → 진단)",
                        "· 안드로이드 15+: 캡처 중 알림 내용이 가려져요 → 개발자 옵션 '화면 공유 보호 사용 안 함'",
                    ).joinToString(NL_STR))
                }
                VSpace(6)
                if (convRunning) {
                    KeyValue("컨볼루션", "동작 중 · 재생 앱 ${sessions}개", C.Text)
                    if (!granted && direct != com.ddalkkak.eq.engine.DirectStart.State.NONE) Hint("모든 앱 컨볼루션: " + directStatus(direct, true, ""), C.Orange)
                    if (convRms < 1e-5f && live.isNotEmpty()) Hint("지금 캡처되는 소리가 없어요")
                } else {
                    KeyValue("컨볼루션", "꺼짐 — 지금은 일반 EQ 로 동작", C.Orange)
                    if (!granted && direct != com.ddalkkak.eq.engine.DirectStart.State.NONE) Hint("모든 앱 컨볼루션: " + directStatus(direct, true, ""), C.Orange)
                    OutlinedButton({ convMsg = ""; startConv() }) { Text("컨볼루션 시작", color = C.Accent) }
                }
                if (convMsg.isNotEmpty()) Hint(convMsg, C.Red)
            }
        }
    }
}
