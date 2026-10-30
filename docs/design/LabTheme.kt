// SQLab's design language as a drop-in Jetpack Compose (Material 3) theme.
// Copy this file into your app, change the package, and wrap your UI in LabTheme { … }.
// Needs: androidx.compose.material3 and material-icons-core (both come with a new Compose project).
// Works in Compose Multiplatform too (no Android-only APIs).
package com.example.ui.theme

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ====================================================================== palette

// A lab notebook: deep green ink on warm paper, with an amber accent for the one action that matters.
object LabPalette {
    val Green900 = Color(0xFF123B32)
    val Green700 = Color(0xFF1C5B4C)   // primary (light)
    val Green500 = Color(0xFF2E7D67)
    val Green200 = Color(0xFF9FD5C3)   // primary (dark)
    val Mint100 = Color(0xFFCDE9DF)    // primary container (light)
    val Amber = Color(0xFFF2A541)      // accent (dark)
    val AmberDark = Color(0xFF9A5B00)  // accent (light)
    val AmberLight = Color(0xFFFFE2BC)
    val Indigo = Color(0xFF5A5F99)     // tertiary: tips and secondary information (light)
    val IndigoLight = Color(0xFFBEC2FF)
    val Paper = Color(0xFFF6F4EE)      // light background
    val Ink = Color(0xFF1B2421)        // light text
    val Night = Color(0xFF101614)      // dark background
    val NightSurface = Color(0xFF172019)
    val Mist = Color(0xFFE1E5E1)       // dark text
}

val LabLightColors: ColorScheme = lightColorScheme(
    primary = LabPalette.Green700, onPrimary = Color.White,
    primaryContainer = LabPalette.Mint100, onPrimaryContainer = LabPalette.Green900,
    secondary = LabPalette.AmberDark, onSecondary = Color.White,
    secondaryContainer = LabPalette.AmberLight, onSecondaryContainer = Color(0xFF3A2300),
    tertiary = LabPalette.Indigo, onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE0E0FF), onTertiaryContainer = Color(0xFF14174A),
    background = LabPalette.Paper, onBackground = LabPalette.Ink,
    surface = LabPalette.Paper, onSurface = LabPalette.Ink,
    surfaceVariant = Color(0xFFE4E7E1), onSurfaceVariant = Color(0xFF434A46),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF2F2EC), surfaceContainer = Color(0xFFEDEEE7),
    surfaceContainerHigh = Color(0xFFE6E8E1), surfaceContainerHighest = Color(0xFFDFE2DB),
    outline = Color(0xFF737A75), outlineVariant = Color(0xFFC6CCC6),
    error = Color(0xFFB3261E), onError = Color.White, errorContainer = Color(0xFFF9DEDC), onErrorContainer = Color(0xFF410E0B),
)

val LabDarkColors: ColorScheme = darkColorScheme(
    primary = LabPalette.Green200, onPrimary = LabPalette.Green900,
    primaryContainer = LabPalette.Green700, onPrimaryContainer = LabPalette.Mint100,
    secondary = LabPalette.Amber, onSecondary = Color(0xFF3A2300),
    secondaryContainer = Color(0xFF5C3B00), onSecondaryContainer = LabPalette.AmberLight,
    tertiary = LabPalette.IndigoLight, onTertiary = Color(0xFF242868),
    tertiaryContainer = Color(0xFF3B3F7E), onTertiaryContainer = Color(0xFFE0E0FF),
    background = LabPalette.Night, onBackground = LabPalette.Mist,
    surface = LabPalette.Night, onSurface = LabPalette.Mist,
    surfaceVariant = Color(0xFF29322E), onSurfaceVariant = Color(0xFFB9C2BC),
    surfaceContainerLowest = Color(0xFF0C110F), surfaceContainerLow = Color(0xFF141B18), surfaceContainer = LabPalette.NightSurface,
    surfaceContainerHigh = Color(0xFF1E2823), surfaceContainerHighest = Color(0xFF29322E),
    outline = Color(0xFF85908A), outlineVariant = Color(0xFF3B4540),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

// ====================================================================== extra colors

/** Status colors Material doesn't name: success, warning, and the tint behind a tip. */
@Immutable
data class LabStatusColors(val success: Color, val onSuccess: Color, val warning: Color, val onWarning: Color, val tipBackground: Color)

private val LightStatus = LabStatusColors(Color(0xFF2E7D32), Color.White, Color(0xFF9A5B00), Color.White, Color(0x1A5A5F99))
private val DarkStatus = LabStatusColors(Color(0xFF81C995), Color(0xFF0B3A17), Color(0xFFF2B33D), Color(0xFF3A2300), Color(0x1ABEC2FF))

/** Colors for code (an editor, a log, a snippet). Same roles in light and dark. */
@Immutable
data class LabCodeColors(
    val background: Color, val gutter: Color, val gutterText: Color, val text: Color,
    val keyword: Color, val type: Color, val function: Color, val string: Color, val number: Color,
    val comment: Color, val variable: Color, val operator: Color,
    val currentLine: Color, val match: Color, val errorLine: Color, val errorMark: Color, val warningMark: Color,
)

private val LightCode = LabCodeColors(
    background = Color.White, gutter = Color(0xFFF1F2EC), gutterText = Color(0xFF9AA19C), text = LabPalette.Ink,
    keyword = Color(0xFF17695A), type = Color(0xFF2F62A8), function = Color(0xFF9C3D74), string = Color(0xFFB0501A),
    number = Color(0xFF6B47B8), comment = Color(0xFF8A918C), variable = Color(0xFFA06A00), operator = Color(0xFF55605A),
    currentLine = Color(0x0D1C5B4C), match = Color(0x55F2A541), errorLine = Color(0x22D93025), errorMark = Color(0xFFD93025), warningMark = Color(0xFFE09A1A),
)

private val DarkCode = LabCodeColors(
    background = Color(0xFF0C110F), gutter = Color(0xFF121916), gutterText = Color(0xFF5D6862), text = Color(0xFFDDE3DF),
    keyword = Color(0xFF7FD1B9), type = Color(0xFF8DB7FF), function = Color(0xFFF2A0C8), string = Color(0xFFE8B278),
    number = Color(0xFFC0A9FF), comment = Color(0xFF6E7A73), variable = Color(0xFFF2C46E), operator = Color(0xFFA9B4AE),
    currentLine = Color(0x10FFFFFF), match = Color(0x55F2A541), errorLine = Color(0x33FF5A4F), errorMark = Color(0xFFFF6B5E), warningMark = Color(0xFFF2B33D),
)

/** Four categorical colors that stay apart in both themes (SQLab's diagram: entity, link, count, special). */
@Immutable
data class LabChartColors(val green: Color, val onGreen: Color, val orange: Color, val orangeFill: Color, val blue: Color, val purple: Color)

private val LightChart = LabChartColors(Color(0xFF2E8B3E), Color.White, Color(0xFFC06A00), Color(0xFFFFF0DC), Color(0xFF1667D9), Color(0xFF8A4FBF))
private val DarkChart = LabChartColors(Color(0xFF89D185), Color(0xFF14261A), Color(0xFFD18616), Color(0xFF3A2A12), Color(0xFF5AA9FF), Color(0xFFB180D7))

val LocalLabStatus = staticCompositionLocalOf { LightStatus }
val LocalLabCode = staticCompositionLocalOf { LightCode }
val LocalLabChart = staticCompositionLocalOf { LightChart }

// ====================================================================== type, shapes, spacing

/** Code, identifiers and anything the user typed: monospace. Swap in JetBrains Mono or Fira Code if you bundle one. */
val LabMono: FontFamily = FontFamily.Monospace

private val base = Typography()
val LabTypography = base.copy(
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = base.labelSmall.copy(letterSpacing = 0.6.sp),
)

/** Corners: 4 for tags, 8 for small boxes, 12 for rows and cards, 16 for sheets; pills are fully round. */
val LabShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)
val PillShape = RoundedCornerShape(50)

