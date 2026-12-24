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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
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
import com.ddalkkak.eq.engine.Tone
import com.ddalkkak.eq.model.Profile
import com.ddalkkak.eq.tune.CalStep
import com.ddalkkak.eq.tune.Calib
import com.ddalkkak.eq.tune.Loud
import com.ddalkkak.eq.tune.PairedBandStaircase
import com.ddalkkak.eq.tune.Recipe
import com.ddalkkak.eq.tune.Sweep
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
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
 * 기본 1바퀴, 한 바퀴 안에서 대답이 흔들린 단계만 다시 착용하고 한 번 더 (갈리면 설정 + 2바퀴까지)
 * → 결과 합치기(혼자 튀는 바퀴 빼기·불확실하면 0/작은 쪽) → 검수(0.5dB 씩 다듬기 · 유지/폐기).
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
    /** 마지막 바퀴에서 대답이 흔들린 단계 (한 번 더 할 후보) */
    val shaky = HashSet<String>()
    /** 검수에서 조절하는 기준 (맞춘 값) */
    val reviewCenter = HashMap<String, Double>()
    val review = HashMap<String, String>()
    var reviewKeys = ArrayList<String>()
    var reviewPos by mutableIntStateOf(0)
    var flash by mutableStateOf("")
    /** 공진 찾기 표시 (peak|notch, 주파수) */
    val marks = mutableStateListOf<Pair<String, Double>>()
    var toneFreq by mutableStateOf(6000.0)
    /** 단계 목록에서 지금 듣고 있는 단계 (지금 값이 들어간 비교 소리) */
    var listenKey by mutableStateOf<String?>(null)
    var tone: Tone? = null
}

