package com.ddalkkak.eq.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.ddalkkak.eq.dsp.Biquad
import com.ddalkkak.eq.dsp.DpModel
import com.ddalkkak.eq.dsp.geomspace
import com.ddalkkak.eq.engine.AppState
import com.ddalkkak.eq.engine.EqEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 처리 단위마다 폰 EQ 가 실제로 내는 응답 (계산) vs PEQ */
class Accuracy(val frameMs: Float, val freqs: DoubleArray, val want: DoubleArray, val got: DoubleArray) {
    private fun err(lo: Double, hi: Double) = freqs.indices.filter { freqs[it] in lo..hi }.maxOfOrNull { abs(got[it] - want[it]) } ?: 0.0
    val bass get() = err(0.0, 200.0)
    val mid get() = err(200.0, 5000.0)
    val high get() = err(5000.0, 30000.0)

    companion object {
        /** 좌우 밸런스·프리앰프 빼고 PEQ 모양만 (입력 게인은 모든 칸에 같게 곱해져서 모양에 영향 없음) */
        fun compute(p: com.ddalkkak.eq.model.Profile, frameMs: Float): Accuracy {
            val lay = DpModel.BandLayout(frameMs)
            val prm = EqEngine.render(p.copy(balance = emptyMap(), balancePc = emptyMap(), pcL = null, pcR = null,
                filtersL = emptyList(), filtersR = emptyList(), gainL = 0.0, gainR = 0.0),
                true, false, false, false, lay, AppState.fir(p))
            val g = DpModel.binGains(prm.cutoffs, prm.bandsL, lay.n, lay.fs)
            val f = geomspace(20.0, 18000.0, 48)
            return Accuracy(frameMs, f, wantDb(p, f), DpModel.response(g, lay.n, lay.fs, f))
        }
    }
}

private val FRAMES = listOf(10f, 20f, 40f, 85f)

/** 실제 지연 (처리 단위 = 2의 거듭제곱 샘플, 48kHz) */
fun realMs(frame: Float): Int = Math.round(DpModel.blockSize(frame, 48000) * 1000f / 48000)

@Composable
fun MeasureDialog(onDismiss: () -> Unit) {
    val profile = AppState.active
    val cur by AppState.dpFrameMs.collectAsState()
    var results by remember { mutableStateOf<List<Accuracy>?>(null) }
    LaunchedEffect(profile) {
        if (profile != null) results = withContext(Dispatchers.Default) { FRAMES.map { Accuracy.compute(profile, it) } }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("EQ 정확도") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (profile == null) { Hint("사용 중인 프로필이 없어요."); return@Column }
                Hint("폰 EQ 엔진(안드로이드 기본 DynamicsProcessing)은 소리를 '처리 단위'로 잘라 주파수 칸마다 게인을 곱해서, " +
                    "칸 간격보다 좁은 변화(특히 저음)는 뭉개져요. 그 동작을 그대로 계산한 '${profile.name}'의 예상 응답이에요 " +
                    "(좌우 밸런스 제외). 제조사가 엔진을 바꾼 폰이면 다를 수 있어요. 완전히 같아야 하면 '컨볼루션' 모드를 쓰세요.")
                VSpace(8)
                val rs = results
                if (rs == null) { Hint("계산 중…"); return@Column }
                val r = rs.firstOrNull { it.frameMs == cur } ?: rs[1]
                val curves = listOf(
                    Curve(r.freqs, r.want, C.Gray, 2f, true, "PEQ (목표)"),
                    Curve(r.freqs, r.got, C.Blue, 2.2f, false, "폰 EQ (${realMs(r.frameMs)}ms)"),
                )
                FrGraph(curves)
                Legend(curves)
                VSpace(8)
                Text("처리 단위별 최대 차이 (저음 · 중음 · 고음)")
                for (a in rs) {
                    val worst = maxOf(a.bass, a.mid, a.high)
                    KeyValue(
                        "${realMs(a.frameMs)}ms" + (if (a.frameMs == cur) " (지금)" else ""),
                        "%.1f · %.1f · %.1f dB".format(a.bass, a.mid, a.high),
                        when { worst <= 0.5 -> C.Green; worst <= 1.5 -> C.Orange; else -> C.Red },
                    )
                }
                Hint("0.5 dB 안쪽이면 귀로는 구분이 어려워요. 처리 단위가 길수록 정확하지만 소리가 그만큼 늦게 나와요 (영상 싱크). " +
                    "설정 → '저음 정확도'에서 바꿔요.")
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("닫기", color = C.Accent) } },
    )
}
