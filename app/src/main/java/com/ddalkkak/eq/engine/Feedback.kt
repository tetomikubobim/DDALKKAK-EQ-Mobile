package com.ddalkkak.eq.engine

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.ddalkkak.eq.BuildConfig
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 개발자에게 로그 보내기 (PC 프로그램 app/core/feedback.py 와 같은 접수 주소 · 같은 규칙).
 * 보내는 길: 앱 → Google Apps Script → 개발자 지메일. 앱에는 접수 주소만 있음.
 * 사용자가 내용을 보고 '보내기'를 눌렀을 때만 보냄. 폰을 알아보는 번호 · PC 연결 암호 · 기기 이름 · 주소는 넣지 않음.
 */
object Feedback {
    const val SEND_URL = "https://script.google.com/macros/s/AKfycbxuKr1cmJlle5FZ1KXBviju71K2KZCCeTPZDvj21mbrH9_GPMhrQDYK9po0ZJFEti7NXg/exec"
    // 아래 값과 파일 이름 규칙(숫자_이름.txt, 10개까지)은 접수하는 쪽(PC 저장소 tools/feedback/Code.gs)과 같아야 함
    const val MAX_BYTES = 1_000_000
    const val MAX_NOTE = 2000
    const val MAX_CONTACT = 200
    const val PER_DAY = 5
    private const val MAX_LOG = 300_000
    private val HOSTS = setOf("script.google.com", "script.googleusercontent.com")

    class SendError(msg: String) : Exception(msg)

