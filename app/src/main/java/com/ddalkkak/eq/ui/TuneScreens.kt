package com.ddalkkak.eq.ui

import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.AutoEqSettings
import com.ddalkkak.eq.dsp.Fitting
import com.ddalkkak.eq.dsp.Fr
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.tune.Recipe
import com.ddalkkak.eq.tune.Squig
import com.ddalkkak.eq.tune.TargetSpec
import com.ddalkkak.eq.tune.Targets
import com.ddalkkak.eq.tune.TuneHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// ======================= Squiglink 검색 =======================

/** Squiglink 의 모든 사이트에서 측정 검색 → 그래프로 보기 → 이 측정으로 새 프로필 (또는 측정 파일 열기) */
@Composable
fun SquigScreen(modifier: Modifier, onBack: () -> Unit, onUse: (TuneHub.Measured) -> Unit, useLabel: String = "이 측정으로 새 프로필") {
    val ctx = LocalContext.current
    val idx = remember { TuneHub.squig(ctx).also { it.start() } }
    var query by remember { mutableStateOf("") }
    var version by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<Squig.Phone>>(emptyList()) }
    var picked by remember { mutableStateOf<Squig.Phone?>(null) }
    var meas by remember { mutableStateOf<TuneHub.Measured?>(null) }
    var busy by remember { mutableStateOf(false) }
    var rigF by remember { mutableStateOf("all") }        // all | 5128 | none (PC 와 같음)
    var msg by remember { mutableStateOf<Pair<String, Color>?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { while (true) { version = idx.version; if (idx.finished) break; delay(500) } }
    LaunchedEffect(query, version, rigF) {
        delay(200)
        val q = query
        results = withContext(Dispatchers.Default) {
            val (rig, kind) = AppState.active?.recipe?.let { it.rig to it.kind } ?: ("5128" to "IEM")
            val share = if (q.startsWith("http")) Squig.parseShare(q, idx.dbs) else null
            if (share?.first != null) {
                val db = share.first!!
                idx.phones().filter { p -> p.db == db && share.second.any { n -> n.equals(p.file, true) } }
            } else Squig.search(idx.phones(), q, 300, rig to kind, idx.blocked)
                .filter { when (rigF) { "5128" -> it.db.rig == "5128"; "none" -> it.db.rig == null; else -> true } }.take(100)
        }
    }

    val scroll = rememberScrollState()
    fun pick(p: Squig.Phone) {
        picked = p; meas = null; msg = null; busy = true
        scope.launch { scroll.animateScrollTo(0) }
        scope.launch {
            try {
                val texts = withContext(Dispatchers.IO) { Squig.download(p, idx.cache) }
                val ch = withContext(Dispatchers.Default) { texts.map { Fr.loadText(it) } }
                meas = TuneHub.Measured(ch, "${p.title}${if (p.variant.isEmpty()) "" else if (p.variant.startsWith("(")) " ${p.variant}" else " (${p.variant})"} · ${p.db.label}", p.title, p.db)
            } catch (e: Squig.Blocked) {
                idx.markBlocked(p.db); msg = (e.message ?: "막힌 사이트예요") to C.Orange
            } catch (e: Exception) {
                msg = "⚠ ${e.message}" to C.Red
            } finally { busy = false }
        }
    }

    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    uris.take(2).map { u ->
                        val t = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }.toString(Charsets.UTF_8)
                        Fr.loadText(t)
                    }
                }
            }
            r.onSuccess { ch ->
                picked = null
                meas = TuneHub.Measured(ch, "측정 파일 ${ch.size}개", "새 기기")
            }.onFailure { msg = "⚠ 측정 파일을 읽지 못했어요: ${it.message}" to C.Red }
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(scroll)) {
        BackTitle("측정 찾기 (Squiglink)", onBack)
        Card {
            OutlinedTextField(query, { query = it }, label = { Text("기기 이름 또는 공유 링크") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            VSpace(8)
            Segmented(listOf("all" to "모든 장비", "5128" to "5128 만", "none" to "표시 없음"), rigF, { rigF = it })
            VSpace(4)
            val pr = idx.progress()
            Hint(if (pr[3] == 1) "사이트 ${pr[1]}곳 · 측정 ${idx.phones().size}개" + (if (pr[2] > 0) " (못 받은 곳 ${pr[2]})" else "")
                else "사이트 목록 받는 중… ${pr[0]}/${pr[1]}")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ files.launch(arrayOf("text/*", "application/octet-stream")) }) { Text("측정 파일 열기 (txt)", color = C.Accent) }
                if (pr[3] == 1) TextButton({ idx.start(force = true) }) { Text("목록 새로 받기", color = C.Text2) }
            }
        }
        msg?.let { (t, c) -> Hint(t, c, Modifier.padding(horizontal = 20.dp)) }
        if (busy) Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.padding(end = 8.dp), color = C.Accent); Hint("측정 받는 중…")
        }
        meas?.let { m ->
            Card {
                Text(m.source, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                m.db?.let { db -> Hint("${db.kindLabel} · 장비 ${db.rigLabel}") }
                val curves = remember(m, C.dark) {
                    val cols = listOf(C.Blue, C.Accent)
                    val one = m.channels.size == 1
                    m.channels.mapIndexed { i, c ->
                        val on = one || m.pick == -1 || m.pick == i
                        Curve(Fr.GRID, Fr.normalizeAt(c), if (on) cols[i % 2] else C.Gray, if (on) 1.6f else 1f, !on, if (one) "측정" else listOf("L", "R")[i])
                    } + (if (!one && m.pick == -1) listOf(Curve(Fr.GRID, Fr.normalizeAt(Fr.average(m.channels)), C.Ink, 1.4f, true, "평균")) else emptyList())
                }
                FrGraph(curves); Legend(curves)
                if (m.channels.size > 1) {
                    VSpace(6)
                    Segmented(listOf("-1" to "L·R 평균", "0" to "L 만", "1" to "R 만"), m.pick.toString(), { meas = m.copy(pick = it.toInt()) })
                    VSpace(2)
                    Hint("좌우가 많이 다르면 한쪽이 잘못 측정됐을 수 있어요 — 저음이 빠졌거나 고음이 혼자 튀는 쪽을 빼고 골라요.")
                }
                VSpace(6)
                Button({ onUse(m) }, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text(useLabel) }
            }
        }
        if (query.isNotBlank()) {
            SectionLabel("검색 결과 ${results.size}개")
            if (results.isEmpty()) Card { Hint(if (idx.progress()[3] == 1) "찾는 기기가 없어요. 영문 이름 일부로 찾아 보세요." else "목록을 받는 중이라 더 나올 수 있어요…") }
            else Card {
                results.forEachIndexed { n, p ->
                    if (n > 0) Divider()
                    val blocked = p.db.baseUrl in idx.blocked
                    Row(Modifier.fillMaxWidth().clickable { pick(p) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.title + if (p.variant.isNotEmpty()) " · ${p.variant}" else "", fontSize = 15.sp,
                                fontWeight = if (p == picked) FontWeight.Bold else FontWeight.Normal, color = if (p == picked) C.Accent else C.Text)
                            Hint(p.db.label)
                        }
                        Badge(p.db.kindLabel, C.Text2)
                        Text(" ")
                        Badge(p.db.rigLabel, if (p.db.rig == "5128") C.Accent else C.Text2)
                        if (blocked) { Text(" "); Badge("막힘", C.Orange) }
                    }
                }
            }
        } else Card {
            Hint("모든 Squiglink 사이트의 측정을 한 번에 찾아요. 사이트마다 측정 장비(5128 · 711 계열)와 종류(이어폰 · 헤드폰)가 달라요 — " +
                "고른 뒤 새 프로필에서 장비·종류를 측정에 맞춰 주세요. 받은 목록·측정은 하루 동안 폰에 저장해 둬요.")
        }
        VSpace(24)
    }
}

