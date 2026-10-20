package dz.kay.sqlab.ui.schema

import androidx.compose.foundation.background
import dz.kay.sqlab.ui.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import dz.kay.sqlab.engine.OraValues
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.ui.Mono
import kotlinx.coroutines.launch

private enum class Kind { NUMBER, DATE, TEXT }

private fun kindOf(type: String): Kind {
    val t = type.uppercase()
    return when {
        t.startsWith("NUMBER") || t.startsWith("INT") || t.startsWith("FLOAT") || t.startsWith("DEC") -> Kind.NUMBER
        t.startsWith("DATE") || t.startsWith("TIMESTAMP") -> Kind.DATE
        else -> Kind.TEXT
    }
}

/** The SQL literal for what the user typed; empty means NULL. */
private fun literal(value: String, kind: Kind): String {
    val v = value.trim()
    if (v.isEmpty()) return "NULL"
    return when (kind) {
        Kind.NUMBER -> v
        Kind.DATE -> if (v.uppercase() == "SYSDATE") "SYSDATE" else "DATE '$v'"
        Kind.TEXT -> "'" + value.replace("'", "''") + "'"
    }
}

private fun valueProblem(c: Session.ColumnInfo, value: String): String? {
    val v = value.trim()
    if (v.isEmpty()) return if (c.notNull || c.pk) "${c.name.lowercase()} is required (NOT NULL)." else null
    return when (kindOf(c.type)) {
        Kind.NUMBER -> if (v.toDoubleOrNull() == null) "${c.name.lowercase()}: \"$v\" is not a number." else null
        Kind.DATE -> if (v.uppercase() != "SYSDATE" && !Regex("""^\d{4}-\d{2}-\d{2}$""").matches(v)) "${c.name.lowercase()}: write dates as YYYY-MM-DD." else null
        Kind.TEXT -> null
    }
}

