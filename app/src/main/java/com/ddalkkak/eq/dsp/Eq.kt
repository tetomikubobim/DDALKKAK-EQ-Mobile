package com.ddalkkak.eq.dsp

import kotlin.math.ceil
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** 프리앰프 · 꺼짐 비교 음량 (PC docs/mobile/protocol.md §4.2 · §4.3). */
object Eq {
    /** 10Hz ~ 22kHz, 1/48 옥타브 (저음 셸프가 20Hz 아래에서도 계속 올라가서 그 아래까지 봄). */
    val PREAMP_GRID: DoubleArray = run {
        val n = ceil(log2(22000.0 / 10.0) * 48).toInt() + 1
        DoubleArray(n) { 10.0 * 2.0.pow(it / 48.0) }
    }

    fun maxBoostDb(filters: List<Filter>): Double {
        if (filters.none { it.active }) return 0.0
        return max(0.0, Biquad.chainDb(filters, PREAMP_GRID).max())
    }

    /** 클리핑 방지 프리앰프 (0 이하, 0.1dB 단위 내림). */
    fun autoPreamp(filters: List<Filter>): Double {
        val peak = maxBoostDb(filters)
        if (peak <= 0) return 0.0
        return -ceil(peak * 10 - 1e-9) / 10
    }

    /** 프리앰프를 직접 정했을 때 클리핑 여유 (양수면 그만큼 넘음). */
    fun clipOverDb(filters: List<Filter>, preamp: Double): Double = max(0.0, maxBoostDb(filters) + preamp)

    // ----- 꺼짐 비교 음량 맞춤 -----
    private val K_SOS_48K = arrayOf(
        doubleArrayOf(1.53512485958697, -2.69169618940638, 1.19839281085285, -1.69065929318241, 0.73248077421585),
        doubleArrayOf(1.0, -2.0, 1.0, -1.99004745483398, 0.99007225036621),
    )
    val LM_F: DoubleArray = geomspace(20.0, 20000.0, 481)

    /** 음악 평균 스펙트럼 근사 (dB, 핑크 기준): 50Hz~1kHz 평평, 1kHz 위 -3dB/oct, 50Hz 아래 -6dB/oct. */
    fun musicDb(f: Double): Double = -3.0 * log2(max(f / 1000.0, 1.0)) - 6.0 * log2(max(50.0 / f, 1.0))

    fun kWeightDb(f: Double): Double = K_SOS_48K.sumOf { Biquad.coeffsDb(it, f) }

    internal val LM_W: DoubleArray = DoubleArray(LM_F.size) { 10.0.pow((kWeightDb(LM_F[it]) + musicDb(LM_F[it])) / 10) }

    /** EQ(프리앰프·좌우 포함)를 켠 소리가 원음보다 체감상 몇 dB 큰지 (보통 음수). firDb: 사용자 FIR 의 L · R 크기 응답 (LM_F 에서) */
    fun loudnessOffsetDb(filters: List<Filter>, preamp: Double, channels: Pair<ChannelEq, ChannelEq>? = null,
                         firDb: Pair<DoubleArray, DoubleArray>? = null): Double {
        val base = Biquad.chainDb(filters, LM_F)
        val chs: List<DoubleArray?> = if (firDb == null) (channels?.toList() ?: listOf(null)).map { it?.responseDb(LM_F) }
            else listOf(channels?.first to firDb.first, channels?.second to firDb.second).map { (c, x) ->
                val r = c?.responseDb(LM_F)
                DoubleArray(LM_F.size) { x[it] + (r?.get(it) ?: 0.0) }
            }
        val wSum = LM_W.sum()
        var mean = 0.0
        for (extra in chs) {
            var s = 0.0
            for (i in LM_F.indices) s += LM_W[i] * 10.0.pow((base[i] + preamp + (extra?.get(i) ?: 0.0)) / 10)
            mean += s / chs.size
        }
        return 10 * log10(mean / wSum)
    }

    /** 비교 모드 게인 (EQ 쪽, 꺼짐 쪽): 큰 쪽을 낮춰 맞춤 — 부스트 없음. */
    fun compareGains(offsetDb: Double): Pair<Double, Double> = min(0.0, -offsetDb) to min(0.0, offsetDb)
}

internal fun interpLog(x: Double, xs: DoubleArray, ys: DoubleArray): Double {
    // xs 는 ln 값, 오름차순. 범위 밖은 끝 값 (numpy.interp 와 같음)
    val lx = ln(x)
    if (lx <= xs.first()) return ys.first()
    if (lx >= xs.last()) return ys.last()
    var i = 1
    while (xs[i] < lx) i++
    val t = (lx - xs[i - 1]) / (xs[i] - xs[i - 1])
    return ys[i - 1] + t * (ys[i] - ys[i - 1])
}
