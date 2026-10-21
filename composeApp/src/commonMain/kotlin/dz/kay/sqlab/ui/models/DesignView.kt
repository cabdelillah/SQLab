package dz.kay.sqlab.ui.models

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.MeriseDesign
import dz.kay.sqlab.engine.MeriseDesign.Association
import dz.kay.sqlab.engine.MeriseDesign.Attr
import dz.kay.sqlab.engine.MeriseDesign.Design
import dz.kay.sqlab.engine.MeriseDesign.Entity
import dz.kay.sqlab.engine.MeriseDesign.Leg
import dz.kay.sqlab.platform.FileActions
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.tr
import kotlinx.coroutines.delay

private enum class DesignTab(val label: String) { ENTITIES("Entities"), ASSOCIATIONS("Associations"), RESULT("MLD & SQL") }

private val TYPES = listOf("NUMBER", "VARCHAR2", "CHAR", "DATE")
private val CARDS = listOf(0 to "1", 1 to "1", 0 to "n", 1 to "n")

/**
 * Draw an MCD with forms (entities, associations, cardinalities) and watch the diagram; SQLab
 * applies the Merise rules to give the MLD and the CREATE TABLE, and can build the database.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesignView(app: AppState, files: FileActions, goToEditor: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var saved by remember { mutableStateOf(app.designNames()) }
    var design by remember { mutableStateOf(saved.firstOrNull()?.let { app.loadDesign(it) } ?: Design(name = tr("my_mcd"))) }
    var tab by remember { mutableStateOf(DesignTab.ENTITIES) }
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }

    // autosave a moment after the last change
    LaunchedEffect(design) {
        delay(600)
        if (design.name.isNotBlank()) { app.saveDesign(design); saved = app.designNames() }
    }
    fun update(d: Design) { design = d }

    val mcd = remember(design) { MeriseDesign.toMcd(design) }
    val problems = remember(design) { MeriseDesign.problems(design) }

    BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
        val diagramHeight = maxHeight * 0.38f
        // landscape phone: the diagram on the left, the forms on the right, both full height
        val side = maxWidth > maxHeight && maxWidth >= 600.dp
        Column(Modifier.fillMaxSize()) {
            // ---- which design
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    Row(Modifier.clip(RoundedCornerShape(50)).clickable { menu = true }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(design.name.ifBlank { tr("Untitled") }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 2.dp))
                        Icon(Icons.Filled.ArrowDropDown, tr("Other designs"))
                    }
                    DropdownMenu(menu, { menu = false }) {
                        saved.forEach { n ->
                            DropdownMenuItem(text = { Text(n, fontWeight = if (n == design.name) FontWeight.SemiBold else FontWeight.Normal) },
                                onClick = { menu = false; app.loadDesign(n)?.let { design = it } })
                        }
                        HorizontalDivider()
                        DropdownMenuItem(text = { Text(tr("New design")) }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = {
                            menu = false
                            var n = tr("my_mcd"); var i = 2
                            while (n in saved) n = tr("my_mcd") + "_" + i++
                            design = Design(name = n); tab = DesignTab.ENTITIES
                        })
                        DropdownMenuItem(text = { Text(tr("Example: commandes")) }, onClick = {
                            menu = false; design = MeriseDesign.example.copy(name = tr("example_commandes"))
                        })
                        DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { menu = false; renaming = true })
                        if (design.name in saved) DropdownMenuItem(text = { Text(tr("Delete"), color = colors.error) }, onClick = {
                            menu = false; app.deleteDesign(design.name); saved = app.designNames()
                            design = saved.firstOrNull()?.let { app.loadDesign(it) } ?: Design(name = tr("my_mcd"))
                        })
                    }
                }
                Spacer(Modifier.weight(1f))
                FilledTonalButton(onClick = { creating = true }, enabled = problems.isEmpty(),
                    contentPadding = PaddingValues(horizontal = 12.dp)) {
                    Icon(Icons.Filled.Storage, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Create database"), maxLines = 1)
                }
            }

            // ---- live diagram
            val diagram = @Composable { m: Modifier ->
                Box(m.padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp))) {
                    if (mcd.entities.isEmpty()) Text(tr(if (side) "Add an entity: the diagram draws itself as you type." else "Add an entity below: the diagram draws itself as you type."),
                        color = colors.outline, fontSize = 13.sp, modifier = Modifier.align(Alignment.Center).padding(24.dp))
                    else McdDiagram(mcd, emptyMap(), null, Modifier.fillMaxSize())
                }
            }
            val forms = @Composable { m: Modifier -> Column(m) {
            // ---- tabs
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DesignTab.entries.forEach { t ->
                    val count = when (t) {
                        DesignTab.ENTITIES -> design.entities.size
                        DesignTab.ASSOCIATIONS -> design.associations.size
                        DesignTab.RESULT -> problems.size
                    }
                    val bg by animateColorAsState(if (tab == t) colors.secondaryContainer else Color.Transparent, tween(180), label = "dtab")
                    Row(Modifier.clip(RoundedCornerShape(50)).background(bg).clickable { tab = t }.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(tr(t.label), fontSize = 14.sp, fontWeight = if (tab == t) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, softWrap = false)
                        if (count > 0) {
                            Spacer(Modifier.width(5.dp))
                            val alert = t == DesignTab.RESULT
                            Text(count.toString(), fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                                color = if (alert) colors.onError else colors.onPrimary,
                                modifier = Modifier.clip(RoundedCornerShape(50)).background(if (alert) colors.error else colors.primary)
                                    .padding(horizontal = 6.dp, vertical = 1.dp))
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))

            when (tab) {
                DesignTab.ENTITIES -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(design.entities) { i, e ->
                        EntityCard(e,
                            onChange = { ne ->
                                val old = e.name
                                var d = design.copy(entities = design.entities.toMutableList().also { it[i] = ne })
                                // keep association sides pointing at a renamed entity
                                if (old.isNotBlank() && !old.equals(ne.name, ignoreCase = true)) d = d.copy(associations = d.associations.map { a ->
                                    a.copy(legs = a.legs.map { l -> if (l.entity.equals(old, ignoreCase = true)) l.copy(entity = ne.name) else l })
                                })
                                update(d)
                            },
                            onDelete = { update(design.copy(entities = design.entities.toMutableList().also { it.removeAt(i) })) })
                    }
                    item {
                        OutlinedButton(onClick = { update(design.copy(entities = design.entities + Entity())) }, Modifier.fillMaxWidth()) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Add an entity"))
                        }
                    }
                }
                DesignTab.ASSOCIATIONS -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (design.entities.size < 1) item { Text(tr("Create the entities first."), color = colors.outline) }
                    itemsIndexed(design.associations) { i, a ->
                        AssociationCard(a, design.entities.map { it.name }.filter { it.isNotBlank() },
                            onChange = { na -> update(design.copy(associations = design.associations.toMutableList().also { it[i] = na })) },
                            onDelete = { update(design.copy(associations = design.associations.toMutableList().also { it.removeAt(i) })) })
                    }
                    item {
                        OutlinedButton(onClick = {
                            val names = design.entities.map { it.name }.filter { it.isNotBlank() }
                            update(design.copy(associations = design.associations + Association(
                                legs = listOf(Leg(names.getOrElse(0) { "" }, 0, "n"), Leg(names.getOrElse(1) { names.getOrElse(0) { "" } }, 1, "1")))))
                        }, Modifier.fillMaxWidth(), enabled = design.entities.isNotEmpty()) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Add an association"))
                        }
                        Text(tr("Cardinalities read from the entity: a CLIENT passes 0,n COMMANDEs; a COMMANDE is passed by 1,1 CLIENT."),
                            fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                DesignTab.RESULT -> ResultTab(design, problems, Modifier.weight(1f), files, app, goToEditor)
            }
            } }
            if (side) Row(Modifier.weight(1f).fillMaxWidth().padding(bottom = 8.dp)) {
                diagram(Modifier.weight(1f).fillMaxHeight())
                forms(Modifier.weight(1f).fillMaxHeight())
            } else {
                diagram(Modifier.fillMaxWidth().height(diagramHeight))
                forms(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }

    if (creating) {
        var dbName by remember { mutableStateOf(design.name.trim().replace(' ', '_')) }
        val taken = app.databases.any { it.equals(dbName.trim(), ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(tr("Create the database")) },
            text = {
                Column {
                    Text(tr("SQLab runs the CREATE TABLE statements in a new, empty database."), fontSize = 13.sp, color = colors.onSurfaceVariant)
                    OutlinedTextField(dbName, { dbName = it }, Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(tr("Name")) }, singleLine = true,
                        isError = taken, supportingText = { if (taken) Text(tr("That name is already used.")) })
                }
            },
            confirmButton = {
                TextButton(enabled = dbName.isNotBlank() && !taken, onClick = {
                    creating = false; app.createDatabaseFromDesign(dbName.trim(), design)
                }) { Text(tr("Create")) }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(tr("Cancel")) } },
        )
    }
    if (renaming) {
        var n by remember { mutableStateOf(design.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(tr("Rename")) },
            text = { OutlinedTextField(n, { n = it }, singleLine = true, label = { Text(tr("Name")) }) },
            confirmButton = {
                TextButton(enabled = n.isNotBlank(), onClick = {
                    renaming = false
                    if (design.name in saved) app.deleteDesign(design.name)
                    design = design.copy(name = n.trim())
                }) { Text(tr("Save")) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(tr("Cancel")) } },
        )
    }
}

// ====================================================================== cards

@Composable
private fun NameField(value: String, label: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, bold: Boolean = false) {
    OutlinedTextField(value, { onChange(it.replace(' ', '_')) }, modifier, singleLine = true, label = { Text(tr(label)) },
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = Mono, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(10.dp)) { content() }
}

@Composable
private fun EntityCard(e: Entity, onChange: (Entity) -> Unit, onDelete: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NameField(e.name, "Entity", { onChange(e.copy(name = it.uppercase())) }, Modifier.weight(1f), bold = true)
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, tr("Delete"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        e.attributes.forEachIndexed { i, a ->
            AttrRow(a, canBeId = true,
                onChange = { na -> onChange(e.copy(attributes = e.attributes.toMutableList().also { it[i] = na })) },
                onDelete = { onChange(e.copy(attributes = e.attributes.toMutableList().also { it.removeAt(i) })) })
        }
        TextButton(onClick = { onChange(e.copy(attributes = e.attributes + Attr())) }) {
            Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Attribute"))
        }
    }
}

/** name · type · size · Id · delete */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AttrRow(a: Attr, canBeId: Boolean, onChange: (Attr) -> Unit, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(top = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NameField(a.name, "attribute", { onChange(a.copy(name = it.lowercase())) }, Modifier.weight(1f))
            if (canBeId) {
                val idBg by animateColorAsState(if (a.identifier) colors.secondaryContainer else Color.Transparent, tween(150), label = "id")
                Row(Modifier.padding(start = 6.dp).clip(RoundedCornerShape(50)).background(idBg).border(1.dp, colors.outlineVariant, RoundedCornerShape(50))
                    .clickable { onChange(a.copy(identifier = !a.identifier)) }.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Key, null, Modifier.size(14.dp), tint = if (a.identifier) colors.onSecondaryContainer else colors.outline)
                    Spacer(Modifier.width(3.dp)); Text(tr("Id"), fontSize = 13.sp, maxLines = 1, softWrap = false)
                }
            }
            IconButton(onClick = onDelete, Modifier.size(36.dp)) { Icon(Icons.Filled.Close, tr("Delete"), Modifier.size(18.dp), tint = colors.outline) }
        }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TYPES.forEach { t ->
                val sel = a.type.equals(t, true)
                Text(t, fontFamily = Mono, fontSize = 12.sp, maxLines = 1, softWrap = false,
                    color = if (sel) colors.onSecondaryContainer else colors.onSurfaceVariant,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) colors.secondaryContainer else colors.surfaceContainerHigh)
                        .clickable { if (!sel) onChange(a.copy(type = t, size = when (t) { "NUMBER" -> "5"; "VARCHAR2" -> "30"; "CHAR" -> "1"; else -> "" })) }
                        .padding(horizontal = 10.dp, vertical = 5.dp))
            }
            if (!a.type.equals("DATE", true)) {
                OutlinedTextField(a.size, { onChange(a.copy(size = it.filter { c -> c.isDigit() || c == ',' }.take(6))) }, Modifier.width(96.dp),
                    singleLine = true, label = { Text(tr("size"), fontSize = 11.sp) }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = Mono),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssociationCard(a: Association, entities: List<String>, onChange: (Association) -> Unit, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NameField(a.name, "Association (a verb)", { onChange(a.copy(name = it.lowercase())) }, Modifier.weight(1f), bold = true)
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, tr("Delete"), tint = colors.onSurfaceVariant) }
        }
        a.legs.forEachIndexed { i, l ->
            Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh).padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        var open by remember { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(colors.surface).clickable { open = true }
                            .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(l.entity.ifBlank { tr("choose an entity") }, fontFamily = Mono, fontWeight = FontWeight.SemiBold,
                                color = if (l.entity.isBlank()) colors.outline else colors.onSurface, modifier = Modifier.weight(1f), maxLines = 1)
                            Icon(Icons.Filled.ArrowDropDown, null)
                        }
                        DropdownMenu(open, { open = false }) {
                            entities.forEach { n -> DropdownMenuItem(text = { Text(n, fontFamily = Mono) }, onClick = {
                                open = false; onChange(a.copy(legs = a.legs.toMutableList().also { it[i] = l.copy(entity = n) }))
                            }) }
                        }
                    }
                    if (a.legs.size > 2) IconButton(onClick = { onChange(a.copy(legs = a.legs.toMutableList().also { it.removeAt(i) })) }, Modifier.size(36.dp)) {
                        Icon(Icons.Filled.Close, tr("Delete"), Modifier.size(18.dp), tint = colors.outline)
                    }
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CARDS.forEach { (mn, mx) ->
                        val sel = l.min == mn && l.max == mx
                        Text("$mn,$mx", fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                            color = if (sel) colors.onSecondaryContainer else colors.onSurfaceVariant,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) colors.secondaryContainer else colors.surface)
                                .clickable { onChange(a.copy(legs = a.legs.toMutableList().also { it[i] = l.copy(min = mn, max = mx) })) }
                                .padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
        }
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { onChange(a.copy(legs = a.legs + Leg(entities.firstOrNull() ?: "", 0, "n"))) }) {
                Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Entity"))
            }
            TextButton(onClick = { onChange(a.copy(attributes = a.attributes + Attr("", "NUMBER", "5"))) }) {
                Icon(Icons.Filled.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Attribute"))
            }
        }
        a.attributes.forEachIndexed { i, at ->
            AttrRow(at, canBeId = false,
                onChange = { na -> onChange(a.copy(attributes = a.attributes.toMutableList().also { it[i] = na })) },
                onDelete = { onChange(a.copy(attributes = a.attributes.toMutableList().also { it.removeAt(i) })) })
        }
    }
}

