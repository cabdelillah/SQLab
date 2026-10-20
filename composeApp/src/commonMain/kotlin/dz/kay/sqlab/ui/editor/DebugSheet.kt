package dz.kay.sqlab.ui.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.LogKind
import dz.kay.sqlab.plsql.Debugger
import dz.kay.sqlab.ui.LocalEditorColors
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.tr

/**
 * Step-by-step replay of the PL/SQL under the cursor: the line about to run, the variables
 * (what the previous statement changed is highlighted), cursors, the call stack and DBMS_OUTPUT.
 */
@Composable
fun DebugSheet(app: AppState, text: String, start: Int, end: Int, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var trace by remember { mutableStateOf<Debugger.Trace?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        trace = app.debug(text, start, end)
        loaded = true
        runCatching { focus.requestFocus() }
    }
    val steps = trace?.steps.orEmpty()
    // positions 0..size-1 are steps; size is "finished"
    fun go(p: Int) { pos = p.coerceIn(0, steps.size) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxSize().focusRequester(focus).focusable().onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionRight, Key.DirectionDown, Key.F10, Key.Spacebar -> { go(pos + 1); true }
                    Key.DirectionLeft, Key.DirectionUp -> { go(pos - 1); true }
                    Key.MoveHome -> { go(0); true }
                    Key.MoveEnd -> { go(steps.size); true }
                    else -> false
                }
            },
            color = colors.surface,
        ) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                    Column(Modifier.weight(1f)) {
                        Text(tr("Debug"), style = MaterialTheme.typography.titleMedium)
                        Text(
                            when {
                                steps.isEmpty() -> tr("Step through PL/SQL, line by line")
                                pos >= steps.size -> tr("Finished")
                                else -> tr("Step {0} of {1}", pos + 1, steps.size) + " · " + tr("line {0}", steps[pos].line)
                            },
                            fontSize = 12.sp, color = colors.outline,
                        )
                    }
                }
                val t = trace
                when {
                    !loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    t == null -> Centered(tr("Wait for the current run to finish, then try again."))
                    steps.isEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("No PL/SQL ran here. Put the cursor in a BEGIN … END block, an EXEC, or a statement that fires a trigger, then choose Debug."),
                            color = colors.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 24.dp))
                        Finished(t, app.uncommitted)
                    }
                    else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                        val shown = steps[pos.coerceAtMost(steps.lastIndex)]
                        val atEnd = pos >= steps.size
                        val failed = t.result.hasErrors
                        if (maxWidth >= 760.dp) {
                            Row(Modifier.fillMaxSize()) {
                                Column(Modifier.weight(1.2f).fillMaxHeight()) {
                                    Source(shown, atEnd, failed, Modifier.weight(1f))
                                    Controls(pos, steps.size, ::go)
                                }
                                Box(Modifier.width(1.dp).fillMaxHeight().background(colors.outlineVariant))
                                State(t, shown, atEnd, app.uncommitted, Modifier.weight(1f))
                            }
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                Source(shown, atEnd, failed, Modifier.weight(0.42f))
                                Controls(pos, steps.size, ::go)
                                State(t, shown, atEnd, app.uncommitted, Modifier.weight(0.58f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Centered(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/** The source of the unit being run, the line about to run marked; at the end, the failing line in red. */
@Composable
private fun Source(step: Debugger.Step, atEnd: Boolean, failed: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val editor = LocalEditorColors.current
    val lines = remember(step.source) { step.source.lines() }
    val list = rememberLazyListState()
    // scroll only when the line is off screen, so a short block stays still
    LaunchedEffect(step.source, step.line) {
        val visible = list.layoutInfo.visibleItemsInfo.map { it.index }
        val i = step.line - 1
        if (visible.isEmpty() || i <= visible.first() && visible.first() > 0 || i >= visible.last()) list.animateScrollToItem((step.line - 3).coerceAtLeast(0))
    }
    val mark = if (atEnd && failed) colors.errorContainer else colors.secondaryContainer
    Column(modifier.fillMaxWidth().background(editor.background)) {
        Text(
            step.stack.joinToString("  ›  ") { if (it == "anonymous block") tr("anonymous block") else it },
            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().background(colors.surfaceContainerLow).padding(horizontal = 12.dp, vertical = 6.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = 6.dp)) {
            itemsIndexed(lines) { i, l ->
                val current = i + 1 == step.line && (!atEnd || failed)
                val bg by animateColorAsState(if (current) mark else Color.Transparent, tween(160), label = "line")
                Row(Modifier.fillMaxWidth().background(bg).padding(end = 8.dp)) {
                    Text((i + 1).toString(), Modifier.width(36.dp).padding(end = 6.dp), fontFamily = Mono, fontSize = 12.sp,
                        color = if (current) colors.onSecondaryContainer else colors.outline, textAlign = TextAlign.End)
                    Text(if (current) "▶" else " ", Modifier.width(14.dp), fontSize = 11.sp, color = if (atEnd) colors.error else colors.primary)
                    Text(l, fontFamily = Mono, fontSize = 13.sp, color = if (current) colors.onSurface else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Controls(pos: Int, count: Int, go: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { go(0) }, enabled = pos > 0) { Icon(Icons.Filled.SkipPrevious, tr("First step")) }
            IconButton(onClick = { go(pos - 1) }, enabled = pos > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, tr("Previous step")) }
            Text(if (pos >= count) tr("End") else "${pos + 1} / $count", Modifier.width(84.dp), textAlign = TextAlign.Center,
                fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            FilledTonalIconButton(onClick = { go(pos + 1) }, enabled = pos < count) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, tr("Next step")) }
            IconButton(onClick = { go(count) }, enabled = pos < count) { Icon(Icons.Filled.SkipNext, tr("Run to the end")) }
        }
        if (count > 1) Slider(value = pos.toFloat(), onValueChange = { go(kotlin.math.round(it).toInt()) }, valueRange = 0f..count.toFloat(),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
    }
}

@Composable
private fun State(t: Debugger.Trace, step: Debugger.Step, atEnd: Boolean, uncommitted: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp)) {
        if (t.truncated) Text(tr("Only the first {0} steps were recorded; the rest ran without stopping.", t.steps.size),
            fontSize = 12.sp, color = LocalEditorColors.current.warningMark, modifier = Modifier.padding(bottom = 8.dp))
        if (atEnd) {
            Finished(t, uncommitted)
            return@Column
        }
        if (step.stack.size > 1) Section(tr("Call stack")) {
            step.stack.asReversed().forEachIndexed { i, f ->
                Text((if (i == 0) "▶ " else "   ") + (if (f == "anonymous block") tr("anonymous block") else f),
                    fontFamily = Mono, fontSize = 13.sp, color = if (i == 0) colors.onSurface else colors.outline)
            }
        }
        Section(tr("Variables")) {
            if (step.vars.isEmpty()) Note(tr("No variables here."))
            step.vars.forEach { ValueRow(it) }
        }
        Section(tr("Cursors")) { step.cursors.forEach { ValueRow(it) } }
        Section("DBMS_OUTPUT") {
            if (step.output.isEmpty()) Note(tr("Nothing printed yet."))
            step.output.forEach { Text(it, fontFamily = Mono, fontSize = 13.sp) }
        }
        Note(tr("The highlighted line hasn't run yet: values are as they were just before it. Changed values are those the previous step set."))
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary,
        modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), content = content)
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun Note(text: String) {
    Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(vertical = 2.dp))
}

@Composable
private fun ValueRow(v: Debugger.Value) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (v.changed) colors.tertiaryContainer else Color.Transparent, tween(200), label = "changed")
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(0.4f)) {
            Text(v.name, fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (v.type.isNotEmpty()) Text(v.type, fontSize = 11.sp, color = colors.outline)
        }
        Spacer(Modifier.width(8.dp))
        Text(v.text, Modifier.weight(0.6f), fontFamily = Mono, fontSize = 13.sp,
            color = if (v.changed) colors.onTertiaryContainer else if (v.text == "NULL") colors.outline else colors.onSurface)
    }
}

/** How the run ended: the same lines as the Output pane. */
@Composable
private fun Finished(t: Debugger.Trace, uncommitted: Boolean) {
    val colors = MaterialTheme.colorScheme
    val failed = t.result.hasErrors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
        Icon(if (failed) Icons.Filled.Error else Icons.Filled.CheckCircle, null, Modifier.size(20.dp), tint = if (failed) colors.error else colors.primary)
        Spacer(Modifier.width(8.dp))
        Text(if (failed) tr("Stopped with an error") else tr("Finished"), fontWeight = FontWeight.SemiBold)
    }
    t.result.log.forEach { l ->
        when (l.kind) {
            LogKind.ERROR -> {
                Text(l.text, fontFamily = Mono, fontSize = 13.sp, color = colors.error, modifier = Modifier.padding(top = 4.dp))
                if (l.hint.isNotEmpty()) Text(l.hint, fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            LogKind.OUTPUT -> Text(l.text, fontFamily = Mono, fontSize = 13.sp)
            // tips (SET SERVEROUTPUT ON…) are for the Output pane, not here
            LogKind.INFO -> {}
            else -> Text(l.text, fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
    if (uncommitted) Note(tr("The code really ran: its changes stay until you COMMIT or ROLLBACK."))
}
