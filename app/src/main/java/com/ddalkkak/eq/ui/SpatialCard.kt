package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.model.Profile
import kotlin.math.roundToInt

/**
 * HRTF 크로스피드 · 리버브 (PC 에서 받은 것). 홈과 프로필 화면이 같이 씀.
 * 좌우를 섞어야 해서 컨볼루션(재생 캡처) 모드에서만 걸림 → 켤 때 컨볼루션이 아니면 안내하고 바꿔서 시작.
 * home: 크로스피드 잠깐 끄고 비교(음량 그대로)도 보여 줌.
 */
@Composable
fun SpatialCard(p: Profile, home: Boolean = false) {
    val sp = p.spatial ?: return
    val convOn by AppState.convRunning.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    val spBypass by AppState.spatialBypass.collectAsState()
    var ask by remember { mutableStateOf(false) }
    var convMsg by remember { mutableStateOf("") }
    val startConv = rememberConvStarter { convMsg = it }

    fun setOn(on: Boolean) {
        AppState.spatialBypass.value = false
        if (on && !convOn) { ask = true; return }
        AppState.upsert(p.copy(spatialOn = on))
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("크로스피드", fontSize = 16.sp)
                Hint("앞 ±${"%.0f".format(sp.angle)}° 스피커로 듣는 느낌")
            }
            Switch(p.spatialOn, { setOn(it) }, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
        }
        if (p.hasReverb) {
            VSpace(6)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("리버브 추가", fontSize = 16.sp, modifier = Modifier.weight(1f),
                    color = if (p.spatialOn) Color.Unspecified else C.Gray)
                Switch(p.reverbOn, { AppState.upsert(p.copy(reverbOn = it)) }, enabled = p.spatialOn,
                    colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            }
            if (p.hasRoom && p.spatialOn && p.reverbOn) AmountSlider(p)
        }
        if (home && p.spatialOn && convOn) {
            VSpace(10)
            Segmented(listOf("on" to "크로스피드", "off" to "끄고 비교"), if (spBypass) "off" else "on",
                { AppState.spatialBypass.value = it == "off" })
            VSpace(4)
            Hint("음량은 그대로 맞춰 둔 채 크로스피드만 빼서 들어요")
        }
        VSpace(6)
        if (p.spatialOn && !convOn) {
            Hint("⚠ 지금은 컨볼루션이 꺼져 있어서 안 걸려요.", C.Orange)
            TextButton({ ask = true }) { Text("컨볼루션 시작", color = C.Accent) }
        } else if (!home) {
            Hint("PC 에서 만든 HRTF 크로스피드(5128 머리 측정 기반)예요. 켜도 가운데 소리 음색은 그대로예요. " +
                "좌우 소리를 섞어야 해서 컨볼루션 모드에서만 걸려요." +
                if (p.hasReverb) " 리버브는 작은 방의 짧은 울림이에요 (켜도 음색은 그대로 맞춤)." else "")
        }
        if (convMsg.isNotEmpty()) Hint(convMsg, C.Red)
    }

    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("컨볼루션 모드로 바꿀까요?") },
            text = {
                Text(listOf(
                    "크로스피드는 좌우 소리를 섞어야 해서 컨볼루션(재생 소리 캡처) 모드에서만 걸려요.",
                    "",
                    "· 시작할 때마다 '화면·소리 캡처' 동의가 필요해요 (녹음 권한은 처음 한 번 — 마이크는 안 써요)",
                    "· 소리가 약 0.1초 늦게 나와요 (영상은 살짝 어긋날 수 있어요)",
                    "· 캡처를 막는 앱(스포티파이 등)은 크로스피드 없이 일반 EQ 로 나와요",
                    "· 원래 소리를 끄려면 DUMP 권한이 필요해요 (설정 → 진단)",
                ).joinToString("\n"), fontSize = 14.sp)
            },
            confirmButton = {
                TextButton({
                    ask = false; convMsg = ""
                    if (mode != "conv") AppState.setAttachMode("conv")
                    if (!p.spatialOn) AppState.upsert(p.copy(spatialOn = true))
                    startConv()
                }) { Text(if (mode == "conv") "시작" else "바꾸고 시작", color = C.Accent) }
            },
            dismissButton = { TextButton({ ask = false }) { Text("취소") } },
        )
    }
}

/** 리버브 양 0~100% (5% 단위). 놓을 때 저장 → 그때 리버브를 다시 계산(크로스페이드로 바뀜) */
@Composable
private fun AmountSlider(p: Profile) {
    var v by remember { mutableFloatStateOf(p.roomAmount.toFloat()) }
    LaunchedEffect(p.roomAmount) { v = p.roomAmount.toFloat() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("양", fontSize = 15.sp)
        Slider(
            value = v, onValueChange = { v = (it / 5).roundToInt() * 5f },
            onValueChangeFinished = { if (v.toDouble() != p.roomAmount) AppState.upsert(p.copy(reverbAmount = v.toDouble())) },
            valueRange = 0f..100f, steps = 19, modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent),
        )
        Text("${v.roundToInt()}%", fontSize = 15.sp)
    }
    if (v < 0.5f) Hint("0% 는 리버브를 끈 것과 같아요")
}
