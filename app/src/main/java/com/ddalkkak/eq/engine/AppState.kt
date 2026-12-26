package com.ddalkkak.eq.engine

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.os.Build
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.ddalkkak.eq.link.LinkClient
import com.ddalkkak.eq.model.Pairing
import com.ddalkkak.eq.model.Profile
import com.ddalkkak.eq.model.Store
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OutputDevice(val key: String, val name: String, val type: Int)

/** 앱 전체 상태 (화면 · 서비스가 같이 봄). */
object AppState {
    lateinit var store: Store
        private set
    private lateinit var app: Context

    private val _profiles = MutableStateFlow<List<Profile>>(emptyList())
    val profiles: StateFlow<List<Profile>> = _profiles.asStateFlow()
    private val _activeId = MutableStateFlow<String?>(null)
    val activeId: StateFlow<String?> = _activeId.asStateFlow()
    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    /** 꺼짐 비교 모드 (음량 맞춤). bypass = 지금 원음 쪽을 듣는 중 */
    val compare = MutableStateFlow(false)
    val bypass = MutableStateFlow(false)
    private val _attachMode = MutableStateFlow("session")
    val attachMode: StateFlow<String> = _attachMode.asStateFlow()
    private val _output = MutableStateFlow<OutputDevice?>(null)
    val output: StateFlow<OutputDevice?> = _output.asStateFlow()
    private val _deviceMap = MutableStateFlow<Map<String, String>>(emptyMap())
    val deviceMap: StateFlow<Map<String, String>> = _deviceMap.asStateFlow()
    /** 자동 전환: 지금 출력 기기에 연결된 프로필이 없고, 쓰던 프로필은 다른 기기 전용 → EQ 를 잠깐 쉼 (연결된 기기로 돌아오면 다시) */
    val autoPaused = MutableStateFlow(false)
    private val _autoSwitch = MutableStateFlow(true)
    val autoSwitch: StateFlow<Boolean> = _autoSwitch.asStateFlow()
    private val _bootStart = MutableStateFlow(true)
    val bootStart: StateFlow<Boolean> = _bootStart.asStateFlow()
    private val _limiter = MutableStateFlow(true)
    val limiter: StateFlow<Boolean> = _limiter.asStateFlow()
    private val _dpFrameMs = MutableStateFlow(20f)
    val dpFrameMs: StateFlow<Float> = _dpFrameMs.asStateFlow()
    private val _processing = MutableStateFlow(true)
    val processing: StateFlow<Boolean> = _processing.asStateFlow()
    private val _hideIcon = MutableStateFlow(false)
    val hideIcon: StateFlow<Boolean> = _hideIcon.asStateFlow()
    private val _excludedApps = MutableStateFlow<Set<String>>(emptySet())
    val excludedApps: StateFlow<Set<String>> = _excludedApps.asStateFlow()
    private val _seenApps = MutableStateFlow<Map<String, Long>>(emptyMap())
    val seenApps: StateFlow<Map<String, Long>> = _seenApps.asStateFlow()
    /** 한 번에 1분 넘게 소리를 낸 앱 */
    private val _longApps = MutableStateFlow<Set<String>>(emptySet())
    val longApps: StateFlow<Set<String>> = _longApps.asStateFlow()
    fun markLong(pkgs: Set<String>) { if (!_longApps.value.containsAll(pkgs)) { _longApps.value += pkgs; store.longApps = _longApps.value } }
    /** 서비스가 보는 지금 재생 세션 → 패키지, 그중 EQ 를 붙인 세션 */
    val liveSessions = MutableStateFlow<Map<Int, String>>(emptyMap())
    /** 폰이 효과를 거부한 앱 (지연을 줄여 재생하는 소리에는 일반 EQ 를 못 검) */
    val refusedApps = MutableStateFlow<Set<String>>(emptySet())
    /** 지금 소리를 내고 있는(재생 중) 미디어 앱 패키지 */
    val playingApps = MutableStateFlow<Set<String>>(emptySet())
    val attachedSessions = MutableStateFlow<Set<Int>>(emptySet())
    private val _pairing = MutableStateFlow<Pairing?>(null)
    val pairing: StateFlow<Pairing?> = _pairing.asStateFlow()
    private val _remoteOn = MutableStateFlow(true)
    val remoteOn: StateFlow<Boolean> = _remoteOn.asStateFlow()
    fun setRemoteOn(on: Boolean) { _remoteOn.value = on; store.remoteOn = on }
    /** 서비스가 붙인 세션 수 (화면 표시용) */
    val sessionCount = MutableStateFlow(0)
    val serviceRunning = MutableStateFlow(false)
    /** 컨볼루션 모드가 지금 동작 중인지 (캡처 동의를 받아 시작했을 때만) · 캡처 입력 크기 (진단) */
    val convRunning = MutableStateFlow(false)
    /** 컨볼루션이 직접 캡처(PrivAudio)로 도는 중: 캡처를 막는 앱도 걸림 */
    val directCapture = MutableStateFlow(false)
    /** 크로스피드 잠깐 끄고 비교 (설정은 그대로, 프리앰프도 그대로라 음량이 맞음) */
    val spatialBypass = MutableStateFlow(false)
    // 크로스피드 · 리버브 (앱 설정, 프로필과 따로)
    private val _spatialOn = MutableStateFlow(false)
    val spatialOn: StateFlow<Boolean> = _spatialOn.asStateFlow()
    private val _reverbOn = MutableStateFlow(false)
    val reverbOn: StateFlow<Boolean> = _reverbOn.asStateFlow()
    private val _reverbAmount = MutableStateFlow(50.0)
    val reverbAmount: StateFlow<Double> = _reverbAmount.asStateFlow()

