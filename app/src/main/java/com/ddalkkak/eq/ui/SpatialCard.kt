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
import com.ddalkkak.eq.engine.SpatialFx
import kotlin.math.roundToInt

/**
 * HRTF 크로스피드 · 리버브 (앱에 내장, 측정과 무관 → 프로필과 따로 켜고 조절하는 앱 설정).
 * 좌우를 섞어야 해서 컨볼루션(Shizuku) 모드에서만 걸림 → 켤 때 컨볼루션이 아니면 안내하고 바꿔서 시작.
 * 컨볼루션이 끝나면(서비스가 멈추거나 Shizuku 가 꺼짐) 크로스피드도 꺼짐.
 */
@Composable
fun SpatialCard() {
    if (SpatialFx.model == null) return
    val spatialOn by AppState.spatialOn.collectAsState()
    val reverbOn by AppState.reverbOn.collectAsState()
    val convOn by AppState.convRunning.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    var ask by remember { mutableStateOf(false) }
    var convMsg by remember { mutableStateOf("") }
    // 컨볼루션을 못 열면(Shizuku 꺼짐 등) 크로스피드도 끔
    val startConv = rememberConvStarter { convMsg = it; AppState.setSpatialOn(false) }

    fun setOn(on: Boolean) {
        if (on && !convOn) { ask = true; return }
        AppState.setSpatialOn(on)
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HRTF 크로스피드", fontSize = 16.sp)
                Hint("앞 ±${"%.0f".format(SpatialFx.angle)}° 스피커로 듣는 느낌 · 음색은 그대로")
            }
            Switch(spatialOn, { setOn(it) }, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
        }
        VSpace(6)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("리버브 추가", fontSize = 16.sp, modifier = Modifier.weight(1f),
                color = if (spatialOn) Color.Unspecified else C.Gray)
            Switch(reverbOn, { AppState.setReverbOn(it) }, enabled = spatialOn,
                colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
        }
        if (spatialOn && reverbOn) AmountSlider()
        if (spatialOn) { VSpace(6); HeadSettings() }
        VSpace(6)
        More {
            Hint("5128 머리 측정 HRTF 로 만든 크로스피드예요. 헤드폰 측정·EQ 와 상관없는 고정 필터라 어떤 프로필에서든 똑같이 걸려요. " +
                "켜도 가운데 소리의 음색·크기는 그대로예요. 머리 크기를 맞추면 좌우 소리가 귀에 붙거나 너무 퍼지지 않게 고를 수 있어요. " +
                "섞여서 커지는 소리는 끝의 리미터가 넘칠 때만 살짝 줄여요 (음량을 미리 내리지 않음). 리버브는 작은 방의 짧은 울림이에요 (켜도 음색은 그대로 맞춤). " +
                "좌우 소리를 섞어야 해서 컨볼루션 모드에서만 걸려요.")
        }
        if (convMsg.isNotEmpty()) { Hint(convMsg, C.Red); ShizukuStatus() }
    }

    if (ask) {
        AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text("컨볼루션 모드로 바꿀까요?") },
            text = {
                Text(listOf(
                    "크로스피드는 좌우 소리를 섞어야 해서 컨볼루션 모드에서만 걸려요. 안드로이드의 일반 EQ(앱 세션 · 전역)는 채널마다 따로만 처리해서 좌우를 섞을 수 없어요.",
                    "",
                    "· Shizuku 앱이 켜져 있어야 해요 (처음 한 번 권한 허용, 재부팅하면 Shizuku 에서 '시작'을 다시 — 그러면 컨볼루션·크로스피드가 이어서 켜져요)",
                    "· 소리가 약 0.1초 늦게 나와요 (영상은 살짝 어긋날 수 있어요)",
                ).joinToString("\n"), fontSize = 14.sp)
            },
            confirmButton = {
                TextButton({
                    ask = false; convMsg = ""
                    if (mode != "conv") AppState.setAttachMode("conv")
                    AppState.setSpatialOn(true)
                    startConv()
                }) { Text(if (mode == "conv") "시작" else "바꾸고 시작", color = C.Accent) }
            },
            dismissButton = { TextButton({ ask = false }) { Text("취소") } },
        )
    }
}

/** 리버브 양 0~100% (5% 단위). 놓을 때 저장 → 그때 리버브를 다시 계산(크로스페이드로 바뀜) */
@Composable
private fun AmountSlider() {
    val amount by AppState.reverbAmount.collectAsState()
    var v by remember { mutableFloatStateOf(amount.toFloat()) }
    LaunchedEffect(amount) { v = amount.toFloat() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("양", fontSize = 15.sp)
        Slider(
            value = v, onValueChange = { v = (it / 5).roundToInt() * 5f },
            onValueChangeFinished = { if (v.toDouble() != amount) AppState.setReverbAmount(v.toDouble()) },
            valueRange = 0f..100f, steps = 19, modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent),
        )
        Text("${v.roundToInt()}%", fontSize = 15.sp)
    }
    if (v < 0.5f) Hint("0% 는 리버브를 끈 것과 같아요")
}
