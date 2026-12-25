package com.ddalkkak.eq.engine

import android.media.audiofx.DynamicsProcessing
import android.util.Log
import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.dsp.DpModel
import com.ddalkkak.eq.model.Profile

/** DynamicsProcessing 에 넣을 값 (채널별 대역 게인 + 입력 게인). layout = 대역 배치 (처리 단위에 맞춤) */
class EngineParams(
    val enabled: Boolean,
    val bandsL: FloatArray,
    val bandsR: FloatArray,
    val gainL: Float,
    val gainR: Float,
    val limiter: Boolean = true,
    val layout: DpModel.BandLayout? = null,
    /** 대역 경계 (프로필에 맞춰 고른 것, DpModel.fitBands). 비어 있으면 layout 기본 배치 */
    val cutoffs: FloatArray = layout?.cutoffs ?: FloatArray(0),
) {
    fun copy(enabled: Boolean = this.enabled) = EngineParams(enabled, bandsL, bandsR, gainL, gainR, limiter, layout, cutoffs)

    override fun equals(other: Any?) = other is EngineParams && enabled == other.enabled && limiter == other.limiter &&
        layout?.frameMs == other.layout?.frameMs && cutoffs.contentEquals(other.cutoffs) &&
        bandsL.contentEquals(other.bandsL) && bandsR.contentEquals(other.bandsR) && gainL == other.gainL && gainR == other.gainR
    override fun hashCode() = bandsL.contentHashCode() * 31 + gainL.hashCode()

    companion object {
        val OFF = EngineParams(false, FloatArray(0), FloatArray(0), 0f, 0f, false)
    }
}

/**
 * PEQ(+좌우)를 DynamicsProcessing 의 대역 EQ 로.
 * 폰 EQ 엔진(AOSP DPFrequency)은 소리를 처리 단위 N 개 샘플로 잘라 주파수 칸(간격 fs/N)마다 대역 게인을 계단으로 곱함
 * → 대역 경계를 그 칸에 맞추고(DpModel.BandLayout), 게인은 각 대역이 덮는 칸들의 (로그) 가운데 주파수에서 PEQ 응답.
 * 예전(96대역 20~20k 로그, 가운데 주파수 기준)보다 저음 오차가 크게 줄어듦 (예: 20ms 에서 저음 셸프 +8dB 오차 2.0 → 0.3dB).
 */
class EqEngine(private val tag: String = "EqEngine", frameMs: Float = 20f) {
    var frameMs: Float = frameMs
        set(v) { field = v; layout = DpModel.BandLayout(v) }
    var layout: DpModel.BandLayout = DpModel.BandLayout(frameMs)
        private set

