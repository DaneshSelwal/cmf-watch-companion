package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** App colours. Backed by Compose state, so switching light / dark redraws everything. */
object Palette {
    var isDark by mutableStateOf(false)
        private set
    var Bg by mutableStateOf(Color.White); private set
    var Card by mutableStateOf(Color.White); private set
    var CardHi by mutableStateOf(Color.White); private set
    var Line by mutableStateOf(Color.White); private set
    var Text by mutableStateOf(Color.Black); private set
    var Dim by mutableStateOf(Color.Gray); private set
    var Accent by mutableStateOf(Color.Red); private set
    var OnAccent by mutableStateOf(Color.White); private set
    var Heart by mutableStateOf(Color.Red); private set
    var Spo2 by mutableStateOf(Color.Blue); private set
    var Stress by mutableStateOf(Color.Yellow); private set
    var Steps by mutableStateOf(Color.Green); private set
    var Deep by mutableStateOf(Color.Blue); private set
    var Light by mutableStateOf(Color.Blue); private set
    var Rem by mutableStateOf(Color.Magenta); private set
    var Awake by mutableStateOf(Color.Yellow); private set
    val Zones: List<Color> get() = listOf(Color(0xFF9E9E9E), Spo2, Steps, Stress, Heart)

    init { apply(false) }

    fun apply(dark: Boolean) {
        isDark = dark
        if (dark) {
            Bg = Color(0xFF000000); Card = Color(0xFF141414); CardHi = Color(0xFF222222); Line = Color(0xFF262626)
            Text = Color(0xFFF5F5F5); Dim = Color(0xFF8C8C8C)
            Accent = Color(0xFFFF3B3F); OnAccent = Color.White
            Heart = Color(0xFFFF4D5E); Spo2 = Color(0xFF4DA3FF); Stress = Color(0xFFFFC23D); Steps = Color(0xFF3DDC84)
            Deep = Color(0xFF6B6BE0); Light = Color(0xFF9C9CF2); Rem = Color(0xFFC77DFF); Awake = Color(0xFFFFB347)
        } else {
            // Nothing-style: paper white, black type, one red accent.
            Bg = Color(0xFFF2F2EF); Card = Color(0xFFFFFFFF); CardHi = Color(0xFFEDEDEA); Line = Color(0xFFE3E3DF)
            Text = Color(0xFF111111); Dim = Color(0xFF6E6E6A)
            Accent = Color(0xFFD71921); OnAccent = Color.White
            Heart = Color(0xFFE5484D); Spo2 = Color(0xFF2F7FE0); Stress = Color(0xFFD9940F); Steps = Color(0xFF16955A)
            Deep = Color(0xFF4545C2); Light = Color(0xFF7E7EE0); Rem = Color(0xFF9C4FD9); Awake = Color(0xFFE8892E)
        }
    }
}

