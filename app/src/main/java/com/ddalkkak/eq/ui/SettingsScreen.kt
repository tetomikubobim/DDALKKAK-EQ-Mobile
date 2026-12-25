package com.ddalkkak.eq.ui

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.BuildConfig
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.AudioInfo
import com.ddalkkak.eq.engine.Updater
import com.ddalkkak.eq.model.Backup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsScreen(modifier: Modifier, onOpenLink: () -> Unit) {
    val autoSwitch by AppState.autoSwitch.collectAsState()
    val deviceMap by AppState.deviceMap.collectAsState()
    val profiles by AppState.profiles.collectAsState()
    val output by AppState.output.collectAsState()
    val mode by AppState.attachMode.collectAsState()
    val enabled by AppState.enabled.collectAsState()
    val running by AppState.serviceRunning.collectAsState()
    val log by AppState.sessionLog.collectAsState()
    val method by AppState.detectMethod.collectAsState()
    val bootStart by AppState.bootStart.collectAsState()
    val limiter by AppState.limiter.collectAsState()
    val pairing by AppState.pairing.collectAsState()
    // 다른 화면(시스템 창)에서 돌아오면 배터리·권한 상태를 다시 읽음
    var resumeTick by remember { mutableIntStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeTick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val ctx = LocalContext.current
    val hasDump = remember(resumeTick) {
        ctx.checkSelfPermission(android.Manifest.permission.DUMP) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val hideIcon by AppState.hideIcon.collectAsState()
    val dpFrame by AppState.dpFrameMs.collectAsState()
    val noCapture by AppState.noCaptureApps.collectAsState()
    var showMeasure by remember { mutableStateOf(false) }
    if (showMeasure) MeasureDialog { showMeasure = false }
    val processing by AppState.processing.collectAsState()
    val excluded by AppState.excludedApps.collectAsState()
    val seenApps by AppState.seenApps.collectAsState()
    val live by AppState.liveSessions.collectAsState()
    val attached by AppState.attachedSessions.collectAsState()
    var showInfo by remember { mutableStateOf(false) }
    if (showInfo) AudioInfoDialog(attached) { showInfo = false }

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LargeTitle("설정")

        Card(onClick = onOpenLink) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("PC 연결", fontSize = 16.sp)
                    Hint(pairing?.let { "페어링됨 · ${it.pcName.ifBlank { it.pcId }}" } ?: "PC 프로그램과 페어링 안 됨")
                }
                Text("›", fontSize = 22.sp, color = C.Text2)
            }
        }

        SectionLabel("출력 기기별 자동 전환")
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("자동 전환", fontSize = 16.sp)
                    Hint("지금 출력: ${output?.name ?: "-"}")
                }
                Switch(autoSwitch, { AppState.setAutoSwitch(it) }, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
            }
            if (deviceMap.isNotEmpty()) VSpace(6)
            deviceMap.entries.forEachIndexed { i, (key, id) ->
                if (i > 0) HorizontalDivider(color = C.Line)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(AppState.deviceLabel(key), fontSize = 15.sp)
                        Hint("→ " + (profiles.firstOrNull { it.id == id }?.name ?: "(지워진 프로필)"))
                    }
                    TextButton({ AppState.unlinkDevice(key) }) { Text("해제", color = C.Accent) }
                }
            }
            if (deviceMap.isEmpty()) Hint("연결은 프로필 화면의 '지금 출력에 연결'에서 해요.")
        }

        SectionLabel("화면")
        Card {
            val theme by AppState.theme.collectAsState()
            Text("테마", fontSize = 16.sp)
            VSpace(6)
            Segmented(listOf("system" to "폰 설정 따라", "light" to "밝게", "dark" to "어둡게"), theme, { AppState.setTheme(it) })
        }

        SectionLabel("동작")
        Card {
            SettingSwitch("재부팅 뒤 자동 시작", null, bootStart) { AppState.setBootStart(it) }
            HorizontalDivider(color = C.Line)
            SettingSwitch("클리핑 방지 리미터", "0 dBFS 를 넘으려는 순간만 눌러요", limiter) { AppState.setLimiter(it) }
            HorizontalDivider(color = C.Line)
            Column(Modifier.padding(vertical = 4.dp)) {
                Text("저음 정확도 (EQ 처리 단위)", fontSize = 16.sp)
                VSpace(4)
                // 폰 EQ 엔진은 처리 단위를 2의 거듭제곱 샘플로 올림 → 실제로 다른 값은 이 넷뿐 (48kHz: 512·1024·2048·4096)
                Segmented(listOf("10" to "11ms", "20" to "21ms 기본", "40" to "43ms", "85" to "85ms"),
                    dpFrame.toInt().toString(), { AppState.setDpFrameMs(it.toFloat()) })
                VSpace(4)
                Hint(when (dpFrame.toInt()) {
                    10 -> "게임·영상용. 저음 셸프 1dB 안팎, 200Hz 아래 좁은 피크는 2~3dB 틀어질 수 있어요. 중고음은 그대로"
                    20 -> "권장. 저음 셸프 0.3dB, 100Hz 근처 좁은 피크만 1~2dB"
                    40 -> "음악용. 저음 셸프 0.1dB, 좁은 저음 피크 1dB 안팎"
                    else -> "저음까지 거의 정확. 영상은 입 모양이 살짝 어긋날 수 있어요"
                })
                TextButton({ showMeasure = true }) { Text("지금 프로필로 비교 (계산)", color = C.Accent, fontSize = 13.sp) }
            }
            HorizontalDivider(color = C.Line)
            SettingSwitch("상태 표시줄 아이콘 숨기기", "알림을 '최소'로 낮춰 위쪽 아이콘만 숨겨요", hideIcon) { AppState.setHideIcon(it) }
        }

        SectionLabel("모든 앱 컨볼루션")
        DirectCard(resumeTick)

        SectionLabel("재생 앱별 EQ")
        Card {
            if (mode == "global") Hint("⚠ 전역 모드에선 앱별로 나눌 수 없어요.", C.Orange)
            if (seenApps.isEmpty()) Hint("EQ 를 켠 채로 재생하면 여기에 나와요.")
            val playingPkgs = live.values.toSet()
            val direct by AppState.directCapture.collectAsState()      // 직접 캡처면 캡처를 막는 앱도 컨볼루션
            val eqPkgs = live.filterKeys { it in attached }.values.toSet()
            val sounding by AppState.playingApps.collectAsState()
            val longApps by AppState.longApps.collectAsState()
            val kinds = remember(seenApps.keys) { AppKinds(ctx, seenApps.keys) }
            val (main, rest) = splitApps(seenApps, excluded, sounding + if (mode == "conv" && !direct) noCapture else emptySet(),
                longApps, kinds.media, kinds.launchable)
            var showRest by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            val apps = if (showRest) main + rest else main
            if (main.isEmpty() && rest.isNotEmpty()) Hint("음악 · 영상 앱을 재생하면 여기에 나와요.")
            apps.forEachIndexed { i, pkg ->
                if (i > 0) HorizontalDivider(color = C.Line)
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(appLabel(ctx, pkg), fontSize = 15.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (pkg in eqPkgs) Badge("EQ 적용 중", C.Accent)
                            else if (pkg in playingPkgs) Badge("재생 중", C.Text2)
                            if (pkg in excluded) Badge("제외", C.Orange)
                            if (mode == "conv" && !direct && pkg in noCapture) Badge("캡처 안 됨 → 일반 EQ", C.Text2)
                        }
                        if (mode == "conv" && !direct && pkg in noCapture) {
                            TextButton({ AppState.markNoCapture(pkg, false) }) { Text("컨볼루션 다시 시도", color = C.Accent, fontSize = 13.sp) }
                        }
                    }
                    TextButton({ AppState.forgetApp(pkg) }) { Text("지우기", color = C.Text2, fontSize = 13.sp) }
                    Switch(pkg !in excluded, { AppState.setAppExcluded(pkg, !it) },
                        colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
                }
            }
            if (rest.isNotEmpty()) TextButton({ showRest = !showRest }) {
                Text(if (showRest) "▴ 접기" else "▾ 잠깐 소리 낸 앱 ${rest.size}개", color = C.Accent, fontSize = 13.sp)
            }
        }

        SectionLabel("다른 EQ 앱")
        Card {
            SettingSwitch("오디오 처리", if (processing) null else "꺼짐: 소리를 건드리지 않아요 (다른 EQ 앱에 양보)", processing) {
                AppState.setProcessing(it)
            }
            val others = remember(resumeTick) { AudioInfo.otherEqApps(ctx) }
            val apps = others.filter { !it.system }
            val sys = others.filter { it.system }
            if (apps.isNotEmpty()) {
                VSpace(6)
                Hint("⚠ 다른 EQ 앱이 깔려 있어요. 같이 쓰면 효과가 겹칠 수 있으니 하나만 쓰세요.", C.Orange)
                for (a in apps) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.label, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    TextButton({ openAppDetails(ctx, a.pkg) }) { Text("앱 정보", color = C.Accent) }
                }
            }
            if (sys.isNotEmpty()) {
                VSpace(6)
                Hint("폰 기본 효과(${sys.joinToString { it.label }})도 겹쳐 걸려요. 꺼 두는 걸 권장해요.")
                TextButton({ runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)) } }) {
                    Text("소리 설정 열기", color = C.Accent)
                }
            }
        }

        SectionLabel("백업")
        BackupCard()

        SectionLabel("기타")
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("재생 중인 오디오 정보", fontSize = 15.sp, modifier = Modifier.weight(1f))
                TextButton({ showInfo = true }) { Text("보기", color = C.Accent) }
            }
            HorizontalDivider(color = C.Line)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("상단 바 빠른 설정 버튼", fontSize = 15.sp, modifier = Modifier.weight(1f))
                if (android.os.Build.VERSION.SDK_INT >= 33) TextButton({ requestAddTile(ctx) }) { Text("추가", color = C.Accent) }
            }
            More("추가 · 빼는 법") {
                Hint("추가: 상단 바 → 연필(편집) → '딸깍 EQ' 를 버튼 모음으로 끌어다 놓기\n" +
                    "빼기: 같은 편집 화면에서 '딸깍 EQ' 를 길게 눌러 아래쪽으로 (앱이 직접 뺄 수는 없어요)")
            }
            HorizontalDivider(color = C.Line)
            val ignoring = remember(resumeTick) { isIgnoringBattery(ctx) }
            KeyValue("배터리 최적화", if (ignoring) "제외됨" else "적용 중 (EQ 가 멈출 수 있음)", if (ignoring) C.Text else C.Orange)
            Row {
                if (!ignoring) TextButton({ requestIgnoreBattery(ctx) }) { Text("최적화에서 제외", color = C.Accent) }
                TextButton({ openAppDetails(ctx) }) { Text("앱 정보", color = C.Accent) }
            }
            Hint("삼성: 앱 정보 → 배터리 → '제한 없음'")
        }

        SectionLabel("진단")
        Card {
            KeyValue("EQ 서비스", if (running) "동작 중" else if (enabled) "시작 안 됨" else "꺼짐",
                if (running) C.Text else C.Text2)
            KeyValue("재생 앱 찾기", if (mode != "global") method else "전역 모드라 안 씀")
            KeyValue("DUMP 권한", if (hasDump) "있음" else "없음", if (hasDump) C.Text else C.Orange)
            if (!hasDump) {
                Hint("유튜브처럼 재생을 알려 주지 않는 앱에도 걸려면 필요해요 (한 번 주면 계속 유지).")
                More("권한 주는 법") { DumpGuide(resumeTick) }
            }
            VSpace(6)
            if (log.isEmpty()) {
                Hint("받은 세션이 없어요. 재생 앱에서 멈췄다 다시 재생해 보세요.")
            } else {
                val fmt = SimpleDateFormat("HH:mm:ss", Locale.KOREA)
                for (e in log) {
                    Text("${fmt.format(Date(e.time))}  ${e.pkg.ifBlank { "(이름 없음)" }}  #${e.session}  ${e.what} → ${e.result}",
                        fontSize = 12.sp, color = if (e.result.startsWith("붙이기 실패")) C.Red else C.Text)
                }
                TextButton({ AppState.sessionLog.value = emptyList() }) { Text("기록 지우기", color = C.Accent) }
            }
        }

        SectionLabel("업데이트")
        UpdateCard()

        SectionLabel("정보")
        Card {
            KeyValue("버전", BuildConfig.VERSION_NAME)
            VSpace(6)
            Text("GitHub", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            LinkRow("이 앱 (안드로이드)", APP_REPO)
            LinkRow("PC 프로그램 (측정 · AutoEQ · 개인화)", PC_REPO)
        }

        SectionLabel("개발자에게")
        FeedbackCard()
        VSpace(24)
    }
}

