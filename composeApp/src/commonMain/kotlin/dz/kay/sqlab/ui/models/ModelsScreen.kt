package dz.kay.sqlab.ui.models

import androidx.compose.animation.AnimatedContent
import dz.kay.sqlab.ui.tr
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.Merise
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.platform.FileActions
import dz.kay.sqlab.ui.Mono
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

private enum class ModelKind(val label: String, val full: String) {
    MCD("MCD", "Modèle conceptuel: entities and associations"),
    MLD("MLD", "Modèle logique: tables, keys and foreign keys"),
    NF("NF", "Normal forms: keys, 2NF, 3NF, BCNF and the decomposition"),
    DESIGN("Design", "Draw an MCD: SQLab gives the MLD and the CREATE TABLE"),
}

/** Turns a database into its Merise models: MCD (diagram) or MLD (relational schema). */
@Composable
fun ModelsScreen(app: AppState, files: FileActions, goToEditor: () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    var kind by remember { mutableStateOf(ModelKind.MCD) }
    var dbName by remember { mutableStateOf(app.currentDb ?: app.databases.firstOrNull()) }
    var tables by remember { mutableStateOf<List<Session.TableInfo>?>(null) }
    // reload when the database or its schema changes (a table created, altered or dropped)
    LaunchedEffect(dbName, app.schema) { tables = dbName?.let { app.schemaOf(it) } ?: emptyList() }

    Column(Modifier.fillMaxSize()) {
        // ---- header: MCD | MLD, then the database to convert
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(50)).background(colors.surfaceContainerHigh).padding(3.dp)) {
                    ModelKind.entries.forEach { k ->
                        val bg by animateColorAsState(if (kind == k) colors.secondaryContainer else colors.surfaceContainerHigh, tween(200), label = "kind")
                        Text(
                            tr(k.label),
                            Modifier.clip(RoundedCornerShape(50)).background(bg).clickable { kind = k }.padding(horizontal = 14.dp, vertical = 8.dp),
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, softWrap = false,
                            color = if (kind == k) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        )
                    }
                }
            }
            // the picker sits under the pills: with four of them there is no room beside them on a phone
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr(kind.full), fontSize = 12.sp, color = colors.outline, modifier = Modifier.weight(1f))
                if (kind != ModelKind.DESIGN) {
                    Spacer(Modifier.width(8.dp))
                    DatabasePicker(app.databases, dbName) { dbName = it }
                }
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))

        val t = tables
        when {
            // normal forms work from dependencies you type, with or without a database
            kind == ModelKind.NF -> NormalizeView(app, files, t.orEmpty())
            // the designer starts from a blank MCD, not from a database
            kind == ModelKind.DESIGN -> DesignView(app, files, goToEditor)
            dbName == null -> Empty("No database yet. Create one in Files.")
            t == null -> Empty("Reading ${dbName}…")
            t.isEmpty() -> Empty("$dbName has no tables yet. Create some in Schema → New table, then come back.")
            else -> AnimatedContent(kind, transitionSpec = { fadeIn(tween(180)).togetherWith(fadeOut(tween(120))) }, label = "model") { k ->
                when (k) {
                    ModelKind.MLD -> MldView(t) { files.copyText(it); app.message = tr("MLD copied.") }
                    ModelKind.MCD -> McdView(app, dbName!!, t)
                    ModelKind.NF -> NormalizeView(app, files, t)
                    ModelKind.DESIGN -> DesignView(app, files, goToEditor)
                }
            }
        }
    }
}

@Composable
private fun DatabasePicker(databases: List<String>, selected: String?, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(50)).border(1.dp, colors.outlineVariant, RoundedCornerShape(50))
                .clickable { open = true }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Storage, null, Modifier.size(16.dp), tint = colors.secondary)
            Spacer(Modifier.width(6.dp))
            Text(selected ?: "database", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp))
            Icon(Icons.Filled.ArrowDropDown, "Choose the database to convert")
        }
        DropdownMenu(open, { open = false }) {
            databases.forEach { d ->
                DropdownMenuItem(
                    text = { Text(d, fontWeight = if (d == selected) FontWeight.SemiBold else FontWeight.Normal) },
                    onClick = { open = false; onPick(d) },
                )
            }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(tr(text), color = MaterialTheme.colorScheme.outline, textAlign = TextAlign.Center)
    }
}

