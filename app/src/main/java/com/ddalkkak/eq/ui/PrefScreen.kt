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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.model.Profile
import com.ddalkkak.eq.tune.Pref
import com.ddalkkak.eq.tune.Targets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * 취향 (PC 취향 탭과 같은 방식): 저음 → 고음, 단계마다 Harman 2025 프리셋 값 후보를 바꿔 들으며 하나 고르기.
 * 폰에서는 후보 EQ 를 지금 음악 앱 소리에 바로 걸어서 들음 (내 음악 · 지금 출력 그대로). 체감 음량은 후보끼리 맞춤.
 * 값은 고른 뒤에만 보여줌 (숫자·이름에 끌리지 않게), 처음 후보는 무작위.
 */
@Composable
fun PrefScreen(modifier: Modifier, id: String, onBack: () -> Unit) {
    val profiles by AppState.profiles.collectAsState()
    val enabled by AppState.enabled.collectAsState()
    val activeId by AppState.activeId.collectAsState()
    val p = profiles.firstOrNull { it.id == id }
    val r = p?.recipe ?: run { LaunchedEffect(Unit) { onBack() }; return }
    var stage by remember { mutableStateOf<String?>(null) }        // null | bass | treble | done
    var cur by remember { mutableStateOf(0) }
    val chosen = remember { HashMap<String, Double>() }
    var result by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val levels = remember(r.target.name, r.target.isMoa) { r.prefLevels() }
    DisposableEffect(Unit) { onDispose { AppState.preview.value = null } }

    fun candPref(key: String, i: Int): Pref {
        val bass = if (key == "bass") levels.first[i] else chosen["bass"] ?: r.pref.bass
        val treble = if (key == "treble") levels.second[i] else chosen["treble"] ?: r.pref.treble
        return Pref(bass, treble, if (key == "bass" || key == "treble") 0.0 else r.pref.mid)
    }

    /** 후보들을 같은 체감 음량으로 (가장 작은 쪽에 맞춤 → 부스트 없음, 클리핑 없음) */
    fun previews(key: String): List<Profile> {
        val lv = if (key == "bass") levels.first else levels.second
        val fl = lv.indices.map { r.allFilters(p = candPref(key, it)) }
        val ch = p.channels()
        val loud = fl.map { Eq.loudnessOffsetDb(it, 0.0, ch) }
        val t = fl.indices.minOf { loud[it] + Eq.autoPreamp(it.let { i -> fl[i] }) }
        return fl.indices.map { i -> p.copy(filters = fl[i], autoPreamp = false, manualPreamp = t - loud[i]) }
    }
    var prev by remember { mutableStateOf<List<Profile>>(emptyList()) }

    fun listen(i: Int) { cur = i; AppState.preview.value = prev.getOrNull(i) }

    fun startStage(key: String) {
        stage = key
        prev = previews(key)
        listen(Random.nextInt(prev.size))
    }

    fun finish() {
        stage = "done"
        AppState.preview.value = null
        val (n, name, refs) = r.applyPref(chosen["bass"] ?: r.pref.bass, chosen["treble"] ?: r.pref.treble)
        busy = true
        scope.launch {
            val fin = withContext(Dispatchers.Default) { if (n.fitNeedsPrefRefit() || n.deviceFit == null) n.fit().first else n }
            val q = AppState.profiles.value.firstOrNull { it.id == id } ?: return@launch
            AppState.upsert(fin.applyTo(q))
            val pr = fin.prefRel()
            result = (if (name != fin.groupResult) "결과: $name\n" else "") + "타겟 대비 저음 %+.1f · 고음 %+.1f dB".format(z1(pr.bass), z1(pr.treble)) +
                (if (refs.isNotEmpty() && refs != listOf(name)) "\n가까운 프리셋(참고): ${refs.joinToString(" · ")}" else "")
            busy = false
        }
    }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        BackTitle("취향 (저음 · 고음)", { AppState.preview.value = null; onBack() })
        Card {
            Text("음악을 틀어 두고 후보를 바꿔 들으며 골라요", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            VSpace(2)
            Hint("평소 듣는 노래로. 후보끼리 체감 음량은 맞춰 뒀고, 값은 고른 뒤에 보여줘요.")
            if (!enabled) { VSpace(4); Hint("⚠ EQ 가 꺼져 있어요. 홈에서 EQ 를 켜야 후보가 들려요.", C.Orange) }
            More("자세히") {
                Hint("후보는 Harman 2025 연구의 청취자 그룹(C1~C4)·평균 값이에요.")
                if (activeId != id) Hint("고르는 동안은 이 프로필의 후보가 들리고, 끝나면 원래 사용 중인 프로필로 돌아가요.")
                if (!r.target.isMoa) Hint("지금 타겟(${r.target.name})은 그대로 두고 하만 그룹 간 차이만큼 저음·고음을 바꿔요.")
            }
        }
        when (stage) {
            null, "done" -> Card {
                val pr = r.prefRel()
                KeyValue("지금 (타겟 대비)", "저음 %+.1f · 고음 %+.1f dB".format(z1(pr.bass), z1(pr.treble)))
                result?.let { VSpace(4); Hint(it, C.Text) }
                if (busy) { VSpace(4); CircularProgressIndicator(color = C.Accent) }
                VSpace(10)
                Button({ chosen.clear(); result = null; startStage("bass") }, Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("취향 맞추기 시작") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton({ chosen.clear(); chosen["bass"] = r.pref.bass; startStage("treble") }) { Text("고음만 다시", color = C.Accent) }
                    TextButton({
                        val avg = if (r.target.isMoa) Targets.MOA_FAMILY[0] else null
                        val n = if (avg != null) r.copy(target = r.target.copy(name = avg.first, preset = avg.second), pref = avg.second, groupResult = null)
                            else r.copy(pref = r.target.defaultPref(), groupResult = null)
                        AppState.upsert(n.applyTo(p)); result = null
                    }) { Text("기본값으로", color = C.Text2) }
                }
            }
            else -> Card {
                val key = stage!!
                val lv = if (key == "bass") levels.first else levels.second
                Text(if (key == "bass") "1/2. 저음 양" else "2/2. 고음 밝기", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Hint(if (key == "bass") "킥·베이스의 양이 가장 좋은 걸 골라 주세요." else "보컬·심벌의 밝기가 가장 좋은 걸 골라 주세요.")
                VSpace(8)
                val axis = if (key == "bass") "저음 적게" to "저음 많이" else "어둡게" to "밝게"
                Row(Modifier.padding(bottom = 4.dp)) { Hint(axis.first); androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)); Hint(axis.second) }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (i in lv.indices) {
                        if (i == cur) Button({ listen(i) }, Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("${i + 1}") }
                        else OutlinedButton({ listen(i) }, Modifier.weight(1f)) { Text("${i + 1}", color = C.Accent) }
                    }
                }
                VSpace(8)
                Button({
                    chosen[key] = lv[cur]
                    if (key == "bass" && !chosen.containsKey("treble")) startStage("treble") else finish()
                }, colors = ButtonDefaults.buttonColors(containerColor = C.Accent)) { Text("이걸로 할게요") }
                if (key == "treble" && chosen.containsKey("bass")) TextButton({ chosen.remove("bass"); startStage("bass") }) { Text("↶ 저음 다시", color = C.Text2) }
                TextButton({ stage = null; AppState.preview.value = null }) { Text("그만두기", color = C.Text2) }
            }
        }
        VSpace(24)
    }
}
