package com.ddalkkak.eq.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.ddalkkak.eq.R
import com.ddalkkak.eq.ui.MainActivity

/**
 * 알림: 켜짐 = 프로필 이름 + '끄기' (포그라운드 서비스 알림), 꺼짐 = '켜기' (일반 알림).
 * 서비스가 멈추면 그 알림은 시스템이 지우므로 꺼짐 알림은 번호를 따로 씀.
 */
object Notifier {
    const val CHANNEL = "eq"
    const val CHANNEL_QUIET = "eq_quiet"      // 상태 표시줄 아이콘 숨김 (중요도 최소)
    const val ID_ON = 1
    const val ID_OFF = 2
    const val ID_DIRECT = 3
    const val ACTION_STOP = "com.ddalkkak.eq.STOP"
    const val ACTION_START = "com.ddalkkak.eq.START"
    const val ACTION_SPATIAL = "com.ddalkkak.eq.SPATIAL"
    /** 자동으로 쉬는 중 → 그래도 지금 프로필 쓰기 */

    private fun channel(ctx: Context): String {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "EQ 상태", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_QUIET, "EQ 상태 (아이콘 숨김)", NotificationManager.IMPORTANCE_MIN))
        return if (AppState.hideIcon.value) CHANNEL_QUIET else CHANNEL
    }

    /** spatial: 크로스피드 버튼 (null = 없음, true = 지금 켜짐 → '크로스피드 끄기') */
    /** paused: 켜져 있지만 출력 기기에 맞는 프로필이 없어서 쉬는 중 (자동 전환) → 쉬는 문구. 그때도 DSP 가 걸려 있으면 'DSP 작동 중' */
    fun build(ctx: Context, on: Boolean, profile: String, spatial: Boolean? = null, paused: Boolean = false): Notification {
        val ch = channel(ctx)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val act = PendingIntent.getService(ctx, if (on) 1 else 2,
            Intent(ctx, EqService::class.java).setAction(if (on) ACTION_STOP else ACTION_START), PendingIntent.FLAG_IMMUTABLE)
        val dsp = paused && AppState.dspActiveNow
        val title = if (dsp) "DSP 작동 중이에요" else if (paused) "딸깍 EQ가 잠깐 쉬는 중이에요" else if (on) "딸깍 EQ가 켜져 있어요!" else "딸깍 EQ가 쉬는 중이에요"
        val text = if (paused) "${AppState.output.value?.name ?: "이 기기"}용 프로필 없음" + (if (dsp) " · EQ 는 안 걸려요" else "")
            else if (on) profile else "쿨쿨… 켜려면 '켜기'"
        val b = Notification.Builder(ctx, ch)
            .setSmallIcon(R.drawable.ic_stat_face)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(on)
            .setShowWhen(false)
            .addAction(Notification.Action.Builder(null, if (on) "끄기" else "켜기", act).build())
        if (on && !paused && spatial != null) {
            val sp = PendingIntent.getService(ctx, 3, Intent(ctx, EqService::class.java).setAction(ACTION_SPATIAL), PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, if (spatial) "크로스피드 끄기" else "크로스피드 켜기", sp).build())
        }
        return b.build()
    }

    /** 직접 캡처 권한을 스스로 다시 켜지 못함 */
    fun directFailed(ctx: Context) {
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        ctx.getSystemService(NotificationManager::class.java).notify(ID_DIRECT, Notification.Builder(ctx, channel(ctx))
            .setSmallIcon(R.drawable.ic_stat_face).setContentTitle("모든 앱 컨볼루션을 다시 켜지 못했어요")
            .setContentText(DirectStart.error.value.ifEmpty { "앱 설정 → '모든 앱 컨볼루션'에서 다시 켜 주세요" })
            .setStyle(Notification.BigTextStyle()).setContentIntent(open).setAutoCancel(true).build())
    }

    /** 꺼짐 알림 보이기 / 지우기 (켜짐 알림은 서비스가 띄움) */
    fun showOff(ctx: Context, show: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (show) nm.notify(ID_OFF, build(ctx, false, "")) else nm.cancel(ID_OFF)
    }
}
