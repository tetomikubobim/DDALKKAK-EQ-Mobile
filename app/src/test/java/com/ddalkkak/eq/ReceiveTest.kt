package com.ddalkkak.eq

import com.ddalkkak.eq.dsp.Filter
import com.ddalkkak.eq.dsp.FilterType
import com.ddalkkak.eq.model.Profile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** PC 에서 다시 받기: 폰에서 더한 것을 남기고, 이름이 비슷한 다른 프로필을 덮어쓰지 않음 */
class ReceiveTest {
    private val bundle = JSONObject(File("src/test/resources/golden_bundle_recipe.json").readText())
        .let { if (it.has("bundle")) it.getJSONObject("bundle") else it }

    @Test fun keepsWhatThePhoneAdded() {
        val first = Profile.fromBundle(bundle, "pc1")
        assertTrue(first.phoneExtras.isEmpty())
        val l = listOf(Filter(FilterType.PK, 1000.0, 3.0, 1.0))
        val old = first.copy(name = "내 이어폰", filtersL = l, gainR = -1.0, firName = "a.wav", firGainDb = -2.0, firRev = 7,
            autoPreamp = false, manualPreamp = -9.0)
        assertEquals(4, old.phoneExtras.size)
        val got = Profile.fromBundle(bundle, "pc1", listOf(old))
        assertEquals("이름을 바꿔도 같은 프로필", old.id, got.id)
        val k = old.keepExtrasIn(got)
        assertEquals("내 이어폰", k.name)
        assertEquals(l, k.filtersL); assertEquals(-1.0, k.gainR, 0.0)
        assertEquals("a.wav", k.firName); assertEquals(-2.0, k.firGainDb, 0.0); assertEquals(7L, k.firRev)
        assertEquals(-9.0, k.preamp, 0.0)
        assertEquals("PC 가 준 값은 받은 그대로", got.filters, k.filters)
        assertEquals(first.pcName, k.pcName)
    }

    /** 폰에서 이름을 안 바꿨으면 PC 이름을 따라감 */
    @Test fun followsPcNameWhenNotRenamed() {
        val a = Profile.fromBundle(bundle, "pc1")
        assertEquals("새 이름", a.keepExtrasIn(a.copy(name = "새 이름", pcName = "새 이름")).name)
    }

    @Test fun similarNamesGetTheirOwnId() {
        fun p(name: String, id: String) = Profile(id = id, name = name, pcId = "pc", pcName = name)
        val a = p("HD 600", Profile.idForReceived(emptyList(), "pc", "HD 600"))
        val idB = Profile.idForReceived(listOf(a), "pc", "HD-600")
        assertNotEquals(a.id, idB)
        val both = listOf(a, p("HD-600", idB))
        assertEquals("다시 받아도 각자 자기 자리", a.id, Profile.idForReceived(both, "pc", "HD 600"))
        assertEquals(idB, Profile.idForReceived(both, "pc", "HD-600"))
        val long1 = "Sennheiser HD 800 S 5128 Harman 2025 MoA Group C1"; val long2 = long1.dropLast(1) + "2"
        val c = p(long1, Profile.idForReceived(emptyList(), "pc", long1))
        assertNotEquals(c.id, Profile.idForReceived(listOf(c), "pc", long2))
    }

    /** v1.3.0 까지 받은 프로필 (pcName 없음) */
    @Test fun oldProfilesKeepTheirId() {
        val id = Profile.idFor("pc", "HD 600")
        val same = Profile(id = id, name = "HD 600", pcId = "pc")
        assertEquals(id, Profile.idForReceived(listOf(same), "pc", "HD 600"))
        assertEquals("폰에서 이름을 바꾼 것", id, Profile.idForReceived(listOf(same.copy(name = "거실용")), "pc", "HD 600"))
        assertNotEquals("이름이 다른 프로필", id, Profile.idForReceived(listOf(same), "pc", "HD-600"))
    }

    @Test fun pcNameIsSaved() {
        val p = Profile.fromBundle(bundle, "pc1")
        assertEquals(p.pcName, Profile.fromJson(JSONObject(p.toJson().toString())).pcName)
        assertNull(Profile.fromJson(JSONObject(Profile(id = "a", name = "a").toJson().toString())).pcName)
    }
}
