package com.ddalkkak.eq.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.engine.Feedback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 설정 맨 아래 '개발자에게' */
@Composable
fun FeedbackCard() {
    var open by remember { mutableStateOf(false) }
    Card {
        ActionRow("로그 보내기…", "소리가 이상하거나 EQ 가 꺼질 때, 기록을 보고 나서 보낼 수 있어요") { open = true }
    }
    if (open) SendLogDialog { open = false }
}

/** 개발자에게 로그 보내기. 내용을 볼 수 있고, '보내기'를 눌러야만 감. 안 되면 파일로 저장 */
@Composable
private fun SendLogDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var withEq by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<Feedback.Report?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf("") }
    LaunchedEffect(withEq) { report = null; report = withContext(Dispatchers.IO) { Feedback.build(ctx.applicationContext, withEq) } }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val r = report
        if (uri != null && r != null) scope.launch {
            err = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(r.zip()) } } }
                .fold({ "파일로 저장했어요" }, { "저장하지 못했어요: ${it.message}" })
        }
    }
    AlertDialog(
        onDismissRequest = { if (!sending) onClose() },
        title = { Text("개발자에게 로그 보내기") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val lock = sending || sent != null
                OutlinedTextField(note, { note = it.take(Feedback.MAX_NOTE) }, Modifier.fillMaxWidth().heightIn(min = 96.dp),
                    enabled = !lock, label = { Text("어떤 문제인가요? (언제 · 어떤 앱에서)") })
                OutlinedTextField(contact, { contact = it.take(Feedback.MAX_CONTACT) }, Modifier.fillMaxWidth(),
                    enabled = !lock, singleLine = true, label = { Text("답장받을 연락처 (안 써도 돼요)") })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("내 EQ 설정도 보내기", fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Switch(withEq, { withEq = it }, enabled = !lock, colors = SwitchDefaults.colors(checkedTrackColor = C.Accent))
                }
                Hint("'보내기'를 누르면 Google 을 거쳐 개발자의 메일로 가요. 기기 이름 · 주소와 PC 연결 암호는 빼지만, 폰 모델과 소리를 낸 앱 이름은 들어가요. 연락처는 답장할 때만 써요.")
                val r = report
                if (r == null) Hint("기록을 모으는 중…") else More("보낼 내용 보기") {
                    for ((n, t) in r.files) {
                        VSpace(6); Text(n, fontSize = 13.sp, color = C.Accent)
                        Text(if (t.length > 6000) "… (앞부분 줄임)\n" + t.takeLast(6000) else t, fontSize = 10.sp, lineHeight = 13.sp, fontFamily = FontFamily.Monospace)
                    }
                }
                sent?.let { VSpace(6); Hint("보냈어요. 고마워요! 접수 번호: $it", C.Text) }
                if (err.isNotEmpty()) {
                    VSpace(6); Hint(err, C.Red)
                    if (r != null) TextButton({ saver.launch(Feedback.fileName()) }) { Text("파일로 저장", color = C.Accent) }
                }
            }
        },
        confirmButton = {
            if (sent == null) TextButton({
                val r = report ?: return@TextButton
                sending = true; err = ""
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { Feedback.send(ctx.applicationContext, r, note, contact) } }
                        .onSuccess { sent = it }
                        .onFailure { err = if (it is Feedback.SendError) it.message.orEmpty() else "보내지 못했어요: ${it.message}" }
                    sending = false
                }
            }, enabled = report != null && !sending) { Text(if (sending) "보내는 중…" else "보내기", color = C.Accent) }
        },
        dismissButton = { TextButton(onClose, enabled = !sending) { Text(if (sent == null) "취소" else "닫기") } },
    )
}
