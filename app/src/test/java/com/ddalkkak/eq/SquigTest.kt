package com.ddalkkak.eq

import com.ddalkkak.eq.tune.Squig
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Squiglink 목록 읽기·검색 (PC app/core/squig.py 와 같은 규칙, 네트워크 없이) */
class SquigTest {
    private val sites = JSONArray("""[
      {"name": "Crinacle", "username": "crin", "urlType": "subdomain",
       "dbs": [{"type": "IEMs", "folder": "/"}, {"type": "5128", "folder": "/5128/"}]},
      {"name": "Super Review", "username": "superreview", "urlType": "altDomain", "altDomain": "https://example.com/",
       "dbs": [{"type": "Headphones", "folder": "/headphones/"}]},
      {"name": "Lab", "username": "labby", "urlType": "labFolder", "dbs": [{"type": "Earbuds", "folder": "/"}]},
      {"name": "broken"}
    ]""")

    @Test fun sites() {
        val dbs = Squig.parseSites(sites)
        assertEquals(4, dbs.size)
        assertEquals("https://crin.squig.link/", dbs[0].baseUrl)
        assertEquals("https://crin.squig.link/5128/", dbs[1].baseUrl)
        assertEquals("5128", dbs[1].rig); assertNull(dbs[0].rig)
        assertEquals("https://example.com/headphones/", dbs[2].baseUrl)
        assertEquals("HP", dbs[2].kind)
        assertEquals("https://squig.link/lab/labby/", dbs[3].baseUrl)
        assertEquals("이어버드", dbs[3].kindLabel)
    }

    @Test fun phoneBookAndSearch() {
        val db = Squig.parseSites(sites)[1]
        val book = JSONArray("""[
          {"name": "Moondrop", "phones": [
             {"name": "Blessing 3", "file": "Moondrop Blessing 3"},
             {"name": "Aria", "file": ["Moondrop Aria", "Moondrop Aria Foam"], "suffix": ["", "Foam"]},
             {"name": ["Chu", "Chu II"], "file": ["Chu A", "Chu B"]}]},
          {"name": "Sennheiser", "suffix": "(HP)", "phones": [{"name": "HD 600", "file": "HD600"}]}
        ]""")
        val ph = Squig.parsePhoneBook(db, book)
        assertEquals(6, ph.size)
        assertEquals("Foam", ph[2].variant)
        assertEquals("Chu / Chu II", ph[3].name)
        assertEquals("Chu A", ph[3].variant)                       // suffix 가 없으면 파일 이름이 변형
        assertEquals("Sennheiser (HP)", ph[5].brand)
        assertEquals(listOf("https://crin.squig.link/5128/data/Moondrop%20Blessing%203%20L.txt",
            "https://crin.squig.link/5128/data/Moondrop%20Blessing%203%20R.txt"), ph[0].urls())
        val hits = Squig.search(ph, "moondrop aria")
        assertEquals(listOf("Moondrop Aria", "Moondrop Aria Foam"), hits.map { it.file })
        assertEquals("Moondrop Aria", Squig.search(ph, "aria")[0].file)            // 이름이 같은 게 먼저
        assertTrue(Squig.search(ph, "  ").isEmpty())
        val (sdb, names) = Squig.parseShare("https://crin.squig.link/5128/?share=Moondrop_Aria,HD600", Squig.parseSites(sites))
        assertEquals(db, sdb); assertEquals(listOf("Moondrop Aria", "HD600"), names)
    }

    @Test fun cache() {
        val dir = Files.createTempDirectory("sq").toFile()
        var n = 0
        val c = Squig.Cache(dir) { n++; "x$n".toByteArray() }
        val u = "https://crin.squig.link/data/Moondrop%20Aria%20L.txt"
        assertEquals("x1", String(c.get(u)))
        assertEquals("x1", String(c.get(u)))                       // 하루 안이면 다시 안 받음
        assertEquals(File(dir, "crin.squig.link/data/Moondrop Aria L.txt"), c.pathFor(u))
        val failing = Squig.Cache(dir) { throw Squig.HttpError(500, "x") }
        assertEquals("x1", String(failing.get(u, ttl = 0)))         // 받기 실패 → 오래된 캐시
        dir.deleteRecursively()
    }
}
