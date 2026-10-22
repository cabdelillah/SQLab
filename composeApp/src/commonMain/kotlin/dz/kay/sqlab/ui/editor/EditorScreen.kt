package dz.kay.sqlab.ui.editor

import dz.kay.sqlab.ui.common.IconText
import dz.kay.sqlab.ui.trCount
import dz.kay.sqlab.ui.tr
import dz.kay.sqlab.engine.Lexer
import dz.kay.sqlab.engine.ScriptSplitter
import dz.kay.sqlab.ui.common.HintCard
import dz.kay.sqlab.ui.common.HintIds
import androidx.compose.material3.OutlinedButton
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import dz.kay.sqlab.ui.common.rememberImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.FormatAlignLeft
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloseFullscreen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.app.EditorTab
import dz.kay.sqlab.engine.LogKind
import dz.kay.sqlab.engine.SqlFormatter
import dz.kay.sqlab.engine.Snippets
import dz.kay.sqlab.engine.Suggestion
import dz.kay.sqlab.platform.BackHandler
import dz.kay.sqlab.platform.FileActions
import dz.kay.sqlab.ui.LocalEditorColors
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.common.ResultGrid
import dz.kay.sqlab.ui.common.toCsv
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Panel(val label: String, val icon: ImageVector) {
    RESULTS("Results", Icons.Filled.TableChart),
    OUTPUT("Output", Icons.Filled.Terminal),
    PROBLEMS("Problems", Icons.Filled.ReportProblem),
    HISTORY("History", Icons.Filled.History),
}

