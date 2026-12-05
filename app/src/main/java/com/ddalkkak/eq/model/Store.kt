package com.ddalkkak.eq.model

import android.content.Context
import org.json.JSONObject
import java.io.File

/** 프로필 파일 · IR · 앱 설정 (filesDir). */
class Store(private val ctx: Context) {
    private val profDir = File(ctx.filesDir, "profiles").apply { mkdirs() }
    private val irDir = File(ctx.filesDir, "ir").apply { mkdirs() }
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
        irDir.listFiles { f -> f.name.startsWith(p.id + "_") }?.forEach { it.delete() }
        firFile(p.id).delete()
    }

    fun irFile(id: String, rate: Int) = File(irDir, "${id}_$rate.wav")
    /** 리버브 FIR (입력 L / R 마다 스테레오 wav). irDir 에 있어서 지우기·백업이 같이 됨 */

    // ----- 크로스피드 · 리버브 (앱 설정: 측정과 무관해서 프로필과 따로) -----
    var spatialOn: Boolean
        get() = prefs.getBoolean("spatialOn", false)
        set(v) = prefs.edit().putBoolean("spatialOn", v).apply()
    /** 크로스피드 머리 크기: 너비 · 좌우 (-2~2) */
    var headWidth: Int
        get() = prefs.getInt("headWidth", 0)
        set(v) = prefs.edit().putInt("headWidth", v).apply()
    var headShadow: Int
        get() = prefs.getInt("headShadow", 0)
        set(v) = prefs.edit().putInt("headShadow", v).apply()
    /** 재부팅 등으로 Shizuku 가 꺼지기 전 컨볼루션·크로스피드가 켜져 있었는지 (Shizuku 가 다시 켜지면 이어서) */
    var convWanted: Boolean
        get() = prefs.getBoolean("convWanted", false)
        set(v) = prefs.edit().putBoolean("convWanted", v).apply()
    var convSpatial: Boolean
        get() = prefs.getBoolean("convSpatial", false)
        set(v) = prefs.edit().putBoolean("convSpatial", v).apply()
    var reverbOn: Boolean
        get() = prefs.getBoolean("reverbOn", false)
        set(v) = prefs.edit().putBoolean("reverbOn", v).apply()
    /** 리버브 양 % (음수 = 아직 안 정함 → 내장 기본값) */
    var reverbAmount: Float
        get() = prefs.getFloat("reverbAmount", -1f)
        set(v) = prefs.edit().putFloat("reverbAmount", v).apply()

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

    /** 오디오 처리 (끄면 다른 EQ 앱에 양보: 소리를 전혀 건드리지 않음) */
    var processing: Boolean
        get() = prefs.getBoolean("processing", true)
        set(v) = prefs.edit().putBoolean("processing", v).apply()

    /** 상태 표시줄 아이콘 숨기기 (알림 중요도 '최소') */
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

    /** DynamicsProcessing 처리 단위 (ms). 길수록 저음 해상도↑ 지연↑ */
    var dpFrameMs: Float
        // 예전 5ms 설정은 10ms 로 (5ms 는 정확도에 비해 얻는 게 적어서 뺌)
        get() = prefs.getFloat("dpFrame2", 20f).let { if (it < 10f) 10f else it }
        set(v) = prefs.edit().putFloat("dpFrame2", v).apply()


    /** 앱을 열 때 GitHub 에서 새 버전을 찾아 확인 없이 설치 (안드로이드 12+, 첫 업데이트는 확인 필요) */
    var autoUpdate: Boolean
        get() = prefs.getBoolean("autoUpdate", false)
        set(v) = prefs.edit().putBoolean("autoUpdate", v).apply()

    /** 마지막으로 업데이트를 확인한 시각 (ms) */
    var updateCheckedAt: Long
        get() = prefs.getLong("updateCheckedAt", 0L)
        set(v) = prefs.edit().putLong("updateCheckedAt", v).apply()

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
