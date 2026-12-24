package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.Balance
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.EqEngine
import com.ddalkkak.eq.engine.NoisePlayer
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 좌우 밸런스: 모노 노이즈가 가운데서 들리게 한 대역씩 (PC 개인화 탭과 같은 방식).
 * 필터를 덧붙이지 않고 대역 값(balance)을 고쳐 씀 → 저장할 때 다시 피팅.
 */
@Composable
fun BalanceScreen(modifier: Modifier, id: String, onBack: () -> Unit) {
    val profiles by AppState.profiles.collectAsState()
    val enabled by AppState.enabled.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    val activeId by AppState.activeId.collectAsState()
    val p = profiles.firstOrNull { it.id == id } ?: run {
        androidx.compose.runtime.LaunchedEffect(Unit) { onBack() }   // 지워진 프로필
        return
    }

    val startMode = remember {
        when {
            "10k" in p.balance -> "detail10"
            p.balance.keys.any { it in listOf("250", "700", "2k", "3k", "6k") } || p.balance.isEmpty() -> "detail"
            else -> "fast"
        }
    }
    var bmode by remember { mutableStateOf(startMode) }
    val keys = Balance.MODES.getValue(bmode)
    var idx by remember { mutableIntStateOf(0) }
    if (idx >= keys.size) idx = keys.size - 1
    val key = keys[idx]
    val fc = Balance.BANDS.first { it.first == key }.second
    val v = Balance.bandValue(p.balance, key)

    val player = remember { NoisePlayer() }
    var playing by remember { mutableStateOf(false) }
    // 전역(세션 0) 모드로 켜 둔 동안은 거기서 이미 EQ 가 걸리니 자기 세션엔 안 붙임
    val viaGlobal = enabled && mode == "global"
    DisposableEffect(Unit) { onDispose { player.stop() } }
    OnAppHidden { if (playing) { player.stop(); playing = false } }       // 앱을 나가면 노이즈를 멈춤
    var askMode by remember { mutableStateOf<String?>(null) }              // 바꾸면 지워질 값이 있는 방식
    var askZero by remember { mutableStateOf(false) }
    fun dropFor(m: String) = Balance.BANDS.map { it.first }.filter { it in p.balance && it !in Balance.MODES.getValue(m) }
    fun setMode(m: String) {
        val drop = dropFor(m)
        bmode = m
        idx = 0
        if (drop.isNotEmpty()) AppState.upsert(p.copy(balance = p.balance - drop.toSet()))
    }
    LaunchedEffect(p, playing) {
        if (playing) player.update(EqEngine.render(p, true, false, false, layout = player.engine.layout))
    }
    LaunchedEffect(key) { player.setBand(fc) }

    fun setValue(x: Double) {
        AppState.upsert(p.copy(balance = p.balance + (key to x)))
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("좌우 밸런스", onBack)
        Card {
            Segmented(listOf("detail" to "자세히", "detail10" to "자세히 + 10k", "fast" to "빠르게"), bmode, { m ->
                if (dropFor(m).isEmpty()) setMode(m) else askMode = m
            })
            VSpace(6)
            Hint("모노 노이즈가 정가운데서 들리게 맞추고 '다음'. 왼쪽으로 쏠리면 오른쪽(+)으로. 큰 쪽을 깎기만 해서 클리핑은 없어요. " +
                "1k(채널 전체) 다음은 낮은 소리(250~700Hz)부터예요. 10k 는 다시 낄 때마다 흔들리는 대역이라 선택이에요.")
        }

        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${idx + 1}/${keys.size} · ${fmtHz(fc)}Hz" + if (key == "1k") " (채널 전체)" else "",
                    fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (p.balanceEdited) Badge("폰에서 고침", C.Orange) else if (p.balancePc.isNotEmpty()) Badge("PC 값", C.Text2)
            }
            VSpace(8)
            Text(
                when {
                    abs(v) < 0.01 -> "가운데"
                    v > 0 -> "오른쪽 +${"%.1f".format(v)} dB"
                    else -> "왼쪽 +${"%.1f".format(-v)} dB"
                } + if (key in p.balance) "" else " (이어짐)",
                fontSize = 16.sp, color = C.Text,
            )
            Slider(
                value = v.toFloat(), onValueChange = { setValue((it * 2).roundToInt() / 2.0) },
                valueRange = -Balance.LIMIT.toFloat()..Balance.LIMIT.toFloat(), steps = 15,
                colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent),
            )
            Row(Modifier.fillMaxWidth()) { Hint("◀ 왼쪽 크게"); Spacer(Modifier.weight(1f)); Hint("오른쪽 크게 ▶") }
            VSpace(8)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button({
                    if (playing) { player.stop(); playing = false }
                    else { player.setBand(fc); player.start(!viaGlobal, EqEngine.render(p, true, false, false, layout = player.engine.layout)); playing = true }
                }, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text(if (playing) "■ 정지" else "▶ 노이즈") }
                OutlinedButton({ if (idx > 0) idx-- }, enabled = idx > 0) { Text("◀ 이전") }
                OutlinedButton({
                    if (key !in p.balance) setValue(v)          // '다음' = 이 대역은 지금 값(가운데로 들림)으로 확정
                    if (idx < keys.size - 1) idx++ else { player.stop(); playing = false }
                }) { Text(if (idx < keys.size - 1) "다음 ▶" else "✔ 끝") }
            }
            if (viaGlobal && activeId != p.id) Hint("⚠ 전역 모드로 켜 둔 동안은 '사용 중인 프로필'로 들려요. 이 프로필을 사용 중으로 바꾸고 맞추세요.", C.Orange)
            val big = keys.filter { abs(Balance.bandValue(p.balance, it)) > Balance.WARN }
            if (big.isNotEmpty()) {
                VSpace(6)
                Hint("⚠ ${big.joinToString()} 좌우 차이가 ${Balance.WARN.toInt()}dB 넘어요. 착용을 다시 확인하고, 그래도 크면 청력 차이일 수 있어요 (청력 검사 추천).", C.Red)
            }
        }

        Card {
            Hint(keys.joinToString("  ") { k ->
                val x = Balance.bandValue(p.balance, k)
                "$k " + (if (abs(x) < 0.01) "0" else if (x > 0) "R%.1f".format(x) else "L%.1f".format(-x)) + (if (k in p.balance) "" else "·")
            } + "   (· = 아직 안 맞춤)")
            if (p.balanceEdited && p.balancePc.isNotEmpty()) {
                TextButton({ AppState.upsert(p.copy(balance = p.balancePc)) }) { Text("PC 값으로 되돌리기", color = C.Accent) }
            }
            if (p.balance.isNotEmpty()) {
                TextButton({ askZero = true }) { Text("전부 0 으로", color = C.Red) }
            }
        }
        VSpace(24)
    }
    askMode?.let { m ->
        val drop = dropFor(m)
        ConfirmDialog("맞춘 값이 지워져요", "이 방식에서는 ${drop.joinToString(" · ")} 대역을 쓰지 않아서, 맞춰 둔 값이 지워져요. 바꿀까요?",
            "지우고 바꾸기", { askMode = null }) { setMode(m) }
    }
    if (askZero) ConfirmDialog("전부 0 으로", "맞춘 좌우 밸런스 ${p.balance.size}개 대역을 모두 지울까요?", "지우기", { askZero = false }) {
        AppState.upsert(p.copy(balance = emptyMap()))
    }
}
