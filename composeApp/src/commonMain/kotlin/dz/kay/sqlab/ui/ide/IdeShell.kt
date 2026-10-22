package dz.kay.sqlab.ui.ide

import dz.kay.sqlab.platform.APP_VERSION
import androidx.compose.animation.AnimatedVisibility
import dz.kay.sqlab.ui.tr
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.automirrored.filled.ViewSidebar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.platform.platformName
import dz.kay.sqlab.ui.Mono

/** The views the activity bar switches between. */
enum class IdeView(val label: String, val icon: ImageVector) {
    EDITOR("Editor", Icons.Filled.Code),
    SCHEMA("Schema", Icons.Filled.TableChart),
    MODELS("Models", Icons.Filled.AccountTree),
    FILES("Files", Icons.Filled.Folder),
    PRACTICE("Practice (beta)", Icons.Filled.School),
    SETTINGS("Settings", Icons.Filled.Settings),
}

/**
 * Desktop and tablet layout, like a modern IDE: activity bar, explorer tree, the main view,
 * and a status bar. [content] draws the selected view (the same screens as on a phone).
 */
@Composable
fun IdeShell(
    app: AppState,
    view: IdeView,
    onView: (IdeView) -> Unit,
    content: @Composable (IdeView) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var explorerOpen by remember { mutableStateOf(true) }
    var explorerWidth by remember { mutableStateOf(260.dp) }
    val density = LocalDensity.current

    Column(Modifier.fillMaxSize().background(colors.surface)) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            ActivityBar(app, view, explorerOpen, onView, onToggleExplorer = { explorerOpen = !explorerOpen })
            VerticalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
            AnimatedVisibility(explorerOpen, enter = expandHorizontally(tween(200)) + fadeIn(), exit = shrinkHorizontally(tween(180)) + fadeOut()) {
                Row {
                    Explorer(app, Modifier.width(explorerWidth).fillMaxHeight()) { onView(IdeView.EDITOR) }
                    // drag to resize the explorer
                    Box(
                        Modifier.width(5.dp).fillMaxHeight()
                            .pointerInput(Unit) {
                                detectHorizontalDragGestures { _, dx ->
                                    explorerWidth = (explorerWidth + with(density) { dx.toDp() }).coerceIn(180.dp, 480.dp)
                                }
                            },
                    ) { VerticalDivider(Modifier.align(Alignment.Center), color = colors.outlineVariant.copy(alpha = 0.5f)) }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) { content(view) }
        }
        StatusBar(app)
    }
}

// ====================================================================== activity bar

@Composable
private fun ActivityBar(app: AppState, view: IdeView, explorerOpen: Boolean, onView: (IdeView) -> Unit, onToggleExplorer: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.width(56.dp).fillMaxHeight().background(colors.surfaceContainer).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(tr("SQL"), fontWeight = FontWeight.Black, fontSize = 13.sp, color = colors.primary, modifier = Modifier.padding(bottom = 8.dp))
        ActivityButton(Icons.AutoMirrored.Filled.ViewSidebar, "Explorer", explorerOpen, onToggleExplorer)
        Spacer(Modifier.height(6.dp))
        IdeView.entries.filter { it != IdeView.SETTINGS && (it != IdeView.PRACTICE || app.settings.showPractice) }.forEach { v ->
            ActivityButton(v.icon, v.label, view == v) { onView(v) }
        }
        Spacer(Modifier.weight(1f))
        ActivityButton(IdeView.SETTINGS.icon, IdeView.SETTINGS.label, view == IdeView.SETTINGS) { onView(IdeView.SETTINGS) }
    }
}

@Composable
private fun ActivityButton(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) colors.secondaryContainer else colors.surfaceContainer, tween(150), label = "activity")
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(22.dp), tint = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant)
    }
}

// ====================================================================== explorer