@Composable
fun CalibScreen(modifier: Modifier, id: String, onBack: () -> Unit) {
    val profiles by AppState.profiles.collectAsState()
    val p = profiles.firstOrNull { it.id == id }
    val r0 = p?.recipe ?: run { LaunchedEffect(Unit) { onBack() }; return }
    val run = remember { CalibRun() }
    val player = remember { TestPlayer() }
    var passes by remember { mutableIntStateOf(Calib.DEFAULT_PASSES) }
    var level by remember { mutableStateOf("보통") }
    DisposableEffect(Unit) { onDispose { player.stop() } }
    // 앱을 나가면 테스트 소리를 멈춤 (멈춰야 다른 앱 EQ 도 다시 걸림). 테스트 중이었으면 돌아왔을 때 이어서
    var resume by remember { mutableStateOf(false) }
    OnAppHidden(onShow = { if (resume) { resume = false; player.restart() } }) {
        if (player.playing) {
            resume = run.phase == "round" || run.phase == "review" || run.phase == "sweep"
            player.stop(); run.listenKey = null
        }
    }
    var askClear by remember { mutableStateOf(false) }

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
        run.reviewCenter.clear(); run.reviewKeys.forEach { run.reviewCenter[it] = r.ear.gains[it] ?: 0.0 }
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
        // 한 번 더 할 단계: 바퀴 결과가 갈렸거나(불확실), 한 바퀴만 했는데 그 안에서 대답이 흔들림
        val split = did.filter { k ->
            val n = run.trials[k]?.size ?: 0
            (n >= 2 && Calib.combine(run.trials.getValue(k)).unc) || (n == 1 && k in run.shaky)
        }
        if (run.pass < passes && did.isNotEmpty()) { run.extra = null; run.phase = "between" }
        else if (split.isNotEmpty() && run.pass < minOf(5, passes + Calib.EXTRA_PASSES)) { run.extra = split.toSet(); run.phase = "between" }
        else startReview()
    }

    fun finishStep() {
        val (_, r) = cur() ?: return
        val k = run.key ?: return
        val st = stepOf(r, k)
        run.touched += k
        run.trials.getOrPut(k) { HashMap() }[run.pass] = run.stair!!.result
        if (run.stair!!.shaky) run.shaky += k else run.shaky -= k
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
        run.listenKey = null
        run.baseline = r.ear.gains; run.touched.clear(); run.review.clear(); run.shaky.clear(); run.pass = 1
        keys.forEach { run.trials.remove(it) }
        run.queue = ArrayList(keys)
        nextStep()
    }

    /** 공진 찾기 표시 → 6k·8k·10k 단계 위치 옮기기 + 골 기록. 옮긴 단계는 값을 지움 */
    fun applySweep(marks: List<Pair<String, Double>>) {
        val (_, r) = cur() ?: return
        val peaks = Sweep.merge(marks.filter { it.first == "peak" }.map { it.second })
        val notches = Sweep.merge(marks.filter { it.first == "notch" }.map { it.second })
        val movable = Calib.STEPS.filter { it.movable }
        val new = Sweep.assign(peaks, movable.map { it.key to it.fc })
        val changed = movable.filter { abs((r.ear.fc[it.key] ?: it.fc) - (new[it.key] ?: it.fc)) >= 1 }.map { it.key }.toSet()
        save(r.copy(ear = r.ear.copy(fc = new, gains = r.ear.gains - changed), earUncertain = r.earUncertain - changed,
            earNotches = notches).refreshFill())
        run.flash = "찾은 공진: " + (if (peaks.isEmpty()) "없음" else peaks.joinToString { "%.2fk".format(it / 1000) }) +
            (if (changed.isNotEmpty()) " · 옮긴 단계는 값을 지웠어요 — 다시 맞춰 주세요" else "")
    }

    fun toneOff() { player.stop(); run.tone = null; run.listenKey = null; run.phase = "idle" }

    val r = r0
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("개인화 (내 귀)", { player.stop(); onBack() })
        if (run.phase == "idle" || run.phase == "done") {
            SweepCard(r, run, onStart = {
                val ear0 = r.earWithoutPeaks()
                val fld = r.fieldFor(e = ear0)
                val spl = Loud.LISTEN_LEVELS.getValue(level) - Loud.REF_BELOW_LISTEN_DB
                player.setFilters(r.allFilters(e = ear0))
                val t = Tone({ f -> Loud.REF_DBFS + Loud.predictedOffsetDb(fld, f, spl, 1000.0) }, run.toneFreq)
                run.tone = t
                run.listenKey = null
                player.setTone(t)
                if (!player.playing) player.start()
                run.marks.clear(); run.phase = "sweep"
            }, onReset = {
                save(r.copy(ear = r.ear.copy(fc = emptyMap()), earNotches = emptyList()).refreshFill())
                run.marks.clear()
                run.flash = "6k·8k·10k 단계를 원래 위치로 돌렸어요"
            })
            Card {
                Text("어느 쪽이 더 크게 들리는지만 골라요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                VSpace(2)
                Hint("조용한 곳에서, 볼륨은 평소 듣는 크기로. " + (if (r.kind == "HP") "헤드폰을 제대로 쓰고" else "이어팁을 끝까지 꽉 끼우고") +
                    " 테스트 중엔 만지지 마세요.", C.Orange)
                More("착용 · 방법 자세히") {
                    Hint(FIT_NOTE[r.kind] ?: FIT_NOTE.getValue("IEM"))
                    VSpace(4)
                    Hint("좁은 대역 노이즈 두 개가 번갈아 나와요 (낮은 소리 = 기준). 평균적인 귀라면 똑같이 크게 들리도록 맞춰 둔 소리라, " +
                        "다르게 들리는 만큼이 내 귀와 평균 귀의 차이예요. 음높이·음색은 신경 쓰지 말고 크기만 비교해요.")
                }
                VSpace(10)
                Text("청취 크기", fontSize = 14.sp)
                Segmented(Loud.LISTEN_LEVELS.keys.map { it to it }, level, { level = it })
                VSpace(6)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("바퀴 수", fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Stepper("$passes", { if (passes > 1) passes-- }, { if (passes < 5) passes++ }, width = 40)
                }
                Hint("기본 1바퀴. 대답이 흔들린 단계만 다시 착용하고 한 번 더 해요. 끝나면 검수에서 0.5dB 씩 다듬을 수 있어요.")
                if (r.deviceFit == null) Hint("⚠ 기기 보정(AutoEQ)이 없어서 타겟 기준으로 예측해요.", C.Orange)
                if (r.df == null) Hint("⚠ 이 장비의 DF 가 없어 등청감 곡선만으로 예측해요.", C.Orange)
                VSpace(8)
                Button({ begin(activeKeys(r)) }, Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("개인화 시작") }
            }
        }
        if (run.phase == "sweep") {
            Card {
                fun setF(f: Double) { run.toneFreq = Sweep.clamp(f); run.tone?.freq = run.toneFreq }
                Text("공진 위치 찾기", fontSize = 14.sp, color = C.Text2)
                Text("%.2f kHz".format(run.toneFreq / 1000), fontSize = 30.sp, fontWeight = FontWeight.Bold)
                Hint("천천히 움직이다 갑자기 커지는 곳에서 멈추고, ◀ ▶ 로 가장 센 자리를 맞춰요.")
                VSpace(4)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon("◀") { setF(Sweep.stepFreq(run.toneFreq, -1)) }
                    Slider(Sweep.freqToPos(run.toneFreq).toFloat(), { setF(Sweep.posToFreq(it.toDouble())) }, Modifier.weight(1f),
                        colors = SliderDefaults.colors(thumbColor = C.Accent, activeTrackColor = C.Accent))
                    RoundIcon("▶") { setF(Sweep.stepFreq(run.toneFreq, 1)) }
                }
                Row(Modifier.padding(horizontal = 44.dp)) {
                    Hint("4k"); androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)); Hint("13k")
                }
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ run.marks += "peak" to run.toneFreq }, Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("여기 튀어요") }
                    OutlinedButton({ run.marks += "notch" to run.toneFreq }, Modifier.weight(1f)) { Text("여기 꺼져요", color = C.Accent) }
                }
                VSpace(6)
                if (run.marks.isEmpty()) Hint("표시한 곳 없음")
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(run.marks.joinToString("  ") { (k, f) -> (if (k == "peak") "▲" else "▽") + "%.2fk".format(f / 1000) },
                        fontSize = 14.sp, modifier = Modifier.weight(1f))
                    TextButton({ run.marks.removeLastOrNull() }) { Text("↶ 지우기", color = C.Text2) }
                }
                VSpace(8)
                Divider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton({ toneOff(); run.flash = "톤을 껐어요. 표시한 건 버렸어요."; run.marks.clear() }) { Text("그만두기", color = C.Text2) }
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    Button({ val m = run.marks.toList(); toneOff(); applySweep(m); run.marks.clear() }, enabled = run.marks.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("적용") }
                }
            }
        }
        if (run.phase == "round") RoundCard(r, run, onAnswer = { which ->
            run.stair?.choose(which); if (run.stair?.done == true) finishStep() else round()
        }, onConfirm = { run.stair?.finish(); finishStep() }, onUndo = { if (run.stair?.undo() == true) round() },
            onSkip = { nextStep() }, onReplay = { round() })
        if (run.phase == "between") Card {
            val what = if (r.kind == "IEM") "팁을 뺐다가 다시 끼워" else "헤드폰을 벗었다가 다시 써"
            Text("${run.pass}바퀴 끝" + if (run.extra != null) " — 결과가 갈린 단계가 있어요" else " (${run.pass}/$passes)", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Hint("$what 주세요. " + if (run.extra != null) "대답이 흔들렸거나 바퀴마다 2dB 넘게 달라서 ${run.extra!!.joinToString("·") { shortName(it) }} 만 한 바퀴 더 해요." else "같은 단계를 한 번 더 해서 결과를 평균내요.")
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
                Text("검수 ${run.reviewPos + 1}/${run.reviewKeys.size}", fontSize = 14.sp, color = C.Text2)
                Text(st.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Hint("맞춘 값이 들어간 소리예요. 두 소리가 비슷한 크기면 '유지', 조금 다르면 − / + 로 다듬고 '유지', " +
                    "믿기 어려우면 '폐기'(맞추기 전 값으로).")
                VSpace(8)
                val c = run.reviewCenter[k] ?: (r.ear.gains[k] ?: 0.0)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    fun adjust(d: Double) {
                        val (_, rr) = cur() ?: return
                        val now = rr.ear.gains[k] ?: 0.0
                        val want = Math.rint((now + d).coerceIn(c - Calib.REVIEW_RANGE_DB, c + Calib.REVIEW_RANGE_DB) * 2) / 2
                        if (abs(want - now) < 1e-9) { run.flash = "맞춘 값 ±%.0fdB 까지만 바꿀 수 있어요".format(Calib.REVIEW_RANGE_DB); return }
                        val (n, v) = rr.applyStep(stepOf(rr, k), want)
                        save(n.copy(earUncertain = n.earUncertain - k))          // 직접 들으며 맞춘 값
                        run.flash = "${st.title}: %+.1f dB — 맞춘 값 대비 %+.1f".format(z1(v), z1(v - c))
                        val (_, r2) = cur() ?: return
                        play(r2, stepOf(r2, k), 0.0, base = false, testFirst = false)
                    }
                    Column(Modifier.weight(1f)) {
                        Text("0.5dB 씩 다듬기", fontSize = 15.sp)
                        Hint("맞춘 값 대비 %+.1f dB".format(z1((r.ear.gains[k] ?: 0.0) - c)))
                    }
                    Stepper("%+.1f dB".format(z1(r.ear.gains[k] ?: 0.0)), { adjust(-Calib.REVIEW_STEP_DB) }, { adjust(Calib.REVIEW_STEP_DB) })
                }
                VSpace(8)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    fun next() {
                        run.reviewPos++
                        val (_, rr) = cur() ?: return
                        val nk = run.reviewKeys.getOrNull(run.reviewPos)
                        if (nk == null) { player.stop(); run.phase = "done" } else play(rr, stepOf(rr, nk), 0.0, base = false, testFirst = false)
                    }
                    Button({ run.review[k] = "keep"; next() }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("유지") }
                    OutlinedButton(modifier = Modifier.weight(1f), onClick = {
                        val (_, rr) = cur() ?: return@OutlinedButton
                        val b = run.baseline[k]
                        save(rr.copy(ear = rr.ear.copy(gains = if (b == null) rr.ear.gains - k else rr.ear.gains + (k to b)), earUncertain = rr.earUncertain - k))
                        run.review[k] = "drop"; next()
                    }) { Text("폐기", color = C.Red) }
                }
            }
        }
        if (run.flash.isNotEmpty()) Hint(run.flash, C.Text, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))

        SectionLabel("단계")
        Card {
            if (run.phase == "idle" || run.phase == "done") {
                Hint(if (run.listenKey != null) "두 소리가 비슷한 크기면 잘 맞은 거예요 · 같은 줄을 다시 누르면 멈춰요"
                    else "단계를 누르면 지금 값이 들어간 비교 소리를 들어요")
                VSpace(4)
            }
            for (st0 in Calib.STEPS) {
                if (!r.ear.active(st0)) continue
                val st = r.ear.step(st0)
                val v = r.ear.gains[st.key]
                val tri = run.trials[st.key].orEmpty()
                val idle = run.phase == "idle" || run.phase == "done"
                val listening = idle && run.listenKey == st.key
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (listening) C.AccentSoft else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable(enabled = idle && v != null) {
                        if (listening) { player.stop(); run.listenKey = null }
                        else {
                            val (_, rr) = cur() ?: return@clickable
                            play(rr, stepOf(rr, st.key), 0.0, base = false, testFirst = false)
                            run.listenKey = st.key
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 3.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(st.title, fontSize = 15.sp, fontWeight = if (st.key == run.key || listening) FontWeight.Bold else FontWeight.Normal)
                        val parts = ArrayList<String>()
                        if (tri.isNotEmpty()) parts += tri.toSortedMap().entries.joinToString(" / ") { "${it.key}바퀴 %+.1f".format(z1(r.bandGain(st, it.value))) }
                        run.review[st.key]?.let { parts += mapOf("keep" to "✔ 유지", "drop" to "✖ 폐기", "auto" to "✔ 자동 유지")[it] ?: it }
                        if (st.key in r.earUncertain) parts += "불확실"
                        if (listening) Text("▶ 재생 중", fontSize = 13.sp, color = C.Accent, fontWeight = FontWeight.SemiBold)
                        else if (parts.isNotEmpty()) Hint(parts.joinToString(" · "))
                    }
                    val shown = if (v == null) "—" else "%+.1f dB".format(z1(r.ear.applied(st.key, r.trebleRel())))
                    if (!idle || v == null) Text(shown, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.width((if (idle) STEPPER_W + 56 + 40 else STEPPER_W).dp))
                    if (idle) {
                        if (v != null) {
                            fun adjust(d: Double) {
                                val (_, rr) = cur() ?: return
                                val now = rr.ear.gains[st.key] ?: return
                                val want = Math.rint((now + d).coerceIn(st.lo, st.hi) * 2) / 2
                                if (abs(want - now) < 1e-9) { run.flash = "${st.title}: 범위(%+.0f ~ %+.0f dB) 끝이에요".format(st.lo, st.hi); return }
                                val (n, got) = rr.applyStep(rr.ear.step(st0), want)
                                save(n.copy(earUncertain = n.earUncertain - st.key))   // 직접 들으며 맞춘 값
                                run.flash = "${st.title}: %+.1f → %+.1f dB".format(z1(now), z1(got)) +
                                    (if (abs(got - want) >= 0.05) " (이웃 단계 제한)" else "")
                                val (_, r2) = cur() ?: return
                                play(r2, stepOf(r2, st.key), 0.0, base = false, testFirst = false)   // 바뀐 값으로 바로 다시 들려줌
                                run.listenKey = st.key
                            }
                            Stepper(shown, { adjust(-Calib.REVIEW_STEP_DB) }, { adjust(Calib.REVIEW_STEP_DB) })
                        }
                        Text("다시", color = C.Accent, fontSize = 15.sp, modifier = Modifier.padding(start = 4.dp)
                            .clip(RoundedCornerShape(8.dp)).clickable { begin(listOf(st.key)) }.padding(horizontal = 6.dp, vertical = 8.dp))
                    }
                }
            }
            if (r.ear.gains.isNotEmpty() && (run.phase == "idle" || run.phase == "done")) {
                TextButton({ askClear = true }) {
                    Text("개인화 전부 지우기", color = C.Red)
                }
            }
            More("값 제한") {
                Hint("고역 피크 합계는 올리는 쪽 +3dB(고음 셸프 포함) · 깎는 쪽 −6dB 로 묶고, 이웃 단계 차이는 6dB 안으로 맞춰요 (PC 와 같음).")
            }
        }
        VSpace(24)
    }
    if (askClear) ConfirmDialog("개인화 전부 지우기", "맞춘 ${r.ear.gains.size}개 단계를 모두 지울까요? 되돌리려면 테스트를 다시 해야 해요.", "지우기", { askClear = false }) {
        cur()?.second?.let { save(it.copy(ear = it.ear.copy(gains = emptyMap()), earUncertain = emptySet())) }
        player.stop(); run.listenKey = null
        run.trials.clear(); run.review.clear()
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
        VSpace(4)
        Divider()
        Row {
            for ((label, act, on) in listOf(Triple("확정", onConfirm, true), Triple("다시 듣기", onReplay, true),
                    Triple("↶ 취소", onUndo, sc.canUndo()), Triple("건너뛰기", onSkip, true)))
                TextButton(act, Modifier.weight(1f), enabled = on) {
                    Text(label, color = if (label == "확정") C.Accent else C.Text2, maxLines = 1, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth())
                }
        }
    }
}

