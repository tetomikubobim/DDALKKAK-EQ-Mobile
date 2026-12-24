package com.ddalkkak.eq.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

/** 디에서 값 (PC 와 같은 범위): 세기 0~100 %, 주파수 3000~12000 Hz */
data class DeEsserSettings(val amount: Int = 50, val freq: Int = 7000) {
    fun clean() = DeEsserSettings(amount.coerceIn(0, 100), freq.coerceIn(3000, 12000))
}

/**
 * 디에서: 고음이 튀는 순간만 그 대역을 줄임 (PC engine/core/DeEsser.h 를 그대로 옮김).
 * 고음 대역과 1kHz 근처의 크기를 견주므로 볼륨을 바꿔도 똑같이 걸림. 좌우를 같은 만큼 줄임. 안 줄일 때는 들어온 값 그대로, 늦어지지 않음.
 * levelDb: 뒤에서 걸릴 프리앰프 (PC 는 프리앰프 뒤에서 재므로, '너무 작아서 안 건드리는 소리'의 기준을 같게)
 */
class DeEsser(s: DeEsserSettings, levelDb: Double = 0.0, fs: Double = 48000.0) : BlockFx {
    private class State(c: DoubleArray) {
        private val b0 = c[0]; private val b1 = c[1]; private val b2 = c[2]; private val a1 = c[3]; private val a2 = c[4]
        private var z1 = 0.0; private var z2 = 0.0
        fun run(v: Double): Double { val y = b0 * v + z1; z1 = b1 * v - a1 * y + z2; z2 = b2 * v - a2 * y; return y }
        fun clean() { if (abs(z1) < 1e-30) z1 = 0.0; if (abs(z2) < 1e-30) z2 = 0.0 }
    }

    private val a = s.amount.coerceIn(0, 100) / 100.0
    private val threshold = -3 - 15 * a          // 목소리 대역보다 이만큼 작을 때부터
    private val most = 16 * a                    // 많아야 이만큼 (dB)
    private val band = Vital.two(false, s.freq.coerceIn(3000, 12000).toDouble(), 0.9, fs).let { c -> Array(2) { State(c) } }
    private val ref = Vital.two(false, 1000.0, 0.45, fs).let { c -> Array(2) { State(c) } }
    private val floor = 2 * 1e-6 * 10.0.pow(-levelDb / 10)
    private fun k(fs: Double, ms: Double) = 1 - exp(-1000.0 / (fs * ms))
    private val bandUp = k(fs, 6.0); private val bandDown = k(fs, 25.0)
    private val refUp = k(fs, 3.0); private val refDown = k(fs, 250.0)
    private val gainUp = k(fs, 50.0); private val gainDown = k(fs, 1.0)
    private var eBand = 0.0
    private var eRef = 0.0
    private var gain = 1.0
    private var want = 1.0
    private var step = 0

    override fun process(x: FloatArray, frames: Int) {
        if (most <= 0) return
        for (i in 0 until frames) {
            val l = x[2 * i].toDouble(); val r = x[2 * i + 1].toDouble()
            val bl = band[0].run(l); val br = band[1].run(r)
            val rl = ref[0].run(l); val rr = ref[1].run(r)
            val b2 = bl * bl + br * br; val r2 = rl * rl + rr * rr
            eBand += (if (b2 > eBand) bandUp else bandDown) * (b2 - eBand)
            eRef += (if (r2 > eRef) refUp else refDown) * (r2 - eRef)
            if (++step >= STEP) {
                step = 0
                want = 1.0
                if (eBand > floor) {
                    val over = 10 * log10(eBand / (eRef + 1e-12)) - threshold
                    val o = if (over <= -KNEE / 2) 0.0 else if (over < KNEE / 2) (over + KNEE / 2) * (over + KNEE / 2) / (2 * KNEE) else over
                    if (o > 0) want = 10.0.pow(-min(most, o * SLOPE) / 20)
                }
            }
            gain += (if (want < gain) gainDown else gainUp) * (want - gain)
            if (want == 1.0 && gain > 1 - 1e-5) gain = 1.0
            if (gain != 1.0) {
                x[2 * i] = (l - (1 - gain) * bl).toFloat()
                x[2 * i + 1] = (r - (1 - gain) * br).toFloat()
            }
        }
        for (c in 0..1) { band[c].clean(); ref[c].clean() }
    }

    private companion object { const val STEP = 8; const val KNEE = 6.0; const val SLOPE = 0.75 }
}

class DeEsserStage(fs: Int, block: Int) : FadeStage(fs, block) {
    /** null 또는 세기 0 = 끔 */
    fun set(s: DeEsserSettings?, levelDb: Double = 0.0) {
        val c = s?.clean()?.takeIf { it.amount > 0 }
        val lv = max(-60.0, round(levelDb))
        change(c?.let { it to lv }) { DeEsser(c!!, lv, fs.toDouble()) }
    }
}
