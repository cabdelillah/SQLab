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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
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
    // the database chosen in the top bar: one choice for the whole app
    val dbName = app.currentDb
    var tables by remember { mutableStateOf<List<Session.TableInfo>?>(null) }
    // reload when the database or its schema changes (a table created, altered or dropped)
    LaunchedEffect(dbName, app.schema) { tables = dbName?.let { app.schemaOf(it) } ?: emptyList() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // a phone on its side has little height: the pills say enough without the description line
    val short = maxHeight < 420.dp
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
            if (!short) Text(tr(kind.full), fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(top = 6.dp))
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

/** One colour per kind of MCD element, the same as in the VS Code diagram. */
private class McdColors(val entity: Color, val onEntity: Color, val assoc: Color, val assocFill: Color, val card: Color, val isa: Color, val link: Color)

@Composable
private fun mcdColors(): McdColors {
    val c = MaterialTheme.colorScheme
    val dark = c.surface.luminance() < 0.5f
    return if (dark) McdColors(Color(0xFF89D185), Color(0xFF14261A), Color(0xFFD18616), Color(0xFF3A2A12), Color(0xFF5AA9FF), Color(0xFFB180D7), c.outline)
    else McdColors(Color(0xFF2E8B3E), Color.White, Color(0xFFC06A00), Color(0xFFFFF0DC), Color(0xFF1667D9), Color(0xFF8A4FBF), c.outline)
}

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
        val reflexive = pts.size >= 2 && pts.distinct().size == 1
        if (reflexive) p = p.copy(y = p.y - CELL_H.value * 0.42f)
        // several associations between the same entities: fan them out
        val k = (p.x.roundToInt() / 20) to (p.y.roundToInt() / 20)
        val n = used.getOrElse(k) { 0 }; used[k] = n + 1
        if (n > 0) p = p.copy(y = p.y + (if (n % 2 == 1) 1 else -1) * 46f * ((n + 1) / 2))
        // a node that lands on an entity box moves into the gap on its side (above it for a reflexive one)
        for (e in mcd.entities) {
            val c = ent[e.name.uppercase()] ?: continue
            val h = 44f + e.attributes.size * 24f
            if (abs(p.x - c.x) < ENTITY_W.value / 2 + 20 && abs(p.y - c.y) < h / 2 + 22) {
                p = p.copy(y = if (reflexive || p.y < c.y) c.y - h / 2 - 44f else c.y + h / 2 + 44f); break
            }
        }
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
    McdDiagram(mcd, names, tr("Drag a box to move it. Tap an association to name it. Minimums on the n side can't be read from the tables: shown as 0,n."),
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
    // where each node is now (dp): the layout's place until the user drags it; links follow
    val pos = remember(mcd) {
        mutableStateMapOf<String, Offset>().apply {
            lay.entities.forEach { (k, v) -> put("e:$k", v) }
            lay.associations.forEach { (k, v) -> put("a:$k", v) }
        }
    }
    val moved by remember(mcd) { derivedStateOf { pos.any { (k, v) -> v != (if (k.startsWith("e:")) lay.entities[k.drop(2)] else lay.associations[k.drop(2)]) } } }
    // a node follows the finger; the drag is in the diagram's own (unscaled) pixels
    val dpPerPx = 1f / density.density
    // the last node dragged stays on top, so it can sit over what it was hiding
    var top by remember(mcd) { mutableStateOf<String?>(null) }
    fun Modifier.draggable(key: String) = zIndex(if (top == key) 1f else 0f).pointerInput(key) {
        detectDragGestures(onDragStart = { top = key }) { change, drag ->
            change.consume()
            pos[key] = (pos[key] ?: Offset.Zero) + drag * dpPerPx
        }
    }
    val sizes = remember(mcd) { mutableStateMapOf<String, IntSize>() }
    val measurer = rememberTextMeasurer()
    val mc = mcdColors()
    val labelStyle = TextStyle(fontFamily = Mono, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = mc.card)

    BoxWithConstraints(modifier.clipToBounds().background(colors.surface)) {
        val vw = with(density) { maxWidth.toPx() }
        val vh = with(density) { maxHeight.toPx() }
        val cw = with(density) { lay.width.toPx() }
        val ch = with(density) { lay.height.toPx() }
        // the legend takes the top of the view: the fitted diagram starts below it
        val top = with(density) { 120.dp.toPx() }
        fun fit(): Pair<Float, Offset> {
            val s = min(min(vw / cw, (vh - top) / ch), 1.2f).coerceAtLeast(0.3f)
            return s to Offset((vw - cw * s) / 2, top + (vh - top - ch * s) / 2)
        }
        var scale by remember(lay, vw, vh) { mutableStateOf(fit().first) }
        var pan by remember(lay, vw, vh) { mutableStateOf(fit().second) }

        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                // a tap on the diagram's background hides the legend and the hint, another brings them back
                detectTapGestures(onTap = { mcdTextShown = !mcdTextShown })
            }.pointerInput(lay) {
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
                    val cardLabels = ArrayList<Pair<Offset, String>>()
                    for (a in mcd.associations) {
                        val ap = pos["a:" + a.id] ?: continue
                        val apx = Offset(ap.x.dp.toPx(), ap.y.dp.toPx())
                        val reflexive = a.legs.size == 2 && a.legs[0].entity.equals(a.legs[1].entity, true)
                        a.legs.forEachIndexed { legIndex, leg ->
                            val ep = pos["e:" + leg.entity.uppercase()] ?: return@forEachIndexed
                            val epx = Offset(ep.x.dp.toPx(), ep.y.dp.toPx())
                            val size = sizes[leg.entity.uppercase()] ?: IntSize((ENTITY_W.toPx()).toInt(), (80.dp.toPx()).toInt())
                            // where the line meets the box
                            fun edgeOf(from: Offset): Offset {
                                val d = apx - from
                                val len = sqrt(d.x * d.x + d.y * d.y).coerceAtLeast(1f)
                                val ux = d.x / len; val uy = d.y / len
                                val k = min(if (abs(ux) > 0.01f) size.width / 2f / abs(ux) else Float.MAX_VALUE,
                                    if (abs(uy) > 0.01f) size.height / 2f / abs(uy) else Float.MAX_VALUE)
                                return from + Offset(ux, uy) * k
                            }
                            if (a.isa) {
                                // condition (specialisation): purple, with an arrow into the parent (the first leg)
                                val tip = edgeOf(epx)
                                drawLine(mc.isa, apx, tip, strokeWidth = 2.2f * density.density)
                                if (legIndex == 0) {
                                    val d = tip - apx
                                    val len = sqrt(d.x * d.x + d.y * d.y).coerceAtLeast(1f)
                                    val u = Offset(d.x / len, d.y / len); val n = Offset(-u.y, u.x)
                                    val head = 11.dp.toPx(); val half = 6.dp.toPx()
                                    drawPath(Path().apply {
                                        moveTo(tip.x, tip.y)
                                        (tip - u * head + n * half).let { lineTo(it.x, it.y) }
                                        (tip - u * head - n * half).let { lineTo(it.x, it.y) }
                                        close()
                                    }, mc.isa)
                                }
                                return@forEachIndexed
                            }
                            // a reflexive association curves its two legs to the two upper corners
                            val from = if (reflexive) Offset(epx.x + (if (legIndex == 0) -1 else 1) * size.width / 3f, epx.y - size.height / 2f) else edgeOf(epx)
                            if (reflexive) {
                                val mid = (apx + from) / 2f + Offset((if (legIndex == 0) -30f else 30f) * density.density, 0f)
                                drawPath(Path().apply { moveTo(apx.x, apx.y); quadraticTo(mid.x, mid.y, from.x, from.y) }, mc.link,
                                    style = Stroke(1.5f * density.density))
                            } else drawLine(mc.link, from, apx, strokeWidth = 1.5f * density.density)
                            if (leg.cardinality.isBlank()) return@forEachIndexed
                            // the cardinality: a pill just outside the box, beside the link
                            val d = apx - from
                            val len = sqrt(d.x * d.x + d.y * d.y).coerceAtLeast(1f)
                            val ux = d.x / len; val uy = d.y / len
                            val along = min(26.dp.toPx(), len / 3)
                            cardLabels += from + Offset(ux, uy) * along + Offset(-uy, ux) * 12.dp.toPx() to leg.cardinality
                        }
                    }
                    // pills last, so no line runs over them
                    for ((at, text) in cardLabels) {
                        val label = measurer.measure(text, labelStyle)
                        val w = label.size.width + 12.dp.toPx(); val h = label.size.height + 2.dp.toPx()
                        val tl = at - Offset(w / 2, h / 2)
                        val r = androidx.compose.ui.geometry.CornerRadius(h / 2)
                        drawRoundRect(colors.surface, tl, androidx.compose.ui.geometry.Size(w, h), r)
                        drawRoundRect(mc.card, tl, androidx.compose.ui.geometry.Size(w, h), r, style = Stroke(1.2f * density.density))
                        drawText(label, topLeft = at - Offset(label.size.width / 2f, label.size.height / 2f))
                    }
                }
                // entities
                for (e in mcd.entities) {
                    val key = "e:" + e.name.uppercase()
                    if (key !in pos) continue
                    EntityBox(e, Modifier.centeredAt({ pos[key] ?: Offset.Zero }, density.density).draggable(key)
                        .onSizeChanged { sizes[e.name.uppercase()] = it })
                }
                // associations
                for (a in mcd.associations) {
                    val key = "a:" + a.id
                    if (key !in pos) continue
                    val at = Modifier.centeredAt({ pos[key] ?: Offset.Zero }, density.density).draggable(key)
                    if (a.isa) IsaBox(a.constraint ?: "", at)
                    else AssociationBox(names[a.id] ?: a.defaultName, a.attributes, at) { onAssociation?.invoke(a) }
                }
            }
        }

        if (mcdTextShown) McdLegend(mc, Modifier.align(Alignment.TopStart).padding(8.dp).clickable { mcdTextShown = false })
        // overlay: hint and fit button
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Bottom) {
            if (hint != null && mcdTextShown) Text(hint + "  " + tr("(Tap to hide.)"),
                fontSize = 11.sp, color = colors.outline, modifier = Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .clickable { mcdTextShown = false }.background(colors.surface.copy(alpha = 0.9f)).padding(8.dp),
            ) else {
                // hidden: one tap brings the legend and the hint back
                IconButton(onClick = { mcdTextShown = true }) { Icon(Icons.Filled.Info, tr("Show the legend and the hint"), tint = colors.outline) }
                Spacer(Modifier.weight(1f))
            }
            if (moved) TextButton(onClick = {
                lay.entities.forEach { (k, v) -> pos["e:$k"] = v }
                lay.associations.forEach { (k, v) -> pos["a:$k"] = v }
            }) { Text(tr("Reset layout")) }
            IconButton(onClick = { val (s, o) = fit(); scale = s; pan = o }) { Icon(Icons.Filled.CenterFocusStrong, "Fit the diagram") }
        }
    }

}

