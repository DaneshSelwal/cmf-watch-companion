package io.github.daneshselwal.cmfcompanion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val Bg = Color(0xFF0B0B0B)
    val Card = Color(0xFF171717)
    val CardHi = Color(0xFF222222)
    val Text = Color(0xFFF2F2F2)
    val Dim = Color(0xFF9A9A9A)
    val Accent = Color(0xFFFF6A1A)
    val Heart = Color(0xFFFF4D5E)
    val Spo2 = Color(0xFF4DA3FF)
    val Stress = Color(0xFFFFC23D)
    val Steps = Color(0xFF3DDC84)
    val Deep = Color(0xFF5B5BD6)
    val Light = Color(0xFF8E8EF0)
    val Rem = Color(0xFFC77DFF)
    val Awake = Color(0xFFFFB347)
    val Zones = listOf(Color(0xFF9E9E9E), Color(0xFF4DA3FF), Color(0xFF3DDC84), Color(0xFFFFC23D), Color(0xFFFF4D5E))
}

val AppColors = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color.Black,
    secondary = Palette.Accent,
    background = Palette.Bg,
    surface = Palette.Bg,
    surfaceVariant = Palette.Card,
    onBackground = Palette.Text,
    onSurface = Palette.Text,
    onSurfaceVariant = Palette.Dim,
    surfaceContainer = Palette.Card,
    outline = Color(0xFF3A3A3A),
)

/** Rounded dark card used everywhere. */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Palette.Card).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text.uppercase(), modifier, color = Palette.Dim, fontSize = 12.sp, letterSpacing = 1.5.sp, fontWeight = FontWeight.Medium)

/** Big number in the dot-matrix-ish monospace style, with a small unit. */
@Composable
fun BigValue(value: String, unit: String = "", color: Color = Palette.Text, size: TextUnit = 34.sp) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, color = color, fontSize = size, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
        if (unit.isNotEmpty()) Text(" $unit", color = Palette.Dim, fontSize = 14.sp, modifier = Modifier.padding(bottom = 5.dp))
    }
}

@Composable
fun KeyValue(label: String, value: String, valueColor: Color = Palette.Text) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Palette.Dim, fontSize = 14.sp)
        Text(value, color = valueColor, fontSize = 14.sp)
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = AppColors, content = content)
