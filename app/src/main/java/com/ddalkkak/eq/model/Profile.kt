package com.ddalkkak.eq.model

import com.ddalkkak.eq.dsp.Balance
import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.ChannelEq
import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import org.json.JSONArray
import org.json.JSONObject

/**
 * 폰에 저장하는 프로필. PC 묶음(ddalkkak-mobile v1)에서 만들고, 폰에서는 필터 숫자·좌우 밸런스만 고침.
 * 좌우: 필터를 덧붙이지 않고 대역 값(balance)을 고쳐 쓴 뒤 다시 피팅 — PC 값 그대로면 PC 피팅 결과(pcL/pcR)를 씀.
 */
data class Profile(
    val id: String,
    val name: String,
    val kind: String = "IEM",
    val targetLabel: String = "",
    val filters: List<Filter> = emptyList(),
    val autoPreamp: Boolean = true,
    val manualPreamp: Double = 0.0,
    val balance: Map<String, Double> = emptyMap(),
    val balancePc: Map<String, Double> = emptyMap(),
    val pcL: ChannelEq? = null,
    val pcR: ChannelEq? = null,
    val graphFreq: DoubleArray? = null,
    val measurement: DoubleArray? = null,
    val target: DoubleArray? = null,
    val pcId: String? = null,
    val pcCreated: String? = null,
    /** PC 에서의 이름 (폰에서 이름을 바꿔도 그대로). 다시 받을 때 같은 프로필인지 구분. v1.3.0 까지 받은 건 null */
    val pcName: String? = null,
    val filtersFromPc: List<Filter> = emptyList(),
    val irRates: List<Int> = emptyList(),
    /** 사용자 FIR (wav, files/fir/<id>.wav). firName 이 비어 있으면 없음. firRev 는 다시 가져올 때마다 바뀜 (캐시 구분) */
    val firName: String = "",
    /** "add" = PEQ 에 더해서, "replace" = FIR 만 (PEQ 무시) */
    val firMode: String = "add",
    val firGainDb: Double = 0.0,
    val firRev: Long = 0,
    /** 채널별 PEQ (공통 필터 + 좌우 밸런스 위에 더해짐) · 채널 게인 (dB) */
    val filtersL: List<Filter> = emptyList(),
    val filtersR: List<Filter> = emptyList(),
    val gainL: Double = 0.0,
    val gainR: Double = 0.0,
    /** 만드는 법 (측정·타겟·AutoEQ·취향·개인화). 있으면 폰에서 다시 보정·개인화 가능 — 값을 바꾸면 filters 를 다시 계산 */
    val recipe: com.ddalkkak.eq.tune.Recipe? = null,
    /** PC 에서 받은 그대로의 만드는 법 ('PC 값으로' 되돌릴 때) */
    val recipePc: com.ddalkkak.eq.tune.Recipe? = null,
) {
    /** 쉬는 중(지금 출력이 다른 기기)에 컨볼루션을 직접 켰을 때 거는 것: EQ · 좌우 · 프리앰프 없이 DSP 만 */
    fun withoutEq(): Profile = Profile(id = "", name = name)

    val hasChannelEq: Boolean get() = filtersL.isNotEmpty() || filtersR.isNotEmpty() ||
        kotlin.math.abs(gainL) >= 0.05 || kotlin.math.abs(gainR) >= 0.05
    val hasFir: Boolean get() = firName.isNotEmpty()
    val firOnly: Boolean get() = hasFir && firMode == "replace"

    val preamp: Double get() = when {
        !autoPreamp -> manualPreamp
        !hasChannelEq -> Eq.autoPreamp(filters)          // PC 와 같은 계산 (golden)
        else -> { val pk = peakDb(); if (pk <= 0) 0.0 else -kotlin.math.ceil(pk * 10 - 1e-9) / 10 }
    }
    val clipOverDb: Double get() = if (!hasChannelEq) Eq.clipOverDb(filters, preamp) else maxOf(0.0, peakDb() + preamp)

    /** 가장 큰 증폭 (dB): 채널별 필터 · 게인이 있으면 더 큰 채널 기준 */
    private fun peakDb(): Double = maxOf(
        Eq.maxBoostDb(filters + filtersL) + gainL,
        Eq.maxBoostDb(filters + filtersR) + gainR,
    )
    val fromPc: Boolean get() = pcId != null
    val filtersEdited: Boolean get() = fromPc && filters != filtersFromPc
    val balanceEdited: Boolean get() = fromPc && balance != balancePc
    /** PC 묶음에는 없고 폰에서만 더한 것 (다시 받을 때 물어봄) */
    val phoneExtras: List<String> get() = buildList {
        if (filtersL.isNotEmpty() || filtersR.isNotEmpty()) add("L · R 필터")
        if (kotlin.math.abs(gainL) >= 0.05 || kotlin.math.abs(gainR) >= 0.05) add("채널 게인")
        if (hasFir) add("FIR")
        if (!autoPreamp) add("직접 정한 프리앰프")
    }
    private val renamed: Boolean get() = fromPc && (if (pcName != null) name != pcName else idFor(pcId!!, name) != id)

    /** 다시 받은 값에 폰에서 더한 것(phoneExtras) · 바꾼 이름을 옮겨 담음. PC 가 주는 값(필터 · 좌우 · 만드는 법)은 받은 그대로 */
    fun keepExtrasIn(received: Profile): Profile = received.copy(
        name = if (renamed) name else received.name,
        filtersL = filtersL, filtersR = filtersR, gainL = gainL, gainR = gainR,
        firName = firName, firMode = firMode, firGainDb = firGainDb, firRev = firRev,
        autoPreamp = autoPreamp, manualPreamp = manualPreamp,
    )

    /** 좌우 밸런스만 (대역 값 → 피팅, PC 값 그대로면 PC 피팅 결과) */
    fun balanceChannels(): Pair<ChannelEq, ChannelEq>? {
        if (fromPc && !balanceEdited && pcL != null && pcR != null) return if (pcL.empty && pcR.empty) null else pcL to pcR
        return Balance.channels(balance)
    }

    /** 채널마다 더하는 것 전부: 좌우 밸런스 + 채널별 PEQ · 게인 */
    fun channels(): Pair<ChannelEq, ChannelEq>? {
        val bal = balanceChannels()
        if (!hasChannelEq) return bal
        val l = ChannelEq((bal?.first?.preamp ?: 0.0) + gainL, (bal?.first?.filters ?: emptyList()) + filtersL.filter { it.active })
        val r = ChannelEq((bal?.second?.preamp ?: 0.0) + gainR, (bal?.second?.filters ?: emptyList()) + filtersR.filter { it.active })
        return l to r
    }

    /** 채널마다의 EQ 크기 (dB, 프리앰프 빼고) — DSP 를 더할 때 넘칠지 보는 데 씀 */
    fun curvesDb(fir: com.ddalkkak.eq.dsp.FirData?, freqs: DoubleArray): List<DoubleArray> {
        val useFir = fir != null && hasFir
        val base = Biquad.chainDb(if (useFir && firOnly) emptyList() else filters, freqs)
        val ch = channels()
        return (0..1).map { c ->
            val e = (if (c == 0) ch?.first else ch?.second)?.responseDb(freqs)
            val f = if (useFir) fir!!.magDb(c, freqs) else null
            DoubleArray(freqs.size) { base[it] + (e?.get(it) ?: 0.0) + (f?.get(it) ?: 0.0) }
        }
    }

    /** 실제로 걸리는 프리앰프 (FIR 게인 포함) */
    fun appliedPreamp(fir: com.ddalkkak.eq.dsp.FirData?): Double =
        if (fir == null || !hasFir) preamp else (if (firOnly) 0.0 else preamp) + firGainDb

    /** 원음과 비교할 때의 음량 차이. fir: 이 프로필의 FIR (읽힌 것), headroomDb: 크로스피드 때문에 더 내린 프리앰프 */
    fun loudnessOffsetDb(fir: com.ddalkkak.eq.dsp.FirData? = null, headroomDb: Double = 0.0): Double =
        if (fir == null || !hasFir) Eq.loudnessOffsetDb(filters, preamp - headroomDb, channels())
        else Eq.loudnessOffsetDb(if (firOnly) emptyList() else filters, (if (firOnly) 0.0 else preamp) + firGainDb - headroomDb,
            channels(), fir.magDb(0, Eq.LM_F) to fir.magDb(1, Eq.LM_F))

    /** 예상 보정 결과 = 측정치 + EQ (프리앰프 빼고, PC 그래프와 같게). */
    fun resultCurve(): DoubleArray? {
        val f = graphFreq ?: return null
        val m = measurement ?: return null
        val eq = Biquad.chainDb(filters, f)
        return DoubleArray(f.size) { m[it] + eq[it] }
    }

    fun eqCurve(): DoubleArray? = graphFreq?.let { Biquad.chainDb(filters, it) }

    /** PC 로 보낼 프리셋 (ddalkkak-phone-preset v1, PC docs/mobile/protocol.md) */
    fun uploadJson(name: String = this.name): JSONObject = JSONObject().apply {
        put("format", "ddalkkak-phone-preset"); put("version", 1); put("name", name)
        put("source", if (fromPc) JSONObject().put("pc_id", pcId).put("pc_profile", this@Profile.name) else JSONObject.NULL)
        put("preamp", preamp)
        put("filters", filtersJson(filters))
        val ch = channels()
        put("channels", if (ch == null) JSONObject.NULL else JSONObject()
            .put("L", JSONObject().put("preamp", ch.first.preamp).put("filters", filtersJson(ch.first.filters)))
            .put("R", JSONObject().put("preamp", ch.second.preamp).put("filters", filtersJson(ch.second.filters))))
        put("balance", if (balance.isEmpty()) JSONObject.NULL else JSONObject(balance))
        put("sent", java.time.Instant.now().toString())
        // 만드는 법도 → PC 가 PC 프로필로 그대로 (이어서 고칠 수 있게). 필터를 손으로 고쳤으면 안 맞으니 필터만
        recipe?.takeIf { r -> sameFilters(r.allFilters(), filters) }?.let { put("recipe", it.toJson()) }
    }

    private fun sameFilters(a: List<com.ddalkkak.eq.dsp.Filter>, b: List<com.ddalkkak.eq.dsp.Filter>) = a.size == b.size &&
        a.zip(b).all { (x, y) -> x.type == y.type && kotlin.math.abs(x.fc - y.fc) < 0.5 && kotlin.math.abs(x.gain - y.gain) < 0.05 &&
            kotlin.math.abs(x.q - y.q) < 0.01 && x.enabled == y.enabled }

    // ----- JSON (앱 저장용) -----
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("kind", kind); put("target", targetLabel)
        put("filters", filtersJson(filters)); put("filtersFromPc", filtersJson(filtersFromPc))
        put("autoPreamp", autoPreamp); put("manualPreamp", manualPreamp)
        put("balance", JSONObject(balance)); put("balancePc", JSONObject(balancePc))
        pcL?.let { put("pcL", channelJson(it)) }; pcR?.let { put("pcR", channelJson(it)) }
        graphFreq?.let { put("graphFreq", JSONArray(it.toList())) }
        measurement?.let { put("measurement", JSONArray(it.toList())) }
        target?.let { put("targetCurve", JSONArray(it.toList())) }
        pcId?.let { put("pcId", it) }; pcCreated?.let { put("pcCreated", it) }; pcName?.let { put("pcName", it) }
        put("irRates", JSONArray(irRates))
        put("firName", firName); put("firMode", firMode); put("firGainDb", firGainDb); put("firRev", firRev)
        put("filtersL", filtersJson(filtersL)); put("filtersR", filtersJson(filtersR)); put("gainL", gainL); put("gainR", gainR)
        recipe?.let { put("recipe", it.toJson()) }
        recipePc?.let { if (it != recipe) put("recipe_pc", it.toJson()) }
    }

    companion object {
        fun fromJson(o: JSONObject): Profile = Profile(
            id = o.getString("id"), name = o.optString("name", "프로필"), kind = o.optString("kind", "IEM"),
            targetLabel = o.optString("target", ""),
            filters = parseFilters(o.optJSONArray("filters")), filtersFromPc = parseFilters(o.optJSONArray("filtersFromPc")),
            autoPreamp = o.optBoolean("autoPreamp", true), manualPreamp = o.optDouble("manualPreamp", 0.0),
            balance = parseMap(o.optJSONObject("balance")), balancePc = parseMap(o.optJSONObject("balancePc")),
            pcL = o.optJSONObject("pcL")?.let(::parseChannel), pcR = o.optJSONObject("pcR")?.let(::parseChannel),
            graphFreq = parseDoubles(o.optJSONArray("graphFreq")), measurement = parseDoubles(o.optJSONArray("measurement")),
            target = parseDoubles(o.optJSONArray("targetCurve")),
            pcId = o.optString("pcId").ifEmpty { null }, pcCreated = o.optString("pcCreated").ifEmpty { null },
            pcName = o.optString("pcName").ifEmpty { null },
            irRates = o.optJSONArray("irRates")?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList(),
            firName = o.optString("firName", ""), firMode = o.optString("firMode", "add"),
            firGainDb = o.optDouble("firGainDb", 0.0), firRev = o.optLong("firRev", 0),
            filtersL = parseFilters(o.optJSONArray("filtersL")), filtersR = parseFilters(o.optJSONArray("filtersR")),
            gainL = o.optDouble("gainL", 0.0), gainR = o.optDouble("gainR", 0.0),
            recipe = o.optJSONObject("recipe")?.let { runCatching { com.ddalkkak.eq.tune.Recipe.fromJson(it) }.getOrNull() },
            recipePc = o.optJSONObject("recipe_pc")?.let { runCatching { com.ddalkkak.eq.tune.Recipe.fromJson(it) }.getOrNull() }
                ?: if (o.optString("pcId").isNotEmpty()) o.optJSONObject("recipe")?.let { runCatching { com.ddalkkak.eq.tune.Recipe.fromJson(it) }.getOrNull() } else null,
        )

        /**
         * PC 묶음 → 프로필. id 는 PC id + 이름 (같은 프로필을 다시 받으면 덮어씀).
         * existing: 폰에 있는 프로필들. 이름은 다른데 id 만 겹치는 프로필(HD 600 / HD-600, 앞 40자가 같은 이름)을 덮어쓰지 않게 봄
         */
        fun fromBundle(b: JSONObject, pcId: String, existing: List<Profile> = emptyList()): Profile {
            require(b.optString("format") == "ddalkkak-mobile") { "딸깍 EQ 묶음이 아니에요" }
            require(b.optInt("version", 0) == 1) { "지원하지 않는 묶음 버전이에요 (PC 프로그램과 앱 버전을 맞춰 주세요)" }
            val prof = b.getJSONObject("profile")
            val name = prof.optString("name", "프로필")
            val flt = parseFilters(b.getJSONObject("peq").optJSONArray("filters"))
            val bal = b.optJSONObject("balance")
            val bands = bal?.optJSONObject("bands")?.let(::parseMap) ?: emptyMap()
            val g = b.optJSONObject("graph")
            return Profile(
                id = idForReceived(existing, pcId, name), name = name, pcName = name, kind = prof.optString("kind", "IEM"),
                targetLabel = prof.optString("target", ""), filters = flt, filtersFromPc = flt,
                balance = bands, balancePc = bands,
                pcL = bal?.optJSONObject("L")?.let(::parseChannel), pcR = bal?.optJSONObject("R")?.let(::parseChannel),
                graphFreq = parseDoubles(g?.optJSONArray("freq")), measurement = parseDoubles(g?.optJSONArray("measurement")),
                target = parseDoubles(g?.optJSONArray("target")),
                pcId = pcId, pcCreated = b.optString("created").ifEmpty { null },
                irRates = b.optJSONArray("convolution")?.let { a -> List(a.length()) { a.getJSONObject(it).getInt("rate") } } ?: emptyList(),
                // 만드는 법 (PC v1.3.1+). 없으면 예전처럼 필터만 — 폰에서 다시 보정은 안 됨
                recipe = b.optJSONObject("recipe")?.let { runCatching { com.ddalkkak.eq.tune.Recipe.fromJson(it) }.getOrNull() },
            ).let { it.copy(recipePc = it.recipe) }
        }

        fun idFor(pcId: String, name: String): String =
            pcId + "_" + name.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").take(40)

        /** 받은 프로필(PC 이름 name)이 들어갈 id: 전에 받은 같은 프로필 → 그 id, 다른 프로필이 그 id 를 쓰고 있으면 이름 해시를 붙인 새 id */
        fun idForReceived(existing: List<Profile>, pcId: String, name: String): String {
            existing.firstOrNull { it.pcId == pcId && it.pcName == name }?.let { return it.id }
            val base = idFor(pcId, name)
            val holder = existing.firstOrNull { it.id == base } ?: return base
            // pcName 이 없는 예전 프로필: 폰에서 이름을 바꾼 거면(이름으로 만든 id 가 다름) 같은 프로필로 봄
            val same = holder.pcName == null && (holder.name == name || idFor(pcId, holder.name) != base)
            return if (same) base else base + "_" + Integer.toHexString(name.hashCode())
        }

        fun parseFilters(a: JSONArray?): List<Filter> {
            if (a == null) return emptyList()
            return List(a.length()) { i ->
                val o = a.getJSONObject(i)
                Filter(FilterType.valueOf(o.getString("type")), o.getDouble("fc"), o.getDouble("gain"), o.getDouble("q"),
                    o.optBoolean("enabled", true))
            }
        }

        fun filtersJson(fs: List<Filter>) = JSONArray(fs.map {
            JSONObject().put("type", it.type.name).put("fc", it.fc).put("gain", it.gain).put("q", it.q).put("enabled", it.enabled)
        })

        private fun parseChannel(o: JSONObject) = ChannelEq(o.optDouble("preamp", 0.0), parseFilters(o.optJSONArray("filters")))
        private fun channelJson(c: ChannelEq) = JSONObject().put("preamp", c.preamp).put("filters", filtersJson(c.filters))

        private fun parseMap(o: JSONObject?): Map<String, Double> {
            if (o == null) return emptyMap()
            return o.keys().asSequence().associateWith { o.getDouble(it) }
        }

        private fun parseDoubles(a: JSONArray?): DoubleArray? {
            if (a == null) return null
            return DoubleArray(a.length()) { a.getDouble(it) }
        }
    }

    // DoubleArray 는 data class 기본 equals 가 내용을 안 봐서 직접
    override fun equals(other: Any?): Boolean = other is Profile && id == other.id && name == other.name &&
        kind == other.kind && targetLabel == other.targetLabel && filters == other.filters &&
        autoPreamp == other.autoPreamp && manualPreamp == other.manualPreamp && balance == other.balance &&
        balancePc == other.balancePc && pcL == other.pcL && pcR == other.pcR && pcId == other.pcId &&
        pcCreated == other.pcCreated && pcName == other.pcName && filtersFromPc == other.filtersFromPc && irRates == other.irRates &&
        graphFreq.contentEquals(other.graphFreq) && measurement.contentEquals(other.measurement) &&
        target.contentEquals(other.target) && firName == other.firName && firMode == other.firMode &&
        firGainDb == other.firGainDb && firRev == other.firRev && filtersL == other.filtersL &&
        filtersR == other.filtersR && gainL == other.gainL && gainR == other.gainR && recipe == other.recipe && recipePc == other.recipePc

    override fun hashCode(): Int = id.hashCode() * 31 + filters.hashCode() * 7 + balance.hashCode()
}
