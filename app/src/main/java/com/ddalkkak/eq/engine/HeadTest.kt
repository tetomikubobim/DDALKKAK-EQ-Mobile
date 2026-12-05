package com.ddalkkak.eq.engine

import com.ddalkkak.eq.dsp.Fft
import com.ddalkkak.eq.dsp.SpatialIir
import com.ddalkkak.eq.dsp.SpatialModel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 크로스피드 머리 크기 맞추기 (듣고 고르기). 두 단계, 단계마다 지금 값과 한 칸 옆 값을 번갈아 들려줌:
 *  1) 좌우 분리(그림자, 반대쪽 귀 크기): 가운데 소리(L=R) — "가운데 소리가 더 앞에(머리 밖에) 맺히는 쪽"
 *  2) 너비(반대쪽 귀 지연): 왼쪽만 나는 소리 — "귀에 덜 붙고 왼쪽 앞에서 들리는 쪽"
 * 고른 쪽으로 한 칸씩 더 가 보고, 지금 값이 이기거나 '차이 없음'이면 그 단계 끝 (한 단계 최대 4번).
 * 테스트 소리는 우리 앱이 내서 컨볼루션(Shizuku)에 안 잡힘 → 크로스피드를 여기서 직접 걸어서 만듦.
 */
class HeadTest(startWidth: Int, startShadow: Int) {
    enum class Stage { SHADOW, WIDTH, DONE }
    enum class Pick { A, B, SAME }

    var stage = Stage.SHADOW; private set
    var width = startWidth.coerceIn(STEPS); private set
    var shadow = startShadow.coerceIn(STEPS); private set
    /** 지금 비교하는 다른 값 (A = 지금 값, B = 이것) */
    var cand = 0; private set
    private var dir = +1
    private var moved = false
    private var triedOther = false
    /** 이 단계에서 물어본 횟수 */
    var asked = 0; private set

    init { firstCand() }

    private val cur get() = if (stage == Stage.SHADOW) shadow else width
    private fun setCur(v: Int) { if (stage == Stage.SHADOW) shadow = v else width = v }
    private fun hasCand() = cand in STEPS && cand != cur
    private fun nextCand() { cand = cur + dir }

    /** A = 지금 값 (width, shadow), B = 비교 값 */
    fun pairA(): Pair<Int, Int> = width to shadow
    fun pairB(): Pair<Int, Int> = if (stage == Stage.SHADOW) width to cand else cand to shadow

    fun pick(p: Pick) {
        if (stage == Stage.DONE) return
        asked++
        when (p) {
            Pick.B -> { setCur(cand); moved = true; nextCand() }
            Pick.A -> if (!moved && !triedOther) { triedOther = true; dir = -dir; nextCand() } else { finishStage(); return }
            Pick.SAME -> { finishStage(); return }
        }
        if (asked >= 4) { finishStage(); return }
        if (!hasCand()) {
            // 끝에 닿음: 아직 반대쪽을 안 해 봤고 움직이지 않았으면 반대쪽, 아니면 끝
            if (!moved && !triedOther) { triedOther = true; dir = -dir; nextCand(); if (hasCand()) return }
            finishStage()
        }
    }

    private fun finishStage() {
        stage = if (stage == Stage.SHADOW) Stage.WIDTH else Stage.DONE
        dir = +1; moved = false; triedOther = false; asked = 0
        if (stage != Stage.DONE) firstCand()
    }

    /** 단계 처음: 한 칸 위부터, 끝이면 한 칸 아래부터 */
    private fun firstCand() {
        dir = +1; nextCand()
        if (!hasCand()) { dir = -1; triedOther = true; nextCand() }
    }

    companion object {
        val STEPS = -2..2
        const val FS = 48000
        const val PULSE_S = 0.3; const val PULSE_GAP_S = 0.08; const val PULSES = 3
        const val GAP_S = 0.5; const val TAIL_S = 1.0
        /** 소리 크기 (핑크 노이즈 RMS) */
        const val LEVEL_DBFS = -20.0

        /** 핑크 노이즈 (40Hz~16kHz, RMS 1, 양끝 20ms 램프). 늘 같은 소리 */
        fun pink(dur: Double, seed: Int = 7): FloatArray {
            val n = (FS * dur).toInt()
            var m = 1; while (m < n) m *= 2
            val rnd = Random(seed)
            val re = DoubleArray(m); val im = DoubleArray(m)
            for (k in 1 until m / 2) {
                val f = k.toDouble() * FS / m
                val edge = ((f - 30.0) / 10.0).coerceIn(0.0, 1.0) * ((18000.0 - f) / 2000.0).coerceIn(0.0, 1.0)
                val mag = edge / sqrt(f)
                val ph = rnd.nextDouble() * 2 * PI
                re[k] = mag * cos(ph); im[k] = mag * sin(ph)
                re[m - k] = re[k]; im[m - k] = -im[k]
            }
            Fft(m).transform(re, im, inverse = true)
            val x = DoubleArray(n) { re[it] }
            val r = (FS * 0.02).toInt()
            for (i in 0 until r) { val w = 0.5 - 0.5 * cos(PI * i / (r - 1)); x[i] *= w; x[n - 1 - i] *= w }
            val rms = sqrt(x.sumOf { it * it } / n) + 1e-12
            return FloatArray(n) { (x[it] / rms).toFloat() }
        }

        private fun pulses(): FloatArray {
            val b = pink(PULSE_S); val gap = (FS * PULSE_GAP_S).toInt()
            val g = 10.0.pow(LEVEL_DBFS / 20).toFloat()
            val out = FloatArray(PULSES * b.size + (PULSES - 1) * gap)
            for (p in 0 until PULSES) for (i in b.indices) out[p * (b.size + gap) + i] = b[i] * g
            return out
        }

        /** 한 토막: 가운데(L=R) 또는 왼쪽만 → 크로스피드 (좌우 섞인 배열) */
        private fun render(x: FloatArray, centre: Boolean, m: SpatialModel): FloatArray {
            val tail = FS / 20
            val st = FloatArray(2 * (x.size + tail))
            for (i in x.indices) { st[2 * i] = x[i]; if (centre) st[2 * i + 1] = x[i] }
            val out = FloatArray(st.size)
            SpatialIir(m, FS).process(st, out)
            return out
        }

        /**
         * [A 통통통][쉼][B 통통통][긴 쉼] 스테레오 (반복 재생). 두 번째 값 = B 가 시작하는 시간(초), 길이(초).
         * centre: 단계 1(가운데 소리) / false = 단계 2(왼쪽만)
         */
        fun pair(a: SpatialModel, b: SpatialModel, centre: Boolean): Triple<FloatArray, Double, Double> {
            val p = pulses()
            val ya = render(p, centre, a); val yb = render(p, centre, b)
            val gap = 2 * (FS * GAP_S).toInt(); val tail = 2 * (FS * TAIL_S).toInt()
            val out = FloatArray(ya.size + gap + yb.size + tail)
            ya.copyInto(out); yb.copyInto(out, ya.size + gap)
            val bStart = (ya.size + gap) / 2.0 / FS
            return Triple(out, bStart, out.size / 2.0 / FS)
        }
    }
}
