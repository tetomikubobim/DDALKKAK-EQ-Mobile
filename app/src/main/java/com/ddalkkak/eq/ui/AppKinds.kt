package com.ddalkkak.eq.ui

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo

/** 재생 앱 목록에서 가려낼 때 쓰는 앱의 종류 */
class AppKinds(ctx: Context, pkgs: Set<String>) {
    /** 음악 · 영상 앱 (스스로 밝힌 분류, 또는 차 · 시계에서 재생 목록을 여는 음악 앱) */
    val media: Set<String>
    /** 홈 화면에서 열 수 있는 앱 (아니면 시스템 부품이거나 지운 앱) */
    val launchable: Set<String>

    init {
        val pm = ctx.packageManager
        val browse = Intent("android.media.browse.MediaBrowserService")
        media = pkgs.filter { p ->
            val cat = runCatching { pm.getApplicationInfo(p, 0).category }.getOrDefault(ApplicationInfo.CATEGORY_UNDEFINED)
            cat == ApplicationInfo.CATEGORY_AUDIO || cat == ApplicationInfo.CATEGORY_VIDEO ||
                runCatching { pm.queryIntentServices(Intent(browse).setPackage(p), 0).isNotEmpty() }.getOrDefault(false)
        }.toSet()
        launchable = pkgs.filter { p -> runCatching { pm.getLaunchIntentForPackage(p) }.getOrNull() != null }.toSet()
    }
}

/**
 * '재생 앱별 EQ' 목록 → (바로 보일 앱, 접어 둘 앱). 최근에 본 것부터.
 * 바로: 음악 · 영상 앱, 한 번에 1분 넘게 소리 낸 앱, 지금 재생 중(active)이거나 제외해 둔 앱. 접음: 알림음처럼 잠깐 소리 낸 앱.
 * 홈 화면에 없는 시스템 부품 · 지운 앱은 제외해 둔 것만 보임.
 */
fun splitApps(seen: Map<String, Long>, excluded: Set<String>, active: Set<String>, long: Set<String>, media: Set<String>,
              launchable: Set<String>): Pair<List<String>, List<String>> =
    (seen.keys + excluded).filter { it in excluded || it in launchable }.sortedByDescending { seen[it] ?: 0 }
        .partition { it in excluded || it in active || it in long || it in media }
