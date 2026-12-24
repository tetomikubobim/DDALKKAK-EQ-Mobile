package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import kotlin.math.roundToInt

/** 디에서: 켜기 · 세기 · 주파수 (범위는 PC 화면과 같음). 늘 소리 전체에 */
@Composable
fun DeEsserCard() {
    val on by AppState.deesserOn.collectAsState()
    val s by AppState.deesser.collectAsState()
    var msg by remember { mutableStateOf("") }
    val withConv = rememberDspStarter { msg = it; AppState.setDeesserOn(false) }
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("디에서", fontSize = 16.sp)
                Hint("고음이 튀는 순간만 줄여요")
            }
            Switch(on, { if (it) withConv { msg = ""; AppState.setDeesserOn(true) } else AppState.setDeesserOn(false) },
                colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
        }
        if (msg.isNotEmpty()) Hint(msg, C.Red)
        if (!on) return@Card
        VSpace(4)
        Knob("세기", s.amount.toDouble(), 0.0, 100.0, "올릴수록 덜 튀는 소리까지, 더 많이 줄여요. 너무 올리면 발음이 뭉개지고 심벌이 어두워져요. 0 이면 안 걸려요.",
            true) { x -> AppState.setDeesser(AppState.deesser.value.copy(amount = x.roundToInt())) }
        Knob("주파수", s.freq.toDouble(), 4000.0, 10000.0, "쏘는 소리가 있는 곳이에요. 남자 목소리는 5~6 kHz, 여자 목소리는 7~8 kHz 쯤이에요.",
            true, log = true, text = ::hzText) { x -> AppState.setDeesser(AppState.deesser.value.copy(freq = x.roundToInt())) }
        More {
            Hint("쏘는 'ㅅ' · 'ㅊ' 이나 따가운 심벌 같은 소리예요. EQ 로 늘 깎는 것과 달리 나머지 순간의 고음은 그대로예요. " +
                "Vital DSP 뒤에 걸려서 거기서 커진 고음도 잡아요.")
        }
    }
}
