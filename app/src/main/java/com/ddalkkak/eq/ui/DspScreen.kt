package com.ddalkkak.eq.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.DspKind
import com.ddalkkak.eq.engine.PrivAudio
import kotlin.math.roundToInt

/** 'DSP' 탭: 프로필과 상관없이 앱 전체에 걸리는 소리 효과. 모두 컨볼루션(재생 캡처) 모드에서만 걸림 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun DspScreen(modifier: Modifier) {
    val enabled by AppState.enabled.collectAsState()
    // 노브를 돌리는 동안 곡선이 보이게 위에 고정. 화면이 낮으면(가로로 든 폰) 같이 스크롤
    val pin = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp >= 560
    Column(modifier.fillMaxSize()) {
      if (pin) { LargeTitle("DSP"); DspGraph() }
      Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (!pin) { LargeTitle("DSP"); DspGraph() }
        Hint("어떤 프로필을 쓰든 똑같이 걸려요", modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
        val cards by AppState.dspCards.collectAsState()
        if (cards.isNotEmpty()) { ConvNeededCard(); DspStatus(enabled) }
        var added by remember { mutableStateOf<DspKind?>(null) }        // 방금 넣은 카드 (소리에 걸리는 차례로 놓여서 화면 밖일 수 있음 → 보이게 옮김)
        for (k in cards) androidx.compose.runtime.key(k) {
            val spot = remember { BringIntoViewRequester() }
            if (added == k) androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(250); spot.bringIntoView(); added = null }
            Column(Modifier.bringIntoViewRequester(spot)) {
                when (k) {
                    DspKind.VITAL -> VitalCard()
                    DspKind.DEEPBASS -> DeepBassCard()
                    DspKind.TUBE -> TubeCard()
                    DspKind.DEESSER -> DeEsserCard()
                    DspKind.SPATIAL -> SpatialCard()
                }
            }
        }
        DspAdd(cards) { added = it }
        VSpace(24)
      }
    }
}

/** 컨볼루션이 안 돌고 있으면: 왜 안 걸리는지 + 바꾸기 */
@Composable
private fun ConvNeededCard() {
    val convOn by AppState.convRunning.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    var msg by remember { mutableStateOf("") }
    val withConv = rememberDspStarter { msg = it }
    val paused by AppState.autoPaused.collectAsState()
    val enabled by AppState.enabled.collectAsState()
    var starting by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(starting) { if (starting) { kotlinx.coroutines.delay(4000); starting = false } }
    if (convOn) return
    val auto = mode == "conv" && enabled && paused && PrivAudio.granted(LocalContext.current)
    Card {
        Text("DSP 는 컨볼루션 모드에서만 걸려요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Hint(if (mode == "conv") "지금은 컨볼루션이 꺼져 있어요." else "지금은 일반 EQ 모드예요.")
        if (enabled && paused) Hint("지금 출력에 맞는 프로필이 없어서 EQ 가 쉬는 중이에요. " +
            (if (auto) "${AppState.linkedDevices().ifBlank { "프로필을 연결한 기기" }} 을(를) 연결하면 저절로 켜져요. " else "") + "지금 켜면 EQ 없이 DSP 만 걸려요.", C.Orange)
        VSpace(6)
        OutlinedButton({ withConv { msg = ""; starting = true } }, enabled = !starting) { Text(if (starting) "켜는 중…" else if (mode == "conv") "컨볼루션 시작" else "컨볼루션 모드로 바꾸기", color = C.Accent) }
        if (msg.isNotEmpty()) Hint(msg, C.Red)
    }
}

/**
 * DSP 를 켤 때: 돌려주는 함수에 '켜는 일'을 넘기면 컨볼루션이 돌고 있으면 바로, 아니면 안내하고 바꿔서 시작한 뒤에 함.
 * onError: 캡처를 못 엶 (동의 안 함 등) → 켠 것을 되돌릴 자리
 */
@Composable
fun rememberDspStarter(onError: (String) -> Unit): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    val convOn by AppState.convRunning.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    var ask by remember { mutableStateOf<(() -> Unit)?>(null) }
    val startConv = rememberConvStarter(onError)
    ask?.let { then ->
        AlertDialog(
            onDismissRequest = { ask = null },
            title = { Text("컨볼루션 모드로 바꿀까요?") },
            text = {
                val granted = PrivAudio.granted(ctx)
                Text(listOfNotNull(
                    "DSP 는 재생 소리를 직접 받아서 처리해야 해서 컨볼루션(재생 소리 캡처) 모드에서만 걸려요. 안드로이드의 일반 EQ(앱 세션 · 전역)로는 좌우 소리를 섞을 수 없어요.",
                    "",
                    if (granted) null else "· 시작할 때마다 '화면·소리 캡처' 동의가 필요해요 (녹음 권한은 처음 한 번 — 마이크는 안 써요)",
                    "· 소리가 약 0.1초 늦게 나와요 (영상은 살짝 어긋날 수 있어요)",
                    if (granted) "· 스포티파이처럼 캡처를 막는 앱에도 걸려요 ('모든 앱 컨볼루션' 켜짐)"
                    else "· 캡처를 막는 앱(스포티파이 등)은 DSP 없이 일반 EQ 로 나와요 (설정 → '모든 앱 컨볼루션'을 켜면 걸려요)",
                    if (granted) null else "· 원래 소리를 끄려면 DUMP 권한이 필요해요 (설정 → 진단)",
                ).joinToString("\n"), fontSize = 14.sp)
            },
            confirmButton = {
                TextButton({
                    ask = null
                    if (mode != "conv") AppState.setAttachMode("conv")
                    then()
                    startConv()
                }) { Text(if (mode == "conv") "시작" else "바꾸고 시작", color = C.Accent) }
            },
            dismissButton = { TextButton({ ask = null }) { Text("취소") } },
        )
    }
    return { then ->
        when {
            convOn -> then()
            // 직접 캡처 권한이 있고 이미 컨볼루션 모드면 물어볼 것이 없음
            mode == "conv" && PrivAudio.granted(ctx) -> { then(); startConv() }
            else -> ask = then
        }
    }
}

