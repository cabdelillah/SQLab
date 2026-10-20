package dz.kay.sqlab.ui.schema

import androidx.compose.animation.AnimatedVisibility
import dz.kay.sqlab.ui.tr
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.LogKind
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.ui.Mono
import kotlinx.coroutines.launch

/** The Oracle types the course uses, with what their size fields mean. */
internal enum class ColType(val label: String, val sizeHint: String?, val scaleHint: String?, val defaultSize: String) {
    NUMBER("NUMBER", "precision", "scale", ""),
    VARCHAR2("VARCHAR2", "length", null, "30"),
    CHAR("CHAR", "length", null, "1"),
    DATE("DATE", null, null, ""),
}

/** How a numeric primary key gets its values. */
internal enum class AutoNum(val label: String) { NONE("None"), IDENTITY("Identity"), SEQUENCE("Sequence") }

internal class ColumnDraft(name: String = "", type: ColType = ColType.VARCHAR2) {
    var name by mutableStateOf(name)
    var type by mutableStateOf(type)
    var size by mutableStateOf(type.defaultSize)
    var scale by mutableStateOf("")
    var pk by mutableStateOf(false)
    var notNull by mutableStateOf(false)
    var unique by mutableStateOf(false)
    var default by mutableStateOf("")
    var check by mutableStateOf("")
    var refTable by mutableStateOf<String?>(null)
    var refColumn by mutableStateOf<String?>(null)
    var showMore by mutableStateOf(false)
    var autoNum by mutableStateOf(AutoNum.NONE)

    fun typeSql(): String = when (type) {
        ColType.DATE -> "DATE"
        ColType.NUMBER -> when {
            size.isBlank() -> "NUMBER"
            scale.isBlank() -> "NUMBER(${size.trim()})"
            else -> "NUMBER(${size.trim()},${scale.trim()})"
        }
        else -> "${type.label}(${size.trim().ifEmpty { type.defaultSize }})"
    }
}

private val identifier = Regex("^[A-Za-z][A-Za-z0-9_\$#]{0,29}$")
private val reserved = setOf(
    "ACCESS", "ADD", "ALL", "ALTER", "AND", "ANY", "AS", "ASC", "BETWEEN", "BY", "CHAR", "CHECK", "COLUMN", "CREATE",
    "DATE", "DEFAULT", "DELETE", "DESC", "DISTINCT", "DROP", "ELSE", "EXISTS", "FROM", "GROUP", "HAVING", "IN", "INDEX",
    "INSERT", "INTO", "IS", "LEVEL", "LIKE", "NOT", "NULL", "NUMBER", "OF", "ON", "OR", "ORDER", "SELECT", "SET",
    "SIZE", "TABLE", "THEN", "TO", "UNION", "UNIQUE", "UPDATE", "USER", "VALUES", "VARCHAR2", "VIEW", "WHERE", "WITH",
)

/** Why [name] can't be an Oracle identifier, or null when it's fine. */
internal fun identifierProblem(name: String, what: String): String? = when {
    name.isBlank() -> "Give the $what a name."
    !identifier.matches(name.trim()) -> "\"${name.trim()}\": a $what name starts with a letter and uses letters, digits and _ (30 characters max)."
    name.trim().uppercase() in reserved -> "${name.trim().uppercase()} is a reserved word in Oracle; pick another $what name."
    else -> null
}

/** A column's type and inline constraints, shared by CREATE TABLE and ALTER TABLE … ADD. */
internal fun columnBody(c: ColumnDraft, identity: Boolean = false, inlinePk: Boolean = false, inlineRef: String? = null): String {
    val sb = StringBuilder(c.typeSql())
    if (identity) sb.append(" GENERATED ALWAYS AS IDENTITY")
    else if (c.default.isNotBlank()) sb.append(" DEFAULT ").append(c.default.trim())
    if (inlinePk) sb.append(" PRIMARY KEY")
    if (c.notNull && !c.pk) sb.append(" NOT NULL")
    if (c.unique && !c.pk) sb.append(" UNIQUE")
    if (c.check.isNotBlank()) sb.append(" CHECK (").append(c.check.trim()).append(")")
    inlineRef?.let { sb.append(" ").append(it) }
    return sb.toString()
}