/** 백업 (zip 으로 저장) · 복원 (합치기) */
@Composable
private fun BackupCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var msg by remember { mutableStateOf<Pair<String, androidx.compose.ui.graphics.Color>?>(null) }
    var pending by remember { mutableStateOf<Backup.Content?>(null) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            msg = withContext(Dispatchers.IO) {
                runCatching {
                    val n = ctx.contentResolver.openOutputStream(uri)!!.use { Backup.write(ctx, it, BuildConfig.VERSION_NAME) }
                    "✔ 프로필 ${n}개와 설정을 저장했어요" to C.Text
                }.getOrElse { "⚠ 저장하지 못했어요: ${it.message}" to C.Red }
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)!!.use { Backup.read(it) } }
            }.onSuccess { pending = it }.onFailure { msg = "⚠ " + (it.message ?: "읽지 못했어요") to C.Red }
        }
    }
    Card {
        Hint("프로필(필터 · 좌우 · 그래프 · FIR)과 설정을 파일 하나로 저장해요. 폰을 바꾸거나 앱을 다시 깔 때 써요.")
        VSpace(6)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ saver.launch(Backup.fileName()) }) { Text("백업 저장", color = C.Accent) }
            OutlinedButton({ picker.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text("복원", color = C.Accent) }
        }
        msg?.let { (t, c) -> VSpace(4); Hint(t, c) }
    }
    pending?.let { c ->
        var withSettings by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text("백업 복원") },
            text = {
                Column {
                    Text("프로필 ${c.profiles.size}개: " + c.profileNames.take(6).joinToString() + if (c.profiles.size > 6) " …" else "")
                    if (c.missing > 0) Hint("⚠ 백업에 있는 프로필 ${c.missing}개는 읽지 못했어요.", C.Red)
                    VSpace(4)
                    Hint("같은 프로필은 백업 값으로 덮어쓰고, 백업에 없는 프로필은 그대로 둬요.")
                    if (c.settings != null) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("설정도 복원", modifier = Modifier.weight(1f))
                        Switch(withSettings, { withSettings = it }, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
                    }
                }
            },
            confirmButton = {
                TextButton({
                    pending = null
                    scope.launch {
                        msg = withContext(Dispatchers.IO) {
                            runCatching { Backup.apply(ctx, c, withSettings); null }.exceptionOrNull()
                        }?.let { "⚠ 복원하지 못했어요: ${it.message}" to C.Red }
                            ?: run { AppState.reload(); "✔ 프로필 ${c.profiles.size}개를 복원했어요" to C.Text }
                    }
                }) { Text("복원", color = C.Accent) }
            },
            dismissButton = { TextButton({ pending = null }) { Text("취소") } },
        )
    }
}