    /** 화면 테마: system(폰 설정 따라) | light | dark */
    private val _theme = MutableStateFlow("system")
    val theme: StateFlow<String> = _theme.asStateFlow()
    fun setTheme(v: String) { _theme.value = v; store.theme = v }

    /** 홈의 첫 사용 안내 (프로필 → 켜기 → 재생)를 끝냈는지 */
    private val _guideDone = MutableStateFlow(true)
    val guideDone: StateFlow<Boolean> = _guideDone.asStateFlow()
    fun finishGuide() { _guideDone.value = true; store.guideDone = true }

    fun setSpatialOn(on: Boolean) { if (on) addCard(DspKind.SPATIAL); spatialBypass.value = false; _spatialOn.value = on; store.spatialOn = on }
    /** 컨볼루션이 멈춤: DSP 도 다 끔. 사용자가 켜 둔 것은 기억해서, 저절로 이어질 때(직접 캡처) 되돌림 */
    fun suspendDsp() { spatialBypass.value = false; _spatialOn.value = false; vitalBypass.value = false; _vitalOn.value = false; _deesserOn.value = false; _deepBassOn.value = false; _tubeOn.value = false }
    fun resumeDsp() { if (store.spatialOn) _spatialOn.value = true; if (store.vitalOn) _vitalOn.value = true; if (store.deesserOn) _deesserOn.value = true
        if (store.deepBassOn) _deepBassOn.value = true; if (store.tubeOn) _tubeOn.value = true }
    fun setReverbOn(on: Boolean) { _reverbOn.value = on; store.reverbOn = on }
    fun setReverbAmount(v: Double) { _reverbAmount.value = v; store.reverbAmount = v.toFloat() }
    /** 지금 크로스피드(+리버브)가 프리앰프를 얼마나 더 내리는지 (컨볼루션에서만) */
    fun spatialHeadroomDb(): Double = SpatialFx.headroomDb(_spatialOn.value, _reverbOn.value, _reverbAmount.value)

    // ----- Vital DSP (앱 설정, 프로필과 따로) -----
    private val _vitalOn = MutableStateFlow(false)
    val vitalOn: StateFlow<Boolean> = _vitalOn.asStateFlow()
    private val _vital = MutableStateFlow(com.ddalkkak.eq.dsp.VitalSettings.START)
    val vital: StateFlow<com.ddalkkak.eq.dsp.VitalSettings> = _vital.asStateFlow()
    /** 잠깐 빼고 비교 (프리앰프는 그대로라 같은 크기로 들림) */
    val vitalBypass = MutableStateFlow(false)
    fun setVitalOn(on: Boolean) { if (on) addCard(DspKind.VITAL); vitalBypass.value = false; _vitalOn.value = on; store.vitalOn = on }
    fun setVital(v: com.ddalkkak.eq.dsp.VitalSettings) { val c = v.clean(); if (c != _vital.value) { _vital.value = c; store.vital = c } }

