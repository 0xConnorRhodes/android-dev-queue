package com.connor.devqueuemanager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Dev Queue palette, blue accent. The app follows the system theme
// (isSystemInDarkTheme in the theme entry point); there is no in-app
// toggle and no persisted override. The Activity pairs whichever scheme
// is active with matching status-bar icon appearance (see MainActivity).

val Blue = Color(0xFF1D4ED8)
val BlueDark = Color(0xFF16307F)
val Background = Color(0xFFF6F7FB)
val Surface = Color(0xFFFFFFFF)
val OnSurface = Color(0xFF171A22)
val OnSurfaceMuted = Color(0xFF69707F)
val Border = Color(0xFFD8DCE5)
val Danger = Color(0xFFB3261E)

// Token-reset warning banner, light + dark equivalents (kept off the
// color scheme so the banner keeps its amber identity in both themes).
private val WarnBgLight = Color(0xFFFDF3D7)
private val WarnBorderLight = Color(0xFFB8860B)
private val WarnTextLight = Color(0xFF7A5A07)
private val WarnBgDark = Color(0xFF332A0E)
private val WarnBorderDark = Color(0xFFC9A227)
private val WarnTextDark = Color(0xFFF0D48A)

@Composable fun warnBg(): Color = if (isSystemInDarkTheme()) WarnBgDark else WarnBgLight
@Composable fun warnBorder(): Color = if (isSystemInDarkTheme()) WarnBorderDark else WarnBorderLight
@Composable fun warnText(): Color = if (isSystemInDarkTheme()) WarnTextDark else WarnTextLight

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

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9DB8F7),
    onPrimary = Color(0xFF0A1A3F),
    primaryContainer = Color(0xFF23408F),
    onPrimaryContainer = Color(0xFFDCE4FB),
    secondary = Color(0xFF9DB8F7),
    background = Color(0xFF101216),
    onBackground = Color(0xFFE4E6ED),
    surface = Color(0xFF171A20),
    onSurface = Color(0xFFE4E6ED),
    surfaceVariant = Color(0xFF23262E),
    onSurfaceVariant = Color(0xFF9AA1AF),
    outline = Color(0xFF3B414D),
    error = Color(0xFFF2B8B5),
)

@Composable
fun DevQueueTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
