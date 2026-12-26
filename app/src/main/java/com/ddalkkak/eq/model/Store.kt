package com.ddalkkak.eq.model

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 프로필 파일 · 사용자 FIR · 앱 설정 (filesDir). */
class Store(private val ctx: Context) {
    private val profDir = File(ctx.filesDir, "profiles").apply { mkdirs() }
    private val prefs = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    fun loadProfiles(): List<Profile> = profDir.listFiles { f -> f.extension == "json" }.orEmpty()
        .mapNotNull { runCatching { Profile.fromJson(JSONObject(it.readText())) }.getOrNull() }
        .sortedBy { it.name }

    fun save(p: Profile) {
        val tmp = File(profDir, "${p.id}.json.tmp")
        tmp.writeText(p.toJson().toString())
        tmp.renameTo(File(profDir, "${p.id}.json"))
    }

    fun delete(p: Profile) {
        File(profDir, "${p.id}.json").delete()
        firFile(p.id).delete()
    }

    /** v1.3.0 까지 PC 에서 받아 두기만 하고 쓰지 않던 컨볼루션 IR (IR 은 폰이 필터로 직접 만듦) → 지워서 공간을 비움 */
    fun dropUnusedIrs() { File(ctx.filesDir, "ir").deleteRecursively() }

    // ----- 크로스피드 · 리버브 (앱 설정: 측정과 무관해서 프로필과 따로) -----
    var spatialOn: Boolean
        get() = prefs.getBoolean("spatialOn", false)
        set(v) = prefs.edit().putBoolean("spatialOn", v).apply()
    var reverbOn: Boolean
        get() = prefs.getBoolean("reverbOn", false)
        set(v) = prefs.edit().putBoolean("reverbOn", v).apply()
    /** 리버브 양 % (음수 = 아직 안 정함 → 내장 기본값) */
    var reverbAmount: Float
        get() = prefs.getFloat("reverbAmount", -1f)
        set(v) = prefs.edit().putFloat("reverbAmount", v).apply()

    // ----- Vital DSP (앱 설정, 프로필과 따로) -----
    var vitalOn: Boolean
        get() = prefs.getBoolean("vitalOn", false)
        set(v) = prefs.edit().putBoolean("vitalOn", v).apply()
    var vital: com.ddalkkak.eq.dsp.VitalSettings
        get() = runCatching { vitalFromJson(JSONObject(prefs.getString("vital", null)!!)) }.getOrDefault(com.ddalkkak.eq.dsp.VitalSettings.START)
        set(v) = prefs.edit().putString("vital", v.toJson().toString()).apply()

    var deesserOn: Boolean
        get() = prefs.getBoolean("deesserOn", false)
        set(v) = prefs.edit().putBoolean("deesserOn", v).apply()
    var deesser: com.ddalkkak.eq.dsp.DeEsserSettings
        get() = com.ddalkkak.eq.dsp.DeEsserSettings().let { d -> d.copy(prefs.getInt("deesserAmount", d.amount), prefs.getInt("deesserFreq", d.freq)).clean() }
        set(v) = prefs.edit().putInt("deesserAmount", v.amount).putInt("deesserFreq", v.freq).apply()

    // ----- 딥 베이스 · 딸깍 진공관 (앱 설정) -----
    var deepBassOn: Boolean
        get() = prefs.getBoolean("deepBassOn", false)
        set(v) = prefs.edit().putBoolean("deepBassOn", v).apply()
    var deepBass: com.ddalkkak.eq.dsp.DeepBassSettings
        get() = com.ddalkkak.eq.dsp.DeepBassSettings().let { d -> d.copy(prefs.getInt("deepBassAmount", d.amount), prefs.getInt("deepBassHz", d.hz)).clean() }
        set(v) = prefs.edit().putInt("deepBassAmount", v.amount).putInt("deepBassHz", v.hz).apply()
    var tubeOn: Boolean
        get() = prefs.getBoolean("tubeOn", false)
        set(v) = prefs.edit().putBoolean("tubeOn", v).apply()
    var tube: com.ddalkkak.eq.dsp.TubeSettings
        get() = com.ddalkkak.eq.dsp.TubeSettings().let { d -> d.copy(prefs.getInt("tubeWarm", d.warm), prefs.getInt("tubeClear", d.clear)).clean() }
        set(v) = prefs.edit().putInt("tubeWarm", v.warm).putInt("tubeClear", v.clear).apply()

    /** DSP 탭에 넣은 카드들 (DspKind.key, 쉼표로). null = 넣고 빼기가 생기기 전 버전에서 온 것 */
    var dspCards: List<String>?
        get() = prefs.getString("dspCards", null)?.split(",")?.filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("dspCards", v?.joinToString(",")).apply()
    /** 접어 둔 DSP 카드 */
    var dspFolded: List<String>
        get() = (prefs.getString("dspFolded", null) ?: "").split(",").filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString("dspFolded", v.joinToString(",")).apply()

    /** 화면 테마: system | light | dark */
    var theme: String
        get() = prefs.getString("theme", "system") ?: "system"
        set(v) = prefs.edit().putString("theme", v).apply()

    private val firDir = File(ctx.filesDir, "fir").apply { mkdirs() }
    fun firFile(id: String) = File(firDir, "$id.wav")

