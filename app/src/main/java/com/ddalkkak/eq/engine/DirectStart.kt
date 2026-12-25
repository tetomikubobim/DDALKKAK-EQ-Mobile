package com.ddalkkak.eq.engine

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.concurrent.thread

/**
 * 직접 캡처(PrivAudio) 권한을 재부팅 · 업데이트 뒤에 앱이 스스로 다시 켬 (선택 기능, PC 에서 한 번 설정).
 * 허용한 와이파이에서 무선 디버깅을 몇 초 켜고 → 이 폰 자신에 접속해(SelfAdb) PrivInstr 를 실행 → 무선 디버깅을 도로 끔.
 * 소리 길이 바뀌며 재생이 잠깐 끊기므로, 저절로 켜는 것은 소리가 멈춰 있을 때만 함.
 * 앱은 다시 시작되지 않음 (--no-restart). 그게 안 되는 폰이면 예전처럼 한 번 다시 시작됨 (PrivAudio.reachable).
 */
object DirectStart {
    /** NONE 설정 안 함 · ON 권한 있음 · WIFI 허용한 와이파이를 기다림 · MUSIC 재생이 멈추길 기다림 · BUSY 켜는 중 · FAILED 못 켬 */
    enum class State { NONE, ON, WIFI, MUSIC, BUSY, FAILED }

    private const val TAG = "DirectStart"
    private const val WIFI_DEBUG = "adb_wifi_enabled"
    private const val KEY_EXPIRY = "adb_allowed_connection_time"       // 안 쓴 디버깅 허용이 지워지는 시간 (0 = 안 지움)
    private const val TRIES = 3

    val state = MutableStateFlow(State.NONE)
    val error = MutableStateFlow("")
    /** PC 에서 설정하는 중 (화면 안내 · PC 가 읽는 진행 상태): "" | key | key_ok | wifi | fail:… */
    val setup = MutableStateFlow("")

