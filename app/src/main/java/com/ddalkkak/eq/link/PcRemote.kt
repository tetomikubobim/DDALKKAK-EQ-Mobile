package com.ddalkkak.eq.link

import com.ddalkkak.eq.engine.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException

/** PC 가 알려 준 지금 상태 (PC docs/mobile/protocol.md 2.4). at: 받은 때 (ms, 재생 위치를 이어 가려고) */
data class RemoteState(val now: Now?, val wait: Boolean, val volume: Volume?, val modes: Modes, val at: Long) {
    data class Now(val title: String, val artist: String, val playing: Boolean, val pos: Double, val duration: Double, val rate: Double,
                   val canSeek: Boolean, val canPrev: Boolean, val canNext: Boolean, val canToggle: Boolean, val cover: String,
                   val shuffle: Boolean = false, val canShuffle: Boolean = false,
                   /** off · all · one, repeats = 고를 수 있는 것 (재생 앱마다 다름, 비면 안 됨) */
                   val repeat: String = "off", val repeats: List<String> = emptyList()) {
        /** 반복 단추를 누르면: 끔 → 전체 → 한 곡 → 끔 (되는 것만) */
        val nextRepeat: String? get() = if (repeats.size < 2) null else repeats[(repeats.indexOf(repeat) + 1) % repeats.size]
    }
    data class Volume(val level: Int, val mute: Boolean, val device: String)
    data class Mode(val id: String, val name: String)
    data class Modes(val where: String, val on: String, val list: List<Mode>)

    /** 지금 위치 (초) */
    fun position(nowMs: Long): Double {
        val n = now ?: return 0.0
        val p = n.pos + if (n.playing) (nowMs - at).coerceAtLeast(0) / 1000.0 * n.rate else 0.0
        return if (n.duration > 0) p.coerceIn(0.0, n.duration) else p
    }

    companion object {
        fun parse(o: JSONObject, at: Long): RemoteState {
            val m = o.optJSONObject("modes")
            val l = m?.optJSONArray("list")
            return RemoteState(
                o.optJSONObject("now")?.let {
                    Now(it.optString("title"), it.optString("artist"), it.optBoolean("playing"), it.optDouble("pos", 0.0), it.optDouble("duration", 0.0),
                        it.optDouble("rate", 1.0), it.optBoolean("can_seek"), it.optBoolean("can_prev"), it.optBoolean("can_next"),
                        it.optBoolean("can_toggle"), it.optString("cover"), it.optBoolean("shuffle"), it.optBoolean("can_shuffle"),
                        it.optString("repeat", "off"), it.optJSONArray("repeats").let { a -> (0 until (a?.length() ?: 0)).map { k -> a!!.getString(k) } })
                },
                o.optBoolean("wait"),
                o.optJSONObject("volume")?.let { Volume(it.optInt("level").coerceIn(0, 100), it.optBoolean("mute"), it.optString("device")) },
                Modes(m?.optString("where").orEmpty(), m?.optString("on").orEmpty(),
                    (0 until (l?.length() ?: 0)).map { l!!.getJSONObject(it).let { x -> Mode(x.optString("id"), x.optString("name")) } }), at)
        }
    }
}

/** 폰이 누른 것. key 가 같은 것이 밀려 있으면 마지막 것만 보냄 (볼륨을 끄는 동안) */
data class RemoteCmd(val what: String, val value: Any? = null) {
    val merges: Boolean get() = what == "volume" || what == "seek" || what == "mute" || what == "mode" || what == "shuffle" || what == "repeat"

    companion object {
        /** 밀린 것 정리: 볼륨 · 위치 · 모드는 종류마다 마지막 것만, 재생 단추는 누른 만큼 */
        fun squeeze(l: List<RemoteCmd>): List<RemoteCmd> =
            l.filterIndexed { i, c -> !c.merges || l.drop(i + 1).none { it.what == c.what } }
    }
}

/**
 * PC 리모컨: 화면이 보이는 동안만 1초마다 상태를 묻고, 누른 것을 차례로 보냄.
 * 볼륨은 누르는 즉시 화면에 보이고(미리), PC 값은 잠깐 뒤부터 따름 → 막대가 왔다 갔다 하지 않게
 */
object PcRemote {
    const val STEP = 2                    // 폰 볼륨 버튼 한 번 (%)
    private const val HOLD_MS = 1500L
    private const val PRESS_MS = 1000L    // 재생 앱이 바뀌는 데 걸리는 동안은 누른 대로 보임
    const val NOT_FOUND = "PC 를 못 찾았어요. PC 딸깍EQ 가 켜져 있고 ⚙ 설정 → 폰 앱 → '폰 리모컨 허용'이 켜져 있는지, 같은 와이파이인지 확인해 주세요."

    private val _state = MutableStateFlow<RemoteState?>(null)
    /** null = 아직 · 끊김 (이유는 [error]) */
    val state: StateFlow<RemoteState?> = _state.asStateFlow()
    private val _error = MutableStateFlow("")
    val error: StateFlow<String> = _error.asStateFlow()
    /** 앨범 그림 (이름표, 파일) */
    private val _cover = MutableStateFlow<Pair<String, ByteArray>?>(null)
    val cover: StateFlow<Pair<String, ByteArray>?> = _cover.asStateFlow()

    private var cmds = Channel<RemoteCmd>(Channel.UNLIMITED)
    @Volatile private var volumeAt = 0L
    @Volatile private var pressAt = 0L
    /** 지금 도는 run() (null = 화면이 안 보임 · 꺼 둠 → 볼륨 버튼은 폰 것) */
    @Volatile private var active: Any? = null

