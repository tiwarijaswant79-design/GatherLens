package com.gatherlens.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Palette: clay #E19D91, sage #A4B399, cream #F1DFC9. Names kept so screens need no changes.
val Ink = Color(0xFFF1DFC9)       // page background (cream)
val Surface1 = Color(0xFFF7EBDC)
val Surface2 = Color(0xFFFDF6EC)  // cards
val Surface3 = Color(0xFFE8D2B8)
val Outline = Color(0xFFD6BC9F)
val Amber = Color(0xFFE19D91)     // clay: fills and highlights
val AmberDeep = Color(0xFFC97F72)
val Teal = Color(0xFFA4B399)      // sage
val TextHi = Color(0xFF3A2C27)
val TextLo = Color(0xFF6E5B51)
val Danger = Color(0xFF9E3B32)
val LiveGreen = Color(0xFF52663F)

private val GatherLensColors = lightColorScheme(
    primary = Color(0xFF9C5347), onPrimary = Surface2,
    primaryContainer = Amber, onPrimaryContainer = TextHi,
    secondary = LiveGreen, onSecondary = Surface2,
    secondaryContainer = Teal, onSecondaryContainer = TextHi,
    tertiary = AmberDeep, onTertiary = TextHi,
    background = Ink, onBackground = TextHi,
    surface = Surface1, onSurface = TextHi,
    surfaceVariant = Surface3, onSurfaceVariant = TextLo,
    outline = Outline, outlineVariant = Outline,
    error = Danger, onError = Surface2,
    surfaceContainer = Surface1, surfaceContainerHigh = Surface2,
    surfaceContainerHighest = Surface3, surfaceContainerLow = Surface1
)

private val base = Typography()
private val GatherLensType = base.copy(
    displaySmall = base.displaySmall.copy(fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold),
    headlineMedium = base.headlineMedium.copy(fontFamily = FontFamily.Serif),
    headlineSmall = base.headlineSmall.copy(fontFamily = FontFamily.Serif),
    titleLarge = base.titleLarge.copy(fontFamily = FontFamily.Serif)
)

private val GatherLensShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp), small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)
)

@Composable
fun GatherLensTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = GatherLensColors, typography = GatherLensType, shapes = GatherLensShapes, content = content)
}
