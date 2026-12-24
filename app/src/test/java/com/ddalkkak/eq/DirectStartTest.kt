package com.ddalkkak.eq

import com.ddalkkak.eq.engine.DirectStart
import com.ddalkkak.eq.engine.SelfAdb
import com.ddalkkak.eq.ui.directStatus
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey

/** 직접 캡처를 스스로 다시 켜기: 와이파이 구분 · 열쇠 형식 */
class DirectStartTest {
    @Test fun bssid() {
        val on = "mWifiInfo SSID: \"a, BSSID: x\", BSSID: A0:b1:C2:d3:E4:f5, MAC: 02:11:22:33:44:55, IP: /192.168.0.2"
        assertEquals("a0:b1:c2:d3:e4:f5", DirectStart.parseBssid(on))
        assertNull(DirectStart.parseBssid("mWifiInfo SSID: <unknown ssid>, BSSID: <none>, MAC: 02:11:22:33:44:55"))
        assertNull(DirectStart.parseBssid("mWifiInfo SSID: <unknown ssid>, BSSID: 02:00:00:00:00:00, MAC: <none>"))
    }

    @Test fun adbKeyFormat() {
        repeat(3) {
            val k = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val pub = k.public as RSAPublicKey
            val b = ByteBuffer.wrap(SelfAdb.adbPublicKey(pub)).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(524, b.capacity())
            assertEquals(64, b.int)
            val n0 = BigInteger.valueOf(b.int.toLong() and 0xffffffffL)
            val w = BigInteger.ONE.shiftLeft(32)
            assertEquals(w - BigInteger.ONE, (pub.modulus * n0).mod(w))             // n · n0inv = -1 (mod 2^32)
            fun num() = ByteArray(256).also { b.get(it) }.reversedArray().let { BigInteger(1, it) }
            assertEquals(pub.modulus, num())
            assertEquals(BigInteger.TWO.pow(4096).mod(pub.modulus), num())
            assertEquals(65537, b.int)
            val c = SelfAdb.cert(k)
            c.verify(k.public)
            assertArrayEquals(k.public.encoded, c.publicKey.encoded)
        }
    }

    @Test fun statusText() {
        assertEquals("켜짐 (재부팅하면 꺼져요)", directStatus(DirectStart.State.ON, false, ""))
        assertTrue(directStatus(DirectStart.State.FAILED, true, "이유").endsWith("이유"))
    }
}
