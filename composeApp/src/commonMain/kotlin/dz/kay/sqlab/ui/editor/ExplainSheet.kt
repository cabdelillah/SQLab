package dz.kay.sqlab.ui.editor

import androidx.compose.animation.AnimatedVisibility
import dz.kay.sqlab.ui.trCount
import dz.kay.sqlab.ui.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.QueryExplainer
import dz.kay.sqlab.engine.QueryExplainer.Clause
import dz.kay.sqlab.ui.LocalEditorColors
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.common.ResultGrid

/** Full-screen timeline of how Oracle evaluates the SELECT under the cursor. */
@Composable
fun ExplainSheet(app: AppState, text: String, cursor: Int, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<Result<List<QueryExplainer.Step>>?>(null) }
    LaunchedEffect(text, cursor) {
        val (q, r) = app.explain(text, cursor)
        query = q; result = r
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = colors.surface) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                    Column(Modifier.weight(1f)) {
                        Text(tr("Explain query"), style = MaterialTheme.typography.titleMedium)
                        Text(tr("How Oracle evaluates it, clause by clause"), fontSize = 12.sp, color = colors.outline)
                    }
                }
                val r = result
                when {
                    r == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    r.isFailure -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(r.exceptionOrNull()?.message ?: "This statement can't be explained.", color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                    else -> {
                        val steps = r.getOrThrow()
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 32.dp)) {
                            item {
                                Text(query.trim(), fontFamily = Mono, fontSize = 13.sp,
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
                                        .horizontalScroll(rememberScrollState()).padding(12.dp))
                                Text(tr("Oracle reads FROM first and SELECT near the end, not in the order you write them."),
                                    fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
                            }
                            itemsIndexed(steps) { i, st -> StepCard(i, st, last = i == steps.lastIndex, previous = steps.getOrNull(i - 1)?.count) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun clauseColor(c: Clause): Color {
    val colors = MaterialTheme.colorScheme
    return when (c) {
        Clause.FROM, Clause.JOIN -> colors.primary
        Clause.WHERE, Clause.HAVING -> LocalEditorColors.current.warningMark
        Clause.GROUP_BY -> colors.tertiary
        else -> colors.secondary
    }
}

@Composable
private fun StepCard(index: Int, st: QueryExplainer.Step, last: Boolean, previous: Int?) {
    val colors = MaterialTheme.colorScheme
    val accent = if (st.error != null) colors.error else clauseColor(st.clause)
    var showRows by remember { mutableStateOf(st.warning != null && st.preview.isNotEmpty()) }
    // cards slide in one after another
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(320, delayMillis = index * 90, easing = FastOutSlowInEasing)) }

    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 24f }) {
        // timeline: numbered dot and a line down to the next step
        Column(Modifier.width(36.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(accent), contentAlignment = Alignment.Center) {
                Text("${index + 1}", color = colors.surface, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
            if (!last) Box(Modifier.width(2.dp).weight(1f).background(accent.copy(alpha = 0.35f)))
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).padding(bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(st.clause.name.replace('_', ' '), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = accent,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp))
                Spacer(Modifier.weight(1f))
                if (st.error == null) {
                    val change = previous?.let { p -> if (st.count > p) "▲" else if (st.count < p) "▼" else "" } ?: ""
                    Text("$change " + trCount(st.count, "{0} row", "{0} rows"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        color = if (st.warning != null) LocalEditorColors.current.warningMark else colors.onSurface)
                }
            }
            Text(st.code, fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Text(st.note, fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            st.warning?.let { Callout(Icons.Filled.Warning, LocalEditorColors.current.warningMark, it) }
            st.error?.let { Callout(Icons.Filled.Error, colors.error, it) }
            if (st.preview.isNotEmpty()) {
                Row(Modifier.padding(top = 6.dp).clip(RoundedCornerShape(6.dp)).clickable { showRows = !showRows }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (showRows) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.size(18.dp), tint = colors.primary)
                    Text(if (showRows) tr("Hide rows") else trCount(st.preview.size, "Show the first row", "Show the first {0} rows"),
                        fontSize = 12.sp, color = colors.primary)
                }
                AnimatedVisibility(showRows, enter = expandVertically(tween(200)) + fadeIn(), exit = shrinkVertically(tween(180)) + fadeOut()) {
                    Box(Modifier.fillMaxWidth().heightIn(max = 230.dp).clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerLow)) {
                        ResultGrid(st.columns, st.preview, Modifier.fillMaxWidth().height((44 + st.preview.size * 35).dp), fontSize = 12)
                    }
                }
            }
        }
    }
}

@Composable
private fun Callout(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, text: String) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.10f)).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = tint)
        Text(text, fontSize = 13.sp)
    }
}
