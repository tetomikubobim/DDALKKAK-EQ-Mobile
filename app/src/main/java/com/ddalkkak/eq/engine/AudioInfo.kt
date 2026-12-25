package com.ddalkkak.eq.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager

/**
 * '재생 중인 오디오 정보': 앱이 내보내는 소리(샘플레이트·비트·채널) → 실제 출력(샘플레이트·비트·장치), EQ 적용 여부, 블루투스 코덱.
 * 음원 형식(mp3/flac)은 재생 앱이 직접 풀어서 PCM 만 넘기므로 시스템도 모름 → 안 보여 줌.
 * 재생 정보는 DUMP 권한으로 'dumpsys audio' · 'dumpsys media.audio_flinger' 를 읽음.
 */
object AudioInfo {
    data class Output(val name: String, val rate: Int, val halFormat: String, val device: String)

    data class Track(
        val pkg: String, val uid: Int, val session: Int, val state: String,
        val rate: Int, val format: String, val channels: Int, val output: Output?,
    )

    private val FORMATS = mapOf(
        0x1 to "16비트", 0x2 to "8비트", 0x3 to "32비트 정수", 0x4 to "24비트", 0x5 to "32비트 float", 0x6 to "24비트",
    )

    fun formatName(code: Int) = FORMATS[code] ?: "형식 0x${code.toString(16)}"

    private fun deviceName(raw: String): String = when {
        "BLE_HEADSET" in raw || "BLE_SPEAKER" in raw -> "블루투스 LE"
        "BLUETOOTH" in raw -> "블루투스"
        "USB" in raw -> "USB"
        "WIRED" in raw -> "유선"
        "SPEAKER" in raw -> "폰 스피커"
        "Empty" in raw || raw.isBlank() -> "-"
        else -> raw.substringAfter("AUDIO_DEVICE_OUT_").substringBefore(")").ifBlank { raw }
    }

    private val TRACK = Regex(
        """^\s*(?:[A-Z]\d*\s+)?(\d+)\s+(yes|no)\s+(\d+)/\s*(\d+)\s+(\d+)\s+\d+\s+(\S+)\s+0x[0-9a-fA-F]+\s+([0-9a-fA-F]{8})\s+([0-9a-fA-F]{8})\s+(\d+)""")

    /** 'dumpsys media.audio_flinger' → 세션 → (앱 쪽 형식, 출력 스레드). 같은 세션 트랙이 여럿이면 첫 번째 */
    fun parseFlinger(text: String): Map<Int, Triple<Int, Pair<Int, Int>, Output?>> {
        val out = LinkedHashMap<Int, Triple<Int, Pair<Int, Int>, Output?>>()
        var cur: Output? = null
        var inOutput = false
        var name = ""; var rate = 0; var hal = ""; var dev = ""
        for (line in text.lineSequence()) {
            val t = line.trim()
            when {
                t.startsWith("Output thread") -> {
                    inOutput = true; name = t.substringAfter("name ").substringBefore(","); rate = 0; hal = ""; dev = ""; cur = null
                }
                t.startsWith("Input thread") || t.startsWith("MmapPlaybackThread") -> { inOutput = false; cur = null }
                inOutput && t.startsWith("Sample rate:") -> rate = t.substringAfter(":").trim().substringBefore(" ").toIntOrNull() ?: 0
                inOutput && t.startsWith("HAL format:") ->
                    hal = t.substringAfter("0x").substringBefore(" ").toIntOrNull(16)?.let(::formatName) ?: ""
                inOutput && t.startsWith("Output devices:") -> {
                    dev = deviceName(t.substringAfter(":"))
                    cur = Output(name, rate, hal, dev)
                }
                inOutput -> {
                    val m = TRACK.find(line) ?: continue
                    val session = m.groupValues[5].toInt()
                    if (session in out) continue
                    val fmt = m.groupValues[7].toInt(16)
                    val chn = Integer.bitCount(m.groupValues[8].toLong(16).toInt())
                    out[session] = Triple(fmt, m.groupValues[9].toInt() to chn, cur)
                }
            }
        }
        return out
    }

