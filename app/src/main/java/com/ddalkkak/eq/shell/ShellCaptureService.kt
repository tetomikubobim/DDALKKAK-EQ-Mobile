package com.ddalkkak.eq.shell

import android.media.AudioRecord
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import java.io.FileOutputStream
import java.io.IOException
import kotlin.system.exitProcess

/**
 * Shizuku 가 셸 UID 프로세스에 만들어 주는 도우미 (UserService).
 * 녹음만 해서 파이프로 넘기고, 처리·재생은 앱이 함 (셸은 앱 설정·IR 을 못 읽음).
 * 앱이 파이프를 닫거나 죽으면(쓰기 실패) 스스로 정책을 해제함 → 소리가 원래 출력으로 돌아감.
 */
@androidx.annotation.RequiresApi(33)
class ShellCaptureService : IShellCapture.Stub() {
    private val ctx by lazy { ShellAudio.shellContext() }
    private var audio: ShellAudio? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    // 바인더 호출 스레드에선 권한 확인(checkCallingOrSelfPermission)이 '부른 쪽'(우리 앱 UID) 기준이라
    // 셸 권한으로 보이게 호출자 신원을 지우고 실행
    private inline fun <T> asShell(f: () -> T): T {
        val id = Binder.clearCallingIdentity()
        try { return f() } finally { Binder.restoreCallingIdentity(id) }
    }

    @Synchronized
    override fun start(excludeUids: IntArray): ParcelFileDescriptor = asShell { startLocked(excludeUids) }

    private fun startLocked(excludeUids: IntArray): ParcelFileDescriptor {
        stopLocked()
        val sa = ShellAudio(ctx)
        val rec = try { sa.open(excludeUids) } catch (e: Throwable) {
            sa.close(); Log.e(TAG, "시작 실패", e)
            throw IllegalStateException(e.cause?.message ?: e.message ?: e.toString())
        }
        val (rd, wr) = ParcelFileDescriptor.createPipe()
        audio = sa
        running = true
        rec.startRecording()
        thread = Thread({ pump(rec, wr) }, "shell-capture").apply { priority = Thread.MAX_PRIORITY; start() }
        Log.i(TAG, "시작 (제외 uid ${excludeUids.toList()})")
        return rd
    }

    private fun pump(rec: AudioRecord, wr: ParcelFileDescriptor) {
        val frames = 240                                // 5 ms
        val s = ShortArray(frames * 2)
        val b = ByteArray(frames * 4)
        try {
            FileOutputStream(wr.fileDescriptor).use { out ->
                while (running) {
                    val n = rec.read(s, 0, s.size, AudioRecord.READ_BLOCKING)
                    if (n < 0) { Log.w(TAG, "읽기 오류 $n"); break }
                    for (i in 0 until n) { val v = s[i].toInt(); b[2 * i] = v.toByte(); b[2 * i + 1] = (v shr 8).toByte() }
                    out.write(b, 0, n * 2)
                }
            }
        } catch (e: IOException) {
            Log.i(TAG, "앱이 파이프를 닫음: ${e.message}")
        } finally {
            runCatching { wr.close() }
            if (running) synchronized(this) { if (thread === Thread.currentThread()) { thread = null; stopLocked() } }
        }
    }

    @Synchronized override fun stop() = asShell { stopLocked() }

    private fun stopLocked() {
        running = false
        val t = thread; thread = null
        audio?.record?.let { runCatching { it.stop() } }     // 막혀 있는 read 를 풂
        if (t != null && t !== Thread.currentThread()) t.join(1000)
        audio?.close(); audio = null
    }

    override fun destroy() {
        synchronized(this) { stopLocked() }
        Log.i(TAG, "도우미 끝 (pid ${Process.myPid()})")
        exitProcess(0)
    }

    companion object { private const val TAG = "ShellCapture" }
}
