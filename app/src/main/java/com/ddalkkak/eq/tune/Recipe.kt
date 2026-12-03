package com.ddalkkak.eq.tune

import com.ddalkkak.eq.dsp.AutoEqSettings
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.Fitting
import com.ddalkkak.eq.dsp.Fr
import com.ddalkkak.eq.model.Profile
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.log2

/** 타겟 (곡선까지 들고 다님 → PC 사용자 타겟도 폰에서 그대로 다시 계산) */
data class TargetInfo(
    val rig: String, val kind: String, val name: String,
    val isDf: Boolean, val isMoa: Boolean, val preset: Pref, val curve: DoubleArray,
) {
    val tiltLocked get() = isMoa
    val defaultTilt get() = if (isDf && !isMoa) Targets.DEFAULT_TILT else 0.0
    fun defaultPref() = if (isMoa) preset else Pref()
    fun bounds() = if (isMoa) Targets.BOUNDS_MOA else if (isDf) Targets.BOUNDS_DF else Targets.BOUNDS_FIXED

    fun toJson(): JSONObject = JSONObject().put("rig", rig).put("kind", kind).put("name", name).put("is_df", isDf)
        .put("is_moa", isMoa).put("preset", preset.toJson()).put("curve", arr(curve))

    override fun equals(other: Any?) = other is TargetInfo && rig == other.rig && kind == other.kind && name == other.name &&
        isDf == other.isDf && isMoa == other.isMoa && preset == other.preset && curve.contentEquals(other.curve)
    override fun hashCode() = name.hashCode() * 31 + rig.hashCode()

    companion object {
        fun of(s: TargetSpec) = TargetInfo(s.rig, s.kind, s.name, s.isDf, s.isMoa, s.preset, s.curve())
        fun fromJson(o: JSONObject) = TargetInfo(o.getString("rig"), o.getString("kind"), o.getString("name"),
            o.optBoolean("is_df"), o.optBoolean("is_moa"), Pref.fromJson(o.optJSONObject("preset")), doubles(o.getJSONArray("curve")))
    }
}

/**
 * 프로필을 만드는 법 (레시피) — PC app/state.py 의 계산 흐름 그대로:
 *   기기 보정 타겟 = 기준 곡선 + 틸트 + 미리 넣은 선호 셸프(MoA 계열 = MoA 평균) + 적용된 점 편집
 *   최종 필터 = 기기 보정(AutoEQ) → 취향 차이(지금 취향 − 미리 넣은 셸프) → 개인화 (취향·개인화 중 같은 필터는 합침)
 * PC 묶음의 recipe 로 오거나 폰에서 새로 만듦. 값 하나 바꾸면 최종 필터를 다시 계산.
 */
