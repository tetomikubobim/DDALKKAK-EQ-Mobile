package com.ddalkkak.eq.engine

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.ddalkkak.eq.BuildConfig
import com.ddalkkak.eq.shell.IShellCapture
import com.ddalkkak.eq.shell.ShellCaptureService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku

/**
 * Shizuku 연결 (앱 쪽). 셸 권한 도우미(ShellCaptureService)를 띄워서 재생 소리를 받음.
 * 안드로이드 13+ 에서만 (셸의 MODIFY_AUDIO_ROUTING). 재부팅 뒤엔 사용자가 Shizuku 를 다시 켜야 함.
 */
object ShizukuLink {
    enum class Status { UNSUPPORTED, NOT_INSTALLED, NOT_RUNNING, NO_PERMISSION, READY }
    const val PKG = "moe.shizuku.privileged.api"

    private val _status = MutableStateFlow(Status.NOT_RUNNING)
    val status: StateFlow<Status> = _status.asStateFlow()

    private const val REQ = 7341
    private var permWait: CompletableDeferred<Boolean>? = null
    private var started = false
    private var app: Context? = null

    /** 앱 시작 때 한 번: Shizuku 가 켜지고 꺼지는 것을 지켜봄 */
    fun init(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        if (Build.VERSION.SDK_INT < 33) { _status.value = Status.UNSUPPORTED; return }
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { helper = null; refresh() }
        Shizuku.addRequestPermissionResultListener { code, res ->
            if (code == REQ) { refresh(); permWait?.complete(res == PackageManager.PERMISSION_GRANTED) }
        }
        refresh()
    }

    fun refresh() {
        _status.value = when {
            Build.VERSION.SDK_INT < 33 -> Status.UNSUPPORTED
            !runCatching { Shizuku.pingBinder() }.getOrDefault(false) ->
                if (installed()) Status.NOT_RUNNING else Status.NOT_INSTALLED
            Shizuku.isPreV11() -> Status.UNSUPPORTED
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Status.NO_PERMISSION
            else -> Status.READY
        }
    }

    fun installed(): Boolean = app?.let { c ->
        runCatching { c.packageManager.getPackageInfo(PKG, 0); true }.getOrDefault(false)
    } ?: true

    /** Shizuku 권한 요청 (Shizuku 가 켜져 있어야 함). 다시 묻지 않기를 골랐으면 false */
    suspend fun requestPermission(): Boolean {
        refresh()
        if (_status.value == Status.READY) return true
        if (_status.value != Status.NO_PERMISSION) return false
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        val w = CompletableDeferred<Boolean>().also { permWait = it }
        Shizuku.requestPermission(REQ)
        return w.await()
    }

    // ----- 도우미 -----
    @Volatile private var helper: IShellCapture? = null
    private var conn: ServiceConnection? = null
    /** 도우미가 죽으면 (Shizuku 꺼짐 등) — 서비스가 일반 EQ 로 돌아감 */
    @Volatile var onHelperDied: (() -> Unit)? = null

    private fun args(ctx: Context) = Shizuku.UserServiceArgs(ComponentName(ctx.packageName, ShellCaptureService::class.java.name))
        .daemon(false).processNameSuffix("capture").tag("capture").version(BuildConfig.VERSION_CODE).debuggable(BuildConfig.DEBUG)

    /** 도우미를 띄우고 연결 (이미 있으면 그대로) */
    suspend fun helper(ctx: Context): IShellCapture {
        helper?.takeIf { it.asBinder().pingBinder() }?.let { return it }
        refresh()
        check(_status.value == Status.READY) { "Shizuku 가 준비되지 않았어요 (${_status.value})" }
        val got = CompletableDeferred<IShellCapture>()
        val c = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, b: IBinder?) {
                if (b == null || !b.pingBinder()) { got.completeExceptionally(IllegalStateException("도우미 연결 실패")); return }
                val h = IShellCapture.Stub.asInterface(b)
                runCatching { b.linkToDeath({ died(h) }, 0) }
                helper = h
                got.complete(h)
            }
            override fun onServiceDisconnected(name: ComponentName?) { helper?.let { died(it) } }
        }
        conn = c
        Shizuku.bindUserService(args(ctx), c)
        return withTimeout(10_000) { got.await() }
    }

    private fun died(h: IShellCapture) {
        if (helper !== h) return
        helper = null
        Log.w("ShizukuLink", "도우미가 끝남")
        onHelperDied?.invoke()
    }

    /** 도우미 프로세스까지 끝냄 (컨볼루션을 끌 때) */
    fun release(ctx: Context) {
        val h = helper; helper = null
        runCatching { h?.stop() }
        conn?.let { runCatching { Shizuku.unbindUserService(args(ctx), it, true) } }
        conn = null
    }
}
