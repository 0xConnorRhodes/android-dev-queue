package com.connor.devqueuemanager.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Dev Queue palette, blue accent, light-only (the Activity pairs this
// background with dark status bar icons; see MainActivity).
val Blue = Color(0xFF1D4ED8)
val BlueDark = Color(0xFF16307F)
val Background = Color(0xFFF6F7FB)
val Surface = Color(0xFFFFFFFF)
val OnSurface = Color(0xFF171A22)
val OnSurfaceMuted = Color(0xFF69707F)
val Border = Color(0xFFD8DCE5)
val WarnBg = Color(0xFFFDF3D7)
val WarnBorder = Color(0xFFB8860B)
val WarnText = Color(0xFF7A5A07)
val Danger = Color(0xFFB3261E)

private val LightColors = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE4FB),
    onPrimaryContainer = BlueDark,
    secondary = Blue,
    background = Background,
    onBackground = OnSurface,
    surface = Surface,
    onSurface = OnSurface,
    surfaceVariant = Color(0xFFEDF0F6),
    onSurfaceVariant = OnSurfaceMuted,
    outline = Border,
    error = Danger,
)

@Composable
fun DevQueueTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors, content = content)
}