    // ----- 딥 베이스 · 딸깍 진공관 (앱 설정) -----
    private val _deepBassOn = MutableStateFlow(false)
    val deepBassOn: StateFlow<Boolean> = _deepBassOn.asStateFlow()
    private val _deepBass = MutableStateFlow(com.ddalkkak.eq.dsp.DeepBassSettings())
    val deepBass: StateFlow<com.ddalkkak.eq.dsp.DeepBassSettings> = _deepBass.asStateFlow()
    fun setDeepBassOn(on: Boolean) { if (on) addCard(DspKind.DEEPBASS); _deepBassOn.value = on; store.deepBassOn = on }
    fun setDeepBass(v: com.ddalkkak.eq.dsp.DeepBassSettings) { val c = v.clean(); if (c != _deepBass.value) { _deepBass.value = c; store.deepBass = c } }
    private val _tubeOn = MutableStateFlow(false)
    val tubeOn: StateFlow<Boolean> = _tubeOn.asStateFlow()
    private val _tube = MutableStateFlow(com.ddalkkak.eq.dsp.TubeSettings())
    val tube: StateFlow<com.ddalkkak.eq.dsp.TubeSettings> = _tube.asStateFlow()
    fun setTubeOn(on: Boolean) { if (on) addCard(DspKind.TUBE); _tubeOn.value = on; store.tubeOn = on }
    fun setTube(v: com.ddalkkak.eq.dsp.TubeSettings) { val c = v.clean(); if (c != _tube.value) { _tube.value = c; store.tube = c } }
    /** DSP 뒤에서 걸리는 프리앰프 (진공관의 왜곡 표시용) */
    val dspLevelDb = MutableStateFlow(0.0)

    // ----- DSP 탭에 넣은 카드 (처음엔 비어 있고 '+ DSP 추가' 로 넣음) -----
    private val _dspCards = MutableStateFlow<List<DspKind>>(emptyList())
    val dspCards: StateFlow<List<DspKind>> = _dspCards.asStateFlow()
    private val _dspFolded = MutableStateFlow<Set<DspKind>>(emptySet())
    val dspFolded: StateFlow<Set<DspKind>> = _dspFolded.asStateFlow()
    private fun setCards(v: List<DspKind>) { _dspCards.value = v; store.dspCards = v.map { it.key } }
    fun addCard(k: DspKind) { val now = _dspCards.value; if (k !in now) setCards(DspKind.entries.filter { it == k || it in now }) }
    /** 끄고 카드도 뺌. 값은 처음으로 (PC 처럼 다시 넣으면 새것) */
    fun removeCard(k: DspKind) { setDspOn(k, false); resetDsp(k); foldCard(k, false); setCards(_dspCards.value - k) }
    fun foldCard(k: DspKind, on: Boolean) { _dspFolded.value = if (on) _dspFolded.value + k else _dspFolded.value - k; store.dspFolded = _dspFolded.value.map { it.key } }
    fun setDspOn(k: DspKind, on: Boolean) = when (k) {
        DspKind.VITAL -> setVitalOn(on); DspKind.DEEPBASS -> setDeepBassOn(on); DspKind.TUBE -> setTubeOn(on)
        DspKind.DEESSER -> setDeesserOn(on); DspKind.SPATIAL -> setSpatialOn(on)
    }
    /** 값을 처음으로 (켜짐은 그대로) */
    fun resetDsp(k: DspKind) = when (k) {
        DspKind.VITAL -> setVital(com.ddalkkak.eq.dsp.VitalSettings.START); DspKind.DEEPBASS -> setDeepBass(com.ddalkkak.eq.dsp.DeepBassSettings())
        DspKind.TUBE -> setTube(com.ddalkkak.eq.dsp.TubeSettings()); DspKind.DEESSER -> setDeesser(com.ddalkkak.eq.dsp.DeEsserSettings())
        DspKind.SPATIAL -> { setReverbOn(false); setReverbAmount(SpatialFx.defaultAmount) }
    }
    private fun loadCards() {
        val saved = store.dspCards
        val first = saved == null           // 넣고 빼기가 생기기 전 버전에서 옴: 켜 뒀거나 값을 바꿔 둔 것은 넣어 둔 것으로
        setCards(DspKind.entries.filter { k ->
            saved != null && k.key in saved || when (k) {
                DspKind.VITAL -> store.vitalOn || first && store.vital != com.ddalkkak.eq.dsp.VitalSettings.START
                DspKind.DEEPBASS -> store.deepBassOn
                DspKind.TUBE -> store.tubeOn
                DspKind.DEESSER -> store.deesserOn || first && store.deesser != com.ddalkkak.eq.dsp.DeEsserSettings()
                DspKind.SPATIAL -> store.spatialOn || first && (store.reverbOn || store.reverbAmount >= 0)
            }
        })
        _dspFolded.value = store.dspFolded.let { f -> DspKind.entries.filter { it.key in f }.toSet() }
    }