/** A form with one field per column that builds and runs an INSERT. */
@Composable
fun RowEditor(app: AppState, table: Session.TableInfo, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val values = remember(table.name) { mutableStateMapOf<String, String>() }
    // existing keys in referenced tables, so FK fields can be picked instead of typed
    val choices = remember(table.name) { mutableStateMapOf<String, List<String>>() }
    var error by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showProblems by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(table.name) {
        table.columns.forEach { c ->
            val target = c.fkTarget ?: return@forEach
            val refTable = target.substringBefore('(')
            val refCol = target.substringAfter('(').substringBefore(')')
            val rs = app.tableData(refTable, 200)
            val i = rs.columns.indexOfFirst { it.equals(refCol, ignoreCase = true) }
            if (i >= 0) choices[c.name] = rs.rows.mapNotNull { r -> r.getOrNull(i)?.let { OraValues.display(it) } }.distinct()
        }
    }

    val cols = table.columns
    val singlePk = cols.singleOrNull { it.pk }
    // an identity column comes back from SQLite as INTEGER PRIMARY KEY and numbers itself
    val identity = singlePk?.takeIf { it.type.equals("INTEGER", ignoreCase = true) }
    // a sequence named after the table (seq_x or x_seq) feeds a numeric key
    val sequence = singlePk?.takeIf { identity == null && kindOf(it.type) == Kind.NUMBER }?.let {
        val t = table.name.lowercase()
        app.schema.sequences.firstOrNull { s -> s.equals(sequenceNameFor(t), ignoreCase = true) || s.equals("${t}_seq", ignoreCase = true) }
    }?.lowercase()
    var useSequence by remember(table.name, sequence) { mutableStateOf(sequence != null) }
    fun auto(c: Session.ColumnInfo) = c == identity && values[c.name].isNullOrBlank()
    fun fromSequence(c: Session.ColumnInfo) = c == singlePk && sequence != null && useSequence

    val inserted = cols.filterNot { auto(it) }
    val sql = "INSERT INTO ${table.name.lowercase()} (${inserted.joinToString(", ") { it.name.lowercase() }})\n" +
        "VALUES (${inserted.joinToString(", ") { if (fromSequence(it)) "$sequence.NEXTVAL" else literal(values[it.name].orEmpty(), kindOf(it.type)) }});"
    val problems = cols.filterNot { auto(it) || fromSequence(it) }.mapNotNull { valueProblem(it, values[it.name].orEmpty()) }

    fun submit(keepOpen: Boolean) {
        if (problems.isNotEmpty()) { showProblems = true; return }
        busy = true
        scope.launch {
            val r = app.execute(sql)
            busy = false
            val e = r?.log?.firstOrNull { it.kind == LogKind.ERROR }
            if (e != null) { error = (e.text.lines().lastOrNull { it.isNotBlank() } ?: e.text) to e.hint; return@launch }
            error = null; showProblems = false; added++
            app.message = tr("Row added to {0}.", table.name.uppercase())
            if (keepOpen) values.clear() else onClose()
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        FormSheet {
            Column(Modifier.fillMaxSize().imePadding()) {
                Row(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
                    Column(Modifier.weight(1f)) {
                        Text(tr("Add row"), style = MaterialTheme.typography.titleMedium)
                        Text(table.name.uppercase() + if (added > 0) " · $added added" else "", fontSize = 12.sp, color = colors.outline, fontFamily = Mono)
                    }
                    FilledTonalButton(onClick = { submit(false) }, enabled = !busy, modifier = Modifier.padding(end = 6.dp)) { Text(tr("Insert")) }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { Text(tr("Leave a field empty for NULL."), fontSize = 12.sp, color = colors.outline) }
                    items(cols, key = { it.name }) { c ->
                        val kind = kindOf(c.type)
                        val v = values[c.name].orEmpty()
                        val seqOn = fromSequence(c)
                        Column {
                            OutlinedTextField(
                                if (seqOn) "$sequence.NEXTVAL" else v, { values[c.name] = it }, Modifier.fillMaxWidth(), singleLine = true,
                                enabled = !seqOn,
                                placeholder = if (c == identity) ({ Text(tr("auto"), fontFamily = Mono) }) else null,
                                label = {
                                    Text(c.name.lowercase() + if (c.notNull || c.pk) " *" else "", fontFamily = Mono)
                                },
                                leadingIcon = when {
                                    c.pk -> ({ Icon(Icons.Filled.Key, "Primary key", Modifier.size(18.dp), tint = colors.secondary) })
                                    c.fkTarget != null -> ({ Icon(Icons.Filled.Link, "Foreign key", Modifier.size(18.dp), tint = colors.tertiary) })
                                    else -> null
                                },
                                supportingText = {
                                    Text(
                                        when {
                                            c == identity -> "IDENTITY · numbered by Oracle, leave empty"
                                            else -> c.type.uppercase() + (c.fkTarget?.let { " → ${it.uppercase()}" } ?: "") +
                                                if (kind == Kind.DATE) " · YYYY-MM-DD or SYSDATE" else ""
                                        },
                                        fontFamily = Mono, fontSize = 11.sp,
                                    )
                                },
                                isError = showProblems && valueProblem(c, v) != null,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = when (kind) { Kind.NUMBER -> KeyboardType.Decimal; Kind.DATE -> KeyboardType.Ascii; else -> KeyboardType.Text },
                                    capitalization = KeyboardCapitalization.None,
                                    autoCorrectEnabled = false,
                                ),
                            )
                            if (c == singlePk && sequence != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FilterChip(selected = useSequence, onClick = { useSequence = !useSequence },
                                        label = { Text(tr("Use {0}.NEXTVAL", sequence.uppercase()), fontSize = 12.sp) })
                                }
                            }
                            choices[c.name]?.takeIf { it.isNotEmpty() }?.let { opts ->
                                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 2.dp)) {
                                    opts.take(40).forEach { o ->
                                        val sel = o == v
                                        Text(o, fontFamily = Mono, fontSize = 13.sp, maxLines = 1, softWrap = false,
                                            color = if (sel) colors.onSecondaryContainer else colors.onSurfaceVariant,
                                            modifier = Modifier.padding(end = 6.dp).clip(RoundedCornerShape(50))
                                                .background(if (sel) colors.secondaryContainer else colors.surfaceContainerHigh)
                                                .clickable { values[c.name] = o }
                                                .padding(horizontal = 12.dp, vertical = 6.dp))
                                    }
                                }
                            }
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
                        OutlinedButton(onClick = { submit(true) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(tr("Insert and add another")) }
                    }
                    item {
                        Text(tr("SQL"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = colors.outline,
                            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp))
                        Text(sql, fontFamily = Mono, fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
                                .horizontalScroll(rememberScrollState()).padding(12.dp))
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}
