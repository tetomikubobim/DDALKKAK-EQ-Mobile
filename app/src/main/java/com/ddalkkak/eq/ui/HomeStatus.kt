package com.ddalkkak.eq.ui

/** 홈의 'EQ' 아래 한 줄: 지금 소리에 실제로 걸리고 있는지 (판단만, 화면·안드로이드와 무관) */
data class HomeState(
    val enabled: Boolean,
    val profile: String?,
    val processing: Boolean = true,
    /** 자동 전환: 지금 프로필이 다른 출력 기기에 연결된 거라 쉼 */
    val paused: Boolean = false,
    val output: String? = null,
    val running: Boolean = true,
    /** 켠 지 좀 됐는데도 서비스가 안 떠 있음 */
    val startFailed: Boolean = false,
    /** 비교에서 원음 쪽을 듣는 중 */
    val original: Boolean = false,
    val mode: String = "session",
    val convRunning: Boolean = false,
    /** 살아 있는 세션 → 앱 ("" = 모름), 그중 EQ 를 붙인 세션 */
    val live: Map<Int, String> = emptyMap(),
    val attached: Set<Int> = emptySet(),
    val playing: Set<String> = emptySet(),
    /** 재생 중인 앱을 알 수 있음 (DUMP 권한). 모르면 playing 이 비어도 멈춘 건지 알 수 없음 */
    val playingKnown: Boolean = false,
    val excluded: Set<String> = emptySet(),
    val noCapture: Set<String> = emptySet(),
    /** 폰이 효과를 거부한 앱 */
    val refused: Set<String> = emptySet(),
    /** 컨볼루션이 돌고 켠 DSP 가 있음 */
    val dsp: Boolean = false,
)

enum class Tone { OFF, OK, WAIT, WARN }

fun homeStatus(s: HomeState, label: (String) -> String = { it }): Pair<String, Tone> {
    fun names(l: Collection<String>) = l.map(label).sorted().let { n -> n.take(2).joinToString(" · ") + if (n.size > 2) " 외 ${n.size - 2}개" else "" }
    when {
        !s.enabled -> return "꺼짐" to Tone.OFF
        s.profile == null -> return "고른 프로필이 없어서 소리를 바꾸지 않아요" to Tone.WARN
        !s.processing -> return "설정에서 '오디오 처리'가 꺼져 있어서 소리를 바꾸지 않아요 (다른 EQ 앱에 양보 중)" to Tone.WARN
        s.paused && s.dsp -> return "DSP 작동 중 — '${s.profile}' 은(는) 다른 기기에 연결된 프로필이라 EQ 는 안 걸려요 (지금 출력: ${s.output ?: "-"})" to Tone.OK
        s.paused -> return "쉬는 중 — '${s.profile}' 은(는) 다른 기기에 연결된 프로필이에요 (지금 출력: ${s.output ?: "-"})" to Tone.WARN
        !s.running -> return if (s.startFailed) "시작하지 못했어요. 껐다가 다시 켜 주세요" to Tone.WARN else "시작하는 중…" to Tone.WAIT
        s.original -> return "원음을 듣는 중이에요 (비교)" to Tone.WARN
    }
    if (s.mode == "global") return if (0 in s.attached) "모든 앱 소리에 적용 중" to Tone.OK
        else "이 폰에서는 전역 모드가 안 걸렸어요. 적용 방식을 '앱 세션'으로 바꿔 보세요" to Tone.WARN

    val apps = s.live.filterKeys { it in s.attached }.values
    val on = s.playing.filter { it in apps }
    // 컨볼루션이라도 캡처가 막힌 앱은 일반 EQ 로 걸림
    val by = when {
        s.mode != "conv" -> ""
        !s.convRunning || (on.isNotEmpty() && on.all { it in s.noCapture }) -> "일반 EQ 로 "
        else -> "컨볼루션으로 "
    }
    if (on.isNotEmpty()) {
        val rest = s.playing - on.toSet()
        val (ex, miss) = rest.partition { it in s.excluded }
        return ("${names(on)}에 ${by}적용 중" + (if (ex.isNotEmpty()) " · ${names(ex)}: 제외한 앱" else "") +
            (if (miss.isNotEmpty() && apps.none { it.isEmpty() }) " · ${names(miss)}: 아직 안 걸림" else "")) to Tone.OK
    }
    if (apps.isNotEmpty() && s.playing.isEmpty() && s.playingKnown && apps.none { it.isEmpty() })
        return "${names(apps.toSet())}에 걸려 있어요 (지금은 멈춤)" to Tone.WAIT
    // 앱 이름이나 재생 상태를 알 수 없는 폰: 붙인 개수로
    if (apps.isNotEmpty() && (s.playing.isEmpty() || apps.any { it.isEmpty() }))
        return "재생 앱 ${apps.size}개에 ${by}적용 중" to Tone.OK
    if (s.playing.isNotEmpty()) return if (s.playing.all { it in s.excluded }) "지금 재생 중인 ${names(s.playing)}: 제외한 앱이라 소리를 바꾸지 않아요" to Tone.WAIT
        else if ((s.playing - s.excluded).all { it in s.refused }) "${names(s.playing - s.excluded)}에는 일반 EQ 를 걸 수 없어요 (지연을 줄여 재생하는 앱일 수 있어요). 설정의 '모든 앱 컨볼루션'을 켜면 걸려요" to Tone.WARN
        else "${names(s.playing - s.excluded)}에 아직 안 걸렸어요. 재생을 한 번 멈췄다 다시 틀어 보세요" to Tone.WARN
    return "켜져 있어요. 음악을 틀면 걸려요" to Tone.WAIT
}