    // ----- 디에서 (앱 설정). 줄이기만 해서 프리앰프는 안 바뀜 -----
    private val _deesserOn = MutableStateFlow(false)
    val deesserOn: StateFlow<Boolean> = _deesserOn.asStateFlow()
    /** 컨볼루션이 돌고 있고 켠 DSP 가 하나라도 있음 (쉬는 중이라도 소리에 DSP 는 걸림) */
    val dspActive: kotlinx.coroutines.flow.Flow<Boolean> =
        kotlinx.coroutines.flow.combine(convRunning, _spatialOn, _vitalOn, _deesserOn, kotlinx.coroutines.flow.combine(_deepBassOn, _tubeOn) { b, t -> b || t }) {
            c, s, v, d, bt -> c && (s || v || d || bt) }
    val dspActiveNow: Boolean get() = convRunning.value && (_spatialOn.value || _vitalOn.value || _deesserOn.value || _deepBassOn.value || _tubeOn.value)
    private val _deesser = MutableStateFlow(com.ddalkkak.eq.dsp.DeEsserSettings())
    val deesser: StateFlow<com.ddalkkak.eq.dsp.DeEsserSettings> = _deesser.asStateFlow()
    fun setDeesserOn(on: Boolean) { if (on) addCard(DspKind.DEESSER); _deesserOn.value = on; store.deesserOn = on }
    fun setDeesser(v: com.ddalkkak.eq.dsp.DeEsserSettings) { val c = v.clean(); if (c != _deesser.value) { _deesser.value = c; store.deesser = c } }

    /** 크로스피드 · 리버브 · Vital DSP · 딥 베이스 · 진공관이 이 프로필의 프리앰프를 모두 얼마나 더 내리는지 (컨볼루션에서만) */
    fun dspHeadroomDb(p: Profile): Double {
        val sp = spatialHeadroomDb()
        val deep = _deepBass.value.takeIf { _deepBassOn.value && it.amount > 0 }; val tube = _tube.value.takeIf { _tubeOn.value && it.active }
        if (!_vitalOn.value && deep == null && tube == null) return sp
        val fir = fir(p)
        return sp + com.ddalkkak.eq.dsp.DspHeadroom.db(_vital.value.takeIf { _vitalOn.value }, deep, tube, p.curvesDb(fir, com.ddalkkak.eq.dsp.Eq.PREAMP_GRID), p.appliedPreamp(fir) - sp)
    }
    private val _noCaptureApps = MutableStateFlow<Set<String>>(emptySet())
    val noCaptureApps: StateFlow<Set<String>> = _noCaptureApps.asStateFlow()
    val convInputRms = MutableStateFlow(0f)
    /** 세션을 직접 찾는 방법 (진단) */
    val detectMethod = MutableStateFlow("-")
    /** 이 앱이 직접 재생하는 세션 (좌우 밸런스 노이즈) — 서비스가 따로 붙이지 않게 */
    val ownSessions: MutableSet<Int> = java.util.Collections.synchronizedSet(HashSet())

    /** 세션 진단 기록 (최근 30개): 어느 앱이 세션을 알려 왔고 붙였는지 */
    data class SessionEvent(val time: Long, val pkg: String, val session: Int, val what: String, val result: String)
    val sessionLog = MutableStateFlow<List<SessionEvent>>(emptyList())

    fun logSession(pkg: String, session: Int, what: String, result: String) {
        sessionLog.value = (listOf(SessionEvent(System.currentTimeMillis(), pkg, session, what, result)) + sessionLog.value).take(30)
    }

    private var inited = false