    // ----- 보고서 -----
    class Report(val headline: String, val files: Map<String, String>) {
        fun zip(): ByteArray = ByteArrayOutputStream().also { o ->
            ZipOutputStream(o).use { z -> for ((n, t) in files) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } }
        }.toByteArray()
    }

    /** 우리 기록 가운데 넣어도 되는 것만 (PC 연결 · 열쇠를 다루는 쪽은 뺌) */
    private val TAGS = listOf("EqService", "EqEngine", "ConvEngine", "AppState", "DirectStart", "PrivInstr", "PrivAudio", "Updater", "AndroidRuntime")

    fun keepLine(line: String): Boolean = TAGS.any { Regex("""[VDIWEF]/$it\s*\(""").containsMatchIn(line) } && "캡처 RMS" !in line

    private val MAC = Regex("""(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}""")
    private val IP = Regex("""\b\d{1,3}(?:\.\d{1,3}){3}\b""")

    /** 기기 이름 · 주소를 가림 (블루투스 이름에는 사람 이름이 들어가기도 해서) */
    fun mask(text: String, deviceNames: Collection<String>): String {
        var t = MAC.replace(text, "(주소)"); t = IP.replace(t, "(주소)")
        deviceNames.filter { it.length >= 2 }.distinct().sortedByDescending { it.length }.forEachIndexed { i, n -> t = t.replace(n, "(기기 ${i + 1})") }
        return t
    }

    private fun time(t: Long) = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA).format(Date(t))

    private fun exitReason(r: Int) = when (r) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "앱 오류"
        ApplicationExitInfo.REASON_ANR -> "응답 없음"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "메모리 부족"
        ApplicationExitInfo.REASON_SIGNALED -> "시스템이 강제로 끔"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "사용자 · 시스템 요청"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "자원을 많이 써서"
        16 -> "앱 업데이트"          // REASON_PACKAGE_UPDATED (안드로이드 14+)
        else -> "이유 $r"
    }

    /** 기다리는 함수 (화면 스레드에서 부르지 않기). withSettings: EQ 설정도 (체크했을 때만) */
    fun build(ctx: Context, withSettings: Boolean): Report {
        val names = AppState.deviceMap.value.keys.map { it.substringAfter(':') } + listOfNotNull(AppState.output.value?.key?.substringAfter(':')) - Build.MODEL
        val problems = ArrayList<String>()
        val pm = ctx.getSystemService(PowerManager::class.java)
        val exits = if (Build.VERSION.SDK_INT >= 30) runCatching {
            ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 15)
        }.getOrDefault(emptyList()) else emptyList()

        val on = AppState.enabled.value
        if (on && !AppState.serviceRunning.value) problems += "EQ 서비스 안 돎"
        if (on && AppState.active == null) problems += "프로필 없음"
        if (!AudioInfo.hasDump(ctx)) problems += "DUMP 권한 없음"
        if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) problems += "배터리 최적화 적용 중"
        DirectStart.refresh(ctx)
        val direct = DirectStart.state.value
        if (direct == DirectStart.State.FAILED) problems += "직접 캡처 못 켬"
        if (Build.VERSION.SDK_INT >= 30) {
            val week = System.currentTimeMillis() - 7 * 86_400_000L
            val bad = exits.count { it.timestamp > week && it.reason in listOf(ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
                ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED) }
            if (bad > 0) problems += "7일 안에 저절로 꺼짐 ${bad}번"
        }
        val head = problems.joinToString(" · ")

        val sum = buildString {
            appendLine("딸깍 EQ (안드로이드) ${BuildConfig.VERSION_NAME}")
            appendLine("만든 때: ${time(System.currentTimeMillis())}")
            appendLine("폰: ${Build.MANUFACTURER} ${Build.MODEL} · 안드로이드 ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("점검: ${head.ifEmpty { "문제 없음" }}"); appendLine()
            appendLine("EQ: ${if (on) "켜짐" else "꺼짐"} · 서비스 ${if (AppState.serviceRunning.value) "동작 중" else "안 돎"} · 오디오 처리 ${AppState.processing.value}")
            appendLine("적용 방식: ${AppState.attachMode.value} · 컨볼루션 ${if (AppState.convRunning.value) "동작 중" else "꺼짐"} · 직접 캡처 $direct ${DirectStart.error.value}")
            appendLine("쉬는 중: ${AppState.autoPaused.value} · 자동 전환 ${AppState.autoSwitch.value} · 연결한 기기 ${AppState.deviceMap.value.size}개")
            appendLine("출력: 종류 ${AppState.output.value?.type}")
            appendLine("DSP: 크로스피드 ${AppState.spatialOn.value} · 리버브 ${AppState.reverbOn.value} (${AppState.reverbAmount.value}) · Vital ${AppState.vitalOn.value} · 딥 베이스 ${AppState.deepBassOn.value} (${AppState.deepBass.value.hz} Hz ${AppState.deepBass.value.amount}) · 진공관 ${AppState.tubeOn.value} (${AppState.tube.value.warm}/${AppState.tube.value.clear}) · 디에서 ${AppState.deesserOn.value} · 리미터 ${AppState.limiter.value}")
            appendLine("재생 앱 찾기: ${AppState.detectMethod.value}")
            appendLine("살아 있는 세션: ${AppState.liveSessions.value} · 붙인 세션: ${AppState.attachedSessions.value}")
            appendLine("재생 중: ${AppState.playingApps.value} · 제외: ${AppState.excludedApps.value} · 캡처 안 됨: ${AppState.noCaptureApps.value}")
            appendLine("다른 EQ 앱: ${runCatching { AudioInfo.otherEqApps(ctx).joinToString { it.pkg } }.getOrDefault("-")}")
        }
        val events = buildString {
            appendLine("■ 세션 기록 (최근 것부터)")
            for (e in AppState.sessionLog.value) appendLine("${time(e.time)}  ${e.pkg.ifBlank { "(이름 없음)" }}  #${e.session}  ${e.what} → ${e.result}")
            appendLine(); appendLine("■ 앱이 꺼진 기록 (최근 것부터)")
            if (Build.VERSION.SDK_INT >= 30) for (x in exits)
                appendLine("${time(x.timestamp)}  ${exitReason(x.reason)} (상태 ${x.status}, 중요도 ${x.importance}) ${x.description.orEmpty()}")
        }
        val log = runCatching {
            val p = ProcessBuilder("logcat", "-d", "-v", "time", "-b", "main,crash").redirectErrorStream(true).start()
            p.inputStream.bufferedReader().useLines { ls -> ls.filter(::keepLine).toList() }.joinToString("\n").takeLast(MAX_LOG).also { p.destroy() }
        }.getOrDefault("(읽지 못함)")

        val files = linkedMapOf("1_요약.txt" to sum, "2_기록.txt" to events, "3_로그.txt" to log.ifBlank { "(없음)" })
        if (withSettings) files["4_설정.txt"] = AppState.active?.toJson()?.apply { remove("pcId"); remove("pcName") }?.toString(1) ?: "(프로필 없음)"
        return Report(head, files.mapValues { mask(it.value, names) })
    }

    // ----- 보내기 -----
    private val ERRORS = mapOf(
        "busy" to "오늘은 받을 수 있는 만큼 다 받았어요. 내일 다시 보내거나 파일로 저장해 주세요.",
        "big" to "보고서가 너무 커요. 'EQ 설정도 보내기'를 끄거나 파일로 저장해 주세요.",
        "bad" to "접수하는 쪽에서 내용을 못 읽었어요. 파일로 저장해서 보내 주세요.",
    )

    fun allowed(url: String): Boolean = runCatching { URL(url).let { it.protocol == "https" && it.host in HOSTS && it.userInfo == null } }.getOrDefault(false)

    fun body(r: Report, note: String, contact: String): ByteArray {
        val zip = r.zip()
        if (zip.size > MAX_BYTES) throw SendError(ERRORS.getValue("big"))
        return JSONObject().put("v", 1).put("app", "폰 ${BuildConfig.VERSION_NAME}").put("note", note.trim().take(MAX_NOTE))
            .put("contact", contact.trim().take(MAX_CONTACT)).put("headline", r.headline.take(200))
            .put("zip", java.util.Base64.getEncoder().encodeToString(zip)).toString().toByteArray()
    }

    /** 접수하는 쪽의 답 → 접수 번호. 안 됐으면 SendError(사용자에게 보여 줄 글) */
    fun parseAnswer(raw: String): String {
        val d = runCatching { JSONObject(raw) }.getOrNull()?.takeIf { it.has("ok") }
            ?: throw SendError("접수하는 쪽이 이상한 답을 보냈어요. 파일로 저장해서 보내 주세요.")
        val id = d.optString("id")
        if (!d.optBoolean("ok") || id.isEmpty()) throw SendError(ERRORS[d.optString("error")] ?: ERRORS.getValue("bad"))
        return id.take(40)
    }

    /** 접수 번호를 돌려줌. 기다리는 함수 */
    fun send(ctx: Context, r: Report, note: String, contact: String): String {
        if (sentToday(ctx) >= PER_DAY) throw SendError("하루에 ${PER_DAY}번까지 보낼 수 있어요. 내일 다시 보내거나 파일로 저장해 주세요.")
        val id = parseAnswer(post(body(r, note, contact)))
        prefs(ctx).edit().putString("day", today()).putInt("n", sentToday(ctx) + 1).apply()
        return id
    }

    private fun post(body: ByteArray): String {
        var url = SEND_URL
        try {
            // Apps Script 는 답을 다른 구글 주소에서 줌 — 거기로만 따라감
            for (hop in 0 until 5) {
                if (!allowed(url)) throw SendError("접수 주소가 올바르지 않아요.")
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15000; c.readTimeout = 45000; c.instanceFollowRedirects = false
                    c.setRequestProperty("User-Agent", "DDALKKAK-EQ")
                    if (hop == 0) {
                        c.requestMethod = "POST"; c.doOutput = true
                        c.setRequestProperty("Content-Type", "application/json")
                        c.setFixedLengthStreamingMode(body.size)
                        c.outputStream.use { it.write(body) }
                    }
                    val code = c.responseCode
                    if (code in 300..399) { url = c.getHeaderField("Location") ?: throw SendError("접수 주소가 올바르지 않아요."); continue }
                    if (code != 200) throw SendError("접수하지 못했어요 (오류 $code). 파일로 저장해서 보내 주세요.")
                    return c.inputStream.bufferedReader().use { it.readText().take(100_000) }
                } finally { c.disconnect() }
            }
            throw SendError("접수 주소가 올바르지 않아요.")
        } catch (e: SocketTimeoutException) {
            throw SendError("응답이 없어요. 이미 갔을 수도 있으니 잠시 뒤에 다시 보내 주세요.")
        } catch (e: java.io.IOException) {
            throw SendError("연결하지 못했어요. 인터넷을 확인해 주세요.")
        }
    }

    // 보낸 횟수는 이 폰 안에서만 셈 (백업에도 안 들어감)
    private fun prefs(c: Context) = c.getSharedPreferences("feedback", Context.MODE_PRIVATE)
    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    fun sentToday(c: Context): Int = if (prefs(c).getString("day", "") == today()) prefs(c).getInt("n", 0) else 0

    fun fileName(): String = "DDALKKAK_EQ_log_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".zip"
}
