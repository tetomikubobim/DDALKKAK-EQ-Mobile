package com.ddalkkak.eq.tune

import android.content.Context
import java.io.File

/** 폰 단독 보정에 쓰는 것들: 내장 타겟 목록 · Squiglink 목록 (앱이 켜져 있는 동안 한 번만 읽음) */
object TuneHub {
    @Volatile private var specs: Map<Pair<String, String>, List<TargetSpec>>? = null
    @Volatile private var index: Squig.Index? = null

    /** Squiglink 에서 고른 측정 → 새 프로필 화면으로 넘길 때 */
    /** pick: -1 = L·R 평균, i = i 번째 채널만 */
    data class Measured(val channels: List<DoubleArray>, val source: String, val name: String, val db: Squig.DB? = null, val pick: Int = -1)
    @Volatile var pending: Measured? = null

    @Synchronized
    fun targets(ctx: Context): Map<Pair<String, String>, List<TargetSpec>> {
        specs?.let { return it }
        val am = ctx.assets
        return Targets.scan({ rig, kind -> am.list("targets/$rig/$kind")?.toList() ?: emptyList() },
            { p -> am.open(p).use { it.readBytes().toString(Charsets.UTF_8) } }).also { specs = it }
    }

    fun list(ctx: Context, rig: String, kind: String) = targets(ctx)[rig to kind].orEmpty()

    /** 이 장비·종류의 DF (개인화 크기 예측에 씀) */
    fun df(ctx: Context, rig: String, kind: String): DoubleArray? = list(ctx, rig, kind).firstOrNull { it.isDf && !it.isMoa }?.curve()

    /** 기본 타겟: 이어폰 = 목록 첫째(5128 은 MoA 평균), 헤드폰 = DF. 711·GRAS 는 Harman (PC select_rig) */
    fun defaultTarget(ctx: Context, rig: String, kind: String): TargetSpec? {
        val l = list(ctx, rig, kind)
        val df = l.firstOrNull { it.isDf && !it.isMoa }
        return if (rig == "5128") (if (kind == "HP" && df != null) df else l.firstOrNull()) else l.firstOrNull { !it.isDf } ?: l.firstOrNull()
    }

    @Synchronized
    fun squig(ctx: Context): Squig.Index =
        index ?: Squig.Index(Squig.Cache(File(ctx.cacheDir, "squig"))).also { index = it }

    /** 새 레시피 (측정 + 타겟) */
    fun newRecipe(ctx: Context, m: Measured, spec: TargetSpec): Recipe =
        Recipe(TargetInfo.of(spec), m.channels, measPick = m.pick, measSource = m.source, df = df(ctx, spec.rig, spec.kind))

    /** 타겟만 바꾼 레시피 (PC select_target: 그 타겟 기본 취향·틸트, 선보정 기준이 바뀌면 AutoEQ 다시) */
    fun withTarget(ctx: Context, r: Recipe, spec: TargetSpec): Recipe {
        val t = TargetInfo.of(spec)
        val old = Triple(r.target.curve.contentHashCode(), r.tilt, r.bakedPref)
        val n = r.copy(target = t, pref = t.defaultPref(), tilt = t.defaultTilt, points = emptyList(), groupResult = null,
            df = df(ctx, spec.rig, spec.kind) ?: r.df)
        val same = old == Triple(t.curve.contentHashCode(), n.tilt, n.bakedPref) && r.points.isEmpty()
        return if (same) n else n.copy(deviceFit = null)
    }
}
