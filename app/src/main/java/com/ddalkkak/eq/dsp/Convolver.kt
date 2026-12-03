package com.ddalkkak.eq.dsp

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.PI

/**
 * 균일 분할 FFT 컨볼루션 (uniformly partitioned overlap-save), 채널마다 따로의 IR.
 * 블록 B 샘플씩 넣고 B 샘플씩 받음 (지연 = B). IR 을 B 조각으로 나눠 미리 FFT(2B) 해 두고,
 * 입력 스펙트럼을 조각 수만큼 기억했다가 곱해서 더함 → 긴 IR 도 블록당 FFT 2번 + 곱셈.
 */
class Convolver(irs: List<FloatArray>, val block: Int = 512) {
    private val chs = irs.size
    private val n = block * 2
    private val fft = Fft(n)
    private val parts = maxOf(1, ceil(irs.maxOf { it.size } / block.toDouble()).toInt())
    // 채널 c, 조각 p 의 IR 스펙트럼 (re, im)
    private val hRe = Array(chs) { Array(parts) { DoubleArray(n) } }
    private val hIm = Array(chs) { Array(parts) { DoubleArray(n) } }
    // 입력 스펙트럼 기록 (원형): xRe[c][slot]
    private val xRe = Array(chs) { Array(parts) { DoubleArray(n) } }
    private val xIm = Array(chs) { Array(parts) { DoubleArray(n) } }
    private var slot = 0
    private val prev = Array(chs) { DoubleArray(block) }       // 앞 블록 입력 (overlap-save)
    private val re = DoubleArray(n)
    private val im = DoubleArray(n)
    private val accRe = DoubleArray(n)
    private val accIm = DoubleArray(n)

    val channels: Int get() = chs
    val latencyFrames: Int get() = block

    init {
        for (c in 0 until chs) for (p in 0 until parts) {
            re.fill(0.0); im.fill(0.0)
            val ir = irs[c]
            for (i in 0 until block) { val k = p * block + i; if (k < ir.size) re[i] = ir[k].toDouble() }
            fft.transform(re, im)
            re.copyInto(hRe[c][p]); im.copyInto(hIm[c][p])
        }
    }

    /** 기억한 입력을 지움 (다시 켤 때 예전 소리의 꼬리가 나오지 않게) */
    fun reset() {
        for (c in 0 until chs) { prev[c].fill(0.0); for (p in 0 until parts) { xRe[c][p].fill(0.0); xIm[c][p].fill(0.0) } }
    }

    /** 인터리브(채널 수 = chs) 블록 하나: input B 프레임 → output B 프레임 */
    fun process(input: FloatArray, output: FloatArray) {
        for (c in 0 until chs) {
            // [앞 블록 | 이번 블록] 을 FFT
            for (i in 0 until block) { re[i] = prev[c][i]; re[block + i] = input[i * chs + c].toDouble() }
            for (i in 0 until block) prev[c][i] = re[block + i]
            im.fill(0.0)
            fft.transform(re, im)
            re.copyInto(xRe[c][slot]); im.copyInto(xIm[c][slot])
            accRe.fill(0.0); accIm.fill(0.0)
            for (p in 0 until parts) {
                val s = (slot - p + parts) % parts
                val ar = xRe[c][s]; val ai = xIm[c][s]; val br = hRe[c][p]; val bi = hIm[c][p]
                for (k in 0 until n) {
                    accRe[k] += ar[k] * br[k] - ai[k] * bi[k]
                    accIm[k] += ar[k] * bi[k] + ai[k] * br[k]
                }
            }
            fft.transform(accRe, accIm, inverse = true)
            for (i in 0 until block) output[i * chs + c] = accRe[block + i].toFloat()
        }
        slot = (slot + 1) % parts
    }

    companion object {
        /**
         * 프로필 → IR (PC export.py impulse_response 와 같은 생각): PEQ + 좌우 + 프리앰프를 그 레이트에서 바로 돌린 최소 위상 IR.
         * 길이는 꼬리가 -100 dB 아래로 내려간 곳까지 (최대 65536), 끝 1/64 는 반 Hann 으로 페이드.
         */
        fun irFor(filters: List<Filter>, preamp: Double, channels: Pair<ChannelEq, ChannelEq>?, fs: Int = 48000,
                  maxLen: Int = 65536): List<FloatArray> {
            val chs = channels?.toList() ?: listOf(null, null)
            val raw = chs.map { ch ->
                val chain = filters.filter { it.active } + (ch?.filters ?: emptyList()).filter { it.active }
                val gain = Math.pow(10.0, (preamp + (ch?.preamp ?: 0.0)) / 20)
                impulse(chain, fs, maxLen).also { h -> for (i in h.indices) h[i] *= gain }
            }
            var len = 1
            for (h in raw) {
                val peak = h.maxOf { abs(it) }
                val last = h.indexOfLast { abs(it) > peak * 1e-5 }       // -100 dB
                len = maxOf(len, last + 1)
            }
            len = minOf(maxLen, ((len + 511) / 512) * 512 * 2)          // 여유 2배, 블록 배수
            val fade = maxOf(16, len / 64)
            return raw.map { h ->
                FloatArray(len) { i ->
                    val w = if (i >= len - fade) 0.5 * (1 + cos(PI * (i - (len - fade)) / fade)) else 1.0
                    (h[i] * w).toFloat()
                }
            }
        }

        /** 바이쿼드 연쇄의 임펄스 응답 (직접형 II 전치) */
        fun impulse(chain: List<Filter>, fs: Int, len: Int): DoubleArray {
            val h = DoubleArray(len); h[0] = 1.0
            for (f in chain) {
                val c = Biquad.coeffs(f, fs.toDouble())
                var z1 = 0.0; var z2 = 0.0
                for (i in 0 until len) {
                    val x = h[i]
                    val y = c[0] * x + z1
                    z1 = c[1] * x - c[3] * y + z2
                    z2 = c[2] * x - c[4] * y
                    h[i] = y
                }
            }
            return h
        }
    }
}