// ======================= 새 프로필 · 타겟·AutoEQ 고치기 =======================

/**
 * 레시피 편집 (장비·종류·타겟·틸트·AutoEQ 설정). 새 프로필이면 '만들기'에서 AutoEQ, 있는 프로필이면 '다시 맞추기'.
 */
@Composable
fun NewProfileScreen(modifier: Modifier, onBack: () -> Unit, onCreated: (String) -> Unit) {
    val ctx = LocalContext.current
    val m = TuneHub.pending ?: run { LaunchedEffect(Unit) { onBack() }; return }
    var name by remember { mutableStateOf(m.name) }
    var rig by remember { mutableStateOf(m.db?.rig ?: if (m.db != null) "711" else "5128") }
    var kind by remember { mutableStateOf(m.db?.kind ?: "IEM") }
    var spec by remember(rig, kind) { mutableStateOf(TuneHub.defaultTarget(ctx, rig, kind)) }
    var tilt by remember(spec) { mutableStateOf(spec?.defaultTilt ?: 0.0) }
    var ae by remember { mutableStateOf(AutoEqSettings()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("새 프로필", onBack)
        Card {
            OutlinedTextField(name, { name = it.take(40) }, label = { Text("이름") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Hint("측정: ${m.source}")
        }
        SectionLabel("장비 · 종류 · 타겟")
        Card {
            Segmented(Targets.RIGS.map { it to it }, rig, { rig = it })
            VSpace(6)
            Segmented(Targets.KINDS.map { it to Targets.KIND_LABELS.getValue(it) }, kind, { kind = it })
            m.db?.let { db -> for (n in Squig.mismatchNotes(db, rig, kind)) { VSpace(4); Hint("⚠ $n", C.Orange) } }
            VSpace(8)
            TargetPicker(TuneHub.list(ctx, rig, kind), spec) { spec = it }
            spec?.let { s -> if (!s.tiltLocked) TiltSlider(tilt) { tilt = it } }
        }
        val preview = remember(spec, tilt, m) {
            spec?.let { s -> TuneHub.newRecipe(ctx, m, s).copy(tilt = tilt) }
        }
        preview?.let { r ->
            Card {
                val t = r.deviceTarget(); val al = r.alignedMeasurement()
                val curves = listOf(Curve(Fr.GRID, al, C.Ink, 1.4f, false, "측정치"), Curve(Fr.GRID, t, C.Accent, 2f, true, "타겟"))
                FrGraph(curves); Legend(curves)
            }
        }
        SectionLabel("AutoEQ")
        Card { AutoEqEditor(ae) { ae = it } }
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Button({
                val s = spec ?: return@Button
                busy = true
                scope.launch {
                    val p = withContext(Dispatchers.Default) {
                        val (r, _) = TuneHub.newRecipe(ctx, m, s).copy(tilt = tilt, autoeq = ae).fit()
                        r.applyTo(com.ddalkkak.eq.model.Profile(id = AppState.newLocalId(), name = name.ifBlank { "새 프로필" }))
                    }
                    AppState.upsert(p)
                    TuneHub.pending = null
                    busy = false
                    onCreated(p.id)
                }
            }, enabled = spec != null && !busy, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("AutoEQ 하고 만들기") }
            if (busy) CircularProgressIndicator(Modifier.padding(start = 12.dp), color = C.Accent)
        }
        Hint("만든 뒤 프로필 화면에서 개인화(내 귀) · 취향(저음·고음)을 맞출 수 있어요.", modifier = Modifier.padding(horizontal = 20.dp))
        VSpace(24)
    }
}

@Composable
fun TargetPicker(list: List<TargetSpec>, cur: TargetSpec?, onPick: (TargetSpec) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(cur?.name ?: "타겟 없음", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            cur?.let { Hint(it.tooltip.ifEmpty { it.modeLabel }) }
        }
        Box(Modifier.size(44.dp).background(C.AccentSoft, RoundedCornerShape(22.dp)), contentAlignment = Alignment.Center) {
            Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = C.Accent, modifier = Modifier.size(32.dp))
        }
    }
    if (open) for (s in list) {
        Text(s.name, fontSize = 15.sp, color = if (s.name == cur?.name) C.Accent else C.Text,
            modifier = Modifier.fillMaxWidth().clickable { onPick(s); open = false }.padding(vertical = 8.dp, horizontal = 8.dp))
    }
}

