package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Eq
import com.ddalkkak.eq.dsp.Vital
import com.ddalkkak.eq.dsp.VitalProcessor
import com.ddalkkak.eq.dsp.VitalSettings
import com.ddalkkak.eq.dsp.VitalStage
import com.ddalkkak.eq.model.vitalFromJson
import com.ddalkkak.eq.model.toJson
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin

/** Vital DSP 가 PC 엔진(Vital.cpp) · vital.py 와 같은 값인지 (PC tools/make_dsp_golden.py) */
class VitalTest {
    private val root = JSONObject(javaClass.classLoader!!.getResource("golden_vital.json").readText())
    private val freqs = root.getJSONArray("freqs").let { a -> DoubleArray(a.length()) { a.getDouble(it) } }
    private val cases = root.getJSONArray("cases").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun set(o: JSONObject) = vitalFromJson(o.getJSONObject("params"))
    private val w = 2 * PI / 48000

    private fun input(n: Int, gain: Double = 1.0) = FloatArray(2 * n) { k ->
        val i = k / 2
        (gain * (if (k % 2 == 0) 0.4 * sin(w * 50 * i) + 0.2 * sin(w * 1234 * i) + 0.1 * sin(w * 7000 * i)
            else 0.3 * sin(w * 63 * i) + 0.15 * sin(w * 2500 * i) + 0.1 * sin(w * 11000 * i))).toFloat()
    }

    @Test fun linearMatchesPc() {
        for ((k, c) in cases.withIndex()) {
            val s = set(c); val r = Vital.responseDb(s, freqs); val want = c.getJSONArray("response_db")
            for (i in freqs.indices) assertEquals("$k ${freqs[i]}Hz", want.getDouble(i), r[i], 1e-3)
            assertEquals("$k trim", c.getDouble("trim"), Vital.trimDb(s), 0.011)
            assertEquals("$k bass", c.getDouble("bass_up"), Vital.bassUpDb(s), 1e-3)
            // EQ 가 없을 때 더 내릴 양 = PC 자동 프리앰프
            assertEquals("$k headroom", -c.getDouble("auto_preamp"), Vital.headroomDb(s, listOf(DoubleArray(Eq.PREAMP_GRID.size)), 0.0), 0.15)
        }
    }

    @Test fun processMatchesPc() {
        val n = root.getInt("n"); val from = root.getInt("from"); val step = root.getInt("step")
        for ((k, c) in cases.withIndex()) {
            val x = input(n)
            val v = VitalProcessor(set(c), gainDb = c.getDouble("trim"))
            var at = 0
            while (at < n) { val f = minOf(512, n - at); val b = x.copyOfRange(2 * at, 2 * (at + f)); v.process(b, f); b.copyInto(x, 2 * at); at += f }
            val want = c.getJSONArray("out")
            var j = 0; var i = from; var worst = 0.0
            while (i < n) { for (e in 0..1) worst = maxOf(worst, abs(x[2 * i + e] - want.getDouble(j++))); i += step }
            assertEquals(want.length(), j)
            assertTrue("$k 오차 $worst", worst < 1e-6)
        }
    }

    /** levelDb: 프리앰프가 앞에 있는 PC 와 같은 소리 (작게 넣고 도로 키운 것과 같음) */
    @Test fun levelIsSameAsPreampBefore() {
        val n = 9600; val db = -7.3; val g = 10.0.pow(db / 20)
        val s = VitalSettings(process = 100.0, bass = -80.0, bassComp = 70.0, drive = 60.0, expander = 40.0, lcGain = 50.0, split = true, tight = 60.0)
        val a = input(n, g); VitalProcessor(s).process(a, n)
        val b = input(n); VitalProcessor(s, levelDb = db).process(b, n)
        for (i in a.indices) assertEquals(a[i] / g, b[i].toDouble(), 2e-6)
    }