// ====================================================================== MLD

@Composable
private fun MldView(tables: List<Session.TableInfo>, onCopy: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val mld = remember(tables) { Merise.mld(tables) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Underlined: primary key  ·  #: foreign key"), fontSize = 12.sp, color = colors.outline, modifier = Modifier.weight(1f))
                TextButton(onClick = { onCopy(Merise.mldText(mld)) }) {
                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text(tr("Copy"))
                }
            }
        }
        items(mld, key = { it.name }) { t ->
            val line = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = colors.primary)) { append(t.name.uppercase()) }
                append(" (")
                t.columns.forEachIndexed { i, c ->
                    if (i > 0) append(", ")
                    if (c.references != null) withStyle(SpanStyle(color = colors.tertiary, fontWeight = FontWeight.SemiBold)) { append("#") }
                    withStyle(SpanStyle(textDecoration = if (c.primaryKey) TextDecoration.Underline else null,
                        fontWeight = if (c.primaryKey) FontWeight.SemiBold else FontWeight.Normal)) { append(c.name.lowercase()) }
                }
                append(")")
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerLow).padding(14.dp)) {
                Text(line, fontFamily = Mono, fontSize = 15.sp, lineHeight = 22.sp)
                val fks = t.columns.filter { it.references != null }
                if (fks.isNotEmpty()) Text(
                    fks.joinToString("   ") { "#${it.name.lowercase()} → ${it.references!!.uppercase()}" },
                    fontFamily = Mono, fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

// ====================================================================== MCD

private val ENTITY_W = 170.dp
private val CELL_W = 380.dp
private val CELL_H = 270.dp

/** Where each node sits on the diagram, in dp from the top-left corner. */
private class McdLayout(val entities: Map<String, Offset>, val associations: Map<String, Offset>, val width: Dp, val height: Dp)

/** Grid layout: related entities next to each other, each association between the entities it links. */
private fun layout(mcd: Merise.Mcd): McdLayout {
    val names = mcd.entities.map { it.name }
    val links = names.associateWith { n -> mcd.associations.flatMap { a -> if (a.legs.any { it.entity.equals(n, true) }) a.legs.map { it.entity } else emptyList() } }
    // breadth-first from the most connected entity, so neighbours land in adjacent cells
    val order = ArrayList<String>()
    val remaining = names.sortedByDescending { links[it]?.size ?: 0 }.toMutableList()
    while (remaining.isNotEmpty()) {
        val queue = ArrayDeque(listOf(remaining.removeAt(0)))
        while (queue.isNotEmpty()) {
            val n = queue.removeFirst()
            order += n
            links[n].orEmpty().mapNotNull { l -> remaining.firstOrNull { it.equals(l, true) } }.distinct().forEach { remaining.remove(it); queue += it }
        }
    }
    val cols = ceil(sqrt(order.size.toDouble())).toInt().coerceAtLeast(1)
    val rows = ceil(order.size / cols.toDouble()).toInt().coerceAtLeast(1)
    val ent = order.mapIndexed { i, n ->
        n.uppercase() to Offset(((i % cols) + 0.5f) * CELL_W.value, ((i / cols) + 0.5f) * CELL_H.value)
    }.toMap()
    val used = HashMap<Pair<Int, Int>, Int>()
    val assoc = mcd.associations.associate { a ->
        val pts = a.legs.mapNotNull { ent[it.entity.uppercase()] }
        var p = if (pts.isEmpty()) Offset.Zero else Offset(pts.map { it.x }.average().toFloat(), pts.map { it.y }.average().toFloat())
        if (pts.size >= 2 && pts.distinct().size == 1) p = p.copy(y = p.y - CELL_H.value * 0.42f)   // reflexive association
        // several associations between the same entities: fan them out
        val k = (p.x.roundToInt() / 20) to (p.y.roundToInt() / 20)
        val n = used.getOrElse(k) { 0 }; used[k] = n + 1
        if (n > 0) p = p.copy(y = p.y + (if (n % 2 == 1) 1 else -1) * 46f * ((n + 1) / 2))
        a.id to p
    }
    return McdLayout(ent, assoc, CELL_W * cols, CELL_H * rows)
}

@Composable
private fun McdView(app: AppState, dbName: String, tables: List<Session.TableInfo>) {
    val colors = MaterialTheme.colorScheme
    val mcd = remember(tables) { Merise.mcd(tables) }
    var names by remember(dbName) { mutableStateOf(app.associationNames(dbName)) }
    var renaming by remember { mutableStateOf<Merise.Association?>(null) }
    McdDiagram(mcd, names, tr("Tap an association to name it. Minimums on the n side can't be read from the tables: shown as 0,n."),
        Modifier.fillMaxSize()) { renaming = it }

    renaming?.let { a ->
        var text by remember(a.id) { mutableStateOf(names[a.id] ?: "") }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(tr("Name the association")) },
            text = {
                Column {
                    Text(a.legs.joinToString("  ·  ") { "${it.entity.uppercase()} (${it.cardinality})" }, fontFamily = Mono, fontSize = 12.sp,
                        color = colors.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
                    OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text(a.defaultName) },
                        label = { Text(tr("Usually a verb: passer, contenir…")) })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    app.renameAssociation(dbName, a.id, text)
                    names = app.associationNames(dbName)
                    renaming = null
                }) { Text(tr("Save")) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(tr("Cancel")) } },
        )
    }
}