/** The legend and the hint over the diagram; hidden with a tap, for the rest of the session (all diagrams). */
private var mcdTextShown by mutableStateOf(true)

/** Places a node so that its centre is at [at] (in dp) on the diagram. */
private fun Modifier.centeredAt(at: () -> Offset, density: Float) = this.then(
    Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        layout(placeable.width, placeable.height) {
            // read here, in placement: moving a node re-places it without recomposing the diagram
            val p = at()
            placeable.place((p.x * density - placeable.width / 2f).roundToInt(), (p.y * density - placeable.height / 2f).roundToInt())
        }
    },
)

/** What each shape means, over the top-left corner of the diagram. */
@Composable
private fun McdLegend(mc: McdColors, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    @Composable fun item(text: String, mark: @Composable () -> Unit) =
        Row(verticalAlignment = Alignment.CenterVertically) { mark(); Spacer(Modifier.width(6.dp)); Text(text, fontSize = 11.sp, color = colors.onSurfaceVariant) }
    Column(
        modifier.clip(RoundedCornerShape(8.dp)).background(colors.surface.copy(alpha = 0.9f)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        item(tr("Entity")) { Box(Modifier.size(22.dp, 12.dp).clip(RoundedCornerShape(3.dp)).background(mc.entity)) }
        item(tr("Association")) { Box(Modifier.size(22.dp, 12.dp).clip(RoundedCornerShape(50)).background(mc.assocFill).border(1.5.dp, mc.assoc, RoundedCornerShape(50))) }
        item(tr("Cardinality")) { Box(Modifier.size(22.dp, 12.dp).border(1.dp, mc.card, RoundedCornerShape(50))) }
        item(tr("P: partition, exactly one sub-type")) { IsaMark("P", mc, 14.dp, 9.sp) }
        item(tr("X: exclusion, at most one")) { IsaMark("X", mc, 14.dp, 9.sp) }
    }
}

@Composable
private fun IsaMark(constraint: String, mc: McdColors, size: Dp, font: androidx.compose.ui.unit.TextUnit) {
    Box(Modifier.size(size).clip(CircleShape).background(mc.isa), contentAlignment = Alignment.Center) {
        Text(constraint, fontWeight = FontWeight.ExtraBold, fontSize = font, color = Color.White)
    }
}

/** A specialisation: the sub-types below share the parent's identifier; P = partition, X = exclusion. */
@Composable
private fun IsaBox(constraint: String, modifier: Modifier) {
    val mc = mcdColors()
    Box(modifier) { IsaMark(constraint, mc, 32.dp, 15.sp) }
}

@Composable
private fun EntityBox(e: Merise.Entity, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val mc = mcdColors()
    val ids = e.attributes.filter { it.identifier }
    val rest = e.attributes.filterNot { it.identifier }
    Column(
        modifier.width(ENTITY_W).clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHigh)
            .border(1.5.dp, mc.entity, RoundedCornerShape(8.dp)),
    ) {
        Text(
            e.name.uppercase(), Modifier.fillMaxWidth().background(mc.entity).padding(horizontal = 10.dp, vertical = 6.dp),
            fontWeight = FontWeight.Bold, fontSize = 13.sp, fontFamily = Mono, color = mc.onEntity,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            // identifiers first, marked and underlined, then a divider and the other attributes
            ids.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(mc.entity))
                    Spacer(Modifier.width(5.dp))
                    Text(a.name.lowercase(), fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textDecoration = TextDecoration.Underline, fontWeight = FontWeight.Bold, color = colors.onSurface)
                }
            }
            if (ids.isNotEmpty() && rest.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 3.dp), color = colors.outlineVariant)
            rest.forEach { a ->
                Text(a.name.lowercase(), fontFamily = Mono, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurface)
            }
        }
    }
}

@Composable
private fun AssociationBox(name: String, attributes: List<String>, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val mc = mcdColors()
    Column(
        modifier.widthIn(min = 96.dp, max = 170.dp).clip(RoundedCornerShape(50)).background(mc.assocFill)
            .border(1.8.dp, mc.assoc, RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = if (attributes.isEmpty()) 8.dp else 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(name, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (attributes.isNotEmpty()) HorizontalDivider(Modifier.width(50.dp).padding(vertical = 3.dp), color = mc.assoc.copy(alpha = 0.5f))
        attributes.forEach {
            Text(it.lowercase(), fontFamily = Mono, fontSize = 11.sp, fontStyle = FontStyle.Italic, color = colors.onSurfaceVariant, maxLines = 1)
        }
    }
}