/**
 * DSP 가 지금 나오는 소리에 실제로 걸리는지 (캡처 입력 크기로 판단, 1초마다 갱신).
 * 걸리는 중: 강조색 바탕 + 깜빡이는 점, 켜졌는데 소리 없음: 회색. 캡처가 막힌 앱이 열려 있으면 이름을 알려 줌.
 * onOpen: 홈에서 누르면 DSP 탭으로 (꺼져 있어도 한 줄 보임). null = DSP 탭 안 (꺼져 있으면 안 보임)
 */
@Composable
fun DspStatus(enabled: Boolean, onOpen: (() -> Unit)? = null) {
    val vitalOn by AppState.vitalOn.collectAsState()
    val vitalBypass by AppState.vitalBypass.collectAsState()
    val deesserOn by AppState.deesserOn.collectAsState()
    val deepOn by AppState.deepBassOn.collectAsState()
    val tubeOn by AppState.tubeOn.collectAsState()
    val spatialOn by AppState.spatialOn.collectAsState()
    val convOn by AppState.convRunning.collectAsState()
    val rms by AppState.convInputRms.collectAsState()
    val noCapSet by AppState.noCaptureApps.collectAsState()
    val direct by AppState.directCapture.collectAsState()
    val noCap = if (direct) emptySet() else noCapSet      // 직접 캡처면 막는 앱도 걸림
    val playing by AppState.playingApps.collectAsState()
    val reverbOn by AppState.reverbOn.collectAsState()
    val reverbAmt by AppState.reverbAmount.collectAsState()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    if (!(enabled && convOn && (spatialOn || vitalOn || deesserOn || deepOn || tubeOn))) {
        if (onOpen != null) Card(onClick = onOpen) { KeyValue("DSP", "꺼짐 ›", C.Text2) }
        return
    }
    val hearing = rms > 1e-4f
    val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "cf").animateFloat(
        0.35f, 1f, androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900), androidx.compose.animation.core.RepeatMode.Reverse), label = "dot")
    val bg by androidx.compose.animation.animateColorAsState(if (hearing) C.AccentSoft else C.Card, label = "bg")
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).background(bg)
            .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (hearing) C.Accent.copy(alpha = pulse) else C.Text2.copy(alpha = 0.5f)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (hearing) "DSP 적용 중" else "DSP 대기 중",
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (hearing) C.Accent else C.Text)
                Hint(listOfNotNull(
                    if (vitalOn) "Vital DSP" + (if (vitalBypass) " (빼고 듣는 중)" else "") else null,
                    if (deepOn) "딥 베이스" else null,
                    if (tubeOn) "딸깍 진공관" else null,
                    if (deesserOn) "디에서" else null,
                    if (spatialOn) "크로스피드" else null,
                    if (spatialOn && reverbOn) "리버브 ${reverbAmt.roundToInt()}%" else null).joinToString(" · ") +
                    (if (hearing) "" else " · 캡처되는 소리가 없어요"))
            }
            if (onOpen != null) Text("›", fontSize = 20.sp, color = C.Text2)
        }
        // 지금 소리를 내는 앱만 (멈추거나 닫은 앱은 안 보임)
        val blocked = playing.filter { it in noCap }.sorted().map { appLabel(ctx, it) }
        if (blocked.isNotEmpty()) { VSpace(6); Hint("${blocked.joinToString(" · ")}: 캡처가 막힌 앱이라 DSP 없이 나와요", C.Orange) }
    }
}