private const val MIN_PANEL = 0.15f
private const val DEFAULT_PANEL = 0.5f
private const val MAX_PANEL = 0.85f

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(app: AppState, files: FileActions) {
    val tab = app.active
    val settings = app.settings
    val focus = remember { FocusRequester() }
    var panel by remember { mutableStateOf(Panel.OUTPUT) }
    var panelFraction by remember { mutableFloatStateOf(DEFAULT_PANEL) }
    var dragging by remember { mutableStateOf(false) }
    // follows the finger while dragging, springs for taps on maximize and after runs
    val shownFraction by animateFloatAsState(
        panelFraction,
        if (dragging) snap() else spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        label = "panel",
    )
    var showFind by remember { mutableStateOf(false) }
    var findText by remember { mutableStateOf("") }
    var replaceText by remember { mutableStateOf("") }
    var showSnippets by remember { mutableStateOf(false) }
    // cursor offset of the statement to explain, or null when closed
    var explainAt by remember { mutableStateOf<Int?>(null) }
    // selection to step through in the debugger, or null when closed
    var debugAt by remember { mutableStateOf<TextRange?>(null) }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<Pair<IntRange, List<Suggestion>>?>(null) }
    val imeVisible = rememberImeVisible()
    val scope = rememberCoroutineScope()

    // switch the bottom panel to what the run produced
    LaunchedEffect(tab?.result) {
        val r = tab?.result ?: return@LaunchedEffect
        panel = when {
            r.hasErrors -> Panel.OUTPUT
            r.grids.isNotEmpty() -> Panel.RESULTS
            else -> Panel.OUTPUT
        }
        // a squeezed panel hides the rows the user just asked for
        if (panelFraction < DEFAULT_PANEL) panelFraction = DEFAULT_PANEL
    }
    // the popup at the cursor (no on-screen keyboard: desktop, hardware keyboards) opens as you type,
    // not when you click into a word, and not again right after a suggestion is inserted
    var popupOpen by remember { mutableStateOf(false) }
    var lastText by remember { mutableStateOf<String?>(null) }
    var justAccepted by remember { mutableStateOf(false) }
    // suggestions follow the cursor
    LaunchedEffect(tab?.value?.text, tab?.value?.selection) {
        val t = tab ?: return@LaunchedEffect
        delay(120)
        suggestions = if (t.value.selection.collapsed) app.completion(t.value.text, t.value.selection.start) else null
        val typed = lastText != null && t.value.text != lastText
        lastText = t.value.text
        popupOpen = typed && !justAccepted
        justAccepted = false
    }
    fun accept(s: Suggestion) {
        val t = tab ?: return
        val range = suggestions?.first ?: return
        val v = t.value
        val start = range.first.coerceIn(0, v.text.length)
        val end = (range.last + 1).coerceIn(start, v.text.length)
        val nt = v.text.substring(0, start) + s.insert + v.text.substring(end)
        justAccepted = true
        popupOpen = false
        t.edit(TextFieldValue(nt, TextRange(start + s.insert.length)))
        app.onEdited(t)
    }

    val keyboard = LocalSoftwareKeyboardController.current
    // when the keyboard was up, the pane needs a moment to rise before rows arrive
    var entryDelay by remember { mutableIntStateOf(0) }
    // Run hands the screen over to the results: keyboard down, pane up, then the run
    fun run(whole: Boolean) {
        entryDelay = if (imeVisible) 420 else 0
        keyboard?.hide()
        if (panelFraction < DEFAULT_PANEL) panelFraction = DEFAULT_PANEL
        if (whole) app.runScript() else app.runStatement()
        // a query will land in Results, so go there now rather than after it finishes
        val t = app.active ?: return
        val ran = t.runRange?.let { t.value.text.substring(it.first.coerceIn(0, t.value.text.length), (it.last + 1).coerceIn(0, t.value.text.length)) }
        if (!whole && ran != null && Lexer.significant(ran).firstOrNull()?.isWord("SELECT", "WITH") == true) panel = Panel.RESULTS
    }

    fun shortcut(s: String): Boolean {
        when (s) {
            "run" -> run(whole = false)
            "runScript" -> run(whole = true)
            "undo" -> tab?.undo()
            "redo" -> tab?.redo()
            "find" -> showFind = !showFind
            "save" -> app.saveAll()
            else -> return false
        }
        return true
    }

    // Back closes what's open in the editor before the app handles it (inner handlers win)
    BackHandler(enabled = panelFraction >= MAX_PANEL) { panelFraction = DEFAULT_PANEL }
    BackHandler(enabled = showFind) { showFind = false; findText = "" }

    Column(Modifier.fillMaxSize()) {
        // ---------------------------------------------------------- tabs
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
                items(app.tabs.size) { i ->
                    val t = app.tabs[i]
                    val selected = i == app.activeTab
                    val tabBg by animateColorAsState(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent, tween(180), label = "tab")
                    Row(
                        Modifier.padding(horizontal = 2.dp, vertical = 6.dp).clip(RoundedCornerShape(8.dp))
                            .background(tabBg)
                            .clickable { app.activeTab = i }
                            .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(t.title + if (t.dirty) " •" else "", fontSize = 13.sp, maxLines = 1,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { app.closeTab(i) }, Modifier.size(28.dp)) {
                            Icon(Icons.Filled.Close, "Close ${t.title}", Modifier.size(14.dp))
                        }
                    }
                }
            }
            IconButton(onClick = { app.newScript() }) { Icon(Icons.Filled.Add, "New script") }
        }

        if (tab == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr("No script open"), style = MaterialTheme.typography.titleMedium)
                    FilledTonalButton(onClick = { app.newScript() }) { Text(tr("New script")) }
                }
            }
            return@Column
        }

        // ---------------------------------------------------------- toolbar
        // Undo/Redo move into ⋮ when the labelled run buttons leave no room (French, large text)
        val labelStyle = MaterialTheme.typography.labelLarge
        val measurer = androidx.compose.ui.text.rememberTextMeasurer()
        val density = androidx.compose.ui.platform.LocalDensity.current
        val labelsPx = listOf(tr("Run"), tr("Run all")).sumOf { measurer.measure(it, labelStyle).size.width }
        // two labels + per button: padding 10+14, icon 18, gap 2; plus margins
        val runButtonsWidth = with(density) { labelsPx.toDp() } + 92.dp
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        // room left of the run buttons decides what stays visible: everything, then Find moves into ⋮,
        // and only on very narrow screens do Undo/Redo follow it
        val spare = maxWidth - runButtonsWidth
        val findInMenu = spare < 176.dp       // four 40dp icons + margins
        val undoInMenu = spare < 116.dp       // three 36dp icons + margins
        val iconSize = if (findInMenu) 36.dp else 40.dp
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (app.running) {
                FilledTonalButton(onClick = { app.cancelRun() }, Modifier.padding(4.dp)) {
                    Icon(Icons.Filled.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Stop"))
                }
            } else {
                // ▶ one statement, ⏩ the whole script: both labelled so the difference is visible
                // Settings decides which one is the big button; both are always there
                val compact = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 12.dp)
                val one: @Composable RowScope.() -> Unit = {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(2.dp)); Text(tr("Run"), maxLines = 1)
                }
                val all: @Composable RowScope.() -> Unit = {
                    Icon(Icons.Filled.FastForward, null, Modifier.size(18.dp)); Spacer(Modifier.width(2.dp)); Text(tr("Run all"), maxLines = 1)
                }
                val scriptFirst = settings.mainRun == "script"
                FilledTonalButton(onClick = { run(whole = scriptFirst) }, Modifier.padding(start = 4.dp, end = 4.dp), contentPadding = compact,
                    content = if (scriptFirst) all else one)
                OutlinedButton(onClick = { run(whole = !scriptFirst) }, contentPadding = compact, content = if (scriptFirst) one else all)
            }
            Spacer(Modifier.weight(1f))
            if (!undoInMenu) {
                IconButton(onClick = { tab.undo() }, enabled = tab.canUndo, modifier = Modifier.size(iconSize)) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                IconButton(onClick = { tab.redo() }, enabled = tab.canRedo, modifier = Modifier.size(iconSize)) { Icon(Icons.AutoMirrored.Filled.Redo, "Redo") }
            }
            if (!findInMenu) IconButton(onClick = { showFind = !showFind }, Modifier.size(iconSize)) { Icon(Icons.Filled.Search, "Find") }
            Box {
                IconButton(onClick = { menu = true }, Modifier.size(iconSize)) { Icon(Icons.Filled.MoreVert, "More") }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    if (undoInMenu) {
                        DropdownMenuItem(text = { Text(tr("Undo")) }, enabled = tab.canUndo, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Undo, null) },
                            onClick = { menu = false; tab.undo() })
                        DropdownMenuItem(text = { Text(tr("Redo")) }, enabled = tab.canRedo, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Redo, null) },
                            onClick = { menu = false; tab.redo() })
                    }
                    if (findInMenu) DropdownMenuItem(text = { Text(tr("Find and replace")) }, leadingIcon = { Icon(Icons.Filled.Search, null) },
                        onClick = { menu = false; showFind = !showFind })
                    DropdownMenuItem(text = { Text(tr("Explain query")) }, leadingIcon = { Icon(Icons.Filled.Insights, null) }, onClick = {
                        menu = false; explainAt = tab.value.selection.start
                    })
                    DropdownMenuItem(text = { Text(tr("Debug PL/SQL")) }, leadingIcon = { Icon(Icons.Filled.BugReport, null) }, onClick = {
                        menu = false; debugAt = tab.value.selection
                    })
                    DropdownMenuItem(text = { Text(tr("Snippets")) }, leadingIcon = { Icon(Icons.Filled.Code, null) }, onClick = {
                        menu = false; showSnippets = true
                    })
                    DropdownMenuItem(text = { Text(tr("Format code")) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.FormatAlignLeft, null) }, onClick = {
                        menu = false
                        val formatted = SqlFormatter.format(tab.value.text)
                        tab.edit(TextFieldValue(formatted, TextRange(tab.value.selection.start.coerceAtMost(formatted.length))))
                        app.onEdited(tab)
                    })
                    DropdownMenuItem(text = { Text(tr("Rename script")) }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text(tr("Share script")) }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = {
                        menu = false
                        app.save(tab)
                        files.share(tab.fileName, tab.value.text.encodeToByteArray(), "application/sql")
                    })
                    DropdownMenuItem(text = { Text(tr("Copy all")) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) }, onClick = {
                        menu = false; files.copyText(tab.value.text); app.message = tr("Script copied.")
                    })
                    DropdownMenuItem(text = { Text(tr("Open file…")) }, onClick = {
                        menu = false
                        files.pick { f -> if (f != null) app.importFile(f.name, f.bytes) }
                    })
                    DropdownMenuItem(text = { Text(tr("Close tab")) }, onClick = { menu = false; app.closeTab(app.activeTab) })
                }
            }
        }
        }
        AnimatedVisibility(app.running, enter = fadeIn(tween(120)), exit = fadeOut(tween(250))) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
        }
        // open transaction: Oracle keeps INSERT/UPDATE/DELETE pending until COMMIT
        AnimatedVisibility(
            app.uncommitted,
            enter = expandVertically(tween(200)) + fadeIn(),
            exit = shrinkVertically(tween(180)) + fadeOut(),
        ) {
            val colors = MaterialTheme.colorScheme
            val warn = LocalEditorColors.current.warningMark
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp).clip(RoundedCornerShape(10.dp))
                    .background(warn.copy(alpha = 0.12f)).padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(warn))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(tr("Uncommitted changes"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("Kept only after COMMIT. ROLLBACK undoes them."), fontSize = 11.sp, color = colors.onSurfaceVariant)
                }
                TextButton(onClick = { app.endTransaction(commit = false) }) { Text(tr("Rollback"), color = colors.error) }
                TextButton(onClick = { app.endTransaction(commit = true) }) { Text(tr("Commit")) }
            }
        }
        if (!imeVisible) HintCard(
            app, HintIds.EDITOR_RUN,
            tr("▶ Run runs only the statement under the cursor. ⏩ Run all runs the whole script, one result per query."),
            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )

        // ---------------------------------------------------------- find / replace
        AnimatedVisibility(
            showFind,
            enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
            exit = shrinkVertically(tween(180, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
        ) {
            val count = if (findText.isEmpty()) 0 else Regex(Regex.escape(findText), RegexOption.IGNORE_CASE).findAll(tab.value.text).count()
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 8.dp, vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallField(findText, { findText = it }, "Find", Modifier.weight(1f))
                    Text("$count", Modifier.padding(horizontal = 8.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                    TextButton(onClick = {
                        if (findText.isEmpty()) return@TextButton
                        val t = tab.value.text
                        var idx = t.indexOf(findText, tab.value.selection.end, ignoreCase = true)
                        if (idx < 0) idx = t.indexOf(findText, 0, ignoreCase = true)
                        if (idx >= 0) tab.value = tab.value.copy(selection = TextRange(idx, idx + findText.length))
                    }) { Text(tr("Next")) }
                    IconButton(onClick = { showFind = false; findText = "" }) { Icon(Icons.Filled.Close, "Close find") }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SmallField(replaceText, { replaceText = it }, "Replace with", Modifier.weight(1f))
                    TextButton(onClick = {
                        val v = tab.value
                        val selected = v.text.substring(minOf(v.selection.start, v.selection.end), maxOf(v.selection.start, v.selection.end))
                        if (findText.isNotEmpty() && selected.equals(findText, ignoreCase = true)) {
                            val s = minOf(v.selection.start, v.selection.end)
                            tab.edit(TextFieldValue(v.text.replaceRange(s, s + selected.length, replaceText), TextRange(s + replaceText.length)))
                            app.onEdited(tab)
                        }
                    }) { Text(tr("Replace")) }
                    TextButton(onClick = {
                        if (findText.isEmpty()) return@TextButton
                        val nt = tab.value.text.replace(findText, replaceText, ignoreCase = true)
                        tab.edit(TextFieldValue(nt, TextRange(0)))
                        app.onEdited(tab)
                    }) { Text(tr("All")) }
                }
            }
        }

        // ---------------------------------------------------------- editor + panel
        val errorLines = remember(tab.result) { tab.result?.errorLines?.toSet() ?: emptySet() }
        val problemLines = remember(tab.problems) { tab.problems.groupBy { it.line }.mapValues { (_, ps) -> ps.any { it.error } } }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val total = maxHeight
            val showPanel = !imeVisible
            // the pane rises from the bottom when the keyboard goes away, instead of popping in
            val reveal by animateFloatAsState(
                if (showPanel) 1f else 0f,
                if (showPanel) tween(320, easing = FastOutSlowInEasing) else snap(),
                label = "reveal",
            )
            val colors = MaterialTheme.colorScheme
            // landscape phone: results beside the code, where there is room, instead of under it
            val side = maxWidth > maxHeight && maxWidth >= 600.dp
            val totalWidth = maxWidth
            val onExplainLine: (Int) -> Unit = { line ->
                // start of that line in the script
                val text = tab.value.text
                var off = 0; var l = 1
                while (l < line && off < text.length) { if (text[off] == '\n') l++; off++ }
                explainAt = off
            }
            val onToggleMax = { panelFraction = if (panelFraction >= MAX_PANEL) DEFAULT_PANEL else MAX_PANEL }
            if (side) Row(Modifier.fillMaxSize()) {
                CodeEditor(
                    value = tab.value,
                    onValueChange = { nv -> tab.edit(nv); app.onEdited(tab) },
                    modifier = if (showPanel) Modifier.fillMaxHeight().width(totalWidth * (1f - shownFraction * reveal)) else Modifier.fillMaxHeight().weight(1f),
                    fontSize = settings.fontSize,
                    lineNumbers = settings.lineNumbers,
                    errorLines = errorLines,
                    problemLines = problemLines,
                    search = if (showFind) findText else "",
                    autoIndent = settings.autoIndent,
                    autoClose = settings.autoClose,
                    focusRequester = focus,
                    onShortcut = ::shortcut,
                    flashRange = tab.runRange,
                    flashKey = if (tab.recent(tab.runAt, 1500)) tab.runCount else 0,
                    completion = if (!imeVisible && popupOpen) suggestions?.second else null,
                    onAcceptCompletion = ::accept,
                    onDismissCompletion = { popupOpen = false },
                    onRequestCompletion = { popupOpen = true },
                )
                if (showPanel) {
                    // vertical grip: drag sideways to share the width
                    Box(
                        Modifier.fillMaxHeight().width(12.dp).background(colors.surfaceContainer).pointerInput(totalWidth) {
                            detectHorizontalDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                            ) { _, dx ->
                                panelFraction = (panelFraction - dx / totalWidth.toPx()).coerceIn(MIN_PANEL, MAX_PANEL)
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.width(4.dp).height(32.dp).clip(RoundedCornerShape(2.dp)).background(colors.outlineVariant))
                    }
                    BottomPanel(
                        app, tab, files, panel, { panel = it },
                        maximized = panelFraction >= MAX_PANEL,
                        entryDelay = entryDelay,
                        onExplainLine = onExplainLine,
                        onToggleMax = onToggleMax,
                        dragModifier = Modifier,
                        modifier = Modifier.fillMaxHeight().weight(1f),
                        grip = false,
                    )
                }
            } else Column(Modifier.fillMaxSize()) {
                CodeEditor(
                    value = tab.value,
                    onValueChange = { nv -> tab.edit(nv); app.onEdited(tab) },
                    modifier = if (showPanel) Modifier.fillMaxWidth().height(total * (1f - shownFraction * reveal)) else Modifier.fillMaxWidth().weight(1f),
                    fontSize = settings.fontSize,
                    lineNumbers = settings.lineNumbers,
                    errorLines = errorLines,
                    problemLines = problemLines,
                    search = if (showFind) findText else "",
                    autoIndent = settings.autoIndent,
                    autoClose = settings.autoClose,
                    focusRequester = focus,
                    onShortcut = ::shortcut,
                    flashRange = tab.runRange,
                    flashKey = if (tab.recent(tab.runAt, 1500)) tab.runCount else 0,
                    completion = if (!imeVisible && popupOpen) suggestions?.second else null,
                    onAcceptCompletion = ::accept,
                    onDismissCompletion = { popupOpen = false },
                    onRequestCompletion = { popupOpen = true },
                )
                if (imeVisible) {
                    KeyboardBars(app, tab, suggestions)
                }
                if (showPanel) {
                    BottomPanel(
                        app, tab, files, panel, { panel = it },
                        maximized = panelFraction >= MAX_PANEL,
                        entryDelay = entryDelay,
                        onExplainLine = onExplainLine,
                        onToggleMax = onToggleMax,
                        dragModifier = Modifier.pointerInput(total) {
                            detectVerticalDragGestures(
                                onDragStart = { dragging = true },
                                onDragEnd = { dragging = false },
                                onDragCancel = { dragging = false },
                            ) { _, dy ->
                                panelFraction = (panelFraction - dy / total.toPx()).coerceIn(MIN_PANEL, MAX_PANEL)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
            }
        }
    }

    explainAt?.let { at -> tab?.let { t -> ExplainSheet(app, t.value.text, at) { explainAt = null } } }
    debugAt?.let { sel -> tab?.let { t -> DebugSheet(app, t.value.text, sel.start, sel.end) { debugAt = null } } }

    if (showSnippets) {
        ModalBottomSheet(onDismissRequest = { showSnippets = false }) {
            Text(tr("Snippets"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            LazyColumn(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                items(Snippets.all) { sn ->
                    ListItem(
                        headlineContent = { Text(sn.name) },
                        supportingContent = { Text(sn.description) },
                        modifier = Modifier.clickable {
                            showSnippets = false
                            app.insertText(sn.code)
                        },
                    )
                }
            }
        }
    }

    if (renaming) {
        var name by remember { mutableStateOf(tab?.title ?: "") }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(tr("Rename script")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renaming = false; tab?.let { app.renameScript(it.fileName, name) } }) { Text(tr("Rename")) } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun SmallField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(colors.surface).padding(horizontal = 10.dp, vertical = 8.dp)) {
        if (value.isEmpty()) Text(tr(hint), fontSize = 14.sp, color = colors.outline)
        BasicTextField(value, onChange, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface, fontFamily = Mono),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary), modifier = Modifier.fillMaxWidth())
    }
}

/** Above the keyboard: autocomplete suggestions and the SQL symbols phone keyboards hide. */
@Composable
private fun KeyboardBars(app: AppState, tab: EditorTab, suggestions: Pair<IntRange, List<Suggestion>>?) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).animateContentSize(tween(150))) {
        val list = suggestions?.second.orEmpty()
        if (list.isNotEmpty()) {
            LazyRow(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
                items(list) { s ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colors.surface,
                        modifier = Modifier.padding(horizontal = 3.dp).clickable {
                            val range = suggestions!!.first
                            val v = tab.value
                            val start = range.first.coerceIn(0, v.text.length)
                            val end = (range.last + 1).coerceIn(start, v.text.length)
                            val nt = v.text.substring(0, start) + s.insert + v.text.substring(end)
                            tab.edit(TextFieldValue(nt, TextRange(start + s.insert.length)))
                            app.onEdited(tab)
                        },
                    ) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(s.label, fontFamily = Mono, fontSize = 14.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(if (s.detail.isNotEmpty()) "${s.kind} · ${s.detail.lowercase()}" else s.kind,
                                fontSize = 10.sp, color = colors.outline, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
        val keys = listOf(";", "'", "(", ")", ",", "*", "=", "<", ">", "%", "_", ":=", "||", ".", "-", "/", ":", "⇥")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp)) {
            keys.forEach { k ->
                Box(
                    Modifier.padding(horizontal = 2.dp).clip(RoundedCornerShape(6.dp)).background(colors.surface)
                        .clickable { app.insertText(if (k == "⇥") "    " else k) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(k, fontFamily = Mono, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BottomPanel(
    app: AppState,
    tab: EditorTab,
    files: FileActions,
    panel: Panel,
    onPanel: (Panel) -> Unit,
    maximized: Boolean,
    entryDelay: Int,
    onExplainLine: (Int) -> Unit,
    onToggleMax: () -> Unit,
    dragModifier: Modifier,
    modifier: Modifier,
    /** The horizontal grab bar; off when the panel sits beside the code with its own grip. */
    grip: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    val r = tab.result
    Column(modifier.background(colors.surface)) {
        // ---- header: grab bar + panel pills + maximize; drag anywhere on it to resize
        Column(dragModifier.fillMaxWidth().background(colors.surfaceContainer)) {
            if (grip) Box(Modifier.fillMaxWidth().padding(top = 5.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.outlineVariant))
            }
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = if (grip) 0.dp else 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    Panel.entries.forEach { p ->
                        val count = when (p) {
                            Panel.RESULTS -> r?.grids?.size ?: 0
                            Panel.PROBLEMS -> tab.problems.size
                            Panel.OUTPUT -> r?.log?.count { it.kind == LogKind.ERROR } ?: 0
                            Panel.HISTORY -> 0
                        }
                        val alert = (p == Panel.OUTPUT && count > 0) || (p == Panel.PROBLEMS && tab.problems.any { it.error })
                        PanelPill(p, selected = panel == p, count = count, alert = alert) { onPanel(p) }
                    }
                }
                IconButton(onClick = onToggleMax, Modifier.size(36.dp)) {
                    Icon(if (maximized) Icons.Filled.CloseFullscreen else Icons.Filled.OpenInFull,
                        if (maximized) "Shrink panel" else "Enlarge panel", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))
        RunBanner(app, tab)

        AnimatedContent(
            panel,
            transitionSpec = { fadeIn(tween(180, 60)).togetherWith(fadeOut(tween(90))) },
            modifier = Modifier.fillMaxSize(),
            label = "panel",
        ) { panel ->
        when (panel) {
            Panel.RESULTS -> {
                val grids = r?.grids.orEmpty()
                if (grids.isEmpty()) {
                    Hint(tr("Run a query (▶) to see its rows here."))
                } else {
                    val g = grids[tab.selectedGrid.coerceIn(0, grids.size - 1)]
                    // each run's rows rise in, so a re-run that returns the same rows still shows it ran
                    val appear = remember(r) { Animatable(if (tab.recent(tab.resultAt, 2000)) 0f else 1f) }
                    LaunchedEffect(r) { appear.animateTo(1f, tween(420, delayMillis = entryDelay, easing = FastOutSlowInEasing)) }
                    Column(Modifier.fillMaxSize()) {
                        if (grids.size > 1) {
                            LazyRow(Modifier.padding(top = 4.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp)) {
                                items(grids.size) { i ->
                                    val sel = i == tab.selectedGrid
                                    Text(
                                        "${i + 1} · " + grids[i].title.take(28),
                                        Modifier.padding(horizontal = 3.dp).clip(RoundedCornerShape(50))
                                            .background(if (sel) colors.secondaryContainer else colors.surfaceContainerHigh)
                                            .clickable { tab.selectedGrid = i }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        fontSize = 12.sp, maxLines = 1, softWrap = false, fontFamily = Mono,
                                        color = if (sel) colors.onSecondaryContainer else colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            // the count runs up as the rows arrive
                            val n = (g.totalRows * appear.value).roundToInt()
                            val rowsText = if (g.totalRows > g.rows.size) tr("first {0} of {1} rows", g.rows.size, g.totalRows)
                                else if (n == 0 && g.totalRows > 0) "…" else tr(if (g.totalRows == 1) "{0} row" else "{0} rows", n)
                            Text(rowsText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
                            val which = if (grids.size > 1) tr("  ·  result {0} of {1}", tab.selectedGrid.coerceIn(0, grids.size - 1) + 1, grids.size) else ""
                            Text(which + tr("  ·  {0} ms  ·  line {1}", if (g.millis < 1) "<1" else g.millis, g.line), fontSize = 12.sp, color = colors.outline,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onExplainLine(g.line) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
                                Icon(Icons.Filled.Insights, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Explain"), fontSize = 13.sp)
                            }
                            IconButton(onClick = { files.copyText(toCsv(g.columns, g.rows)); app.message = tr("Copied as CSV.") }, Modifier.size(36.dp)) {
                                Icon(Icons.Filled.ContentCopy, "Copy as CSV", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                            }
                            IconButton(onClick = { files.share("result.csv", toCsv(g.columns, g.rows).encodeToByteArray(), "text/csv") }, Modifier.size(36.dp)) {
                                Icon(Icons.Filled.Share, "Share as CSV", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                            }
                        }
                        HintCard(app, HintIds.RESULTS_GRID, tr("Tap a cell to see all of it. Long-press a row to copy it. Drag the bar above to resize."),
                            Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                        ResultGrid(
                            g.columns, g.rows, Modifier.fillMaxSize(), fontSize = (app.settings.fontSize - 1).coerceAtLeast(11),
                            onLongPressRow = { row -> files.copyText(row.joinToString("\t") { dz.kay.sqlab.engine.OraValues.display(it) }); app.message = tr("Row copied.") },
                            onCopy = { files.copyText(it); app.message = tr("Value copied.") },
                            entryKey = if (tab.recent(tab.resultAt, 2000)) r to tab.selectedGrid else null,
                            entryDelayMs = entryDelay,
                        )
                    }
                }
            }
            Panel.OUTPUT -> {
                val log = r?.log.orEmpty()
                if (log.isEmpty()) Hint(tr("Messages, errors and DBMS_OUTPUT appear here, like SQL Developer's Script Output."))
                else Column(Modifier.fillMaxSize()) {
                    val errors = log.count { it.kind == LogKind.ERROR }
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (errors == 0) "Completed" else "$errors error" + (if (errors == 1) "" else "s"),
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                            color = if (errors == 0) colors.primary else colors.error, modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = {
                            files.copyText(log.joinToString("\n") { l -> l.text + if (l.hint.isNotEmpty()) "\n  " + l.hint else "" })
                            app.message = tr("Output copied.")
                        }, Modifier.size(36.dp)) {
                            Icon(Icons.Filled.ContentCopy, "Copy output", Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                    }
                    SelectionContainer {
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 8.dp, bottom = 12.dp)) {
                            items(log) { l -> LogRow(l) { line -> app.goToLine(line) } }
                        }
                    }
                }
            }
            Panel.PROBLEMS -> {
                if (tab.problems.isEmpty()) Hint(tr("No problems found. SQLab checks your code against Oracle rules as you type."))
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                    items(tab.problems) { p ->
                        val tint = if (p.error) colors.error else LocalEditorColors.current.warningMark
                        MessageCard(tint, onClick = { app.goToLine(p.line) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (p.error) Icons.Filled.Error else Icons.Filled.Warning, null, Modifier.size(16.dp), tint = tint)
                                Spacer(Modifier.width(6.dp))
                                LineChip(p.line)
                            }
                            Text(p.message, fontSize = 13.sp, fontFamily = Mono, modifier = Modifier.padding(top = 4.dp))
                            if (p.hint.isNotEmpty()) IconText(p.hint, Modifier.padding(top = 2.dp), fontSize = 13.sp, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
            Panel.HISTORY -> {
                val past = app.history.filter { it.database == app.currentDb }
                if (past.isEmpty()) Hint(tr("Statements you run are kept here. Tap one to put it back in the editor."))
                else LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(8.dp)) {
                    item {
                        Text(tr("Tap to insert · long-press to copy"), fontSize = 12.sp, color = colors.outline,
                            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
                    }
                    items(past) { h ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceContainerLow)
                                .combinedClickable(
                                    onClick = { app.insertText("\n" + h.sql + (if (h.sql.trimEnd().endsWith(";") || h.sql.trimEnd().endsWith("/")) "" else ";") + "\n") },
                                    onLongClick = { files.copyText(h.sql); app.message = tr("Copied.") },
                                ).padding(horizontal = 10.dp, vertical = 8.dp),
                        ) {
                            Box(Modifier.padding(top = 6.dp).size(8.dp).clip(RoundedCornerShape(4.dp)).background(if (h.ok) colors.primary else colors.error))
                            Spacer(Modifier.width(10.dp))
                            Text(h.sql, fontFamily = Mono, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun PanelPill(p: Panel, selected: Boolean, count: Int, alert: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg by animateColorAsState(if (selected) colors.secondaryContainer else Color.Transparent, tween(200), label = "pillBg")
    val fg by animateColorAsState(if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant, tween(200), label = "pillFg")
    Row(
        Modifier.padding(end = 4.dp).clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .animateContentSize(tween(180)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(p.icon, null, Modifier.size(16.dp), tint = fg)
        Spacer(Modifier.width(5.dp))
        Text(tr(p.label), fontSize = 13.sp, maxLines = 1, color = fg, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
        if (count > 0) {
            Spacer(Modifier.width(5.dp))
            Text(
                count.toString(),
                Modifier.clip(RoundedCornerShape(50)).background(if (alert) colors.error else colors.primary)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
                fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                color = if (alert) colors.onError else colors.onPrimary,
            )
        }
    }
}

@Composable
private fun LogRow(l: dz.kay.sqlab.engine.LogLine, onLine: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    when (l.kind) {
        LogKind.ERROR, LogKind.WARNING -> {
            val tint = if (l.kind == LogKind.ERROR) colors.error else LocalEditorColors.current.warningMark
            MessageCard(tint, onClick = l.line?.let { line -> { onLine(line) } }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (l.kind == LogKind.ERROR) Icons.Filled.Error else Icons.Filled.Warning, null, Modifier.size(16.dp), tint = tint)
                    if (l.line != null) { Spacer(Modifier.width(6.dp)); LineChip(l.line) }
                }
                // the ORA/PLS line is the point; the echoed statement around it is context
                Column(Modifier.padding(top = 4.dp)) {
                    l.text.lines().filter { it.isNotBlank() }.forEach { t ->
                        val code = Regex("^(ORA|PLS|SP2)-\\d+").containsMatchIn(t.trim())
                        Text(t, fontFamily = Mono, fontSize = 13.sp,
                            color = if (code) tint else colors.onSurfaceVariant,
                            fontWeight = if (code) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
                if (l.hint.isNotEmpty()) IconText(l.hint, Modifier.padding(top = 3.dp), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
        }
        LogKind.OUTPUT -> Text(
            l.text, Modifier.fillMaxWidth().padding(vertical = 1.dp).background(colors.surfaceContainerLow).padding(horizontal = 10.dp, vertical = 3.dp),
            fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.onSurface,
        )
        else -> Row(
            Modifier.fillMaxWidth().clickable(enabled = l.line != null) { l.line?.let(onLine) }.padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (l.kind == LogKind.INFO) Icon(Icons.Filled.Info, null, Modifier.size(16.dp).padding(top = 2.dp), tint = colors.tertiary)
            else Icon(Icons.Filled.CheckCircle, null, Modifier.size(16.dp).padding(top = 2.dp), tint = colors.primary)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(l.text, fontFamily = Mono, fontSize = 13.sp, color = colors.onSurface)
                if (l.hint.isNotEmpty()) IconText(l.hint, Modifier.padding(top = 2.dp), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            if (l.line != null) LineChip(l.line)
        }
    }
}

/** A message with a colored edge, used for errors, warnings and problems. */
@Composable
private fun MessageCard(tint: Color, onClick: (() -> Unit)?, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.08f))
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .height(IntrinsicSize.Min),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(tint))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) { content() }
    }
}

@Composable
private fun LineChip(line: Int) {
    val colors = MaterialTheme.colorScheme
    Text(
        "line $line",
        Modifier.clip(RoundedCornerShape(4.dp)).background(colors.surfaceContainerHigh).padding(horizontal = 6.dp, vertical = 1.dp),
        fontSize = 11.sp, fontFamily = Mono, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false,
    )
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        IconText(tr(text), color = MaterialTheme.colorScheme.outline, fontSize = 14.sp)
    }
}

/**
 * A slim "Running line N…" strip under the panel header. It stays at least half a second,
 * so even an instant query visibly travels from the editor to the results.
 */
@Composable
private fun RunBanner(app: AppState, tab: EditorTab) {
    val colors = MaterialTheme.colorScheme
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(tab.runCount) {
        if (tab.runCount == 0) return@LaunchedEffect
        if (!app.running && !tab.recent(tab.runAt, 1500)) return@LaunchedEffect
        visible = true
        delay(550)
        snapshotFlow { app.running }.first { !it }
        delay(250)
        visible = false
    }
    val total = remember(tab.runCount) { ScriptSplitter.split(tab.value.text).size }
    val where = remember(tab.runCount) {
        val range = tab.runRange
        val text = tab.value.text
        when {
            range == null -> "statement"
            tab.runWhole -> "script"
            else -> {
                var start = range.first.coerceIn(0, text.length)
                while (start < text.length - 1 && text[start].isWhitespace()) start++
                "line " + (text.take(start).count { it == '\n' } + 1)
            }
        }
    }
    AnimatedVisibility(
        visible,
        enter = expandVertically(tween(180)) + fadeIn(tween(150)),
        exit = shrinkVertically(tween(220, easing = FastOutSlowInEasing)) + fadeOut(tween(160)),
    ) {
        val pulse = rememberInfiniteTransition(label = "pulse")
        val dot by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(450), RepeatMode.Reverse), label = "dot")
        Row(
            Modifier.fillMaxWidth().background(colors.primary.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val running = app.running
            if (running) {
                Box(Modifier.size(8.dp).graphicsLayer { alpha = dot; scaleX = 0.7f + 0.3f * dot; scaleY = scaleX }
                    .clip(RoundedCornerShape(4.dp)).background(colors.primary))
            } else {
                val err = tab.result?.hasErrors == true
                val nothing = tab.runRange == null
                Icon(when { err -> Icons.Filled.Error; nothing -> Icons.Filled.Info; else -> Icons.Filled.CheckCircle }, null, Modifier.size(14.dp),
                    tint = when { err -> colors.error; nothing -> colors.tertiary; else -> colors.primary })
            }
            Spacer(Modifier.width(8.dp))
            AnimatedContent(running, transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(100))) }, label = "banner") { r ->
                IconText(
                    when {
                        r -> "Running $where…"
                        tab.runRange == null -> "No statement at the cursor. Put it on a query, then ▶."
                        !tab.runWhole && total > 1 && tab.result?.hasErrors != true -> "Ran $where only  ·  ⏩ Run all runs all $total"
                        tab.result?.hasErrors == true -> "Error in $where"
                        else -> "Ran $where"
                    },
                    fontSize = 12.sp, fontFamily = Mono, color = colors.onSurfaceVariant, maxLines = 1,
                )
            }
        }
    }
}
