package app.workpulse.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val Navy950 = Color(0xFF070C17)
private val Navy900 = Color(0xFF0B1220)
private val Navy850 = Color(0xFF101A2E)
private val Navy800 = Color(0xFF16233D)
private val Navy700 = Color(0xFF22324F)
private val Slate300 = Color(0xFFCBD5E1)
private val Slate400 = Color(0xFF94A3B8)
private val Teal400 = Color(0xFF2DD4BF)
private val Teal700 = Color(0xFF0F766E)
private val Amber400 = Color(0xFFFBBF24)
private val Rose400 = Color(0xFFFB7185)
private val Sky400 = Color(0xFF38BDF8)

private val Dark = darkColorScheme(
    primary = Teal400, onPrimary = Navy950, primaryContainer = Color(0xFF134E4A), onPrimaryContainer = Color(0xFFCCFBF1),
    secondary = Sky400, onSecondary = Navy950, secondaryContainer = Color(0xFF0C3A55), onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = Amber400, onTertiary = Navy950,
    background = Navy900, onBackground = Color(0xFFE2E8F0),
    surface = Navy900, onSurface = Color(0xFFE2E8F0), surfaceVariant = Navy800, onSurfaceVariant = Slate400,
    surfaceContainerLowest = Navy950, surfaceContainerLow = Navy850, surfaceContainer = Navy850,
    surfaceContainerHigh = Navy800, surfaceContainerHighest = Navy700,
    outline = Color(0xFF334155), outlineVariant = Color(0xFF1E293B),
    error = Rose400, onError = Navy950, errorContainer = Color(0xFF4C1D24), onErrorContainer = Color(0xFFFFE4E6),
)

private val Light = lightColorScheme(
    primary = Teal700, onPrimary = Color.White, primaryContainer = Color(0xFFCCFBF1), onPrimaryContainer = Color(0xFF042F2E),
    secondary = Color(0xFF0369A1), onSecondary = Color.White, secondaryContainer = Color(0xFFE0F2FE), onSecondaryContainer = Color(0xFF082F49),
    tertiary = Color(0xFFB45309), onTertiary = Color.White,
    background = Color(0xFFF6F8FB), onBackground = Color(0xFF0F172A),
    surface = Color(0xFFF6F8FB), onSurface = Color(0xFF0F172A), surfaceVariant = Color(0xFFE2E8F0), onSurfaceVariant = Color(0xFF475569),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF1F5F9), surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = Color(0xFFCBD5E1), outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFBE123C), onError = Color.White, errorContainer = Color(0xFFFFE4E6), onErrorContainer = Color(0xFF4C0519),
)

/** Semantic colours that Material 3 doesn't name. */
@Immutable
data class StatusColors(val ok: Color, val warn: Color, val bad: Color, val muted: Color)

val LocalStatus = staticCompositionLocalOf { StatusColors(Teal400, Amber400, Rose400, Slate400) }

private val AppTypography = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

val Numeric = TextStyle(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp)

@Composable
fun WorkPulseTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val status = if (dark) StatusColors(Teal400, Amber400, Rose400, Slate400)
    else StatusColors(Teal700, Color(0xFFB45309), Color(0xFFBE123C), Color(0xFF64748B))
    androidx.compose.runtime.CompositionLocalProvider(LocalStatus provides status) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppTypography, content = content)
    }
}
