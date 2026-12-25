package com.ddalkkak.eq.engine

import android.annotation.SuppressLint
import android.app.Instrumentation
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log

/**
 * 직접 캡처 (선택, 안드로이드 13+): 앱이 소리 길을 바꾸는 권한을 직접 쥐고 다른 앱 소리를 받음.
 * - 캡처 동의 창이 없고, 캡처를 막는 앱(스포티파이 등)도 들어옴
 * - 원래 소리는 스피커로 안 나가고 우리에게만 옴 → 음소거가 필요 없음. 대신 앱별 효과가 걸린 '뒤' 소리가 들어와서
 *   받는 동안 그 앱의 EQ 는 통과로 둬야 함 (EqService.reconcile)
 * - 권한은 셸이 PrivInstr 를 한 번 실행하면 생기고, 이 프로세스가 끝나면(재부팅 · 업데이트 · 강제 종료) 사라짐
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi", "MissingPermission")
object PrivAudio {
    const val ROUTING = "android.permission.MODIFY_AUDIO_ROUTING"
    private const val PKG = "android.media.audiopolicy."
    private const val MATCH_USAGE = 1       // AudioMixingRule.RULE_MATCH_ATTRIBUTE_USAGE
    private const val MATCH_UID = 4         // AudioMixingRule.RULE_MATCH_UID
    private const val LOOP_BACK = 2         // AudioMix.ROUTE_FLAG_LOOP_BACK (원래 출력으로는 안 보냄)

    /** 사용자가 기능을 껐음: 권한이 이 프로세스가 끝날 때까지 남아 있어도 더는 안 씀 */
    @Volatile var released = false

    fun granted(ctx: Context) = !released && ctx.checkSelfPermission(ROUTING) == PackageManager.PERMISSION_GRANTED

    /** 이 앱이 소리 길 기능에 닿는지 (안드로이드가 숨은 기능으로 막아 두면 false → 앱을 다시 시작하는 옛 방식으로 권한을 받아야 함) */
    val reachable: Boolean by lazy {
        runCatching {
            val int = Int::class.java; val any = Any::class.java
            val ruleB = Class.forName(PKG + "AudioMixingRule\$Builder"); val mixC = Class.forName(PKG + "AudioMix"); val mixB = Class.forName(PKG + "AudioMix\$Builder")
            val polC = Class.forName(PKG + "AudioPolicy"); val polB = Class.forName(PKG + "AudioPolicy\$Builder"); val am = AudioManager::class.java
            ruleB.getConstructor(); ruleB.getMethod("setTargetMixRole", int); ruleB.getMethod("addMixRule", int, any); ruleB.getMethod("excludeMixRule", int, any)
            mixB.getConstructor(Class.forName(PKG + "AudioMixingRule")); mixB.getMethod("setFormat", AudioFormat::class.java); mixB.getMethod("setRouteFlags", int)
            polB.getConstructor(Context::class.java); polB.getMethod("addMix", mixC); polC.getMethod("createAudioRecordSink", mixC)
            am.getMethod("registerAudioPolicy", polC); am.getMethod("unregisterAudioPolicy", polC)
        }.onFailure { Log.w("PrivAudio", "숨은 기능에 못 닿음: $it") }.isSuccess
    }

    class Route(val record: AudioRecord, private val undo: () -> Unit) {
        /** 길을 되돌림: 다른 앱 소리가 다시 스피커로 바로 나감 */
        fun close() { runCatching { record.stop() }; runCatching { record.release() }; undo() }
    }

    /** 우리와 제외한 앱만 빼고 음악·영상·게임 소리를 우리에게로 돌림 */
    fun open(ctx: Context, fs: Int, excludedUids: Collection<Int>): Route {
        val int = Int::class.java; val any = Any::class.java
        val ruleB = Class.forName(PKG + "AudioMixingRule\$Builder")
        val mixC = Class.forName(PKG + "AudioMix"); val mixB = Class.forName(PKG + "AudioMix\$Builder")
        val polC = Class.forName(PKG + "AudioPolicy"); val polB = Class.forName(PKG + "AudioPolicy\$Builder")
        val rb = ruleB.getConstructor().newInstance()
        ruleB.getMethod("setTargetMixRole", int).invoke(rb, 0)          // MIX_ROLE_PLAYERS
        for (u in intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN))
            ruleB.getMethod("addMixRule", int, any).invoke(rb, MATCH_USAGE, AudioAttributes.Builder().setUsage(u).build())
        for (uid in excludedUids + Process.myUid()) ruleB.getMethod("excludeMixRule", int, any).invoke(rb, MATCH_UID, uid)
        val mb = mixB.getConstructor(Class.forName(PKG + "AudioMixingRule")).newInstance(ruleB.getMethod("build").invoke(rb))
        mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, AudioFormat.Builder().setSampleRate(fs)
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
        mixB.getMethod("setRouteFlags", int).invoke(mb, LOOP_BACK)
        val mix = mixB.getMethod("build").invoke(mb)
        val pb = polB.getConstructor(Context::class.java).newInstance(ctx)
        polB.getMethod("addMix", mixC).invoke(pb, mix)
        val pol = polB.getMethod("build").invoke(pb)
        val am = ctx.getSystemService(AudioManager::class.java)
        val r = AudioManager::class.java.getMethod("registerAudioPolicy", polC).invoke(am, pol) as Int
        check(r == 0) { "소리 길 바꾸기 실패 $r" }
        val undo: () -> Unit = {
            runCatching { AudioManager::class.java.getMethod("unregisterAudioPolicy", polC).invoke(am, pol) }
                .onFailure { Log.e("PrivAudio", "소리 길 되돌리기 실패", it) }
        }
        try {
            val rec = polC.getMethod("createAudioRecordSink", mixC).invoke(pol, mix) as AudioRecord?
            check(rec != null && rec.state == AudioRecord.STATE_INITIALIZED) { "녹음기를 열지 못함" }
            return Route(rec, undo)
        } catch (e: Throwable) { undo(); throw e }
    }
}

