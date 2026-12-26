package com.ddalkkak.eq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.DspCurve
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.SpatialFx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 켠 DSP 가 소리를 어떻게 바꾸는지 (지금 들리는 것 기준: 빼고 듣는 중이면 뺀 곡선). 곡선이 있는 DSP 가 꺼져 있으면 안 보임 */
@Composable
fun DspGraph() {
    val vitalOn by AppState.vitalOn.collectAsState()
    val vital by AppState.vital.collectAsState()
    val vitalBypass by AppState.vitalBypass.collectAsState()
    val deepOn by AppState.deepBassOn.collectAsState()
    val deep by AppState.deepBass.collectAsState()
    val tubeOn by AppState.tubeOn.collectAsState()
    val tube by AppState.tube.collectAsState()
    val spatialOn by AppState.spatialOn.collectAsState()
    val spatialBypass by AppState.spatialBypass.collectAsState()
    val reverbOn by AppState.reverbOn.collectAsState()
    val amount by AppState.reverbAmount.collectAsState()
    var res by remember { mutableStateOf<DspCurve.Result?>(null) }
    var tip by remember { mutableStateOf(false) }
    if (!vitalOn && !spatialOn && !deepOn && !tubeOn) return
    LaunchedEffect(vitalOn, vital, vitalBypass, deepOn, deep, tubeOn, tube, spatialOn, spatialBypass, reverbOn, amount) {
        res = withContext(Dispatchers.Default) {
            val m = SpatialFx.model.takeIf { spatialOn && !spatialBypass }
            val rv = if (m != null && SpatialFx.reverbActive(reverbOn, amount)) runCatching { SpatialFx.reverbIrs(amount) }.getOrNull() else null
            DspCurve.measure(vital.takeIf { vitalOn && !vitalBypass }, m, rv, deep.takeIf { deepOn }, tube.takeIf { tubeOn })
        }
    }
    val r = res
    val curves = if (r == null) emptyList() else listOfNotNull(
        r.cross?.let { Curve(DspCurve.FREQ, it, C.Blue.copy(alpha = 0.6f), 1.2f, true, "반대쪽으로 (왼→오)") },
        r.cross?.let { Curve(DspCurve.FREQ, r.same, C.Gray, 1.2f, false, "같은 쪽 (왼→왼)") },
        Curve(DspCurve.FREQ, r.center, C.Accent, 2.4f, false, if (r.cross == null) "DSP 곡선" else "가운데 소리 (보컬 등)")).reversed()
    Card {
        FrGraph(curves, Modifier.height(150.dp), span = 30.0)
        Row {
            androidx.compose.foundation.layout.Box(Modifier.weight(1f)) { Legend(curves) }
            Text("ⓘ", fontSize = 14.sp, color = C.Text2, modifier = Modifier.clickable { tip = !tip }.padding(horizontal = 8.dp, vertical = 4.dp))
        }
        if (tip) Hint("켠 DSP 만의 곡선이에요 (EQ 는 빼고). Bass Comp · Drive · 진공관의 따뜻함 · 디에서는 소리에 따라 달라져서 여기엔 안 보여요. " +
            "크로스피드를 켜면 굵은 선이 가운데 소리예요. 얇은 두 선은 왼쪽에만 있는 소리가 두 귀로 나뉘는 양이라, 내려간 만큼 다른 귀로 가요. 굵은 선이 1.6 kHz 근처에서 파이는 건 스피커 소리가 두 귀에 시간차로 닿을 때 생기는 것과 같아요.")
    }
}
