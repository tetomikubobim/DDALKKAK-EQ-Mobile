package com.ddalkkak.eq

import com.ddalkkak.eq.engine.Feedback
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.ZipInputStream

class FeedbackTest {
    private val report = Feedback.Report("DUMP 권한 없음", linkedMapOf("1_요약.txt" to "요약", "2_기록.txt" to "기록", "3_로그.txt" to "로그", "4_설정.txt" to "{}"))

    /** 접수하는 쪽(PC 저장소 tools/feedback/Code.gs)이 받는 모양 */
    @Test fun matchesReceiver() {
        val d = JSONObject(String(Feedback.body(report, " 소리가 커져요 ", "a@b.kr")))
        assertEquals(1, d.getInt("v")); assertTrue(d.getString("app").startsWith("폰 ")); assertEquals("소리가 커져요", d.getString("note"))
        val names = ArrayList<String>()
        ZipInputStream(java.util.Base64.getDecoder().decode(d.getString("zip")).inputStream()).use { z -> while (true) names += (z.nextEntry ?: break).name }
        assertEquals(report.files.keys.toList(), names)
        assertTrue(names.size <= 10 && names.all { Regex("""^\d_[^/\\]{1,40}\.txt$""").matches(it) })
        assertEquals(Feedback.MAX_NOTE, JSONObject(String(Feedback.body(report, "가".repeat(5000), ""))).getString("note").length)
    }

    @Test fun tooBig() {
        val r = java.util.Random(1); val noise = String(CharArray(3_000_000) { (33 + r.nextInt(90)).toChar() })
        assertThrows(Feedback.SendError::class.java) { Feedback.body(Feedback.Report("", mapOf("3_로그.txt" to noise)), "", "") }
    }

    @Test fun answers() {
        assertEquals("1225-ABC123", Feedback.parseAnswer("""{"ok":true,"id":"1225-ABC123"}"""))
        for (bad in listOf("""{"ok":false,"error":"busy"}""", """{"ok":true}""", "<html>로그인</html>", "")) assertThrows(Feedback.SendError::class.java) { Feedback.parseAnswer(bad) }
        assertTrue(assertThrows(Feedback.SendError::class.java) { Feedback.parseAnswer("""{"ok":false,"error":"busy"}""") }.message!!.contains("내일"))
    }

    @Test fun onlyGoogleAddresses() {
        assertTrue(Feedback.allowed(Feedback.SEND_URL)); assertTrue(Feedback.allowed("https://script.googleusercontent.com/macros/echo?x=1"))
        for (u in listOf("http://script.google.com/x", "https://script.google.com.evil.kr/x", "https://evil.kr/script.google.com", "https://script.google.com@evil.kr/", "아무거나")) assertFalse(u, Feedback.allowed(u))
    }

    @Test fun hidesPrivateThings() {
        val t = Feedback.mask("출력 바뀜: 블루투스 · 홍길동의 버즈 / 54:91:0b:aa:0C:01 / 192.168.0.12 / 1.4.2", listOf("홍길동의 버즈", ""))
        assertEquals("출력 바뀜: 블루투스 · (기기 1) / (주소) / (주소) / 1.4.2", t)
        assertTrue(Feedback.keepLine("12-25 06:45:25.460 I/EqService(27490): attach 897"))
        assertTrue(Feedback.keepLine("12-25 06:45:25.460 E/AndroidRuntime( 2749): FATAL EXCEPTION: main"))
        assertFalse(Feedback.keepLine("12-25 06:45:25.460 D/ConvEngine(27490): 캡처 RMS 0.36640"))
        for (tag in listOf("SelfAdb", "LinkClient", "System.err")) assertFalse(tag, Feedback.keepLine("12-25 06:45:25.460 I/$tag(27490): 비밀"))
    }
}
