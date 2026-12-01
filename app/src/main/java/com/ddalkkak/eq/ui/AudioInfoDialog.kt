package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.AudioInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** '재생 중인 오디오 정보': 앱 → 출력 형식, EQ 적용 여부, 블루투스 코덱. '새로고침'으로 다시 읽음 */
@Composable
fun AudioInfoDialog(attached: Set<Int>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var tracks by remember { mutableStateOf<List<AudioInfo.Track>?>(null) }
    var codec by remember { mutableStateOf<AudioInfo.Codec?>(null) }
    var loading by remember { mutableStateOf(true) }
    val hasDump = AudioInfo.hasDump(ctx)
    val output = AppState.output.collectAsState().value
    LaunchedEffect(tick) {
        loading = true
        tracks = if (hasDump) withContext(Dispatchers.IO) { AudioInfo.tracks(ctx) } else null
        codec = if (hasDump) withContext(Dispatchers.IO) { AudioInfo.bluetoothCodec(ctx) } else null
        loading = false
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("재생 중인 오디오") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                KeyValue("출력 기기", output?.name ?: "-")
                if (output != null && output.type in BT_TYPES) {
                    val c = codec
                    when {
                        c != null -> {
                            KeyValue("블루투스 코덱", c.codec + if (c.detail.isNotBlank()) " · ${c.detail}" else "")
                            KeyValue("코덱 형식", "${c.rate} · ${c.bits}")
                        }
                        !hasDump -> Hint("블루투스 코덱도 DUMP 권한이 있어야 보여요.", C.Orange)
                        !loading -> Hint("블루투스 코덱을 읽지 못했어요.")
                    }
                }
                VSpace(8)
                when {
                    !hasDump -> Hint("재생 앱별 샘플레이트 · 비트 · EQ 적용 여부는 DUMP 권한이 있어야 보여요 (설정 → 진단의 안내 참고).", C.Orange)
                    loading -> Hint("읽는 중…")
                    tracks.isNullOrEmpty() -> Hint("지금 재생 중인 음악·영상이 없어요.")
                    else -> tracks!!.forEachIndexed { i, t ->
                        if (i > 0) HorizontalDivider(color = C.Line)
                        VSpace(4)
                        Text(appLabel(ctx, t.pkg) + if (t.state == "started") "  ▶ 재생 중" else "  ⏸ 일시정지",
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        KeyValue("앱이 내보내는 소리",
                            if (t.rate > 0) "${khz(t.rate)} · ${t.format} · ${if (t.channels == 1) "모노" else "${t.channels}채널"}" else "-")
                        t.output?.let { o ->
                            KeyValue("출력", "${khz(o.rate)} · ${o.halFormat} · ${o.device}")
                            if (t.rate > 0 && o.rate > 0 && t.rate != o.rate) Hint("${khz(t.rate)} → ${khz(o.rate)} 로 변환되어 나가요")
                        }
                        val eq = when {
                            t.pkg in AppState.excludedApps.value -> "제외한 앱"
                            AppState.attachMode.value == "global" -> if (0 in attached) "적용 중 (전역)" else "안 걸림"
                            t.session in attached -> if (AppState.convRunning.value) "적용 중 (컨볼루션)" else "적용 중"
                            else -> "안 걸림"
                        }
                        KeyValue("딸깍 EQ", eq, if (eq.startsWith("적용")) C.Green else C.Text2)
                        VSpace(4)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("닫기", color = C.Accent) } },
        dismissButton = { TextButton({ tick++ }) { Text("새로고침", color = C.Accent) } },
    )
}

private val BT_TYPES = setOf(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26 /* TYPE_BLE_HEADSET */, 27 /* BLE_SPEAKER */)

private fun khz(r: Int) = if (r % 1000 == 0) "${r / 1000}kHz" else "%.1fkHz".format(r / 1000.0)

private val Modifier = androidx.compose.ui.Modifier