@Composable
fun TiltSlider(tilt: Double, onChange: (Double) -> Unit) {
    var v by remember(tilt) { mutableStateOf(tilt.toFloat()) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("틸트", fontSize = 15.sp)
        Slider(v, { v = (it * 10).roundToInt() / 10f }, onValueChangeFinished = { onChange(v.toDouble()) },
            valueRange = Targets.TILT_RANGE.start.toFloat()..Targets.TILT_RANGE.endInclusive.toFloat(), modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent))
        Text("%+.1f dB/oct".format(v), fontSize = 14.sp)
    }
}

@Composable
fun AutoEqEditor(s: AutoEqSettings, onChange: (AutoEqSettings) -> Unit) {
    @Composable
    fun row(label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, fmt: (Float) -> String, set: (Float) -> AutoEqSettings) {
        var v by remember(value) { mutableStateOf(value) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, modifier = Modifier.padding(end = 6.dp))
            Slider(v, { v = it }, onValueChangeFinished = { onChange(set(v).sanitized()) }, valueRange = range, steps = steps,
                modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent))
            Text(fmt(v), fontSize = 14.sp)
        }
    }
    row("최대 필터", s.nFilters.toFloat(), 3f..20f, 16, { "${it.roundToInt()}개" }) { s.copy(nFilters = it.roundToInt()) }
    row("주파수 범위", (s.fHi / 1000).toFloat(), 4f..16f, 11, { "~${it.roundToInt()}kHz" }) { s.copy(fHi = it.roundToInt() * 1000.0) }
    row("최대 부스트", s.gHi.toFloat(), 3f..12f, 8, { "+${it.roundToInt()}dB" }) { s.copy(gHi = it.roundToInt().toDouble()) }
    row("최대 Q", s.qHi.toFloat(), 1f..6f, 9, { "%.1f".format(it) }) { s.copy(qHi = (it * 2).roundToInt() / 2.0) }
    if (s.fHi > Fitting.AUTOEQ_SAFE_HI) Hint("⚠ 8kHz 위는 개인화(6k·8k·10k·초고역)가 귀로 맞추는 구간이라 AutoEQ 와 겹쳐요.", C.Orange)
    Hint("기본: 20Hz~8kHz · ±12dB · Q 0.5~3 · 필터 최대 10개 (PC 와 같음). 필터 수는 상한이라, 남은 오차가 작으면 그보다 적게 써요.")
}