    /** 끈 항목은 0 과 같음 · 전부 0 이면 원음 그대로 */
    @Test fun offIsTransparent() {
        val s = VitalSettings(process = 0.0, lcGain = 50.0, lcOn = false, expander = 30.0, expanderOn = false, drive = 90.0)
        val x = input(2000); val y = x.copyOf(); VitalProcessor(s).process(y, 2000)
        for (i in x.indices) assertEquals(x[i], y[i], 1e-7f)
        assertEquals(0.0, Vital.trimDb(s), 1e-9)
    }

    /** EQ 가 이미 깎아 둔 자리를 올리는 것은 프리앰프를 더 안 내림 · 올린 자리를 더 올리면 그만큼 */
    @Test fun headroomLooksAtTheWholeCurve() {
        val s = VitalSettings(process = 0.0, lcGain = 100.0, lcFreq = 4000.0)
        val n = Eq.PREAMP_GRID.size
        val dark = DoubleArray(n) { if (Eq.PREAMP_GRID[it] > 2000) -10.0 else 0.0 }
        val bright = DoubleArray(n) { if (Eq.PREAMP_GRID[it] > 2000) 5.0 else 0.0 }
        assertEquals(0.0, Vital.headroomDb(s, listOf(dark), 0.0), 1e-9)
        assertTrue(Vital.headroomDb(s, listOf(dark, bright), -5.0) in 4.0..7.0)
    }

    /** 켜고 끄고 값을 이리저리 바꿔도 툭 튀지 않음 (그냥 갈아탈 때 생기는 딸깍의 1/300 아래) · 끄면 원음 */
    @Test fun changesAreSmooth() {
        val b = 512; val blocks = 300
        val x = FloatArray(2 * b * blocks) { k -> (0.5 * sin(w * (if (k % 2 == 0) 50 else 80) * (k / 2))).toFloat() }
        fun rough(y: FloatArray): Double { var m = 0.0; for (i in 4 until y.size) m = maxOf(m, abs(y[i] - 2.0 * y[i - 2] + y[i - 4])); return m }
        val deep = VitalSettings(process = 100.0, bass = -100.0, bassComp = 50.0, drive = 40.0, expander = 60.0, lcGain = 80.0)
        val click = run {                                   // 섞지 않고 그냥 갈아탐
            val y = x.copyOfRange(0, 2 * b * 40); val c = y.copyOfRange(2 * b * 20, y.size)
            VitalProcessor(deep, -6.0).also { p -> val pre = y.copyOfRange(0, 2 * b * 20); p.process(pre, b * 20); p.process(c, b * 20) }
            c.copyInto(y, 2 * b * 20); rough(y)
        }
        val st = VitalStage(48000, b)
        val y = FloatArray(x.size)
        for (n in 0 until blocks) {
            when (n) {
                20 -> st.set(deep, -6.0); 22 -> st.set(deep.copy(bass = 80.0)); 24 -> st.set(null); 60 -> st.set(VitalSettings())
                90 -> st.set(deep.copy(process = 0.0)); 91 -> st.set(deep); 130 -> st.set(null)
            }
            val c = x.copyOfRange(2 * b * n, 2 * b * (n + 1)); st.process(c); c.copyInto(y, 2 * b * n)
        }
        assertTrue("그냥 $click 섞어서 ${rough(y)}", rough(y) < click / 300)
        for (i in 2 * b * 150 until y.size) assertEquals(x[i], y[i], 0f)
    }

    @Test fun startsWithEverythingOff() {
        val s = VitalSettings.START
        assertTrue(!s.anyOn && s.copy(lcOn = true).anyOn)
        assertEquals("값은 처음 값 그대로", VitalSettings(), s.copy(harmonicsOn = true, bassOn = true, midHiOn = true, lcOn = true, expanderOn = true))
        val x = FloatArray(2048) { k -> (0.5 * sin(w * 80 * (k / 2))).toFloat() }
        val y = x.copyOf(); VitalProcessor(s, -6.0).process(y, 1024)
        for (i in x.indices) assertEquals("다 꺼져 있으면 원음", x[i], y[i], 1e-7f)
        assertEquals(0.0, Vital.headroomDb(s, listOf(DoubleArray(Eq.PREAMP_GRID.size)), -6.0), 1e-9)
    }