/** GitHub 릴리스 업데이트 */
@Composable
private fun UpdateCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by Updater.status.collectAsState()
    val busy by Updater.busy.collectAsState()
    val auto by AppState.autoUpdate.collectAsState()
    var found by remember { mutableStateOf<Updater.Release?>(null) }
    Card {
        KeyValue("지금 버전", BuildConfig.VERSION_NAME)
        if (status.isNotEmpty()) Hint(status, if (status.startsWith("⚠")) C.Red else C.Text2)
        found?.let { r -> if (r.notes.isNotBlank()) More("${r.version} 바뀐 점") { Hint(r.notes) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ scope.launch { found = withContext(Dispatchers.IO) { Updater.run(ctx.applicationContext, false, false) } } },
                enabled = !busy) { Text("업데이트 확인", color = C.Accent) }
            found?.let { r ->
                OutlinedButton({ scope.launch { withContext(Dispatchers.IO) { Updater.run(ctx.applicationContext, true, false) } } },
                    enabled = !busy) { Text("${r.version} 설치", color = C.Accent) }
            }
        }
        HorizontalDivider(color = C.Line)
        SettingSwitch("자동 업데이트", "하루에 한 번, 앱을 열 때 새 버전이 있으면 받아서 설치해요. 안드로이드 12+ 는 첫 번째만 확인 창", auto) {
            AppState.setAutoUpdate(it)
        }
    }
}