/** Builds the CREATE TABLE statement, or lists what's missing. */
/** Auto-numbering only applies to a NUMBER column that is the table's only primary key. */
internal fun autoNumOf(c: ColumnDraft, cols: List<ColumnDraft>): AutoNum =
    if (c.pk && c.type == ColType.NUMBER && cols.count { it.pk } == 1) c.autoNum else AutoNum.NONE

/** Oracle's usual name for a table's sequence, kept within 30 characters. */
internal fun sequenceNameFor(table: String) = "seq_" + table.trim().lowercase().take(26)

internal fun buildCreateTable(
    table: String, cols: List<ColumnDraft>, existing: List<String>, sequences: List<String> = emptyList(),
): Pair<String, List<String>> {
    val problems = ArrayList<String>()
    identifierProblem(table, "table")?.let { problems += it }
    if (table.isNotBlank() && existing.any { it.equals(table.trim(), ignoreCase = true) })
        problems += tr("A table called {0} already exists.", table.trim().uppercase())
    if (cols.isEmpty()) problems += "Add at least one column."
    cols.forEachIndexed { i, c -> identifierProblem(c.name, "column")?.let { problems += tr("Column {0}: {1}", i + 1, it) } }
    cols.groupBy { it.name.trim().uppercase() }.filter { it.key.isNotEmpty() && it.value.size > 1 }
        .keys.forEach { problems += tr("Two columns are called {0}.", it) }
    cols.forEach { c ->
        if (c.size.isNotBlank() && c.size.trim().toIntOrNull() == null) problems += tr("{0}: the size must be a number.", c.name.ifBlank { tr("A column") })
        if (c.scale.isNotBlank() && c.scale.trim().toIntOrNull() == null) problems += tr("{0}: the scale must be a number.", c.name.ifBlank { tr("A column") })
        if (c.refTable != null && c.refColumn == null) problems += tr("{0}: choose the referenced column.", c.name.ifBlank { tr("A column") })
        if (autoNumOf(c, cols) == AutoNum.IDENTITY && c.default.isNotBlank()) problems += tr("{0}: an identity column can't also have a DEFAULT.", c.name)
    }
    val wantsSequence = cols.any { autoNumOf(it, cols) == AutoNum.SEQUENCE }
    if (wantsSequence && table.isNotBlank() && sequences.any { it.equals(sequenceNameFor(table), ignoreCase = true) })
        problems += tr("A sequence called {0} already exists.", sequenceNameFor(table).uppercase())

    val t = table.trim().lowercase()
    val pks = cols.filter { it.pk }
    val lines = ArrayList<String>()
    val width = (cols.maxOfOrNull { it.name.trim().length } ?: 0).coerceAtLeast(4)
    cols.forEach { c ->
        lines += "    " + c.name.trim().lowercase().padEnd(width) + "  " +
            columnBody(c, identity = autoNumOf(c, cols) == AutoNum.IDENTITY, inlinePk = c.pk && pks.size == 1)
    }
    if (pks.size > 1) lines += "    CONSTRAINT pk_$t PRIMARY KEY (${pks.joinToString(", ") { it.name.trim().lowercase() }})"
    cols.filter { it.refTable != null && it.refColumn != null }.forEach { c ->
        val col = c.name.trim().lowercase()
        lines += "    CONSTRAINT fk_${t}_$col FOREIGN KEY ($col) REFERENCES ${c.refTable!!.lowercase()}(${c.refColumn!!.lowercase()})"
    }
    val create = "CREATE TABLE $t (\n" + lines.joinToString(",\n") + "\n);"
    val seq = if (wantsSequence) "\n\nCREATE SEQUENCE ${sequenceNameFor(table)} START WITH 1 INCREMENT BY 1;" else ""
    return create + seq to problems
}

