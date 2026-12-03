package com.ddalkkak.eq.dsp

import com.ddalkkak.eq.model.Profile
import org.json.JSONObject
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * HRTF 크로스피드 (앞 ±30° 스피커, IIR) — PC app/core/spatial.py 와 같은 계산.
 * 채널마다 c = center(x) → 왼쪽 = ipsi(c_L) + contra(c_R 를 delay 샘플 늦춤), 오른쪽은 거꾸로.
 * 좌우를 섞어야 해서 DynamicsProcessing(채널마다 따로)으론 못 하고, 컨볼루션(재생 캡처) 경로 앞에 둠.
 */
data class SpatialPath(val gainDb: Double, val filters: List<Filter>) {
    fun toJson(): JSONObject = JSONObject().put("gain_db", gainDb).put("filters", Profile.filtersJson(filters))

    companion object {
        fun parse(o: JSONObject?): SpatialPath =
            if (o == null) SpatialPath(0.0, emptyList()) else SpatialPath(o.optDouble("gain_db", 0.0), Profile.parseFilters(o.optJSONArray("filters")))
    }
}

data class SpatialModel(
    val delayUs: Double,
    val center: SpatialPath,
    val ipsi: SpatialPath,
    val contra: SpatialPath,
    /** 두 경로가 같은 위상으로 더해질 때 늘어나는 크기 (dB) → 프리앰프를 그만큼 더 내림 */
    val headroomDb: Double,
    val angle: Double = 30.0,
    /** PC 에서 리버브를 켰는지 (폰에서 처음 켜 둘지) */
    val room: Boolean = false,
    /** 리버브 FIR 이 있으면 그 때 늘어나는 크기 (dB). null = 리버브 없음 (예전 PC) */
    val reverbHeadroomDb: Double? = null,
) {
    fun delaySamples(fs: Int): Int = (delayUs * fs / 1e6).roundToInt()

    fun toJson(): JSONObject = JSONObject().put("delay_us", delayUs).put("center", center.toJson()).put("ipsi", ipsi.toJson())
        .put("contra", contra.toJson()).put("headroom_db", headroomDb).put("angle", angle).put("room", room)
        .also { o -> reverbHeadroomDb?.let { o.put("reverb", JSONObject().put("headroom_db", it)) } }

    companion object {
        fun parse(o: JSONObject?): SpatialModel? {
            if (o == null || !o.has("delay_us")) return null
            return SpatialModel(o.getDouble("delay_us"), SpatialPath.parse(o.optJSONObject("center")),
                SpatialPath.parse(o.optJSONObject("ipsi")), SpatialPath.parse(o.optJSONObject("contra")),
                o.optDouble("headroom_db", 3.0), o.optDouble("angle", 30.0), o.optBoolean("room", false),
                o.optJSONObject("reverb")?.optDouble("headroom_db"))
        }
    }
}

/** 실시간 처리기 (상태 유지). 인터리브 스테레오 블록 in → out (같은 배열이어도 됨). */
class SpatialIir(val model: SpatialModel, fs: Int = 48000) {
    private class Chain(p: SpatialPath, fs: Int) {
        val c: Array<DoubleArray> = p.filters.filter { it.active }.map { Biquad.coeffs(it, fs.toDouble()) }.toTypedArray()
        val g = 10.0.pow(p.gainDb / 20)
        val z = Array(2) { Array(c.size) { DoubleArray(2) } }       // [채널][단][z1, z2]

        fun run(x: Double, ch: Int): Double {
            var y = x * g
            val zz = z[ch]
            for (k in c.indices) {
                val q = c[k]; val s = zz[k]
                val o = q[0] * y + s[0]
                s[0] = q[1] * y - q[3] * o + s[1]
                s[1] = q[2] * y - q[4] * o
                y = o
            }
            return y
        }
    }

    private val center = Chain(model.center, fs)
    private val ipsi = Chain(model.ipsi, fs)
    private val contra = Chain(model.contra, fs)
    private val d = model.delaySamples(fs)
    private val ring = Array(2) { DoubleArray(maxOf(1, d)) }       // 반대쪽 경로 지연선
    private var pos = 0

    fun process(input: FloatArray, output: FloatArray, frames: Int = input.size / 2) {
        for (i in 0 until frames) {
            val cl = center.run(input[2 * i].toDouble(), 0)
            val cr = center.run(input[2 * i + 1].toDouble(), 1)
            val il = ipsi.run(cl, 0)
            val ir = ipsi.run(cr, 1)
            var xl = contra.run(cl, 0)          // 왼쪽 입력 → 오른쪽 귀
            var xr = contra.run(cr, 1)          // 오른쪽 입력 → 왼쪽 귀
            if (d > 0) {
                val ol = ring[0][pos]; val or = ring[1][pos]
                ring[0][pos] = xl; ring[1][pos] = xr
                pos = (pos + 1) % d
                xl = ol; xr = or
            }
            output[2 * i] = (il + xr).toFloat()
            output[2 * i + 1] = (ir + xl).toFloat()
        }
    }
}
