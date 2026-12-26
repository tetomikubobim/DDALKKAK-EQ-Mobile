package com.ddalkkak.eq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.Vital
import com.ddalkkak.eq.dsp.VitalSettings
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.DspKind
import com.ddalkkak.eq.engine.dspOverlap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/** 켰는데 달라지는 게 없거나 서로 반대로 작용할 때 알림 글 (PC dsp_page._vital_text 와 같은 조건) */
fun vitalWarning(v: VitalSettings, crossfeedOn: Boolean): String {
    val p = v.live()
    if (!v.anyOn) return "아래에서 쓸 항목을 켜 주세요. 켠 것만 걸려요."
    val out = ArrayList<String>()
    val filt = p.process > 0 && (p.midHiOn || p.bassOn) || p.lcGain > 0 || p.split      // Drive 가 키울 것
    if (p.drive != 0.0 && !filt) out += "Drive 는 Process 나 Intensity 를 올려야 걸려요."
    else if (!filt && p.expander == 0.0)
        out += "켠 항목의 값이 0 이라 아직 달라지는 게 없어요."
    if (p.expander > 0 && crossfeedOn) out += "크로스피드는 좌우를 섞고 Stereo Expander 는 넓혀서 서로 반대로 작용해요."
    return out.joinToString(" ")
}

/** Vital DSP: 전체 켜기 + 항목마다 켜기 · 값. 이름 · 범위 · 처음 값은 PC 와 같음 */
@Composable
fun VitalCard() {
    val on by AppState.vitalOn.collectAsState()
    val v by AppState.vital.collectAsState()
    val bypass by AppState.vitalBypass.collectAsState()
    val crossfeed by AppState.spatialOn.collectAsState()
    val deep by AppState.deepBass.collectAsState()
    val deepOn by AppState.deepBassOn.collectAsState()
    val tube by AppState.tube.collectAsState()
    val tubeOn by AppState.tubeOn.collectAsState()
    val over = remember(v, deep, deepOn, tube, tubeOn) { dspOverlap(DspKind.VITAL, v, deep.takeIf { deepOn }, tube.takeIf { tubeOn }) }
    fun set(change: (VitalSettings) -> VitalSettings) = AppState.setVital(change(AppState.vital.value))

    DspCard(DspKind.VITAL, on, "저음 · 선명함 · 좌우 넓이를 한꺼번에 다듬어요", "Process ${v.process.roundToInt()}" + (if (bypass) " · 빼고 듣는 중" else ""), v != VitalSettings.START, over) {
        VSpace(2)
        Segmented(listOf("on" to "Vital DSP", "off" to "빼고 듣기"), if (bypass) "off" else "on", { AppState.vitalBypass.value = it == "off" })
        VSpace(4)
        val warn = vitalWarning(v, crossfeed)
        if (warn.isNotEmpty()) Hint(warn, C.Orange)

        Knob("Process", v.process, 0.0, 100.0, "Bass 와 Mid-Hi Tune 을 얼마나 세게 걸지 정해요. 올리면 중역이 내려가고 고음이 살아나서 또렷해져요. " +
            "원본 기기처럼 20 까지는 거의 안 걸리고 80 이면 다 걸려요. 많이 올리면 소리가 얇아질 수 있어요.", v.bassOn || v.midHiOn) { x -> set { it.copy(process = x) } }

        Part("Bass", v.bassOn) { x -> set { it.copy(bassOn = x) } }
        Segmented(listOf("one" to "Bass 하나로", "split" to "Split Bass"), if (v.split) "split" else "one", { x -> if (v.bassOn) set { it.copy(split = x == "split") } })
        if (v.split) {
            Knob("Soft Bass", v.soft, 0.0, 100.0, "앞에서 먼저 걸리는 깊은 저음이에요. 50 을 넘기면 조금씩만 더 커져요. Process 와 상관없이 걸리고, 세기는 Drive 를 따라가요. " +
                "Bass Comp 는 여기엔 안 걸려요.", v.bassOn) { x -> set { it.copy(soft = x) } }
            Knob("Tight Bass", v.tight, 0.0, 100.0, "짧고 단단한 저음이에요. 세기는 Process 를 따라가요. 둘 다 올리면 저음이 아주 커질 수 있어요.", v.bassOn) { x -> set { it.copy(tight = x) } }
        } else Knob("느낌", v.bass, -100.0, 100.0, "왼쪽(Soft)은 깊고 풍성하게, 오른쪽(Tight)은 짧고 단단하게 (조금만 돌리면 오히려 줄어요). Soft 12 가 원래 저음과 비슷하고, 0 은 킥이 얇아져요. " +
            "세기는 Process 를 따라가요.", v.bassOn, text = ::bassText) { x -> set { it.copy(bass = x) } }
        Knob("Bass Comp", v.bassComp, 0.0, 100.0, "Bass 로 키운 저음이 너무 커질 때만 눌러서 고르게 해요. 작은 저음과 고음은 그대로예요. " +
            "보통 10~30 으로 써요. 50 을 넘기면 Bass 로 키운 저음이 거의 사라져요.",
            v.bassOn) { x -> set { it.copy(bassComp = x) } }

        Part("Mid-Hi Tune", v.midHiOn) { x -> set { it.copy(midHiOn = x) } }
        Knob("시작", v.midHi, 1000.0, 22000.0, "고음을 어디서부터 살릴지 정해요. 낮추면 목소리부터 넓게 밝아지고, 높이면 맨 위 고음만 살아나요. " +
            "보통 2~8 kHz 로 써요. 10 kHz 를 넘기면 고음이 오히려 줄어요. 세기는 Process 를 따라가요.", v.midHiOn, log = true, text = ::hzText) { x -> set { it.copy(midHi = x) } }

        Part("LC-EQ", v.lcOn) { x -> set { it.copy(lcOn = x) } }
        Knob("주파수", v.lcFreq, 2000.0, 20000.0, "이 위의 고음을 키워요. 얼마나 키울지는 Intensity 로 정해요. 원본 기기는 2.4~3.4 kHz 만 움직여요.", v.lcOn, log = true, text = ::hzText) { x -> set { it.copy(lcFreq = x) } }
        Knob("Intensity", v.lcGain, 0.0, 100.0, "고음을 얼마나 키울지 정해요 (최대 약 7 dB). 60 까지는 조금씩, 그 위로는 빨리 커져요. 0 이면 LC-EQ 가 안 걸려요.", v.lcOn) { x -> set { it.copy(lcGain = x) } }

        Part("Stereo Expander", v.expanderOn) { x -> set { it.copy(expanderOn = x) } }
        Knob("넓이", v.expander, 0.0, 100.0, "좌우로 벌어진 소리를 키워서 무대를 넓혀요. 가운데 있는 보컬은 그대로예요.", v.expanderOn) { x -> set { it.copy(expander = x) } }

        Part("Drive", v.harmonicsOn) { x -> set { it.copy(harmonicsOn = x) } }
        Knob("크기", v.drive, -100.0, 100.0, "필터로 들어가는 소리 크기예요. 올리면 Bass · Mid-Hi Tune · LC-EQ 가 한꺼번에 진하게 걸리고 Bass Comp 도 더 세게 눌러요. " +
            "내리면 원음에 가까워져요. Split Bass 를 켜면 Soft 쪽에만 걸려요.", v.harmonicsOn, text = ::driveText) { x -> set { it.copy(drive = x) } }

        VSpace(4)
        // 켜고 끈 것은 그대로, 값만 처음으로
        val d = VitalSettings(harmonicsOn = v.harmonicsOn, bassOn = v.bassOn, midHiOn = v.midHiOn, lcOn = v.lcOn, expanderOn = v.expanderOn)
        ResetButton(v != d) { AppState.setVital(d) }
        More {
            Hint("켜도 전체 소리 크기는 비슷하게 맞춰요. 측정에 맞춘 소리에서 일부러 벗어나는 기능이에요. " +
                "만료된 특허(US 7,352,872)의 구조를 따라 직접 만든 것이라 원본 기기와 똑같은 소리는 아니에요. PC 딸깍 EQ 와 값이 같으면 소리도 같아요.")
        }
    }
}

