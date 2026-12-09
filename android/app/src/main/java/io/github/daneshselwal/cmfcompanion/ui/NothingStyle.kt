package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Building blocks that follow Nothing X's layout: oval "running track" rings, a two-column grid of
// rounded tiles (title top-left, glyph bottom-left), a large watch picture and a dial-gallery strip.

/** A stadium (running-track) outline starting at the top centre and going clockwise. */
private fun stadium(r: Rect): Path {
    val rad = r.height / 2
    return Path().apply {
        moveTo(r.center.x, r.top)
        lineTo(r.right - rad, r.top)
        arcTo(Rect(r.right - 2 * rad, r.top, r.right, r.bottom), -90f, 180f, false)
        lineTo(r.left + rad, r.bottom)
        arcTo(Rect(r.left, r.top, r.left + 2 * rad, r.bottom), 90f, 180f, false)
        lineTo(r.center.x, r.top)
    }
}

/** Nested oval tracks, outermost first, each filled clockwise from the top by its progress (0..1). */
@Composable
fun TrackRings(rings: List<Pair<Float, Color>>, modifier: Modifier = Modifier.fillMaxWidth().aspectRatio(2f), stroke: Dp = 16.dp) {
    Canvas(modifier) {
        val w = stroke.toPx()
        val gap = w * 0.55f
        rings.forEachIndexed { i, (progress, color) ->
            val inset = w / 2 + i * (w + gap)
            val rect = Rect(inset, inset, size.width - inset, size.height - inset)
            if (rect.height <= w) return@forEachIndexed
            val path = stadium(rect)
            drawPath(path, Palette.CardHi, style = Stroke(w, cap = StrokeCap.Round))
            val p = progress.coerceIn(0f, 1f)
            if (p > 0f) {
                val m = PathMeasure().apply { setPath(path, false) }
                val part = Path()
                m.getSegment(0f, m.length * p, part, true)
                drawPath(part, color, style = Stroke(w, cap = StrokeCap.Round))
            }
        }
    }
}

/** A legend row under the tracks: coloured dot, label, value/goal in dot-matrix digits. */
@Composable
fun TrackLegend(color: Color, label: String, value: String, goal: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(label, Modifier.weight(1f).padding(start = 10.dp), fontSize = 15.sp)
        BigValue("$value/$goal", size = 18.sp)
    }
}

/** Nothing X tile: title and subtitle top-left, free content in the middle, glyph bottom-left. */
@Composable
fun GridTile(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    glyph: String? = null,
    glyphColor: Color = Palette.Text,
    height: Dp = 150.dp,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.height(height).clip(shape).background(Palette.Card)
            .then(if (Palette.isDark) Modifier else Modifier.border(1.dp, Palette.Line, shape))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(14.dp),
    ) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        if (sub != null) Text(sub, color = Palette.Dim, fontSize = 12.sp, maxLines = 2, lineHeight = 15.sp)
        Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.Center) { content?.invoke(this) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (glyph != null) Text(glyph, color = glyphColor, fontSize = 20.sp)
            Spacer(Modifier.weight(1f))
            trailing?.invoke()
        }
    }
}

/** Lay tiles out two per row, like Nothing X. */
@Composable
fun <T> TileGrid(items: List<T>, gap: Dp = 10.dp, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { tile(it, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A drawn watch (strap, bezel, crown) showing [face] or the time, as in Nothing X's device page. */
@Composable
fun WatchPicture(face: ImageBitmap?, timeText: String, modifier: Modifier = Modifier.size(220.dp)) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val s = size.minDimension
            val cx = size.width / 2
            val cy = size.height / 2
            val strapW = s * 0.42f
            val strap = Color(0xFF2B2B2E)
            drawRoundRect(strap, Offset(cx - strapW / 2, 0f), Size(strapW, s * 0.3f), CornerRadius(s * 0.05f))
            drawRoundRect(strap, Offset(cx - strapW / 2, s * 0.7f), Size(strapW, s * 0.3f), CornerRadius(s * 0.05f))
            // crown at 2 o'clock
            drawRoundRect(Color(0xFF6E6E73), Offset(cx + s * 0.37f, cy - s * 0.2f), Size(s * 0.06f, s * 0.08f), CornerRadius(s * 0.015f))
            drawCircle(Color(0xFF8E8E93), s * 0.39f, Offset(cx, cy))   // bezel
            drawCircle(Color(0xFF4A4A4F), s * 0.36f, Offset(cx, cy))
            drawCircle(Color.Black, s * 0.33f, Offset(cx, cy))         // screen
        }
        val screen = Modifier.fillMaxSize(0.66f).clip(CircleShape)
        if (face != null) {
            Image(face, null, screen, contentScale = ContentScale.Crop)
        } else {
            Box(screen.background(Color.Black), contentAlignment = Alignment.Center) {
                Text(timeText, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** Device header: watch picture, name, a short rule and the battery, centred like Nothing X. */
@Composable
fun DeviceHero(name: String, battery: Int?, connected: Boolean, charging: Boolean, face: ImageBitmap?, timeText: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        WatchPicture(face, timeText)
        Spacer(Modifier.height(14.dp))
        Text(name, fontSize = 22.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Box(Modifier.width(40.dp).height(2.dp).background(Palette.Text))
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(if (connected) Palette.Steps else Palette.Dim))
            Spacer(Modifier.width(6.dp))
            Text(
                listOfNotNull(battery?.let { "$it %" }, if (connected) null else "not connected", if (charging) "charging" else null).joinToString(" · "),
                color = Palette.Dim, fontSize = 13.sp,
            )
        }
    }
}

/** "Dial gallery" card: round previews of the faces on the watch; tap to manage them. */
@Composable
fun DialGallery(faces: List<Pair<String, ImageBitmap?>>, currentName: String?, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Palette.Card)
            .then(if (Palette.isDark) Modifier else Modifier.border(1.dp, Palette.Line, shape))
            .clickable(onClick = onOpen).padding(vertical = 14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Dial gallery", fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text("•••", color = Palette.Text, fontSize = 14.sp)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (faces.isEmpty()) Text("Faces appear here once the watch is connected.", color = Palette.Dim, fontSize = 13.sp)
            faces.forEach { (name, img) ->
                Column(Modifier.width(92.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val ring = if (name == currentName) Palette.Accent else Palette.Line
                    Box(Modifier.size(88.dp).clip(CircleShape).border(2.dp, ring, CircleShape).background(Palette.CardHi), contentAlignment = Alignment.Center) {
                        if (img != null) Image(img, name, Modifier.fillMaxSize().padding(3.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                        // A face the watch shipped with (no picture to show): a small black dial with the time
                        else Box(Modifier.fillMaxSize().padding(3.dp).clip(CircleShape).background(androidx.compose.ui.graphics.Color(0xFF111111)), contentAlignment = Alignment.Center) {
                            Text(
                                java.time.LocalTime.now().let { "%02d:%02d".format(it.hour, it.minute) },
                                color = androidx.compose.ui.graphics.Color.White, fontSize = 18.sp,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(if (name.startsWith("Watch face #")) "Built-in" else name, fontSize = 11.sp, color = Palette.Dim, maxLines = 1, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