@Composable
private fun SweepCard(r: Recipe, run: CalibRun, onStart: () -> Unit, onReset: () -> Unit) {
    Card {
        Text("공진 위치 찾기 (선택)", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Hint("튀는 곳을 직접 찾아 6k·8k·10k 단계를 내 귀 공진으로 옮겨요. 건너뛰어도 돼요.")
        More("자세히") {
            Hint("4k ~ 13k 사인이에요. 평균 귀라면 어디서나 같은 크기로 들리게 맞춘 소리라, 갑자기 커지는 곳이 내 귀의 공진이에요. " +
                "확 작아지는 곳(골)은 표시만 하고 보정하지 않아요 (착용 깊이에 따라 움직임).")
        }
        val moved = Calib.STEPS.filter { it.movable && it.key in r.ear.fc }.joinToString { "${it.key} → %.1fk".format(r.ear.fc.getValue(it.key) / 1000) }
        VSpace(4)
        KeyValue("단계 위치", moved.ifEmpty { "기본 (6k·8k·10k)" })
        r.ear.fill?.let { Hint("AutoEQ 컷 되돌리기 단계 생김: %.1fkHz (최대 +%.1f dB)".format(it.first / 1000, it.third)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onStart, enabled = run.phase != "sweep") { Text("톤 켜기", color = C.Accent) }
            if (r.ear.fc.isNotEmpty()) TextButton(onReset) { Text("초기화", color = C.Text2) }
        }
    }
}

private const val STEPPER_W = 58

/** − 값 + 묶음 (단계 목록 · 검수 · 바퀴 수에서 같은 모양) */
@Composable
private fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit, width: Int = STEPPER_W) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundIcon("−", onMinus)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1,
            modifier = Modifier.width(width.dp))
        RoundIcon("+", onPlus)
    }
}

/** 작은 동그란 글자 버튼 (− + ◀ ▶) */
@Composable
private fun RoundIcon(label: String, onClick: () -> Unit) =
    Box(Modifier.size(28.dp).clip(CircleShape).background(C.AccentSoft).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, fontSize = if (label == "◀" || label == "▶") 13.sp else 16.sp, color = C.Accent, fontWeight = FontWeight.SemiBold)
    }

private fun shortName(key: String) = mapOf("air" to "초고역", "fill" to "컷 되돌리기")[key] ?: key

/** 0.1 dB 로 반올림, −0.0 은 0.0 으로 */
internal fun z1(v: Double): Double = Math.rint(v * 10) / 10 + 0.0
