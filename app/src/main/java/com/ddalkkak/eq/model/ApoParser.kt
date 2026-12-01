package com.ddalkkak.eq.model

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType

/**
 * EqualizerAPO / AutoEQ 'ParametricEQ.txt' 형식 읽기.
 *   Preamp: -6.2 dB
 *   Filter 1: ON PK Fc 105 Hz Gain 4.0 dB Q 0.70
 * PK·PEQ / LSC·LS / HSC·HS (Q 없는 LS·HS 는 0.71). 꺼진 필터(OFF)는 끈 채로, 그 밖의 종류는 건너뜀.
 * 'Channel: L/R' 블록 안의 필터는 좌우를 따로 못 담아서 건너뜀 (skippedChannel 로 알려 줌).
 */
object ApoParser {
    data class Result(val filters: List<Filter>, val preamp: Double?, val skipped: Int, val skippedChannel: Int)

    private val FILTER = Regex(
        """^\s*Filter\s*\d*\s*:\s*(ON|OFF)\s+(\w+)\s+Fc\s+([\d.]+)\s*Hz(?:\s+Gain\s+(-?[\d.]+)\s*dB)?(?:\s+Q\s+([\d.]+))?""",
        RegexOption.IGNORE_CASE)
    private val PREAMP = Regex("""^\s*Preamp\s*:\s*(-?[\d.]+)\s*dB""", RegexOption.IGNORE_CASE)
    private val CHANNEL = Regex("""^\s*Channel\s*:\s*(.+)$""", RegexOption.IGNORE_CASE)

    fun parse(text: String): Result {
        val out = ArrayList<Filter>()
        var preamp: Double? = null
        var skipped = 0
        var skippedCh = 0
        var allCh = true
        for (raw in text.lineSequence()) {
            val line = raw.substringBefore('#')
            CHANNEL.find(line)?.let { m ->
                val v = m.groupValues[1].trim().lowercase()
                allCh = v == "all" || v == "l r" || v == "1 2"
                return@let
            }
            PREAMP.find(line)?.let { m -> if (allCh) preamp = (preamp ?: 0.0) + m.groupValues[1].toDouble() }
            val m = FILTER.find(line) ?: continue
            if (!allCh) { skippedCh++; continue }
            val type = when (m.groupValues[2].uppercase()) {
                "PK", "PEQ" -> FilterType.PK
                "LSC", "LS" -> FilterType.LSC
                "HSC", "HS" -> FilterType.HSC
                else -> null
            }
            val gain = m.groupValues[4].toDoubleOrNull()
            if (type == null || gain == null) { skipped++; continue }
            val q = m.groupValues[5].toDoubleOrNull() ?: if (type == FilterType.PK) { skipped++; continue } else 0.71
            val fc = m.groupValues[3].toDouble()
            if (fc !in 10.0..22000.0 || q <= 0) { skipped++; continue }
            out += Filter(type, fc, gain, q, enabled = m.groupValues[1].equals("ON", true))
        }
        return Result(out, preamp, skipped, skippedCh)
    }
}