/** A pan-and-zoom MCD diagram; [names] overrides association names by id. Shared with the designer. */
@Composable
internal fun McdDiagram(mcd: Merise.Mcd, names: Map<String, String>, hint: String?, modifier: Modifier, onAssociation: ((Merise.Association) -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val lay = remember(mcd) { layout(mcd) }
    val sizes = remember(mcd) { mutableStateMapOf<String, IntSize>() }
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = colors.tertiary)

    BoxWithConstraints(modifier.clipToBounds().background(colors.surface)) {
        val vw = with(density) { maxWidth.toPx() }
        val vh = with(density) { maxHeight.toPx() }
        val cw = with(density) { lay.width.toPx() }
        val ch = with(density) { lay.height.toPx() }
        fun fit(): Pair<Float, Offset> {
            val s = min(min(vw / cw, vh / ch), 1.2f).coerceAtLeast(0.3f)
            return s to Offset((vw - cw * s) / 2, (vh - ch * s) / 2)
        }
        var scale by remember(lay, vw, vh) { mutableStateOf(fit().first) }
        var pan by remember(lay, vw, vh) { mutableStateOf(fit().second) }

        Box(
            Modifier.fillMaxSize().pointerInput(lay) {
                detectTransformGestures { centroid, dragged, zoom, _ ->
                    val next = (scale * zoom).coerceIn(0.3f, 3f)
                    // zoom around the fingers, then follow the drag
                    pan = (pan - centroid) * (next / scale) + centroid + dragged
                    scale = next
                }
            },
        ) {
            Box(
                Modifier.graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = scale; scaleY = scale
                    translationX = pan.x; translationY = pan.y
                // anchored top-left: an oversized child would otherwise be centred and the fit maths would be off
                }.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(lay.width, lay.height),
            ) {
                // links and cardinalities, under the nodes
                Canvas(Modifier.fillMaxSize()) {
                    for (a in mcd.associations) {
                        val ap = lay.associations[a.id] ?: continue
                        val apx = Offset(ap.x.dp.toPx(), ap.y.dp.toPx())
                        a.legs.forEachIndexed { legIndex, leg ->
                            val ep = lay.entities[leg.entity.uppercase()] ?: return@forEachIndexed
                            val epx = Offset(ep.x.dp.toPx(), ep.y.dp.toPx())
                            // reflexive links bend apart so both legs stay visible
                            val bend = if (a.legs.size == 2 && a.legs[0].entity.equals(a.legs[1].entity, true)) (if (legIndex == 0) -40f else 40f) * density.density else 0f
                            val from = epx.copy(x = epx.x + bend)
                            drawLine(colors.outline, from, apx, strokeWidth = 1.5f * density.density)
                            // the cardinality sits just outside the entity box, along the link
                            val size = sizes[leg.entity.uppercase()] ?: IntSize((ENTITY_W.toPx()).toInt(), (80.dp.toPx()).toInt())
                            val d = apx - from
                            val len = sqrt(d.x * d.x + d.y * d.y).coerceAtLeast(1f)
                            val ux = d.x / len; val uy = d.y / len
                            val edge = min(if (abs(ux) > 0.01f) size.width / 2f / abs(ux) else Float.MAX_VALUE,
                                if (abs(uy) > 0.01f) size.height / 2f / abs(uy) else Float.MAX_VALUE)
                            // just outside the box, nudged off the line so the line never crosses the text
                            val side = if (abs(uy) < 0.5f) Offset(0f, -11.dp.toPx()) else Offset(13.dp.toPx(), 0f)
                            val at = from + Offset(ux, uy) * (edge + 18.dp.toPx()) + side
                            val label = measurer.measure(leg.cardinality, labelStyle)
                            drawRoundRect(colors.surface, topLeft = at - Offset(label.size.width / 2f + 4, label.size.height / 2f),
                                size = androidx.compose.ui.geometry.Size(label.size.width + 8f, label.size.height.toFloat()),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                            drawText(label, topLeft = at - Offset(label.size.width / 2f, label.size.height / 2f))
                        }
                    }
                }
                // entities
                for (e in mcd.entities) {
                    val p = lay.entities[e.name.uppercase()] ?: continue
                    EntityBox(e, Modifier.centeredAt(p, density.density).onSizeChanged { sizes[e.name.uppercase()] = it })
                }
                // associations
                for (a in mcd.associations) {
                    val p = lay.associations[a.id] ?: continue
                    AssociationBox(names[a.id] ?: a.defaultName, a.attributes, Modifier.centeredAt(p, density.density)) { onAssociation?.invoke(a) }
                }
            }
        }

        // overlay: legend and fit button
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            if (hint != null) Text(hint,
                fontSize = 11.sp, color = colors.outline, modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(colors.surface.copy(alpha = 0.9f)).padding(8.dp),
            ) else Spacer(Modifier.weight(1f))
            IconButton(onClick = { val (s, o) = fit(); scale = s; pan = o }) { Icon(Icons.Filled.CenterFocusStrong, "Fit the diagram") }
        }
    }

}