    fun init(ctx: Context) {
        if (inited) return
        inited = true
        app = ctx.applicationContext
        store = Store(app)
        SpatialFx.load(app)
        loadFromStore()
        Thread({ runCatching { store.dropUnusedIrs() } }, "cleanup").start()
        val am = app.getSystemService(AudioManager::class.java)
        val main = Handler(Looper.getMainLooper())
        // 기기 연결·해제 + 출력 경로 변경(블루투스 ↔ 폰 스피커, 블루투스 기기끼리 바꾸기 등). 경로는 조금 늦게 바뀌어서 한 번 더 확인
        val later = Runnable { refreshOutput() }
        fun changed() { refreshOutput(); main.removeCallbacks(later); main.postDelayed(later, 800) }
        am.registerAudioDeviceCallback(object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = changed()
            override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = changed()
        }, main)
        runCatching {
            @Suppress("DEPRECATION")
            app.getSystemService(android.media.MediaRouter::class.java).addCallback(android.media.MediaRouter.ROUTE_TYPE_LIVE_AUDIO,
                object : android.media.MediaRouter.SimpleCallback() {
                    override fun onRouteSelected(router: android.media.MediaRouter?, type: Int, info: android.media.MediaRouter.RouteInfo?) = changed()
                    override fun onRouteUnselected(router: android.media.MediaRouter?, type: Int, info: android.media.MediaRouter.RouteInfo?) = changed()
                    override fun onRouteChanged(router: android.media.MediaRouter?, info: android.media.MediaRouter.RouteInfo?) = changed()
                }, android.media.MediaRouter.CALLBACK_FLAG_UNFILTERED_EVENTS)
        }
        refreshOutput()
        if (_enabled.value) startService() else Notifier.showOff(app, true)
    }

    /** 저장된 값 → 상태 (처음 · 백업 복원 뒤) */
    private fun loadFromStore() {
        _profiles.value = store.loadProfiles()
        _activeId.value = store.activeId
        _enabled.value = store.enabled
        _attachMode.value = store.attachMode
        _deviceMap.value = store.deviceMap
        _autoSwitch.value = store.autoSwitch
        _bootStart.value = store.bootStart
        _limiter.value = store.limiter
        _processing.value = store.processing
        _dpFrameMs.value = store.dpFrameMs
        _hideIcon.value = store.hideIcon
        _excludedApps.value = store.excludedApps
        _seenApps.value = store.seenApps
        _noCaptureApps.value = store.noCaptureApps
        _pairing.value = store.pairing
        _remoteOn.value = store.remoteOn
        _autoUpdate.value = store.autoUpdate
        _spatialOn.value = false                  // 캡처는 앱을 다시 켜면 끊겨 있으므로 크로스피드도 꺼진 채로 시작
        _vitalOn.value = false
        vitalBypass.value = false
        _vital.value = store.vital
        _deesserOn.value = false
        _deesser.value = store.deesser
        _deepBassOn.value = false
        _deepBass.value = store.deepBass
        _tubeOn.value = false
        _tube.value = store.tube
        loadCards()
        _longApps.value = store.longApps
        _theme.value = store.theme
        _guideDone.value = store.guideDone
        _reverbOn.value = store.reverbOn
        _reverbAmount.value = store.reverbAmount.toDouble().takeIf { it >= 0 } ?: SpatialFx.defaultAmount
    }

    /** 백업 복원 뒤: 파일·설정을 다시 읽어 화면·엔진에 반영 */
    fun reload() {
        loadFromStore()
        if (_profiles.value.none { it.id == _activeId.value }) setActive(_profiles.value.firstOrNull()?.id)
    }

    private val _autoUpdate = MutableStateFlow(false)
    val autoUpdate: StateFlow<Boolean> = _autoUpdate.asStateFlow()
    fun setAutoUpdate(on: Boolean) { _autoUpdate.value = on; store.autoUpdate = on }

    val active: Profile? get() = _profiles.value.firstOrNull { it.id == _activeId.value }

    /** 취향 고르기: 후보 EQ 를 지금 재생 중인 음악에 바로 걸어 봄 (null = 평소 프로필) */
    val preview = MutableStateFlow<Profile?>(null)
    /** 개인화 테스트 소리 재생 중: 테스트 소리에 EQ 를 직접 걸므로 전역 EQ 는 잠깐 끔 */
    val testing = MutableStateFlow(false)

    /** 엔진에 걸 프로필 (취향 후보가 있으면 그것) */
    fun current(): kotlinx.coroutines.flow.Flow<Profile?> =
        kotlinx.coroutines.flow.combine(_profiles, _activeId, preview) { ps, id, pv -> pv ?: ps.firstOrNull { it.id == id } }

    // ----- 프로필 -----
    fun upsert(p: Profile) {
        store.save(p)
        val isNew = _profiles.value.none { it.id == p.id }
        _profiles.value = (_profiles.value.filter { it.id != p.id } + p).sortedBy { it.name }
        if (isNew && _activeId.value == null) setActive(p.id)       // 쓰는 프로필이 없을 때 만든 건 바로 사용
    }

    /** 지금 저장된 프로필을 고침 (그사이 지워졌으면 아무것도 안 함) */
    fun update(id: String, change: (Profile) -> Profile) { _profiles.value.firstOrNull { it.id == id }?.let { upsert(change(it)) } }

    fun delete(p: Profile) {
        store.delete(p)
        _profiles.value = _profiles.value.filter { it.id != p.id }
        if (_activeId.value == p.id) setActive(null)
        setDeviceMap(_deviceMap.value.filterValues { it != p.id })
    }

    /** 사용자가 고름. 다른 출력 기기에 연결된 프로필이면 그 기기에서만 소리를 바꿈 (지금 기기에선 쉼) */
    fun setActive(id: String?) {
        pick(id)
        autoPaused.value = pausedFor(id)
    }

    /** 지금 프로필이 연결된 기기 이름 ("Gemini II" 등, 쉬는 중 안내에) */
    fun linkedDevices(): String = _deviceMap.value.filterValues { it == _activeId.value }.keys
        .map { k -> k.substringAfter(':').ifBlank { deviceLabel(k) } }.distinct().sorted().joinToString(" · ")

    /** 출력 기기별 자동 전환이 켜져 있고, 이 프로필이 다른 기기(들)에만 연결돼 있으면 쉼 */
    private fun pausedFor(id: String?): Boolean {
        if (!_autoSwitch.value || id == null) return false
        val keys = _deviceMap.value.filterValues { it == id }.keys
        val cur = _output.value?.key ?: return false
        return keys.isNotEmpty() && cur !in keys
    }

    private fun pick(id: String?) {
        _activeId.value = id
        store.activeId = id
    }

    fun setEnabled(on: Boolean) {
        _enabled.value = on
        store.enabled = on
        if (!on) { compare.value = false; bypass.value = false }
        Notifier.showOff(app, !on)          // 꺼지면 '쉬는 중' 알림 (켜짐 알림은 서비스가)
        // 막 켠 서비스가 아직 뜨는 중이면 멈추지 않고 둠 → 뜨고 나서 꺼진 걸 보고 스스로 끝냄 (EqService.onStartCommand)
        if (on) startService() else if (!starting) app.stopService(Intent(app, EqService::class.java))
        EqTileService.refresh(app)
    }

    fun setAttachMode(mode: String) {
        _attachMode.value = mode
        store.attachMode = mode
    }

    // ----- 출력 기기별 자동 전환 -----
    fun setDeviceMap(m: Map<String, String>) {
        _deviceMap.value = m
        store.deviceMap = m
        if (::app.isInitialized && _autoSwitch.value) _output.value?.let { applyAutoSwitch(it) }   // 연결을 바꾸면 바로 반영
    }

    fun setBootStart(on: Boolean) { _bootStart.value = on; store.bootStart = on }

    fun setLimiter(on: Boolean) { _limiter.value = on; store.limiter = on }

    fun setProcessing(on: Boolean) { _processing.value = on; store.processing = on }

    fun setDpFrameMs(v: Float) { _dpFrameMs.value = v; store.dpFrameMs = v }

    fun setHideIcon(on: Boolean) {
        _hideIcon.value = on; store.hideIcon = on
        if (!_enabled.value) Notifier.showOff(app, true)       // 꺼짐 알림도 바로 다시 (켜짐 알림은 서비스가)
    }

    fun setAppExcluded(pkg: String, excluded: Boolean) {
        _excludedApps.value = if (excluded) _excludedApps.value + pkg else _excludedApps.value - pkg
        store.excludedApps = _excludedApps.value
    }

    /** 이번 컨볼루션 동안만 캡처에서 뺀 앱 (저장 안 함) */
    private val tempNoCapture = HashSet<String>()

    @Synchronized
    fun markNoCapture(pkg: String, no: Boolean, keep: Boolean = true) {
        if (no && !keep) tempNoCapture += pkg else tempNoCapture -= pkg
        _noCaptureApps.value = if (no) _noCaptureApps.value + pkg else _noCaptureApps.value - pkg
        store.noCaptureApps = _noCaptureApps.value - tempNoCapture
    }

    @Synchronized
    fun forgetTempNoCapture() {
        if (tempNoCapture.isEmpty()) return
        _noCaptureApps.value = _noCaptureApps.value - tempNoCapture
        tempNoCapture.clear()
    }

    fun forgetApp(pkg: String) {
        _seenApps.value = _seenApps.value - pkg
        store.seenApps = _seenApps.value
        _longApps.value -= pkg; store.longApps = _longApps.value
        setAppExcluded(pkg, false)
    }

    /** 재생 앱을 인식했을 때 (목록에 남김). 저장은 가끔만 (1분에 한 번) */
    fun markSeen(pkg: String) {
        val now = System.currentTimeMillis()
        val prev = _seenApps.value[pkg]
        _seenApps.value = _seenApps.value + (pkg to now)
        if (prev == null || now - prev > 60_000) store.seenApps = _seenApps.value
    }

    fun setAutoSwitch(on: Boolean) {
        _autoSwitch.value = on
        store.autoSwitch = on
        if (on) _output.value?.let { applyAutoSwitch(it) } else autoPaused.value = false
    }

    fun linkCurrentDevice(profileId: String) {
        val d = _output.value ?: return
        setDeviceMap(_deviceMap.value + (d.key to profileId))
    }

    fun unlinkDevice(key: String) = setDeviceMap(_deviceMap.value - key)

    private val PRIORITY = listOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    )

    private fun typeName(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET -> "블루투스"
        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "유선"
        else -> "폰 스피커"
    }

    /** 음악이 실제로 나가는 기기 (안드로이드 13+). 못 알면 연결된 기기 중 우선순위로 */
    private fun routedOutput(am: AudioManager, outs: Array<AudioDeviceInfo>): AudioDeviceInfo? {
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            val attrs = android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA).build()
            for (a in am.getAudioDevicesForAttributes(attrs)) {
                val hit = outs.firstOrNull { it.type == a.type && (a.address.isBlank() || it.address == a.address) }
                    ?: outs.firstOrNull { it.type == a.type }
                if (hit != null && hit.type in PRIORITY) return hit
            }
        }
        return PRIORITY.firstNotNullOfOrNull { t -> outs.firstOrNull { it.type == t } }
    }

    private fun refreshOutput() {
        val am = app.getSystemService(AudioManager::class.java)
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val d = routedOutput(am, outs) ?: return
        val pn = d.productName?.toString().orEmpty()
        val name = if (d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || pn.isBlank()) typeName(d.type) else "${typeName(d.type)} · $pn"
        val od = OutputDevice("${d.type}:$pn", name, d.type)
        if (od == _output.value) return
        android.util.Log.i("AppState", "출력 바뀜: ${od.name}")
        _output.value = od
        if (_autoSwitch.value) applyAutoSwitch(od)
    }

    /** 출력 기기가 바뀌어 프로필을 바꾸거나 다시 켜기 직전 (서비스가 프리앰프부터 내림) */
    @Volatile var beforeSwitch: ((Profile) -> Unit)? = null

    /**
     * 출력 기기별 자동 전환: 연결된 프로필이 있으면 그걸로 (쉬던 중이면 다시 켬).
     * 없고 지금 프로필이 다른 기기에 연결된 거면 EQ 를 쉼 (예: 블루투스 이어폰 프로필을 폰 스피커에 걸지 않게).
     * 지금 프로필이 어느 기기에도 연결 안 된 거면 그대로 둠.
     */
    private fun applyAutoSwitch(od: OutputDevice) {
        val map = _deviceMap.value
        val id = map[od.key]?.takeIf { pid -> _profiles.value.any { it.id == pid } }
        if (id != null) {
            // 바뀌기 전에 먼저 알림 → 새 EQ 를 계산하는 동안 큰 소리가 새지 않게
            if (id != _activeId.value || autoPaused.value) _profiles.value.firstOrNull { it.id == id }?.let { p -> beforeSwitch?.invoke(p) }
            pick(id); autoPaused.value = false; return
        }
        autoPaused.value = pausedFor(_activeId.value)
    }

    /** 출력 기기 키 → 화면 이름 (예: "블루투스 · WH-1000XM5") */
    fun deviceLabel(key: String): String {
        val type = key.substringBefore(':').toIntOrNull() ?: -1
        val pn = key.substringAfter(':')
        return if (pn.isBlank()) typeName(type) else "${typeName(type)} · $pn"
    }

    // ----- 폰에서 만드는 프리셋 -----
    fun newLocalId(): String = "local_" + java.util.UUID.randomUUID().toString().take(8)

    fun createBlank(name: String): Profile {
        val p = Profile(id = newLocalId(), name = name, kind = "", targetLabel = "")
        upsert(p)
        return p
    }

    /** 복제본은 폰 프리셋 (PC 에서 다시 받아도 안 덮어씀). 그래프용 측정치·타겟은 그대로. */
    fun duplicate(src: Profile, name: String): Profile {
        val p = src.copy(id = newLocalId(), name = name, pcId = null, pcCreated = null, pcName = null, filtersFromPc = emptyList(),
            balancePc = emptyMap(), pcL = null, pcR = null, irRates = emptyList(), recipePc = null)
        if (src.hasFir) runCatching { store.firFile(src.id).copyTo(store.firFile(p.id), overwrite = true) }
        upsert(p)
        return p
    }

    // ----- PC 연동 -----
    fun setPairing(p: Pairing?) {
        _pairing.value = p
        store.pairing = p
    }

    /**
     * 받은 묶음 저장. 같은 프로필이 있으면 덮어씀 (폰에서 고친 내용은 호출 전에 확인).
     * keepExtras: 폰에서 더한 것(L·R 필터 · 채널 게인 · FIR · 직접 정한 프리앰프 · 바꾼 이름)은 남김
     */
    fun importReceived(r: LinkClient.Received, keepExtras: Boolean = true): Profile {
        val got = Profile.fromBundle(r.bundle, r.pairing.pcId, _profiles.value)
        val old = _profiles.value.firstOrNull { it.id == got.id }
        val p = if (old != null && keepExtras) old.keepExtrasIn(got) else got
        if (old != null && old.hasFir && !p.hasFir) dropFirFile(p.id)
        upsert(p)
        setPairing(r.pairing)
        if (_activeId.value == null) setActive(p.id)
        return p
    }

    // ----- 사용자 FIR -----
    private val firCache = HashMap<String, Pair<Long, com.ddalkkak.eq.dsp.FirData>>()

    /** 프로필의 FIR (없거나 못 읽으면 null). 파일을 한 번 읽어 두고, 다시 가져오면(firRev) 새로 읽음 */
    @Synchronized
    fun fir(p: Profile?): com.ddalkkak.eq.dsp.FirData? {
        if (p == null || !p.hasFir) return null
        firCache[p.id]?.let { (rev, d) -> if (rev == p.firRev) return d }
        val f = store.firFile(p.id)
        if (!f.exists()) return null
        val d = runCatching { com.ddalkkak.eq.dsp.Fir.parse(f.readBytes()).data }.getOrNull() ?: return null
        firCache[p.id] = p.firRev to d
        return d
    }

    /** wav → 이 프로필의 FIR. 게인은 가장 큰 증폭만큼 낮춘 값 (클리핑 방지). 안내 문구 반환 */
    fun importFir(p: Profile, displayName: String, bytes: ByteArray, mode: String = p.firMode): String {
        val r = com.ddalkkak.eq.dsp.Fir.parse(bytes)
        store.firFile(p.id).writeBytes(com.ddalkkak.eq.dsp.Fir.toWav(r.data))
        val gain = -kotlin.math.round(maxOf(0.0, r.data.peakDb()) * 10) / 10 + 0.0     // +0.0: -0 대신 0
        val np = p.copy(firName = displayName, firMode = mode, firGainDb = gain, firRev = System.currentTimeMillis())
        synchronized(this) { firCache[np.id] = np.firRev to r.data }
        upsert(np)
        val lines = ArrayList<String>()
        lines += "${r.data.taps} 탭 · " + (if (r.data.stereo) "스테레오" else "모노") +
            (if (r.srcRate != com.ddalkkak.eq.dsp.Fir.FS) " · ${r.srcRate} Hz → 48 kHz 로 바꿈" else " · 48 kHz")
        if (r.truncated) lines += "${r.srcTaps} 탭 중 앞 ${com.ddalkkak.eq.dsp.Fir.MAX_TAPS} 탭만 써요"
        if (gain < 0) lines += "클리핑 방지로 게인 ${"%.1f".format(gain)} dB"
        val lat = r.data.latencyMs()
        if (lat > 2) lines += "FIR 자체 지연 약 ${"%.0f".format(lat)} ms (선형 위상)"
        return lines.joinToString(". ")
    }

    private fun dropFirFile(id: String) {
        store.firFile(id).delete()
        synchronized(this) { firCache.remove(id) }
    }

    fun removeFir(p: Profile) {
        dropFirFile(p.id)
        upsert(p.copy(firName = "", firRev = 0, firGainDb = 0.0))
    }

    /** 서비스를 시작시켰고 아직 startForeground 를 부르기 전. 이 사이에 stopService 를 부르면 시스템이 앱을 강제 종료함 */
    @Volatile private var starting = false

    /** 서비스가 포그라운드로 뜸 */
    fun serviceReady() { starting = false }

    private fun startService() {
        starting = true
        try {
            ContextCompat.startForegroundService(app, Intent(app, EqService::class.java))
        } catch (e: Exception) {
            // 백그라운드에서는 시작이 거부될 수 있음 (안드로이드 12+) → 앱을 열 때 ensureService 로 다시
            starting = false
            android.util.Log.e("AppState", "서비스 시작 거부", e)
            logSession("(서비스)", 0, "열림", "시작 거부됨: ${e.javaClass.simpleName}")
            Notifier.showOff(app, true)
        }
    }

    /** 앱을 열 때: 켜져 있어야 하는데 서비스가 죽어 있으면 다시 시작 */
    fun ensureService() { if (_enabled.value && !serviceRunning.value && !starting) startService() }
}
