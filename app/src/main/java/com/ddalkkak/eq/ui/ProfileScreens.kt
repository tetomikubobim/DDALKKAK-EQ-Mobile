package com.ddalkkak.eq.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.Balance
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.engine.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ProfilesScreen(modifier: Modifier, onOpen: (String) -> Unit, onOpenLink: () -> Unit, onSquig: () -> Unit = {}) {
    val profiles by AppState.profiles.collectAsState()
    val activeId by AppState.activeId.collectAsState()
    val paused by AppState.autoPaused.collectAsState()
    val deviceMap by AppState.deviceMap.collectAsState()
    val ctx = LocalContext.current
    var naming by remember { mutableStateOf(false) }
    var importMsg by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (isWav(ctx, uri)) scope.launch {
            // FIR wav → FIR 만 쓰는 새 프리셋
            val name = displayName(ctx, uri)
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = readUri(ctx, uri, 64 * 1024 * 1024)
                    val p = AppState.createBlank(name.removeSuffix(".wav").removeSuffix(".WAV"))
                    // 읽지 못하는 파일이면 방금 만든 빈 프로필을 남기지 않음
                    p to runCatching { AppState.importFir(p, name, bytes, mode = "replace") }.onFailure { AppState.delete(p) }.getOrThrow()
                }
            }
            importMsg = r.fold({ (p, msg) -> onOpen(p.id); "FIR 프리셋을 만들었어요. $msg" }, { "FIR 을 읽지 못했어요: ${it.message}" })
        } else importMsg = importApoFile(ctx, uri)?.let { (p, msg) -> onOpen(p.id); msg } ?: "파일을 읽지 못했어요 (PK · LSC · HSC 필터가 있는 txt 인지 확인해 주세요)"
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LargeTitle("프로필")
        if (profiles.isEmpty()) Card { Hint("아직 프로필이 없어요. 아래에서 만들거나 받아 오세요.") }
        for (p in profiles) {
            val on = p.id == activeId
            Card(onClick = { onOpen(p.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(p.name, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (on) { if (paused) Badge("쉬는 중", C.Text2) else Badge("사용 중") }
                }
                VSpace(2)
                Hint(profileSubtitle(p) + " · 필터 ${p.filters.size}개" + (if (p.channels() != null) " · 좌우" else ""))
                p.recipe?.let { r ->
                    val e = r.ear.gains.count { kotlin.math.abs(it.value) >= 0.05 }
                    if (e > 0 || r.groupResult != null) Hint(listOfNotNull(if (e > 0) "개인화 ${e}단계" else null,
                        r.groupResult?.let { "취향 맞춤" }).joinToString(" · "), C.Accent)
                }
                val devs = deviceMap.filterValues { it == p.id }.keys
                if (devs.isNotEmpty()) Hint("자동 전환: " + devs.joinToString { AppState.deviceLabel(it) })
            }
        }

        SectionLabel("새 프로필")
        Card {
            ActionRow("측정으로 만들기", "Squiglink 검색 · 측정 txt → 폰에서 AutoEQ, 개인화 · 취향까지", C.Accent, onSquig)
            Divider()
            ActionRow("PC 에서 받기", "PC 프로그램의 '폰으로 보정값 보내기'", onClick = onOpenLink)
            Divider()
            ActionRow("파일에서 가져오기", "EqualizerAPO · AutoEQ ParametricEQ.txt, FIR IR wav") {
                picker.launch(arrayOf("text/*", "audio/*", "application/octet-stream"))
            }
            Divider()
            ActionRow("빈 프리셋", "필터를 직접 넣기") { naming = true }
        }
        VSpace(24)
    }
    if (naming) {
        NameDialog("새 프리셋", "새 프리셋", onDismiss = { naming = false }) { name ->
            naming = false
            onOpen(AppState.createBlank(name).id)
        }
    }
    importMsg?.let { m ->
        AlertDialog(onDismissRequest = { importMsg = null }, title = { Text("가져오기") }, text = { Text(m) },
            confirmButton = { TextButton({ importMsg = null }) { Text("확인", color = C.Accent) } })
    }
}

