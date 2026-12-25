package com.ddalkkak.eq.ui

import android.os.Build
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.DirectStart
import com.ddalkkak.eq.engine.DirectStart.State

/** 지금 상태 한 줄 (홈 · 설정) */
fun directStatus(s: State, setUp: Boolean, error: String): String = when (s) {
    State.NONE -> "꺼짐"
    State.ON -> if (setUp) "켜짐" else "켜짐 (재부팅하면 꺼져요)"
    State.WIFI -> "허용한 와이파이에 연결되면 다시 켜져요"
    State.MUSIC -> "재생을 잠깐 멈추면 다시 켜져요"
    State.BUSY -> "켜는 중… (앱이 한 번 다시 시작돼요)"
    State.FAILED -> "켜지 못했어요" + if (error.isNotEmpty()) " — $error" else ""
}

/** 설정: 모든 앱 컨볼루션 (직접 캡처) — 상태 · 설정하는 법 · 다시 켜기 · 끄기 */
@Composable
fun DirectCard(tick: Int) {
    val ctx = LocalContext.current
    val state by DirectStart.state.collectAsState()
    val error by DirectStart.error.collectAsState()
    var askOff by remember { mutableStateOf(false) }
    LaunchedEffect(tick) { DirectStart.refresh(ctx) }
    val setUp = remember(tick, state) { DirectStart.isSetUp(ctx) }
    Card {
        KeyValue("상태", directStatus(state, setUp, error), when (state) {
            State.ON -> C.Text; State.FAILED -> C.Red; State.NONE, State.BUSY -> C.Text2; else -> C.Orange
        })
        Hint("캡처 동의 없이, 스포티파이처럼 캡처를 막는 앱까지 컨볼루션 · 크로스피드가 걸려요.")
        if (Build.VERSION.SDK_INT < 33) { Hint("안드로이드 13 이상에서만 돼요.", C.Orange); return@Card }
        if (!setUp) More("설정하는 법 (PC 로 한 번)") {
            Hint(listOf(
                "1. 폰을 집 와이파이에 연결하고 개발자 옵션 → 'USB 디버깅'을 켜요",
                "2. 폰을 PC 에 USB 로 연결하고, 화면을 켜 둬요",
                "3. PC 딸깍EQ(2.2.0 이상) → ⚙ 설정 → 폰 앱 → '폰 설정'",
                "4. 폰에 뜨는 허용 창마다 '항상 허용'을 체크하고 허용해요 (처음이면 세 번: PC · 이 앱 · 이 와이파이)",
            ).joinToString("\n"))
        }
        More("알아 둘 점") {
            Hint(listOf(
                "· 이 앱이 이 폰의 디버깅(ADB) 권한을 계속 갖고 있게 돼요. 소리를 받고 이 권한을 다시 켜는 데만 써요",
                "· 재부팅 · 앱 업데이트 뒤에는 허용한 와이파이에서 무선 디버깅을 몇 초 켰다 끄면서 스스로 다시 켜요. 그 전까지는 일반 방식으로 걸려요",
                "· 안 쓴 디버깅 허용이 7일 뒤 지워지지 않게 폰 설정을 바꿔 둬요 (개발자 옵션 'ADB 승인 시간 초과 사용 안 함'). 이 폰에 허용한 PC 들에도 같이 적용되고, 여기서 끄면 되돌려요",
                "· 와이파이 허용은 공유기 신호마다 따로예요 (2.4 / 5GHz, 메시). 새 신호에선 '다시 켜기'를 누르고 한 번 더 허용하면 돼요",
                "· 개발자 옵션은 켜 둬야 해요",
            ).joinToString("\n"))
        }
        if (setUp) Row {
            if (state != State.ON && state != State.BUSY) TextButton({ DirectStart.startNow(ctx) }) { Text("다시 켜기", color = C.Accent) }
            if (state != State.BUSY) TextButton({ askOff = true }) { Text("끄기", color = C.Text2) }
        }
        if (setUp && state == State.MUSIC && !com.ddalkkak.eq.engine.PrivAudio.reachable) Hint("재생 중에 '다시 켜기'를 누르면 앱이 다시 시작되는 1~2초 동안 EQ 가 빠져서 소리가 커질 수 있어요.", C.Orange)
    }
    if (askOff) AlertDialog(
        onDismissRequest = { askOff = false },
        title = { Text("모든 앱 컨볼루션을 끌까요?") },
        text = { Text("이 앱의 디버깅 열쇠를 지우고 바꿔 둔 폰 설정을 되돌려요. 다시 쓰려면 PC 에서 '폰 설정'을 한 번 더 해야 해요.\n\n재생 중이면 음악이 한 번 멈춰요.", fontSize = 14.sp) },
        confirmButton = { TextButton({ askOff = false; DirectStart.disable(ctx) }) { Text("끄기", color = C.Accent) } },
        dismissButton = { TextButton({ askOff = false }) { Text("취소") } },
    )
}

/** PC 의 [폰 설정]이 진행되는 동안 홈 맨 위에: 지금 폰에서 할 일 */
@Composable
fun DirectSetupBanner() {
    val setup by DirectStart.setup.collectAsState()
    val text = when {
        setup == "key" -> "'USB 디버깅을 허용할까요?' 창이 뜨면 '항상 허용'을 체크하고 허용해 주세요"
        setup == "key_ok" -> "앱 열쇠를 등록했어요. 다음 단계를 기다리는 중…"
        setup == "wifi" -> "'이 네트워크에서 무선 디버깅을 허용할까요?' 창이 뜨면 '항상 허용'을 체크하고 허용해 주세요"
        setup.startsWith("fail:") -> "설정을 마치지 못했어요. PC 화면의 안내를 봐 주세요"
        else -> return
    }
    Card {
        Text("PC 에서 폰 설정 중", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Hint(text)
    }
}
