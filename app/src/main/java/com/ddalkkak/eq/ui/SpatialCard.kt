package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
 * 좌우를 섞어야 해서 컨볼루션(재생 캡처) 모드에서만 걸림 → 켤 때 컨볼루션이 아니면 안내하고 바꿔서 시작.
 * 캡처가 끝나면(서비스가 멈추거나 사용자가 닫음) 크로스피드도 꺼짐.
 */
@Composable
fun SpatialCard() {
    if (SpatialFx.model == null) return
    val spatialOn by AppState.spatialOn.collectAsState()
    val reverbOn by AppState.reverbOn.collectAsState()
    var convMsg by remember { mutableStateOf("") }
    // 캡처를 못 열면(동의 안 함 등) 크로스피드도 끔
    val withConv = rememberDspStarter { convMsg = it; AppState.setSpatialOn(false) }

    fun setOn(on: Boolean) {
        if (on) withConv { convMsg = ""; AppState.setSpatialOn(true) } else AppState.setSpatialOn(false)
    }

    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HRTF 크로스피드", fontSize = 16.sp)
                Hint("앞 ±${"%.0f".format(SpatialFx.angle)}° 스피커로 듣는 느낌")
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
        VSpace(6)
        More {
            Hint("5128 머리 측정 HRTF 로 만든 크로스피드예요. 헤드폰 측정·EQ 와 상관없는 고정 필터라 어떤 프로필에서든 똑같이 걸려요. " +
                "스피커로 들을 때와 비슷하게 바뀌어요: 가운데 소리는 거의 그대로지만 1.6 kHz 근처가 좁게 파이고, 좌우로 넓게 퍼진 소리는 중저음이 조금 얇아져요. 리버브는 작은 방의 짧은 울림이에요. " +
                "좌우 소리를 섞어야 해서 컨볼루션 모드에서만 걸려요.")
        }
        if (convMsg.isNotEmpty()) Hint(convMsg, C.Red)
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