/** The spacing scale (dp). Screen gutters are 16; rows inside a list are 14 × 12. */
object LabSpace {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** Code text at a size, with room between lines (1.5×). */
fun labCodeStyle(size: Int = 13, color: Color = Color.Unspecified) =
    TextStyle(fontFamily = LabMono, fontSize = size.sp, lineHeight = (size * 1.5).sp, color = color)

// ====================================================================== theme

/**
 * The theme. Brand colors on purpose (no dynamic wallpaper colors), light or dark from the system unless
 * [darkTheme] says otherwise.
 */
@Composable
fun LabTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalLabStatus provides if (darkTheme) DarkStatus else LightStatus,
        LocalLabCode provides if (darkTheme) DarkCode else LightCode,
        LocalLabChart provides if (darkTheme) DarkChart else LightChart,
    ) {
        MaterialTheme(colorScheme = if (darkTheme) LabDarkColors else LabLightColors, typography = LabTypography, shapes = LabShapes, content = content)
    }
}

/** Shortcuts: LabTheme.status.success, LabTheme.code.keyword, LabTheme.chart.purple. */
object LabTheme {
    val status: LabStatusColors @Composable @ReadOnlyComposable get() = LocalLabStatus.current
    val code: LabCodeColors @Composable @ReadOnlyComposable get() = LocalLabCode.current
    val chart: LabChartColors @Composable @ReadOnlyComposable get() = LocalLabChart.current
}

// ====================================================================== components

/** A small uppercase label above a group of rows ("TABLES", "SEQUENCES"). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), modifier.padding(top = LabSpace.m, bottom = LabSpace.xxs), fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = MaterialTheme.colorScheme.outline)
}

/** A tappable row: icon, a monospace title, a quiet subtitle. Rows sit 6–8 dp apart, not divided by lines. */
@Composable
fun LabRow(icon: ImageVector, title: String, subtitle: String, modifier: Modifier = Modifier, error: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(c.surfaceContainerLow).clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = LabSpace.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (error) c.error else c.primary)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontFamily = LabMono, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(subtitle, fontSize = 12.sp, color = if (error) c.error else c.outline)
        }
    }
}

/** A tip the user can close: tertiary tint, small icon, ✕. Show it once; remember when it was closed. */
@Composable
fun TipCard(text: String, visible: Boolean, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible,
        enter = expandVertically(tween(200)) + fadeIn(tween(200)),
        exit = shrinkVertically(tween(220)) + fadeOut(tween(150)),
    ) {
        Row(
            modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(LabTheme.status.tipBackground).padding(start = 10.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Info, null, Modifier.size(16.dp), tint = c.tertiary)
            Spacer(Modifier.width(LabSpace.s))
            Text(text, Modifier.weight(1f).padding(vertical = 6.dp), fontSize = 13.sp, color = c.onSurfaceVariant)
            IconButton(onClick = onClose, Modifier.size(36.dp)) { Icon(Icons.Filled.Close, "Close", Modifier.size(16.dp), tint = c.outline) }
        }
    }
}

/** A round status tag ("uncommitted", "2 errors", "0,n"). */
@Composable
fun StatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(text, modifier.clip(PillShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 3.dp),
        fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = color)
}