    private fun ms() = System.nanoTime() / 1_000_000

    private fun send(what: String, value: Any? = null) { if (_state.value != null) cmds.trySend(RemoteCmd(what, value)) }
    fun prev() = send("prev")
    fun next() = send("next")
    fun toggle() {
        val s = _state.value ?: return
        val n = s.now ?: return
        val t = ms()
        pressAt = t
        _state.value = s.copy(now = n.copy(playing = !n.playing, pos = s.position(t)), at = t)
        send("toggle")
    }
    fun shuffle() {
        val s = _state.value ?: return
        val n = s.now ?: return
        pressAt = ms()
        _state.value = s.copy(now = n.copy(shuffle = !n.shuffle))
        send("shuffle", !n.shuffle)
    }
    fun repeat() {
        val s = _state.value ?: return
        val to = s.now?.nextRepeat ?: return
        pressAt = ms()
        _state.value = s.copy(now = s.now.copy(repeat = to))
        send("repeat", to)
    }
    fun seek(sec: Double) {
        val s = _state.value ?: return
        _state.value = s.copy(now = s.now?.copy(pos = sec), at = ms())
        send("seek", sec)
    }
    fun mode(id: String) {
        val s = _state.value ?: return
        _state.value = s.copy(modes = s.modes.copy(on = id))
        send("mode", id)
    }
    fun mute(on: Boolean) {
        val s = _state.value ?: return
        volumeAt = ms()
        _state.value = s.copy(volume = s.volume?.copy(mute = on))
        send("mute", on)
    }
    fun volume(level: Int) {
        val s = _state.value ?: return
        val v = s.volume ?: return
        val l = level.coerceIn(0, 100)
        volumeAt = ms()
        if (l == v.level && !(v.mute && l > 0)) return
        _state.value = s.copy(volume = v.copy(level = l, mute = v.mute && l == 0))
        send("volume", l)
    }

    /** 폰 볼륨 버튼: 리모컨 화면이 PC 와 이어져 있을 때만 PC 볼륨을 바꿈 (아니면 false → 평소처럼 폰 볼륨) */
    fun volumeKey(up: Boolean): Boolean {
        val v = _state.value?.volume
        if (active == null || v == null) return false
        volume(v.level + if (up) STEP else -STEP)
        return true
    }

    private fun take(o: JSONObject, me: Any) {
        if (active !== me) return            // 답을 기다리는 사이 화면을 나갔거나 껐음
        val t = ms()
        var s = RemoteState.parse(o, t)
        val old = _state.value
        if (t - volumeAt < HOLD_MS && old?.volume != null) s = s.copy(volume = old.volume)
        val was = old?.now
        val now = s.now
        if (t - pressAt < PRESS_MS && was != null && now != null && was.title == now.title)
            s = s.copy(now = now.copy(playing = was.playing, shuffle = was.shuffle, repeat = was.repeat))
        _state.value = s
        _error.value = ""
    }

    /** 화면이 보이는 동안 돎 (취소하면 멈춤) */
    suspend fun run() = coroutineScope {
        val me = Any()
        active = me
        cmds = Channel(Channel.UNLIMITED)
        _error.value = ""
        try { withContext(Dispatchers.IO) { loop(this, me) } } finally { if (active === me) leave() }
    }

    /** 화면을 나가거나 끄는 즉시 (run 은 PC 답을 기다리느라 몇 초 늦게 끝날 수 있음) */
    fun leave() { active = null; _state.value = null }

    private suspend fun loop(scope: CoroutineScope, me: Any) {
        var link: com.ddalkkak.eq.model.Pairing? = null
        var quick = 0                      // 단추를 누른 뒤 몇 번은 자주 (재생 앱이 조금 늦게 바뀜)
        while (true) {
            val paired = AppState.pairing.value ?: return
            try {
                val p = link ?: LinkClient.locate(paired).also { link = it; if (it != paired) AppState.setPairing(it) }
                take(JSONObject(LinkClient.remote(p, null)), me)
                loadCover(scope, p)
                val first = withTimeoutOrNull(if (quick > 0) { quick--; 300L } else 1000L) { cmds.receive() }
                if (first != null) {
                    val l = mutableListOf(first)
                    while (true) l += cmds.tryReceive().getOrNull() ?: break
                    for (c in RemoteCmd.squeeze(l)) {
                        LinkClient.remote(p, JSONObject().put("do", c.what).put("value", c.value ?: JSONObject.NULL))
                        if (c.what != "volume") quick = 4
                    }
                    if (quick > 0) delay(150)
                }
            } catch (e: IOException) {
                // PC 앱을 껐다 켜면 포트 · 주소가 바뀔 수 있어서 다음엔 다시 찾음
                link = null
                if (active !== me) return
                _state.value = null
                _error.value = (e as? LinkClient.LinkException)?.takeIf { it.fromPc }?.message ?: NOT_FOUND
                delay(2000)
            }
        }
    }

    @Volatile private var loading = ""
    private fun loadCover(scope: CoroutineScope, p: com.ddalkkak.eq.model.Pairing) {
        val tag = _state.value?.now?.cover.orEmpty()
        if (tag.isEmpty()) { if (_state.value?.now == null) _cover.value = null; return }
        if (tag == _cover.value?.first || tag == loading) return
        loading = tag
        scope.launch {
            try { _cover.value = tag to LinkClient.remoteCover(p) } catch (_: IOException) { } finally { loading = "" }
        }
    }
}
