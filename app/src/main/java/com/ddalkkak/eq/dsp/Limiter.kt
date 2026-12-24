package com.ddalkkak.eq.dsp

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * 미리 보는 리미터 (스테레오 함께, 좌우 섞인 배열 제자리).
 * 컨볼루션 경로 맨 끝: 크로스피드·리버브가 더해서 넘칠 때만 살짝 줄임 → 프리앰프를 미리 내려 두지 않아도 됨.
 *  - 필요한 게인 r = min(1, ceiling / 큰 쪽 샘플 크기)
 *  - lookahead 샘플 동안의 최소값(min) → 같은 길이 이동 평균 → 소리는 lookahead-1 샘플 늦춤
 *    (평균 안 값이 모두 그 샘플의 r 이하라 출력이 ceiling 을 넘지 않고, 게인이 매끈하게 미리 내려감)
 *  - 다시 올라갈 땐 releaseS 시간 상수로 천천히
 *  - 줄일 일이 없으면 게인이 정확히 1 → 늦춘 것 말고는 원래 샘플 그대로
 */
class Limiter(fs: Int = 48000, lookaheadS: Double = 0.002, releaseS: Double = 0.08, val ceiling: Float = CEILING) {
    val lookahead = max(1, (lookaheadS * fs).toInt())
    /** 끄면 줄이지 않고 늦추기만 (소리 위치가 그대로라 재생 중에 켜고 꺼도 끊기지 않음) */
    @Volatile var enabled = true
    /** 소리가 늦어지는 샘플 수 */
    val latency get() = lookahead - 1
    private val n = lookahead
    private val rel = 1.0 - exp(-1.0 / (releaseS * fs))

    // 지연선 (좌우)
    private val dl = FloatArray(n); private val dr = FloatArray(n)
    // 최소값: 단조 덱 (값·위치)
    private val qv = FloatArray(n + 1); private val qi = LongArray(n + 1)
    private var qh = 0; private var qt = 0          // 원형 인덱스, qt = 다음 넣을 곳
    // 이동 평균
    private val win = FloatArray(n)
    private var sum = 0.0
    private var below = 0                            // 창 안 1 미만 개수 (0 이면 평균 = 정확히 1)
    private var t = 0L
    private var g = 1.0                              // double: 1 바로 아래에서 float 로는 올라가지 못함

    /** 지금 게인 (1 = 안 줄임) */
    val gain: Float get() = g.toFloat()

    fun reset() {
        dl.fill(0f); dr.fill(0f); win.fill(1f); sum = n.toDouble(); below = 0; qh = 0; qt = 0; t = 0; g = 1.0
    }

    init { reset() }

    fun process(buf: FloatArray, frames: Int = buf.size / 2) {
        val cap = n + 1
        for (i in 0 until frames) {
            val l = buf[2 * i]; val r = buf[2 * i + 1]
            val pk = max(abs(l), abs(r))
            val need = if (enabled && pk > ceiling) ceiling / pk else 1f
            // 최소값 창 (최근 n 개)
            while (qt != qh && qv[(qt - 1 + cap) % cap] >= need) qt = (qt - 1 + cap) % cap
            qv[qt] = need; qi[qt] = t; qt = (qt + 1) % cap
            while (qi[qh] <= t - n) qh = (qh + 1) % cap
            val m = qv[qh]
            // 이동 평균
            val k = (t % n).toInt()
            val old = win[k]
            if (old < 1f) below--
            if (m < 1f) below++
            sum += m - old
            win[k] = m
            val avg = if (below == 0) { sum = n.toDouble(); 1.0 } else minOf(1.0, sum / n)
            // 내려갈 땐 바로, 올라갈 땐 천천히 (avg 를 넘지 않음)
            g = if (avg <= g) avg else { val v = g + (avg - g) * rel; if (avg - v < 1e-5) avg else v }   // 1e-5 = 0.0001 dB
            // 지연선: n-1 샘플 전 소리를 꺼내고 지금 소리를 넣음
            val j = ((t + 1) % n).toInt()
            val ol = dl[j]; val or = dr[j]
            dl[k] = l; dr[k] = r
            if (g < 1.0) { val gf = g.toFloat(); buf[2 * i] = ol * gf; buf[2 * i + 1] = or * gf }
            else { buf[2 * i] = ol; buf[2 * i + 1] = or }
            t++
        }
    }

    companion object {
        /** -1 dBFS */
        const val CEILING = 0.8912509f
    }
}
