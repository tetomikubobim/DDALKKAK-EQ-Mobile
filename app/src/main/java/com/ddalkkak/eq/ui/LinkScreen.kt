package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.link.LinkClient
import com.ddalkkak.eq.model.Pairing
import com.ddalkkak.eq.model.Profile
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LinkScreen(modifier: Modifier, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pairing by AppState.pairing.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var statusColor by remember { mutableStateOf(C.Text2) }
    var pending by remember { mutableStateOf<Pair<LinkClient.Received, Profile>?>(null) }   // 폰에서 고친 내용 확인 (받은 것, 지금 폰 프로필)

    fun say(t: String, c: Color = C.Text2) { status = t; statusColor = c }

    fun finish(r: LinkClient.Received, keepExtras: Boolean = true) {
        val p = AppState.importReceived(r, keepExtras)
        say("✔ '${p.name}' 받았어요 (필터 ${p.filters.size}개" + (if (p.channels() != null) " · 좌우" else "") + ")", C.Text)
    }

    fun fetch(p: Pairing) {
        busy = true
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { LinkClient.fetch(p) { s -> scope.launch { say(s) } } }
                val now = AppState.profiles.value
                val incoming = Profile.fromBundle(r.bundle, r.pairing.pcId, now)
                val old = now.firstOrNull { it.id == incoming.id }
                when {
                    old != null && old.pcCreated == incoming.pcCreated && !old.filtersEdited && !old.balanceEdited -> {
                        AppState.setPairing(r.pairing)
                        say("이미 최신이에요 ('${old.name}')", C.Text)
                    }
                    old != null && (old.filtersEdited || old.balanceEdited || old.phoneExtras.isNotEmpty()) -> pending = r to old
                    else -> finish(r)
                }
            } catch (e: Exception) {
                say("⚠ " + (e.message ?: e.toString()), C.Red)
            } finally {
                busy = false
            }
        }
    }

    fun scan() {
        val opts = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(ctx, opts).startScan()
            .addOnSuccessListener { code ->
                try {
                    val p = LinkClient.parseQr(code.rawValue.orEmpty())
                    fetch(p)
                } catch (e: Exception) {
                    say("⚠ " + (e.message ?: "QR 을 읽지 못했어요"), C.Red)
                }
            }
            .addOnFailureListener { e -> say("⚠ QR 스캐너를 열지 못했어요: ${e.message}", C.Red) }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("PC 연결", onBack)
        val pr = pairing
        if (pr == null) {
            Card {
                Text("PC 와 페어링", fontSize = 17.sp)
                VSpace(4)
                Hint("PC 프로그램 → '폰으로 보정값 보내기'의 QR 을 찍어요 (같은 와이파이, 처음 한 번만)")
                VSpace(10)
                Button(::scan, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("QR 찍기") }
            }
        } else {
            Card {
                KeyValue("PC", pr.pcName.ifBlank { pr.pcId })
                KeyValue("주소", pr.hosts.firstOrNull()?.let { "$it:${pr.port}" } ?: "-")
                VSpace(10)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ fetch(pr) }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) {
                        Text("다시 받기")
                    }
                    OutlinedButton(::scan, enabled = !busy) { Text("QR 다시 찍기", color = C.Accent) }
                }
                VSpace(6)
                Hint("PC 에서 '폰으로 보정값 보내기' 창을 열어 둔 채로 눌러요. 폰에서 고친 프리셋은 프로필 화면 → 'PC로 보내기'")
            }
            TextButton({ AppState.setPairing(null); say("") }, Modifier) { Text("  페어링 해제", color = C.Red) }
        }
        if (busy || status.isNotEmpty()) {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = C.Accent, strokeWidth = 2.dp)
                    Hint(status, statusColor)
                }
            }
        }
        VSpace(24)
    }

    pending?.let { (r, old) ->
        val edited = listOfNotNull(if (old.filtersEdited) "필터" else null, if (old.balanceEdited) "좌우 밸런스" else null)
        val extras = old.phoneExtras
        AlertDialog(
            onDismissRequest = { pending = null; say("받기를 취소했어요") },
            title = { Text("폰에서 고친 내용이 있어요") },
            text = {
                Text(listOfNotNull(
                    "'${old.name}' 프로필이에요.",
                    if (edited.isNotEmpty()) "· ${edited.joinToString(" · ")}: 받으면 PC 값으로 바뀌어요" else null,
                    if (extras.isNotEmpty()) "· ${extras.joinToString(" · ")}: 폰에서 더한 거라 남길 수 있어요" else null,
                ).joinToString("\n"))
            },
            confirmButton = {
                TextButton({ pending = null; finish(r) }) { Text(if (extras.isEmpty()) "덮어쓰기" else "남기고 받기", color = C.Accent) }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (extras.isNotEmpty()) TextButton({ pending = null; finish(r, keepExtras = false) }) { Text("전부 PC 값으로", color = C.Red) }
                    TextButton({ pending = null; say("받기를 취소했어요") }) { Text("취소") }
                }
            },
        )
    }
}
