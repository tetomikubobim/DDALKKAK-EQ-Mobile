package com.ddalkkak.eq.dsp

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 사용자 FIR 필터 (IR wav).
 * - 컨볼루션 모드: IR 그대로 (PEQ IR 과 이어 붙이거나 FIR 만)
 * - 일반 EQ 모드(DynamicsProcessing): 크기 응답만 대역 게인으로 (위상은 반영 안 됨)
 * 저장은 48 kHz 32bit float wav (1~2 채널, 최대 MAX_TAPS).
 */
class FirData(val channels: List<FloatArray>) {
    val taps: Int get() = channels.maxOf { it.size }
    val stereo: Boolean get() = channels.size > 1
    fun ch(i: Int): FloatArray = channels[min(i, channels.size - 1)]

    private val p = Fir.pow2(max(16384, taps * 2))
    /** 채널마다 크기 응답 (dB), 칸 간격 FS/p */
    private val mags: List<DoubleArray> = channels.map { h ->
        val re = DoubleArray(p); val im = DoubleArray(p)
        for (i in h.indices) re[i] = h[i].toDouble()
        Fft(p).transform(re, im)
        DoubleArray(p / 2 + 1) { 20 * log10(hypot(re[it], im[it]) + 1e-12) }
    }

    /** 채널 ch 의 크기 응답 (dB) at freqs */
    fun magDb(ch: Int, freqs: DoubleArray): DoubleArray {
        val m = mags[min(ch, mags.size - 1)]
        val df = Fir.FS.toDouble() / p
        return DoubleArray(freqs.size) { i ->
            val x = (freqs[i] / df).coerceIn(0.0, (m.size - 1).toDouble())
            val k = floor(x).toInt().coerceAtMost(m.size - 2)
            val t = x - k
            m[k] * (1 - t) + m[k + 1] * t
        }
    }

    /** 가장 큰 증폭 (dB, 20Hz~20kHz) — 자동 게인용 */
    fun peakDb(): Double {
        val f = geomspace(20.0, 20000.0, 400)
        return channels.indices.maxOf { c -> magDb(c, f).max() }
    }

    /** 첫 피크까지 지연 (ms). 선형 위상 FIR 이면 탭 수의 절반쯤 */
    fun latencyMs(): Double {
        val h = channels[0]
        var best = 0; var bv = 0f
        for (i in h.indices) if (abs(h[i]) > bv) { bv = abs(h[i]); best = i }
        return best * 1000.0 / Fir.FS
    }
}

object Fir {
    const val FS = 48000
    const val MAX_TAPS = 65536

    fun pow2(n: Int): Int { var p = 1; while (p < n) p = p shl 1; return p }

    class Parsed(val data: FirData, val srcRate: Int, val srcTaps: Int, val truncated: Boolean)

