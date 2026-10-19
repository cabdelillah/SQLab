package dz.kay.sqlab.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Palette: lab-notebook green with an amber "run" accent.
private val Green900 = Color(0xFF123B32)
private val Green700 = Color(0xFF1C5B4C)
private val Green500 = Color(0xFF2E7D67)
private val Green200 = Color(0xFF9FD5C3)
private val Amber = Color(0xFFF2A541)
private val AmberDark = Color(0xFF9A5B00)
private val Paper = Color(0xFFF6F4EE)
private val Ink = Color(0xFF1B2421)
private val Night = Color(0xFF101614)
private val NightSurface = Color(0xFF172019)

private val LightColors = lightColorScheme(
    primary = Green700, onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE9DF), onPrimaryContainer = Green900,
    secondary = AmberDark, onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE2BC), onSecondaryContainer = Color(0xFF3A2300),
    tertiary = Color(0xFF5A5F99),
    background = Paper, onBackground = Ink,
    surface = Paper, onSurface = Ink,
    surfaceVariant = Color(0xFFE4E7E1), onSurfaceVariant = Color(0xFF434A46),
    surfaceContainer = Color(0xFFEDEEE7), surfaceContainerHigh = Color(0xFFE6E8E1), surfaceContainerLow = Color(0xFFF2F2EC),
    outline = Color(0xFF737A75), outlineVariant = Color(0xFFC6CCC6),
    error = Color(0xFFB3261E),
)

private val DarkColors = darkColorScheme(
    primary = Green200, onPrimary = Green900,
    primaryContainer = Green700, onPrimaryContainer = Color(0xFFCDE9DF),
    secondary = Amber, onSecondary = Color(0xFF3A2300),
    secondaryContainer = Color(0xFF5C3B00), onSecondaryContainer = Color(0xFFFFE2BC),
    tertiary = Color(0xFFBEC2FF),
    background = Night, onBackground = Color(0xFFE1E5E1),
    surface = Night, onSurface = Color(0xFFE1E5E1),
    surfaceVariant = Color(0xFF29322E), onSurfaceVariant = Color(0xFFB9C2BC),
    surfaceContainer = NightSurface, surfaceContainerHigh = Color(0xFF1E2823), surfaceContainerLow = Color(0xFF141B18),
    outline = Color(0xFF85908A), outlineVariant = Color(0xFF3B4540),
    error = Color(0xFFFFB4AB),
)

/** Colors of the code editor. */
@Immutable
data class EditorColors(
    val background: Color,
    val gutter: Color,
    val gutterText: Color,
    val text: Color,
    val keyword: Color,
    val type: Color,
    val function: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val bind: Color,
    val operator: Color,
    val errorLine: Color,
    val warningMark: Color,
    val errorMark: Color,
    val currentLine: Color,
    val match: Color,
)

private val LightEditor = EditorColors(
    background = Color(0xFFFFFFFF), gutter = Color(0xFFF1F2EC), gutterText = Color(0xFF9AA19C),
    text = Ink, keyword = Color(0xFF17695A), type = Color(0xFF2F62A8), function = Color(0xFF9C3D74),
    string = Color(0xFFB0501A), number = Color(0xFF6B47B8), comment = Color(0xFF8A918C), bind = Color(0xFFA06A00),
    operator = Color(0xFF55605A), errorLine = Color(0x22D93025), warningMark = Color(0xFFE09A1A),
    errorMark = Color(0xFFD93025), currentLine = Color(0x0D1C5B4C), match = Color(0x55F2A541),
)

private val DarkEditor = EditorColors(
    background = Color(0xFF0C110F), gutter = Color(0xFF121916), gutterText = Color(0xFF5D6862),
    text = Color(0xFFDDE3DF), keyword = Color(0xFF7FD1B9), type = Color(0xFF8DB7FF), function = Color(0xFFF2A0C8),
    string = Color(0xFFE8B278), number = Color(0xFFC0A9FF), comment = Color(0xFF6E7A73), bind = Color(0xFFF2C46E),
    operator = Color(0xFFA9B4AE), errorLine = Color(0x33FF5A4F), warningMark = Color(0xFFF2B33D),
    errorMark = Color(0xFFFF6B5E), currentLine = Color(0x10FFFFFF), match = Color(0x55F2A541),
)

val LocalEditorColors = staticCompositionLocalOf { LightEditor }

val Mono = FontFamily.Monospace

@Composable
fun SqlabTheme(themeSetting: String, content: @Composable () -> Unit) {
    val dark = when (themeSetting) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val base = Typography()
    val typography = base.copy(
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(letterSpacing = 0.6.sp),
    )
    CompositionLocalProvider(LocalEditorColors provides if (dark) DarkEditor else LightEditor) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, typography = typography, content = content)
    }
}

fun codeStyle(size: Int, color: Color) = TextStyle(fontFamily = Mono, fontSize = size.sp, lineHeight = (size * 1.5).sp, color = color)
