package com.ddalkkak.eq.engine

import com.ddalkkak.eq.dsp.DeepBassSettings
import com.ddalkkak.eq.dsp.TubeSettings
import com.ddalkkak.eq.dsp.Vital
import com.ddalkkak.eq.dsp.VitalSettings

/** DSP 탭에 넣고 뺄 수 있는 것 (차례 = 소리에 걸리는 차례 = 카드 차례). text: '+ DSP 추가' 의 한 줄 설명 (PC 와 같은 말) */
enum class DspKind(val key: String, val title: String, val group: String, val text: String) {
    VITAL("vital", "Vital DSP", "보컬 · 음색", "저음 · 고음 · 넓이를 한꺼번에 또렷하고 풍성하게"),
    DEEPBASS("deepbass", "딥 베이스", "저음", "맨 밑의 저음을 키워요. 저음이 약한 헤드폰 · 이어폰에"),
    TUBE("tube", "딸깍 진공관", "보컬 · 음색", "진공관을 지난 듯 따뜻하고 도톰하게"),
    DEESSER("deesser", "디에서", "보컬 · 음색", "귀를 찌르는 'ㅅ' · 'ㅊ' 소리만 줄여요"),
    SPATIAL("spatial", "크로스피드 · 리버브", "공간", "헤드폰인데 앞에 놓인 스피커로 듣는 것처럼");

    companion object {
        val GROUPS = listOf("저음", "보컬 · 음색", "공간")
    }
}

/**
 * 같이 켜서 겹칠 때 알림 글 (안 겹치면 빈 글, PC dsp_page 의 OVERLAPS · _strong 과 같은 조건). 꺼져 있는 것은 null.
 * Stereo Expander 와 크로스피드는 Vital 카드가 따로 알림 (vitalWarning)
 */
fun dspOverlap(kind: DspKind, vital: VitalSettings?, deep: DeepBassSettings?, tube: TubeSettings?): String {
    val bass = vital != null && vital.bassOn && Vital.bassUpDb(vital) > 2 && deep != null && deep.amount >= 30
    val treble = vital != null && tube != null && tube.clear >= 30 &&
        Vital.responseDb(vital, doubleArrayOf(1000.0, 4000.0, 7000.0, 10000.0)).let { r -> maxOf(r[1], r[2], r[3]) - r[0] > 3 }
    return listOfNotNull(
        if (bass && kind == DspKind.VITAL) "저음이 겹쳐요 — 딥 베이스" else if (bass && kind == DspKind.DEEPBASS) "저음이 겹쳐요 — Vital 의 저음" else null,
        if (treble && kind == DspKind.VITAL) "고음이 겹쳐요 — 딸깍 진공관" else if (treble && kind == DspKind.TUBE) "고음이 겹쳐요 — Vital 의 고음" else null,
    ).joinToString("\n") { "⚠ $it" }
}
