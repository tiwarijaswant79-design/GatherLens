package com.gatherlens.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF0E0F12)
val Surface1 = Color(0xFF17191F)
val Surface2 = Color(0xFF1F222B)
val Surface3 = Color(0xFF2A2E39)
val Outline = Color(0xFF30343F)
val Amber = Color(0xFFFFB454)
val AmberDeep = Color(0xFFFF8F5E)
val Teal = Color(0xFF5EEAD4)
val TextHi = Color(0xFFF4F1EC)
val TextLo = Color(0xFF9AA0AE)
val Danger = Color(0xFFFF6B6B)
val LiveGreen = Color(0xFF6EE7A8)

private val GatherLensColors = darkColorScheme(
    primary = Amber,
    onPrimary = Ink,
    primaryContainer = Color(0xFF3A2A12),
    onPrimaryContainer = Amber,
    secondary = Teal,
    onSecondary = Ink,
    secondaryContainer = Color(0xFF123230),
    onSecondaryContainer = Teal,
    tertiary = AmberDeep,
    onTertiary = Ink,
    background = Ink,
    onBackground = TextHi,
    surface = Surface1,
    onSurface = TextHi,
    surfaceVariant = Surface2,
    onSurfaceVariant = TextLo,
    outline = Outline,
    outlineVariant = Outline,
    error = Danger,
    onError = Ink,
    surfaceContainer = Surface1,
    surfaceContainerHigh = Surface2,
    surfaceContainerHighest = Surface3,
    surfaceContainerLow = Ink
)

@Composable
fun GatherLensTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = GatherLensColors,
        content = content
    )
}
