package app.secureshare.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.secureshare.data.ThemeMode

/** Veil: true-black OLED dark theme with a single soft lavender accent; matching clean light theme. */
private val Lavender = Color(0xFFB9A6FF)
private val LavenderDeep = Color(0xFF5B45D6)

private val OledDark = darkColorScheme(
    primary = Lavender, onPrimary = Color(0xFF1A1040),
    primaryContainer = Color(0xFF231B3F), onPrimaryContainer = Color(0xFFE6DEFF),
    secondary = Color(0xFF9FE3D4), onSecondary = Color(0xFF00201A),
    secondaryContainer = Color(0xFF101418), onSecondaryContainer = Color(0xFFD7DCE2),
    tertiary = Color(0xFFFFB4D0),
    background = Color.Black, onBackground = Color(0xFFECEBF2),
    surface = Color.Black, onSurface = Color(0xFFECEBF2),
    surfaceVariant = Color(0xFF16161C), onSurfaceVariant = Color(0xFFA5A3B4),
    surfaceContainerLowest = Color.Black, surfaceContainerLow = Color(0xFF09090C),
    surfaceContainer = Color(0xFF0F0F14), surfaceContainerHigh = Color(0xFF16161D), surfaceContainerHighest = Color(0xFF1D1D25),
    outline = Color(0xFF3A3946), outlineVariant = Color(0xFF24232C),
    error = Color(0xFFFF8F87), onError = Color(0xFF410002),
    errorContainer = Color(0xFF2C1214), onErrorContainer = Color(0xFFFFD9D5),
    inverseSurface = Color(0xFFECEBF2), inverseOnSurface = Color(0xFF111116), inversePrimary = LavenderDeep,
)

private val CleanLight = lightColorScheme(
    primary = LavenderDeep, onPrimary = Color.White,
    primaryContainer = Color(0xFFEAE4FF), onPrimaryContainer = Color(0xFF1A1040),
    secondary = Color(0xFF00695C), secondaryContainer = Color(0xFFF1F1F5), onSecondaryContainer = Color(0xFF1B1B21),
    background = Color(0xFFFBFAFE), onBackground = Color(0xFF16161C),
    surface = Color(0xFFFBFAFE), onSurface = Color(0xFF16161C),
    surfaceVariant = Color(0xFFEEEDF3), onSurfaceVariant = Color(0xFF5E5C6B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF6F5FA),
    surfaceContainer = Color(0xFFF1F0F6), surfaceContainerHigh = Color(0xFFEBEAF1), surfaceContainerHighest = Color(0xFFE5E4EC),
    outline = Color(0xFFC9C7D3), outlineVariant = Color(0xFFE2E0EA),
    errorContainer = Color(0xFFFFE6E3), onErrorContainer = Color(0xFF410002),
)

private val VeilType = Typography().let { t ->
    t.copy(
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
    )
}

private val VeilShapes = Shapes(
    small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp),
)

@Composable
fun SecureShareTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    MaterialTheme(colorScheme = if (dark) OledDark else CleanLight, typography = VeilType, shapes = VeilShapes, content = content)
}

val MonoStyle = TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