private fun bassText(v: Double) = v.roundToInt().let { if (it == 0) "0" else "${if (it < 0) "Soft" else "Tight"} ${abs(it)}" }
private fun driveText(v: Double) = if (v.roundToInt() == 0) "0 dB" else "%+.1f dB".format(Vital.driveDb(v))
internal fun hzText(v: Double) = "%.1f kHz".format(v / 1000)

/** 항목 이름 + 켜기 */
@Composable
private fun Part(name: String, on: Boolean, onChange: (Boolean) -> Unit) {
    HorizontalDivider(Modifier.padding(top = 6.dp), color = C.Line)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, fontSize = 15.sp, modifier = Modifier.weight(1f), color = if (on) Color.Unspecified else C.Gray)
        Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
    }
}

/** 값 하나: 이름(누르면 설명) · 슬라이더 · 숫자. 끄는 중에도 0.2초 멈추면 소리에 반영 */
@Composable
internal fun Knob(name: String, value: Double, lo: Double, hi: Double, tip: String, enabled: Boolean, log: Boolean = false,
                 text: (Double) -> String = { "${it.roundToInt()}" }, onSet: (Double) -> Unit) {
    fun pos(x: Double) = (if (log) ln(x / lo) / ln(hi / lo) else (x - lo) / (hi - lo)).toFloat()
    fun at(p: Float) = if (log) (lo * (hi / lo).pow(p.toDouble()) / 100).roundToInt() * 100.0 else (lo + (hi - lo) * p).roundToInt().toDouble()
    var p by remember { mutableFloatStateOf(pos(value)) }
    var dragging by remember { mutableStateOf(false) }
    var showTip by remember { mutableStateOf(false) }
    val send by rememberUpdatedState(onSet)
    LaunchedEffect(value) { if (!dragging) p = pos(value) }
    LaunchedEffect(p) { if (dragging) { kotlinx.coroutines.delay(200); send(at(p)) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("$name ⓘ", fontSize = 14.sp, color = if (enabled) C.Text2 else C.Gray,
            modifier = Modifier.width(108.dp).clickable { showTip = !showTip }.padding(vertical = 8.dp))
        Slider(p, { dragging = true; p = it }, onValueChangeFinished = { dragging = false; send(at(p)) }, enabled = enabled,
            modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent))
        Text(text(at(p)), fontSize = 14.sp, textAlign = TextAlign.End, color = if (enabled) Color.Unspecified else C.Gray, modifier = Modifier.width(68.dp))
    }
    if (showTip) Hint(tip, modifier = Modifier.padding(bottom = 6.dp))
}