fun profileSubtitle(p: com.ddalkkak.eq.model.Profile): String =
    (if (p.recipe != null) listOf(com.ddalkkak.eq.tune.Targets.KIND_LABELS[p.recipe.kind] ?: p.recipe.kind, p.recipe.target.name)
        .joinToString(" · ") + if (p.fromPc) " · PC" else " · 폰 보정"
    else if (p.fromPc) listOf(com.ddalkkak.eq.tune.Targets.KIND_LABELS[p.kind] ?: p.kind,
        p.targetLabel.removePrefix("타겟:").trim().ifBlank { "타겟 없음" }).filter { it.isNotBlank() }.joinToString(" · ") + " · PC"
    else "폰 프리셋") + if (p.firOnly) " · FIR" else if (p.hasFir) " · PEQ+FIR" else ""

private fun displayName(ctx: android.content.Context, uri: android.net.Uri): String {
    var name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) name = c.getString(0)
    }
    return name.ifBlank { "FIR" }
}

private fun readUri(ctx: android.content.Context, uri: android.net.Uri, max: Int): ByteArray =
    ctx.contentResolver.openInputStream(uri)!!.use { s ->
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var n = 0
        while (true) { val k = s.read(buf); if (k < 0) break; n += k; require(n <= max) { "파일이 너무 커요" }; out.write(buf, 0, k) }
        out.toByteArray()
    }

/** 파일 앞 12바이트가 RIFF....WAVE 인지 */
private fun isWav(ctx: android.content.Context, uri: android.net.Uri): Boolean = runCatching {
    ctx.contentResolver.openInputStream(uri)!!.use { s ->
        val h = ByteArray(12); var got = 0
        while (got < 12) { val k = s.read(h, got, 12 - got); if (k < 0) break; got += k }
        got == 12 && String(h, 0, 4, Charsets.US_ASCII) == "RIFF" && String(h, 8, 4, Charsets.US_ASCII) == "WAVE"
    }
}.getOrDefault(false)

/** EqualizerAPO / AutoEQ txt → 폰 프리셋. (프로필, 안내 문구) 또는 null */
private fun importApoFile(ctx: android.content.Context, uri: android.net.Uri): Pair<com.ddalkkak.eq.model.Profile, String>? {
    val text = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().take(512 * 1024).toByteArray().toString(Charsets.UTF_8) }
    }.getOrNull() ?: return null
    val r = com.ddalkkak.eq.model.ApoParser.parse(text)
    if (r.filters.isEmpty() && r.filtersL.isEmpty() && r.filtersR.isEmpty()) return null
    var name = uri.lastPathSegment.orEmpty().substringAfterLast('/').substringBeforeLast('.')
    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) name = c.getString(0).substringBeforeLast('.')
    }
    name = name.removeSuffix(" ParametricEQ").removeSuffix(" GraphicEQ").ifBlank { "가져온 프리셋" }
    val p = AppState.createBlank(name).copy(filters = r.filters, filtersL = r.filtersL, filtersR = r.filtersR, gainL = r.gainL, gainR = r.gainR)
    AppState.upsert(p)
    val notes = buildList {
        add("필터 ${r.filters.size}개를 가져왔어요. 프리앰프는 자동(클리핑 방지)으로 둬요" +
            (r.preamp?.let { " (파일 값 ${fmtDb(it)} dB)" } ?: "") + ".")
        if (r.filtersL.isNotEmpty() || r.filtersR.isNotEmpty()) add("채널별 필터: 왼쪽 ${r.filtersL.size}개 · 오른쪽 ${r.filtersR.size}개 (PEQ 필터의 L · R 탭)")
        if (r.skippedChannel > 0) add("L · R 이 아닌 채널(C · SUB 등)의 필터 ${r.skippedChannel}개는 건너뛰었어요.")
        if (r.skipped > 0) add("지원하지 않는 필터 ${r.skipped}개는 건너뛰었어요 (PK · LSC · HSC 만).")
    }
    return p to notes.joinToString("\n")
}