/** Full-screen form that builds a CREATE TABLE statement, shows it live, and runs it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TableDesigner(app: AppState, onClose: () -> Unit, onOpenInEditor: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var table by remember { mutableStateOf("") }
    val cols = remember { mutableStateListOf(ColumnDraft("id", ColType.NUMBER).apply { size = "6"; pk = true }) }
    var error by remember { mutableStateOf<Pair<String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showProblems by remember { mutableStateOf(false) }
    val tables = app.schema.tables
    val (ddl, problems) = buildCreateTable(table, cols, tables.map { it.name }, app.schema.sequences)
    val withSequence = cols.any { autoNumOf(it, cols) == AutoNum.SEQUENCE }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        FormSheet {
            Column(Modifier.fillMaxSize().imePadding()) {
                // ---- top bar
                Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Cancel") }
                    Column(Modifier.weight(1f)) {
                        Text(tr("New table"), style = MaterialTheme.typography.titleMedium)
                        Text(tr("in {0}", app.currentDb ?: ""), fontSize = 12.sp, color = colors.outline)
                    }
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = {
                            if (problems.isNotEmpty()) { showProblems = true; return@FilledTonalButton }
                            busy = true
                            scope.launch {
                                val r = app.execute(ddl)
                                busy = false
                                val e = r?.log?.firstOrNull { it.kind == LogKind.ERROR }
                                if (r == null) error = "No database is open." to ""
                                else if (e != null) error = (e.text.lines().lastOrNull { it.isNotBlank() } ?: e.text) to e.hint
                                else {
                                    app.message = if (withSequence) tr("Table {0} created with sequence {1}.", table.trim().uppercase(), sequenceNameFor(table).uppercase())
                                        else tr("Table {0} created.", table.trim().uppercase())
                                    onClose()
                                }
                            }
                        },
                        modifier = Modifier.padding(end = 6.dp),
                    ) { Text(tr("Create")) }
                }

                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        OutlinedTextField(
                            table, { table = it.replace(" ", "_") }, Modifier.fillMaxWidth(),
                            label = { Text(tr("Table name")) }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                            isError = showProblems && identifierProblem(table, "table") != null,
                        )
                    }
                    item {
                        Text(tr("COLUMNS"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = colors.outline,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                    itemsIndexed(cols, key = { _, c -> c.hashCode() }) { i, c ->
                        Box(Modifier.animateItem()) { ColumnCard(
                            c, i, cols.size, tables, showProblems, autoNumAllowed = c.pk && c.type == ColType.NUMBER && cols.count { it.pk } == 1,
                            sequenceName = sequenceNameFor(table.ifBlank { "table" }),
                            onMove = { d -> val j = i + d; if (j in cols.indices) { val x = cols.removeAt(i); cols.add(j, x) } },
                            onDelete = { cols.removeAt(i) },
                        ) }
                    }
                    item {
                        OutlinedButton(onClick = { cols.add(ColumnDraft()) }, Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Add column"))
                        }
                    }
                    if (showProblems && problems.isNotEmpty()) item {
                        Notice(colors.error) { problems.forEach { Text("• $it", fontSize = 13.sp) } }
                    }
                    error?.let { (msg, hint) ->
                        item {
                            Notice(colors.error) {
                                Text(msg, fontFamily = Mono, fontSize = 13.sp, color = colors.error, fontWeight = FontWeight.SemiBold)
                                if (hint.isNotEmpty()) Text(hint, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                    }
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                            Text(tr("SQL"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = colors.outline,
                                modifier = Modifier.weight(1f))
                            TextButton(onClick = { onOpenInEditor(ddl) }) { Text(tr("Open in editor")) }
                        }
                        Text(
                            ddl, fontFamily = Mono, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
                                .horizontalScroll(rememberScrollState()).padding(12.dp),
                        )
                        Text(tr("This is the statement Create runs. It updates as you edit the form."), fontSize = 12.sp, color = colors.outline,
                            modifier = Modifier.padding(top = 4.dp, bottom = 24.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnCard(
    c: ColumnDraft, index: Int, count: Int, tables: List<Session.TableInfo>, showProblems: Boolean,
    autoNumAllowed: Boolean, sequenceName: String,
    onMove: (Int) -> Unit, onDelete: () -> Unit,
    allowPk: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Card(colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    c.pk -> Icon(Icons.Filled.Key, null, Modifier.size(18.dp), tint = colors.secondary)
                    c.refTable != null -> Icon(Icons.Filled.Link, null, Modifier.size(18.dp), tint = colors.tertiary)
                    else -> Text("${index + 1}", fontFamily = Mono, fontSize = 13.sp, color = colors.outline, modifier = Modifier.width(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                OutlinedTextField(
                    c.name, { c.name = it.replace(" ", "_") }, Modifier.weight(1f),
                    placeholder = { Text(tr("column name")) }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    isError = showProblems && identifierProblem(c.name, "column") != null,
                )
                Column {
                    IconButton(onClick = { onMove(-1) }, enabled = index > 0, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.ArrowUpward, "Move up", Modifier.size(18.dp))
                    }
                    IconButton(onClick = { onMove(1) }, enabled = index < count - 1, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.ArrowDownward, "Move down", Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Remove column", tint = colors.onSurfaceVariant) }
            }
            // type
            FlowRow(Modifier.padding(top = 6.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ColType.entries.forEach { t ->
                    FilterChip(selected = c.type == t, onClick = {
                        if (c.type != t) { c.type = t; c.size = t.defaultSize; c.scale = "" }
                    }, label = { Text(t.label, fontFamily = Mono, fontSize = 13.sp) })
                }
            }
            if (c.type.sizeHint != null) {
                Row(Modifier.padding(top = 4.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        c.size, { c.size = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f),
                        label = { Text(c.type.sizeHint.orEmpty()) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { if (c.type == ColType.NUMBER) Text(tr("any")) },
                    )
                    if (c.type.scaleHint != null) OutlinedTextField(
                        c.scale, { c.scale = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f),
                        label = { Text(c.type.scaleHint.orEmpty()) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        enabled = c.size.isNotBlank(),
                    )
                }
            }
            // constraints
            FlowRow(Modifier.padding(top = 6.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (allowPk) FilterChip(selected = c.pk, onClick = { c.pk = !c.pk }, label = { Text(tr("Primary key")) },
                    leadingIcon = { Icon(Icons.Filled.Key, null, Modifier.size(16.dp)) })
                FilterChip(selected = c.notNull || c.pk, enabled = !c.pk, onClick = { c.notNull = !c.notNull }, label = { Text(tr("NOT NULL")) })
                FilterChip(selected = c.unique, enabled = !c.pk, onClick = { c.unique = !c.unique }, label = { Text(tr("UNIQUE")) })
                FilterChip(selected = c.showMore || c.default.isNotBlank() || c.check.isNotBlank(), onClick = { c.showMore = !c.showMore },
                    label = { Text(tr("DEFAULT / CHECK")) })
            }
            AnimatedVisibility(autoNumAllowed, enter = expandVertically(tween(200)) + fadeIn(), exit = shrinkVertically(tween(180)) + fadeOut()) {
                Column(Modifier.padding(top = 8.dp, end = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(colors.surfaceContainerHigh).padding(10.dp)) {
                    Text(tr("Auto-number"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AutoNum.entries.forEach { a ->
                            FilterChip(selected = c.autoNum == a, onClick = { c.autoNum = a }, label = { Text(tr(a.label)) })
                        }
                    }
                    Text(
                        when (c.autoNum) {
                            AutoNum.NONE -> "You type each ${c.name.ifBlank { "id" }} yourself."
                            AutoNum.IDENTITY -> "Oracle numbers new rows itself (GENERATED ALWAYS AS IDENTITY, Oracle 12c+). " +
                                "Leave the column out of your INSERTs."
                            AutoNum.SEQUENCE -> "Also creates ${sequenceName.uppercase()}. Insert with ${sequenceName}.NEXTVAL; " +
                                "Add row does it for you."
                        },
                        fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            AnimatedVisibility(c.showMore, enter = expandVertically(tween(200)) + fadeIn(), exit = shrinkVertically(tween(180)) + fadeOut()) {
                Column(Modifier.padding(top = 4.dp, end = 8.dp)) {
                    OutlinedTextField(c.default, { c.default = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text(tr("DEFAULT")) }, placeholder = { Text(if (c.type == ColType.DATE) "SYSDATE" else if (c.type == ColType.NUMBER) "0" else "'value'") },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono))
                    OutlinedTextField(c.check, { c.check = it }, Modifier.fillMaxWidth().padding(top = 4.dp), singleLine = true,
                        label = { Text(tr("CHECK (condition)")) },
                        placeholder = { Text(if (c.type == ColType.NUMBER) "${c.name.ifBlank { "col" }} BETWEEN 0 AND 20" else "${c.name.ifBlank { "col" }} IN ('A','B')") },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
                }
            }
            // foreign key
            if (tables.isNotEmpty()) {
                Row(Modifier.padding(top = 6.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("References"), fontSize = 13.sp, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, modifier = Modifier.padding(end = 8.dp))
                    Picker(
                        label = c.refTable?.uppercase() ?: "none",
                        options = listOf("none") + tables.map { it.name.uppercase() },
                        modifier = Modifier.weight(1f),
                    ) { choice ->
                        if (choice == "none") { c.refTable = null; c.refColumn = null }
                        else {
                            val t = tables.first { it.name.equals(choice, ignoreCase = true) }
                            c.refTable = t.name
                            val target = t.columns.firstOrNull { it.pk } ?: t.columns.firstOrNull()
                            c.refColumn = target?.name
                            target?.let { matchType(c, it.type) }
                        }
                    }
                    c.refTable?.let { rt ->
                        val t = tables.firstOrNull { it.name == rt }
                        Spacer(Modifier.width(6.dp))
                        Picker(
                            label = c.refColumn?.lowercase() ?: "column",
                            options = t?.columns?.map { it.name.lowercase() }.orEmpty(),
                            modifier = Modifier.weight(1f),
                        ) { choice ->
                            c.refColumn = t?.columns?.firstOrNull { it.name.equals(choice, ignoreCase = true) }?.name
                            t?.columns?.firstOrNull { it.name.equals(choice, ignoreCase = true) }?.let { matchType(c, it.type) }
                        }
                    }
                }
            }
        }
    }
}

/** A foreign key column should have the referenced column's type. */
private fun matchType(c: ColumnDraft, sqlType: String) {
    val m = Regex("""^\s*(\w+)\s*(?:\(\s*(\d+)\s*(?:,\s*(\d+)\s*)?\))?""").find(sqlType.uppercase()) ?: return
    val t = ColType.entries.firstOrNull { it.label == m.groupValues[1] } ?: return
    c.type = t
    c.size = m.groupValues[2]
    c.scale = m.groupValues[3]
}

@Composable
internal fun Picker(label: String, options: List<String>, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh)
                .clickable { open = true }.padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontFamily = Mono, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            options.forEach { o -> DropdownMenuItem(text = { Text(o, fontFamily = Mono) }, onClick = { open = false; onPick(o) }) }
        }
    }
}

@Composable
internal fun Notice(tint: androidx.compose.ui.graphics.Color, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.10f)).padding(12.dp)) {
        Icon(Icons.Filled.Error, null, Modifier.size(18.dp), tint = tint)
        Spacer(Modifier.width(8.dp))
        Column { content() }
    }
}

/** Full-screen form surface that rises in when opened. */
@Composable
internal fun FormSheet(content: @Composable () -> Unit) {
    val shown = remember { MutableTransitionState(false).apply { targetState = true } }
    AnimatedVisibility(
        shown,
        enter = slideInVertically(tween(280, easing = FastOutSlowInEasing)) { it / 10 } + fadeIn(tween(200)),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() }
    }
}