@Composable
private fun Explorer(app: AppState, modifier: Modifier, openEditor: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var dbOpen by remember { mutableStateOf(true) }
    var tablesOpen by remember { mutableStateOf(true) }
    var scriptsOpen by remember { mutableStateOf(true) }
    var expandedTables by remember { mutableStateOf(setOf<String>()) }

    LazyColumn(modifier.background(colors.surfaceContainerLow)) {
        item {
            Text(tr("EXPLORER"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = colors.outline,
                modifier = Modifier.padding(start = 14.dp, top = 12.dp, bottom = 6.dp))
        }
        item { SectionHeader("Databases", app.databases.size, dbOpen) { dbOpen = !dbOpen } }
        if (dbOpen) items(app.databases, key = { "db:$it" }) { d ->
            TreeRow(
                Icons.Filled.Storage, d, depth = 1, selected = d == app.currentDb,
                trailing = if (d == app.currentDb) "open" else null,
            ) { app.openDatabase(d) }
        }
        item { SectionHeader(tr("Tables · {0}", app.currentDb ?: ""), app.schema.tables.size, tablesOpen) { tablesOpen = !tablesOpen } }
        if (tablesOpen) {
            if (app.schema.tables.isEmpty()) item {
                Text(tr("No tables yet"), fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(start = 34.dp, top = 2.dp, bottom = 6.dp))
            }
            app.schema.tables.forEach { t ->
                val open = t.name in expandedTables
                item(key = "t:${t.name}") {
                    TreeRow(
                        Icons.Filled.TableChart, t.name.uppercase(), depth = 1, chevron = open, mono = true,
                        trailing = t.rowCount.toString(),
                    ) { expandedTables = if (open) expandedTables - t.name else expandedTables + t.name }
                }
                if (open) items(t.columns, key = { "c:${t.name}.${it.name}" }) { c ->
                    TreeRow(
                        when { c.pk -> Icons.Filled.Key; c.fkTarget != null -> Icons.Filled.Link; else -> null },
                        c.name.lowercase(), depth = 2, mono = true, trailing = c.type.uppercase(),
                    ) { app.insertText(c.name.lowercase()); openEditor() }
                }
            }
        }
        item { SectionHeader("Scripts", app.scripts.size, scriptsOpen) { scriptsOpen = !scriptsOpen } }
        if (scriptsOpen) items(app.scripts, key = { "s:$it" }) { s ->
            val isActive = app.active?.fileName == s
            TreeRow(Icons.AutoMirrored.Filled.InsertDriveFile, s.removeSuffix(".sql"), depth = 1, selected = isActive) {
                app.openScript(s); openEditor()
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, count: Int, open: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (open) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(4.dp))
        Text(tr(title).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f))
        Text(count.toString(), fontSize = 11.sp, color = colors.outline)
    }
}

@Composable
private fun TreeRow(
    icon: ImageVector?, label: String, depth: Int, selected: Boolean = false, chevron: Boolean? = null,
    mono: Boolean = false, trailing: String? = null, onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(RoundedCornerShape(6.dp))
            .background(if (selected) colors.secondaryContainer.copy(alpha = 0.7f) else colors.surfaceContainerLow)
            .clickable(onClick = onClick).padding(start = (depth * 14).dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (chevron != null) Icon(if (chevron) Icons.Filled.ExpandMore else Icons.Filled.ChevronRight, null, Modifier.size(14.dp), tint = colors.outline)
        else Spacer(Modifier.width(14.dp))
        Spacer(Modifier.width(4.dp))
        Box(Modifier.width(18.dp)) {
            icon?.let { Icon(it, null, Modifier.size(15.dp), tint = if (it == Icons.Filled.Key) colors.secondary else if (it == Icons.Filled.Link) colors.tertiary else colors.primary) }
        }
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 13.sp, fontFamily = if (mono) Mono else null, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
        trailing?.let { Text(it, fontSize = 11.sp, color = colors.outline, maxLines = 1, softWrap = false, fontFamily = Mono, modifier = Modifier.padding(start = 6.dp)) }
    }
}

// ====================================================================== status bar

@Composable
private fun StatusBar(app: AppState) {
    val colors = MaterialTheme.colorScheme
    val fg = colors.onPrimaryContainer
    val tab = app.active
    val (line, col) = remember(tab?.value) {
        val v = tab?.value ?: return@remember 1 to 1
        val before = v.text.take(v.selection.end.coerceIn(0, v.text.length))
        (before.count { it == '\n' } + 1) to (before.length - before.lastIndexOf('\n'))
    }
    Row(
        Modifier.fillMaxWidth().height(26.dp).background(colors.primaryContainer).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StatusItem(Icons.Filled.Storage, app.currentDb ?: "no database", fg)
        StatusText("${app.schema.tables.size} tables", fg)
        if (app.uncommitted) StatusText("● Uncommitted changes", fg)
        if (app.running) Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(11.dp), strokeWidth = 1.5.dp, color = fg)
            Spacer(Modifier.width(6.dp)); StatusText("Running…", fg)
        }
        Spacer(Modifier.weight(1f))
        if (tab != null) StatusText("Ln $line, Col $col", fg)
        StatusText(tr(if (app.settings.strictOracle) "Oracle: strict" else "Oracle: lenient"), fg)
        StatusText("UTF-8", fg)
        StatusText("SQLab $APP_VERSION · $platformName", fg)
    }
    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.3f))
}

@Composable
private fun StatusItem(icon: ImageVector, text: String, color: androidx.compose.ui.graphics.Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(13.dp), tint = color)
        Spacer(Modifier.width(5.dp))
        StatusText(text, color)
    }
}

@Composable
private fun StatusText(text: String, color: androidx.compose.ui.graphics.Color) =
    Text(tr(text), fontSize = 12.sp, color = color, maxLines = 1, softWrap = false)