/** Places a node so that its centre is at [p] (in dp) on the diagram. */
private fun Modifier.centeredAt(p: Offset, density: Float) = this.then(
    Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(placeable.width, placeable.height) {
            placeable.place((p.x * density - placeable.width / 2f).roundToInt(), (p.y * density - placeable.height / 2f).roundToInt())
        }
    },
)

@Composable
private fun EntityBox(e: Merise.Entity, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.width(ENTITY_W).clip(RoundedCornerShape(10.dp)).background(colors.surfaceContainerHigh)
            .border(1.5.dp, colors.primary, RoundedCornerShape(10.dp)),
    ) {
        Text(
            e.name.uppercase(), Modifier.fillMaxWidth().background(colors.primary.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 6.dp),
            fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = Mono, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        HorizontalDivider(color = colors.primary.copy(alpha = 0.6f))
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            e.attributes.forEach { a ->
                Text(
                    a.name.lowercase(), fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textDecoration = if (a.identifier) TextDecoration.Underline else null,
                    fontWeight = if (a.identifier) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun AssociationBox(name: String, attributes: List<String>, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.widthIn(min = 90.dp, max = 160.dp).clip(RoundedCornerShape(50)).background(colors.secondaryContainer)
            .border(1.5.dp, colors.secondary, RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = colors.onSecondaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        attributes.forEach { Text(it.lowercase(), fontFamily = Mono, fontSize = 11.sp, color = colors.onSecondaryContainer, maxLines = 1) }
    }
}
