package com.ddalkkak.eq.ui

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.Signals
import com.ddalkkak.eq.engine.TestPlayer
import com.ddalkkak.eq.model.Profile
import com.ddalkkak.eq.tune.CalStep
import com.ddalkkak.eq.tune.Calib
import com.ddalkkak.eq.tune.Loud
import com.ddalkkak.eq.tune.PairedBandStaircase
import com.ddalkkak.eq.tune.Recipe
import com.ddalkkak.eq.tune.Sweep
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.random.Random

private val FIT_NOTE = mapOf(
    "IEM" to "착용 주의 (이어폰) — 팁을 외이도에 꽉 맞게 끝까지 넣고, 좌우 같은 깊이로 끼워 주세요. 헐거우면 저음이 빠지고 " +
        "6~10kHz 공진 위치가 바뀌어요. 테스트 중에는 만지지 말고, 다음 바퀴 전에만 다시 끼워요.",
    "HP" to "착용 주의 (헤드폰) — 패드가 귀 전체를 덮고 머리에 고르게 닿게(안경 다리·머리카락이 끼지 않게), 드라이버가 귀 구멍 정면에 " +
        "오게 써 주세요. 위치가 조금만 바뀌어도 3~10kHz 가 달라져요. 테스트 중에는 만지지 말고, 다음 바퀴 전에만 다시 써요.",
)

/**
 * 개인화 (PC 개인화 탭과 같은 방식): 대역 노이즈 크기 비교로 3.5k·6k·8k·10k·(AutoEQ 컷 되돌리기)·초고역.
 * 여러 바퀴(다시 착용) → 결과 합치기(혼자 튀는 바퀴 빼기·불확실하면 0/작은 쪽) → 검수(유지/폐기).
 * 공진 위치 찾기(스윕)로 6k·8k·10k 중심을 내 귀 공진으로 옮길 수 있음.
 * 테스트 소리에 EQ 를 직접 걸어서 들려 줌 (지금 블루투스·DAC 그대로) — 그동안 다른 앱 EQ 는 잠깐 꺼짐.
 */
private class CalibRun {
    var phase by mutableStateOf("idle")            // idle | round | between | review | done | sweep
    var pass by mutableIntStateOf(1)
    var key by mutableStateOf<String?>(null)
    var stair by mutableStateOf<PairedBandStaircase?>(null)
    var tick by mutableIntStateOf(0)               // 화면 다시 그리기
    var testFirst = false
    var queue = ArrayList<String>()
    val trials = HashMap<String, HashMap<Int, Double>>()
    var baseline: Map<String, Double> = emptyMap()
    val touched = LinkedHashSet<String>()
    var extra: Set<String>? = null
    val review = HashMap<String, String>()
    var reviewKeys = ArrayList<String>()
    var reviewPos by mutableIntStateOf(0)
    var flash by mutableStateOf("")
    val marks = ArrayList<Pair<Int, Double>>()
    var sweepStart = 0L
}

