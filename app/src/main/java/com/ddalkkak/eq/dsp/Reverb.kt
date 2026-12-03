package com.ddalkkak.eq.dsp

/**
 * 리버브 (PC 가 만든 4경로 FIR, 48 kHz): 원래 입력 → 출력 L·R 로 더할 몫.
 * fromL = [입력 L → 출력 L, 입력 L → 출력 R], fromR 도 같음 (PC app/core/spatial.py reverb_paths).
 * 크로스피드(IIR) 출력에 더하면 = 음색 맞춤 × (크로스피드 + 방 울림). Convolver 를 입력마다 하나씩 (모노 입력을 두 IR 로).
 */
class Reverb(fromL: List<FloatArray>, fromR: List<FloatArray>, val block: Int = 512) {
    private val cl = Convolver(fromL.take(2), block)
    private val cr = Convolver(fromR.take(2), block)
    private val inL = FloatArray(block * 2)
    private val inR = FloatArray(block * 2)
    private val outL = FloatArray(block * 2)
    private val outR = FloatArray(block * 2)

    private val sum = FloatArray(block * 2)

    /** input: 원래 입력 (인터리브 스테레오, block 프레임) → 더할 몫 (내부 배열, 다음 호출 전까지 유효) */
    fun process(input: FloatArray): FloatArray {
        for (i in 0 until block) {
            inL[2 * i] = input[2 * i]; inL[2 * i + 1] = input[2 * i]
            inR[2 * i] = input[2 * i + 1]; inR[2 * i + 1] = input[2 * i + 1]
        }
        cl.process(inL, outL)
        cr.process(inR, outR)
        for (i in sum.indices) sum[i] = outL[i] + outR[i]
        return sum
    }

    /** out 에 더함 */
    fun addTo(input: FloatArray, out: FloatArray) {
        val s = process(input)
        for (i in out.indices) out[i] += s[i]
    }

    fun reset() { cl.reset(); cr.reset() }
}