/** 레시피가 있는 프로필: 타겟·틸트·AutoEQ 다시 맞추기 */
@Composable
fun TuneScreen(modifier: Modifier, id: String, onBack: () -> Unit, onChangeMeasurement: () -> Unit) {
    val ctx = LocalContext.current
    val profiles by AppState.profiles.collectAsState()
    val p = profiles.firstOrNull { it.id == id }
    val r = p?.recipe ?: run { LaunchedEffect(Unit) { onBack() }; return }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun apply(n: Recipe, refit: Boolean) {
        if (!refit) { AppState.upsert(n.applyTo(p)); return }
        busy = true
        scope.launch {
            val (fr, res) = withContext(Dispatchers.Default) { n.fit() }
            val cur = AppState.profiles.value.firstOrNull { it.id == id } ?: return@launch
            AppState.upsert(fr.applyTo(cur))
            note = "AutoEQ: 오차 %.2f → %.2f dB · 필터 %d개".format(res.errorBefore, res.errorAfter, res.filters.size)
            busy = false
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("타겟 · AutoEQ", onBack)
        Hint("측정: ${r.measSource.ifEmpty { "PC 에서 받은 측정" }}", modifier = Modifier.padding(start = 20.dp))
        Card {
            val curves = remember(p, C.dark) { profileCurves(p) }
            FrGraph(curves); Legend(curves)
            if (busy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.padding(end = 8.dp), color = C.Accent); Hint("맞추는 중…") }
            note?.let { Hint(it) }
            if (r.deviceFit == null) Hint("⚠ 타겟을 바꿔서 AutoEQ 를 다시 해야 해요.", C.Orange)
            else if (r.fitNeedsPrefRefit()) Hint("취향 저음이 바뀌어서 AutoEQ 를 다시 하면 극저역 한도가 맞춰져요.", C.Orange)
            if (!r.matches(p.filters)) Hint("⚠ 필터를 직접 고친 상태예요. 다시 맞추면 고친 값은 덮어써져요.", C.Orange)
        }
        SectionLabel("타겟 (${r.rig} · ${Targets.KIND_LABELS[r.kind] ?: r.kind})")
        Card {
            val list = TuneHub.list(ctx, r.rig, r.kind)
            val cur = list.firstOrNull { it.name == r.target.name }
            TargetPicker(list, cur) { s -> apply(TuneHub.withTarget(ctx, r, s), refit = true) }
            if (cur == null) Hint("지금 타겟: ${r.target.name} (PC 에서 받은 타겟)")
            if (!r.target.tiltLocked) TiltSlider(r.tilt) { t -> apply(r.copy(tilt = t), refit = true) }
            if (r.channels.size > 1) {
                VSpace(6)
                Segmented(listOf("-1" to "L·R 평균", "0" to "L 만", "1" to "R 만"), r.measPick.toString(), { k ->
                    apply(r.copy(measPick = k.toInt()), refit = true)
                })
            }
            TextButton(onChangeMeasurement) { Text("측정 바꾸기 (Squiglink · 파일)", color = C.Accent) }
        }
        SectionLabel("AutoEQ")
        Card {
            AutoEqEditor(r.autoeq) { s -> apply(r.copy(autoeq = s), refit = true) }
            VSpace(6)
            OutlinedButton({ apply(r, refit = true) }, enabled = !busy) { Text("AutoEQ 다시", color = C.Accent) }
        }
        VSpace(24)
    }
}
