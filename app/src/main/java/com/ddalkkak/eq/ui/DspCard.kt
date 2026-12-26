package com.ddalkkak.eq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.DspKind
import com.ddalkkak.eq.engine.SpatialFx

/**
 * DSP 카드의 틀: 이름(누르면 접기 · 펴기) · 켜기 · ✕ 빼기. 켜고 펴 둔 동안만 content 가 보임.
 * summary: 접었을 때 보이는 값 · changed: 값을 바꿔 뒀는지 (뺄 때 값이 사라진다고 물어봄) · warn: 겹침 알림
 */
@Composable
fun DspCard(kind: DspKind, on: Boolean, about: String, summary: String, changed: Boolean, warn: String = "", content: @Composable ColumnScope.() -> Unit) {
    val foldedSet by AppState.dspFolded.collectAsState()
    val folded = kind in foldedSet
    var msg by remember { mutableStateOf("") }
    var ask by remember { mutableStateOf(false) }
    // 캡처를 못 열면(동의 안 함 등) 다시 끔
    val withConv = rememberDspStarter { msg = it; AppState.setDspOn(kind, false) }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("${kind.title} 빼기") },
        text = { Text("맞춰 둔 값도 처음으로 돌아가요. 잠깐 안 쓰는 거라면 스위치만 꺼도 돼요.", fontSize = 14.sp) },
        confirmButton = { TextButton({ ask = false; AppState.removeCard(kind) }) { Text("빼기", color = C.Red) } },
        dismissButton = { TextButton({ ask = false }) { Text("취소") } },
    )
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).then(if (on) Modifier.clickable { AppState.foldCard(kind, !folded) } else Modifier)) {
                Text(kind.title + if (!on) "" else if (folded) "  ▸" else "  ▾", fontSize = 16.sp)
                Hint(if (on && folded) summary else about)
            }
            Switch(on, { if (it) withConv { msg = ""; AppState.setDspOn(kind, true) } else AppState.setDspOn(kind, false) },
                colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            Box(Modifier.padding(start = 6.dp).size(40.dp).clip(CircleShape).clickable { if (changed) ask = true else AppState.removeCard(kind) }
                .semantics { contentDescription = "${kind.title} 빼기" }, contentAlignment = Alignment.Center) { Text("✕", fontSize = 15.sp, color = C.Text2) }
        }
        if (msg.isNotEmpty()) Hint(msg, C.Red)
        if (on && !folded) {
            if (warn.isNotEmpty()) Hint(warn, C.Orange, Modifier.padding(top = 4.dp))
            VSpace(4)
            content()
        }
    }
}

@Composable
fun ResetButton(changed: Boolean, onReset: () -> Unit) =
    TextButton(onReset, enabled = changed) { Text("값을 처음으로", color = if (changed) C.Accent else C.Gray) }

/** 아직 안 넣은 DSP 고르기: 하나도 없으면 목록이 바로 보이고, 있으면 '+ DSP 추가' 를 눌러서 */
@Composable
fun DspAdd(cards: List<DspKind>, onAdd: (DspKind) -> Unit) {
    val rest = DspKind.entries.filter { it !in cards && (it != DspKind.SPATIAL || SpatialFx.model != null) }
    var open by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var last by remember { mutableStateOf<DspKind?>(null) }
    val withConv = rememberDspStarter { msg = it; last?.let { k -> AppState.setDspOn(k, false) } }
    // 넣으면 바로 켬. 컨볼루션으로 바꾸기를 취소하면 카드만 꺼진 채로
    fun pick(k: DspKind) { open = false; msg = ""; last = k; AppState.addCard(k); onAdd(k); withConv { AppState.setDspOn(k, true) } }
    if (msg.isNotEmpty()) Hint(msg, C.Red, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
    if (rest.isEmpty()) return
    if (cards.isEmpty()) Card {
        Text("DSP 를 골라 넣으세요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Hint("누르면 바로 켜져요. 나중에 ✕ 로 뺄 수 있어요")
        DspMenu(rest, ::pick)
    } else OutlinedButton({ open = true }, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) { Text("+ DSP 추가", color = C.Accent) }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("DSP 추가") },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { DspMenu(rest, ::pick) } },
        confirmButton = { TextButton({ open = false }) { Text("닫기") } },
    )
}

@Composable
private fun DspMenu(kinds: List<DspKind>, onPick: (DspKind) -> Unit) {
    for (g in DspKind.GROUPS) {
        val mine = kinds.filter { it.group == g }
        if (mine.isEmpty()) continue
        Text(g, fontSize = 13.sp, color = C.Text2, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
        for (k in mine) Column(Modifier.padding(vertical = 3.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(C.Raised)
            .clickable { onPick(k) }.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(k.title, fontSize = 16.sp, color = C.Text)
            Hint(k.text)
        }
    }
}