    /** 예전 눈금으로 저장된 값은 PC 와 같은 자리로, 한 번만 */
    @Test fun oldScaleMovesLikePc() {
        val old = root.getJSONArray("old")
        for (k in 0 until old.length()) {
            val o = old.getJSONObject(k); val moved = vitalFromJson(o.getJSONObject("old"))
            assertEquals("$k", vitalFromJson(o.getJSONObject("new")), moved)
            assertEquals("$k 다시 읽어도 그대로", moved, vitalFromJson(JSONObject(moved.toJson().toString())))
        }
        assertEquals(6, old.length())
    }

    /** 저음 컴프레서는 좌우를 더한 소리를 봄 (원본과 같음): 뒤집힌 소리는 안 눌림, 한쪽만 나면 절반 크기의 양쪽과 같음 */
    @Test fun compressorHearsLeftPlusRight() {
        val s = VitalSettings(process = 100.0, bass = -60.0, bassComp = 40.0, harmonicsOn = false); val n = 48000
        fun left(comp: Double, l: Double, r: Double): Double {
            val x = FloatArray(2 * n) { k -> ((if (k % 2 == 0) l else r) * sin(w * 50 * (k / 2))).toFloat() }
            VitalProcessor(s.copy(bassComp = comp), gainDb = 0.0).process(x, n)
            var m = 0f; for (i in n / 2 until n) m = maxOf(m, abs(x[2 * i])); return m / l
        }
        val free = left(40.0, 1e-4, 1e-4); val both = left(40.0, 0.05, 0.05); val alone = left(40.0, 0.05, 0.0)
        assertEquals("작은 소리는 컴프레서를 끈 것과 같음", left(0.0, 0.05, 0.05), free, 0.02)
        assertEquals("뒤집힌 소리", free, left(40.0, 0.05, -0.05), 1e-4)
        assertEquals("한쪽만", left(40.0, 0.025, 0.025), alone, 2e-3)
        assertTrue("$free > $alone > $both", alone < free * 0.9 && both < alone * 0.9)
    }

    /** 저음 나누기: Drive 는 앞의 Soft 단에만, Bass 를 끄면 나누기도 꺼짐 */
    @Test fun splitBass() {
        val f = doubleArrayOf(57.0, 1000.0); val s = VitalSettings(process = 60.0, split = true, soft = 60.0, tight = 40.0)
        val one = Vital.responseDb(s.copy(process = 0.0), f); val rear = Vital.responseDb(VitalSettings(process = 60.0, bass = 40.0), f); val all = Vital.responseDb(s, f)
        for (i in f.indices) assertEquals(one[i] + rear[i], all[i], 0.02)                  // 입력단 고역통과(3 Hz)가 한 번 더 들어간 만큼만 다름
        assertTrue(one[0] > 5 && Vital.responseDb(s.copy(process = 0.0, drive = 100.0), f)[0] > one[0] + 3)
        assertEquals(Vital.responseDb(s.copy(bassOn = false, split = false), f)[0], Vital.responseDb(s.copy(bassOn = false), f)[0], 0.0)
        assertEquals(s.live(), s.live().live())
    }

    @Test fun jsonKeepsAll() {
        val s = VitalSettings(1.0, -2.0, 3.0, 4000.0, 5000.0, 6.0, 7.0, 8.0, true, 9.0, 10.0, false, true, false, true, false)
        assertEquals(s, vitalFromJson(JSONObject(s.toJson().toString())))
        assertEquals(VitalSettings(), vitalFromJson(JSONObject()))
        assertEquals(100.0, vitalFromJson(JSONObject("""{"process":999}""")).process, 0.0)
    }
}
