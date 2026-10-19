package dz.kay.sqlab.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

private const val RUN = "run"
private const val RUN_ALL = "runAll"

/**
 * Text where ▶ and ⏩ become small icons that look like the Run and Run all buttons,
 * instead of the platform's glyph or emoji (⏩ is an orange emoji on Android).
 */
@Composable
fun IconText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
) {
    val clean = text.replace("️", "")
    val annotated = remember(clean) {
        buildAnnotatedString {
            for (ch in clean) when (ch) {
                '▶' -> appendInlineContent(RUN, "▶")
                '⏩' -> appendInlineContent(RUN_ALL, "⏩")
                else -> append(ch)
            }
        }
    }
    val inline = if (clean.any { it == '▶' || it == '⏩' }) mapOf(
        RUN to buttonIcon(Icons.Filled.PlayArrow),
        RUN_ALL to buttonIcon(Icons.Filled.FastForward),
    ) else emptyMap()
    Text(
        annotated, modifier, color = color, fontSize = fontSize, fontWeight = fontWeight, fontFamily = fontFamily,
        textAlign = textAlign, lineHeight = lineHeight, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        inlineContent = inline,
    )
}

@Composable
private fun buttonIcon(icon: ImageVector): InlineTextContent {
    val colors = MaterialTheme.colorScheme
    return InlineTextContent(Placeholder(1.5.em, 1.15.em, PlaceholderVerticalAlign.TextCenter)) {
        Box(
            Modifier.fillMaxSize().padding(horizontal = 1.dp).clip(RoundedCornerShape(50)).background(colors.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, Modifier.fillMaxSize().padding(1.dp), tint = colors.onSecondaryContainer)
        }
    }
}
