package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.HeadTest
import com.ddalkkak.eq.engine.HeadTest.Pick
import com.ddalkkak.eq.engine.HeadTest.Stage
import com.ddalkkak.eq.engine.SpatialFx
import com.ddalkkak.eq.engine.TestPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val WIDTH_NAMES = listOf("-2" to "작게2", "-1" to "작게1", "0" to "보통", "1" to "크게1", "2" to "크게2")
private val SHADOW_NAMES = listOf("-2" to "또렷2", "-1" to "또렷1", "0" to "보통", "1" to "섞임1", "2" to "섞임2")

private fun nameOf(list: List<Pair<String, String>>, v: Int) = list.first { it.first == v.toString() }.second

/**
 * 크로스피드 머리 크기 (앱 설정, PC 프로필의 width/shadow 와 같은 값).
 *  - 머리 너비: 반대쪽 귀까지 소리가 닿는 시간 (한 칸 = 48kHz 한 샘플 ≈ 21µs)
 *  - 좌우 분리: 반대쪽 귀로 새는 소리 크기 (한 칸 1.5dB, 또렷 = 덜 섞임)
 * 바꿔도 가운데 소리의 음색·크기는 그대로 (PC 가 모델마다 center 를 다시 맞춤).
 */
@Composable
fun HeadSettings() {
    val head by AppState.head.collectAsState()
    var fit by remember { mutableStateOf(false) }
    Row {
        Column(Modifier.weight(1f)) {
            Text("머리 크기", fontSize = 15.sp)
            Hint("너비 ${nameOf(WIDTH_NAMES, head.first)} · 좌우 ${nameOf(SHADOW_NAMES, head.second)}")
        }
        OutlinedButton({ fit = true }) { Text("듣고 맞추기", color = C.Accent) }
    }
    More("직접 고르기") {
        Hint("머리 너비 — 한쪽 소리가 귀에 붙어 들리면 크게, 너무 멀면 작게")
        Segmented(WIDTH_NAMES, head.first.toString(), { AppState.setHead(it.toInt(), head.second) })
        VSpace(6)
        Hint("좌우 분리 — 가운데 소리가 가장 앞(머리 밖)에 맺히는 쪽으로")
        Segmented(SHADOW_NAMES, head.second.toString(), { AppState.setHead(head.first, it.toInt()) })
        VSpace(4)
        Hint("바꿔도 가운데 소리의 음색·크기는 그대로예요. PC 프로필의 '머리'·'좌우'와 같은 값이에요.")
    }
    if (fit) HeadFitDialog(head) { fit = false }
}

/** 듣고 고르기: 1번(지금) · 2번(한 칸 옆)을 번갈아 들려주고 고름 → 끝나면 저장 */
@Composable
private fun HeadFitDialog(start: Pair<Int, Int>, onClose: () -> Unit) {
    val test = remember { HeadTest(start.first, start.second) }
    var tick by remember { mutableIntStateOf(0) }          // 고를 때마다 새 소리
    var stage by remember { mutableStateOf(test.stage) }
    val player = remember { TestPlayer() }
    var bStart by remember { mutableDoubleStateOf(1.0) }
    var len by remember { mutableDoubleStateOf(3.0) }
    var now by remember { mutableIntStateOf(0) }           // 지금 나오는 쪽 (1, 2, 0 = 쉼)
    DisposableEffect(Unit) {
        AppState.active?.let { player.setFilters(it.filters, it.preamp) }
        player.start()
        onDispose { player.stop() }
    }
    LaunchedEffect(tick) {
        if (test.stage == Stage.DONE) return@LaunchedEffect
        val (aw, ash) = test.pairA(); val (bw, bsh) = test.pairB()
        val ma = SpatialFx.model(aw, ash) ?: return@LaunchedEffect
        val mb = SpatialFx.model(bw, bsh) ?: return@LaunchedEffect
        val (x, b, l) = withContext(Dispatchers.Default) { HeadTest.pair(ma, mb, centre = test.stage == Stage.SHADOW) }
        bStart = b; len = l
        player.setStereoSource("head$tick", x)
    }
    LaunchedEffect(Unit) {
        while (true) {
            val p = player.positionSec.mod(len)
            val pulse = HeadTest.PULSES * HeadTest.PULSE_S + (HeadTest.PULSES - 1) * HeadTest.PULSE_GAP_S
            now = when { p < pulse -> 1; p >= bStart && p < bStart + pulse -> 2; else -> 0 }
            delay(50)
        }
    }
    fun pick(p: Pick) {
        test.pick(p)
        stage = test.stage
        if (test.stage == Stage.DONE) {
            AppState.setHead(test.width, test.shadow)
            onClose()
        } else tick++
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (stage == Stage.SHADOW) "1/2 · 좌우 분리" else "2/2 · 머리 너비") },
        text = {
            Column {
                Text(
                    if (stage == Stage.SHADOW) "가운데 소리가 나요. 어느 쪽이 더 앞에(머리 밖에) 또렷이 맺혀요?"
                    else "왼쪽 소리만 나요. 어느 쪽이 귀에 덜 붙고 왼쪽 앞 스피커에서 나는 것처럼 들려요?",
                    fontSize = 15.sp,
                )
                VSpace(10)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (k in 1..2) Text("${k}번", fontSize = 18.sp,
                        fontWeight = if (now == k) FontWeight.Bold else FontWeight.Normal,
                        color = if (now == k) C.Accent else C.Text2)
                }
                VSpace(10)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    OutlinedButton({ pick(Pick.A) }) { Text("1번", color = C.Accent) }
                    OutlinedButton({ pick(Pick.SAME) }) { Text("차이 없음") }
                    OutlinedButton({ pick(Pick.B) }) { Text("2번", color = C.Accent) }
                }
                VSpace(8)
                Hint("헤드폰을 쓰고 평소 듣는 크기로. 1번 = 지금 값, 2번 = 한 칸 바꾼 값이에요. 잘 모르겠으면 '차이 없음'.")
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClose) { Text("그만") } },
    )
}