/**
 * 직접 캡처 권한 받기. 셸에서 한 번:
 *   adb shell am instrument -w --no-hidden-api-checks com.ddalkkak.eq/.engine.PrivInstr
 * 앱이 스스로 할 때는 --no-restart 를 붙임: 앱이 다시 시작되지 않고, 나중에 앱이 죽어도 시스템이 서비스를 다시 살려 줌
 * (안 붙이면 앱이 죽을 때 안드로이드가 '시험이 끝남'으로 보고 앱을 강제 종료해서 EQ 가 꺼진 채 남음).
 * finish() 를 부르지 않는 동안 유지되고, 명령이 끝나거나 ADB 가 다시 시작돼도 그대로임.
 */
class PrivInstr : Instrumentation() {
    private var reopen = false          // 앱 화면을 보고 있었으면 다시 엶 (이 명령이 앱을 다시 시작시켜서)

    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); reopen = arguments?.getString("open") == "1"; start() }

    override fun onStart() {
        super.onStart()
        var ok = false
        val msg = runCatching {
            check(Build.VERSION.SDK_INT >= 33) { "안드로이드 13 이상에서만 돼요" }
            val ui = connect()
            shell = ui
            ui.adoptShellPermissionIdentity(PrivAudio.ROUTING, "android.permission.CAPTURE_AUDIO_OUTPUT")
            check(PrivAudio.granted(targetContext)) { "권한을 받지 못했어요" }
            ok = true
            "OK"
        }.getOrElse { Log.e("PrivInstr", "실패", it); "실패: ${it.cause ?: it}" }
        Log.i("PrivInstr", "직접 캡처 권한 $msg")
        // 앱이 다시 시작되면서 꺼진 EQ 를 이어서 (권한을 못 받았어도)
        resumeApp()
        DirectStart.finished(targetContext, ok, "다른 자동화 앱과 겹쳤을 수 있어요")
        sendStatus(0, Bundle().apply { putString("stream", "\n$msg\n") })
    }

    private var resumed = false
    private fun resumeApp() {
        if (resumed) return
        resumed = true
        runOnMainSync { AppState.init(targetContext) }
        if (reopen) targetContext.startActivity(android.content.Intent(targetContext, com.ddalkkak.eq.ui.MainActivity::class.java)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 다른 자동화 도구가 쓰는 중이면 거절됨 → 앱부터 이어 두고 20초 동안 다시 시도.
     * 두 플래그를 꼭 같이: DONT_USE 만 주면 폰의 다른 접근성 서비스가 모두 끊기고, 명령이 끝나도 재부팅 전까지 안 돌아옴 (안드로이드 13~16) */
    @SuppressLint("DiscouragedPrivateApi", "BlockedPrivateApi")
    private fun connect(): android.app.UiAutomation {
        for (i in 0 until 20) {
            try { return getUiAutomation(FLAGS) ?: error("연결 안 됨") }
            catch (e: Exception) {
                if (i == 19) throw e
                Log.w("PrivInstr", "다시 시도 $i: $e")
                resumeApp()
                // 실패한 연결이 '연결 중'으로 남아 다음 호출도 실패함 → 비움
                runCatching { Instrumentation::class.java.getDeclaredField("mUiAutomation").apply { isAccessible = true }.set(this, null) }
                Thread.sleep(1000)
            }
        }
        error("연결 안 됨")
    }

    companion object {
        private const val FLAGS = android.app.UiAutomation.FLAG_DONT_USE_ACCESSIBILITY or
            android.app.UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES
        private var shell: android.app.UiAutomation? = null
        /** 권한 놓기. 명령이 이미 끝났으면 못 놓을 수 있음 (그래도 앱은 더 안 쓰고, 프로세스가 끝나면 사라짐) */
        fun drop() { runCatching { shell?.dropShellPermissionIdentity() }; shell = null }
    }
}
