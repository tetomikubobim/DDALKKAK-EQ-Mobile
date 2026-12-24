package com.ddalkkak.eq.model

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType

/**
 * EqualizerAPO / AutoEQ 'ParametricEQ.txt' 형식 읽기.
 *   Preamp: -6.2 dB
 *   Filter 1: ON PK Fc 105 Hz Gain 4.0 dB Q 0.70
 * PK·PEQ / LSC·LS / HSC·HS (Q 없는 LS·HS 는 0.71). 꺼진 필터(OFF)는 끈 채로, 그 밖의 종류는 건너뜀.
 * 'Channel: L' / 'Channel: R' 블록은 채널별 필터 · 채널 게인으로. 그 밖의 채널(C · SUB 등)은 건너뜀 (skippedChannel).
 */
object ApoParser {
    data class Result(val filters: List<Filter>, val preamp: Double?, val skipped: Int, val skippedChannel: Int,
                      val filtersL: List<Filter> = emptyList(), val filtersR: List<Filter> = emptyList(),
                      val gainL: Double = 0.0, val gainR: Double = 0.0)

    private val FILTER = Regex(
        """^\s*Filter\s*\d*\s*:\s*(ON|OFF)\s+(\w+)\s+Fc\s+([\d.]+)\s*Hz(?:\s+Gain\s+([+-]?[\d.]+)\s*dB)?(?:\s+Q\s+([\d.]+))?""",
        RegexOption.IGNORE_CASE)
    private val PREAMP = Regex("""^\s*Preamp\s*:\s*([+-]?[\d.]+)\s*dB""", RegexOption.IGNORE_CASE)
    private val CHANNEL = Regex("""^\s*Channel\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Result {
        val out = ArrayList<Filter>()
        val outL = ArrayList<Filter>(); val outR = ArrayList<Filter>()
        var gL = 0.0; var gR = 0.0
        var preamp: Double? = null
        var skipped = 0
        var skippedCh = 0
        var ch = "all"           // all · L · R · 그 밖 (건너뜀)
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#')
            CHANNEL.find(line)?.let { m ->
                ch = when (m.groupValues[1].trim().lowercase()) {
                    "all", "l r", "1 2" -> "all"
                    "l", "1", "left" -> "L"
                    "r", "2", "right" -> "R"
                    else -> "other"
                }
                return@let
            }
            PREAMP.find(line)?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull() ?: 0.0
                when (ch) { "all" -> preamp = (preamp ?: 0.0) + v; "L" -> gL += v; "R" -> gR += v }
            }
            val m = FILTER.find(line) ?: continue
            if (ch == "other") { skippedCh++; continue }
            val type = when (m.groupValues[2].uppercase()) {
                "PK", "PEQ" -> FilterType.PK
                "LSC", "LS" -> FilterType.LSC
                "HSC", "HS" -> FilterType.HSC
                else -> null
            }
            val gain = m.groupValues[4].toDoubleOrNull()
            if (type == null || gain == null) { skipped++; continue }
            val q = m.groupValues[5].toDoubleOrNull() ?: if (type == FilterType.PK) { skipped++; continue } else 0.71
            val fc = m.groupValues[3].toDoubleOrNull() ?: 0.0
            if (fc !in 10.0..22000.0 || q <= 0) { skipped++; continue }
            val f = Filter(type, fc, gain, q, enabled = m.groupValues[1].equals("ON", true))
            when (ch) { "L" -> outL += f; "R" -> outR += f; else -> out += f }
        }
        return Result(out, preamp, skipped, skippedCh, outL, outR, gL, gR)
    }
}
