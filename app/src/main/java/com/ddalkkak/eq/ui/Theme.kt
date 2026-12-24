package com.ddalkkak.eq.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 밝게: PC 프로그램과 같은 톤 (app/ui/theme.py) — 흰 바탕 · 옅은 회색 카드 · 로즈 강조.
 * 어둡게: 다크 그레이 — 바탕 #121214 · 카드 #1E1E22 · 로즈를 조금 밝힌 #FF5A6E.
 * 값은 [dark] 에 따라 바뀜 (Compose 상태라 바꾸면 화면이 다시 그려짐).
 */
object C {
    var dark by androidx.compose.runtime.mutableStateOf(false)
    private fun pick(light: Long, dark: Long) = Color(if (this.dark) dark else light)

    val Bg get() = pick(0xFFFFFFFF, 0xFF121214)
    val Card get() = pick(0xFFF5F5F7, 0xFF1E1E22)
    val Fill get() = pick(0xFFEBEBEF, 0xFF2A2A30)
    /** 세그먼트에서 고른 칸 */
    val Raised get() = pick(0xFFFFFFFF, 0xFF3A3A42)
    val Line get() = pick(0xFFE3E3E8, 0xFF2E2E34)
    val Text get() = pick(0xFF1D1D1F, 0xFFEDEDF0)
    val Text2 get() = pick(0xFF6E6E73, 0xFF9A9AA2)
    /** 그래프 측정치 선 (밝게 = 거의 검정, 어둡게 = 거의 흰색) */
    val Ink get() = pick(0xFF111111, 0xFFE6E6EA)
    val Accent get() = pick(0xFFDD4B5C, 0xFFFF5A6E)
    val AccentSoft get() = pick(0xFFFAE3E6, 0xFF3B2026)
    val Green get() = pick(0xFF1E7F36, 0xFF3DD27A)
    val Orange get() = pick(0xFFB04F00, 0xFFFFA43A)
    val Red get() = pick(0xFFD70015, 0xFFFF5A4F)
    val Blue get() = pick(0xFF1F6FD1, 0xFF5AA2FF)
    val Gray get() = pick(0xFF8E8E93, 0xFF8E8E96)
}

private fun scheme(dark: Boolean) = if (!dark) lightColorScheme(
    primary = C.Accent, onPrimary = Color.White, primaryContainer = C.AccentSoft, onPrimaryContainer = C.Text,
    secondary = C.Accent, background = C.Bg, onBackground = C.Text, surface = C.Bg, onSurface = C.Text,
    surfaceVariant = C.Card, onSurfaceVariant = C.Text2, outline = C.Line, error = C.Red,
    surfaceContainer = C.Card, surfaceContainerHigh = C.Card, surfaceContainerHighest = C.Fill,
    secondaryContainer = C.AccentSoft, onSecondaryContainer = C.Text,
) else androidx.compose.material3.darkColorScheme(
    primary = C.Accent, onPrimary = Color.White, primaryContainer = C.AccentSoft, onPrimaryContainer = C.Text,
    secondary = C.Accent, onSecondary = Color.White, background = C.Bg, onBackground = C.Text, surface = C.Bg, onSurface = C.Text,
    surfaceVariant = C.Card, onSurfaceVariant = C.Text2, outline = C.Line, outlineVariant = C.Line, error = C.Red,
    surfaceContainerLowest = C.Bg, surfaceContainerLow = C.Card, surfaceContainer = C.Card, surfaceContainerHigh = C.Fill,
    surfaceContainerHighest = C.Fill, secondaryContainer = C.AccentSoft, onSecondaryContainer = C.Text,
)

@Composable
fun DdTheme(dark: Boolean, content: @Composable () -> Unit) {
    C.dark = dark
    MaterialTheme(colorScheme = androidx.compose.runtime.remember(dark) { scheme(dark) }, content = content)
}

