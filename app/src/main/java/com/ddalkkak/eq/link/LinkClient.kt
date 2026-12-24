package com.ddalkkak.eq.link

import android.net.Uri
import com.ddalkkak.eq.model.Pairing
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URL

/**
 * PC 에서 받기 (docs/mobile/protocol.md §2). 같은 와이파이 · 사설 IPv4 로만 요청.
 * 모든 함수는 블로킹 — 코루틴 IO 에서 부를 것.
 */
object LinkClient {
    const val PORT_DISCOVERY = 47810

    /** fromPc: PC 를 찾았는데 PC 가 안 된다고 함 (못 찾은 게 아님) */
    class LinkException(msg: String, val fromPc: Boolean = false) : IOException(msg)

    /** ddeq://pair?v=1&id=..&t=..&p=..&h=ip1,ip2&n=.. → Pairing */
    fun parseQr(text: String): Pairing {
        val u = Uri.parse(text.trim())
        if (u.scheme != "ddeq" || u.host != "pair") throw LinkException("딸깍 EQ 의 QR 이 아니에요")
        val id = u.getQueryParameter("id") ?: throw LinkException("QR 에 PC 정보가 없어요")
        val t = u.getQueryParameter("t") ?: throw LinkException("QR 에 토큰이 없어요")
        val p = u.getQueryParameter("p")?.toIntOrNull() ?: 47811
        val hosts = u.getQueryParameter("h").orEmpty().split(",").filter { it.isNotBlank() }
        return Pairing(id, t, u.getQueryParameter("n").orEmpty(), hosts, p)
    }