@Composable
private fun SettingSwitch(title: String, hint: String?, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp)
            if (hint != null) Hint(hint)
        }
        Switch(on, onChange, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
    }
}

/** 상단 바에 '딸깍 EQ' 버튼을 추가할지 시스템이 물어봄 (안드로이드 13+) */
private fun requestAddTile(ctx: android.content.Context) {
    if (android.os.Build.VERSION.SDK_INT < 33) return
    runCatching {
        ctx.getSystemService(android.app.StatusBarManager::class.java).requestAddTileService(
            android.content.ComponentName(ctx, com.ddalkkak.eq.engine.EqTileService::class.java),
            "딸깍 EQ",
            android.graphics.drawable.Icon.createWithResource(ctx, com.ddalkkak.eq.R.drawable.ic_stat_face),
            ctx.mainExecutor,
        ) { }
    }
}

const val DUMP_CMD = "adb shell pm grant com.ddalkkak.eq android.permission.DUMP"
const val APP_REPO = "https://github.com/tetomikubobim/DDALKKAK-EQ-Mobile"
const val PC_REPO = "https://github.com/tetomikubobim/DDALKKAK-EQ_Customization_AutoEQ_Tool"
/** 폰만으로 (Termux): 페어링 → 연결 → 권한 */
val TERMUX_CMD = listOf(
    "pkg install -y android-tools",
    "adb pair 127.0.0.1:<페어링 포트> <6자리 코드>",
    "adb connect 127.0.0.1:<무선 디버깅 포트>",
    "adb shell pm grant com.ddalkkak.eq android.permission.DUMP",
).joinToString("\n")