    private val CONFIG = Regex("""u/pid:(\d+)/\d+ state:(\w+) .*?usage=(\w+).*?sessionId:(\d+)""")

    /** 재생 목록의 한 줄. state: idle · started · paused · stopped */
    data class Player(val uid: Int, val state: String, val session: Int)

    /** 'dumpsys audio' 재생 목록 — 음악·영상 재생만 (상태는 모두). 재생 목록이 아예 없는 글이면 null (못 읽음) */
    fun parsePlayers(text: String): List<Player>? {
        if (!text.contains("AudioPlaybackConfiguration") && !text.contains("PlaybackActivityMonitor")) return null
        return text.lineSequence()
            .filter { "AudioPlaybackConfiguration" in it && "SoundPool" !in it }
            .mapNotNull { CONFIG.find(it) }
            .filter { it.groupValues[3] in setOf("USAGE_MEDIA", "USAGE_GAME", "USAGE_UNKNOWN") }
            .map { Player(it.groupValues[1].toInt(), it.groupValues[2], it.groupValues[4].toInt()) }
            .toList()
    }

    /** 'dumpsys audio' 재생 목록 → (uid, 상태, 세션) — 음악·영상 재생(started/paused)만 */
    fun parsePlayback(text: String): List<Triple<Int, String, Int>> = parsePlayers(text).orEmpty()
        .filter { it.state in setOf("started", "paused") && it.uid >= 10000 }
        .map { Triple(it.uid, it.state, it.session) }
        .distinctBy { it.third }