@Composable
fun CalibScreen(modifier: Modifier, id: String, onBack: () -> Unit) {
    val profiles by AppState.profiles.collectAsState()
    val p = profiles.firstOrNull { it.id == id }
    val r0 = p?.recipe ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val run = remember { CalibRun() }
    val player = remember { TestPlayer() }
    var passes by remember { mutableIntStateOf(3) }
    var level by remember { mutableStateOf("보통") }
    DisposableEffect(Unit) { onDispose { player.stop() } }

    fun cur(): Pair<Profile, Recipe>? = AppState.profiles.value.firstOrNull { it.id == id }?.let { q -> q.recipe?.let { q to it } }
    fun save(r: Recipe) { val q = cur()?.first ?: return; AppState.upsert(r.applyTo(q)) }
    fun refSpl(st: CalStep) = Loud.LISTEN_LEVELS.getValue(level) - Loud.REF_BELOW_LISTEN_DB + (Calib.LEVEL_UP_DB[st.key] ?: 0.0)
    fun stepOf(r: Recipe, key: String) = r.ear.step(Calib.STEPS.first { it.key == key })
    fun activeKeys(r: Recipe) = Calib.STEPS.filter { r.ear.active(it) }.map { it.key }

    fun play(r: Recipe, st: CalStep, x: Double, base: Boolean, testFirst: Boolean) {
        val ear = if (base) r.bandBase(st) else r.ear
        val up = Calib.LEVEL_UP_DB[st.key] ?: 0.0
        val off = Loud.predictedOffsetDb(r.fieldFor(e = r.bandBase(st)), st.band, refSpl(st), st.ref) + x
        player.setFilters(r.allFilters(e = ear))
        player.setSource("band:${st.key}:$off:$testFirst", Signals.pair(st.band, off, st.ref, Loud.REF_DBFS + up, testFirst),
            restart = true, leadS = Signals.ROUND_LEAD_S)
        if (!player.playing) player.start()
    }

    fun round() {
        val (_, r) = cur() ?: return
        val k = run.key ?: return
        val st = stepOf(r, k)
        run.testFirst = !st.fixedOrder && Random.nextDouble() < 0.5
        play(r, st, run.stair!!.x, base = true, testFirst = run.testFirst)
        run.tick++
    }

    fun passStart(k: String): Double {
        if (run.pass < 2) return 0.0
        val prev = run.trials[k].orEmpty().filterKeys { it < run.pass }.values
        if (prev.isEmpty()) return Calib.PASS2_STARTS.random()
        return (Math.rint(prev.average() * 2) / 2).coerceIn(-Calib.PASS2_START_LIM, Calib.PASS2_START_LIM)
    }

    fun startReview() {
        val (_, r) = cur() ?: return
        val keys = run.touched.filter { run.trials[it]?.isNotEmpty() == true && r.ear.active(Calib.STEPS.first { s -> s.key == it }) }
        val auto = keys.filter { abs((r.ear.gains[it] ?: 0.0) - (run.baseline[it] ?: 0.0)) < Calib.AUTO_KEEP_DB }
        auto.forEach { run.review[it] = "auto" }
        run.reviewKeys = ArrayList(keys - auto.toSet()); run.reviewPos = 0
        if (run.reviewKeys.isEmpty()) { player.stop(); run.phase = "done"; return }
        run.phase = "review"
        val st = stepOf(r, run.reviewKeys[0])
        play(r, st, 0.0, base = false, testFirst = false)
    }

    fun nextStep() {
        while (run.queue.isNotEmpty()) {
            val k = run.queue.removeAt(0)
            val (_, r) = cur() ?: return
            if (k !in activeKeys(r)) continue
            run.key = k
            run.stair = PairedBandStaircase(start = passStart(k))
            run.phase = "round"
            round()
            return
        }
        // 바퀴 끝
        player.stop()
        run.key = null; run.stair = null
        val did = run.touched.filter { run.pass in run.trials[it].orEmpty() }
        val split = did.filter { (run.trials[it]?.size ?: 0) >= 2 && Calib.combine(run.trials.getValue(it)).unc }
        if (run.pass < passes && did.isNotEmpty()) { run.extra = null; run.phase = "between" }
        else if (split.isNotEmpty() && run.pass < 5) { run.extra = split.toSet(); run.phase = "between" }
        else startReview()
    }

    fun finishStep() {
        val (_, r) = cur() ?: return
        val k = run.key ?: return
        val st = stepOf(r, k)
        run.touched += k
        run.trials.getOrPut(k) { HashMap() }[run.pass] = run.stair!!.result
        val c = Calib.combine(run.trials.getValue(k))
        var g = r.bandGain(st, c.x, st.lo, st.hi)
        if (st.rough) g = Math.rint(g).coerceIn(st.lo, st.hi)
        val (n, v) = r.applyStep(st, g)
        save(n.copy(earUncertain = if (c.unc) n.earUncertain + k else n.earUncertain - k))
        run.flash = "✔ ${st.title}: %+.1f dB".format(z1(v)) + if (c.unc) " (바퀴마다 달라 ${c.rule})" else ""
        nextStep()
    }

    fun begin(keys: List<String>) {
        val (_, r) = cur() ?: return
        run.baseline = r.ear.gains; run.touched.clear(); run.review.clear(); run.pass = 1
        keys.forEach { run.trials.remove(it) }
        run.queue = ArrayList(keys)
        nextStep()
    }

    // 스윕: 끝날 때까지 기다렸다가 적용
    LaunchedEffect(run.phase) {
        if (run.phase != "sweep") return@LaunchedEffect
        while (run.phase == "sweep") {
            delay(300)
            run.tick++
            if (player.positionSec >= Sweep.totalS()) {
                player.stop()
                val (_, r) = cur() ?: break
                val peaks = Sweep.estimate(run.marks)
                val movable = Calib.STEPS.filter { it.movable }
                val new = Sweep.assign(peaks, movable.map { it.key to it.fc })
                val changed = movable.filter { abs((r.ear.fc[it.key] ?: it.fc) - (new[it.key] ?: it.fc)) >= 1 }.map { it.key }.toSet()
                save(r.copy(ear = r.ear.copy(fc = new, gains = r.ear.gains - changed), earUncertain = r.earUncertain - changed,
                    earNotches = emptyList()).refreshFill())
                run.flash = "찾은 공진: " + (if (peaks.isEmpty()) "없음" else peaks.joinToString { "%.1fk".format(it / 1000) }) +
                    (if (changed.isNotEmpty()) " · 옮긴 단계는 값을 지웠어요 — 다시 맞춰 주세요" else "")
                run.phase = "idle"
            }
        }
    }

    val r = r0
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("개인화 (내 귀)", { player.stop(); onBack() })
        if (run.phase == "idle" || run.phase == "done") {
            Card {
                Hint(FIT_NOTE[r.kind] ?: FIT_NOTE.getValue("IEM"), C.Orange)
                VSpace(6)
                Hint("좁은 대역 노이즈 두 개가 번갈아 나와요 (낮은 소리 = 기준). 평균적인 귀라면 똑같이 크게 들리도록 맞춰 둔 소리예요 — " +
                    "어느 쪽이 더 크게 들리는지만 골라요. 볼륨은 평소 듣는 크기로, 아래 '청취 크기'를 비슷하게 골라 주세요.")
                VSpace(6)
                Text("청취 크기", fontSize = 14.sp)
                Segmented(Loud.LISTEN_LEVELS.keys.map { it to it }, level, { level = it })
                VSpace(6)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("바퀴 수 $passes", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    TextButton({ if (passes > 1) passes-- }) { Text("−", fontSize = 18.sp, color = C.Accent) }
                    TextButton({ if (passes < 5) passes++ }) { Text("+", fontSize = 18.sp, color = C.Accent) }
                }
                Hint("바퀴마다 다시 착용하고 한 번 더 → 평균 (기본 3바퀴). 두 번째부터는 앞 결과 근처에서 출발해서 빨라요.")
                if (r.deviceFit == null) Hint("⚠ 기기 보정(AutoEQ)이 없어서 타겟 기준으로 예측해요.", C.Orange)
                if (r.df == null) Hint("⚠ 이 장비의 DF 가 없어 등청감 곡선만으로 예측해요.", C.Orange)
                VSpace(8)
                Button({ begin(activeKeys(r)) }, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("개인화 시작") }
            }
            SweepCard(r, run, onStart = {
                val ear0 = r.earWithoutPeaks()
                val fld = r.fieldFor(e = ear0)
                val spl = Loud.LISTEN_LEVELS.getValue(level) - Loud.REF_BELOW_LISTEN_DB
                player.setFilters(r.allFilters(e = ear0))
                player.setSource("sweep:${System.nanoTime()}", Sweep.signal({ f -> Loud.REF_DBFS + Loud.predictedOffsetDb(fld, f, spl, 1000.0) }),
                    restart = true, loop = false)
                if (!player.playing) player.start()
                run.marks.clear(); run.phase = "sweep"
            }, onReset = {
                save(r.copy(ear = r.ear.copy(fc = emptyMap()), earNotches = emptyList()).refreshFill())
                run.flash = "6k·8k·10k 단계를 원래 위치로 돌렸어요"
            })
        }
        if (run.phase == "sweep") {
            Card {
                val t = player.positionSec
                Text("${Sweep.passAt(t)}/${Sweep.PASSES}회차 — 4k → 13k 로 올라가요", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Hint("소리가 갑자기 커지거나 쏘는 순간 '튀어요'. ${Sweep.PASSES}번 모두 같은 곳에서 눌러 주세요 (${Sweep.VOTE_MIN}번 이상 같은 곳만 써요).")
                VSpace(10)
                Button({
                    Sweep.freqAt(player.positionSec)?.let { (k, f) -> run.marks += k to f; run.flash = "튐 %.1fkHz (%d회차)".format(f / 1000, k) }
                }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("튀어요", fontSize = 18.sp) }
                TextButton({ player.stop(); run.phase = "idle"; run.flash = "스윕을 멈췄어요. 표시한 건 버렸어요." }) { Text("멈춤", color = C.Text2) }
            }
        }
        if (run.phase == "round") RoundCard(r, run, onAnswer = { which ->
            run.stair?.choose(which); if (run.stair?.done == true) finishStep() else round()
        }, onConfirm = { run.stair?.finish(); finishStep() }, onUndo = { if (run.stair?.undo() == true) round() },
            onSkip = { nextStep() }, onReplay = { round() })
        if (run.phase == "between") Card {
            val what = if (r.kind == "IEM") "팁을 뺐다가 다시 끼워" else "헤드폰을 벗었다가 다시 써"
            Text("${run.pass}바퀴 끝" + if (run.extra != null) " — 결과가 갈린 단계가 있어요" else " (${run.pass}/$passes)", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Hint("$what 주세요. " + if (run.extra != null) "바퀴마다 2dB 넘게 달라서 ${run.extra!!.joinToString("·")} 만 한 바퀴 더 해요." else "같은 단계를 한 번 더 해서 결과를 평균내요.")
            VSpace(8)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({
                    run.pass++
                    run.queue = ArrayList(run.touched.filter { run.extra == null || it in run.extra!! })
                    run.extra = null
                    nextStep()
                }, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("▶ ${run.pass + 1}바퀴 시작") }
                OutlinedButton({ startReview() }) { Text("여기까지 (검수로)", color = C.Accent) }
            }
        }
        if (run.phase == "review") {
            val k = run.reviewKeys.getOrNull(run.reviewPos)
            if (k != null) Card {
                val st = stepOf(r, k)
                Text("검수 ${run.reviewPos + 1}/${run.reviewKeys.size}. ${st.title} — 적용 %+.1f dB".format(z1(r.ear.gains[k] ?: 0.0)),
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Hint("지금 맞춘 값이 들어간 소리예요. 두 소리가 비슷한 크기면 '유지', 이상하거나 믿기 어려우면 '폐기'(이번에 맞추기 전 값으로).")
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun next() {
                        run.reviewPos++
                        val (_, rr) = cur() ?: return
                        val nk = run.reviewKeys.getOrNull(run.reviewPos)
                        if (nk == null) { player.stop(); run.phase = "done" } else play(rr, stepOf(rr, nk), 0.0, base = false, testFirst = false)
                    }
                    Button({ run.review[k] = "keep"; next() }, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("비슷해요 — 유지") }
                    OutlinedButton({
                        val (_, rr) = cur() ?: return@OutlinedButton
                        val b = run.baseline[k]
                        save(rr.copy(ear = rr.ear.copy(gains = if (b == null) rr.ear.gains - k else rr.ear.gains + (k to b)), earUncertain = rr.earUncertain - k))
                        run.review[k] = "drop"; next()
                    }) { Text("폐기", color = C.Red) }
                }
            }
        }
        if (run.flash.isNotEmpty()) Hint(run.flash, C.Green, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))

        SectionLabel("단계")
        Card {
            for (st0 in Calib.STEPS) {
                if (!r.ear.active(st0)) continue
                val st = r.ear.step(st0)
                val v = r.ear.gains[st.key]
                val tri = run.trials[st.key].orEmpty()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(st.title, fontSize = 15.sp, fontWeight = if (st.key == run.key) FontWeight.Bold else FontWeight.Normal)
                        val parts = ArrayList<String>()
                        if (tri.isNotEmpty()) parts += tri.toSortedMap().entries.joinToString(" / ") { "${it.key}바퀴 %+.1f".format(z1(r.bandGain(st, it.value))) }
                        run.review[st.key]?.let { parts += mapOf("keep" to "✔ 유지", "drop" to "✖ 폐기", "auto" to "✔ 자동 유지")[it] ?: it }
                        if (st.key in r.earUncertain) parts += "불확실"
                        if (parts.isNotEmpty()) Hint(parts.joinToString(" · "))
                    }
                    Text(if (v == null) "—" else "%+.1f dB".format(z1(r.ear.applied(st.key, r.trebleRel()))), fontSize = 15.sp)
                    if (run.phase == "idle" || run.phase == "done") TextButton({ begin(listOf(st.key)) }) { Text("다시", color = C.Accent) }
                }
            }
            if (r.ear.gains.isNotEmpty() && (run.phase == "idle" || run.phase == "done")) {
                TextButton({ save(r.copy(ear = r.ear.copy(gains = emptyMap()), earUncertain = emptySet())); run.trials.clear(); run.review.clear() }) {
                    Text("개인화 전부 지우기", color = C.Red)
                }
            }
            Hint("고역 피크 합계는 올리는 쪽 +3dB(고음 셸프 포함) · 깎는 쪽 −6dB 로 묶고, 이웃 단계 차이는 6dB 안으로 맞춰요 (PC 와 같음).")
        }
        VSpace(24)
    }
}

