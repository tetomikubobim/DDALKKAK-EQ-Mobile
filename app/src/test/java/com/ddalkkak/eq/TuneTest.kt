package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.dsp.Fitting
import com.ddalkkak.eq.dsp.Fr
import com.ddalkkak.eq.model.Profile
import com.ddalkkak.eq.tune.BandStaircase
import com.ddalkkak.eq.tune.Calib
import com.ddalkkak.eq.tune.EarOffsets
import com.ddalkkak.eq.tune.Loud
import com.ddalkkak.eq.tune.PairedBandStaircase
import com.ddalkkak.eq.tune.Pref
import com.ddalkkak.eq.tune.Recipe
import com.ddalkkak.eq.tune.Staircase
import com.ddalkkak.eq.tune.Sweep
import com.ddalkkak.eq.tune.TargetInfo
import com.ddalkkak.eq.tune.Targets
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.random.Random

/** 타겟·개인화·레시피 계산이 PC(golden_phone.json)와 같은지 */
class TuneTest {
    private val g = JSONObject(javaClass.classLoader!!.getResource("golden_phone.json").readText())
    private fun JSONArray.d() = DoubleArray(length()) { getDouble(it) }
    private val assets = File("src/main/assets")
    private val specs = Targets.scan({ rig, kind -> File(assets, "targets/$rig/$kind").list()?.toList() ?: emptyList() },
        { File(assets, it).readText() })

    private fun filters(a: JSONArray) = Profile.parseFilters(a)

    private fun assertFilters(msg: String, want: List<Filter>, got: List<Filter>) {
        assertEquals("$msg 개수 $got", want.size, got.size)
        for (i in want.indices) {
            assertEquals("$msg type $i", want[i].type, got[i].type)
            assertEquals("$msg fc $i", want[i].fc, got[i].fc, 1e-6)
            assertEquals("$msg gain $i", want[i].gain, got[i].gain, 1e-6)
            assertEquals("$msg q $i", want[i].q, got[i].q, 1e-6)
        }
    }

