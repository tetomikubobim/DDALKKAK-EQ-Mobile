package com.ddalkkak.eq.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 백업 · 복원 (zip 하나): 프로필(JSON) · 컨볼루션 IR · 앱 설정.
 *   manifest.json            {format:"ddalkkak-eq-backup", version:1, app_version, created, profiles:n}
 *   profiles/<id>.json
 *   ir/<id>_<rate>.wav
 *   fir/<id>.wav             사용자 FIR
 *   settings.json            앱 설정 (값마다 타입 표시)
 * 복원은 합치기: 같은 프로필(id)은 덮어쓰고, 백업에 없는 프로필은 그대로 둠.
 */
object Backup {
    const val FORMAT = "ddalkkak-eq-backup"
    private const val MAX_ENTRY = 8L * 1024 * 1024
    /** 기기마다 달라서 복원하지 않는 설정 (켜짐 상태 · 배터리 안내 여부 · 업데이트 확인 시각) */
    private val SKIP = setOf("enabled", "askedBattery", "updateCheckedAt")

    fun fileName(): String = "DDALKKAK_EQ_backup_" + java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US)
        .format(java.util.Date()) + ".zip"

    fun write(ctx: Context, out: OutputStream, appVersion: String): Int {
        val files = ctx.filesDir
        val profs = File(files, "profiles").listFiles { f -> f.extension == "json" }.orEmpty()
        val irs = File(files, "ir").listFiles { f -> f.extension == "wav" }.orEmpty()
        val firs = File(files, "fir").listFiles { f -> f.extension == "wav" }.orEmpty()
        ZipOutputStream(out).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("manifest.json", JSONObject().put("format", FORMAT).put("version", 1).put("app_version", appVersion)
                .put("created", java.time.Instant.now().toString()).put("profiles", profs.size).toString(2).toByteArray())
            for (f in profs) put("profiles/${f.name}", f.readBytes())
            for (f in irs) put("ir/${f.name}", f.readBytes())
            for (f in firs) put("fir/${f.name}", f.readBytes())
            put("settings.json", settingsJson(ctx).toString(2).toByteArray())
        }
        return profs.size
    }

    class Content(val profiles: Map<String, ByteArray>, val irs: Map<String, ByteArray>, val firs: Map<String, ByteArray>,
                  val settings: JSONObject?) {
        val profileNames: List<String> get() = profiles.values.mapNotNull {
            runCatching { JSONObject(String(it)).optString("name") }.getOrNull()
        }
    }

    /** zip 읽기 (아직 쓰지 않음). 딸깍 EQ 백업이 아니면 예외 */
    fun read(input: InputStream): Content {
        val profs = LinkedHashMap<String, ByteArray>()
        val irs = LinkedHashMap<String, ByteArray>()
        val firs = LinkedHashMap<String, ByteArray>()
        var settings: JSONObject? = null
        var manifest: JSONObject? = null
        val safe = Regex("""[A-Za-z0-9_.\-]+""")
        ZipInputStream(input).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val bytes = readLimited(z)
                val dir = e.name.substringBeforeLast('/', "")
                val base = e.name.substringAfterLast('/')
                if (!safe.matches(base)) continue                 // 경로 조작 · 이상한 이름은 무시
                when {
                    e.name == "manifest.json" -> manifest = JSONObject(String(bytes))
                    e.name == "settings.json" -> settings = JSONObject(String(bytes))
                    dir == "profiles" && base.endsWith(".json") -> {
                        Profile.fromJson(JSONObject(String(bytes)))      // 읽히는지 확인
                        profs[base] = bytes
                    }
                    dir == "ir" && base.endsWith(".wav") -> irs[base] = bytes
                    dir == "fir" && base.endsWith(".wav") -> firs[base] = bytes
                }
            }
        }
        val m = manifest
        if (m == null || m.optString("format") != FORMAT) throw IllegalArgumentException("딸깍 EQ 백업 파일이 아니에요")
        if (m.optInt("version") > 1) throw IllegalArgumentException("더 새 버전 앱에서 만든 백업이에요. 앱을 업데이트해 주세요")
        return Content(profs, irs, firs, settings)
    }

    /** 파일에 씀. 이후 AppState.reload() 로 화면·엔진에 반영 */
    fun apply(ctx: Context, c: Content, withSettings: Boolean) {
        val pd = File(ctx.filesDir, "profiles").apply { mkdirs() }
        val id = File(ctx.filesDir, "ir").apply { mkdirs() }
        for ((n, b) in c.profiles) File(pd, n).writeBytes(b)
        for ((n, b) in c.irs) File(id, n).writeBytes(b)
        val fd = File(ctx.filesDir, "fir").apply { mkdirs() }
        for ((n, b) in c.firs) File(fd, n).writeBytes(b)
        if (withSettings) c.settings?.let { restoreSettings(ctx, it) }
    }

    private fun readLimited(z: ZipInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var total = 0L
        while (true) {
            val n = z.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY) throw IllegalArgumentException("백업 안의 파일이 너무 커요")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("app", Context.MODE_PRIVATE)

    private fun settingsJson(ctx: Context): JSONObject {
        val o = JSONObject()
        for ((k, v) in prefs(ctx).all) {
            if (k in SKIP || v == null) continue
            val t = when (v) {
                is Boolean -> "b"; is Float -> "f"; is Int -> "i"; is Long -> "l"; is String -> "s"
                is Set<*> -> "set"; else -> continue
            }
            o.put(k, JSONObject().put("t", t).put("v", if (v is Set<*>) JSONArray(v.toList()) else v))
        }
        return o
    }

    private fun restoreSettings(ctx: Context, o: JSONObject) {
        val ed = prefs(ctx).edit()
        for (k in o.keys()) {
            if (k in SKIP) continue
            val e = o.optJSONObject(k) ?: continue
            when (e.optString("t")) {
                "b" -> ed.putBoolean(k, e.getBoolean("v"))
                "f" -> ed.putFloat(k, e.getDouble("v").toFloat())
                "i" -> ed.putInt(k, e.getInt("v"))
                "l" -> ed.putLong(k, e.getLong("v"))
                "s" -> ed.putString(k, e.getString("v"))
                "set" -> e.optJSONArray("v")?.let { a -> ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
            }
        }
        ed.commit()
    }
}
