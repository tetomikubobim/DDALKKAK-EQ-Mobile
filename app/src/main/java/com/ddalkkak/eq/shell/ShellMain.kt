package com.ddalkkak.eq.shell

import android.media.AudioRecord
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * adb 시험용 (Shizuku 없이 셸에서 바로): 정책을 등록하고 n초 동안 녹음 크기만 찍음. 재생은 안 해서 그동안 음악은 안 들림.
 *   adb push app-debug.apk /data/local/tmp/eq.apk
 *   adb shell CLASSPATH=/data/local/tmp/eq.apk app_process / com.ddalkkak.eq.shell.ShellMain 10
 */
object ShellMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val secs = args.getOrNull(0)?.toIntOrNull() ?: 10
        val excl = args.getOrNull(1)?.toIntOrNull() ?: -1
        val sa = ShellAudio(ShellAudio.shellContext())
        try {
            val rec = sa.open(intArrayOf(excl))
            println("등록 OK · 녹음기 ${rec.sampleRate} Hz ${rec.channelCount}ch · 버퍼 ${rec.bufferSizeInFrames} 프레임")
            rec.startRecording()
            val buf = ShortArray(ShellAudio.FS / 10 * 2)      // 0.1초
            var acc = 0.0; var n = 0; var tick = 0
            val t0 = System.nanoTime()
            while (tick < secs) {
                val r = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                if (r < 0) { println("읽기 오류 $r"); break }
                for (i in 0 until r) { val v = buf[i] / 32768.0; acc += v * v }
                n += r
                if (n >= ShellAudio.FS * 2) {
                    tick++
                    val rms = sqrt(acc / n)
                    println("%2d초  %6.1f dBFS%s".format(tick, if (rms > 0) 20 * log10(rms) else -999.0, if (rms == 0.0) "  (무음)" else ""))
                    acc = 0.0; n = 0
                }
                if ((System.nanoTime() - t0) / 1e9 > secs + 5) { println("시간 초과 (소리가 안 들어옴)"); break }
            }
        } catch (e: Throwable) {
            println("실패: $e"); e.printStackTrace()
        } finally {
            sa.close()
            println("해제")
        }
    }
}