    companion object {
        /** 프로필 + 비교 상태 → 엔진 값. compare: 비교 모드, bypass: 비교 중 원음 쪽. */
        fun render(p: Profile?, enabled: Boolean, compare: Boolean, bypass: Boolean, limiter: Boolean = true,
                   layout: DpModel.BandLayout = DpModel.BandLayout(20f), fir: com.ddalkkak.eq.dsp.FirData? = null): EngineParams {
            if (p == null || !enabled) return EngineParams.OFF
            val nb = layout.size
            val ch = p.channels()
            val off = if (compare) Eq.compareGains(p.loudnessOffsetDb(fir)) else 0.0 to 0.0
            if (compare && bypass) {
                val g = off.second.toFloat()
                return EngineParams(true, FloatArray(nb), FloatArray(nb), g, g, limiter, layout)
            }
            // 칸마다 원하는 곡선 → 프로필에 맞춘 대역 배치
            val f = layout.binFreqs
            // 사용자 FIR: 크기 응답만 (위상은 DynamicsProcessing 으로 못 걺 — 정확히는 컨볼루션 모드)
            val useFir = fir != null && p.hasFir
            val firOnly = useFir && p.firOnly
            val fL = if (useFir) fir!!.magDb(0, f) else null
            val fR = if (useFir) fir!!.magDb(1, f) else null
            val eq = if (firOnly) DoubleArray(f.size) else Biquad.chainDb(p.filters, f)
            val l = ch?.first?.let { Biquad.chainDb(it.filters, f) }
            val r = ch?.second?.let { Biquad.chainDb(it.filters, f) }
            val curL = DoubleArray(f.size) { eq[it] + (l?.get(it) ?: 0.0) + (fL?.get(it) ?: 0.0) }
            val curR = DoubleArray(f.size) { eq[it] + (r?.get(it) ?: 0.0) + (fR?.get(it) ?: 0.0) }
            val fit = DpModel.fitBands(layout, listOf(curL, curR))
            val (gL, gR) = gains(p, fir, ch)
            return EngineParams(true, fit.gains[0], fit.gains[1], gL + off.first.toFloat(), gR + off.first.toFloat(), limiter, layout, fit.cutoffs)
        }

        /** 입력 게인 (왼, 오): 프리앰프 + 좌우 */
        fun gains(p: Profile, fir: com.ddalkkak.eq.dsp.FirData?, ch: Pair<com.ddalkkak.eq.dsp.ChannelEq, com.ddalkkak.eq.dsp.ChannelEq>? = p.channels()): Pair<Float, Float> {
            val pre = p.appliedPreamp(fir)
            return (pre + (ch?.first?.preamp ?: 0.0)).toFloat() to (pre + (ch?.second?.preamp ?: 0.0)).toFloat()
        }
    }

    private val effects = LinkedHashMap<Int, DynamicsProcessing>()
    private var params: EngineParams = EngineParams.OFF
    val sessions: Set<Int> get() = effects.keys