@Composable
private fun RoundCard(r: Recipe, run: CalibRun, onAnswer: (String) -> Unit, onConfirm: () -> Unit, onUndo: () -> Unit,
                      onSkip: () -> Unit, onReplay: () -> Unit) {
    val k = run.key ?: return
    val st = r.ear.step(Calib.STEPS.first { it.key == k })
    val sc = run.stair ?: return
    @Suppress("UNUSED_EXPRESSION") run.tick
    Card {
        Text("${st.title} · ${run.pass}바퀴", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint(if (st.fixedOrder) "앞 소리 = 기준 ${fmtHz(st.ref)}Hz · 뒤 소리 = ${fmtHz(st.band)}Hz. 둘 다 아주 높은 소리라 앞·뒤로 골라요."
            else "낮은 소리 = 기준 ${fmtHz(st.ref)}Hz · 높은 소리 = ${fmtHz(st.band)}Hz (먼저 나오는 쪽은 상관없어요)")
        Hint("비교 ${sc.rounds + 1}번째 · 음높이·음색은 신경 쓰지 말고 크기만")
        VSpace(10)
        val lowLabel = if (st.fixedOrder) "앞 소리(기준)가 더 커요" else "낮은 소리가 더 커요"
        val highLabel = if (st.fixedOrder) "뒤 소리가 더 커요" else "높은 소리가 더 커요"
        Button({ onAnswer("low") }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text(lowLabel, fontSize = 16.sp) }
        OutlinedButton({ onAnswer("same") }, Modifier.fillMaxWidth()) { Text("비슷해요", color = C.Accent, fontSize = 16.sp) }
        Button({ onAnswer("high") }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text(highLabel, fontSize = 16.sp) }
        Row {
            TextButton(onUndo, enabled = sc.canUndo()) { Text("↶ 취소", color = C.Text2, maxLines = 1) }
            TextButton(onReplay) { Text("다시 듣기", color = C.Text2, maxLines = 1) }
            TextButton(onConfirm) { Text("확정", color = C.Text2, maxLines = 1) }
            TextButton(onSkip) { Text("건너뛰기", color = C.Text2, maxLines = 1) }
        }
    }
}

@Composable
private fun SweepCard(r: Recipe, run: CalibRun, onStart: () -> Unit, onReset: () -> Unit) {
    Card {
        Text("공진 위치 찾기 (선택)", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Hint("4k → 13k 사인파를 ${Sweep.PASSES}번 틀어요 (약 ${Sweep.totalS().toInt()}초). 평균 귀라면 고르게 들리게 맞춘 소리예요. " +
            "튀는 곳으로 6k·8k·10k 피크 단계가 옮겨가요. 건너뛰어도 돼요. 블루투스는 지연이 있어 조금 높게 찍힐 수 있어요.")
        val moved = Calib.STEPS.filter { it.movable && it.key in r.ear.fc }.joinToString { "${it.key} → %.1fk".format(r.ear.fc.getValue(it.key) / 1000) }
        Hint("단계 위치: " + moved.ifEmpty { "기본 (6k·8k·10k)" })
        r.ear.fill?.let { Hint("AutoEQ 컷 되돌리기 단계 생김: %.1fkHz (최대 +%.1f dB)".format(it.first / 1000, it.third)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onStart, enabled = run.phase != "sweep") { Text("스윕 시작", color = C.Accent) }
            if (r.ear.fc.isNotEmpty()) TextButton(onReset) { Text("초기화", color = C.Text2) }
        }
    }
}

/** 0.1 dB 로 반올림, −0.0 은 0.0 으로 */
internal fun z1(v: Double): Double = Math.rint(v * 10) / 10 + 0.0