    /** wav 바이트 → 48 kHz FIR. PCM 16/24/32bit · float 32/64bit, 채널 1~2 (더 많으면 앞 2개) */
    fun parse(bytes: ByteArray): Parsed {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
        require(bytes.size > 44 && tag(0) == "RIFF" && tag(8) == "WAVE") { "wav 파일이 아니에요" }
        var pos = 12
        var fmt = -1; var chans = 0; var rate = 0; var bits = 0
        var dataAt = -1; var dataLen = 0
        while (pos + 8 <= bytes.size) {
            val id = tag(pos); val len = b.getInt(pos + 4)
            val body = pos + 8
            if (id == "fmt ") {
                fmt = b.getShort(body).toInt() and 0xffff
                chans = b.getShort(body + 2).toInt()
                rate = b.getInt(body + 4)
                bits = b.getShort(body + 14).toInt()
                if (fmt == 0xFFFE && len >= 26) fmt = b.getShort(body + 24).toInt() and 0xffff   // extensible → 하위 형식
            } else if (id == "data") {
                dataAt = body; dataLen = min(len.toLong() and 0xffffffffL, (bytes.size - body).toLong()).toInt()
                break
            }
            pos = body + len + (len and 1)
        }
        require(fmt == 1 || fmt == 3) { "지원하지 않는 wav 형식이에요 (PCM · float 만)" }
        require(chans in 1..8 && rate in 8000..768000 && dataAt > 0) { "wav 정보를 읽지 못했어요" }
        val bps = bits / 8
        require((fmt == 1 && bps in 2..4) || (fmt == 3 && bps in 4..8 step 4)) { "지원하지 않는 비트 수예요 ($bits bit)" }
        val frames = dataLen / (bps * chans)
        require(frames > 0) { "빈 wav 예요" }
        val use = min(chans, 2)
        val raw = List(use) { DoubleArray(frames) }
        for (i in 0 until frames) for (c in 0 until use) {
            val at = dataAt + (i * chans + c) * bps
            raw[c][i] = when {
                fmt == 3 && bps == 4 -> b.getFloat(at).toDouble()
                fmt == 3 -> b.getDouble(at)
                bps == 2 -> b.getShort(at) / 32768.0
                bps == 3 -> ((bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or (bytes[at + 2].toInt() shl 16)) / 8388608.0
                else -> b.getInt(at) / 2147483648.0
            }
        }
        // 두 채널이 같으면 모노로
        val chs = if (use == 2 && raw[0].contentEquals(raw[1])) listOf(raw[0]) else raw
        val rs = chs.map { if (rate == FS) it else resample(it, rate, FS) }
        // 끝의 0 은 잘라 냄 (-140 dB 아래)
        val peak = rs.maxOf { h -> h.maxOf { abs(it) } }
        require(peak > 0) { "소리가 없는 wav 예요" }
        val last = rs.maxOf { h -> h.indexOfLast { abs(it) > peak * 1e-7 } } + 1
        val n = min(last, MAX_TAPS)
        val fade = if (last > MAX_TAPS) max(16, n / 64) else 0
        val out = rs.map { h ->
            FloatArray(n) { i ->
                val w = if (fade > 0 && i >= n - fade) 0.5 * (1 + cos(PI * (i - (n - fade)) / fade)) else 1.0
                (h[i] * w).toFloat()
            }
        }
        return Parsed(FirData(out), rate, frames, last > MAX_TAPS)
    }

    /**
     * 창 씌운 sinc 보간 (Blackman, 32 영점) — IR 레이트 맞추기용.
     * 최소 위상 IR 은 0 번 샘플부터 커서, sinc 의 앞쪽 꼬리가 잘리지 않게 출력 앞에 그만큼(약 0.7ms) 여유를 둠.
     */
    fun resample(x: DoubleArray, from: Int, to: Int): DoubleArray {
        val r = to.toDouble() / from
        val c = min(1.0, r)                       // 내릴 땐 앨리어싱 막게 대역 제한
        val half = 32 / c
        val pad = ceil(half * r).toInt()
        val n = ceil(x.size * r).toInt() + 2 * pad
        return DoubleArray(n) { o ->
            val t = (o - pad) / r
            val k0 = max(0, ceil(t - half).toInt()); val k1 = min(x.size - 1, floor(t + half).toInt())
            var s = 0.0
            for (k in k0..k1) {
                val d = t - k
                val a = PI * c * d
                val sinc = if (abs(a) < 1e-9) 1.0 else sin(a) / a
                val u = (d / half + 1) / 2              // 0..1
                val w = 0.42 - 0.5 * cos(2 * PI * u) + 0.08 * cos(4 * PI * u)
                s += x[k] * c * sinc * w
            }
            s / r          // IR 은 샘플이 r 배 많아지니 그만큼 나눠야 같은 게인
        }
    }

    /** 선형 컨볼루션 (FFT), 결과는 최대 maxLen (넘으면 끝을 페이드) */
    fun convolve(a: FloatArray, b: FloatArray, maxLen: Int = MAX_TAPS): FloatArray {
        val full = a.size + b.size - 1
        val p = pow2(full)
        val fft = Fft(p)
        val ar = DoubleArray(p); val ai = DoubleArray(p); val br = DoubleArray(p); val bi = DoubleArray(p)
        for (i in a.indices) ar[i] = a[i].toDouble()
        for (i in b.indices) br[i] = b[i].toDouble()
        fft.transform(ar, ai); fft.transform(br, bi)
        for (k in 0 until p) {
            val r = ar[k] * br[k] - ai[k] * bi[k]; val im = ar[k] * bi[k] + ai[k] * br[k]
            ar[k] = r; ai[k] = im
        }
        fft.transform(ar, ai, inverse = true)
        val n = min(full, maxLen)
        val fade = if (full > maxLen) max(16, n / 64) else 0
        return FloatArray(n) { i ->
            val w = if (fade > 0 && i >= n - fade) 0.5 * (1 + cos(PI * (i - (n - fade)) / fade)) else 1.0
            (ar[i] * w).toFloat()
        }
    }

    /** 48 kHz 32bit float wav (앱 안 저장용) */
    fun toWav(d: FirData): ByteArray {
        val ch = d.channels.size; val n = d.taps
        val data = ByteBuffer.allocate(n * ch * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) for (c in 0 until ch) data.putFloat(d.channels[c].getOrElse(i) { 0f })
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(3).putShort(ch.toShort()).putInt(FS).putInt(FS * ch * 4)
            .putShort((ch * 4).toShort()).putShort(32)
        h.put("data".toByteArray()).putInt(data.capacity())
        return ByteArrayOutputStream().apply { write(h.array()); write(data.array()) }.toByteArray()
    }
}
