package com.ddalkkak.eq.engine

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Base64
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * 앱이 이 폰 자신의 디버깅 서비스(adbd, 127.0.0.1)에 접속해 명령 하나를 실행함.
 * 사용자가 '허용' 창에서 허용한 앱 전용 열쇠를 씀. 열쇠는 백업되지 않는 앱 안쪽 폴더에만 있고 밖으로 안 나감.
 */
object SelfAdb {
    private const val TAG = "SelfAdb"
    private const val HOST = "127.0.0.1"

    private fun keyFile(ctx: Context) = File(ctx.noBackupFilesDir, "adbkey")
    fun hasKey(ctx: Context) = keyFile(ctx).exists()
    fun deleteKey(ctx: Context) { keyFile(ctx).delete() }

    @Synchronized
    private fun keys(ctx: Context): KeyPair {
        val kf = KeyFactory.getInstance("RSA")
        val f = keyFile(ctx)
        if (f.exists()) runCatching {
            val prv = kf.generatePrivate(PKCS8EncodedKeySpec(f.readBytes())) as RSAPrivateCrtKey
            return KeyPair(kf.generatePublic(RSAPublicKeySpec(prv.modulus, prv.publicExponent)), prv)
        }
        val k = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val tmp = File(f.path + ".tmp")
        tmp.writeBytes(k.private.encoded)
        check(tmp.renameTo(f)) { "열쇠를 저장하지 못했어요" }
        return k
    }