@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
        fontSize = 32.sp, fontWeight = FontWeight.Bold, color = C.Text)
}

@Composable
fun SectionLabel(text: String) {
    Text(text, modifier = Modifier.padding(start = 32.dp, top = 20.dp, bottom = 6.dp),
        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = C.Text2)
}

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(C.Card)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun Hint(text: String, color: Color = C.Text2, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, fontSize = 13.sp, color = color, lineHeight = 18.sp)
}

@Composable
fun KeyValue(key: String, value: String, valueColor: Color = C.Text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(key, color = C.Text2, fontSize = 15.sp)
        Spacer(Modifier.width(12.dp))
        Text(value, color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Badge(text: String, color: Color = C.Accent) {
    Box(Modifier.clip(RoundedCornerShape(6.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text(text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun VSpace(h: Int = 8) = Spacer(Modifier.height(h.dp))

/** 눌러야 펼쳐지는 긴 안내 ('자세히 ▾') */
@Composable
fun More(label: String = "자세히", content: @Composable ColumnScope.() -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Text((if (open) "▴ " else "▾ ") + label, color = C.Accent, fontSize = 13.sp,
        modifier = Modifier.clickable { open = !open }.padding(vertical = 4.dp))
    if (open) Column(content = content)
}

/** 여러 개 중 하나 고르기 (iOS 세그먼트 느낌). */
@Composable
fun Segmented(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(C.Fill).padding(2.dp)) {
        for ((key, label) in options) {
            val on = key == selected
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                    .background(if (on) C.Raised else Color.Transparent)
                    .clickable { onSelect(key) }.padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 13.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = C.Text)
            }
        }
    }
}

fun fmtDb(v: Double, digits: Int = 1): String {
    val s = "%+.${digits}f".format(v)
    return if (s.trimStart('+', '-').all { it == '0' || it == '.' }) "0" else s
}

fun fmtHz(f: Double): String = if (f >= 1000) "%.${if (f % 1000 == 0.0) 0 else 1}fk".format(f / 1000) else "%.0f".format(f)

/** 카드 안 한 줄 메뉴: 제목 + 설명 + › (눌러서 들어가기) */
@Composable
fun ActionRow(title: String, desc: String? = null, color: Color = C.Text, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = color)
            if (desc != null) Text(desc, fontSize = 13.sp, color = C.Text2, lineHeight = 18.sp)
        }
        Text("›", fontSize = 22.sp, color = C.Gray, modifier = Modifier.padding(start = 8.dp))
    }
}

/** 글자 버튼: 기본 TextButton 은 안쪽 여백 때문에 글자가 카드 글자보다 들어가 보여서, 여백을 줄여 왼쪽 줄을 맞춤 */
@Composable
fun TextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
               content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) =
    androidx.compose.material3.TextButton(onClick, modifier, enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp, vertical = 8.dp), content = content)

/** 지우기 전에 한 번 묻기 */
@Composable
fun ConfirmDialog(title: String, text: String, ok: String, onDismiss: () -> Unit, onOk: () -> Unit) =
    androidx.compose.material3.AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton({ onDismiss(); onOk() }) { Text(ok, color = C.Red) } },
        dismissButton = { TextButton(onDismiss) { Text("취소") } })

/** 앱이 화면에서 사라질 때 (홈으로 나감 · 다른 앱 · 화면 꺼짐) / 다시 보일 때 */
@Composable
fun OnAppHidden(onShow: () -> Unit = {}, onHide: () -> Unit) {
    val hide by androidx.compose.runtime.rememberUpdatedState(onHide)
    val show by androidx.compose.runtime.rememberUpdatedState(onShow)
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_STOP) hide() else if (e == androidx.lifecycle.Lifecycle.Event.ON_START) show()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
}

/** 카드 안 구분선 */
@Composable
fun Divider() = Box(Modifier.fillMaxWidth().height(1.dp).background(C.Line))
