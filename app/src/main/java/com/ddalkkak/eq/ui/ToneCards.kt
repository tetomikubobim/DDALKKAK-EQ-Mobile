package com.ddalkkak.eq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.DeepBassSettings
import com.ddalkkak.eq.dsp.Tube
import com.ddalkkak.eq.dsp.TubeSettings
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.DspKind
import com.ddalkkak.eq.engine.dspOverlap
import kotlin.math.log10
import kotlin.math.roundToInt

private val DEEP_TEXT = mapOf(10 to "맨 밑의 울림만 커져요", 20 to "서브베이스까지 커져요", 40 to "킥 · 베이스까지 커져요")
private fun percent(v: Double) = "${v.roundToInt()}%"

/** 딥 베이스: 세기 + 어디까지 키울지 (값과 말은 PC 와 같음) */
@Composable
fun DeepBassCard() {
    val on by AppState.deepBassOn.collectAsState()
    val s by AppState.deepBass.collectAsState()
    val vital by AppState.vital.collectAsState()
    val vitalOn by AppState.vitalOn.collectAsState()
    val over = remember(s, vital, vitalOn) { dspOverlap(DspKind.DEEPBASS, vital.takeIf { vitalOn }, s, null) }
    DspCard(DspKind.DEEPBASS, on, "맨 밑의 저음이 묵직해져요", "${s.hz} Hz · ${s.amount}%", s != DeepBassSettings(), over) {
        Knob("세기", s.amount.toDouble(), 0.0, 100.0, "맨 밑의 저음을 얼마나 키울지 정해요. 100% 는 약 12 dB 예요.", true, text = ::percent) { x ->
            AppState.setDeepBass(AppState.deepBass.value.copy(amount = x.roundToInt())) }
        Segmented(DEEP_TEXT.keys.map { "$it" to "$it Hz" }, "${s.hz}", { AppState.setDeepBass(AppState.deepBass.value.copy(hz = it.toInt())) })
        Hint(DEEP_TEXT.getValue(s.hz), modifier = Modifier.padding(top = 6.dp))
        ResetButton(s != DeepBassSettings()) { AppState.resetDsp(DspKind.DEEPBASS) }
        More { Hint("중역과 고음은 그대로예요. 숫자가 클수록 더 높은 저음까지 커져요. 저음을 키운 만큼 넘치지 않게 전체 소리는 조금 작아져요.") }
    }
}

/** 딸깍 진공관: 따뜻함 · 또렷함 + 지금 소리의 왜곡 */
@Composable
fun TubeCard() {
    val on by AppState.tubeOn.collectAsState()
    val s by AppState.tube.collectAsState()
    val vital by AppState.vital.collectAsState()
    val vitalOn by AppState.vitalOn.collectAsState()
    val over = remember(s, vital, vitalOn) { dspOverlap(DspKind.TUBE, vital.takeIf { vitalOn }, null, s) }
    DspCard(DspKind.TUBE, on, "소리가 따뜻하고 도톰해져요", "따뜻함 ${s.warm} · 또렷함 ${s.clear}", s != TubeSettings(), over) {
        Knob("따뜻함", s.warm.toDouble(), 0.0, 100.0, "배음을 더해요 (주로 2차). 큰 소리는 부드럽게 눌려요. 30 안팎이 자연스럽고, 많이 올리면 거칠어지고 맨 위 고음이 살짝 어두워져요.",
            true, text = ::percent) { x -> AppState.setTube(AppState.tube.value.copy(warm = x.roundToInt())) }
        Knob("또렷함", s.clear.toDouble(), 0.0, 100.0, "음색(FR)만 바꿔요. 6 kHz 둘레를 넓게 올려서 윤곽이 또렷해져요. 이것만 켜면 배음은 안 생겨요. 많이 올리면 쏘는 소리가 나요.",
            true, text = ::percent) { x -> AppState.setTube(AppState.tube.value.copy(clear = x.roundToInt())) }
        Distortion(s)
        ResetButton(s != TubeSettings()) { AppState.resetDsp(DspKind.TUBE) }
        More { Hint("또렷함이 먼저 걸려요. 둘 다 올리면 배음도 더 늘어요. 왜곡 표시는 지금 소리가 얼마나 찌그러지는지 어림한 거예요. 노브를 돌려도 전체 소리 크기는 비슷하게 맞춰요.") }
    }
}

/** 왜곡 램프: 초록 · 주황 · 빨강 (소리가 안 나오면 보통 음악 크기로 어림) */
@Composable
private fun Distortion(s: TubeSettings) {
    val rms by AppState.convInputRms.collectAsState()
    val level by AppState.dspLevelDb.collectAsState()
    val live = rms > 1e-4f
    val pct = Tube.distortion(s, if (live) 20 * log10(rms.toDouble()) + level else Tube.USUAL_DB)
    val color = if (pct < Tube.LAMP_LOW) C.Green else if (pct < Tube.LAMP_HIGH) C.Orange else C.Red
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(8.dp))
        Text("왜곡 " + (if (pct < 10) "%.1f".format(pct) else "%.0f".format(pct)) + "%", fontSize = 14.sp)
        Spacer(Modifier.width(8.dp))
        Hint(if (live) "지금 소리" else "보통 음악일 때")
    }
}