data class Recipe(
    val target: TargetInfo,
    val channels: List<DoubleArray>,
    val measPick: Int = -1,
    val measSource: String = "",
    val tilt: Double = target.defaultTilt,
    val points: List<Pair<Double, Double>> = emptyList(),
    val autoeq: AutoEqSettings = AutoEqSettings(),
    val deviceFit: List<Filter>? = null,
    val fitPrefBass: Double = 0.0,
    val pref: Pref = target.defaultPref(),
    val groupResult: String? = null,
    val ear: EarOffsets = EarOffsets(),
    val earUncertain: Set<String> = emptySet(),
    val earNotches: List<Double> = emptyList(),
    val earLog: JSONObject? = null,
    val earOff: Boolean = false,
    val balance: Map<String, Double> = emptyMap(),
    val df: DoubleArray? = null,
) {
    val rig get() = target.rig
    val kind get() = target.kind

    val measurement: DoubleArray get() =
        if (measPick in channels.indices) channels[measPick] else Fr.average(channels)

    val bakedPref: Pref get() = if (target.isMoa) Targets.MOA_AVG else Pref()
    fun prefDelta(p: Pref = pref): Pref = p - bakedPref
    val prefBase: Pref get() = target.defaultPref()
    fun prefRel(): Pref = pref - prefBase
    fun trebleRel(p: Pref = pref) = p.treble - prefBase.treble

    fun deviceTarget(): DoubleArray {
        val t = Targets.tiltCurve(tilt); val b = Fitting.chainDb(bakedPref.filters()); val e = Targets.editOffset(points)
        return DoubleArray(Fr.GRID.size) { target.curve[it] + t[it] + b[it] + e[it] }
    }

    fun personalTarget(p: Pref = pref): DoubleArray {
        val t = Targets.tiltCurve(tilt); val b = Fitting.chainDb(p.filters()); val e = Targets.editOffset(points)
        return DoubleArray(Fr.GRID.size) { target.curve[it] + t[it] + b[it] + e[it] }
    }

    fun earFilters(p: Pref = pref, e: EarOffsets = ear, skip: Set<String> = emptySet()) = e.filters(skip, trebleRel(p))

    /** 최종 필터 (PC all_filters). earOn=false 면 개인화 빼기 (다른 기기 측정을 타겟으로 쓴 경우) */
    fun allFilters(p: Pref = pref, e: EarOffsets? = null, includeDevice: Boolean = true): List<Filter> {
        val dev = if (includeDevice) deviceFit.orEmpty() else emptyList()
        val pf = prefDelta(p).filters()
        val ef = if (e != null || !earOff) (e ?: ear).filters(trebleRel = trebleRel(p)) else emptyList()
        return finalFilters(dev, pf, ef)
    }

    /** AutoEQ 다시 (합계 상한에 취향 차이·개인화를 같이 봄) */
    fun fit(): Pair<Recipe, com.ddalkkak.eq.dsp.FitResult> {
        val other = allFilters(includeDevice = false)
        val extra = if (other.isNotEmpty()) Fitting.chainDb(other) else null
        val baked = bakedPref.filters()
        val base = if (baked.any { abs(it.gain) >= 0.05 }) Fitting.chainDb(baked) else null
        val pf = prefDelta().filters()
        val pr = if (pf.any { abs(it.gain) >= 0.05 }) Fitting.chainDb(pf) else null
        val r = Fitting.fitPeq(measurement, deviceTarget(), autoeq, extra = extra, base = base, pref = pr)
        return copy(deviceFit = r.filters, fitPrefBass = prefDelta().bass).refreshFill() to r
    }

    /** 프로필 필터가 이 레시피의 결과와 같은지 (PC 묶음은 반올림 값이라 조금 다를 수 있음 → 허용 오차) */
    fun matches(fs: List<Filter>): Boolean {
        val a = allFilters().filter { it.active }; val b = fs.filter { it.active }
        return a.size == b.size && a.indices.all { i ->
            a[i].type == b[i].type && abs(a[i].fc - b[i].fc) <= 0.06 && abs(a[i].gain - b[i].gain) <= 0.006 && abs(a[i].q - b[i].q) <= 0.0006
        }
    }

    fun fitNeedsPrefRefit() = deviceFit != null && abs(prefDelta().bass - fitPrefBass) >= 0.05

    fun alignedMeasurement(): DoubleArray = Fr.alignTo(measurement, deviceTarget())

    fun correctedCurve(): DoubleArray {
        val m = alignedMeasurement(); val eq = Fitting.chainDb(allFilters())
        return DoubleArray(m.size) { m[it] + eq[it] }
    }

    fun finalTargetCurve(): DoubleArray {
        val t = personalTarget()
        if (earOff) return t
        val e = Fitting.chainDb(earFilters())
        return DoubleArray(t.size) { t[it] + e[it] }
    }

    // ---------- 개인화 계산 (PC state.field_for 등) ----------
    /** (취향, 개인화) EQ 를 거친 소리의 음장 기준 레벨 (= 5128 응답 − DF). DF 가 없으면 0 */
    fun fieldFor(p: Pref = pref, e: EarOffsets = ear): DoubleArray {
        val d = df ?: return DoubleArray(Fr.GRID.size)
        val c = if (deviceFit != null) {
            val m = alignedMeasurement(); val eq = Fitting.chainDb(allFilters(p, e))
            DoubleArray(m.size) { m[it] + eq[it] }
        } else {
            val t = personalTarget(p); val ef = Fitting.chainDb(earFilters(p, e))
            DoubleArray(t.size) { t[it] + ef[it] }
        }
        return DoubleArray(c.size) { c[it] - d[it] }
    }

    /** 크기 비교 때 깔고 들을 상태: 이 단계만 0 */
    fun bandBase(st: CalStep): EarOffsets = ear.copy(gains = ear.gains - st.key)

    fun bandGain(st: CalStep, x: Double, lo: Double = st.lo, hi: Double = st.hi): Double {
        val g = Loud.filterGainFor(st.kind, st.fc, st.q, st.band, x)
        return (Math.rint(g * 2) / 2).coerceIn(lo, hi)
    }

    fun earWithoutPeaks(): EarOffsets = ear.copy(gains = ear.gains.filterKeys { it !in Calib.HIGH_KEYS && it != "fill" })

    /** 단계 값 적용 → (새 레시피, 실제로 들어간 값). 이웃 단계 차이 제한 */
    fun applyStep(st: CalStep, v: Double): Pair<Recipe, Double> {
        val x = Math.rint(Calib.limitToNeighbors(st.key, v, ear.gains) * 100) / 100
        return copy(ear = ear.copy(gains = ear.gains + (st.key to x))) to x
    }

    /** 'AutoEQ 컷 되돌리기' 후보를 다시 찾음 */
    fun refreshFill(): Recipe {
        val movable = Calib.STEPS.filter { it.movable }
        val moved = movable.mapNotNull { ear.fc[it.key] }
        val pos = movable.map { ear.fc[it.key] ?: it.fc }
        val new = Calib.fillCandidate(moved, pos, deviceFit.orEmpty())
        val old = ear.fill
        if (new == old) return this
        val away = old != null && (new == null || abs(log2(new.first / old.first)) > 0.03)
        var g = ear.gains
        var unc = earUncertain
        if (new == null || away) { g = g - "fill"; unc = unc - "fill" }
        else if ("fill" in g) g = g + ("fill" to g.getValue("fill").coerceIn(0.0, new.third))
        return copy(ear = ear.copy(gains = g, fill = new), earUncertain = unc)
    }

    /** 취향 후보: 프리셋 타겟이면 프리셋 값 사다리, 그 밖이면 타겟 기본값 + (그룹 값 − 평균) */
    fun prefLevels(): Pair<List<Double>, List<Double>> {
        val b = Targets.presetLevels(Targets.MOA_FAMILY.map { it.second.bass })
        val t = Targets.presetLevels(Targets.MOA_FAMILY.map { it.second.treble })
        if (target.isMoa) return b to t
        val base = prefBase
        return b.map { Pref.r2(base.bass + it - Targets.MOA_AVG.bass) } to t.map { Pref.r2(base.treble + it - Targets.MOA_AVG.treble) }
    }

    /** 취향 결과 적용 (PC pref_result / _done_relative) → (새 레시피, 표시 이름, 가까운 프리셋) */
    fun applyPref(bass: Double, treble: Double): Triple<Recipe, String, List<String>> {
        if (!target.isMoa) {
            val db = bass - prefBase.bass; val dt = treble - prefBase.treble
            val near = Targets.MOA_FAMILY.map { (n, p, _) -> Math.hypot(p.bass - Targets.MOA_AVG.bass - db, p.treble - Targets.MOA_AVG.treble - dt) to n }.sortedBy { it.first }
            val refs = near.filter { it.first <= near[0].first + 0.5 }.map { it.second }
            val name = "취향: 저음 %+.1f · 고음 %+.1f (하만 그룹 차이 · %s 기준)".format(db, dt, target.name)
            return Triple(copy(pref = Pref(bass, treble, pref.mid), groupResult = name), name, refs)
        }
        val near = Targets.MOA_FAMILY.map { (n, p, _) -> Math.hypot(p.bass - bass, p.treble - treble) to n }.sortedBy { it.first }
        val (d0, n0) = near[0]
        if (d0 <= 0.5) {
            val (n, p, _) = Targets.MOA_FAMILY.first { it.first == n0 }
            return Triple(copy(target = target.copy(name = n, preset = p), pref = p, tilt = 0.0, groupResult = n), n, listOf(n0))
        }
        val refs = near.filter { it.first <= d0 + 0.5 }.map { it.second }
        val n = "직접 고름 (저음 %+.1f · 고음 %+.1f)".format(bass, treble)
        val avg = Targets.MOA_FAMILY[0]
        return Triple(copy(target = target.copy(name = avg.first, preset = avg.second), pref = Pref(Pref.r2(bass), Pref.r2(treble), 0.0),
            tilt = 0.0, groupResult = n), n, refs)
    }

    val targetLabel: String get() {
        val parts = mutableListOf(target.name)
        if (!target.tiltLocked) parts += "틸트 %+.1f".format(tilt)
        val r = prefRel()
        val adj = listOf("저음" to r.bass, "고음" to r.treble, "이어게인" to r.mid).filter { abs(it.second) >= 0.05 }
            .joinToString(" ") { "%s %+.1f".format(it.first, it.second) }
        if (adj.isNotEmpty()) parts += adj
        if (points.isNotEmpty()) parts += "점 편집 ${points.size}개"
        return parts.joinToString(" · ")
    }

    /** 프로필에 반영 (필터·그래프). 좌우 밸런스·채널 PEQ·FIR 등 프로필 고유 값은 그대로 */
    fun applyTo(p: Profile): Profile {
        val flt = allFilters()
        return p.copy(recipe = this, filters = flt, kind = kind, targetLabel = targetLabel, graphFreq = Fr.GRID,
            measurement = alignedMeasurement(), target = finalTargetCurve())
    }

    // ---------- JSON (PC 묶음 recipe 와 같은 모양 — PC docs/mobile/protocol.md) ----------
    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        put("target", target.toJson())
        put("measurement", JSONObject().put("channels", JSONArray(channels.map { arr(it) })).put("pick", measPick).put("source", measSource))
        put("tilt", tilt)
        put("points", JSONArray(points.map { JSONArray(listOf(it.first, it.second)) }))
        put("autoeq", autoeq.toJson())
        put("device_fit", if (deviceFit == null) JSONObject.NULL else Profile.filtersJson(deviceFit))
        put("fit_pref_bass", fitPrefBass)
        put("pref", pref.toJson())
        put("group_result", groupResult ?: JSONObject.NULL)
        put("ear", ear.toJson().put("uncertain", JSONArray(earUncertain.toList())).put("notches", JSONArray(earNotches))
            .put("log", earLog ?: JSONObject.NULL).put("off", earOff))
        df?.let { put("df", arr(it)) }
    }

    override fun equals(other: Any?): Boolean = this === other || other is Recipe && toJson().toString() == other.toJson().toString()
    override fun hashCode() = target.hashCode() * 31 + pref.hashCode() + ear.hashCode()

    companion object {
        const val MERGE_EPS = 1e-6

        fun fromJson(o: JSONObject): Recipe {
            val t = TargetInfo.fromJson(o.getJSONObject("target"))
            val m = o.getJSONObject("measurement")
            val ch = m.getJSONArray("channels").let { a -> List(a.length()) { doubles(a.getJSONArray(it)) } }
            val e = o.optJSONObject("ear")
            val pts = o.optJSONArray("points")?.let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } } } ?: emptyList()
            return Recipe(
                target = t, channels = ch, measPick = m.optInt("pick", -1), measSource = m.optString("source", ""),
                tilt = o.optDouble("tilt", t.defaultTilt), points = pts,
                autoeq = AutoEqSettings.fromJson(o.optJSONObject("autoeq")),
                deviceFit = if (o.isNull("device_fit")) null else Profile.parseFilters(o.optJSONArray("device_fit")),
                fitPrefBass = o.optDouble("fit_pref_bass", 0.0),
                pref = Pref.fromJson(o.optJSONObject("pref")),
                groupResult = if (o.isNull("group_result")) null else o.optString("group_result"),
                ear = EarOffsets.fromJson(e?.optJSONObject("gains"), e?.optJSONObject("fc")),
                earUncertain = e?.optJSONArray("uncertain")?.let { a -> List(a.length()) { a.getString(it) }.toSet() } ?: emptySet(),
                earNotches = e?.optJSONArray("notches")?.let { doubles(it).toList() } ?: emptyList(),
                earLog = e?.optJSONObject("log"),
                earOff = e?.optBoolean("off", false) ?: false,
                df = o.optJSONArray("df")?.let { doubles(it) },
            ).refreshFill()
        }

        /** PC export.final_filters: 기기 보정 → 취향 → 개인화. 취향·개인화 중 같은 필터(종류·fc·Q)는 게인을 더해 하나로 */
        fun finalFilters(dev: List<Filter>, pref: List<Filter>, ear: List<Filter>): List<Filter> {
            val d = dev.filter { it.enabled && abs(it.gain) >= 0.05 }
            val merged = ArrayList<Filter>()
            for (f in pref + ear) {
                if (!f.enabled) continue
                val i = merged.indexOfFirst { it.type == f.type && abs(it.fc - f.fc) < MERGE_EPS && abs(it.q - f.q) < MERGE_EPS }
                if (i < 0) merged += f else merged[i] = merged[i].copy(gain = Pref.r2(merged[i].gain + f.gain))
            }
            return d + merged.filter { abs(it.gain) >= 0.05 }
        }
    }
}

internal fun arr(x: DoubleArray) = JSONArray(x.map { Math.rint(it * 1e5) / 1e5 })
internal fun doubles(a: JSONArray) = DoubleArray(a.length()) { a.getDouble(it) }
