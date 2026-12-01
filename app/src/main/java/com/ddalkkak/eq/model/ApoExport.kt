package com.ddalkkak.eq.model

import com.ddalkkak.eq.dsp.Filter
import java.util.Locale

/**
 * 프로필 → EqualizerAPO ParametricEQ txt (PC 프로그램 export.py 와 같은 형식).
 * 좌우 밸런스는 Channel: L / R 블록. 주석은 ASCII 만 (EqualizerAPO 버전에 따라 한글 주석이 깨짐).
 */
object ApoExport {
    private fun num(x: Double, nd: Int = 1): String {
        val s = String.format(Locale.US, "%.${nd}f", x)
        return if (s == "-0.0" || s == "-0.00") "0.0" else s
    }

    private fun fc(f: Filter) = if (f.fc >= 100) String.format(Locale.US, "%.0f", f.fc) else String.format(Locale.US, "%.1f", f.fc)

    private fun line(i: Int, f: Filter) =
        "Filter $i: ${if (f.enabled) "ON" else "OFF"} ${f.type.name} Fc ${fc(f)} Hz Gain ${num(f.gain)} dB Q ${String.format(Locale.US, "%.2f", f.q)}"

    fun text(p: Profile): String {
        val out = ArrayList<String>()
        out += "# DDALKKAK EQ export (Android)"
        val safe = p.name.filter { it.code in 32..126 }.trim()
        if (safe.isNotEmpty()) out += "# $safe"
        out += "Preamp: ${num(p.preamp)} dB"
        val act = p.filters.filter { kotlin.math.abs(it.gain) >= 0.05 }
        var n = 0
        for (f in act) out += line(++n, f)
        val ch = p.channels()
        if (ch != null) {
            out += "# L/R balance"
            for ((name, c) in listOf("L" to ch.first, "R" to ch.second)) {
                if (c.empty) continue
                out += "Channel: $name"
                if (kotlin.math.abs(c.preamp) >= 0.05) out += "Preamp: ${num(c.preamp)} dB"
                for (f in c.filters) out += line(++n, f)
            }
            out += "Channel: all"
        }
        return out.joinToString("\n") + "\n"
    }

    fun fileName(p: Profile): String =
        p.name.replace(Regex("""[\\/:*?"<>|]+"""), "_").trim().ifBlank { "preset" } + " ParametricEQ.txt"
}
