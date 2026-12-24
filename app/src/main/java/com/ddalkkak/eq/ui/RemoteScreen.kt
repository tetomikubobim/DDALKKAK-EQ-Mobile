package com.ddalkkak.eq.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.ddalkkak.eq.R
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.link.PcRemote
import com.ddalkkak.eq.link.RemoteState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** '리모컨' 탭: PC 의 재생 · 볼륨 · 모드. PC 와 연결(QR)한 사람에게만 보이고, 화면이 보이는 동안만 PC 와 통신함 */
@Composable
fun RemoteScreen(modifier: Modifier) {
    val owner = LocalLifecycleOwner.current
    val on by AppState.remoteOn.collectAsState()
    if (on) {
        LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { PcRemote.run() } }
        DisposableEffect(Unit) { onDispose { PcRemote.leave() } }
    }
    val pairing by AppState.pairing.collectAsState()
    val state by PcRemote.state.collectAsState()
    val error by PcRemote.error.collectAsState()
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LargeTitle("리모컨", Modifier.weight(1f))
            Switch(on, AppState::setRemoteOn, Modifier.padding(end = 20.dp).semantics { contentDescription = "리모컨" },
                colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
        }
        Hint(pairing?.let { it.pcName.ifBlank { "PC" } }.orEmpty(), modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp))
        val s = state
        if (!on) {
            Card {
                Text("리모컨이 꺼져 있어요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Hint("볼륨 버튼은 폰 볼륨을 바꿔요. PC 를 다시 조절하려면 오른쪽 위 스위치를 켜 주세요.")
            }
        } else if (s == null) {
            Card {
                Text(if (error.isEmpty()) "PC 찾는 중…" else "PC 와 연결이 안 돼요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                if (error.isNotEmpty()) Hint(error)
            }
        } else {
            NowCard(s)
            VolumeCard(s.volume)
            ModeCard(s.modes)
        }
        VSpace(24)
    }
}

@Composable
private fun NowCard(s: RemoteState) {
    val n = s.now
    Card {
        if (n == null) {
            Text(if (s.wait) "확인하는 중…" else "PC 에서 재생 중인 곡이 없어요", fontSize = 16.sp)
            return@Card
        }
        val cover by PcRemote.cover.collectAsState()
        val c = cover?.takeIf { it.first == n.cover }
        val pic = remember(c?.first) { c?.second?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (pic != null) {
                Image(pic, null, Modifier.widthIn(max = 240.dp).fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
                VSpace(12)
            }
            Text(n.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            if (n.artist.isNotEmpty()) Text(n.artist, fontSize = 14.sp, color = C.Text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (n.duration > 0) SeekBar(s, n)
        Row(Modifier.widthIn(max = 380.dp).fillMaxWidth().align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(PcRemote::shuffle, Modifier.size(48.dp), enabled = n.canShuffle) {
                Icon(painterResource(R.drawable.ic_shuffle), if (n.shuffle) "셔플 끄기" else "셔플 켜기", tint = keyTint(n.canShuffle, n.shuffle))
            }
            IconButton(PcRemote::prev, Modifier.size(56.dp), enabled = n.canPrev) { Icon(painterResource(R.drawable.ic_prev), "이전 곡", Modifier.size(32.dp)) }
            Box(Modifier.size(64.dp).clip(CircleShape).background(if (n.canToggle) C.Accent else C.Fill).clickable(enabled = n.canToggle) { PcRemote.toggle() },
                contentAlignment = Alignment.Center) {
                Icon(painterResource(if (n.playing) R.drawable.ic_pause else R.drawable.ic_play), if (n.playing) "일시정지" else "재생",
                    Modifier.size(34.dp), tint = if (n.canToggle) Color.White else C.Text2)
            }
            IconButton(PcRemote::next, Modifier.size(56.dp), enabled = n.canNext) { Icon(painterResource(R.drawable.ic_next), "다음 곡", Modifier.size(32.dp)) }
            IconButton(PcRemote::repeat, Modifier.size(48.dp), enabled = n.nextRepeat != null) {
                Icon(painterResource(if (n.repeat == "one") R.drawable.ic_repeat_one else R.drawable.ic_repeat),
                    when (n.repeat) { "one" -> "한 곡 반복"; "all" -> "전체 반복"; else -> "반복 꺼짐" }, tint = keyTint(n.nextRepeat != null, n.repeat != "off"))
            }
        }
    }
}

/** 셔플 · 반복 단추 색: 켜짐 = 강조색, 재생 앱이 안 되면 흐리게 */
private fun keyTint(can: Boolean, on: Boolean) = if (!can) C.Text2.copy(alpha = 0.35f) else if (on) C.Accent else C.Text2

@Composable
private fun SeekBar(s: RemoteState, n: RemoteState.Now) {
    var tick by remember { mutableLongStateOf(System.nanoTime() / 1_000_000) }
    LaunchedEffect(n.playing) { while (true) { tick = System.nanoTime() / 1_000_000; if (!n.playing) break; delay(500) } }
    var drag by remember(n.title) { mutableStateOf<Float?>(null) }        // 끄는 동안은 PC 위치를 안 따라감
    val at = drag ?: s.position(maxOf(tick, s.at)).toFloat()
    Slider(at.coerceIn(0f, n.duration.toFloat()), { drag = it }, enabled = n.canSeek, valueRange = 0f..n.duration.toFloat(),
        onValueChangeFinished = { drag?.let { PcRemote.seek(it.toDouble()) }; drag = null })
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(clock(at.toDouble()), fontSize = 12.sp, color = C.Text2)
        Text(clock(n.duration), fontSize = 12.sp, color = C.Text2)
    }
}

/** 초 → 3:07 · 1:02:03 */
internal fun clock(sec: Double): String {
    val t = sec.coerceAtLeast(0.0).toInt()
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
}

@Composable
private fun VolumeCard(v: RemoteState.Volume?) {
    SectionLabel("PC 볼륨")
    Card {
        if (v == null) { Hint("이 장치의 볼륨은 읽을 수 없어요"); return@Card }
        if (v.device.isNotEmpty()) Hint(v.device)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ PcRemote.mute(!v.mute) }) {
                Icon(painterResource(if (v.mute) R.drawable.ic_mute else R.drawable.ic_volume), if (v.mute) "음소거 풀기" else "음소거",
                    tint = if (v.mute) C.Red else C.Text)
            }
            Slider(v.level.toFloat(), { PcRemote.volume(it.roundToInt()) }, Modifier.weight(1f), valueRange = 0f..100f)
            Text("${v.level}", fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 36.dp))
        }
        Hint("이 화면에서는 폰의 볼륨 버튼으로도 PC 볼륨이 바뀌어요. 폰으로 들을 때는 오른쪽 위 스위치를 끄세요.")
    }
}

@Composable
private fun ModeCard(m: RemoteState.Modes) {
    SectionLabel(if (m.where.isEmpty() || m.where == "모든 장치") "모드" else "모드 · ${m.where}")
    Card {
        if (m.list.isEmpty()) { Hint("PC 딸깍EQ 의 '모드' 탭에서 모드를 만들면 여기서 바꿀 수 있어요"); return@Card }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (x in m.list) {
                val on = x.id == m.on
                Text(x.name, fontSize = 15.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, color = if (on) C.Accent else C.Text,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) C.AccentSoft else C.Fill)
                        .clickable { if (!on) PcRemote.mode(x.id) }.padding(horizontal = 14.dp, vertical = 12.dp))
            }
        }
    }
}
