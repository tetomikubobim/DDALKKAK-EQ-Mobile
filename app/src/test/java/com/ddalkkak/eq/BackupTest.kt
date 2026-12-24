package com.ddalkkak.eq

import com.ddalkkak.eq.model.Backup
import com.ddalkkak.eq.model.Profile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class BackupTest {
    private fun zip(count: Int, files: Map<String, ByteArray>): ByteArrayInputStream {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            put("manifest.json", JSONObject().put("format", Backup.FORMAT).put("version", 1).put("profiles", count).toString().toByteArray())
            for ((n, b) in files) put(n, b)
        }
        return ByteArrayInputStream(out.toByteArray())
    }
    private fun json(id: String) = Profile(id = id, name = id).toJson().toString().toByteArray()

    /** PC 에서 받은 프로필은 id 에 이름이 들어감 → 한글 · 일본어 이름도 복원돼야 함 */
    @Test fun restoresNonAsciiNames() {
        val ids = listOf(Profile.idFor("pc1", "소니 XM5"), Profile.idFor("pc1", "HD600"), Profile.idFor("pc1", "水月雨 é"), "local_1234abcd")
        val c = Backup.read(zip(4, ids.associate { "profiles/$it.json" to json(it) } + ("fir/${ids[0]}.wav" to ByteArray(8))))
        assertEquals(ids.map { "$it.json" }.toSet(), c.profiles.keys)
        assertEquals(setOf("${ids[0]}.wav"), c.firs.keys)
        assertEquals(0, c.missing)
    }

    /** 경로를 벗어나는 이름은 여전히 무시하고, 빠진 수를 알려 줌. 예전 백업의 ir/ 는 그냥 지나감 */
    @Test fun ignoresUnsafeNamesAndOldIrs() {
        val c = Backup.read(zip(3, mapOf(
            "profiles/a.json" to json("a"), "profiles/..\\b.json" to json("b"), "../c.json" to json("c"), "ir/a_48000.wav" to ByteArray(8))))
        assertEquals(setOf("a.json"), c.profiles.keys)
        assertEquals(2, c.missing)
    }
}
