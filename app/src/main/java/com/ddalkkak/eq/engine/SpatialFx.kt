package com.ddalkkak.eq.engine

import android.content.Context
import com.ddalkkak.eq.dsp.Fir
import com.ddalkkak.eq.dsp.RoomInfo
import com.ddalkkak.eq.dsp.RoomReverb
import com.ddalkkak.eq.dsp.SpatialModel
import org.json.JSONObject

/**
 * 내장 HRTF 크로스피드 · 리버브. 측정·프로필과 무관한 고정 필터라 앱에 들어 있음 (assets/spatial/, PC 와 같은 모델:
 * PC tools/make_mobile_golden.py 가 만든 spatial_builtin.json + 100% 방 IR room_L/R.wav).
 * 켜기·리버브·양·머리 크기는 앱 설정 (AppState.spatialOn / reverbOn / reverbAmount / headWidth · headShadow).
 * 머리 크기 맞춤 = PC 가 미리 만든 24개 모델 (heads: 너비 = 반대쪽 귀 지연 48kHz 한 샘플씩, 좌우 = 반대쪽 귀 크기 1.5dB 씩,
 * center 는 가운데 소리가 그대로 오게 다시 맞춤 — PC app/core/spatial.head_model 과 같은 모델).
 */
object SpatialFx {
    class Builtin(val model: SpatialModel, val room: RoomInfo, val room100: List<List<FloatArray>>,
                  val heads: Map<Pair<Int, Int>, SpatialModel>)

    /** 머리 크기 단계 (-2~2) */
    val HEAD_STEPS = -2..2

    @Volatile private var builtin: Builtin? = null
    private var cache: Pair<Double, Pair<List<FloatArray>, List<FloatArray>>>? = null

    /** 내장 모델 (처음 한 번 읽음). 못 읽으면 null */
    @Synchronized
    fun load(ctx: Context): Builtin? {
        builtin?.let { return it }
        return runCatching {
            val am = ctx.assets
            val o = JSONObject(am.open("spatial/spatial_builtin.json").use { it.readBytes().toString(Charsets.UTF_8) })
            val m = SpatialModel.parse(o.getJSONObject("model"))!!
            val r = RoomInfo.parse(o.getJSONObject("reverb"))!!
            val room = listOf("L", "R").map { side ->
                Fir.parse(am.open("spatial/room_$side.wav").use { it.readBytes() }).data.channels.also { require(it.size == 2) }
            }
            val hv = o.optJSONObject("heads")?.optJSONObject("variants")
            val heads = HashMap<Pair<Int, Int>, SpatialModel>()
            hv?.keys()?.forEach { k ->
                val (w, s) = k.split(",").map { it.trim().toInt() }
                SpatialModel.parse(hv.getJSONObject(k))?.let { heads[w to s] = it }
            }
            Builtin(m, r, room, heads)
        }.onFailure { android.util.Log.e("SpatialFx", "내장 크로스피드를 읽지 못함", it) }.getOrNull()?.also { builtin = it }
    }

    val model: SpatialModel? get() = builtin?.model

    /** 머리 크기에 맞춘 모델 (0,0 이나 없는 값이면 기본) */
    fun model(width: Int, shadow: Int): SpatialModel? {
        val b = builtin ?: return null
        if (width == 0 && shadow == 0) return b.model
        return b.heads[width to shadow] ?: b.model
    }
    val angle: Double get() = builtin?.model?.angle ?: 30.0
    val defaultAmount: Double get() = builtin?.room?.amount ?: 50.0

    /** 리버브가 실제로 걸리는지 (양 0% = 끔) */
    fun reverbActive(reverbOn: Boolean, amount: Double) = reverbOn && amount > 0.5

    /** 이 양의 리버브 FIR (fromL, fromR) — 약 0.1초 계산, 마지막 결과는 기억 */
    @Synchronized
    fun reverbIrs(amount: Double): Pair<List<FloatArray>, List<FloatArray>>? {
        val b = builtin ?: return null
        cache?.let { (a, v) -> if (a == amount) return v }
        val ps = RoomReverb.paths(b.model, b.room100, amount, b.room.drrDb, b.room.drrSpanDb, b.room.taps)
        val out = ps[0] to ps[1]
        cache = amount to out
        return out
    }
}
