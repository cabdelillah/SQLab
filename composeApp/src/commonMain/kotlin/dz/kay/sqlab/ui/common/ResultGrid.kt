package dz.kay.sqlab.ui.common

import androidx.compose.animation.core.Animatable
import dz.kay.sqlab.ui.tr
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.engine.OraValues
import dz.kay.sqlab.ui.Mono

private const val NULL_TEXT = "(null)"
private const val STAGGER_MS = 28f
private const val ROW_MS = 240f
private const val MAX_STAGGERED = 14
private const val ENTRY_END = MAX_STAGGERED * STAGGER_MS + ROW_MS + 20f

/**
 * A scrollable result grid: sticky header, row numbers, NULL in grey, numbers right-aligned.
 * Column widths are measured from the real text; the grid always fills the available width.
 * Tap a cell to see its full value; long-press a row to copy it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ResultGrid(
    columns: List<String>,
    rows: List<List<Any?>>,
    modifier: Modifier = Modifier,
    fontSize: Int = 13,
    onLongPressRow: ((List<Any?>) -> Unit)? = null,
    onCopy: ((String) -> Unit)? = null,
    /** A new value replays the entrance: header, then rows cascading in. */
    entryKey: Any? = null,
    /** Wait before the entrance, e.g. while the pane is still sliding up. */
    entryDelayMs: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val cellStyle = TextStyle(fontFamily = Mono, fontSize = fontSize.sp)
    val headStyle = cellStyle.copy(fontWeight = FontWeight.SemiBold)
    val cellPad = 10.dp
    val natural: List<Dp> = remember(columns, rows, fontSize, density) {
        columns.mapIndexed { c, name ->
            // measure the longest few candidates rather than every cell
            val samples = rows.asSequence().take(300).map { display(it.getOrNull(c)) }
                .sortedByDescending { it.length }.take(3).toList()
            val head = measurer.measure(name.uppercase(), headStyle, maxLines = 1).size.width
            val body = samples.maxOfOrNull { measurer.measure(it.take(60), cellStyle, maxLines = 1).size.width } ?: 0
            with(density) { maxOf(head, body).toDp() + cellPad * 2 }.coerceIn(56.dp, 280.dp)
        }
    }
    val numW = with(density) { measurer.measure(rows.size.coerceAtLeast(9).toString(), cellStyle).size.width.toDp() } + 18.dp
    var detail by remember { mutableStateOf<Pair<String, String>?>(null) }
    // one clock in milliseconds drives every row, read in graphicsLayer so it doesn't recompose
    val clock = remember(entryKey) { Animatable(if (entryKey == null) ENTRY_END else 0f) }
    LaunchedEffect(entryKey) {
        if (entryKey != null) clock.animateTo(ENTRY_END, tween(ENTRY_END.toInt(), delayMillis = entryDelayMs, easing = LinearEasing))
    }
    fun Modifier.entry(slot: Int) = graphicsLayer {
        val t = ((clock.value - slot.coerceAtMost(MAX_STAGGERED) * STAGGER_MS) / ROW_MS).coerceIn(0f, 1f)
        val e = FastOutSlowInEasing.transform(t)
        alpha = e
        translationY = (1f - e) * 10.dp.toPx()
    }

    BoxWithConstraints(modifier) {
        // spread spare width over the columns so short results don't leave a gap on the right
        val naturalTotal = natural.fold(numW) { a, w -> a + w }
        val spare = (maxWidth - naturalTotal).coerceAtLeast(0.dp)
        val widths = if (natural.isEmpty()) natural else natural.map { it + spare / natural.size }
        val total = maxOf(naturalTotal, maxWidth)
        Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
            Column(Modifier.width(total)) {
                Row(Modifier.entry(0).fillMaxWidth().background(colors.surfaceContainerHigh).padding(vertical = 7.dp)) {
                    Text(tr("#"), Modifier.width(numW).padding(end = 8.dp), style = cellStyle, fontSize = (fontSize - 1).sp,
                        color = colors.outline, textAlign = TextAlign.End)
                    columns.forEachIndexed { i, c ->
                        Text(c.uppercase(), Modifier.width(widths[i]).padding(horizontal = cellPad), style = headStyle,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
                    }
                }
                HorizontalDivider(color = colors.outlineVariant)
                if (rows.isEmpty()) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
                        Text(tr("no rows selected"), color = colors.outline, fontSize = 14.sp, fontStyle = FontStyle.Italic)
                    }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    itemsIndexed(rows) { r, row ->
                        val rowMod = if (onLongPressRow != null) Modifier.combinedClickable(onClick = {}, onLongClick = { onLongPressRow(row) }) else Modifier
                        Row(
                            rowMod.entry(r + 1).fillMaxWidth().heightIn(min = 34.dp)
                                .background(if (r % 2 == 1) colors.surfaceContainerLow else colors.surface),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text((r + 1).toString(), Modifier.width(numW).padding(end = 8.dp), style = cellStyle, fontSize = (fontSize - 1).sp,
                                color = colors.outline, textAlign = TextAlign.End)
                            columns.indices.forEach { c ->
                                val v = row.getOrNull(c)
                                val text = display(v)
                                Text(
                                    text,
                                    Modifier.width(widths[c])
                                        .combinedClickable(
                                            onClick = { detail = columns[c] to text },
                                            onLongClick = { onLongPressRow?.invoke(row) },
                                        )
                                        .padding(horizontal = cellPad, vertical = 7.dp),
                                    style = cellStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    textAlign = if (v is Long || v is Double) TextAlign.End else TextAlign.Start,
                                    color = if (v == null) colors.outline else colors.onSurface,
                                    fontStyle = if (v == null) FontStyle.Italic else FontStyle.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    detail?.let { (column, value) ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(column.uppercase(), fontFamily = Mono, fontSize = 16.sp) },
            text = {
                SelectionContainer {
                    Text(value, fontFamily = Mono, fontSize = 15.sp, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = { TextButton(onClick = { detail = null }) { Text(tr("Close")) } },
            dismissButton = onCopy?.let { copy -> { TextButton(onClick = { copy(value); detail = null }) { Text(tr("Copy")) } } },
        )
    }
}

private fun display(v: Any?) = if (v == null) NULL_TEXT else OraValues.display(v)

/** CSV text of a grid, for sharing. */
fun toCsv(columns: List<String>, rows: List<List<Any?>>): String {
    fun cell(s: String) = if (s.any { it == ',' || it == '"' || it == '\n' || it == ';' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    return (listOf(columns.joinToString(",") { cell(it) }) + rows.map { r -> r.joinToString(",") { cell(OraValues.display(it)) } }).joinToString("\n")
}
