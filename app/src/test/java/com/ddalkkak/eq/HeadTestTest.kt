package com.ddalkkak.eq

import com.ddalkkak.eq.engine.HeadTest
import com.ddalkkak.eq.engine.HeadTest.Pick
import com.ddalkkak.eq.engine.HeadTest.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadTestTest {
    @Test fun keepsWhenNoDifference() {
        val t = HeadTest(0, 0)
        assertEquals(0 to 1, t.pairB())
        t.pick(Pick.SAME)
        assertEquals(Stage.WIDTH, t.stage)
        assertEquals(1 to 0, t.pairB())
        t.pick(Pick.SAME)
        assertEquals(Stage.DONE, t.stage)
        assertEquals(0, t.width); assertEquals(0, t.shadow)
    }

    @Test fun walksTowardPreferred() {
        val t = HeadTest(0, 0)
        t.pick(Pick.A)                       // +1 보다 지금 → 반대쪽 -1 을 들어 봄
        assertEquals(0 to -1, t.pairB())
        t.pick(Pick.B)                       // -1
        assertEquals(0 to -2, t.pairB())
        t.pick(Pick.B)                       // -2, 끝
        assertEquals(Stage.WIDTH, t.stage)
        assertEquals(-2, t.shadow)
        t.pick(Pick.B)                       // 너비 +1
        t.pick(Pick.A)                       // +2 보다 +1
        assertEquals(Stage.DONE, t.stage)
        assertEquals(1, t.width)
    }

    @Test fun startsAtEdge() {
        val t = HeadTest(2, 2)
        assertEquals(2 to 1, t.pairB())      // 위가 없으니 아래부터
        t.pick(Pick.A)
        assertEquals(Stage.WIDTH, t.stage)
        assertEquals(1 to 2, t.pairB())
    }

    @Test fun signalIsStereoPair() {
        val m = com.ddalkkak.eq.dsp.SpatialModel.parse(org.json.JSONObject(java.io.File("src/main/assets/spatial/spatial_builtin.json").readText())
            .getJSONObject("model"))!!
        val (x, bStart, len) = HeadTest.pair(m, m, centre = false)
        assertTrue(x.size % 2 == 0 && bStart > 1.0 && len > bStart + 1.0)
        assertTrue(x.all { kotlin.math.abs(it) < 1f })
        // 왼쪽만 넣어도 크로스피드로 오른쪽 귀에 소리가 있음
        assertTrue((0 until x.size / 2).any { kotlin.math.abs(x[2 * it + 1]) > 1e-3f })
    }
}