@Composable
fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(name, { name = it.take(40) }, label = { Text("이름") }, singleLine = true) },
        confirmButton = { TextButton({ onOk(name.trim()) }, enabled = name.isNotBlank()) { Text("확인", color = C.Accent) } },
        dismissButton = { TextButton(onDismiss) { Text("취소") } },
    )
}

@Composable
fun BackTitle(title: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로", tint = C.Accent) }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
fun ProfileScreen(modifier: Modifier, id: String, onBack: () -> Unit, onBalance: () -> Unit,
                  onTune: () -> Unit = {}, onCalib: () -> Unit = {}, onPref: () -> Unit = {}) {
    val profiles by AppState.profiles.collectAsState()
    val activeId by AppState.activeId.collectAsState()
    val paused by AppState.autoPaused.collectAsState()
    val output by AppState.output.collectAsState()
    val deviceMap by AppState.deviceMap.collectAsState()
    val p = profiles.firstOrNull { it.id == id } ?: run {
        androidx.compose.runtime.LaunchedEffect(Unit) { onBack() }   // 지워진 프로필
        return
    }
    var editing by remember { mutableStateOf<Int?>(null) }        // -1 = 새 필터
    var chTab by remember { mutableStateOf("all") }                // PEQ 필터: 공통 · L · R
    val list = when (chTab) { "L" -> p.filtersL; "R" -> p.filtersR; else -> p.filters }
    fun withList(l: List<Filter>) = when (chTab) { "L" -> p.copy(filtersL = l); "R" -> p.copy(filtersR = l); else -> p.copy(filters = l) }
    var confirmDelete by remember { mutableStateOf(false) }
    var linkClash by remember { mutableStateOf<Pair<String, String>?>(null) }   // (기기 이름, 이미 연결된 프로필 이름)
    var renaming by remember { mutableStateOf(false) }
    var copying by remember { mutableStateOf(false) }
    val autoSwitch by AppState.autoSwitch.collectAsState()
    val curves = remember(p, C.dark) { profileCurves(p) }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle(p.name, onBack)
        Row(Modifier.padding(start = 20.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Hint(profileSubtitle(p), modifier = Modifier.weight(1f, fill = false))
            if (p.id == activeId) { Spacer(Modifier.width(8.dp)); if (paused) Badge("쉬는 중", C.Text2) else Badge("사용 중") }
        }
        if (p.id != activeId) {
            Button({ AppState.setActive(p.id) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("이 프로필 사용", fontSize = 16.sp) }
        }
        // 내보내기: EqualizerAPO txt (PC·다른 EQ 앱에서 읽힘)
        val pctx = LocalContext.current
        var exportMsg by remember { mutableStateOf<String?>(null) }
        val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri != null) exportMsg = runCatching {
                pctx.contentResolver.openOutputStream(uri)!!.use { it.write(com.ddalkkak.eq.model.ApoExport.text(p).toByteArray()) }
                "저장했어요"
            }.getOrElse { "저장하지 못했어요: ${it.message}" }
        }
        // PC 로 보내기 (PC 의 '폰으로 보정값 보내기' 창이 열려 있어야 함). 같은 이름이 있으면 덮어쓰기 / 새 이름을 물어봄
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var uploading by remember { mutableStateOf(false) }
        var uploadMsg by remember { mutableStateOf<Pair<String, androidx.compose.ui.graphics.Color>?>(null) }
        var existsName by remember { mutableStateOf<String?>(null) }
        var newName by remember { mutableStateOf<String?>(null) }
        fun send(name: String, overwrite: Boolean) {
            val pair = AppState.pairing.value
            if (pair == null) { uploadMsg = "먼저 설정 → PC 연결에서 QR 로 페어링해 주세요" to C.Orange; return }
            uploading = true
            scope.launch {
                try {
                    val r = withContext(Dispatchers.IO) { com.ddalkkak.eq.link.LinkClient.upload(pair, p.uploadJson(name), overwrite) }
                    when (r) {
                        is com.ddalkkak.eq.link.LinkClient.Upload.Done -> {
                            AppState.setPairing(r.pairing)
                            uploadMsg = "✔ PC 에 '${r.name}'" + (if (r.overwritten) " 덮어썼어요" else " 저장했어요") +
                                " (PC 프로필 목록에 있어요)" to C.Text
                        }
                        is com.ddalkkak.eq.link.LinkClient.Upload.Exists -> { AppState.setPairing(r.pairing); existsName = name }
                    }
                } catch (e: Exception) {
                    uploadMsg = "⚠ " + (e.message ?: e.toString()) to C.Red
                } finally {
                    uploading = false
                }
            }
        }
        existsName?.let { n ->
            AlertDialog(onDismissRequest = { existsName = null },
                title = { Text("PC 에 같은 이름이 있어요") },
                text = { Text("PC 에 '$n' 프리셋이 이미 있어요.") },
                confirmButton = { TextButton({ existsName = null; send(n, true) }) { Text("덮어쓰기", color = C.Accent) } },
                dismissButton = {
                    Row {
                        TextButton({ existsName = null; newName = "$n (2)" }) { Text("새 프리셋으로", color = C.Accent) }
                        TextButton({ existsName = null }) { Text("취소") }
                    }
                })
        }
        newName?.let { n ->
            NameDialog("PC 에 새 이름으로", n, onDismiss = { newName = null }) { newName = null; send(it, false) }
        }
        SectionLabel("보정")
        Card {
            val bch = p.balanceChannels()
            ActionRow("좌우 밸런스" + if (p.balanceEdited) " · 폰에서 고침" else if (p.balance.isNotEmpty()) " · PC 값" else "",
                if (bch == null) "맞춘 값 없음 — 좌우 소리 크기를 대역별로 맞춰요" else
                Balance.BANDS.filter { it.first in p.balance }.joinToString("  ") { (k, _) ->
                    val v = p.balance.getValue(k); (if ('k' in k) k else "${k}Hz") + " " + (if (v > 0) "R" else if (v < 0) "L" else "") + "%.1f".format(kotlin.math.abs(v))
                }, onClick = onBalance)
            Divider()
            val rc = p.recipe
            if (rc != null) {
                val e = rc.ear.gains.filterValues { kotlin.math.abs(it) >= 0.05 }
                val pr = rc.prefRel()
                ActionRow("개인화 (내 귀)", if (e.isEmpty()) "아직 안 함 — 고역을 내 귀에 맞춰요"
                    else e.entries.joinToString(" · ") { "${it.key} %+.1f".format(z1(it.value)) }, onClick = onCalib)
                Divider()
                ActionRow("취향 (저음 · 고음)", "타겟 대비 저음 %+.1f · 고음 %+.1f dB".format(z1(pr.bass), z1(pr.treble)), onClick = onPref)
                Divider()
                ActionRow("타겟 · AutoEQ", rc.targetLabel, onClick = onTune)
                if (!rc.matches(p.filters)) { VSpace(4); Hint("⚠ 필터를 직접 고친 상태예요. 위에서 다시 맞추면 고친 값은 덮어써져요.", C.Orange) }
            } else if (p.fromPc) {
                Hint("이 프로필은 필터만 받았어요. PC 프로그램 v1.3.1 이상에서 다시 보내면 측정·타겟까지 같이 와서 폰에서 개인화·취향을 다시 맞출 수 있어요.")
            } else {
                Hint("측정이 없는 프리셋이에요. 프로필 목록의 '측정으로 만들기'로 만들면 폰에서 AutoEQ · 개인화 · 취향을 맞출 수 있어요.")
            }
        }

        SectionLabel("그래프 · PEQ 필터")
        Card {
            FrGraph(curves)
            Legend(curves)
            if (p.measurement == null) Hint("측정치가 없는 프로필이라 EQ 곡선만 보여요.")
            VSpace(10)
            Divider()
            VSpace(10)
            if (p.firOnly) Hint("FIR 만 쓰는 중이라 PEQ 필터는 적용되지 않아요 (아래 FIR 에서 'PEQ 에 더해서'로 바꾸면 같이 걸려요)", C.Orange)
            Segmented(listOf("all" to "공통", "L" to "왼쪽 L" + if (p.filtersL.isNotEmpty()) " (${p.filtersL.size})" else "",
                "R" to "오른쪽 R" + if (p.filtersR.isNotEmpty()) " (${p.filtersR.size})" else ""), chTab, { chTab = it })
            VSpace(6)
            if (chTab != "all") {
                Hint("이 채널에만 더해져요 (공통 필터 · 좌우 밸런스 위에)")
                val ch = chTab                       // 치던 값이 탭을 바꾼 뒤 다른 채널로 가지 않게 칸을 채널마다 따로
                androidx.compose.runtime.key(ch) {
                    NumberField("$ch 채널 게인 (dB)", if (ch == "L") p.gainL else p.gainR, -12.0..6.0) { v ->
                        AppState.update(p.id) { if (ch == "L") it.copy(gainL = v) else it.copy(gainR = v) }
                    }
                }
            }
            if (chTab == "all" && p.filtersEdited) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge("폰에서 고침", C.Orange)
                    Spacer(Modifier.weight(1f))
                    TextButton({ AppState.upsert((p.recipePc?.applyTo(p) ?: p).copy(filters = p.filtersFromPc)) }) { Text("PC 값으로", color = C.Accent) }
                }
            }
            list.forEachIndexed { i, f ->
                if (i > 0) HorizontalDivider(color = C.Line)
                Row(Modifier.fillMaxWidth().clickable { editing = i }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(f.type.name, fontSize = 13.sp, color = C.Text2, modifier = Modifier.width(36.dp))
                    Text("${fmtHz(f.fc)}Hz", fontSize = 15.sp, modifier = Modifier.width(76.dp))
                    Text("${fmtDb(f.gain)} dB", fontSize = 15.sp, modifier = Modifier.width(76.dp),
                        color = if (f.gain > 0) C.Accent else C.Text)
                    Text("Q ${"%.2f".format(f.q)}", fontSize = 14.sp, color = C.Text2, modifier = Modifier.weight(1f))
                    Switch(f.enabled, { on -> AppState.upsert(withList(list.toMutableList().also { it[i] = f.copy(enabled = on) })) },
                        colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
                }
            }
            if (list.isEmpty()) Hint("필터가 없어요")
            VSpace()
            OutlinedButton({ editing = -1 }) { Text("+ 필터 추가", color = C.Accent) }
        }

        SectionLabel("프리앰프")
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("자동 (클리핑 방지)", fontSize = 16.sp)
                }
                Switch(p.autoPreamp, { AppState.upsert(p.copy(autoPreamp = it, manualPreamp = p.preamp)) },
                    colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            }
            VSpace(6)
            KeyValue("프리앰프", "${fmtDb(p.preamp)} dB" + if (p.autoPreamp) " (자동)" else "")
            Slider(
                value = p.preamp.toFloat().coerceIn(-24f, 6f),
                onValueChange = { v -> AppState.upsert(p.copy(autoPreamp = false, manualPreamp = (v * 10).roundToInt() / 10.0)) },
                valueRange = -24f..6f,
                colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent),
            )
            if (!p.autoPreamp) {
                NumberField("프리앰프 (dB)", p.manualPreamp, -30.0..12.0) { v -> AppState.update(p.id) { it.copy(manualPreamp = v) } }
                Hint("자동이면 ${fmtDb(p.copy(autoPreamp = true).preamp)} dB 예요. 슬라이더를 움직이면 자동이 꺼져요.")
            }
            if (p.clipOverDb > 0.05) Hint("⚠ 최대 ${"%.1f".format(p.clipOverDb)} dB 클리핑될 수 있어요. 프리앰프를 낮추거나 자동을 켜 주세요.", C.Red)
        }

        SectionLabel("FIR 필터")
        FirCard(p)

        SectionLabel("출력 기기 자동 전환")
        Card {
            val linked = deviceMap.filterValues { it == p.id }.keys
            if (!autoSwitch) Hint("설정에서 '출력 기기별 자동 전환'이 꺼져 있어요.", C.Orange)
            for (k in linked) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(AppState.deviceLabel(k), modifier = Modifier.weight(1f))
                    TextButton({ AppState.unlinkDevice(k) }) { Text("해제", color = C.Accent) }
                }
            }
            val o = output
            if (o != null && o.key !in linked) {
                OutlinedButton({
                    val other = deviceMap[o.key]?.let { oid -> profiles.firstOrNull { it.id == oid && it.id != p.id } }
                    if (other != null) linkClash = o.name to other.name else AppState.linkCurrentDevice(p.id)
                }) { Text("지금 출력(${o.name})에 연결", color = C.Accent) }
            }
        }

        VSpace(16)
        SectionLabel("관리")
        Card {
            ActionRow("이름 바꾸기") { renaming = true }
            Divider()
            ActionRow("복제", "이 프로필을 복사해서 따로 고치기") { copying = true }
            Divider()
            ActionRow("txt 로 저장", "EqualizerAPO 형식 (PC · 다른 EQ 앱)") { saver.launch(com.ddalkkak.eq.model.ApoExport.fileName(p)) }
            Divider()
            ActionRow("공유") {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_SUBJECT, com.ddalkkak.eq.model.ApoExport.fileName(p))
                    .putExtra(android.content.Intent.EXTRA_TEXT, com.ddalkkak.eq.model.ApoExport.text(p))
                pctx.startActivity(android.content.Intent.createChooser(send, "프리셋 공유"))
            }
            Divider()
            ActionRow("PC 로 보내기", "PC 의 '폰으로 보정값 보내기' 창이 열려 있어야 해요") { if (!uploading) send(p.name, false) }
        exportMsg?.let { Hint(it, modifier = Modifier) }
        if (uploading || uploadMsg != null) {
            Hint(if (uploading) "PC 로 보내는 중…" else uploadMsg!!.first, if (uploading) C.Text2 else uploadMsg!!.second,
                Modifier)
        }

            Divider()
            ActionRow("프로필 삭제", color = C.Red) { confirmDelete = true }
        }
        VSpace(24)
    }

    editing?.let { idx ->
        FilterDialog(
            initial = if (idx >= 0) list[idx] else Filter(FilterType.PK, 1000.0, 0.0, 1.0),
            isNew = idx < 0,
            onDismiss = { editing = null },
            onDelete = {
                AppState.upsert(withList(list.filterIndexed { i, _ -> i != idx })); editing = null
            },
            onSave = { f ->
                val l = list.toMutableList()
                if (idx >= 0) l[idx] = f else l += f
                AppState.upsert(withList(l)); editing = null
            },
        )
    }
    if (renaming) {
        NameDialog("이름 바꾸기", p.name, onDismiss = { renaming = false }) { renaming = false; AppState.upsert(p.copy(name = it)) }
    }
    if (copying) {
        NameDialog("복제", p.name + " 복사본", onDismiss = { copying = false }) { copying = false; AppState.duplicate(p, it) }
    }
    linkClash?.let { (dev, other) ->
        AlertDialog(onDismissRequest = { linkClash = null },
            title = { Text("이미 연결된 기기예요") },
            text = { Text("'$dev' 에는 '$other' 프로필이 연결돼 있어요. 그래도 '${p.name}' 을(를) 연결할까요? '$other' 의 연결은 풀려요.") },
            confirmButton = { TextButton({ linkClash = null; AppState.linkCurrentDevice(p.id) }) { Text("그래도 연결", color = C.Accent) } },
            dismissButton = { TextButton({ linkClash = null }) { Text("취소") } })
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text("프로필 삭제") }, text = { Text("'${p.name}' 을(를) 지울까요?" + if (p.fromPc) " PC 에서 다시 받을 수 있어요." else "") },
            confirmButton = { TextButton({ confirmDelete = false; AppState.delete(p) }) { Text("삭제", color = C.Red) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("취소") } })
    }
}