    // ----- 설정 -----
    var activeId: String?
        get() = prefs.getString("active", null)
        set(v) = prefs.edit().putString("active", v).apply()

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) = prefs.edit().putBoolean("enabled", v).apply()

    /** "session" = 플레이어가 알려 주는 세션마다 / "global" = 전역 세션 0 (세션을 안 알리는 앱까지, 기기에 따라 안 됨) */
    var attachMode: String
        get() = prefs.getString("attach", "session") ?: "session"
        set(v) = prefs.edit().putString("attach", v).apply()

    /** 출력 기기별 프로필 자동 전환 */
    var autoSwitch: Boolean
        get() = prefs.getBoolean("autoSwitch", true)
        set(v) = prefs.edit().putBoolean("autoSwitch", v).apply()

    /** 재부팅 뒤 자동 시작 (EQ 를 켜 둔 상태였을 때만) */
    var bootStart: Boolean
        get() = prefs.getBoolean("bootStart", true)
        set(v) = prefs.edit().putBoolean("bootStart", v).apply()

    /** 클리핑 방지 리미터 */
    var limiter: Boolean
        get() = prefs.getBoolean("limiter", true)
        set(v) = prefs.edit().putBoolean("limiter", v).apply()

    /** 처음 켤 때 배터리 최적화 제외를 이미 물어봤는지 */
    var askedBattery: Boolean
        get() = prefs.getBoolean("askedBattery", false)
        set(v) = prefs.edit().putBoolean("askedBattery", v).apply()

    /** 홈의 첫 사용 안내를 끝냄 (처음부터: 예전에 EQ 를 켜 본 적이 있으면 끝낸 걸로) */
    var guideDone: Boolean
        get() = prefs.getBoolean("guideDone", askedBattery)
        set(v) = prefs.edit().putBoolean("guideDone", v).apply()

    /** 오디오 처리 (끄면 다른 EQ 앱에 양보: 소리를 전혀 건드리지 않음) */
    var processing: Boolean
        get() = prefs.getBoolean("processing", true)
        set(v) = prefs.edit().putBoolean("processing", v).apply()

    /** 상태 표시줄 아이콘 숨기기 (알림 중요도 '최소') */
    /** PC 리모컨을 씀 (리모컨 탭 오른쪽 위 스위치) */
    var remoteOn: Boolean
        get() = prefs.getBoolean("remoteOn", true)
        set(v) = prefs.edit().putBoolean("remoteOn", v).apply()
    var hideIcon: Boolean
        get() = prefs.getBoolean("hideIcon", false)
        set(v) = prefs.edit().putBoolean("hideIcon", v).apply()

    /** EQ 를 걸지 않을 재생 앱 (패키지) */
    var excludedApps: Set<String>
        get() = prefs.getStringSet("excluded", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("excluded", v).apply()

    /** 지금까지 인식된 재생 앱 → 마지막으로 본 시각(ms) */
    var seenApps: Map<String, Long>
        get() = prefs.getString("seen", null)?.let { s ->
            val o = JSONObject(s); o.keys().asSequence().associateWith { o.getLong(it) }
        } ?: emptyMap()
        set(v) = prefs.edit().putString("seen", JSONObject(v).toString()).apply()

    /** 한 번에 1분 넘게 소리를 낸 앱 (앱 목록에서 알림음만 내는 앱과 가르려고) */
    var longApps: Set<String>
        get() = prefs.getStringSet("longApps", emptySet())!!.toSet()
        set(v) = prefs.edit().putStringSet("longApps", v).apply()

    /** DynamicsProcessing 처리 단위 (ms). 길수록 저음 해상도↑ 지연↑ */
    var dpFrameMs: Float
        // 예전 5ms 설정은 10ms 로 (5ms 는 정확도에 비해 얻는 게 적어서 뺌)
        get() = prefs.getFloat("dpFrame2", 20f).let { if (it < 10f) 10f else it }
        set(v) = prefs.edit().putFloat("dpFrame2", v).apply()

    /** 재생 캡처를 막는 앱 (컨볼루션 모드에서 일반 EQ 로 처리). 스포티파이는 처음부터 */
    var noCaptureApps: Set<String>
        get() = prefs.getStringSet("noCapture", setOf("com.spotify.music"))!!.toSet()
        set(v) = prefs.edit().putStringSet("noCapture", v).apply()

    /** 앱을 열 때 GitHub 에서 새 버전을 찾아 확인 없이 설치 (안드로이드 12+, 첫 업데이트는 확인 필요) */
    var autoUpdate: Boolean
        get() = prefs.getBoolean("autoUpdate", false)
        set(v) = prefs.edit().putBoolean("autoUpdate", v).apply()

    /** 마지막으로 업데이트를 확인한 시각 (ms) */
    var updateCheckedAt: Long
        get() = prefs.getLong("updateCheckedAt", 0L)
        set(v) = prefs.edit().putLong("updateCheckedAt", v).apply()

    /** 찾아 둔 새 버전 (홈에 알림) */
    var updateFound: String?
        get() = prefs.getString("updateFound", null)
        set(v) = prefs.edit().putString("updateFound", v).apply()

    var pairing: Pairing?
        get() = prefs.getString("pairing", null)?.let { runCatching { Pairing.fromJson(JSONObject(it)) }.getOrNull() }
        set(v) = prefs.edit().putString("pairing", v?.toJson()?.toString()).apply()

    /** 출력 기기 키 → 프로필 id */
    var deviceMap: Map<String, String>
        get() = prefs.getString("devices", null)?.let { s ->
            val o = JSONObject(s); o.keys().asSequence().associateWith { o.getString(it) }
        } ?: emptyMap()
        set(v) = prefs.edit().putString("devices", JSONObject(v).toString()).apply()
}

data class Pairing(val pcId: String, val token: String, val pcName: String, val hosts: List<String>, val port: Int) {
    fun toJson(): JSONObject = JSONObject().put("id", pcId).put("t", token).put("n", pcName)
        .put("h", hosts.joinToString(",")).put("p", port)

    companion object {
        fun fromJson(o: JSONObject) = Pairing(o.getString("id"), o.getString("t"), o.optString("n"),
            o.optString("h").split(",").filter { it.isNotBlank() }, o.optInt("p", 47811))
    }
}