/** 누르면 브라우저로 여는 링크 한 줄 */
@Composable
private fun LinkRow(label: String, url: String) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().clickable {
        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }.padding(vertical = 6.dp)) {
        Text(label, fontSize = 15.sp, color = C.Accent)
        Text(url.removePrefix("https://"), fontSize = 12.sp, color = C.Text2)
    }
}

/** 시스템 설정 화면 열기 (기기에 없으면 일반 설정으로) */
private fun openSettings(ctx: android.content.Context, action: String) {
    runCatching { ctx.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS)) } }
}

private fun globalOn(ctx: android.content.Context, key: String): Boolean =
    runCatching { android.provider.Settings.Global.getInt(ctx.contentResolver, key, 0) == 1 }.getOrDefault(false)

/** 단계 한 줄: ✔/번호 + 설명 + 바로가기 버튼 */
@Composable
private fun Step(n: Int, done: Boolean, text: String, button: String? = null, onClick: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (done) "✔" else "$n", color = if (done) C.Accent else C.Text2, fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 8.dp))
        Text(text, fontSize = 13.sp, color = if (done) C.Text2 else C.Text, modifier = Modifier.weight(1f))
        if (button != null) TextButton(onClick) { Text(button, color = C.Accent, fontSize = 13.sp) }
    }
}