    private val audioService by lazy {
        runCatching { @android.annotation.SuppressLint("PrivateApi", "DiscouragedPrivateApi")
            Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "audio") as android.os.IBinder? }.getOrNull()
    }

    /** 'dumpsys audio' 글 (DUMP 권한). 명령을 새로 띄우지 않고 바로 물어봄 → 새 재생에 EQ 가 더 빨리 걸림. 안 되면 명령으로 */
    fun audioDump(): String {
        audioService?.let { b ->
            runCatching {
                val (r, w) = android.os.ParcelFileDescriptor.createPipe()
                android.os.ParcelFileDescriptor.AutoCloseInputStream(r).use { ins ->
                    w.use { b.dumpAsync(it.fileDescriptor, emptyArray()) }
                    ins.bufferedReader().readText()
                }
            }.getOrNull()?.takeIf { parsePlayers(it) != null }?.let { return it }
        }
        return dumpsys("audio")
    }

    private fun dumpsys(service: String): String = runCatching {
        val p = ProcessBuilder("dumpsys", service).redirectErrorStream(true).start()
        p.inputStream.bufferedReader().readText().also { p.waitFor() }
    }.getOrDefault("")

    fun hasDump(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.DUMP) == PackageManager.PERMISSION_GRANTED

    /** 지금 재생 중(또는 일시정지)인 트랙들. 재생 중인 것 먼저. DUMP 권한 필요 */
    fun tracks(ctx: Context): List<Track> {
        val own = android.os.Process.myUid()
        val fl = parseFlinger(dumpsys("media.audio_flinger"))
        return parsePlayback(audioDump()).filter { it.first != own }.map { (uid, state, s) ->
            val f = fl[s]
            Track(ctx.packageManager.getNameForUid(uid).orEmpty().substringBefore(":"), uid, s, state,
                f?.second?.first ?: 0, f?.first?.let(::formatName) ?: "-", f?.second?.second ?: 0, f?.third)
        }.sortedBy { if (it.state == "started") 0 else 1 }
    }

    // ----- 블루투스 코덱 -----
    // 코덱을 읽는 블루투스 API 는 시스템 앱 전용이라, DUMP 권한으로 'dumpsys bluetooth_manager' 의 A2DP 상태를 읽음.
    // 형식이 기기·버전마다 조금씩 달라서 이름이 붙은 값(codecName · mSampleRate · mBitsPerSample · mCodecSpecific1)만 느슨하게 찾음
    data class Codec(val codec: String, val rate: String, val bits: String, val detail: String)

    private val CODEC_NAME = Regex("""codecName[:=]\s*([A-Za-z0-9_ -]+?)[,}\s]""")
    private val CODEC_TYPE = Regex("""mCodecType[:=]\s*(\d+)""")
    private val SRATE = Regex("""mSampleRate[:=]\s*(?:0x[0-9a-fA-F]+\s*)?\(?(\d{4,6})\)?""")
    private val BITS = Regex("""mBitsPerSample[:=]\s*(?:0x[0-9a-fA-F]+\s*)?\(?(\d{2})\)?""")
    private val SPEC1 = Regex("""mCodecSpecific1[:=]\s*(\d+)""")

    private fun typeName(t: Int) = when (t) {
        0 -> "SBC"; 1 -> "AAC"; 2 -> "aptX"; 3 -> "aptX HD"; 4 -> "LDAC"; 5 -> "LC3"; 6 -> "Opus"
        else -> "기타 (삼성 SSC 등, 코드 $t)"
    }

    /** dumpsys bluetooth_manager 글 → 지금 코덱 (못 찾으면 null). 'mCodecConfig' 뒤 첫 묶음을 봄 */
    fun parseBluetooth(text: String): Codec? {
        val i = text.indexOf("mCodecConfig").takeIf { it >= 0 } ?: text.indexOf("Current Codec").takeIf { it >= 0 } ?: return null
        val chunk = text.substring(i, minOf(text.length, i + 600))
        val name = CODEC_NAME.find(chunk)?.groupValues?.get(1)?.trim()
            ?: CODEC_TYPE.find(chunk)?.groupValues?.get(1)?.toIntOrNull()?.let(::typeName) ?: return null
        val rate = SRATE.find(chunk)?.groupValues?.get(1)?.toIntOrNull()
        val bits = BITS.find(chunk)?.groupValues?.get(1)?.toIntOrNull()
        val spec = SPEC1.find(chunk)?.groupValues?.get(1)?.toLongOrNull()
        val detail = if (name.contains("LDAC", true)) when (spec) {
            1000L -> "990kbps (음질 우선)"; 1001L -> "660kbps (표준)"; 1002L -> "330kbps (연결 우선)"; 1003L -> "자동(ABR)"; else -> ""
        } else ""
        return Codec(name, rate?.let { if (it % 1000 == 0) "${it / 1000}kHz" else "%.1fkHz".format(it / 1000.0) } ?: "-",
            bits?.let { "${it}비트" } ?: "-", detail)
    }

    /** 연결된 블루투스 오디오의 코덱 (DUMP 권한 필요). 없거나 못 읽으면 null */
    fun bluetoothCodec(ctx: Context): Codec? = if (!hasDump(ctx)) null else parseBluetooth(dumpsys("bluetooth_manager"))

    // ----- 충돌할 수 있는 EQ 앱 -----
    private val KNOWN_EQ = listOf(
        "com.maxmpz.equalizer", "com.pittvandewitt.wavelet", "me.timschneeberger.rootlessjamesdsp", "james.dsp",
        "com.pittvandewitt.viperfx", "com.vipercn.viper4android_v2", "com.devdnua.equalizer.free", "com.devdnua.equalizer",
        "com.djit.equalizerplusforandroidfree",
    )

    data class EqApp(val pkg: String, val label: String, val system: Boolean)

    /** 깔려 있는 다른 EQ 앱 ('이퀄라이저' 메뉴를 받는 앱 + 알려진 EQ 앱). 시스템 기본 효과(삼성 등)는 system=true */
    fun otherEqApps(ctx: Context): List<EqApp> {
        val pm = ctx.packageManager
        val pkgs = LinkedHashSet<String>()
        pm.queryIntentActivities(android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL), 0)
            .forEach { pkgs += it.activityInfo.packageName }
        for (p in KNOWN_EQ) if (runCatching { pm.getApplicationInfo(p, 0) }.isSuccess) pkgs += p
        pkgs -= ctx.packageName
        return pkgs.mapNotNull { p ->
            val ai = runCatching { pm.getApplicationInfo(p, 0) }.getOrNull() ?: return@mapNotNull null
            EqApp(p, pm.getApplicationLabel(ai).toString(), ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0)
        }
    }
}
