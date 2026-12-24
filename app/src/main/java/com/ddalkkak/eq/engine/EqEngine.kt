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
            val pre = (if (firOnly) p.firGainDb else p.preamp + (if (useFir) p.firGainDb else 0.0)) + off.first
            return EngineParams(
                true, fit.gains[0], fit.gains[1],
                (pre + (ch?.first?.preamp ?: 0.0)).toFloat(),
                (pre + (ch?.second?.preamp ?: 0.0)).toFloat(),
                limiter, layout, fit.cutoffs,
            )
        }
    }

    private val effects = LinkedHashMap<Int, DynamicsProcessing>()
    private var params: EngineParams = EngineParams.OFF
    val sessions: Set<Int> get() = effects.keys

    private fun config(): DynamicsProcessing.Config =
        DynamicsProcessing.Config.Builder(
            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
            true, layout.size, false, 0, false, 0, true,
        ).setPreferredFrameDuration(frameMs).build()

    /** 마지막 attach 실패 이유 (진단 표시용) */
    var lastError: String = ""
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
            val dp = DynamicsProcessing(Int.MAX_VALUE, session, config())
            if (!dp.hasControl()) {
                runCatching { dp.release() }
                lastError = "다른 EQ 앱이 이 소리를 잡고 있어요"
                Log.w(tag, "attach $session: 제어권 없음")
                return false
            }
            effects[session] = dp
            if (mute) muted += session else muted -= session
            if (pass) passed += session else passed -= session
            apply(session, dp, paramsFor(session))
            Log.i(tag, "attach $session")
            true
        } catch (e: UnsupportedOperationException) {
            lastError = "다른 EQ 앱이 이 소리를 잡고 있어요"
            Log.w(tag, "attach $session 실패: $e")
            false
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            Log.w(tag, "attach $session 실패: $e")
            false
        }
    }

    @Synchronized
    fun detach(session: Int) {
        muted -= session; passed -= session; applied -= session
        effects.remove(session)?.let { runCatching { it.enabled = false; it.release() } }
    }

    @Synchronized
    fun update(p: EngineParams) {
        if (p == params) return
        params = p
        val dead = ArrayList<Int>()
        for ((s, dp) in effects) if (s !in muted && s !in passed && !apply(s, dp, p)) dead += s
        dead.forEach { detach(it) }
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
        val lay = layout
        val fit = p.layout?.frameMs == lay.frameMs && p.bandsL.size == lay.size && p.cutoffs.size == lay.size
        val cut = if (fit) p.cutoffs else lay.cutoffs
        val prev = applied[session]?.takeIf { it.enabled && dp.enabled }
        for (ch in 0 until 2) {
            val bands = if (ch == 0) p.bandsL else p.bandsR
            val gain = if (ch == 0) p.gainL else p.gainR
            // 바꾸는 동안 잠깐이라도 커지지 않게: 게인을 (이전·새 값 중) 작은 쪽으로 먼저 → 대역 → 새 게인
            if (prev != null) dp.setInputGainbyChannel(ch, minOf(gain, if (ch == 0) prev.gainL else prev.gainR))
            else dp.setInputGainbyChannel(ch, gain)
            val eq = DynamicsProcessing.Eq(true, true, lay.size)
            for (i in 0 until lay.size) eq.setBand(i, DynamicsProcessing.EqBand(true, cut[i], if (fit) bands[i] else 0f))
            dp.setPreEqByChannelIndex(ch, eq)
            dp.setInputGainbyChannel(ch, gain)
            // 클리핑 방지: -0.5 dBFS 넘는 순간만 빠르게 누름 (평소엔 소리에 영향 없음)
            dp.setLimiterByChannelIndex(ch, DynamicsProcessing.Limiter(true, p.limiter, 0, 1f, 60f, 10f, -0.5f, 0f))
        }
        dp.enabled = p.enabled
        applied[session] = p
        true
    } catch (e: Exception) {
        Log.w(tag, "apply 실패: $e")
        false
    }
}
