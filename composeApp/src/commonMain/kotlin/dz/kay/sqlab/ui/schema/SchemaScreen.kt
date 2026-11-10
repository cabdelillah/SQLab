package dz.kay.sqlab.ui.schema

import dz.kay.sqlab.ui.common.HintCard
import dz.kay.sqlab.ui.trCount
import dz.kay.sqlab.ui.tr
import dz.kay.sqlab.ui.common.HintIds
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.RowSet
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.common.ResultGrid

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SchemaScreen(app: AppState, goToEditor: () -> Unit) {
    val schema = app.schema
    var expanded by remember { mutableStateOf(setOf<String>()) }
    var detail by remember { mutableStateOf<String?>(null) }
    var source by remember { mutableStateOf<Session.ObjectInfo?>(null) }
    var designing by remember { mutableStateOf(false) }
    var addingTo by remember { mutableStateOf<Session.TableInfo?>(null) }
    var addingColumnTo by remember { mutableStateOf<Session.TableInfo?>(null) }
    var dropping by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    LaunchedEffect(app.currentDb) { app.refreshSchema() }
    LaunchedEffect(app.designerRequested) {
        if (app.designerRequested) { app.designerRequested = false; designing = true }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(app.currentDb ?: "", style = MaterialTheme.typography.titleLarge)
                    Text(trCount(schema.tables.size, "{0} table", "{0} tables") + " · " + trCount(schema.views.size, "{0} view", "{0} views") + " · " + trCount(schema.objects.size, "{0} PL/SQL object", "{0} PL/SQL objects"), fontSize = 13.sp, color = colors.outline)
                }
                IconButton(onClick = { app.refreshSchema() }) { Icon(Icons.Filled.Refresh, "Refresh") }
            }
            // an empty database shows one button, in the empty state below
            if (schema.tables.isNotEmpty()) FilledTonalButton(onClick = { designing = true }, enabled = app.currentDb != null, modifier = Modifier.padding(top = 6.dp)) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("New table"))
            }
            if (schema.tables.isNotEmpty()) HintCard(app, HintIds.SCHEMA_TABLES, tr("Tap a table for its columns. Long-press it to insert its name in the editor."),
                Modifier.padding(top = 8.dp))
        }
        if (schema.tables.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.TableChart, null, Modifier.size(40.dp), tint = colors.outline)
                Text(tr("No tables yet"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Text(tr("Design one with the form, or write CREATE TABLE in the editor."), color = colors.outline, fontSize = 13.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
                FilledTonalButton(onClick = { designing = true }, enabled = app.currentDb != null) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("New table"))
                }
            }
        }
        items(schema.tables, key = { "t:" + it.name }) { t ->
            val open = t.name in expanded
            val chevron by animateFloatAsState(if (open) 180f else 0f, tween(220), label = "chevron")
            Card(
                Modifier.animateItem().fillMaxWidth().combinedClickable(
                    onClick = { expanded = if (open) expanded - t.name else expanded + t.name },
                    onLongClick = { app.insertText(t.name); app.message = tr("Inserted {0} in {1}.", t.name, app.active?.title ?: tr("the editor")) },
                ),
                colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
            ) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.TableChart, null, Modifier.size(20.dp), tint = colors.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(t.name.uppercase(), fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text(trCount(t.rowCount.toInt(), "{0} row", "{0} rows"), fontSize = 12.sp, color = colors.outline, maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
                    Icon(Icons.Filled.ExpandMore, if (open) "Collapse" else "Expand", Modifier.padding(start = 6.dp).rotate(chevron))
                }
                AnimatedVisibility(
                    open,
                    enter = expandVertically(tween(240, easing = FastOutSlowInEasing)) + fadeIn(tween(200, 60)),
                    exit = shrinkVertically(tween(200, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
                ) {
                    Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                        t.columns.forEach { c -> ColumnRow(c) }
                        FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = { addingTo = t }, label = { Text(tr("Add row")) }, leadingIcon = { Icon(Icons.Filled.Add, null, Modifier.size(16.dp)) })
                            AssistChip(onClick = { addingColumnTo = t }, label = { Text(tr("Add column")) },
                                leadingIcon = { Icon(Icons.Filled.ViewColumn, null, Modifier.size(16.dp)) })
                            AssistChip(onClick = { detail = t.name }, label = { Text(tr("Data & DDL")) }, leadingIcon = { Icon(Icons.Filled.Visibility, null, Modifier.size(16.dp)) })
                            AssistChip(onClick = {
                                app.insertText("\nSELECT * FROM ${t.name.lowercase()};\n")
                                goToEditor()
                            }, label = { Text(tr("SELECT *")) }, leadingIcon = { Icon(Icons.Filled.Terminal, null, Modifier.size(16.dp)) })
                            AssistChip(onClick = { dropping = t.name }, label = { Text(tr("Drop")) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(16.dp), tint = colors.error) })
                        }
                    }
                }
            }
        }
        if (schema.views.isNotEmpty()) {
            item { Section("Views") }
            items(schema.views, key = { "v:$it" }) { v -> SimpleRow(Icons.Filled.Visibility, v.uppercase(), "view") { detail = v } }
        }
        if (schema.sequences.isNotEmpty()) {
            item { Section("Sequences") }
            items(schema.sequences, key = { "s:$it" }) { s -> SimpleRow(Icons.Filled.Functions, s.uppercase(), "sequence") { app.insertText("${s.lowercase()}.NEXTVAL") } }
        }
        if (schema.types.isNotEmpty()) {
            item { Section("Types") }
            items(schema.types, key = { "t:" + it.name }) { t ->
                val sub = when (t.kind) {
                    "OBJECT" -> tr("object") + " · " + t.attributes.joinToString { it.first.lowercase() }
                    "VARRAY" -> "VARRAY(${t.limit}) OF ${t.element}"
                    "INCOMPLETE" -> tr("announced, not defined yet")
                    else -> "TABLE OF ${t.element}"
                }
                SimpleRow(Icons.Filled.Category, t.name, sub) { source = Session.ObjectInfo(t.name, "TYPE", null, "VALID", t.source) }
            }
        }
        if (schema.objects.isNotEmpty()) {
            item { Section("Procedures, functions and triggers") }
            items(schema.objects, key = { "o:" + it.name }) { o ->
                val sub = o.type.lowercase() + (o.tableName?.let { " on ${it.uppercase()}" } ?: "") +
                    (if (o.status == "INVALID") " · has errors" else if (o.status == "DISABLED") " · disabled" else "")
                SimpleRow(if (o.type == "TRIGGER") Icons.Filled.Bolt else Icons.Filled.Functions, o.name.uppercase(), sub, error = o.status == "INVALID") { source = o }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }

    if (designing) {
        TableDesigner(app, onClose = { designing = false }, onOpenInEditor = { sql ->
            designing = false
            app.newScript(sql + "\n")
            goToEditor()
        })
    }
    addingTo?.let { t -> RowEditor(app, t, onClose = { addingTo = null }) }
    addingColumnTo?.let { t ->
        AddColumnForm(app, t, onClose = { addingColumnTo = null }, onOpenInEditor = { sql ->
            addingColumnTo = null
            app.newScript(sql + "\n")
            goToEditor()
        })
    }
    dropping?.let { name ->
        val referencedBy = schema.tables.filter { o -> o.name != name && o.columns.any { it.fkTarget?.substringBefore('(').equals(name, ignoreCase = true) } }
        AlertDialog(
            onDismissRequest = { dropping = null },
            title = { Text(tr("Drop {0}?", name.uppercase())) },
            text = {
                Column {
                    Text(tr("This deletes the table and all its rows. It can't be undone."))
                    if (referencedBy.isNotEmpty()) Text(
                        "Referenced by " + referencedBy.joinToString { it.name.uppercase() } + ", so CASCADE CONSTRAINTS is added.",
                        color = colors.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                    Text("DROP TABLE ${name.lowercase()}" + (if (referencedBy.isNotEmpty()) " CASCADE CONSTRAINTS" else "") + ";",
                        fontFamily = Mono, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val sql = "DROP TABLE ${name.lowercase()}" + (if (referencedBy.isNotEmpty()) " CASCADE CONSTRAINTS" else "") + ";"
                    dropping = null
                    scope.launch {
                        val r = app.execute(sql)
                        val e = r?.log?.firstOrNull { it.kind == dz.kay.sqlab.engine.LogKind.ERROR }
                        app.message = if (e != null) e.text.lines().last { it.isNotBlank() } else tr("Table {0} dropped.", name.uppercase())
                    }
                }) { Text(tr("Drop"), color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { dropping = null }) { Text(tr("Cancel")) } },
        )
    }

    detail?.let { name ->
        ModalBottomSheet(onDismissRequest = { detail = null }) {
            TableDetail(app, name)
        }
    }
    source?.let { o ->
        ModalBottomSheet(onDismissRequest = { source = null }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(o.name.uppercase(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        app.newScript(o.source.trimEnd() + "\n/\n")
                        source = null
                        goToEditor()
                    }) { Text(tr("Open in editor")) }
                }
                SelectionContainer {
                    Text(o.source, fontFamily = Mono, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().height(420.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(vertical = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun ColumnRow(c: Session.ColumnInfo) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(22.dp)) {
            when {
                c.pk -> Icon(Icons.Filled.Key, "Primary key", Modifier.size(16.dp), tint = colors.secondary)
                c.fkTarget != null -> Icon(Icons.Filled.Link, "Foreign key", Modifier.size(16.dp), tint = colors.tertiary)
            }
        }
        Text(c.name.lowercase(), fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(c.type.uppercase() + if (c.notNull && !c.pk) " NOT NULL" else "", fontFamily = Mono, fontSize = 12.sp, color = colors.onSurfaceVariant)
            c.fkTarget?.let { Text("→ " + it.uppercase(), fontFamily = Mono, fontSize = 11.sp, color = colors.tertiary) }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(tr(title).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
}

@Composable
private fun SimpleRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, error: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerLow)
            .combinedClickableCompat(onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = if (error) colors.error else colors.primary)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(subtitle, fontSize = 12.sp, color = if (error) colors.error else colors.outline)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit) = this.combinedClickable(onClick = onClick)

@Composable
private fun TableDetail(app: AppState, name: String) {
    var tab by remember { mutableStateOf(0) }
    var data by remember { mutableStateOf<RowSet?>(null) }
    var ddl by remember { mutableStateOf("") }
    LaunchedEffect(name) {
        data = app.tableData(name)
        ddl = app.ddlOf(name)
    }
    Column(Modifier.fillMaxWidth().height(520.dp)) {
        Text(name.uppercase(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 16.dp))
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(tr("Data")) })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(tr("DDL")) })
        }
        when (tab) {
            0 -> data?.let { ResultGrid(it.columns, it.rows, Modifier.fillMaxSize()) }
            else -> SelectionContainer {
                Text(ddl.ifEmpty { "(view)" }, fontFamily = Mono, fontSize = 13.sp,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(16.dp))
            }
        }
    }
}

