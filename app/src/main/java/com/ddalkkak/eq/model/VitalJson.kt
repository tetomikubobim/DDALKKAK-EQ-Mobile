package com.ddalkkak.eq.model

import com.ddalkkak.eq.dsp.VitalSettings
import org.json.JSONObject

/** Vital DSP 노브 값 ↔ JSON (이름은 PC app/core/vital.py 와 같게) */
fun VitalSettings.toJson(): JSONObject = JSONObject()
    .put("process", process).put("bass", bass).put("bass_comp", bassComp).put("mid_hi", midHi)
    .put("lc_freq", lcFreq).put("lc_gain", lcGain).put("expander", expander).put("drive", drive)
    .put("harmonics_on", if (harmonicsOn) 1 else 0).put("bass_on", if (bassOn) 1 else 0).put("mid_hi_on", if (midHiOn) 1 else 0)
    .put("lc_on", if (lcOn) 1 else 0).put("expander_on", if (expanderOn) 1 else 0).put("rev", 2)

/** 빠지거나 이상한 값은 처음 값 */
fun vitalFromJson(o: JSONObject): VitalSettings {
    val d = VitalSettings()
    fun on(k: String) = o.optInt(k, 1) != 0
    return VitalSettings(o.optDouble("process", d.process), o.optDouble("bass", d.bass), o.optDouble("bass_comp", d.bassComp),
        o.optDouble("mid_hi", d.midHi), o.optDouble("lc_freq", d.lcFreq), o.optDouble("lc_gain", d.lcGain),
        o.optDouble("expander", d.expander), o.optDouble("drive", d.drive),
        on("harmonics_on"), on("bass_on"), on("mid_hi_on"), on("lc_on"), on("expander_on")).clean()
}
