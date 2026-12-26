package com.ddalkkak.eq.dsp

import kotlin.math.max

/** 음색 DSP(Vital · 딥 베이스 · 진공관) 때문에 프리앰프를 얼마나 더 내려야 0 dB 를 안 넘는지 (0 이상, PC auto_preamp_db 와 같은 규칙) */
object DspHeadroom {
    /** curves: 채널마다의 EQ 크기 (dB, Eq.PREAMP_GRID 위, 프리앰프 빼고) · preamp: 지금 프리앰프 (저음 컴프레서가 보는 크기) */
    fun db(vital: VitalSettings?, deep: DeepBassSettings?, tube: TubeSettings?, curves: List<DoubleArray>, preamp: Double): Double {
        val parts = listOfNotNull(deep?.let { DeepBass.responseDb(it, Vital.PEAK_GRID) }, tube?.let { Tube.responseDb(it, Vital.PEAK_GRID) })
        val all = if (parts.isEmpty()) curves else curves.map { c -> DoubleArray(c.size) { i -> c[i] + parts.sumOf { it[i] } } }
        val base = max(0.0, curves.maxOf { it.max() })
        if (vital != null) return Vital.headroomDb(vital, all, preamp, base)
        return max(0.0, all.maxOf { it.max() } - base)
    }
}
