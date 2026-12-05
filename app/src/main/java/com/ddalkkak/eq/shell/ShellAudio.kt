package com.ddalkkak.eq.shell

import android.annotation.SuppressLint
import android.app.Application
import android.app.Instrumentation
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import android.os.Looper
import android.os.Process

/**
 * 셸 UID(2000) 프로세스에서만 도는 코드 (Shizuku 도우미 · adb 시험용 ShellMain).
 * 셸은 안드로이드 13+ 에서 MODIFY_AUDIO_ROUTING 을 가져서 동적 AudioPolicy 를 등록할 수 있음:
 *  - 재생 앱 기준 믹스(MIX_TYPE_PLAYERS) · MEDIA/GAME/UNKNOWN 용도 · 우리 앱 UID 는 제외
 *  - LOOP_BACK 만 (RENDER 없음) → 소리가 원래 출력으로 안 가고 이 녹음으로만 옴.
 *    캡처 금지 표시(allowAudioPlaybackCapture=false)는 RENDER 루프백 믹스에서만 검사해서 이 방식은 그런 앱도 잡힘
 *  - 원래 출력으로 안 가니 원음 음소거도 필요 없음
 * 숨은(@SystemApi) API 라 전부 리플렉션. 앱 프로세스에선 쓰지 않음 (숨은 API 제한).
 * 참고: AOSP AudioPolicy / AudioMix / AudioMixingRule, 115dkk/EqualizerAPO-XT docs/adr/0002
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi")
@androidx.annotation.RequiresApi(33)
class ShellAudio(private val ctx: Context) : AutoCloseable {
    private val am = ctx.getSystemService(AudioManager::class.java)
    private var policy: Any? = null
    var record: AudioRecord? = null
        private set

    /** 등록하고 녹음기를 만듦 (아직 시작 안 함). excludeUids: 안 가져올 앱 (다시 잡히면 안 되는 우리 출력 포함) */
    fun open(excludeUids: IntArray): AudioRecord {
        check(Process.myUid() == 2000) { "셸 UID(2000)에서만 됨 (지금 ${Process.myUid()})" }
        val ruleB = Class.forName("android.media.audiopolicy.AudioMixingRule\$Builder")
        val ruleCls = Class.forName("android.media.audiopolicy.AudioMixingRule")
        val mixB = Class.forName("android.media.audiopolicy.AudioMix\$Builder")
        val mixCls = Class.forName("android.media.audiopolicy.AudioMix")
        val polB = Class.forName("android.media.audiopolicy.AudioPolicy\$Builder")
        val polCls = Class.forName("android.media.audiopolicy.AudioPolicy")

        val rb = ruleB.getConstructor().newInstance()
        ruleB.getMethod("setTargetMixRole", Int::class.java).invoke(rb, MIX_ROLE_PLAYERS)
        val add = ruleB.getMethod("addMixRule", Int::class.java, Any::class.java)
        for (u in intArrayOf(AudioAttributes.USAGE_MEDIA, AudioAttributes.USAGE_GAME, AudioAttributes.USAGE_UNKNOWN))
            add.invoke(rb, RULE_MATCH_ATTRIBUTE_USAGE, AudioAttributes.Builder().setUsage(u).build())
        val excl = ruleB.getMethod("excludeMixRule", Int::class.java, Any::class.java)
        for (u in excludeUids.distinct()) if (u >= 0) excl.invoke(rb, RULE_MATCH_UID, u)
        val rule = ruleB.getMethod("build").invoke(rb)

        val mb = mixB.getConstructor(ruleCls).newInstance(rule)
        mixB.getMethod("setFormat", AudioFormat::class.java).invoke(mb, FORMAT)
        mixB.getMethod("setRouteFlags", Int::class.java).invoke(mb, ROUTE_FLAG_LOOP_BACK)
        val mix = mixB.getMethod("build").invoke(mb)

        val pb = polB.getConstructor(Context::class.java).newInstance(ctx)
        polB.getMethod("addMix", mixCls).invoke(pb, mix)
        val p = polB.getMethod("build").invoke(pb)
        policy = p      // 등록이 실패해도 close() 에서 해제를 시도하게
        val r = AudioManager::class.java.getMethod("registerAudioPolicy", polCls).invoke(am, p) as Int
        check(r == 0) { "AudioPolicy 등록 실패 ($r)" }
        val rec = polCls.getMethod("createAudioRecordSink", mixCls).invoke(p, mix) as AudioRecord?
            ?: error("녹음기를 못 만듦")
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "녹음기 초기화 실패" }
        record = rec
        return rec
    }

    override fun close() {
        record?.let { runCatching { it.stop() }; runCatching { it.release() } }
        record = null
        val p = policy ?: return
        policy = null
        runCatching {
            AudioManager::class.java.getMethod("unregisterAudioPolicy", p.javaClass).invoke(am, p)
        }.onFailure {
            // 해제를 거부하면 프로세스가 죽어야 시스템이 정책을 지움
            Process.killProcess(Process.myPid())
        }
    }

    companion object {
        const val FS = 48000
        const val SHELL = "com.android.shell"
        private const val MIX_ROLE_PLAYERS = 0           // AudioMixingRule.MIX_ROLE_PLAYERS
        private const val RULE_MATCH_ATTRIBUTE_USAGE = 1
        private const val RULE_MATCH_UID = 4
        private const val ROUTE_FLAG_LOOP_BACK = 2       // RENDER(1) 은 절대 안 씀
        /** r_submix 는 16비트만 */
        val FORMAT: AudioFormat = AudioFormat.Builder().setSampleRate(FS).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()

        /**
         * com.android.shell 로 보이는 컨텍스트. AudioRecord(옛 생성자)가 ActivityThread.currentApplication() 의
         * 패키지로 권한을 확인해서, ActivityThread 의 앱 정보도 셸로 채움 (scrcpy 와 같은 방법).
         */
        fun shellContext(): Context {
            if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
            val atCls = Class.forName("android.app.ActivityThread")
            val at = atCls.getMethod("currentActivityThread").invoke(null) ?: atCls.getMethod("systemMain").invoke(null)
            val system = atCls.getMethod("getSystemContext").invoke(at) as Context
            val base = system.createPackageContext(SHELL, 0)
            val ctx = object : ContextWrapper(base) {
                override fun getPackageName() = SHELL
                override fun getOpPackageName() = SHELL
                override fun getApplicationContext(): Context = this
                override fun createAttributionContext(attributionTag: String?): Context = this
                override fun getDeviceId() = 0
                override fun getAttributionSource(): AttributionSource {
                    val b = AttributionSource.Builder(Process.myUid()).setPackageName(SHELL)
                    if (Build.VERSION.SDK_INT >= 34) b.setPid(Process.myPid())
                    if (Build.VERSION.SDK_INT >= 35) b.setDeviceId(0)
                    return b.build()
                }
            }
            runCatching {
                val bindCls = Class.forName("android.app.ActivityThread\$AppBindData")
                val bind = bindCls.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
                bindCls.getDeclaredField("appInfo").apply { isAccessible = true }
                    .set(bind, ApplicationInfo().apply { packageName = SHELL })
                atCls.getDeclaredField("mBoundApplication").apply { isAccessible = true }.set(at, bind)
            }
            runCatching {
                val app = Instrumentation.newApplication(Application::class.java, ctx)
                atCls.getDeclaredField("mInitialApplication").apply { isAccessible = true }.set(at, app)
            }
            return ctx
        }
    }
}