// ====================================================================== result

@Composable
private fun ResultTab(design: Design, problems: List<String>, modifier: Modifier, files: FileActions, app: AppState, goToEditor: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(modifier, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (problems.isNotEmpty()) {
            item {
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.error.copy(alpha = 0.10f)).padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Error, null, Modifier.size(18.dp), tint = colors.error); Spacer(Modifier.width(8.dp))
                        Text(tr("To fix before converting"), fontWeight = FontWeight.SemiBold)
                    }
                    problems.forEach { Text("• $it", fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
            return@LazyColumn
        }
        val mld = MeriseDesign.mld(design)
        val sql = MeriseDesign.sql(design)
        item {
            Text(tr("MLD"), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = colors.outline)
            Text(tr("Underlined: primary key  ·  #: foreign key"), fontSize = 12.sp, color = colors.outline)
        }
        itemsIndexed(mld) { _, t ->
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerLow).padding(12.dp)) {
                Text(androidx.compose.ui.text.buildAnnotatedString {
                    pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold, color = colors.primary)); append(t.name.uppercase()); pop()
                    append(" (")
                    t.columns.forEachIndexed { i, c ->
                        if (i > 0) append(", ")
                        if (c.references != null) { pushStyle(androidx.compose.ui.text.SpanStyle(color = colors.tertiary, fontWeight = FontWeight.SemiBold)); append("#"); pop() }
                        if (c.primaryKey) pushStyle(androidx.compose.ui.text.SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline, fontWeight = FontWeight.SemiBold))
                        append(c.name)
                        if (c.primaryKey) pop()
                    }
                    append(")")
                }, fontFamily = Mono, fontSize = 14.sp, lineHeight = 21.sp)
                if (t.fromAssociation) Text(tr("From an association whose sides are all n: it becomes its own table."), fontSize = 12.sp,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Text(tr("SQL"), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = colors.outline, modifier = Modifier.weight(1f))
                TextButton(onClick = { files.copyText(sql); app.message = tr("Copied.") }) {
                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Copy"), fontSize = 13.sp)
                }
                TextButton(onClick = { app.newScript(sql); goToEditor() }) { Text(tr("Open in editor"), fontSize = 13.sp) }
            }
            Text(sql, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(colors.surfaceContainerHigh).horizontalScroll(rememberScrollState()).padding(12.dp))
            Spacer(Modifier.height(24.dp))
        }
    }
}
