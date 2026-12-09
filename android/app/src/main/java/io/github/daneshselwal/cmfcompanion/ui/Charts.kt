package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.daneshselwal.cmfcompanion.data.SleepStageRow
import kotlin.math.cos
import kotlin.math.max

/** Progress ring with content in the middle. */
@Composable
fun Ring(progress: Float, color: Color, size: Dp, stroke: Dp = 14.dp, content: @Composable () -> Unit = {}) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = stroke.toPx()
            val s = Size(this.size.width - w, this.size.height - w)
            val tl = Offset(w / 2, w / 2)
            drawArc(Palette.CardHi, -90f, 360f, false, tl, s, style = Stroke(w, cap = StrokeCap.Round))
            drawArc(color, -90f, 360f * progress.coerceIn(0f, 1f), false, tl, s, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

/**
 * Time series as a line with dots. [points] are (unix seconds, value); x spans [from, to].
 * Gaps longer than [gapSec] break the line.
 */
@Composable
fun TimeChart(
    points: List<Pair<Long, Float>>,
    from: Long,
    to: Long,
    color: Color,
    modifier: Modifier = Modifier.fillMaxWidth().height(140.dp),
    yMin: Float? = null,
    yMax: Float? = null,
    gapSec: Long = 3 * 3600,
) {
    if (points.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("No data yet", color = Palette.Dim, fontSize = 13.sp) }
        return
    }
    val lo = yMin ?: (points.minOf { it.second } - 5f)
    val hi = yMax ?: (points.maxOf { it.second } + 5f)
    Column {
        Canvas(modifier) {
            val span = max(1L, to - from).toFloat()
            val range = max(1f, hi - lo)
            fun x(t: Long) = (t - from) / span * size.width
            fun y(v: Float) = size.height - (v - lo) / range * size.height
            for (i in 0..3) {
                val gy = size.height * i / 3f
                drawLine(Palette.CardHi, Offset(0f, gy), Offset(size.width, gy), 1f)
            }
            val path = Path()
            var prev: Long? = null
            for ((t, v) in points) {
                if (prev == null || t - prev > gapSec) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v))
                prev = t
            }
            drawPath(path, color, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
            if (points.size < 60) points.forEach { (t, v) -> drawCircle(color, 3.5.dp.toPx(), Offset(x(t), y(v))) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("low ${lo.toInt()}", color = Palette.Dim, fontSize = 11.sp)
            Text("high ${hi.toInt()}", color = Palette.Dim, fontSize = 11.sp)
        }
    }
}

/** Simple bar chart with labels underneath; the last bar is highlighted. */
@Composable
fun Bars(values: List<Float>, labels: List<String>, color: Color, goal: Float? = null, modifier: Modifier = Modifier.fillMaxWidth().height(120.dp)) {
    val top = max(values.maxOrNull() ?: 0f, goal ?: 0f).coerceAtLeast(1f)
    Column {
        Canvas(modifier) {
            val n = max(1, values.size)
            val slot = size.width / n
            val bw = slot * 0.55f
            values.forEachIndexed { i, v ->
                val h = v / top * size.height
                drawRoundRect(
                    if (i == values.lastIndex) color else color.copy(alpha = 0.45f),
                    Offset(i * slot + (slot - bw) / 2, size.height - h), Size(bw, h), CornerRadius(bw / 2, bw / 2),
                )
            }
            goal?.let {
                val gy = size.height - it / top * size.height
                drawLine(Palette.Dim, Offset(0f, gy), Offset(size.width, gy), 1.5f)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            labels.forEach { Text(it, Modifier.weight(1f), color = Palette.Dim, fontSize = 11.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
        }
    }
}

fun stageColor(stage: Int): Color = when (stage) {
    1 -> Palette.Deep; 2 -> Palette.Light; 3 -> Palette.Rem; else -> Palette.Awake
}

/** Sleep stages as a stepped timeline (awake on top, deep at the bottom). */
@Composable
fun Hypnogram(stages: List<SleepStageRow>, start: Long, end: Long, modifier: Modifier = Modifier.fillMaxWidth().height(110.dp)) {
    Canvas(modifier) {
        val span = max(1L, end - start).toFloat()
        val rowH = size.height / 4f
        fun level(stage: Int) = when (stage) { 1 -> 3; 2 -> 2; 3 -> 1; else -> 0 }
        for (s in stages) {
            val x0 = (s.ts - start) / span * size.width
            val w = max(2f, s.duration / span * size.width)
            drawRoundRect(stageColor(s.stage), Offset(x0, level(s.stage) * rowH + 2f), Size(w, rowH - 4f), CornerRadius(6f, 6f))
        }
    }
}

/** A GPS route drawn to scale (no map tiles: works offline, sends location nowhere). */
@Composable
fun RouteMap(points: List<Pair<Double, Double>>, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(220.dp)) {
    if (points.size < 2) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("No route recorded", color = Palette.Dim, fontSize = 13.sp) }
        return
    }
    Canvas(modifier) {
        val lat0 = Math.toRadians(points.map { it.first }.average())
        val xs = points.map { it.second * cos(lat0) }
        val ys = points.map { it.first }
        val minX = xs.min(); val maxX = xs.max(); val minY = ys.min(); val maxY = ys.max()
        val scale = minOf(size.width / max(1e-9, maxX - minX), size.height / max(1e-9, maxY - minY)) * 0.9
        val ox = (size.width - (maxX - minX) * scale) / 2
        val oy = (size.height - (maxY - minY) * scale) / 2
        fun px(i: Int) = Offset((ox + (xs[i] - minX) * scale).toFloat(), (size.height - oy - (ys[i] - minY) * scale).toFloat())
        val path = Path().apply { moveTo(px(0).x, px(0).y); for (i in 1 until points.size) lineTo(px(i).x, px(i).y) }
        drawPath(path, color, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(Palette.Steps, 7.dp.toPx(), px(0))
        drawCircle(Palette.Heart, 7.dp.toPx(), px(points.lastIndex))
    }
}

/** Horizontal share bars, e.g. heart-rate zones or sleep stages. */
@Composable
fun ShareBar(label: String, value: String, fraction: Float, color: Color) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Palette.Text, fontSize = 13.sp)
            Text(value, color = Palette.Dim, fontSize = 13.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            drawRoundRect(Palette.CardHi, cornerRadius = CornerRadius(8f, 8f))
            drawRoundRect(color, size = Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = CornerRadius(8f, 8f))
        }
    }
}
