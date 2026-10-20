package dz.kay.sqlab.ui.files

import androidx.compose.foundation.layout.size
import androidx.compose.ui.text.style.TextOverflow
import dz.kay.sqlab.ui.common.HintCard
import dz.kay.sqlab.ui.tr
import dz.kay.sqlab.ui.common.HintIds
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.platform.FileActions
import kotlinx.coroutines.launch

private sealed class Dialog {
    data object NewDb : Dialog()
    data class RenameDb(val name: String) : Dialog()
    data class DeleteDb(val name: String) : Dialog()
    data class RenameScript(val name: String) : Dialog()
    data class DeleteScript(val name: String) : Dialog()
}

@Composable
fun FilesScreen(app: AppState, files: FileActions, goToSchema: () -> Unit = {}, goToEditor: () -> Unit) {
    var dialog by remember { mutableStateOf<Dialog?>(null) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                FilledTonalButton(onClick = { dialog = Dialog.NewDb }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("Database")) }
                FilledTonalButton(onClick = { app.newScript(); goToEditor() }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("Script")) }
                OutlinedButton(onClick = { files.pick { f -> if (f != null) app.importFile(f.name, f.bytes) } }) {
                    Icon(Icons.Filled.FileOpen, null); Spacer(Modifier.width(6.dp)); Text(tr("Open"))
                }
            }
            HintCard(app, HintIds.FILES_OPEN, tr("Open accepts .sql scripts, .db databases and .json exercise sets. Use ⋮ on a file to share it."))
        }
        item { Header("Databases") }
        items(app.databases, key = { "db:$it" }) { name ->
            val current = name == app.currentDb
            var menu by remember { mutableStateOf(false) }
            ListItem(
                headlineContent = { Text(name, fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal) },
                supportingContent = { if (current) Text(tr("Open now"), color = colors.primary, fontSize = 12.sp) },
                leadingContent = { Icon(if (current) Icons.Filled.CheckCircle else Icons.Filled.Storage, null, tint = if (current) colors.primary else colors.onSurfaceVariant) },
                trailingContent = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Actions for $name") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(tr("Open")) }, onClick = { menu = false; app.openDatabase(name) })
                            DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { menu = false; dialog = Dialog.RenameDb(name) })
                            DropdownMenuItem(text = { Text(tr("View as SQL")) }, onClick = { menu = false; app.openDatabaseScript(name); goToEditor() })
                            DropdownMenuItem(text = { Text(tr("Duplicate")) }, onClick = { menu = false; app.duplicateDatabase(name) })
                            DropdownMenuItem(text = { Text(tr("Share .db file")) }, onClick = {
                                menu = false
                                scope.launch { app.databaseBytes(name)?.let { files.share("$name.db", it, "application/x-sqlite3") } }
                            })
                            DropdownMenuItem(text = { Text(tr("Delete"), color = colors.error) }, onClick = { menu = false; dialog = Dialog.DeleteDb(name) })
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = colors.surface),
                modifier = Modifier.clickable { app.openDatabase(name) },
            )
        }
        item { Header("Scripts") }
        items(app.scripts, key = { "s:$it" }) { name ->
            var menu by remember { mutableStateOf(false) }
            val open = app.tabs.any { it.fileName == name }
            ListItem(
                headlineContent = { Text(name.removeSuffix(".sql")) },
                supportingContent = { if (open) Text(tr("Open in a tab"), fontSize = 12.sp, color = colors.primary) },
                leadingContent = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null) },
                trailingContent = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Actions for $name") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { menu = false; dialog = Dialog.RenameScript(name) })
                            DropdownMenuItem(text = { Text(tr("Share")) }, onClick = {
                                menu = false
                                files.share(name, app.scriptText(name).encodeToByteArray(), "application/sql")
                            })
                            DropdownMenuItem(text = { Text(tr("Delete"), color = colors.error) }, onClick = { menu = false; dialog = Dialog.DeleteScript(name) })
                        }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = colors.surface),
                modifier = Modifier.clickable { app.openScript(name); goToEditor() },
            )
        }
        item {
            Spacer(Modifier.height(16.dp))
            if (app.courseSamplesMissing) {
                TextButton(onClick = { app.addCourseSamples() }) { Text(tr("Add the course samples (commandes and the revision scripts)")) }
            } else {
                TextButton(onClick = { app.resetSampleDatabase() }) { Text(tr("Restore the sample database \"commandes\"")) }
            }
        }
    }

    when (val d = dialog) {
        is Dialog.NewDb -> {
            var name by remember { mutableStateOf("") }
            // "empty", "sample" or "file"
            var start by remember { mutableStateOf("empty") }
            var picked by remember { mutableStateOf<dz.kay.sqlab.platform.PickedFile?>(null) }
            val taken = app.databases.any { it.equals(name.trim(), ignoreCase = true) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(tr("New database")) },
                text = {
                    Column {
                        OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true, isError = taken,
                            supportingText = { if (taken) Text(tr("That name is already used.")) })
                        Text(tr("START WITH"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
                            color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                        StartChoice(start == "empty", "Empty", "Design your own tables next, with a form.") { start = "empty" }
                        StartChoice(start == "sample", "Sample tables", "client, article, commande, ligne_cmd with test data.") { start = "sample" }
                        StartChoice(start == "file", "From a file", "A .db database, or a .sql script that creates the tables.") { start = "file" }
                        if (start == "file") {
                            OutlinedButton(
                                onClick = {
                                    files.pick { f ->
                                        if (f != null) {
                                            picked = f
                                            // name the database after the file unless a name was typed
                                            if (name.isBlank()) name = f.name.substringBeforeLast('.').take(40)
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            ) {
                                Icon(Icons.Filled.FileOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                                Text(picked?.name ?: tr("Choose a .db or .sql file"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            picked?.let { f ->
                                val ok = f.name.lowercase().let { n -> n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3") || n.endsWith(".sql") }
                                Text(
                                    if (!ok) tr("Choose a .db or .sql file")
                                    else if (f.name.lowercase().endsWith(".sql")) tr("The script runs in the new database.")
                                    else tr("The database file is copied as it is."),
                                    fontSize = 12.sp, color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    val fileOk = picked?.name?.lowercase()?.let { n -> n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3") || n.endsWith(".sql") } == true
                    TextButton(enabled = name.isNotBlank() && !taken && (start != "file" || fileOk), onClick = {
                        dialog = null
                        when (start) {
                            "file" -> picked?.let { f -> app.createDatabaseFromFile(name, f.name, f.bytes); goToSchema() }
                            "sample" -> app.createDatabase(name, true)
                            else -> { app.createDatabase(name, false); app.designerRequested = true; goToSchema() }
                        }
                    }) { Text(tr("Create")) }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text(tr("Cancel")) } },
            )
        }
        is Dialog.RenameDb -> RenameDialog("Rename database", d.name, { dialog = null }) { app.renameDatabase(d.name, it) }
        is Dialog.RenameScript -> RenameDialog("Rename script", d.name.removeSuffix(".sql"), { dialog = null }) { app.renameScript(d.name, it) }
        is Dialog.DeleteDb -> ConfirmDialog(tr("Delete \"{0}\"?", d.name), "All its tables and data will be lost. This can't be undone.", { dialog = null }) { app.deleteDatabase(d.name) }
        is Dialog.DeleteScript -> ConfirmDialog(tr("Delete \"{0}\"?", d.name.removeSuffix(".sql")), "The script file will be removed.", { dialog = null }) { app.deleteScript(d.name) }
        null -> {}
    }
}

@Composable
private fun Header(text: String) {
    Text(text.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.outline, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp))
}

@Composable
fun RenameDialog(title: String, current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onDismiss(); onConfirm(name) }) { Text(tr("Rename")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
fun ConfirmDialog(title: String, body: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(title)) },
        text = { Text(tr(body)) },
        confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun StartChoice(selected: Boolean, title: String, subtitle: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainerHigh)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick)
        Column {
            Text(tr(title), fontWeight = FontWeight.SemiBold)
            Text(tr(subtitle), fontSize = 12.sp, color = colors.onSurfaceVariant)
        }
    }
}