    @Test fun targets() {
        val t = g.getJSONObject("targets")
        val list = t.getJSONArray("list")
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            val key = o.getString("rig") to o.getString("kind")
            val s = specs.getValue(key).firstOrNull { it.name == o.getString("name") }
            requireNotNull(s) { "타겟 없음 ${o.getString("name")} in ${specs[key]?.map { it.name }}" }
            assertEquals(o.getBoolean("is_df"), s.isDf)
            assertEquals(o.getBoolean("is_moa"), s.isMoa)
            assertEquals(o.getDouble("default_tilt"), s.defaultTilt, 1e-12)
            val c = s.curve(); val w = o.getJSONArray("curve").d()
            for (j in c.indices) assertEquals("${s} @$j", w[j], c[j], 2e-4)
        }
        // 순서도 PC 와 같음
        for ((key, lst) in specs) {
            val names = (0 until list.length()).map { list.getJSONObject(it) }
                .filter { it.getString("rig") == key.first && it.getString("kind") == key.second }.map { it.getString("name") }
            assertEquals("$key 순서", names, lst.map { it.name })
        }
        val eo = t.getJSONArray("edit_offset")
        for (i in 0 until eo.length()) {
            val o = eo.getJSONObject(i)
            val pts = o.getJSONArray("points").let { a -> List(a.length()) { a.getJSONArray(it).let { p -> p.getDouble(0) to p.getDouble(1) } } }
            val got = Targets.editOffset(pts); val w = o.getJSONArray("curve").d()
            for (j in got.indices) assertEquals("edit $i @${Fr.GRID[j]}", w[j], got[j], 1e-5)
        }
        val tl = t.getJSONObject("tilt")
        val tc = Targets.tiltCurve(tl.getDouble("value")); val tw = tl.getJSONArray("curve").d()
        for (j in tc.indices) assertEquals(tw[j], tc[j], 1e-5)
        val pl = t.getJSONObject("preset_levels")
        assertEquals(pl.getJSONArray("bass").d().toList(), Targets.presetLevels(Targets.MOA_FAMILY.map { it.second.bass }))
        assertEquals(pl.getJSONArray("treble").d().toList(), Targets.presetLevels(Targets.MOA_FAMILY.map { it.second.treble }))
    }

    @Test fun bandmatch() {
        val b = g.getJSONObject("bandmatch")
        val ph = b.getJSONArray("phon")
        for (i in 0 until ph.length()) { val o = ph.getJSONObject(i); assertEquals(o.getDouble("phon"), Loud.phonAt(o.getDouble("f"), o.getDouble("spl")), 1e-9) }
        val sp = b.getJSONArray("spl")
        for (i in 0 until sp.length()) { val o = sp.getJSONObject(i); assertEquals(o.getDouble("spl"), Loud.splForPhon(o.getDouble("f"), o.getDouble("phon")), 1e-9) }
        val fields = b.getJSONArray("fields").let { a -> List(a.length()) { a.getJSONArray(it).d() } }
        val pr = b.getJSONArray("predicted")
        for (i in 0 until pr.length()) {
            val o = pr.getJSONObject(i)
            assertEquals("pred $o", o.getDouble("offset"),
                Loud.predictedOffsetDb(fields[o.getInt("field")], o.getDouble("test"), o.getDouble("spl"), o.getDouble("ref")), 1e-4)
        }
        val gf = b.getJSONArray("gain_for")
        for (i in 0 until gf.length()) {
            val o = gf.getJSONObject(i)
            assertEquals("gain $o", o.getDouble("gain"), Loud.filterGainFor(FilterType.valueOf(o.getString("kind")), o.getDouble("fc"),
                o.getDouble("q"), o.getDouble("band"), o.getDouble("x")), 1e-4)
        }
    }

    @Test fun ear() {
        val a = g.getJSONArray("ear")
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val e = EarOffsets.fromJson(o.getJSONObject("gains"), o.getJSONObject("fc"))
            val tr = o.getDouble("treble_rel")
            assertEquals("scale $i", o.getDouble("scale"), e.highScale(tr), 1e-9)
            assertFilters("ear $i", filters(o.getJSONArray("filters")), e.filters(trebleRel = tr))
        }
        val nb = g.getJSONArray("neighbors")
        for (i in 0 until nb.length()) {
            val o = nb.getJSONObject(i)
            val gains = o.getJSONObject("gains").let { j -> j.keys().asSequence().associateWith { j.getDouble(it) } }
            assertEquals(o.getDouble("result"), Calib.limitToNeighbors(o.getString("key"), o.getDouble("value"), gains), 1e-9)
        }
    }

    /** 계단: 가상 청취자로 PC 와 같은 결과 (무작위 순서와 무관) */
    @Test fun stairs() {
        val s = g.getJSONObject("stairs")
        val band = s.getJSONArray("band")
        for (i in 0 until band.length()) {
            val o = band.getJSONObject(i)
            val t = o.getDouble("t")
            fun ans(x: Double) = if (x > t + 0.4) "high" else if (x < t - 0.4) "low" else "same"
            for (seed in 0 until 3) {
                val ps = PairedBandStaircase(start = o.getDouble("start"), rng = Random(seed))
                var n = 0
                while (!ps.done && n < 60) { ps.choose(ans(ps.x)); n++ }
                assertEquals("paired $o", o.getDouble("paired"), ps.result, 1e-9)
                assertEquals("paired rounds $o", o.getInt("paired_rounds"), ps.rounds)
            }
            val s1 = BandStaircase(-9.0, 9.0, start = o.getDouble("start"), steps = listOf(3.0, 2.0, 1.0))
            while (!s1.done) s1.choose(ans(s1.x))
            assertEquals("single $o", o.getDouble("single"), s1.result, 1e-9)
            assertEquals("single rounds $o", o.getInt("single_rounds"), s1.rounds)
        }
        val ab = s.getJSONArray("ab")
        for (i in 0 until ab.length()) {
            val o = ab.getJSONObject(i)
            val t = o.getDouble("t")
            val sc = Staircase(o.getDouble("lo"), o.getDouble("hi"), 0.0, o.getJSONArray("steps").d().toList(), rng = Random(i))
            while (!sc.done) {
                val da = kotlin.math.abs(sc.valueA - t); val db = kotlin.math.abs(sc.valueB - t)
                sc.choose(if (kotlin.math.abs(da - db) < 1e-9) "same" else if (da < db) "A" else "B")
            }
            assertEquals("ab $o", o.getDouble("result"), sc.result, 1e-9)
            assertEquals("ab rounds $o", o.getInt("rounds"), sc.rounds)
        }
        // 되돌리기: 같은 상태로
        val ps = PairedBandStaircase(start = 0.0, rng = Random(5))
        val x0 = ps.x
        ps.choose("high"); ps.undo()
        assertEquals(x0, ps.x, 1e-12); assertEquals(0, ps.rounds)
    }

    /** 흔들림 (PC test_core 와 같음): 위 계단엔 -1, 아래 계단엔 -5 처럼 답하면 흔들림, '여기서 확정'이면 아님, 한결같으면 아님 */
    @Test fun shakyStaircase() {
        fun answer(ps: PairedBandStaircase, t: (Int) -> Double) {
            while (!ps.done) { val d = ps.x - t(ps.cur); ps.choose(if (kotlin.math.abs(d) < 0.4) "same" else if (d > 0) "high" else "low") }
        }
        for (seed in 0 until 4) {
            val ps = PairedBandStaircase(start = 0.0, rng = Random(seed))
            answer(ps) { if (it == 0) -1.0 else -5.0 }
            org.junit.Assert.assertTrue(ps.shaky)
            ps.undo(); ps.finish()
            org.junit.Assert.assertTrue(ps.done && !ps.shaky)
            val ok = PairedBandStaircase(start = 0.0, rng = Random(seed))
            answer(ok) { -1.3 }
            org.junit.Assert.assertFalse(ok.shaky)
        }
    }

    /** PC AppState 흐름: 같은 기기 보정 + 취향 + 개인화 → 같은 최종 필터 · 같은 기기 보정 타겟 */
    @Test fun pipeline() {
        val p = g.getJSONObject("pipeline")
        val spec = specs.getValue(p.getString("rig") to p.getString("kind")).first { it.name == p.getString("target") }
        val df = specs.getValue(p.getString("rig") to p.getString("kind")).first { it.isDf && !it.isMoa }.curve()
        val gains = p.getJSONObject("ear"); val fcs = p.getJSONObject("ear_fc")
        val r = Recipe(TargetInfo.of(spec), listOf(p.getJSONArray("measurement").d()), tilt = p.getDouble("tilt"),
            deviceFit = filters(p.getJSONArray("device_fit")), pref = Pref.fromJson(p.getJSONObject("pref")),
            ear = EarOffsets.fromJson(gains, fcs), df = df).refreshFill()
        val dt = r.deviceTarget(); val w = p.getJSONArray("device_target").d()
        for (j in dt.indices) assertEquals("device target @$j", w[j], dt[j], 2e-4)
        assertFilters("all", filters(p.getJSONArray("all_filters")), r.allFilters())
        assertFilters("other", filters(p.getJSONArray("other_filters")), r.allFilters(includeDevice = false))
        // JSON 왕복
        val r2 = Recipe.fromJson(JSONObject(r.toJson().toString()))
        assertFilters("roundtrip", r.allFilters(), r2.allFilters())
        // 폰에서 다시 맞추면 결과 곡선이 최종 타겟을 잘 따라감
        val (r3, fit) = r.fit()
        val c = r3.correctedCurve(); val ft = r3.finalTargetCurve()
        val idx = Fr.GRID.indices.filter { Fr.GRID[it] in 30.0..8000.0 }
        val d = idx.map { c[it] - ft[it] }; val mean = d.average()
        val rms = kotlin.math.sqrt(d.sumOf { (it - mean) * (it - mean) } / d.size)
        println("  폰 피팅 오차 ${"%.2f".format(fit.errorAfter)} dB · 결과−목표 RMS(30~8k) ${"%.2f".format(rms)} dB")
        assertTrue(rms < 0.6)
    }

    /** PC 묶음(recipe 포함)을 받아서 같은 필터 → 폰에서 개인화 값 하나 바꾸면 PC 식대로 다시 계산 */
    @Test fun bundleRecipe() {
        val b = JSONObject(javaClass.classLoader!!.getResource("golden_bundle_recipe.json").readText())
        val p = Profile.fromBundle(b, "pc1")
        val r = requireNotNull(p.recipe) { "recipe 를 못 읽음" }
        assertTrue("PC 필터와 같음 ${r.allFilters()} vs ${p.filters}", r.matches(p.filters))
        assertEquals(2, r.channels.size)
        assertTrue(r.df != null && r.target.isMoa)
        // 저장 왕복
        val p2 = Profile.fromJson(JSONObject(p.toJson().toString()))
        assertEquals(p, p2)
        // 폰에서 8k 값 바꾸기 → 그 필터만 바뀜 (기기 보정은 그대로)
        val st = r.ear.step(Calib.STEPS.first { it.key == "8k" })
        val (n, v) = r.applyStep(st, 1.0)
        assertEquals(1.0, v, 1e-9)
        val q = n.applyTo(p)
        assertTrue(n.matches(q.filters))
        assertEquals(r.deviceFit, n.deviceFit)
        val diff = q.filters.filter { f -> p.filters.none { it.type == f.type && kotlin.math.abs(it.fc - f.fc) < 0.06 && kotlin.math.abs(it.gain - f.gain) < 0.006 } }
        assertTrue("바뀐 필터 $diff", diff.isNotEmpty() && diff.all { it.fc in 7000.0..9000.0 })
        // 저장 왕복 뒤에도 PC 레시피가 남고, 'PC 값으로' 하면 필터·레시피 둘 다 PC 그대로
        val q2 = Profile.fromJson(JSONObject(q.toJson().toString()))
        assertEquals(q, q2)
        assertEquals(r, q2.recipePc)
        val back = (q2.recipePc!!.applyTo(q2)).copy(filters = q2.filtersFromPc)
        assertEquals(r, back.recipe)
        assertTrue(back.recipe!!.matches(back.filters))
        assertTrue(!back.filtersEdited)
        // 취향: C1 근처를 골랐던 값 → 프리셋으로 붙음
        val (pr, name, _) = r.applyPref(4.2, -3.4)
        assertTrue(name.startsWith("C1"))
        assertEquals(r.deviceFit, pr.deviceFit)              // MoA 계열끼리는 기기 보정 그대로
    }

    @Test fun combineRule() {
        assertEquals(Calib.Combined(1.0, false, null, "평균"), Calib.combine(mapOf(1 to 0.5, 2 to 1.5)))
        val c = Calib.combine(mapOf(1 to 1.0, 2 to 1.5, 3 to 5.0))
        assertEquals(1.25, c.x, 1e-12); assertEquals(3, c.dropped)
        assertEquals(0.0, Calib.combine(mapOf(1 to -2.0, 2 to 2.5)).x, 0.0)
        assertEquals(1.0, Calib.combine(mapOf(1 to 1.0, 2 to 4.0)).x, 0.0)
    }

    @Test fun sweep() {
        // 슬라이더 ↔ 주파수 (로그 간격), ◀ ▶
        assertEquals(Sweep.LO, Sweep.posToFreq(0.0), 1e-9); assertEquals(Sweep.HI, Sweep.posToFreq(1.0), 1e-6)
        assertEquals(8800.0, Sweep.posToFreq(Sweep.freqToPos(8800.0)), 1e-6)
        assertEquals(Sweep.HI, Sweep.stepFreq(12990.0, 5), 0.0)
        // 가까이 여러 번 표시 → 하나 (기하 평균), 떨어진 곳은 따로
        val est = Sweep.merge(listOf(7000.0, 7100.0, 6950.0))
        assertEquals(1, est.size)
        assertTrue(est[0] in 6990.0..7030.0)
        assertEquals(2, Sweep.merge(listOf(9100.0, 6200.0, 6300.0, 9000.0)).size)
        // 톤: 주파수를 바꿔도 끊김 없음, 평평한 레벨이면 RMS = 그 dB
        val t = com.ddalkkak.eq.engine.Tone({ -30.0 }, 6000.0)
        val y = FloatArray(48000) { t.next().toFloat() }
        assertTrue(abs(y[0]) < 1e-3)
        val rms = Math.sqrt(y.drop(24000).sumOf { it.toDouble() * it } / 24000)
        assertEquals(-30.0, 20 * Math.log10(rms), 0.1)
        t.freq = 9000.0
        val y2 = t.next().toFloat()
        assertTrue(abs(y2 - y.last()) < 0.05)
        val moved = Sweep.assign(est, listOf("6k" to 6000.0, "8k" to 8000.0, "10k" to 10000.0))
        assertEquals(setOf("8k"), moved.keys)            // 7k: 8k 까지 0.19옥타브 < 6k 까지 0.22
        assertEquals(7000.0, moved.getValue("8k"), 60.0)
    }
}
