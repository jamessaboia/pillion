package app.pillion.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import app.pillion.core.ThemeMode

private val DarkColors = darkColorScheme(
    primary = Color(0xFF2997FF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF102A47),
    onPrimaryContainer = Color(0xFFC8E4FF),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color(0xFF062033),
    secondaryContainer = Color(0xFF13233A),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = Color(0xFF22C55E),
    onTertiary = Color(0xFF042611),
    background = Color(0xFF090C10),
    onBackground = Color(0xFFF1F5F9),
    surface = Color(0xFF0F141D),
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = Color(0xFF162032),
    onSurfaceVariant = Color(0xFF94A3B8),
    error = Color(0xFFF87171),
    errorContainer = Color(0xFF2B1418),
    onErrorContainer = Color(0xFFFECACA),
    outline = Color(0xFF1E293B),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0B63CE),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9ECFF),
    onPrimaryContainer = Color(0xFF062958),
    secondary = Color(0xFF0284C7),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFF16A34A),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFF4F7FB),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE8EEF6),
    onSurfaceVariant = Color(0xFF475569),
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D),
    outline = Color(0xFFCBD5E1),
)

/** Applies the XMAX Ride color scheme for the chosen [ThemeMode] and a base surface. */
@Composable
internal fun PillionTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, content = content)
    }
}
