package dz.kay.sqlab.ui.schema

import androidx.compose.foundation.background
import dz.kay.sqlab.ui.tr
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.LogKind
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.ui.Mono
import kotlinx.coroutines.launch

/** Builds ALTER TABLE … ADD for [cols], or lists what Oracle would refuse. */
internal fun buildAddColumns(table: Session.TableInfo, cols: List<ColumnDraft>): Pair<String, List<String>> {
    val problems = ArrayList<String>()
    if (cols.isEmpty()) problems += "Add at least one column."
    val existing = table.columns.map { it.name.uppercase() }.toSet()
    cols.forEachIndexed { i, c ->
        val label = c.name.ifBlank { "Column ${i + 1}" }
        identifierProblem(c.name, "column")?.let { problems += tr("Column {0}: {1}", i + 1, it) }
        if (c.name.trim().uppercase() in existing) problems += tr("{0} already has a column called {1} (ORA-01430).", table.name.uppercase(), c.name.trim().uppercase())
        if (c.size.isNotBlank() && c.size.trim().toIntOrNull() == null) problems += tr("{0}: the size must be a number.", label)
        if (c.refTable != null && c.refColumn == null) problems += tr("{0}: choose the referenced column.", label)
        // Oracle can't fill a mandatory column for rows that are already there
        if (c.notNull && c.default.isBlank() && table.rowCount > 0)
            problems += tr("{0}: {1} already has {2} row(s), so a NOT NULL column needs a DEFAULT (ORA-01758).", label, table.name.uppercase(), table.rowCount)
    }
    cols.groupBy { it.name.trim().uppercase() }.filter { it.key.isNotEmpty() && it.value.size > 1 }.keys
        .forEach { problems += tr("Two new columns are called {0}.", it) }

    val t = table.name.lowercase()
    fun def(c: ColumnDraft): String {
        val col = c.name.trim().lowercase()
        val ref = if (c.refTable != null && c.refColumn != null)
            "CONSTRAINT fk_${t}_$col REFERENCES ${c.refTable!!.lowercase()}(${c.refColumn!!.lowercase()})" else null
        return col + " " + columnBody(c, inlineRef = ref)
    }
    val sql = if (cols.size == 1) "ALTER TABLE $t ADD ${def(cols[0])};"
    else "ALTER TABLE $t ADD (\n" + cols.joinToString(",\n") { "    " + def(it) } + "\n);"
    return sql to problems
}

/** Full-screen form that adds columns to an existing table with ALTER TABLE … ADD. */
@Composable
fun AddColumnForm(app: AppState, table: Session.TableInfo, onClose: () -> Unit, onOpenInEditor: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val cols = remember { mutableStateListOf(ColumnDraft()) }
    var showProblems by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Pair<String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val others = app.schema.tables.filter { it.name != table.name }
    val (sql, problems) = buildAddColumns(table, cols)

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        FormSheet {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Cancel") }
                    Column(Modifier.weight(1f)) {
                        Text("Add column" + if (cols.size > 1) "s" else "", style = MaterialTheme.typography.titleMedium)
                        Text(table.name.uppercase() + " · ${table.columns.size} columns, ${table.rowCount} rows",
                            fontSize = 12.sp, color = colors.outline, fontFamily = Mono, maxLines = 1)
                    }
                    FilledTonalButton(
                        enabled = !busy,
                        onClick = {
                            if (problems.isNotEmpty()) { showProblems = true; return@FilledTonalButton }
                            busy = true
                            scope.launch {
                                val r = app.execute(sql)
                                busy = false
                                val e = r?.log?.firstOrNull { it.kind == LogKind.ERROR }
                                if (r == null) error = "No database is open." to ""
                                else if (e != null) error = (e.text.lines().lastOrNull { it.isNotBlank() } ?: e.text) to e.hint
                                else {
                                    app.message = if (cols.size == 1) tr("Column {0} added to {1}.", cols[0].name.trim().uppercase(), table.name.uppercase())
                                        else tr("{0} columns added to {1}.", cols.size, table.name.uppercase())
                                    onClose()
                                }
                            }
                        },
                        modifier = Modifier.padding(end = 6.dp),
                    ) { Text(tr("Add")) }
                }

                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        Text(
                            "Existing columns: " + table.columns.joinToString(", ") { it.name.lowercase() },
                            fontSize = 12.sp, color = colors.outline, fontFamily = Mono,
                        )
                    }
                    itemsIndexed(cols, key = { _, c -> c.hashCode() }) { i, c ->
                        Box(Modifier.animateItem()) {
                            ColumnCard(
                                c, i, cols.size, others, showProblems, autoNumAllowed = false, sequenceName = "",
                                onMove = { d -> val j = i + d; if (j in cols.indices) { val x = cols.removeAt(i); cols.add(j, x) } },
                                onDelete = { if (cols.size > 1) cols.removeAt(i) },
                                allowPk = false,
                            )
                        }
                    }
                    item {
                        OutlinedButton(onClick = { cols.add(ColumnDraft()) }, Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Another column"))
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
                            androidx.compose.material3.TextButton(onClick = { onOpenInEditor(sql) }) { Text(tr("Open in editor")) }
                        }
                        Text(
                            sql, fontFamily = Mono, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
                                .horizontalScroll(rememberScrollState()).padding(12.dp),
                        )
                        Text(tr("Existing rows get NULL in the new column, or its DEFAULT if you set one."),
                            fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
                        )
                    }
                }
            }
        }
    }
}