@Composable
fun AppTheme(mode: String = "light", content: @Composable () -> Unit) {
    val dark = when (mode) {
        "dark" -> true
        "system" -> isSystemInDarkTheme()
        else -> false
    }
    if (Palette.isDark != dark) Palette.apply(dark)
    val scheme = if (dark) {
        darkColorScheme(
            primary = Palette.Accent, onPrimary = Palette.OnAccent, secondary = Palette.Accent,
            background = Palette.Bg, surface = Palette.Bg, surfaceVariant = Palette.Card,
            onBackground = Palette.Text, onSurface = Palette.Text, onSurfaceVariant = Palette.Dim,
            surfaceContainer = Palette.Card, surfaceContainerHigh = Palette.Card, outline = Palette.Line,
        )
    } else {
        lightColorScheme(
            primary = Palette.Accent, onPrimary = Palette.OnAccent, secondary = Palette.Accent,
            background = Palette.Bg, surface = Palette.Bg, surfaceVariant = Palette.Card,
            onBackground = Palette.Text, onSurface = Palette.Text, onSurfaceVariant = Palette.Dim,
            surfaceContainer = Palette.Card, surfaceContainerHigh = Palette.Card, outline = Palette.Line,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Rounded card used everywhere (hairline border in light mode). */
@Composable
fun Panel(modifier: Modifier = Modifier, decor: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(Palette.Card).then(decor)
            .then(if (Palette.isDark) Modifier else Modifier.border(1.dp, Palette.Line, shape))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier, color = Palette.Dim, fontSize = 11.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)

// ---------------------------------------------------------------- dot-matrix numbers

private val DOTS: Map<Char, List<String>> = mapOf(
    '0' to listOf(".###.", "#...#", "#...#", "#...#", "#...#", "#...#", ".###."),
    '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
    '2' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
    '3' to listOf("####.", "....#", "....#", ".###.", "....#", "....#", "####."),
    '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
    '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
    '6' to listOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
    '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
    '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
    '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
    ':' to listOf(".", "#", "#", ".", "#", "#", "."),
    '.' to listOf(".", ".", ".", ".", ".", ".", "#"),
    ',' to listOf(".", ".", ".", ".", ".", "#", "#"),
    '-' to listOf("...", "...", "...", "###", "...", "...", "..."),
    '%' to listOf("##...", "##..#", "...#.", "..#..", ".#...", "#..##", "...##"),
    '—' to listOf("...", "...", "...", "###", "...", "...", "..."),
    ' ' to listOf("..", "..", "..", "..", "..", "..", ".."),
    '\'' to listOf("#", "#", ".", ".", ".", ".", "."),
    '"' to listOf("#.#", "#.#", "...", "...", "...", "...", "..."),
)

fun dotsSupported(s: String) = s.isNotEmpty() && s.all { it in DOTS }

/** Numbers drawn as round dots on a 5×7 grid — the Nothing look. [height] is the glyph height. */
@Composable
fun DotText(text: String, height: TextUnit, color: Color, modifier: Modifier = Modifier) {
    val cellPx = with(LocalDensity.current) { height.toPx() / 7f }
    val cols = text.sumOf { (DOTS[it]?.first()?.length ?: 5) + 1 } - 1
    val w = with(LocalDensity.current) { (cellPx * cols).toDp() }
    val h = with(LocalDensity.current) { (cellPx * 7).toDp() }
    val off = color.copy(alpha = 0.08f)
    Canvas(modifier.size(w, h)) {
        var x = 0
        for (ch in text) {
            val rows = DOTS[ch] ?: continue
            val gw = rows.first().length
            for (r in rows.indices) for (c in 0 until gw) {
                val on = rows[r][c] == '#'
                if (on || ch.isDigit()) {
                    drawCircle(
                        if (on) color else off, radius = cellPx * 0.42f,
                        center = Offset((x + c) * cellPx + cellPx / 2, r * cellPx + cellPx / 2),
                    )
                }
            }
            x += gw + 1
        }
    }
}

/** Big number with a small unit: dot-matrix when the value is plain digits, text otherwise. */
@Composable
fun BigValue(value: String, unit: String = "", color: Color = Palette.Text, size: TextUnit = 34.sp) {
    Row(verticalAlignment = Alignment.Bottom) {
        if (dotsSupported(value)) {
            DotText(value, (size.value * 0.78f).sp, color, Modifier.padding(bottom = 3.dp))
        } else {
            Text(value, color = color, fontSize = size, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        }
        if (unit.isNotEmpty()) Text(" $unit", color = Palette.Dim, fontSize = 13.sp, modifier = Modifier.padding(bottom = 2.dp))
    }
}

@Composable
fun KeyValue(label: String, value: String, valueColor: Color = Palette.Text) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Palette.Dim, fontSize = 14.sp)
        Text(value, color = valueColor, fontSize = 14.sp)
    }
}

// ---------------------------------------------------------------- menus and small pieces

/** A round tinted badge holding one symbol (menu icons). */
@Composable
fun IconBadge(glyph: String, color: Color, size: androidx.compose.ui.unit.Dp = 38.dp) {
    androidx.compose.foundation.layout.Box(
        Modifier.size(size).clip(androidx.compose.foundation.shape.CircleShape).background(color.copy(alpha = if (Palette.isDark) 0.22f else 0.12f)),
        contentAlignment = Alignment.Center,
    ) { Text(glyph, color = color, fontSize = (size.value * 0.45f).sp, fontWeight = FontWeight.Bold) }
}

/** A titled group of menu rows on one card, separated by hairlines. */
@Composable
fun MenuGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle(title, Modifier.padding(start = 6.dp, top = 6.dp))
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier.fillMaxWidth().clip(shape).background(Palette.Card)
                .then(if (Palette.isDark) Modifier else Modifier.border(1.dp, Palette.Line, shape))
                .padding(vertical = 4.dp),
            content = content,
        )
    }
}

/** One row of a [MenuGroup]: badge, title, one-line summary, chevron. */
@Composable
fun MenuItem(glyph: String, color: Color, title: String, sub: String, last: Boolean = false, badge: String? = null, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBadge(glyph, color)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                Text(sub, color = Palette.Dim, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            badge?.let {
                Text(
                    it, color = Palette.OnAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.Accent).padding(horizontal = 7.dp, vertical = 2.dp),
                )
                androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
            }
            Text("›", color = Palette.Dim, fontSize = 22.sp)
        }
        if (!last) androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().padding(start = 64.dp).height(1.dp).background(Palette.Line),
        )
    }
}

/** Pill-shaped choice chip. */
@Composable
fun Chip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text,
        color = if (selected) Palette.OnAccent else Palette.Text,
        fontSize = 13.sp,
        modifier = modifier.clip(RoundedCornerShape(50))
            .background(if (selected) Palette.Accent else Palette.CardHi)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** Small explanatory text used under settings. */
@Composable
fun Hint(text: String, color: Color = Palette.Dim) = Text(text, color = color, fontSize = 12.sp, lineHeight = 16.sp)

/** Faint dot grid, the Nothing look, drawn behind hero cards. */
fun Modifier.dotGrid(color: Color, step: androidx.compose.ui.unit.Dp = 14.dp): Modifier = this.then(
    Modifier.drawBehind {
        val s = step.toPx()
        var y = s / 2
        while (y < size.height) {
            var x = s / 2
            while (x < size.width) { drawCircle(color, radius = 1.2f * density, center = Offset(x, y)); x += s }
            y += s
        }
    },
)
