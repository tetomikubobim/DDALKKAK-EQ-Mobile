package com.ddalkkak.eq.model

import com.ddalkkak.eq.dsp.Balance
import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.ChannelEq
import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.dsp.SpatialModel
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
    /** 가상 스피커 (PC 묶음 spatial, IIR). 컨볼루션 모드에서만 걸림 (좌우를 섞어야 해서) */
    val spatial: SpatialModel? = null,
    val spatialOn: Boolean = false,
    /** 리버브 추가 (크로스피드를 켰을 때만, PC 가 리버브 FIR 을 보냈을 때) */
    val reverbOn: Boolean = false,
    /** 리버브 양 % (폰에서 바꾼 값, null = PC 에서 정한 양). spatial.room 이 있을 때만 */
    val reverbAmount: Double? = null,
) {
    /** 지금 HRTF 크로스피드를 쓰는지 */
    val spatialActive: Boolean get() = spatialOn && spatial != null
    val hasReverb: Boolean get() = spatial?.reverbHeadroomDb != null
    /** 폰에서 리버브 양을 바꿀 수 있는지 (PC 가 100% 방 IR 을 보냈을 때) */
    val hasRoom: Boolean get() = spatial?.roomIr != null
    val roomAmount: Double get() = reverbAmount ?: spatial?.roomIr?.amount ?: 50.0
    val reverbActive: Boolean get() = spatialActive && reverbOn && hasReverb && (!hasRoom || roomAmount > 0.5)
    /** 크로스피드(+리버브)가 더할 수 있는 크기 → 프리앰프를 그만큼 더 내림 */
    val spatialHeadroomDb: Double get() = when {
        reverbActive -> spatial!!.roomIr?.headroomDb(roomAmount) ?: spatial.reverbHeadroomDb!!
        spatialActive -> spatial!!.headroomDb
        else -> 0.0
    }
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

    fun loudnessOffsetDb(): Double = Eq.loudnessOffsetDb(filters, preamp, channels())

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
    }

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
        pcId?.let { put("pcId", it) }; pcCreated?.let { put("pcCreated", it) }
        put("irRates", JSONArray(irRates))
        put("firName", firName); put("firMode", firMode); put("firGainDb", firGainDb); put("firRev", firRev)
        put("filtersL", filtersJson(filtersL)); put("filtersR", filtersJson(filtersR)); put("gainL", gainL); put("gainR", gainR)
        spatial?.let { put("spatial", it.toJson()) }; put("spatialOn", spatialOn); put("reverbOn", reverbOn)
        reverbAmount?.let { put("reverbAmount", it) }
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
            irRates = o.optJSONArray("irRates")?.let { a -> List(a.length()) { a.getInt(it) } } ?: emptyList(),
            firName = o.optString("firName", ""), firMode = o.optString("firMode", "add"),
            firGainDb = o.optDouble("firGainDb", 0.0), firRev = o.optLong("firRev", 0),
            filtersL = parseFilters(o.optJSONArray("filtersL")), filtersR = parseFilters(o.optJSONArray("filtersR")),
            gainL = o.optDouble("gainL", 0.0), gainR = o.optDouble("gainR", 0.0),
            spatial = SpatialModel.parse(o.optJSONObject("spatial")), spatialOn = o.optBoolean("spatialOn", false),
            reverbOn = o.optBoolean("reverbOn", false),
            reverbAmount = if (o.has("reverbAmount")) o.getDouble("reverbAmount") else null,
        )

        /** PC 묶음 → 프로필. id 는 PC id + 이름 (같은 기기를 다시 받으면 덮어씀). */
        fun fromBundle(b: JSONObject, pcId: String): Profile {
            require(b.optString("format") == "ddalkkak-mobile") { "딸깍 EQ 묶음이 아니에요" }
            require(b.optInt("version", 0) == 1) { "지원하지 않는 묶음 버전이에요 (PC 프로그램과 앱 버전을 맞춰 주세요)" }
            val prof = b.getJSONObject("profile")
            val name = prof.optString("name", "프로필")
            val flt = parseFilters(b.getJSONObject("peq").optJSONArray("filters"))
            val bal = b.optJSONObject("balance")
            val bands = bal?.optJSONObject("bands")?.let(::parseMap) ?: emptyMap()
            val g = b.optJSONObject("graph")
            return Profile(
                id = idFor(pcId, name), name = name, kind = prof.optString("kind", "IEM"),
                targetLabel = prof.optString("target", ""), filters = flt, filtersFromPc = flt,
                balance = bands, balancePc = bands,
                pcL = bal?.optJSONObject("L")?.let(::parseChannel), pcR = bal?.optJSONObject("R")?.let(::parseChannel),
                graphFreq = parseDoubles(g?.optJSONArray("freq")), measurement = parseDoubles(g?.optJSONArray("measurement")),
                target = parseDoubles(g?.optJSONArray("target")),
                pcId = pcId, pcCreated = b.optString("created").ifEmpty { null },
                irRates = b.optJSONArray("convolution")?.let { a -> List(a.length()) { a.getJSONObject(it).getInt("rate") } } ?: emptyList(),
                // PC 에서 켜고 보냈으면 켠 채로 (컨볼루션 모드에서 걸림)
                spatial = SpatialModel.parse(b.optJSONObject("spatial")), spatialOn = b.optJSONObject("spatial") != null,
                reverbOn = b.optJSONObject("spatial")?.optBoolean("room", false) == true,
            )
        }

        fun idFor(pcId: String, name: String): String =
            pcId + "_" + name.map { if (it.isLetterOrDigit()) it else '_' }.joinToString("").take(40)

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
        pcCreated == other.pcCreated && filtersFromPc == other.filtersFromPc && irRates == other.irRates &&
        graphFreq.contentEquals(other.graphFreq) && measurement.contentEquals(other.measurement) &&
        target.contentEquals(other.target) && firName == other.firName && firMode == other.firMode &&
        firGainDb == other.firGainDb && firRev == other.firRev && filtersL == other.filtersL &&
        filtersR == other.filtersR && gainL == other.gainL && gainR == other.gainR &&
        spatial == other.spatial && spatialOn == other.spatialOn && reverbOn == other.reverbOn &&
        reverbAmount == other.reverbAmount

    override fun hashCode(): Int = id.hashCode() * 31 + filters.hashCode() * 7 + balance.hashCode()
}
