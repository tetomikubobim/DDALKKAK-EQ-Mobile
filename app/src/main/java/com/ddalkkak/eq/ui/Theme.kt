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

/** PC 프로그램과 같은 톤 (app/ui/theme.py): 흰 바탕 · 옅은 회색 카드 · 로즈 강조. */
object C {
    val Bg = Color(0xFFFFFFFF)
    val Card = Color(0xFFF5F5F7)
    val Fill = Color(0xFFEBEBEF)
    val Line = Color(0xFFE3E3E8)
    val Text = Color(0xFF1D1D1F)
    val Text2 = Color(0xFF6E6E73)
    val Accent = Color(0xFFDD4B5C)
    val AccentSoft = Color(0xFFFAE3E6)
    val Green = Color(0xFF1E7F36)
    val Orange = Color(0xFFB04F00)
    val Red = Color(0xFFD70015)
    val Blue = Color(0xFF1F6FD1)
    val Gray = Color(0xFF8E8E93)
}

private val scheme = lightColorScheme(
    primary = C.Accent, onPrimary = Color.White, primaryContainer = C.AccentSoft, onPrimaryContainer = C.Text,
    secondary = C.Accent, background = C.Bg, onBackground = C.Text, surface = C.Bg, onSurface = C.Text,
    surfaceVariant = C.Card, onSurfaceVariant = C.Text2, outline = C.Line, error = C.Red,
    surfaceContainer = C.Card, surfaceContainerHigh = C.Card, surfaceContainerHighest = C.Fill,
    secondaryContainer = C.AccentSoft, onSecondaryContainer = C.Text,
)

@Composable
fun DdTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
        fontSize = 32.sp, fontWeight = FontWeight.Bold, color = C.Text)
}

@Composable
fun SectionLabel(text: String) {
    Text(text.uppercase(), modifier = Modifier.padding(start = 32.dp, top = 18.dp, bottom = 6.dp),
        fontSize = 13.sp, color = C.Text2)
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
                    .background(if (on) Color.White else Color.Transparent)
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