    /** 만들 때 값까지 같이 넣음: 만들고 나서 다시 넣으면 두 배로 걸려서 (수십 ms) 새 재생의 앞부분에 EQ 가 늦게 걸림 */
    private fun config(p: EngineParams): DynamicsProcessing.Config {
        val b = DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, layout.size, false, 0, false, 0, true,
        ).setPreferredFrameDuration(frameMs)
        for (ch in 0 until 2) b.setInputGainByChannelIndex(ch, if (ch == 0) p.gainL else p.gainR)
            .setPreEqByChannelIndex(ch, bandsOf(p, ch)).setLimiterByChannelIndex(ch, limiterOf(p))
        return b.build()
    }

    private fun bandsOf(p: EngineParams, ch: Int): DynamicsProcessing.Eq {
        val lay = layout
        val fit = p.layout?.frameMs == lay.frameMs && p.bandsL.size == lay.size && p.cutoffs.size == lay.size
        val cut = if (fit) p.cutoffs else lay.cutoffs
        val bands = if (ch == 0) p.bandsL else p.bandsR
        val eq = DynamicsProcessing.Eq(true, true, lay.size)
        for (i in 0 until lay.size) eq.setBand(i, DynamicsProcessing.EqBand(true, cut[i], if (fit) bands[i] else 0f))
        return eq
    }

    /** 클리핑 방지: -0.5 dBFS 넘는 순간만 빠르게 누름 (평소엔 소리에 영향 없음) */
    private fun limiterOf(p: EngineParams) = DynamicsProcessing.Limiter(true, p.limiter, 0, 1f, 60f, 10f, -0.5f, 0f)

    /** 마지막 attach 실패 이유 (진단 표시용) */
    var lastError: String = ""
        private set
    /** 마지막 실패가 폰의 거부였는지 (다른 EQ 앱 때문이 아니라) */
    var refused = false
        private set

    /**
     * 같은 세션의 DynamicsProcessing 은 앱끼리 한 엔진을 같이 쓰고, 우선순위가 가장 높은 앱만 값을 바꿀 수 있음.
     * 다른 EQ 앱(예: Poweramp Equalizer 1337)이 먼저 잡고 있으면 낮은 쪽은 'invalid parameter operation' 으로 실패
     * → 최대 우선순위로 요청.
     */
    @Synchronized
    fun attach(session: Int, mute: Boolean = false, pass: Boolean = false): Boolean {
        if (session in effects) { setRole(session, mute, pass); return true }
        return try {
            refused = false
            val p = if (mute) muteParams() else if (pass) EngineParams.OFF else params
            val dp = DynamicsProcessing(Int.MAX_VALUE, session, config(p))
            if (!dp.hasControl()) {
                runCatching { dp.release() }
                lastError = "다른 EQ 앱이 이 소리를 잡고 있어요"
                Log.w(tag, "attach $session: 제어권 없음")
                return false
            }
            effects[session] = dp
            if (mute) muted += session else muted -= session
            if (pass) passed += session else passed -= session
            dp.enabled = p.enabled
            applied[session] = p
            Log.i(tag, "attach $session")
            true
        } catch (e: UnsupportedOperationException) {
            lastError = "다른 EQ 앱이 이 소리를 잡고 있어요"
            Log.w(tag, "attach $session 실패: $e")
            false
        } catch (e: Exception) {
            refused = true
            lastError = "폰이 거부함 — 지연을 줄여 재생하는 앱이면 일반 EQ 를 걸 수 없어요"
            Log.w(tag, "attach $session 실패: $e")
            false
        }
    }

    @Synchronized
    fun detach(session: Int) {
        muted -= session; passed -= session; applied -= session
        effects.remove(session)?.let { runCatching { it.enabled = false; it.release() } }
    }

    /** 새 값으로. 값이 안 들어가서 떼어 낸 세션을 돌려줌 (다시 붙일 것) */
    @Synchronized
    fun update(p: EngineParams): List<Int> {
        if (p == params && !guarded) return emptyList()
        params = p; guarded = false
        val dead = ArrayList<Int>()
        for ((s, dp) in effects) if (s !in muted && s !in passed && !apply(s, dp, p)) dead += s
        dead.forEach { detach(it) }
        Log.i(tag, "EQ 값 바꿈 (${if (p.enabled) "%.1f dB".format(p.gainL) else "꺼짐"}, 세션 ${effects.size}개)")
        return dead
    }

    @Volatile var guarded = false
        private set

    /**
     * 출력 기기가 막 바뀌어 프로필이 바뀔 때: 새 곡선을 계산하는 동안(0.1~0.2초) 프리앰프부터 내려 둠.
     * 안 그러면 이어폰을 꽂은 직후 EQ 없는(프리앰프가 빠진) 큰 소리가 그대로 나감. 곧 update 가 제대로 된 값으로 바꿈
     */
    @Synchronized
    fun guard(gainL: Float, gainR: Float) {
        val flat = FloatArray(layout.size)
        params = EngineParams(true, flat, flat, gainL, gainR, true, layout); guarded = true
        for ((s, dp) in effects) {
            if (s in muted || s in passed) continue
            val was = applied[s]?.takeIf { it.enabled }
            val l = minOf(gainL, was?.gainL ?: gainL); val r = minOf(gainR, was?.gainR ?: gainR)
            runCatching {
                dp.setInputGainbyChannel(0, l); dp.setInputGainbyChannel(1, r)
                if (was == null) dp.enabled = true
                applied[s] = EngineParams(true, was?.bandsL ?: flat, was?.bandsR ?: flat, l, r, was?.limiter ?: true, layout, was?.cutoffs ?: layout.cutoffs)
            }
        }
        Log.i(tag, "출력 바뀜 → 프리앰프 먼저 %.1f dB".format(gainL))
    }

    private var suspect: Set<Int> = emptySet()

    /** 효과가 저절로 풀렸는지 (소리 서버가 다시 시작됨 · 다른 앱이 가져감 · 값이 지워짐). 두 번 이어서 어긋나면 떼어 내고 돌려줌 (다시 붙일 것) */
    @Synchronized
    fun dropBroken(): List<Int> {
        val bad = effects.filter { (s, dp) ->
            val p = applied[s] ?: return@filter false
            !runCatching { dp.hasControl() && dp.enabled == p.enabled &&
                (!p.enabled || kotlin.math.abs(dp.getInputGainByChannelIndex(0) - p.gainL) < 0.2f) }.getOrDefault(false)
        }.keys.toSet()
        val out = bad.filter { it in suspect }
        suspect = bad - out.toSet()
        out.forEach { detach(it); Log.w(tag, "효과가 풀려서 다시 붙임: $it") }
        return out
    }

    /**
     * 세션을 음소거(컨볼루션: 원래 소리 끄기) ↔ 통과(직접 캡처: 효과 뒤 소리를 받으므로 그대로) ↔ EQ 로 바꿈. 효과를 떼었다 붙이지 않고 값만 바꿔서
     * 그 사이 처리 안 된 소리(프리앰프가 빠진 큰 소리)가 새지 않음.
     */
    @Synchronized
    private fun setRole(session: Int, mute: Boolean, pass: Boolean) {
        if ((session in muted) == mute && (session in passed) == pass) return
        if (mute) muted += session else muted -= session
        if (pass) passed += session else passed -= session
        val dp = effects[session] ?: return
        if (!apply(session, dp, paramsFor(session))) detach(session)
    }

    fun isMuted(session: Int): Boolean = session in muted

    /** 지금 값에 게인만 더함 (컨볼루션으로 넘어갈 때 원래 소리를 천천히 줄이는 용도). 음소거된 세션은 그대로 */
    @Synchronized
    fun setGainOffset(session: Int, db: Float) {
        if (session in muted) return
        val dp = effects[session] ?: return
        val p = applied[session] ?: return
        runCatching { dp.setInputGainbyChannel(0, p.gainL + db); dp.setInputGainbyChannel(1, p.gainR + db) }
    }

    @Synchronized
    fun releaseAll() {
        effects.keys.toList().forEach { detach(it) }
    }

    /**
     * 처리 단위를 바꾸면 효과를 새로 만들어야 함 (설정은 만들 때만 적용).
     * 세션마다 떼자마자 바로 다시 붙여서 처리 안 된 소리가 새는 틈을 최소로.
     */
    @Synchronized
    fun rebuild(frameMs: Float) {
        this.frameMs = frameMs
        val ss = effects.keys.toList()
        val mutedNow = muted.toSet(); val passedNow = passed.toSet()
        for (s in ss) {
            effects.remove(s)?.let { runCatching { it.release() } }
            applied -= s
            attach(s, s in mutedNow, s in passedNow)
        }
    }

    private val muted = HashSet<Int>()
    private val passed = HashSet<Int>()
    /** 세션마다 마지막으로 넣은 값 (게인을 바꾸는 순서를 정하려고) */
    private val applied = HashMap<Int, EngineParams>()

    private fun paramsFor(s: Int): EngineParams = if (s in muted) muteParams() else if (s in passed) EngineParams.OFF else params

    private fun muteParams() = EngineParams(true, FloatArray(layout.size), FloatArray(layout.size), -200f, -200f, false, layout)

    private fun apply(session: Int, dp: DynamicsProcessing, p: EngineParams): Boolean = try {
        val prev = applied[session]?.takeIf { it.enabled && dp.enabled }
        for (ch in 0 until 2) {
            val gain = if (ch == 0) p.gainL else p.gainR
            // 바꾸는 동안 잠깐이라도 커지지 않게: 게인을 (이전·새 값 중) 작은 쪽으로 먼저 → 대역 → 새 게인
            if (prev != null) dp.setInputGainbyChannel(ch, minOf(gain, if (ch == 0) prev.gainL else prev.gainR))
            else dp.setInputGainbyChannel(ch, gain)
            dp.setPreEqByChannelIndex(ch, bandsOf(p, ch))
            dp.setInputGainbyChannel(ch, gain)
            dp.setLimiterByChannelIndex(ch, limiterOf(p))
        }
        dp.enabled = p.enabled
        applied[session] = p
        true
    } catch (e: Exception) {
        Log.w(tag, "apply 실패: $e")
        false
    }
}
