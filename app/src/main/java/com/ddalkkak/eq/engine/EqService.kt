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
    private var mode: String? = null
    private var watcher: SessionWatcher? = null
    private val live = LinkedHashMap<Int, String>()      // 지금 살아 있는 세션 → 패키지 ("" = 모름)
    private val reported = HashSet<Int>()                // 붙이기 실패를 이미 기록한 세션

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i == null) return
            val s = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
            if (s <= 0) return
            val pkg = i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME).orEmpty()
            if (i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION) sessionOpened(s, pkg, "재생 앱이 알림")
            else sessionClosed(s, pkg)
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
    private fun sessionClosed(s: Int, pkg: String) {
        live.remove(s)
        reported.remove(s); preConvSessions.remove(s)
        engine.detach(s)
        AppState.logSession(pkg, s, "닫힘", "해제")
        publish()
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
                val mute = want && convOn && pkg !in AppState.noCaptureApps.value && s !in preConvSessions
                if (want) engine.attach(s, mute)          // 이미 붙어 있으면 값만 (EQ ↔ 음소거)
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
        startAsForeground()
        AppState.serviceRunning.value = true
        val f = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_EXPORTED)

        engine.frameMs = AppState.dpFrameMs.value
        scope.launch { AppState.attachMode.collect { m -> switchMode(m) } }
        scope.launch {
            // 처리 단위를 바꾸면 효과를 새로 만들어야 함 (설정이 만들 때만 적용됨)
            AppState.dpFrameMs.collect { v ->
                if (v != engine.frameMs) synchronized(this@EqService) { engine.rebuild(v); reconcile() }
            }
        }
        scope.launch {
            combine(AppState.excludedApps, AppState.processing) { _, _ -> Unit }.collect { reconcile() }
        }
        scope.launch {
            combine(AppState.profiles, AppState.activeId, AppState.enabled, AppState.compare, AppState.bypass) { ps, id, on, cmp, byp ->
                arrayOf(ps.firstOrNull { it.id == id }, on, cmp, byp)
            }.combine(AppState.limiter) { a, lim -> a to lim }.combine(AppState.dpFrameMs) { (a, lim), frame ->
                Triple(a, lim, frame)
            }.map { (a, lim, frame) ->
                val prof = a[0] as com.ddalkkak.eq.model.Profile?
                EqEngine.render(prof, a[1] as Boolean, a[2] as Boolean, a[3] as Boolean, lim,
                    com.ddalkkak.eq.dsp.DpModel.BandLayout(frame), AppState.fir(prof))
            }.distinctUntilChanged().collect { engine.update(it) }
        }
        scope.launch {
            // 컨볼루션 시작/끝 · 캡처 안 되는 앱이 바뀌면 세션마다 음소거/EQ 를 다시 고름 (+ 캡처 대상도 다시)
            combine(AppState.convRunning, AppState.noCaptureApps) { _, _ -> Unit }.collect {
                synchronized(this@EqService) { reconcile(); if (conv != null) conv?.start(excludedUids()) }
            }
        }
        scope.launch {
            // 컨볼루션 IR: 프로필·비교 상태가 바뀌면 다시 만듦
            combine(AppState.profiles, AppState.activeId, AppState.compare, AppState.bypass, AppState.convRunning) { ps, id, cmp, byp, on ->
                if (on) arrayOf(ps.firstOrNull { it.id == id }, cmp, byp) else null
            }.distinctUntilChanged().collect { a ->
                val c = conv ?: return@collect
                val p = a?.get(0) as com.ddalkkak.eq.model.Profile? ?: return@collect
                val ir = convIr(p, a[1] as Boolean, a[2] as Boolean)
                // 같은 IR 이면 그대로 (리버브 양만 바꿨을 때 등 — 새로 만들면 컨볼루션 기록이 지워져 딸깍 소리)
                val last = lastIr
                if (c === lastIrConv && last != null && last.size == ir.size && last.indices.all { last[it].contentEquals(ir[it]) }) return@collect
                c.setIr(ir); lastIr = ir; lastIrConv = c
            }
        }
        scope.launch {
            // 크로스피드·리버브: IR 과 따로 (잠깐 끄고 비교할 때 IR·프리앰프는 그대로 → 음량 맞음)
            combine(AppState.profiles, AppState.activeId, AppState.compare, AppState.bypass, AppState.convRunning) { ps, id, cmp, byp, on ->
                if (on) arrayOf(ps.firstOrNull { it.id == id }, cmp, byp) else null
            }.combine(AppState.spatialBypass) { a, sb -> a?.plus(sb) }
                .distinctUntilChanged { x, y -> x.contentEquals(y) }.collect { a ->
                    val c = conv ?: return@collect
                    val p = a?.get(0) as com.ddalkkak.eq.model.Profile? ?: return@collect
                    applySpatial(c, p, a[1] as Boolean, a[2] as Boolean)
                }
        }
        scope.launch {
            // 제외한 앱이 바뀌면 캡처를 다시 (제외 앱은 캡처에서도 빼서 원래 소리 그대로)
            AppState.excludedApps.collect { if (conv != null) synchronized(this@EqService) { conv?.start(excludedUids()) } }
        }
        scope.launch {
            var silent = 0
            while (true) {
                kotlinx.coroutines.delay(1000)
                val c = conv
                AppState.convInputRms.value = c?.inputRms ?: 0f
                silent = if (c != null && c.inputRms < 1e-6f) silent + 1 else 0
                if (silent >= 3) {
                    silent = 0
                    detectNoCapture()
                }
            }
        }
        scope.launch {
            combine(AppState.profiles, AppState.activeId, AppState.processing, AppState.hideIcon) { ps, id, proc, _ ->
                if (!proc) "다른 EQ 앱에 양보 중 (오디오 처리 꺼짐)" else ps.firstOrNull { it.id == id }?.name ?: "프로필 없음"
            }.combine(AppState.convRunning) { t, on -> if (on) "컨볼루션 · $t" else t }
                .combine(spatialState()) { t, sp -> t to sp }.distinctUntilChanged()
                .collect { (t, sp) -> updateNotification(t, sp) }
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
                onGone = { s ->
                    synchronized(this) {
                        live.remove(s); reported.remove(s); engine.detach(s); publish()
                    }
                }).also { it.start() }
        }
        reconcile()
        if (m == "global" && prev != "global") AppState.logSession("(전역)", 0, "열림",
            if (0 in engine.sessions) "적용" else whyNot("") ?: "붙이기 실패: ${engine.lastError}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONV_START -> {
                val code = intent.getIntExtra("code", 0)
                val data = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra("data")
                if (data != null) startConv(code, data)
            }
            Notifier.ACTION_STOP -> { AppState.setEnabled(false); stopSelf() }
            Notifier.ACTION_START -> if (AppState.active != null) AppState.setEnabled(true) else stopSelf()
            Notifier.ACTION_SPATIAL -> AppState.active?.takeIf { it.spatial != null }?.let {
                AppState.spatialBypass.value = false
                AppState.upsert(it.copy(spatialOn = !it.spatialOn))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(receiver) }
        stopConv()
        watcher?.stop()
        engine.releaseAll()
        live.clear()
        publish()
        AppState.serviceRunning.value = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ----- 알림 -----
    private fun startAsForeground() {
        val n = Notifier.build(this, true, AppState.active?.name ?: "프로필 없음")
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.ID_ON, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Notifier.ID_ON, n)
    }

    // ----- 컨볼루션 -----
    private var conv: ConvEngine? = null
    @Volatile private var lastIr: List<FloatArray>? = null
    @Volatile private var lastIrConv: ConvEngine? = null
    /** 컨볼루션을 시작할 때 이미 있던 세션 (캡처가 안 되므로 일반 EQ) */
    private val preConvSessions = HashSet<Int>()
    private var projection: android.media.projection.MediaProjection? = null

    private fun excludedUids(): List<Int> = (AppState.excludedApps.value + AppState.noCaptureApps.value).mapNotNull {
        runCatching { packageManager.getPackageUid(it, 0) }.getOrNull()
    }

    /** 크로스피드·리버브 (원음 비교 중 · 크로스피드 비교로 잠깐 끈 동안은 끔) */
    private fun applySpatial(c: ConvEngine, p: com.ddalkkak.eq.model.Profile, compare: Boolean, bypass: Boolean) {
        if (!p.spatialActive || (compare && bypass) || AppState.spatialBypass.value) { c.setSpatial(null); return }
        val rv = if (p.reverbActive) runCatching { AppState.reverbIrs(p) }.getOrNull() else null
        c.setSpatial(p.spatial, rv, if (rv != null) AppState.reverbKey(p) else null)
    }

    /** 컨볼루션 IR: PEQ + 좌우 + 프리앰프 (비교 모드면 음량 맞춤 게인, 원음 쪽은 델타 IR).
     *  크로스피드(+리버브)를 쓰면 그게 더할 수 있는 만큼(headroom) 프리앰프를 더 내림 */
    private fun convIr(p: com.ddalkkak.eq.model.Profile, compare: Boolean, bypass: Boolean): List<FloatArray> {
        // 크로스피드를 쓰면 프리앰프를 더 내림 → 꺼짐 비교 음량도 그 프리앰프 기준으로
        val pre = p.preamp - p.spatialHeadroomDb
        val off = if (compare) com.ddalkkak.eq.dsp.Eq.compareGains(com.ddalkkak.eq.dsp.Eq.loudnessOffsetDb(p.filters, pre, p.channels()))
            else 0.0 to 0.0
        if (compare && bypass) {
            val g = Math.pow(10.0, off.second / 20).toFloat()
            return listOf(FloatArray(512).also { it[0] = g }, FloatArray(512).also { it[0] = g })
        }
        val fir = AppState.fir(p) ?: return com.ddalkkak.eq.dsp.Convolver.irFor(p.filters, pre + off.first, p.channels())
        // 사용자 FIR: (PEQ + 좌우 + 프리앰프 IR) * FIR, 또는 FIR 만이면 (좌우 IR) * FIR
        val base = if (p.firOnly) com.ddalkkak.eq.dsp.Convolver.irFor(emptyList(), off.first - p.spatialHeadroomDb, p.channels())
            else com.ddalkkak.eq.dsp.Convolver.irFor(p.filters, pre + off.first, p.channels())
        val g = Math.pow(10.0, p.firGainDb / 20).toFloat()
        return base.mapIndexed { c, h ->
            val f = fir.ch(c)
            com.ddalkkak.eq.dsp.Fir.convolve(h, FloatArray(f.size) { f[it] * g })
        }
    }

    /** 캡처가 3초째 비어 있는데 재생 중(started)인 음소거 앱이 있으면 → 그 앱은 캡처를 막는 앱 */
    private fun detectNoCapture() {
        if (!AudioInfo.hasDump(this)) return
        val txt = runCatching {
            val p = ProcessBuilder("dumpsys", "audio").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().also { p.waitFor() }
        }.getOrDefault("")
        val started = AudioInfo.parsePlayback(txt).filter { it.second == "started" }.map { it.third }.toSet()
        val culprits = synchronized(this) { live.filter { (s, pkg) -> s in started && engine.isMuted(s) && pkg.isNotBlank() }.values.toSet() }
        for (pkg in culprits) {
            AppState.markNoCapture(pkg, true)
            AppState.logSession(pkg, 0, "컨볼루션", "캡처가 안 되는 앱 → 일반 EQ 로 처리")
        }
    }

    @Synchronized
    private fun startConv(code: Int, data: Intent) {
        android.util.Log.i("EqService", "컨볼루션 시작 요청")
        // 안드로이드 14+: 캡처 동의를 받은 뒤 '미디어 프로젝션' 종류로 포그라운드를 다시 선언해야 캡처 가능
        val n = Notifier.build(this, true, AppState.active?.name ?: "프로필 없음")
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.ID_ON, n,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else if (Build.VERSION.SDK_INT >= 29) startForeground(Notifier.ID_ON, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        stopConv()
        try {
            val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
            val proj = mpm.getMediaProjection(code, data) ?: throw IllegalStateException("캡처 권한을 받지 못했어요")
            proj.registerCallback(object : android.media.projection.MediaProjection.Callback() {
                override fun onStop() { scope.launch { stopConv(); AppState.logSession("(컨볼루션)", 0, "닫힘", "캡처가 끝나서 일반 EQ 로 돌아감") } }
            }, android.os.Handler(mainLooper))
            projection = proj
            val c = ConvEngine(this, proj)
            AppState.active?.let {
                c.setIr(convIr(it, AppState.compare.value, AppState.bypass.value))
                applySpatial(c, it, AppState.compare.value, AppState.bypass.value)
            }
            AppState.spatialBypass.value = false
            c.start(excludedUids())
            conv = c
            synchronized(this) { preConvSessions.clear(); preConvSessions += live.keys }
            AppState.convRunning.value = true
            AppState.logSession("(컨볼루션)", 0, "열림", "시작")
        } catch (e: Exception) {
            android.util.Log.e("EqService", "컨볼루션 시작 실패", e)
            AppState.logSession("(컨볼루션)", 0, "열림", "시작 실패: ${e.message}")
            stopConv()
        }
    }

    @Synchronized
    private fun stopConv() {
        val was = conv != null
        conv?.stop(); conv = null
        projection?.let { runCatching { it.stop() } }; projection = null
        AppState.convRunning.value = false
        // 음소거해 둔 원래 소리를 바로 EQ 로 (효과는 그대로 두고 값만 바꿔서 큰 소리가 새지 않게)
        if (was) reconcile()
    }

    /** 알림의 크로스피드 버튼: null = 안 보임 (크로스피드 없는 프로필 · 컨볼루션 아님), true/false = 지금 켜짐/꺼짐 */
    private fun spatialState() = combine(AppState.profiles, AppState.activeId, AppState.convRunning) { ps, id, on ->
        if (!on) null else ps.firstOrNull { it.id == id }?.takeIf { it.spatial != null }?.spatialOn
    }

    private fun updateNotification(text: String, spatial: Boolean?) {
        getSystemService(NotificationManager::class.java).notify(Notifier.ID_ON, Notifier.build(this, true, text, spatial))
    }

    companion object {
        const val ACTION_CONV_START = "com.ddalkkak.eq.CONV_START"
    }
}
