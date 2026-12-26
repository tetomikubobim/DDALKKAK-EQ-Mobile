package com.ddalkkak.eq.engine

import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 전역 PEQ 서비스 (켜 둔 동안 포그라운드).
 * - session 모드: 재생 앱의 오디오 세션마다 DynamicsProcessing.
 *   세션은 ① 재생 앱이 알려 주는 것(ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION) ② 재생 목록에서 찾은 것(SessionWatcher)
 * - global 모드: 전역 세션 0 하나 (앱별로 나눌 수 없음. 지원 중단 예정이라 기기에 따라 안 됨)
 * 붙일지는 reconcile() 한 곳에서: 오디오 처리 켬 && 그 앱을 제외하지 않음.
 */
class EqService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /**
     * 세션마다 효과 하나. 컨볼루션 중 '캡처되는 앱'은 같은 효과를 음소거 값으로 바꿔 원래 소리를 끔 (캡처 안 되는 앱은 일반 EQ).
     * 모드를 바꿀 때 효과를 떼었다 붙이지 않고 값만 바꿔서, 그 사이 프리앰프가 빠진 큰 소리가 새지 않게 함.
     */
    private val engine = EqEngine("EqService")
    private val startGuard = StartGuard()
    private var mode: String? = null
    private var watcher: SessionWatcher? = null
    private val live = LinkedHashMap<Int, String>()      // 지금 살아 있는 세션 → 패키지 ("" = 모름)
    private val reported = HashSet<Int>()                // 붙이기 실패를 이미 기록한 세션
    private var ready = false                            // 포그라운드로 시작됨

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null) return
            val s = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
            if (s <= 0) return
            val pkg = i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME).orEmpty()
            val w = watcher
            if (i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION) { if (sessionOpened(s, pkg, "재생 앱이 알림")) w?.opened(s) }
            // 닫았다고 알리고도 계속 재생하는 앱이 있어서 재생 목록으로 확인한 뒤에 뗌
            else if (w != null) w.closed(s) else sessionClosed(s, pkg)
        }
    }

    @Synchronized
    private fun sessionOpened(s: Int, pkg: String, via: String): Boolean {
        if (s in AppState.ownSessions) return true
        val known = live.containsKey(s)
        live[s] = pkg.ifBlank { live[s].orEmpty() }
        if (pkg.isNotBlank()) AppState.markSeen(pkg)
        if (mode == "global") { publish(); return true }      // 전역 모드: 기억만 (앱 세션으로 돌아갈 때 바로 붙이려고)
        reconcile()
        val ok = s in engine.sessions
        val why = whyNot(live[s].orEmpty())
        live[s].orEmpty().let { p -> if (p.isNotEmpty()) AppState.refusedApps.value = if (!ok && why == null && engine.refused) AppState.refusedApps.value + p else AppState.refusedApps.value - p }
        if (!known || ok) {
            when {
                ok -> AppState.logSession(pkg.ifBlank { "($via)" }, s, "열림", "적용")
                why != null -> AppState.logSession(pkg.ifBlank { "($via)" }, s, "열림", why)
                reported.add(s) -> AppState.logSession(pkg.ifBlank { "($via)" }, s, "열림", "붙이기 실패: ${engine.lastError} (다시 시도 중)")
            }
        }
        // 제외했거나 처리를 꺼서 안 붙인 건 '처리 끝' (다시 시도 안 함). 실패만 다시 시도
        return ok || why != null
    }

    @Synchronized
    private fun sessionClosed(s: Int, name: String = "") {
        val pkg = name.ifBlank { live[s].orEmpty() }
        if (live.remove(s) == null && s !in engine.sessions) return
        reported.remove(s); preConvSessions.remove(s)
        AppState.refusedApps.value -= pkg
        engine.detach(s)
        AppState.logSession(pkg, s, "닫힘", "해제")
        publish()
    }

    @Volatile private var lastParams: EngineParams = EngineParams.OFF

    /** 앱마다 EQ 를 붙일 때만 (전역 모드는 늘 걸려 있고, 컨볼루션 중에는 우리 소리까지 작아지므로 안 씀) */
    private fun setStartGuard() {
        val p = lastParams
        startGuard.setGain(if (p.enabled && mode != "global" && !AppState.convRunning.value && AppState.processing.value) maxOf(p.gainL, p.gainR) else 0f)
    }

    /** 효과가 떨어져 나간 세션을 다시 붙임. 안 되면 찾는 쪽이 이어서 시도 */
    private fun reattach(lost: List<Int>) {
        if (lost.isEmpty()) return
        reconcile()
        for (s in lost) if (s !in engine.sessions) watcher?.lost(s)
    }

    /** 출력 기기가 바뀌어 프로필이 바뀌기 직전: 새 값을 계산하는 동안 프리앰프부터 내리고, 컨볼루션은 잠깐 줄여 둠 */
    private fun guardSwitch(p: com.ddalkkak.eq.model.Profile) {
        val (l, r) = EqEngine.gains(p, AppState.fir(p))
        engine.guard(l, r)
        conv?.hold()
        // 그사이 출력이 도로 바뀌어 새 값이 안 오면 원래 값으로
        scope.launch { kotlinx.coroutines.delay(1500); if (engine.guarded) engine.update(lastParams) }
    }

    /** 이 앱에 EQ 를 안 거는 이유 (걸어야 하면 null) */
    private fun whyNot(pkg: String): String? = when {
        !AppState.processing.value -> "오디오 처리 꺼짐 (다른 EQ 앱에 양보)"
        pkg.isNotBlank() && pkg in AppState.excludedApps.value -> "제외한 앱"
        else -> null
    }

    /** 살아 있는 세션마다 붙일지 떼어 낼지 맞춤 (앱 제외 · 오디오 처리 스위치가 바뀌면 바로 반영) */
    @Synchronized
    private fun reconcile() {
        if (mode == "global") {
            val want = AppState.processing.value
            if (want && 0 !in engine.sessions) engine.attach(0) else if (!want) engine.detach(0)
            // 세션 0 을 먼저 붙인 뒤 앱별 효과를 뗌 (그 사이 EQ 가 빠지는 틈이 없게)
            for (s in engine.sessions.toList()) if (s != 0) engine.detach(s)
        } else {
            val convOn = AppState.convRunning.value
            for ((s, pkg) in live) {
                val want = whyNot(pkg) == null
                // 컨볼루션 중: 캡처되는 앱은 원래 소리를 끄고(캡처본에 IR), 캡처 안 되는 앱은 일반 EQ
                // 캡처를 시작하기 전부터 있던 재생은 캡처 경로로 안 넘어와서(앱이 새로 재생을 만들어야 넘어옴) 일반 EQ 로 둠
                val mute = want && convOn && !directPass && pkg !in AppState.noCaptureApps.value && s !in preConvSessions
                if (want) engine.attach(s, mute, directPass)          // 이미 붙어 있으면 값만 (EQ ↔ 음소거 ↔ 통과)
                else if (s in engine.sessions) engine.detach(s)
            }
            // 전역에서 넘어왔으면: 앱별 효과를 다 붙인 뒤에 세션 0 을 뗌
            if (0 in engine.sessions) engine.detach(0)
        }
        publish()
    }

    private fun publish() {
        AppState.sessionCount.value = engine.sessions.size
        AppState.liveSessions.value = live.toMap()
        AppState.attachedSessions.value = engine.sessions.toSet()
    }

    override fun onCreate() {
        super.onCreate()
        AppState.init(this)
        // 시스템이 백그라운드에서 다시 살린 경우 등: 포그라운드가 거부되면 조용히 끝냄 (앱을 열거나 알림의 '켜기'로 다시 시작)
        if (!startAsForeground()) { Notifier.showOff(this, true); stopSelf(); return }
        ready = true
        AppState.serviceReady()
        AppState.serviceRunning.value = true
        if (AppState.enabled.value) Notifier.showOff(this, false)
        val f = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_EXPORTED)

        engine.frameMs = AppState.dpFrameMs.value
        AppState.beforeSwitch = ::guardSwitch
        scope.launch { AppState.attachMode.collect { m -> switchMode(m) } }
        scope.launch {
            // 처리 단위를 바꾸면 효과를 새로 만들어야 함 (설정이 만들 때만 적용됨)
            AppState.dpFrameMs.collect { v ->
                if (v != engine.frameMs) synchronized(this@EqService) { engine.rebuild(v); reconcile() }
            }
        }
        scope.launch {
            combine(AppState.excludedApps, AppState.processing) { _, _ -> Unit }.collect { reconcile(); setStartGuard() }
        }
        scope.launch {
            // 자동으로 쉬면 컨볼루션(재생 캡처)도 멈춤 (원래 소리 그대로)
            AppState.autoPaused.collect { if (!it) resumeDirect() else if (conv != null) stopConv() }
        }
        scope.launch { DirectStart.state.collect { if (it == DirectStart.State.ON) resumeDirect() } }
        scope.launch(Dispatchers.IO) {
            // 재부팅 · 업데이트로 풀린 직접 캡처 권한을 조건이 맞을 때 스스로 다시 켬 (켜지면 앱이 다시 시작됨)
            while (true) { kotlinx.coroutines.delay(2000); runCatching { DirectStart.tick(applicationContext) } }
        }
        scope.launch {
            // 취향 고르기 중이면 후보(preview)를 지금 프로필 대신. 개인화 테스트 중(testing)이면 끔 (테스트 소리에 EQ 를 직접 걸어서)
            combine(AppState.current(), AppState.enabled, AppState.testing, AppState.compare, AppState.bypass) { prof, on, test, cmp, byp ->
                arrayOf<Any?>(prof, on && !test, cmp, byp)
            }.combine(AppState.autoPaused) { a, paused -> if (paused) arrayOf<Any?>(a[0], false, a[2], a[3]) else a }   /* 출력 기기에 맞는 프로필 없음 → 쉼 */
            .combine(AppState.limiter) { a, lim -> a to lim }.combine(AppState.dpFrameMs) { (a, lim), frame ->
                Triple(a, lim, frame)
            }.map { (a, lim, frame) ->
                val prof = a[0] as com.ddalkkak.eq.model.Profile?
                EqEngine.render(prof, a[1] as Boolean, a[2] as Boolean, a[3] as Boolean, lim,
                    com.ddalkkak.eq.dsp.DpModel.BandLayout(frame), AppState.fir(prof))
            }.collect { lastParams = it; reattach(engine.update(it)); setStartGuard() }        // 같은 값이면 engine 이 건너뜀
        }
        scope.launch {
            // 컨볼루션 시작/끝 · 캡처 안 되는 앱이 바뀌면 세션마다 음소거/EQ 를 다시 고름 (+ 캡처 대상도 다시)
            combine(AppState.convRunning, AppState.noCaptureApps) { _, _ -> Unit }.collect {
                synchronized(this@EqService) { setStartGuard(); reconcile(); refreshCapture() }
            }
        }
        scope.launch {
            // 컨볼루션 IR: 프로필·비교 상태·DSP 프리앰프가 바뀌면 다시 만듦 (쉬는 중이면 EQ 없이)
            combine(AppState.current().combine(AppState.autoPaused) { p, paused -> if (p == null || paused) (p ?: NO_PROFILE).withoutEq() else p }, AppState.compare, AppState.bypass, AppState.convRunning) { prof, cmp, byp, on ->
                if (on) Triple(prof, cmp, byp) else null
            }.combine(dspSetting()) { a, dsp -> a?.let { t -> Triple(t, AppState.dspHeadroomDb(t.first), dsp) } }   // dsp 까지 넣어야 프리앰프가 같아도 DSP 값이 전해짐
            .distinctUntilChanged().conflate().collect { a ->
                val c = conv ?: return@collect
                val (t, hr, _) = a ?: return@collect
                val p = t.first                          // 프로필이 없으면 EQ 없이 DSP (와 그만큼의 프리앰프) 만
                val off = t.second && t.third
                // DSP 가 소리를 키우면 프리앰프(IR)를 먼저 내린 뒤에 켜고, 줄이면 DSP 부터 뺌 → 바꾸는 동안 커지지 않게
                val up = c === lastIrConv && hr > lastHeadroom + 0.05; val down = c === lastIrConv && hr < lastHeadroom - 0.05
                lastHeadroom = hr
                if (!up) { applyTone(c, p, hr, off); applySpatial(c, off || AppState.spatialBypass.value); if (down) kotlinx.coroutines.delay(100) }
                val ir = convIr(p, t.second, t.third, hr)
                // 같은 IR 이면 그대로 (리버브 양만 바꿨을 때 등 — 새로 만들면 컨볼루션 기록이 지워져 딸깍 소리)
                val last = lastIr
                if (c === lastIrConv && last != null && last.size == ir.size && last.indices.all { last[it].contentEquals(ir[it]) }) c.release()
                else { c.setIr(ir); lastIr = ir; lastIrConv = c }
                if (up) { kotlinx.coroutines.delay(320); applyTone(c, p, hr, off); applySpatial(c, off || AppState.spatialBypass.value) }
            }
        }
        scope.launch {
            // 크로스피드를 잠깐 끄고 비교: IR·프리앰프는 그대로 → 음량 맞음 (켜고 끄기 · 리버브는 위에서 프리앰프와 차례를 맞춰서)
            AppState.spatialBypass.collect { sb -> conv?.let { applySpatial(it, sb || AppState.compare.value && AppState.bypass.value) } }
        }
        scope.launch {
            // 제외한 앱이 바뀌면 캡처를 다시 (제외 앱은 캡처에서도 빼서 원래 소리 그대로)
            AppState.excludedApps.collect { refreshCapture() }
        }
        scope.launch { AppState.limiter.collect { conv?.limiterOn = it } }
        scope.launch {
            val watch = CaptureWatch()
            var n = 0
            while (true) {
                kotlinx.coroutines.delay(1000)
                if (++n % 5 == 0) reattach(engine.dropBroken())
                val c = conv
                AppState.convInputRms.value = c?.inputRms ?: 0f
                if (c == null) { watch.reset(); continue }
                if (watch.tick(c.inputRms, mutedApps().values.toSet(), AppState.playingApps.value)) detectNoCapture(watch)
            }
        }
        scope.launch {
            combine(AppState.profiles, AppState.activeId, AppState.processing, AppState.hideIcon) { ps, id, proc, _ ->
                if (!proc) "다른 EQ 앱에 양보 중 (오디오 처리 꺼짐)" else ps.firstOrNull { it.id == id }?.name ?: "프로필 없음"
            }.combine(AppState.convRunning) { t, on -> if (on) "컨볼루션 · $t" else t }
                .combine(spatialState()) { t, sp -> t to sp }
                .combine(AppState.autoPaused) { (t, sp), paused -> Triple(t, sp, paused) }
                // 쉬는 중 문구에 출력 기기 이름 · DSP 가 걸려 있는지
                .combine(combine(AppState.output, AppState.dspActive) { o, d -> o to d }) { a, b -> a to b }.distinctUntilChanged()
                .collect { (a, _) -> updateNotification(a.first, a.second, a.third) }
        }
    }

    /**
     * 모드 전환. 효과를 다 떼었다 다시 붙이면 그 사이(재생 앱을 다시 찾는 동안) 프리앰프가 빠진 큰 소리가 나서,
     * 앱 세션 ↔ 컨볼루션은 붙어 있는 효과를 그대로 두고 값(EQ/음소거)만 바꿈. 전역 ↔ 앱별은 새 쪽을 먼저 붙이고 옛 쪽을 뗌.
     */
    @Synchronized
    private fun switchMode(m: String) {
        if (m == mode) return
        val prev = mode
        mode = m
        if (m != "conv") stopConv()
        val perApp = m == "session" || m == "conv"
        if (!perApp) { watcher?.stop(); watcher = null }
        if (perApp && watcher == null) {
            // 세션을 알려 주지 않는 앱(유튜브 등)은 재생 목록에서 직접 찾음
            watcher = SessionWatcher(this,
                onFound = { s, pkg, via -> sessionOpened(s, pkg, "찾음: $via") },
                onGone = { s -> sessionClosed(s) },
                onIdle = { if (it) startGuard.arm() else startGuard.disarm() }).also { it.start() }
        }
        reconcile()
        setStartGuard()
        if (m == "global" && prev != "global") AppState.logSession("(전역)", 0, "열림",
            if (0 in engine.sessions) "적용" else whyNot("") ?: "붙이기 실패: ${engine.lastError}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!ready) return START_NOT_STICKY
        AppState.serviceReady()
        when (intent?.action) {
            ACTION_CONV_START -> {
                val code = intent.getIntExtra("code", 0)
                val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra("data")
                if (data != null || PrivAudio.granted(this)) startConv(code, data)
            }
            ACTION_CONV_STOP -> convEnded("직접 캡처를 꺼서 일반 EQ 로 돌아감")
            Notifier.ACTION_STOP -> AppState.setEnabled(false)
            Notifier.ACTION_START -> if (AppState.active != null) AppState.setEnabled(true)
            Notifier.ACTION_SPATIAL -> AppState.setSpatialOn(!AppState.spatialOn.value)
        }
        // 켜자마자 끈 경우도 여기서 끝냄 (뒤에 다시 켠 요청이 있으면 startId 가 달라서 안 멈춤)
        if (!AppState.enabled.value) { stopSelf(startId); return START_NOT_STICKY }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(receiver) }
        AppState.beforeSwitch = null
        stopConv()
        watcher?.stop()
        startGuard.release()
        AppState.refusedApps.value = emptySet()
        engine.releaseAll()
        live.clear()
        publish()
        AppState.serviceRunning.value = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ----- 알림 -----
    private fun startAsForeground(): Boolean = try {
        val n = Notifier.build(this, true, AppState.active?.name ?: "프로필 없음", paused = AppState.autoPaused.value)
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.ID_ON, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Notifier.ID_ON, n)
        true
    } catch (e: Exception) {
        android.util.Log.e("EqService", "포그라운드 시작 거부", e)
        AppState.logSession("(서비스)", 0, "열림", "시작 거부됨: ${e.javaClass.simpleName}")
        false
    }

    // ----- 컨볼루션 -----
    private var conv: ConvEngine? = null
    @Volatile private var lastIr: List<FloatArray>? = null
    @Volatile private var lastIrConv: ConvEngine? = null
    private val NO_PROFILE = com.ddalkkak.eq.model.Profile(id = "", name = "")
    /** 마지막 IR 이 DSP 몫으로 내려 둔 프리앰프 (dB) */
    @Volatile private var lastHeadroom = 0.0
    /** 컨볼루션을 시작할 때 이미 있던 세션 (캡처가 안 되므로 일반 EQ) */
    private val preConvSessions = HashSet<Int>()
    private var projection: android.media.projection.MediaProjection? = null

    /** 직접 캡처 중: 앱별 효과가 걸린 뒤 소리가 들어오므로 EQ 를 통과로 둠 (EQ 가 두 번 걸리지 않게) */
    private var directPass = false

    private fun excludedUids(direct: Boolean): List<Int> = (AppState.excludedApps.value + if (direct) emptySet() else AppState.noCaptureApps.value).mapNotNull {
        runCatching { packageManager.getPackageUid(it, 0) }.getOrNull()
    }

    private fun spatialSetting() = combine(AppState.spatialOn, AppState.reverbOn, AppState.reverbAmount) { on, rv, amt -> Triple(on, rv, amt) }
    /** DSP 설정 가운데 아무거나 바뀌면 */
    private fun dspSetting() = combine(spatialSetting(), AppState.vitalOn, AppState.vital, AppState.vitalBypass,
        combine(AppState.deesserOn, AppState.deesser, AppState.deepBassOn, AppState.deepBass, combine(AppState.tubeOn, AppState.tube) { on, t -> on to t }) {
            on, d, dbOn, db, tb -> listOf<Any>(on, d, dbOn, db, tb) }) { s, on, v, byp, de -> listOf<Any>(s, on, v, byp, de) }

    /** 음색 DSP: Vital · 딥 베이스 · 딸깍 진공관 · 디에서 (앱 설정). Vital 을 빼고 비교 중이면 처리만 빼고 프리앰프는 그대로 */
    private fun applyTone(c: ConvEngine, p: com.ddalkkak.eq.model.Profile, headroomDb: Double, off: Boolean) {
        val level = p.appliedPreamp(AppState.fir(p)) - headroomDb
        val vital = AppState.vital.value.takeIf { !off && AppState.vitalOn.value && !AppState.vitalBypass.value }
        val de = AppState.deesser.value.takeIf { !off && AppState.deesserOn.value }
        val deep = AppState.deepBass.value.takeIf { !off && AppState.deepBassOn.value }
        val tube = AppState.tube.value.takeIf { !off && AppState.tubeOn.value }
        AppState.dspLevelDb.value = level
        android.util.Log.i("EqService", "DSP: Vital ${vital != null} · 딥 베이스 ${deep ?: "꺼짐"} · 진공관 ${tube ?: "꺼짐"} · 디에서 ${de?.amount ?: "꺼짐"} · 프리앰프 %.1f dB (DSP 몫 %.1f)".format(level, headroomDb))
        c.setVital(vital, level)
        c.setDeepBass(deep)
        c.setTube(tube, level)
        c.setDeesser(de, level)
    }

    /** 크로스피드·리버브 (내장 모델, 앱 설정). off: 원음 비교 중 · 크로스피드 끄고 비교 중 */
    private fun applySpatial(c: ConvEngine, off: Boolean) {
        val m = SpatialFx.model
        if (m == null || off || !AppState.spatialOn.value) { c.setSpatial(null); return }
        val amt = AppState.reverbAmount.value
        val rv = if (SpatialFx.reverbActive(AppState.reverbOn.value, amt)) runCatching { SpatialFx.reverbIrs(amt) }.getOrNull() else null
        c.setSpatial(m, rv, if (rv != null) amt else null)
    }

    /** 컨볼루션 IR: PEQ + 좌우 + 프리앰프 (비교 모드면 음량 맞춤 게인, 원음 쪽은 델타 IR).
     *  DSP 를 쓰면 그게 더할 수 있는 만큼(headroom) 프리앰프를 더 내림 */
    private fun convIr(p: com.ddalkkak.eq.model.Profile, compare: Boolean, bypass: Boolean,
                       headroomDb: Double = AppState.dspHeadroomDb(p)): List<FloatArray> {
        // DSP 를 쓰면 프리앰프를 더 내림 → 꺼짐 비교 음량도 그 프리앰프 기준으로
        val pre = p.preamp - headroomDb
        val fir = AppState.fir(p)
        val off = if (compare) com.ddalkkak.eq.dsp.Eq.compareGains(p.loudnessOffsetDb(fir, headroomDb)) else 0.0 to 0.0
        if (compare && bypass) {
            val g = Math.pow(10.0, off.second / 20).toFloat()
            return listOf(FloatArray(512).also { it[0] = g }, FloatArray(512).also { it[0] = g })
        }
        if (fir == null) return com.ddalkkak.eq.dsp.Convolver.irFor(p.filters, pre + off.first, p.channels())
        // 사용자 FIR: (PEQ + 좌우 + 프리앰프 IR) * FIR, 또는 FIR 만이면 (좌우 IR) * FIR
        val base = if (p.firOnly) com.ddalkkak.eq.dsp.Convolver.irFor(emptyList(), off.first - headroomDb, p.channels())
            else com.ddalkkak.eq.dsp.Convolver.irFor(p.filters, pre + off.first, p.channels())
        val g = Math.pow(10.0, p.firGainDb / 20).toFloat()
        return base.mapIndexed { c, h ->
            val f = fir.ch(c)
            com.ddalkkak.eq.dsp.Fir.convolve(h, FloatArray(f.size) { f[it] * g })
        }
    }

    private suspend fun handOverPreConv() {
        val ss = synchronized(this) {
            preConvSessions.filter { s -> live[s]?.let { whyNot(it) == null && it !in AppState.noCaptureApps.value } == true }
        }
        val steps = 10
        for (k in 1 until steps) {
            val db = (20 * Math.log10(1.0 - k.toDouble() / steps)).toFloat()      // 크기를 직선으로 줄임
            ss.forEach { engine.setGainOffset(it, db) }
            kotlinx.coroutines.delay(30)
        }
        synchronized(this) {
            if (conv != null) { preConvSessions.clear(); reconcile(); android.util.Log.i("EqService", "원래 소리 넘김: $ss → 음소거 ${ss.count { engine.isMuted(it) }}") }
            else ss.forEach { engine.setGainOffset(it, 0f) }          // 그사이 컨볼루션이 끝났으면 원래 크기로
        }
    }

    /** 원래 소리를 꺼 둔 세션 → 앱 (앱을 모르는 세션은 뺌) */
    @Synchronized
    private fun mutedApps(): Map<Int, String> = live.filter { (s, pkg) -> pkg.isNotBlank() && engine.isMuted(s) }

    /** 캡처가 비어 있는데 재생 중(started)인 음소거 앱이 있으면 → 캡처를 막는 앱인지 판단 (CaptureWatch) */
    private fun detectNoCapture(watch: CaptureWatch) {
        if (!AudioInfo.hasDump(this)) return
        val started = AudioInfo.parsePlayback(AudioInfo.audioDump()).filter { it.second == "started" }.map { it.third }.toSet()
        for ((pkg, keep) in watch.judge(mutedApps().filterKeys { it in started }.values.toSet())) {
            AppState.markNoCapture(pkg, true, keep)
            AppState.logSession(pkg, 0, "컨볼루션", if (keep) "캡처가 안 되는 앱 → 일반 EQ 로 처리" else "캡처가 오래 비어 있음 → 이번만 일반 EQ 로")
        }
    }

    /** 캡처를 엶 (이미 같은 조건이면 그대로). 못 열면 false */
    private fun openCapture(c: ConvEngine): Boolean = try { openCaptureOrThrow(c); true } catch (e: Exception) {
        android.util.Log.e("EqService", "캡처 열기 실패", e); false
    }

    @Synchronized
    private fun openCaptureOrThrow(c: ConvEngine) {
        val ex = excludedUids(c.direct)
        if (!c.isOpen(ex)) setDirectPass(false)
        c.start(ex)
        setDirectPass(c.direct)
    }

    /** 직접 캡처를 닫거나 다시 열기 전엔 false: 원래 소리가 스피커로 바로 나가는 순간에 프리앰프가 빠진 큰 소리가 새지 않게 (그때까지 음소거 또는 EQ) */
    private fun setDirectPass(on: Boolean) { if (directPass != on) { directPass = on; reconcile() } }

    /** 캡처에서 뺄 앱이 바뀌었을 수 있음 → 다시 엶. 못 열면 일반 EQ 로 */
    @Synchronized
    private fun refreshCapture() {
        val c = conv ?: return
        if (!openCapture(c)) convEnded("캡처를 다시 열지 못해서 일반 EQ 로 돌아감")
    }

    private var lastRecover = 0L

    /** 캡처가 저절로 끊김: 한 번 다시 열어 보고, 안 되거나 금방 또 끊기면 일반 EQ 로 (원래 소리가 꺼진 채 남지 않게) */
    @Synchronized
    private fun convLost(c: ConvEngine, why: String) {
        if (conv !== c) return
        android.util.Log.w("EqService", "컨볼루션 끊김: $why")
        val now = android.os.SystemClock.elapsedRealtime()
        val retry = lastRecover == 0L || now - lastRecover > 10_000
        lastRecover = now
        setDirectPass(false)
        c.stop()
        if (retry && openCapture(c)) AppState.logSession("(컨볼루션)", 0, "열림", "끊겨서 다시 엶 ($why)")
        else convEnded("끊겨서 일반 EQ 로 돌아감 ($why)")
    }

    private fun convEnded(msg: String) { stopConv(); AppState.logSession("(컨볼루션)", 0, "닫힘", msg) }

    /** 재생 캡처 동의 → MediaProjection */
    private fun openProjection(code: Int, data: Intent): android.media.projection.MediaProjection {
        // 안드로이드 14+: 캡처 동의를 받은 뒤 '미디어 프로젝션' 종류로 포그라운드를 다시 선언해야 캡처 가능
        val n = Notifier.build(this, true, AppState.active?.name ?: "프로필 없음", paused = AppState.autoPaused.value)
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.ID_ON, n,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else if (Build.VERSION.SDK_INT >= 29) startForeground(Notifier.ID_ON, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("캡처 권한을 받지 못했어요")
        proj.registerCallback(object : android.media.projection.MediaProjection.Callback() {
            override fun onStop() { scope.launch { if (projection === proj) convEnded("캡처가 끝나서 일반 EQ 로 돌아감") } }
        }, android.os.Handler(mainLooper))
        return proj
    }

    /** 컨볼루션 모드이고 직접 캡처 권한이 있으면 동의가 필요 없으니 저절로 시작 (켤 때 · 쉬다가 돌아올 때). 켜 뒀던 크로스피드도 */
    @Synchronized
    private fun resumeDirect() {
        if (conv != null || AppState.attachMode.value != "conv" || AppState.autoPaused.value || !AppState.enabled.value) return
        if (!PrivAudio.granted(this) || checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        startConv(0, null)
        if (conv != null) AppState.resumeDsp()
    }

    @Synchronized
    private fun startConv(code: Int, data: Intent?) {
        // 시작을 여러 번 눌러도 다시 열지 않음 (다시 열면 소리가 끊김)
        if (data == null && conv?.direct == true && AppState.convRunning.value) return
        android.util.Log.i("EqService", "컨볼루션 시작 요청" + if (data == null) " (직접 캡처)" else "")
        stopConv(restarting = true)        // 새로 여는 중 → 크로스피드는 그대로
        try {
            val proj = if (data == null) null else openProjection(code, data)
            projection = proj
            val c = ConvEngine(this, proj)
            // 이미 재생 중이던 소리도 캡처됨 → 캡처 소리가 들어오기 시작하면 원래 소리를 0.3초 동안 줄이고 음소거
            // (그동안 컨볼루션 쪽은 같은 시간 동안 커짐: 두 소리가 겹쳐 커지거나 끊기는 틈 없이)
            if (!c.direct) c.onFirstSignal = { scope.launch { handOverPreConv() } }
            c.onLost = { why -> scope.launch { convLost(c, why) } }
            c.limiterOn = AppState.limiter.value
            (AppState.active?.takeIf { !AppState.autoPaused.value } ?: (AppState.active ?: NO_PROFILE).withoutEq()).let {
                val hr = AppState.dspHeadroomDb(it)
                val ir = convIr(it, AppState.compare.value, AppState.bypass.value, hr)
                c.setIr(ir); lastIr = ir; lastIrConv = c; lastHeadroom = hr
                applyTone(c, it, hr, AppState.compare.value && AppState.bypass.value)
            }
            AppState.spatialBypass.value = false
            applySpatial(c, AppState.compare.value && AppState.bypass.value)
            openCaptureOrThrow(c)
            conv = c
            synchronized(this) { preConvSessions.clear(); if (!c.direct) preConvSessions += live.keys }
            AppState.directCapture.value = c.direct
            AppState.convRunning.value = true
            AppState.logSession("(컨볼루션)", 0, "열림", "시작")
        } catch (e: Exception) {
            android.util.Log.e("EqService", "컨볼루션 시작 실패", e)
            AppState.logSession("(컨볼루션)", 0, "열림", "시작 실패: ${e.message}")
            stopConv()
        }
    }

    @Synchronized
    private fun stopConv(restarting: Boolean = false) {
        val was = conv != null
        setDirectPass(false)
        conv?.stop(); conv = null
        AppState.directCapture.value = false
        projection?.let { runCatching { it.stop() } }; projection = null
        AppState.convRunning.value = false
        AppState.forgetTempNoCapture()
        if (!restarting) AppState.suspendDsp()      // 캡처가 끊기면 DSP 도 끔 (켜진 채 안 걸리는 상태가 없게)
        AppState.spatialBypass.value = false
        // 음소거해 둔 원래 소리를 바로 EQ 로 (효과는 그대로 두고 값만 바꿔서 큰 소리가 새지 않게)
        if (was) reconcile()
    }

    /** 알림의 크로스피드 버튼: null = 안 보임 (컨볼루션 아님), true/false = 지금 켜짐/꺼짐 */
    private fun spatialState() = combine(AppState.spatialOn, AppState.convRunning) { sp, on -> if (on) sp else null }

    private fun updateNotification(text: String, spatial: Boolean?, paused: Boolean = false) {
        getSystemService(NotificationManager::class.java).notify(Notifier.ID_ON, Notifier.build(this, true, text, spatial, paused))
    }

    companion object {
        const val ACTION_CONV_START = "com.ddalkkak.eq.CONV_START"
        const val ACTION_CONV_STOP = "com.ddalkkak.eq.CONV_STOP"
    }
}