    fun isPrivate(host: String): Boolean {
        val p = host.split(".").mapNotNull { it.toIntOrNull() }
        if (p.size != 4) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168)
    }

    private fun get(host: String, port: Int, path: String, token: String, timeoutMs: Int = 2500): ByteArray {
        if (!isPrivate(host)) throw LinkException("사설망 주소가 아니에요: $host")
        val c = URL("http://$host:$port$path").openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = 20000
        c.setRequestProperty("Authorization", "Bearer $token")
        try {
            when (c.responseCode) {
                200 -> return c.inputStream.use { it.readBytes() }
                401 -> throw LinkException("PC 가 거절했어요 — PC 에서 페어링을 초기화했다면 QR 을 다시 찍어 주세요", true)
                403 -> throw LinkException(if (path.startsWith("/v1/remote")) REMOTE_OFF else CLOSED, true)
                else -> throw LinkException("PC 응답 ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    private const val CLOSED = "PC 에서 '폰으로 보정값 보내기' 창을 열어 주세요"
    private const val REMOTE_OFF = "PC 딸깍EQ 의 ⚙ 설정 → 폰 앱 → '폰 리모컨 허용'을 켜 주세요"

    /** 리모컨 (GET · POST /v1/remote): cmd 가 null 이면 상태만. 답은 상태 JSON */
    fun remote(p: Pairing, cmd: JSONObject?): String {
        val h = p.hosts.first()
        if (!isPrivate(h)) throw LinkException("사설망 주소가 아니에요: $h")
        val c = URL("http://$h:${p.port}/v1/remote").openConnection() as HttpURLConnection
        c.connectTimeout = 2000
        c.readTimeout = 4000
        c.setRequestProperty("Authorization", "Bearer ${p.token}")
        try {
            if (cmd != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(cmd.toString().toByteArray(Charsets.UTF_8)) }
            }
            return when (val code = c.responseCode) {
                200 -> c.inputStream.use { String(it.readBytes()) }
                400 -> remote(p, null)                     // 그 사이 없어진 모드 등: 지금 상태로
                401 -> throw LinkException("PC 가 거절했어요 — PC 에서 페어링을 초기화했다면 QR 을 다시 찍어 주세요", true)
                403 -> throw LinkException(REMOTE_OFF, true)
                404 -> throw LinkException("PC 딸깍EQ 를 2.2.0 이상으로 업데이트해 주세요", true)
                else -> throw LinkException("PC 응답 $code")
            }
        } finally {
            c.disconnect()
        }
    }

    fun remoteCover(p: Pairing): ByteArray = get(p.hosts.first(), p.port, "/v1/remote/cover", p.token)

    /** 이 PC 를 찾음: 마지막 주소들 → UDP 찾기. 찾으면 주소가 갱신된 Pairing. */
    fun locate(p: Pairing): Pairing {
        for (h in p.hosts) {
            try {
                val info = JSONObject(String(get(h, p.port, "/v1/info", p.token, 1500)))
                if (info.optString("pc_id") == p.pcId) return p.copy(hosts = listOf(h) + (p.hosts - h))
            } catch (e: LinkException) {
                if (e.message?.startsWith("PC 가 거절") == true) throw e
            } catch (_: IOException) {
            }
        }
        val found = discover(p.pcId) ?: throw LinkException(
            "PC 를 못 찾았어요. PC 에서 '폰으로 보정값 보내기' 창을 열어 두고, 같은 와이파이인지 확인해 주세요")
        return p.copy(hosts = listOf(found.first) + (p.hosts - found.first), port = found.second)
    }

    /** UDP 브로드캐스트 'DDEQ_DISCOVER <id>' → 'DDEQ_HERE <id> <port>' (2초 기다림). */
    fun discover(pcId: String, timeoutMs: Int = 2000): Pair<String, Int>? {
        DatagramSocket().use { s ->
            s.broadcast = true
            s.soTimeout = timeoutMs
            val msg = "DDEQ_DISCOVER $pcId".toByteArray(Charsets.US_ASCII)
            s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), PORT_DISCOVERY))
            val buf = ByteArray(256)
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                val pk = DatagramPacket(buf, buf.size)
                try {
                    s.receive(pk)
                } catch (_: SocketTimeoutException) {
                    return null
                }
                val parts = String(pk.data, 0, pk.length, Charsets.US_ASCII).trim().split(" ")
                val addr = pk.address
                if (parts.size == 3 && parts[0] == "DDEQ_HERE" && parts[1] == pcId && addr is Inet4Address) {
                    val port = parts[2].toIntOrNull() ?: continue
                    return addr.hostAddress!! to port
                }
            }
        }
        return null
    }

    sealed class Upload {
        data class Done(val pairing: Pairing, val name: String, val overwritten: Boolean) : Upload()
        data class Exists(val pairing: Pairing) : Upload()
    }

    /** 폰 프리셋 → PC (POST /v1/upload). 같은 이름이 PC 에 있으면 Exists (overwrite 로 다시 보내면 덮어씀) */
    fun upload(p0: Pairing, preset: JSONObject, overwrite: Boolean, onStep: (String) -> Unit = {}): Upload {
        onStep("PC 찾는 중…")
        val p = locate(p0)
        val h = p.hosts.first()
        if (!isPrivate(h)) throw LinkException("사설망 주소가 아니에요: $h")
        onStep("보내는 중…")
        val c = URL("http://$h:${p.port}/v1/upload" + if (overwrite) "?overwrite=1" else "").openConnection() as HttpURLConnection
        c.connectTimeout = 2500
        c.readTimeout = 10000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer ${p.token}")
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        try {
            c.outputStream.use { it.write(preset.toString().toByteArray(Charsets.UTF_8)) }
            return when (c.responseCode) {
                200 -> JSONObject(c.inputStream.use { String(it.readBytes()) }).let {
                    Upload.Done(p, it.optString("name"), it.optBoolean("overwritten"))
                }
                409 -> Upload.Exists(p)
                401 -> throw LinkException("PC 가 거절했어요 — PC 에서 페어링을 초기화했다면 QR 을 다시 찍어 주세요")
                403 -> throw LinkException(CLOSED, true)
                404, 405 -> throw LinkException("PC 프로그램이 받기를 지원하지 않아요 — PC 프로그램을 최신으로 업데이트해 주세요")
                else -> throw LinkException("PC 응답 ${c.responseCode}: " +
                    runCatching { JSONObject(String(c.errorStream.readBytes())).optString("error") }.getOrDefault(""))
            }
        } finally {
            c.disconnect()
        }
    }

    /**
     * 묶음의 spatial(크로스피드)은 안 씀 — 같은 모델이 앱에 내장돼 있고 앱 설정으로 따로 켬.
     * convolution(IR wav)도 안 받음 — 컨볼루션 모드는 필터로 IR 을 직접 만듦 (Convolver.irFor)
     */
    data class Received(val pairing: Pairing, val info: JSONObject, val bundle: JSONObject)

    /** 찾고 → 묶음 받기. */
    fun fetch(p0: Pairing, onStep: (String) -> Unit = {}): Received {
        onStep("PC 찾는 중…")
        val p = locate(p0)
        val h = p.hosts.first()
        val info = JSONObject(String(get(h, p.port, "/v1/info", p.token)))
        onStep("보정값 받는 중…")
        val bundle = JSONObject(String(get(h, p.port, "/v1/bundle", p.token)))
        return Received(p, info, bundle)
    }
}
