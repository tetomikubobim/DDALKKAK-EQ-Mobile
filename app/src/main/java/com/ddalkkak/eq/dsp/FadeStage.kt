package com.ddalkkak.eq.dsp

/** 좌우 번갈아 든 소리를 제자리에서 바꾸는 것 */
interface BlockFx { fun process(x: FloatArray, frames: Int) }

/** 켜기 · 끄기 · 값 바꾸기를 부드럽게: 새로 만든 것을 0.02초 돌려 본 뒤(필터가 자리 잡게) 80ms 동안 섞어 넘어감 */
open class FadeStage(protected val fs: Int, private val block: Int) {
    @Volatile private var want: BlockFx? = null
    private var key: Any? = null
    // 오디오 스레드만
    private var cur: BlockFx? = null
    private var old: BlockFx? = null
    private var mix = 1f                      // 1 = 다 넘어감
    private var warm = 0
    private val step = 1f / (0.08f * fs)
    private val prev = FloatArray(block * 2)

    /** k: 값 (null = 끔). 지난번과 같으면 그대로, 다르면 새로 만듦 */
    @Synchronized
    protected fun change(k: Any?, make: () -> BlockFx) {
        if (k == key) return
        key = k
        want = if (k == null) null else make()
    }

    /** 블록 하나 (제자리) */
    fun process(x: FloatArray) {
        // 넘어가는 중에 또 바뀌면 끝난 뒤 가장 최근 것으로 (중간에 갈아타면 딸깍)
        val w = want
        if (mix >= 1f && w !== cur) { old = cur; cur = w; mix = 0f; warm = fs / 50 }
        if (mix >= 1f) { cur?.process(x, block); return }
        x.copyInto(prev)
        old?.process(prev, block)
        cur?.process(x, block)
        for (i in 0 until block) {
            if (warm > 0) warm-- else mix = minOf(1f, mix + step)
            val g = mix * mix * (3 - 2 * mix)             // 처음과 끝이 꺾이지 않게
            for (k in 2 * i..2 * i + 1) x[k] = prev[k] + (x[k] - prev[k]) * g
        }
        if (mix >= 1f) old = null
    }
}