    // ----- 최소한의 X.509 (adbd 는 공개키만 봄) -----
    private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
        val b = parts.fold(ByteArray(0)) { x, y -> x + y }
        val n = b.size
        val len = when {
            n < 128 -> byteArrayOf(n.toByte())
            n < 256 -> byteArrayOf(0x81.toByte(), n.toByte())
            else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        }
        return byteArrayOf(tag.toByte()) + len + b
    }

    internal fun cert(k: KeyPair): X509Certificate {
        val sha256Rsa = byteArrayOf(6, 9, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 13, 1, 1, 11)
        val alg = der(0x30, sha256Rsa, byteArrayOf(5, 0))
        val name = der(0x30, der(0x31, der(0x30, byteArrayOf(6, 3, 0x55, 4, 3), der(0x0C, "ddalkkak".toByteArray()))))
        val time = der(0x30, der(0x17, "200101000000Z".toByteArray()), der(0x17, "491231000000Z".toByteArray()))
        val tbs = der(0x30, der(0xA0, byteArrayOf(2, 1, 2)), byteArrayOf(2, 1, 1), alg, name, time, name, k.public.encoded)
        val sig = Signature.getInstance("SHA256withRSA").run { initSign(k.private); update(tbs); sign() }
        return CertificateFactory.getInstance("X.509")
            .generateCertificate(der(0x30, tbs, alg, der(3, byteArrayOf(0), sig)).inputStream()) as X509Certificate
    }

    /** adb 공개키 형식 (안드로이드 libcrypto_utils 의 RSAPublicKey 524바이트): 단어 수 · n0inv · n · R² · e */
    internal fun adbPublicKey(p: RSAPublicKey): ByteArray {
        fun le(x: BigInteger): ByteArray {
            val b = x.toByteArray()                     // 큰 자리부터, 앞에 부호 0 이 붙을 수 있음
            return ByteArray(256) { i -> if (i < b.size) b[b.size - 1 - i] else 0 }
        }
        val w = BigInteger.ONE.shiftLeft(32)
        val n0 = w.subtract(p.modulus.mod(w).modInverse(w))
        return ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(64).putInt(n0.toLong().toInt()).put(le(p.modulus))
            .put(le(BigInteger.ONE.shiftLeft(4096).mod(p.modulus))).putInt(p.publicExponent.toInt()).array()
    }

    // ----- ADB 프로토콜 -----
    private const val CNXN = 0x4e584e43
    private const val AUTH = 0x48545541
    private const val STLS = 0x534c5453
    private const val OPEN = 0x4e45504f
    private const val OKAY = 0x59414b4f
    private const val WRTE = 0x45545257
    private const val CLSE = 0x45534c43
    private const val MAX_DATA = 1 shl 20

    private class Msg(val cmd: Int, val a: Int, val data: ByteArray)

    private class Link(var s: Socket) {
        private var ins = DataInputStream(s.getInputStream())
        fun swap(n: Socket) { s = n; ins = DataInputStream(n.getInputStream()) }
        fun send(cmd: Int, a: Int, b: Int, d: ByteArray = ByteArray(0)) {
            val h = ByteBuffer.allocate(24 + d.size).order(ByteOrder.LITTLE_ENDIAN)
            h.putInt(cmd).putInt(a).putInt(b).putInt(d.size).putInt(d.sumOf { it.toInt() and 0xff }).putInt(cmd.inv()).put(d)
            s.getOutputStream().apply { write(h.array()); flush() }
        }
        fun recv(): Msg {
            val h = ByteArray(24); ins.readFully(h)
            val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            val cmd = b.int; val a = b.int; b.int
            val n = b.int
            if (n < 0 || n > MAX_DATA) throw IOException("이상한 응답")
            val d = ByteArray(n); ins.readFully(d)
            return Msg(cmd, a, d)
        }
    }

    /** 접속해서 명령을 실행하고 출력을 돌려줌. waitSec: 응답(처음 한 번은 '허용' 창)을 기다리는 시간 */
    fun shell(ctx: Context, port: Int, cmd: String, waitSec: Int = 8): String {
        val k = keys(ctx)
        val s = Socket()
        val l: Link
        try {
            s.connect(InetSocketAddress(HOST, port), 3000)
            s.soTimeout = waitSec * 1000
            l = Link(s)
        } catch (e: Exception) { runCatching { s.close() }; throw e }
        try {
            l.send(CNXN, 0x01000001, MAX_DATA, "host::features=shell_v2,cmd\u0000".toByteArray())
            var m = l.recv()
            if (m.cmd == STLS) {                        // 무선 디버깅: 열쇠로 만든 인증서로 TLS
                l.send(STLS, 0x01000000, 0)
                l.swap(tls(s, port, k))
                m = l.recv()
            }
            var tries = 0
            while (m.cmd == AUTH) {
                if (tries++ == 0) {
                    val sha1 = byteArrayOf(0x30, 0x21, 0x30, 9, 6, 5, 0x2B, 0x0E, 3, 2, 0x1A, 5, 0, 4, 0x14)
                    l.send(AUTH, 2, 0, Cipher.getInstance("RSA/ECB/PKCS1Padding").run { init(Cipher.ENCRYPT_MODE, k.private); doFinal(sha1 + m.data) })
                } else if (tries == 2) {                // 모르는 열쇠 → 공개키를 보내면 폰에 'USB 디버깅 허용' 창이 뜸
                    l.send(AUTH, 3, 0, Base64.encodeToString(adbPublicKey(k.public as RSAPublicKey), Base64.NO_WRAP).toByteArray() +
                        " ddalkkak-eq@phone\u0000".toByteArray())
                } else throw IOException("허용하지 않았어요")
                m = l.recv()
            }
            if (m.cmd != CNXN) throw IOException("연결 거절")
            l.send(OPEN, 1, 0, "shell:$cmd\u0000".toByteArray())
            val out = ByteArrayOutputStream()
            while (true) {
                m = l.recv()
                if (m.cmd == WRTE) { out.write(m.data); l.send(OKAY, 1, m.a) } else if (m.cmd == CLSE) break
            }
            return out.toString().trim()
        } finally { runCatching { l.s.close() } }
    }

    private fun tls(s: Socket, port: Int, k: KeyPair): SSLSocket {
        val crt = cert(k)
        val km = object : X509ExtendedKeyManager() {
            override fun getClientAliases(t: String?, i: Array<out Principal>?) = arrayOf("k")
            override fun chooseClientAlias(t: Array<out String>?, i: Array<out Principal>?, s: Socket?) = "k"
            override fun chooseEngineClientAlias(t: Array<out String>?, i: Array<out Principal>?, e: SSLEngine?) = "k"
            override fun getServerAliases(t: String?, i: Array<out Principal>?): Array<String>? = null
            override fun chooseServerAlias(t: String?, i: Array<out Principal>?, s: Socket?): String? = null
            override fun getCertificateChain(a: String?) = arrayOf(crt)
            override fun getPrivateKey(a: String?): PrivateKey = k.private
        }
        // 상대는 이 폰의 adbd (127.0.0.1) 이고 인증서를 매번 새로 만들어서 확인할 것이 없음
        @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(a: Array<out X509Certificate>?, t: String?) {}
            override fun checkServerTrusted(a: Array<out X509Certificate>?, t: String?) {}
            override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
        }
        val ctx = SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(km), arrayOf(tm), null) }
        return (ctx.socketFactory.createSocket(s, HOST, port, true) as SSLSocket).apply { startHandshake() }
    }

    /** 접속되는 무선 디버깅 포트 (방금 껐다 켰으면 옛 포트가 잠깐 남아 있어서 접속해 보고 고름). 못 찾으면 null */
    fun openWirelessPort(ctx: Context, waitSec: Int): Int? {
        val end = android.os.SystemClock.elapsedRealtime() + waitSec * 1000
        while (true) {
            val left = ((end - android.os.SystemClock.elapsedRealtime()) / 1000).toInt()
            if (left <= 0) return null
            val p = wirelessPort(ctx, left) ?: return null
            if (runCatching { Socket().use { it.connect(InetSocketAddress(HOST, p), 1000) } }.isSuccess) return p
            Thread.sleep(1000)
        }
    }

    /** 무선 디버깅 포트: 이 폰이 스스로 알리는 mDNS 에서 (다른 기기 것은 주소로 거름). 못 찾으면 null */
    private fun wirelessPort(ctx: Context, waitSec: Int): Int? {
        val nsd = ctx.getSystemService(NsdManager::class.java)
        val done = CountDownLatch(1)
        var got: Int? = null
        val dl = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String?) {}
            override fun onDiscoveryStopped(t: String?) {}
            override fun onStartDiscoveryFailed(t: String?, e: Int) { Log.w(TAG, "포트 찾기 시작 실패 $e"); done.countDown() }
            override fun onStopDiscoveryFailed(t: String?, e: Int) {}
            override fun onServiceLost(i: NsdServiceInfo?) {}
            override fun onServiceFound(i: NsdServiceInfo) {
                @Suppress("DEPRECATION") runCatching {
                    nsd.resolveService(i, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(i: NsdServiceInfo?, e: Int) {}
                        override fun onServiceResolved(r: NsdServiceInfo) {
                            val host = r.host?.hostAddress?.substringBefore('%') ?: return
                            val mine = runCatching {
                                NetworkInterface.getNetworkInterfaces().toList().flatMap { it.inetAddresses.toList() }
                                    .any { it.hostAddress?.substringBefore('%') == host }
                            }.getOrDefault(false)
                            if (mine) { got = r.port; done.countDown() }
                        }
                    })
                }
            }
        }
        nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, dl)
        done.await(waitSec.toLong(), TimeUnit.SECONDS)
        runCatching { nsd.stopServiceDiscovery(dl) }
        return got
    }
}
