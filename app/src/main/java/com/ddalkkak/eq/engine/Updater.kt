package com.ddalkkak.eq.engine

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * GitHub 릴리스 업데이트 (PC 프로그램 app/core/update.py 와 같은 흐름).
 * 1. 확인: 최신 릴리스(초안·프리릴리스 제외)의 태그(v0.2.0)를 지금 버전과 비교
 * 2. 받기: 릴리스에 붙은 .apk (이 저장소의 releases/download 주소만)
 * 3. 설치: PackageInstaller. 안드로이드 12+ 에서 '자동 업데이트'면 확인 없이 (이 앱이 직접 설치한 적이 있어야 해서 첫 번째는 확인 창)
 * 같은 키로 서명한 APK 만 업데이트로 받아들여짐 (디버그로 깔린 앱은 한 번 지우고 다시 설치해야 함).
 */
object Updater {
    const val REPO = "tetomikubobim/DDALKKAK-EQ-Mobile"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val DL_PREFIX = "https://github.com/$REPO/releases/download/"
    private const val UA = "DDALKKAK-EQ-Android"

    data class Release(val version: String, val apkUrl: String, val size: Long, val notes: String, val page: String)

    /** 화면 표시용 상태 */
    val status = MutableStateFlow("")
    val busy = MutableStateFlow(false)
    /** 찾은 새 버전 (홈 카드). 저장해 둬서 앱을 다시 열어도 보임, '나중에'를 누르면 다음 확인 때까지 숨김 */
    val found = MutableStateFlow<String?>(null)
    private val checking = java.util.concurrent.atomic.AtomicBoolean(false)

    fun setFound(version: String?) { found.value = version; AppState.store.updateFound = version }

    /** 저장해 둔 새 버전: 그새 업데이트했으면 없음 */
    fun stillNew(saved: String?, local: String): String? = saved?.takeIf { it.isNotBlank() && isNewer(it, local) }

    /** 앱을 열 때 (24시간에 한 번): 자동 업데이트면 받아서 설치, 아니면 새 버전이 있는지만 봐서 홈에 알림. 못 보면 조용히 다음에 */
    fun daily(ctx: Context) {
        val cur = com.ddalkkak.eq.BuildConfig.VERSION_NAME
        if (found.value == null) found.value = stillNew(AppState.store.updateFound, cur)
        if (System.currentTimeMillis() - AppState.store.updateCheckedAt < 24 * 3600_000L) return
        if (busy.value || !checking.compareAndSet(false, true)) return
        val auto = AppState.autoUpdate.value
        Thread({
            try {
                if (auto) run(ctx, install = true, silent = true)
                else {
                    val r = latest()
                    AppState.store.updateCheckedAt = System.currentTimeMillis()
                    setFound(stillNew(r?.version, cur))
                }
            } catch (e: Exception) {
                Log.i("Updater", "새 버전 확인 못 함: ${e.message}")
            } finally {
                checking.set(false)
            }
        }, "update").start()
    }

    /** 최신 릴리스 (없으면 null). 네트워크 오류는 예외 */
    fun latest(): Release? {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", UA)
        try {
            if (c.responseCode == 404) return null
            if (c.responseCode != 200) throw java.io.IOException("GitHub 응답 ${c.responseCode}")
            val o = JSONObject(c.inputStream.use { String(it.readBytes()) })
            val assets = o.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val url = a.optString("browser_download_url")
                if (a.optString("name").endsWith(".apk") && url.startsWith(DL_PREFIX)) {
                    return Release(o.optString("tag_name").removePrefix("v"), url, a.optLong("size"),
                        o.optString("body").take(1500), o.optString("html_url"))
                }
            }
            return null
        } finally {
            c.disconnect()
        }
    }

    /** "0.10.1" > "0.9.3" */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.split('.', '-').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    fun download(ctx: Context, r: Release, onProgress: (Int) -> Unit): File {
        require(r.apkUrl.startsWith(DL_PREFIX)) { "이 저장소의 릴리스 파일이 아니에요" }
        val out = File(ctx.cacheDir, "update.apk")
        val c = URL(r.apkUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", UA)
        c.instanceFollowRedirects = true
        try {
            if (c.responseCode != 200) throw java.io.IOException("받기 실패 (${c.responseCode})")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: r.size
            c.inputStream.use { inp ->
                out.outputStream().use { o ->
                    val buf = ByteArray(65536); var got = 0L; var last = -1
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        o.write(buf, 0, n); got += n
                        val pct = if (total > 0) (got * 100 / total).toInt() else -1
                        if (pct != last) { last = pct; onProgress(pct) }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
        return out
    }

    /** 다른 앱 설치 허용(이 앱)이 켜져 있는지 */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 설치 시작. silent: 안드로이드 12+ 에서 확인 없이 (시스템이 허락할 때만, 아니면 확인 창) */
    fun install(ctx: Context, apk: File, silent: Boolean) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31 && silent) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("app.apk", 0, apk.length()).use { out -> apk.inputStream().use { it.copyTo(out) }; s.fsync(out) }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pend = PendingIntent.getBroadcast(ctx, id, Intent(ctx, UpdateReceiver::class.java), flags)
            s.commit(pend.intentSender)
        }
        status.value = "설치하는 중… (끝나면 앱이 다시 시작돼요)"
    }

    /**
     * 확인 → (새 버전이면) 받기 → 설치. 화면 버튼과 자동 업데이트가 같이 씀.
     * install=false 면 확인만. 돌려주는 값: 찾은 새 릴리스 (없으면 null)
     */
    fun run(ctx: Context, install: Boolean, silent: Boolean): Release? {
        busy.value = true
        try {
            status.value = "확인하는 중…"
            val r = latest()
            AppState.store.updateCheckedAt = System.currentTimeMillis()
            val cur = com.ddalkkak.eq.BuildConfig.VERSION_NAME
            setFound(stillNew(r?.version, cur))
            if (r == null) { status.value = "올라온 릴리스가 아직 없어요 (지금 $cur)"; return null }
            if (!isNewer(r.version, cur)) { status.value = "최신 버전이에요 ($cur)"; return null }
            if (!install) { status.value = "새 버전 ${r.version} 이 있어요 (지금 $cur)"; return r }
            if (!canInstall(ctx)) {
                status.value = "새 버전 ${r.version} — '이 출처의 앱 설치 허용'을 켜고 다시 눌러 주세요"
                if (!silent) openInstallPermission(ctx)
                return r
            }
            val apk = download(ctx, r) { p -> status.value = if (p >= 0) "받는 중… $p%" else "받는 중…" }
            install(ctx, apk, silent)
            return r
        } catch (e: Exception) {
            Log.w("Updater", "업데이트 실패", e)
            status.value = "⚠ " + (e.message ?: e.toString())
            return null
        } finally {
            busy.value = false
        }
    }
}

/** PackageInstaller 결과: 확인이 필요하면 확인 창을 띄움 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (val st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                Updater.status.value = "설치 확인 창에서 '업데이트'를 눌러 주세요"
                confirm?.let { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.status.value = "업데이트했어요"
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Updater.status.value = "⚠ " + when (st) {
                    PackageInstaller.STATUS_FAILURE_ABORTED -> "설치를 취소했어요"
                    PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                        "지금 앱과 서명이 달라서 업데이트할 수 없어요. 설정 → 백업 → 앱 삭제 → 새 버전 설치 → 복원 순서로 해 주세요"
                    PackageInstaller.STATUS_FAILURE_STORAGE -> "저장 공간이 부족해요"
                    else -> "설치하지 못했어요 $msg"
                }
            }
        }
    }
}
