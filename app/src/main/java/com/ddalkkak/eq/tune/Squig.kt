package com.ddalkkak.eq.tune

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Squiglink 연동 — PC app/core/squig.py 와 같은 규칙.
 * - 사이트 목록: https://squig.link/squigsites.json → DB 마다 data/phone_book.json → data/<file> L.txt / R.txt
 * - 측정 장비는 적혀 있지 않음: 종류나 폴더에 5128 이 있으면 5128, 나머지는 '표시 없음'(대부분 711 계열)
 * - 받은 목록·측정은 앱 캐시 폴더에 (하루). 요청에 사용자 정보는 넣지 않음 (User-Agent 는 앱 이름만)
 * - 측정 파일 받기를 막아 둔 사이트(403/401)는 우회하지 않고 알려 줌
 */
object Squig {
    const val SITES_URL = "https://squig.link/squigsites.json"
    const val USER_AGENT = "DDALKKAK-EQ"
    const val TIMEOUT_MS = 15000
    const val LIST_TTL_MS = 24 * 3600 * 1000L
    val CHANNELS = listOf("L", "R")

    class HttpError(val code: Int, msg: String) : IOException(msg)
    class Blocked(msg: String) : IOException(msg)

    fun httpGet(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = TIMEOUT_MS; c.readTimeout = TIMEOUT_MS
        c.setRequestProperty("User-Agent", USER_AGENT)
        c.instanceFollowRedirects = true
        try {
            val code = c.responseCode
            if (code !in 200..299) throw HttpError(code, "HTTP $code")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    private fun safeName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|]+"), "_").trim(' ', '.').ifEmpty { "_" }

    /** URL → 파일. ttl 안이면 다시 안 받음. 받기 실패하면 오래된 캐시라도 씀 */
    class Cache(val root: File, private val fetch: (String) -> ByteArray = ::httpGet) {
        fun pathFor(url: String): File {
            val u = URI(url)
            val parts = ((u.rawAuthority ?: "") + (u.rawPath ?: "")).split("/").filter { it.isNotEmpty() }
                .map { safeName(URLDecoder.decode(it.replace("+", "%2B"), "UTF-8")) }
            var f = root
            for (p in parts) f = File(f, p)
            return f
        }

        fun get(url: String, ttl: Long? = LIST_TTL_MS): ByteArray {
            val p = pathFor(url)
            if (p.exists() && (ttl == null || System.currentTimeMillis() - p.lastModified() < ttl)) return p.readBytes()
            val data = try { fetch(url) } catch (e: Exception) { if (p.exists()) return p.readBytes(); throw e }
            p.parentFile?.mkdirs()
            p.writeBytes(data)
            return data
        }
    }

    data class DB(val site: String, val username: String, val type: String, val folder: String, val baseUrl: String) {
        val kind: String get() {
            val t = type.lowercase(); val f = folder.lowercase()
            return if ("headphone" in t || "headphone" in f || f.trim('/') in listOf("hp", "over-ear", "overear")) "HP" else "IEM"
        }
        val rig: String? get() = if ("5128" in type || "5128" in folder) "5128" else null
        val kindLabel: String get() = if ("earbud" in type.lowercase()) "이어버드" else if (kind == "HP") "헤드폰" else "이어폰"
        val rigLabel: String get() = rig ?: "표시 없음"
        val label: String get() {
            val extra = folder.trim('/')
            return site + if (extra.isNotEmpty() && extra.lowercase() !in site.lowercase()) " ($extra)" else ""
        }
    }

    fun baseUrl(site: JSONObject, folder: String): String? {
        val f = folder.trim('/').let { if (it.isEmpty()) "/" else "/$it/" }
        val user = site.optString("username", "")
        return when (site.optString("urlType", "subdomain")) {
            "altDomain" -> site.optString("altDomain").takeIf { it.isNotEmpty() }?.trimEnd('/')?.plus(f)
                ?: if (user.isNotEmpty()) "https://$user.squig.link$f" else null
            "root" -> "https://squig.link$f"
            "labFolder" -> if (user.isNotEmpty()) "https://squig.link/lab/$user$f" else null
            else -> if (user.isNotEmpty()) "https://$user.squig.link$f" else null
        }
    }

    fun parseSites(data: Any?): List<DB> {
        val a = data as? JSONArray ?: return emptyList()
        val out = ArrayList<DB>()
        for (i in 0 until a.length()) {
            val s = a.optJSONObject(i) ?: continue
            val dbs = s.optJSONArray("dbs") ?: continue
            for (j in 0 until dbs.length()) {
                val db = dbs.optJSONObject(j) ?: continue
                val folder = db.opt("folder")?.toString() ?: "/"
                val url = baseUrl(s, folder) ?: continue
                out += DB(s.optString("name").ifEmpty { s.optString("username") }, s.optString("username", ""),
                    db.opt("type")?.toString() ?: "", folder, url)
            }
        }
        return out
    }

    fun norm(s: String) = s.lowercase().replace(Regex("[^0-9a-z가-힣]+"), "")

    data class Phone(val db: DB, val brand: String, val name: String, val file: String, val variant: String = "") {
        val key: String = norm("$brand $name $variant $file")
        val title: String get() = "$brand $name".trim()
        private fun q(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        fun urls() = CHANNELS.map { "${db.baseUrl}data/${q("$file $it.txt")}" }
        fun monoUrl() = "${db.baseUrl}data/${q("$file.txt")}"
    }

    private fun strOf(v: Any?): String = when (v) { null, JSONObject.NULL -> ""; else -> v.toString() }

    fun parsePhoneBook(db: DB, data: Any?): List<Phone> {
        val a = data as? JSONArray ?: return emptyList()
        val out = ArrayList<Phone>()
        for (i in 0 until a.length()) {
            val b = a.optJSONObject(i) ?: continue
            val brand = listOf(strOf(b.opt("name")), strOf(b.opt("suffix"))).filter { it.isNotEmpty() }.joinToString(" ").trim()
            val phones = b.optJSONArray("phones") ?: continue
            for (j in 0 until phones.length()) {
                val p = phones.optJSONObject(j) ?: continue
                val fv = p.opt("file") ?: continue
                val files = (fv as? JSONArray)?.let { fa -> List(fa.length()) { strOf(fa.opt(it)) } } ?: listOf(strOf(fv))
                if (files.all { it.isBlank() }) continue
                val sufs = (p.opt("suffix") as? JSONArray)?.let { sa -> List(sa.length()) { strOf(sa.opt(it)) } }
                val prefix = strOf(p.opt("prefix"))
                val rawName = p.opt("name")
                val name = ((rawName as? JSONArray)?.let { na -> List(na.length()) { strOf(na.opt(it)) }.filter { it.isNotEmpty() }.joinToString(" / ") }
                    ?: strOf(rawName)).trim()
                for ((k, f0) in files.withIndex()) {
                    val f = f0.trim()
                    if (f.isEmpty()) continue
                    var v = if (sufs != null && k < sufs.size) sufs[k].trim() else ""
                    if (v.isEmpty() && files.size > 1 && sufs == null)
                        v = if (prefix.isNotEmpty() && f.startsWith(prefix)) f.drop(prefix.length).trim(' ', '-', '_') else f
                    out += Phone(db, brand, name, f, v)
                }
            }
        }
        return out
    }

    /** 검색어의 낱말이 모두 들어간 기기. 이름이 같음 → 검색어로 시작 → 나머지, 같은 등급 안에서는 지금 장비·종류가 먼저 */
    fun search(phones: List<Phone>, query: String, limit: Int = 300, prefer: Pair<String, String>? = null,
               blocked: Set<String> = emptySet()): List<Phone> {
        val toks = query.split(Regex("\\s+")).map(::norm).filter { it.isNotEmpty() }
        if (toks.isEmpty()) return emptyList()
        val q = toks.joinToString("")
        data class H(val score: Int, val fit: Int, val nlen: Int, val t: String, val v: String, val site: String, val p: Phone)
        val hits = ArrayList<H>()
        for (p in phones) {
            if (!toks.all { it in p.key }) continue
            val t = norm(p.title); val n = norm(p.name)
            val score = if (q == t || q == n) 0 else if (t.startsWith(q) || n.startsWith(q)) 1 else 2
            var fit = 0
            if (prefer != null) fit = (if (p.db.rig != prefer.first) 2 else 0) + (if (p.db.kind != prefer.second) 1 else 0)
            if (p.db.baseUrl in blocked) fit += 4          // 막힌 사이트는 뒤로 (폰 전용 — 받을 수 없어서)
            hits += H(score, fit, n.length, p.title.lowercase(), p.variant.lowercase(), p.db.site, p)
        }
        return hits.sortedWith(compareBy<H>({ it.score }, { it.fit }, { it.nlen }, { it.t }, { it.v }, { it.site }))
            .take(limit).map { it.p }
    }

    /** 공유 링크 (…/?share=Name_A,Name_B) → (DB, 파일 이름들) */
    fun parseShare(url: String, dbs: List<DB>): Pair<DB?, List<String>> {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return null to emptyList()
        if (u.scheme?.startsWith("http") != true) return null to emptyList()
        val names = ArrayList<String>()
        (u.rawQuery ?: "").split("&").filter { it.startsWith("share=") }.forEach { kv ->
            val v = URLDecoder.decode(kv.removePrefix("share="), "UTF-8")
            names += v.split(",").map { it.replace("_", " ").trim() }.filter { it.isNotEmpty() }
        }
        var here = "${u.scheme}://${u.rawAuthority}${u.rawPath ?: ""}"
        if (!here.endsWith("/")) here = here.substringBeforeLast("/") + "/"
        val best = dbs.filter { here.lowercase().startsWith(it.baseUrl.lowercase()) }.maxByOrNull { it.baseUrl.length }
        return best to names
    }

    fun mismatchNotes(db: DB, rig: String, kind: String): List<String> {
        val notes = ArrayList<String>()
        fun ira(w: String) = if (w == "GRAS") "${w}라서" else "${w}이라서"
        if (db.kind != kind) {
            val want = if (kind == "HP") "헤드폰" else "이어폰"
            notes += "이 측정은 ${db.kindLabel} 측정이에요. 지금 종류는 ${ira(want)} 타겟이 안 맞아요 — 종류를 ${if (db.kind == "HP") "헤드폰" else "이어폰"}으로 바꿔 쓰세요."
        } else if ("earbud" in db.type.lowercase()) {
            notes += "이어버드 측정이에요. 이어폰 타겟과 착용 방식이 달라서 결과가 덜 맞을 수 있어요."
        }
        if (db.rig == null) notes += "이 사이트는 측정 장비가 표시돼 있지 않아요 (대부분 711 계열). 지금 장비($rig) 측정이 맞는지 사이트 설명에서 확인하세요 — 장비가 다르면 고역이 크게 틀어져요."
        else if (db.rig != rig) notes += "이 측정은 ${db.rig} 장비예요. 지금 장비는 ${ira(rig)} 타겟이 안 맞아요 — 장비를 ${db.rig}로 바꿔 쓰세요."
        return notes
    }

    /** 고른 기기의 측정 (L, R 순 텍스트). 채널 파일이 없으면 채널 없는 파일 하나 */
    fun download(p: Phone, cache: Cache): List<String> {
        val out = ArrayList<String>(); val errs = ArrayList<String>(); val codes = ArrayList<Int?>()
        for (url in p.urls() + p.monoUrl()) {
            if (out.isNotEmpty() && url == p.monoUrl()) break
            try { out += cache.get(url, ttl = null).toString(Charsets.UTF_8) }
            catch (e: HttpError) { errs += "HTTP ${e.code}"; codes += e.code }
            catch (e: Exception) { errs += (e.message ?: e.javaClass.simpleName); codes += null }
        }
        if (out.isEmpty()) {
            if (codes.isNotEmpty() && codes.all { it == 401 || it == 403 })
                throw Blocked("${p.db.label} 은(는) 측정 파일을 직접 받는 걸 막아 뒀어요 (HTTP ${codes[0]}).")
            throw IOException("측정 파일을 받지 못했어요: " + errs.take(2).joinToString("; "))
        }
        return out
    }

    /** 모든 DB 의 phone_book 을 여러 개 동시에 받아 모음 (앱이 켜져 있는 동안 재사용) */
    class Index(val cache: Cache, private val workers: Int = 8) {
        private val lock = Any()
        private val phonesL = ArrayList<Phone>()
        @Volatile var dbs: List<DB> = emptyList(); private set
        val failed = ArrayList<Pair<DB?, String>>()
        @Volatile var done = 0; private set
        @Volatile var started = false; private set
        @Volatile var finished = false; private set
        @Volatile var version = 0; private set
        private val blockedFile = File(cache.root, "blocked.json")
        val blocked: MutableSet<String> = runCatching {
            JSONArray(blockedFile.readText()).let { a -> MutableList(a.length()) { a.getString(it) } }.toMutableSet()
        }.getOrDefault(HashSet())

        fun markBlocked(db: DB) {
            synchronized(lock) { blocked += db.baseUrl; version++ }
            runCatching { blockedFile.parentFile?.mkdirs(); blockedFile.writeText(JSONArray(blocked.sorted()).toString()) }
        }

        fun start(force: Boolean = false) {
            synchronized(lock) {
                if (started && !force) return
                started = true; finished = false
                phonesL.clear(); failed.clear(); done = 0; version++
            }
            val ttl = if (force) 0L else LIST_TTL_MS
            Thread({ run(ttl) }, "squig-index").apply { isDaemon = true }.start()
        }

        private fun run(ttl: Long) {
            try {
                dbs = parseSites(JSONArray(cache.get(SITES_URL, ttl).toString(Charsets.UTF_8)))
            } catch (e: Exception) {
                synchronized(lock) { failed += null to "사이트 목록: ${e.message}"; finished = true; version++ }
                return
            }
            val pool = Executors.newFixedThreadPool(workers)
            for (db in dbs) pool.execute { one(db, ttl) }
            pool.shutdown()
            pool.awaitTermination(10, TimeUnit.MINUTES)
            synchronized(lock) { finished = true; version++ }
        }

        private fun one(db: DB, ttl: Long) {
            val url = db.baseUrl + "data/phone_book.json"
            var phones: List<Phone> = emptyList(); var err: String? = null
            try {
                val raw = cache.get(url, ttl)
                phones = try { parsePhoneBook(db, JSONArray(raw.toString(Charsets.UTF_8).removePrefix("\uFEFF"))) }
                catch (e: org.json.JSONException) { cache.pathFor(url).delete(); throw e }
            } catch (e: Exception) { err = e.message ?: e.javaClass.simpleName }
            synchronized(lock) {
                phonesL += phones
                if (err != null) failed += db to err
                done++; version++
            }
        }

        fun phones(): List<Phone> = synchronized(lock) { ArrayList(phonesL) }
        /** (받은 DB, 전체 DB, 실패, 끝났나) */
        fun progress() = synchronized(lock) { listOf(done, dbs.size, failed.size, if (finished) 1 else 0) }
    }
}