/**
 * 숫자 칸. 치는 중간 값('-12' 를 지우다 생긴 '-1' 등)이 소리에 바로 걸리면 갑자기 커지므로,
 * 다 치고 나서(키보드 완료 · 다른 곳을 누름 · 화면을 나감) 한 번만 onValue.
 * onValue 는 화면을 나가면서도 불리므로 AppState.update 로 '지금 저장된' 프로필을 고칠 것.
 */
@Composable
fun NumberField(label: String, value: Double, range: ClosedFloatingPointRange<Double>, onValue: (Double) -> Unit) {
    var text by remember(value) { mutableStateOf(trimNum(value)) }
    val v = parseNum(text)
    val ok = v != null && v in range
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val commit by androidx.compose.runtime.rememberUpdatedState { parseNum(text)?.let { if (it in range && it != value) onValue(it) } }
    var focused by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (focused) commit() } }
    OutlinedTextField(
        text, { text = it },
        label = { Text(label) }, singleLine = true, isError = !ok,
        supportingText = {
            if (!ok) Text("${trimNum(range.start)} ~ ${trimNum(range.endInclusive)}")
            else if (v != value) Text("키보드의 '완료'를 누르면 적용돼요")
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { focus.clearFocus() }),
        modifier = Modifier.fillMaxWidth().onFocusChanged { f -> if (focused && !f.isFocused) commit(); focused = f.isFocused },
    )
}