    private fun prefs(c: Context) = c.getSharedPreferences("direct", Context.MODE_PRIVATE)
    fun canWrite(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
    /** PC 에서 설정을 마쳤고 켜 둠 */
    fun isSetUp(c: Context) = Build.VERSION.SDK_INT >= 33 && prefs(c).getBoolean("on", false) && SelfAdb.hasKey(c) && canWrite(c)

    fun refresh(c: Context) {
        if (state.value == State.BUSY) return
        state.value = when {
            PrivAudio.granted(c) -> State.ON
            !isSetUp(c) -> State.NONE
            state.value == State.ON || state.value == State.NONE -> State.WIFI
            else -> state.value
        }
    }

    // ----- 와이파이 -----
    private val MAC = Regex("BSSID: ((?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2})")

    /** 'dumpsys wifi' 의 지금 연결 줄 → 공유기 신호 주소 (연결 안 됨 · 가려짐이면 null) */
    fun parseBssid(line: String): String? = MAC.find(line)?.groupValues?.get(1)?.lowercase()
        ?.takeIf { it != "02:00:00:00:00:00" && it != "00:00:00:00:00:00" }

    /** 지금 와이파이. DUMP 권한으로 읽음 (위치 권한이 필요 없음) */
    private fun bssid(): String? = runCatching {
        val p = ProcessBuilder("dumpsys", "wifi").redirectErrorStream(true).start()
        try { p.inputStream.bufferedReader().useLines { ls -> ls.firstOrNull { it.trimStart().startsWith("mWifiInfo ") } }?.let(::parseBssid) }
        finally { p.destroy() }
    }.getOrNull()

    private fun onWifi(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
    }

    // ----- 켜기 -----
    /** 앱 화면이 보이는 중 (보이면 다시 시작된 뒤 도로 엶) · 보이기 시작한 때 */
    @Volatile private var visible = false
    @Volatile private var visibleAt = 0L
    fun shown() { visible = true; visibleAt = SystemClock.elapsedRealtime() }
    fun hidden() { visible = false }

    private var quiet = 0
    private var unknownAt = 0L          // 모르는 와이파이라고 확인한 때 (자주 다시 묻지 않음)

    /** 켜져 있는 동안 서비스가 2초마다 부름: 조건이 맞으면 스스로 켬. 오래 걸릴 수 있어서 화면 스레드에서 부르지 말 것 */
    fun tick(c: Context) {
        refresh(c)
        if (state.value == State.BUSY || setup.value == "key" || setup.value == "wifi") return
        // 켜는 중에 앱이 꺼져서 무선 디버깅이 켜진 채 남았으면 끔 (막 다시 시작됐을 땐 PrivInstr 가 권한을 받은 뒤에 끔)
        if (SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() > 20_000) closeWifiDebug(c)
        if (state.value == State.ON || state.value == State.NONE) return
        if (!onWifi(c)) { state.value = State.WIFI; unknownAt = 0; return }
        if (tries(c) > 0) {
            // 실패할 때마다 앱이 다시 시작될 수 있어서 띄엄띄엄, 세 번까지만 (직접 누르거나 재부팅하면 처음부터)
            state.value = State.FAILED
            if (tries(c) >= TRIES) { if (!prefs(c).getBoolean("told", false)) { prefs(c).edit().putBoolean("told", true).commit(); Notifier.directFailed(c) }; return }
            if (System.currentTimeMillis() - prefs(c).getLong("triedAt", 0) < 60_000L * tries(c)) return
        }
        // 사용자가 화면을 쓰는 중이면 끊지 않음 (막 열었을 때만)
        if (!PrivAudio.reachable && visible && SystemClock.elapsedRealtime() - visibleAt > 8000) return
        if (playing(c)) { state.value = State.MUSIC; quiet = 0; return }
        if (++quiet < 2) return
        val now = SystemClock.elapsedRealtime()
        if (unknownAt != 0L && now - unknownAt < 60_000) return
        val b = bssid()
        // 모르는 와이파이에선 저절로 켜지 않음 (허용 창이 갑자기 뜨지 않게)
        if (b == null || b !in prefs(c).getStringSet("bssids", emptySet())!!) { state.value = State.WIFI; unknownAt = now; return }
        unknownAt = 0
        run(c, waitSec = 15)
    }

    /** 다른 앱이 소리를 내는 중. 컨볼루션 중엔 우리 재생이 늘 켜져 있어서 들어오는 소리와 재생 목록으로 봄 */
    private fun playing(c: Context) = if (AppState.convRunning.value) AppState.convInputRms.value > 1e-6f || AppState.playingApps.value.isNotEmpty()
        else c.getSystemService(AudioManager::class.java).isMusicActive

    /** 이번 부팅에서 잇달아 실패한 횟수 (앱이 다시 시작돼도 기억) */
    private fun tries(c: Context): Int {
        val booted = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        return if (prefs(c).getLong("triedAt", 0) < booted) 0 else prefs(c).getInt("tries", 0)
    }

    private fun clearTries(c: Context) { prefs(c).edit().remove("tries").remove("triedAt").remove("told").commit() }

    /** PrivInstr 의 결과 (앱이 다시 시작된 뒤) */
    fun finished(c: Context, ok: Boolean, msg: String) {
        if (ok) clearTries(c) else error.value = msg
        if (state.value == State.BUSY) return          // 다시 시작하지 않고 받는 중 → 기다리던 run 이 마무리
        closeWifiDebug(c)
        refresh(c)
    }

    /** 직접 누름 · PC 설정: 지금 와이파이에서 켬. 처음 보는 와이파이면 폰이 허용 창을 띄움 */
    fun startNow(c: Context) {
        val app = c.applicationContext
        if (state.value == State.BUSY) return
        clearTries(app)
        thread(name = "direct-start") { run(app, waitSec = 90) }
    }

    /** 권한이 생길 때까지 기다림. 옛 방식(다시 시작)이면 성공할 때 이 프로세스가 끝나서 돌아오지 않음 */
    @Synchronized
    private fun run(c: Context, waitSec: Int): Boolean {
        if (PrivAudio.granted(c)) { refresh(c); return true }
        state.value = State.BUSY; error.value = ""
        prefs(c).edit().putInt("tries", tries(c) + 1).putLong("triedAt", System.currentTimeMillis()).commit()
        val cr = c.contentResolver
        var found = false
        val msg = try {
            check(onWifi(c)) { "와이파이에 연결해 주세요" }
            if (Settings.Global.getInt(cr, WIFI_DEBUG, 0) != 1) {
                prefs(c).edit().putBoolean("wifiDebugByUs", true).commit()
                Settings.Global.putInt(cr, WIFI_DEBUG, 1)
            }
            val port = checkNotNull(SelfAdb.openWirelessPort(c, waitSec)) { "무선 디버깅에 접속하지 못했어요 (이 와이파이를 허용했는지 확인해 주세요)" }
            found = true
            bssid()?.let { b -> prefs(c).edit().putStringSet("bssids", prefs(c).getStringSet("bssids", emptySet())!! + b).commit() }
            val keep = PrivAudio.reachable
            val open = if (keep) "--no-restart " else if (visible) "-e open 1 " else ""
            Log.i(TAG, "접속해서 권한 켜기" + if (keep) "" else " (앱 다시 시작)")
            // 앱이 다시 시작될 수도 있고 (옛 방식) 무선 디버깅을 끄면 이 접속도 끊기므로 명령은 따로 떼어 놓음. 권한은 명령이 끝나도 남으니 30초 뒤 정리 (자동화 도구 자리를 계속 차지하지 않게)
            SelfAdb.shell(c, port, "setsid nohup sh -c 'am instrument -w --no-hidden-api-checks $open${c.packageName}/${PrivInstr::class.java.name} & P=\$!; sleep 30; kill \$P' >/dev/null 2>&1 & sleep ${if (keep) 1 else 6}")
            for (i in 0 until 100) { if (PrivAudio.granted(c)) break; Thread.sleep(100) }
            "권한을 받지 못했어요"
        } catch (e: Exception) {
            Log.w(TAG, "켜기 실패", e)
            if (found) "디버깅 허용이 풀렸어요. 폰을 PC 에 꽂고 PC 딸깍EQ 의 '폰 설정'을 한 번 더 눌러 주세요" else e.message ?: e.javaClass.simpleName
        }
        closeWifiDebug(c)
        if (PrivAudio.granted(c)) { clearTries(c); state.value = State.ON; return true }
        state.value = State.FAILED; error.value = msg
        if (setup.value.isNotEmpty()) setup.value = "fail:wifi"
        return false
    }

    /** 우리가 켠 무선 디버깅이면 도로 끔 (사용자가 켜 둔 것은 그대로) */
    fun closeWifiDebug(c: Context) {
        if (!prefs(c).getBoolean("wifiDebugByUs", false)) return
        runCatching { Settings.Global.putInt(c.contentResolver, WIFI_DEBUG, 0) }
            .onSuccess { prefs(c).edit().putBoolean("wifiDebugByUs", false).commit() }
            .onFailure { Log.w(TAG, "무선 디버깅 끄기 실패", it) }
    }

    // ----- 설정 · 해제 -----
    /** PC 가 'adb tcpip 5555' 로 잠깐 연 문으로 접속 → 폰에 'USB 디버깅 허용' 창 → 허용하면 앱 열쇠가 등록됨 */
    fun registerKey(c: Context) {
        val app = c.applicationContext
        if (setup.value == "key") return
        setup.value = "key"
        thread(name = "direct-key") {
            setup.value = try {
                check(canWrite(app)) { "권한 없음" }
                check(SelfAdb.shell(app, 5555, "id -un", 90) == "shell") { "응답 없음" }
                val cr = app.contentResolver
                val e = prefs(app).edit().putBoolean("on", true)
                if (!prefs(app).getBoolean("on", false)) e.putString("keyExpiry", Settings.Global.getString(cr, KEY_EXPIRY))
                e.commit()
                // 안 쓴 허용은 7일 뒤 지워지는데 무선 접속은 '쓴 것'으로 안 쳐서, 지워지지 않게 함 (개발자 옵션의 '승인 시간 초과 사용 안 함'과 같음)
                Settings.Global.putString(cr, KEY_EXPIRY, "0")
                "key_ok"
            } catch (e: Exception) { Log.w(TAG, "열쇠 등록 실패", e); "fail:key" }
            refresh(app)
        }
    }

    /** 끄기: 직접 캡처를 닫고 권한을 놓고, 열쇠를 지우고, 바꿨던 폰 설정을 되돌림 */
    fun disable(ctx: Context) { val app = ctx.applicationContext; thread(name = "direct-off") { off(app) } }

    private fun off(c: Context) {
        // 권한을 놓기 전에 소리 길부터 되돌림 (돌린 채로 남으면 소리가 안 남)
        if (AppState.directCapture.value) {
            runCatching { c.startService(Intent(c, EqService::class.java).setAction(EqService.ACTION_CONV_STOP)) }
            for (i in 0 until 50) if (AppState.directCapture.value) Thread.sleep(100)
            if (AppState.directCapture.value) { Log.w(TAG, "직접 캡처가 안 닫혀서 끄지 않음"); return }
        }
        val p = prefs(c)
        closeWifiDebug(c)
        if (p.getBoolean("on", false) && canWrite(c) && Settings.Global.getString(c.contentResolver, KEY_EXPIRY) == "0")
            runCatching { Settings.Global.putString(c.contentResolver, KEY_EXPIRY, p.getString("keyExpiry", null)) }
        p.edit().clear().commit()
        SelfAdb.deleteKey(c)
        PrivInstr.drop(); PrivAudio.released = true
        setup.value = ""; error.value = ""; state.value = State.NONE
        refresh(c)
    }
}

/** PC 프로그램의 [폰 설정]이 부름 (adb 셸만: 매니페스트에서 DUMP 권한을 요구). 진행 상태를 결과로 돌려줌 */
class DirectSetupReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        AppState.init(ctx)
        when (i.getStringExtra("do")) {
            "key" -> DirectStart.registerKey(ctx)
            "start" -> if (DirectStart.state.value != DirectStart.State.BUSY) { DirectStart.setup.value = "wifi"; DirectStart.startNow(ctx) }
            "end" -> DirectStart.setup.value = ""
        }
        if (isOrderedBroadcast) resultData = "setup=${DirectStart.setup.value};granted=${if (PrivAudio.granted(ctx)) 1 else 0};on=${if (DirectStart.isSetUp(ctx)) 1 else 0}"
    }
}