/** DUMP 권한 주는 법 (PC 프로그램 / adb / 폰만으로). tick: 설정 화면에서 돌아올 때마다 상태 다시 읽기 */
@Composable
fun DumpGuide(tick: Int = 0) {
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val ctx = LocalContext.current
    val nl = "\n"
    val devOn = remember(tick) { globalOn(ctx, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED) }
    val usbOn = remember(tick) { globalOn(ctx, android.provider.Settings.Global.ADB_ENABLED) }
    val wifiOn = remember(tick) { globalOn(ctx, "adb_wifi_enabled") }
    Text("PC 프로그램으로 (쉬움)", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Step(1, devOn, "개발자 옵션 켜기: 휴대전화 정보 → 소프트웨어 정보 → '빌드번호' 7번 누르기",
        if (devOn) null else "열기") { openSettings(ctx, android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS) }
    Step(2, usbOn, "개발자 옵션 → 'USB 디버깅' 켜기", if (devOn && !usbOn) "열기" else null) {
        openSettings(ctx, android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    }
    Step(3, false, "PC 에 USB 로 연결 → 폰에 뜨는 'USB 디버깅 허용'에서 허용 (화면 잠금을 풀어 둬요)")
    Step(4, false, "PC 프로그램 → ⚙ 설정 → 폰 앱 → '폰 설정' → '재생 앱 찾기 권한만'")
    Hint("데이터 케이블이어야 해요 (충전 전용 케이블이면 PC 에서 폰이 안 보여요). 끝나면 USB 디버깅은 꺼도 돼요.")
    VSpace(8)
    Text("adb 를 직접 쓴다면", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    Text(DUMP_CMD, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = C.Text)
    TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(DUMP_CMD)) }) { Text("명령 복사", color = C.Accent) }
    Text("PC 없이 폰만으로 (안드로이드 11+, 와이파이 필요)", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    val termux = remember(tick) { runCatching { ctx.packageManager.getPackageInfo("com.termux", 0); true }.getOrDefault(false) }
    Step(1, devOn, "개발자 옵션 켜기 (위 1번과 같아요)", if (devOn) null else "열기") {
        openSettings(ctx, android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)
    }
    Step(2, termux, "Termux 설치 (F-Droid 판. 플레이 스토어 판은 오래돼서 안 돼요)", if (termux) null else "받기") {
        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://f-droid.org/packages/com.termux/"))) }
    }
    Step(3, wifiOn, "개발자 옵션 → '무선 디버깅' 켜기 (Termux 와 화면 분할로 띄워 두기)", if (devOn && !wifiOn) "열기" else null) {
        openSettings(ctx, android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
    }
    Step(4, false, "무선 디버깅 → '페어링 코드로 기기 페어링'의 포트 · 6자리 코드로 아래 2번째 줄 (창이 닫히면 코드가 바뀌어요)")
    Step(5, false, "무선 디버깅 첫 화면의 포트(페어링 포트와 달라요)로 3번째 줄 → 마지막 줄")
    VSpace(4)
    Text(TERMUX_CMD, fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = C.Text)
    TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(TERMUX_CMD)) }) { Text("명령 복사", color = C.Accent) }
    Hint("LADB 같은 '폰 안 adb' 앱도 돼요. 끝나면 디버깅은 꺼도 돼요.")
}
