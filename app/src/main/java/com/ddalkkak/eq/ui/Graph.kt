package com.ddalkkak.eq.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ddalkkak.eq.model.Profile
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln

class Curve(val freq: DoubleArray, val db: DoubleArray, val color: Color, val width: Float, val dashed: Boolean, val name: String)

/** 보기 전용 그래프: 측정치 · 타겟 · 예상 보정 결과 · EQ 곡선 (PC 내보내기 탭과 같은 색). */
/** 프로필이 거는 곡선 (PEQ, FIR 이 있으면 그 크기 응답까지, 프리앰프 · FIR 게인 빼고) */
fun wantDb(p: Profile, f: DoubleArray): DoubleArray {
    val fir = com.ddalkkak.eq.engine.AppState.fir(p)
    val peq = if (fir != null && p.firOnly) DoubleArray(f.size) else com.ddalkkak.eq.dsp.Biquad.chainDb(p.filters, f)
    if (fir == null) return peq
    val m = fir.magDb(0, f)
    return DoubleArray(f.size) { peq[it] + m[it] }
}

fun profileCurves(p: Profile): List<Curve> {
    val f = p.graphFreq ?: com.ddalkkak.eq.dsp.geomspace(20.0, 20000.0, 241)
    val out = ArrayList<Curve>()
    p.measurement?.let { out += Curve(f, it, C.Ink, 1.4f, false, "측정치") }
    p.target?.let { out += Curve(f, it, C.Accent, 2f, true, "타겟") }
    val eq = wantDb(p, f)
    p.measurement?.let { m -> out += Curve(f, DoubleArray(f.size) { m[it] + eq[it] }, C.Blue, 2.2f, false, "예상 보정 결과") }
    out += Curve(f, eq, C.Gray, 1.5f, true, if (p.hasFir) "EQ 곡선 (FIR 포함)" else "EQ 곡선")
    if (p.hasChannelEq) {
        // 채널별 필터 · 게인이 있으면 L · R 곡선 (좌우 밸런스는 빼고 채널별로 더한 것만)
        val l = com.ddalkkak.eq.dsp.Biquad.chainDb(p.filtersL, f); val r = com.ddalkkak.eq.dsp.Biquad.chainDb(p.filtersR, f)
        out += Curve(f, DoubleArray(f.size) { eq[it] + l[it] + p.gainL }, C.Orange, 1.4f, false, "EQ L")
        out += Curve(f, DoubleArray(f.size) { eq[it] + r[it] + p.gainR }, C.Green, 1.4f, false, "EQ R")
    }
    return out
}

@Composable
fun FrGraph(curves: List<Curve>, modifier: Modifier = Modifier, span: Double = 45.0) {
    val all = curves.flatMap { c -> c.db.filterIndexed { i, _ -> c.freq[i] in 20.0..20000.0 }.toList() }
    val hi0 = ceil(((all.maxOrNull() ?: 10.0) + 2) / 5) * 5
    // 아주 깊게 깎는 곳(FIR 차단 대역 등)은 아래를 잘라 보여 줌 (위아래 최대 span dB)
    val lo = maxOf(floor(((all.minOrNull() ?: -10.0) - 2) / 5) * 5, hi0 - span)
    val hi = ceil(((all.maxOrNull() ?: 10.0) + 2) / 5) * 5
    val grid = C.Line
    val label = C.Text2.toArgb()
    Canvas(modifier.fillMaxWidth().height(220.dp)) {
        val left = 34.dp.toPx(); val bottom = size.height - 18.dp.toPx(); val top = 4.dp.toPx(); val right = size.width - 4.dp.toPx()
        fun x(f: Double) = (left + (ln(f / 20) / ln(1000.0)) * (right - left)).toFloat()
        fun y(v: Double) = (top + (hi - v.coerceIn(lo, hi)) / (hi - lo) * (bottom - top)).toFloat()
        val paint = Paint().apply { color = label; textSize = 10.sp.toPx(); isAntiAlias = true }
        // 세로 격자
        for (f in listOf(20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 2000.0, 5000.0, 10000.0, 20000.0)) {
            drawLine(grid, Offset(x(f), top), Offset(x(f), bottom), 1f)
            val t = if (f >= 1000) "${(f / 1000).toInt()}k" else f.toInt().toString()
            paint.textAlign = Paint.Align.CENTER
            drawContext.canvas.nativeCanvas.drawText(t, x(f), size.height - 4.dp.toPx(), paint)
        }
        // 가로 격자 (5 또는 10dB)
        val step = if (hi - lo > 40) 10.0 else 5.0
        var v = lo
        while (v <= hi + 1e-9) {
            drawLine(grid, Offset(left, y(v)), Offset(right, y(v)), 1f)
            paint.textAlign = Paint.Align.RIGHT
            drawContext.canvas.nativeCanvas.drawText(v.toInt().toString(), left - 4.dp.toPx(), y(v) + 3.dp.toPx(), paint)
            v += step
        }
        for (c in curves) {
            val path = Path()
            var started = false
            for (i in c.freq.indices) {
                val f = c.freq[i]
                if (f < 20 || f > 20000) continue
                val px = x(f); val py = y(c.db[i].coerceIn(lo, hi))
                if (!started) { path.moveTo(px, py); started = true } else path.lineTo(px, py)
            }
            drawPath(path, c.color, style = Stroke(width = c.width.dp.toPx(),
                pathEffect = if (c.dashed) PathEffect.dashPathEffect(floatArrayOf(10f, 7f)) else null))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Legend(curves: List<Curve>) {
    FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (c in curves) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.color))
                Text(" " + c.name, fontSize = 11.sp, color = C.Text2)
            }
        }
    }
}