private fun parseNum(t: String): Double? = t.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

private fun trimNum(v: Double): String = if (v == kotlin.math.floor(v)) "%.0f".format(v) else v.toString()

@Composable
fun FilterDialog(initial: Filter, isNew: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Filter) -> Unit) {
    var type by remember { mutableStateOf(initial.type) }
    var fc by remember { mutableStateOf(trimNum(initial.fc)) }
    var gain by remember { mutableStateOf(trimNum(initial.gain)) }
    var q by remember { mutableStateOf(trimNum(initial.q)) }
    val fcV = fc.replace(',', '.').toDoubleOrNull()?.takeIf { it in 10.0..22000.0 }
    val gV = gain.replace(',', '.').toDoubleOrNull()?.takeIf { it in -30.0..30.0 }
    val qV = q.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.1..20.0 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) "필터 추가" else "필터 고치기") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Segmented(listOf("PK" to "피크 PK", "LSC" to "저음 셸프", "HSC" to "고음 셸프"), type.name,
                    { type = FilterType.valueOf(it) })
                Field("주파수 (Hz)", fc, fcV == null, "10 ~ 22000") { fc = it }
                Field("게인 (dB)", gain, gV == null, "-30 ~ 30") { gain = it }
                Field("Q", q, qV == null, "0.1 ~ 20") { q = it }
            }
        },
        confirmButton = {
            TextButton({ onSave(Filter(type, fcV!!, gV!!, qV!!, initial.enabled)) }, enabled = fcV != null && gV != null && qV != null) {
                Text("저장", color = C.Accent)
            }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton(onDelete) { Text("삭제", color = C.Red) }
                TextButton(onDismiss) { Text("취소") }
            }
        },
    )
}

@Composable
private fun Field(label: String, value: String, error: Boolean, range: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, isError = error,
        supportingText = { if (error) Text(range) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
}

/** 사용자 FIR (IR wav): 가져오기 · PEQ 에 더해서 / FIR 만 · 게인 · 지우기 */
@Composable
private fun FirCard(p: com.ddalkkak.eq.model.Profile) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val name = displayName(ctx, uri)
            msg = withContext(Dispatchers.IO) {
                runCatching { AppState.importFir(p, name, readUri(ctx, uri, 64 * 1024 * 1024)) }
                    .getOrElse { "⚠ 읽지 못했어요: ${it.message}" }
            }
            busy = false
        }
    }
    Card {
        if (!p.hasFir) {
            Hint("IR wav (최소 · 선형 위상 아무거나)를 가져와서 PC 필터와 따로 또는 같이 써요.")
            More("지원 형식") {
                Hint(listOf(
                    "· 샘플레이트 8 kHz ~ 768 kHz (44.1k · 48k · 88.2k · 96k · 176.4k · 192k · 384k 등)",
                    "· 처리는 48 kHz 라 가져올 때 48 kHz 로 바꿔요 (24 kHz 위 성분은 빠짐)",
                    "· 길이는 48 kHz 기준 65536 탭(1.37초)까지. 96k 파일이면 원본 131072 탭, 192k 면 262144 탭까지",
                    "· PCM 16 · 24 · 32bit, float 32 · 64bit, 모노 · 스테레오 (3채널 이상은 앞 2개)",
                ).joinToString(NL_STR2))
            }
            VSpace(6)
            OutlinedButton({ picker.launch(arrayOf("audio/*", "application/octet-stream")) }, enabled = !busy) {
                Text(if (busy) "읽는 중…" else "wav 가져오기", color = C.Accent)
            }
        } else {
            val fir = remember(p.id, p.firRev) { AppState.fir(p) }
            KeyValue("파일", p.firName)
            if (fir == null) Hint("⚠ FIR 파일을 읽지 못했어요. 다시 가져와 주세요.", C.Red)
            else Hint("${fir.taps} 탭 · " + (if (fir.stereo) "스테레오" else "모노") + " · 48 kHz" +
                fir.latencyMs().let { if (it > 2) " · 자체 지연 약 ${"%.0f".format(it)} ms" else "" })
            VSpace(8)
            Segmented(listOf("add" to "PEQ 에 더해서", "replace" to "FIR 만"), p.firMode, { AppState.upsert(p.copy(firMode = it)) })
            VSpace(4)
            NumberField("FIR 게인 (dB)", p.firGainDb, -40.0..12.0) { v -> AppState.update(p.id) { if (it.hasFir) it.copy(firGainDb = v) else it } }
            if (fir != null) {
                // PEQ(+프리앰프)와 합친 최대 증폭이 0 dB 를 넘으면 클리핑 경고
                val f = remember(p) { com.ddalkkak.eq.dsp.geomspace(20.0, 20000.0, 300) }
                val over = remember(p, fir) {
                    val want = wantDb(p, f)
                    val pre = if (p.firOnly) p.firGainDb else p.preamp + p.firGainDb
                    want.max() + pre
                }
                if (over > 0.05) Hint("⚠ 최대 ${"%.1f".format(over)} dB 클리핑될 수 있어요. FIR 게인을 그만큼 낮춰 주세요.", C.Red)
            }
            Hint("컨볼루션 모드에선 그대로(위상까지), 앱 세션 · 전역 모드에선 크기 응답만 걸려요.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ picker.launch(arrayOf("audio/*", "application/octet-stream")) }, enabled = !busy) { Text("다른 wav", color = C.Accent) }
                TextButton({ confirmRemove = true }) { Text("FIR 지우기", color = C.Red) }
            }
        }
        msg?.let { Hint(it, if (it.startsWith("⚠")) C.Red else C.Text) }
    }
    if (confirmRemove) {
        AlertDialog(onDismissRequest = { confirmRemove = false }, title = { Text("FIR 지우기") },
            text = { Text("'${p.firName}' 을(를) 이 프로필에서 뺄까요?") },
            confirmButton = { TextButton({ confirmRemove = false; msg = null; AppState.removeFir(p) }) { Text("지우기", color = C.Red) } },
            dismissButton = { TextButton({ confirmRemove = false }) { Text("취소") } })
    }
}

private const val NL_STR2 = "\n"
