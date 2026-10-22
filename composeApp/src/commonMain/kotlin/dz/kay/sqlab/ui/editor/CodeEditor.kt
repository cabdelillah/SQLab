package dz.kay.sqlab.ui.editor

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import dz.kay.sqlab.ui.Mono
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dz.kay.sqlab.engine.Keywords
import dz.kay.sqlab.engine.Lexer
import dz.kay.sqlab.engine.TokType
import dz.kay.sqlab.ui.EditorColors
import dz.kay.sqlab.ui.LocalEditorColors
import dz.kay.sqlab.ui.codeStyle

/** Colors tokens. Cached per text so typing stays fast. */
private class Highlighter(private val colors: EditorColors, private val search: String) : VisualTransformation {
    private var lastText: String? = null
    private var last: AnnotatedString? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val cached = if (raw == lastText) last else null
        val styled = cached ?: build(raw).also { lastText = raw; last = it }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    private fun build(src: String): AnnotatedString {
        val b = AnnotatedString.Builder(src)
        val toks = Lexer.lex(src)
        for ((i, t) in toks.withIndex()) {
            val style: SpanStyle? = when (t.type) {
                TokType.COMMENT -> SpanStyle(color = colors.comment, fontStyle = FontStyle.Italic)
                TokType.STRING -> SpanStyle(color = colors.string)
                TokType.NUMBER -> SpanStyle(color = colors.number)
                TokType.BIND -> SpanStyle(color = colors.bind, fontWeight = FontWeight.SemiBold)
                TokType.QIDENT -> SpanStyle(color = colors.text, fontStyle = FontStyle.Italic)
                TokType.OP, TokType.PUNCT -> SpanStyle(color = colors.operator)
                TokType.WORD -> {
                    val prevDot = i > 0 && toks[i - 1].isOp(".")
                    val nextParen = toks.getOrNull(i + 1)?.isOp("(") == true
                    when {
                        t.upper in Keywords.types -> SpanStyle(color = colors.type)
                        !prevDot && (t.upper in Keywords.sql || t.upper in Keywords.plsql) -> SpanStyle(color = colors.keyword, fontWeight = FontWeight.SemiBold)
                        nextParen || t.upper in Keywords.functions -> SpanStyle(color = colors.function)
                        else -> null
                    }
                }
                else -> null
            }
            if (style != null) b.addStyle(style, t.start, t.end)
        }
        if (search.isNotEmpty()) {
            var idx = src.indexOf(search, ignoreCase = true)
            while (idx >= 0) {
                b.addStyle(SpanStyle(background = colors.match), idx, idx + search.length)
                idx = src.indexOf(search, idx + search.length, ignoreCase = true)
            }
        }
        return b.toAnnotatedString()
    }
}

private val openers = listOf("BEGIN", "THEN", "LOOP", "DECLARE", "IS", "AS", "ELSE", "EXCEPTION")

/** Applies typing helpers: phone-keyboard quote fixes, auto-indent, auto-close. */
fun smartEdit(old: TextFieldValue, new: TextFieldValue, autoIndent: Boolean, autoClose: Boolean): TextFieldValue {
    var v = new
    // phone keyboards replace ' and " with curly quotes, and -- with a dash
    if (v.text.any { it == '’' || it == '‘' || it == '“' || it == '”' || it == '—' }) {
        val fixed = v.text.replace('’', '\'').replace('‘', '\'').replace('“', '"').replace('”', '"').replace("—", "--")
        val delta = fixed.length - v.text.length
        v = TextFieldValue(fixed, TextRange((v.selection.start + delta).coerceIn(0, fixed.length)), v.composition)
    }
    val inserted = v.text.length - old.text.length
    val caret = v.selection.start
    if (inserted == 1 && v.selection.collapsed && caret > 0 && v.text.removeRange(caret - 1, caret) == old.text) {
        val c = v.text[caret - 1]
        val text = v.text
        if (c == '\n' && autoIndent) {
            val prevLineStart = text.lastIndexOf('\n', caret - 2) + 1
            val prevLine = text.substring(prevLineStart, caret - 1)
            var indent = prevLine.takeWhile { it == ' ' || it == '\t' }
            val trimmed = prevLine.trim().uppercase()
            val lastWord = trimmed.takeLastWhile { it.isLetter() }
            if (lastWord in openers || trimmed.endsWith("(")) indent += "    "
            if (indent.isNotEmpty()) {
                val nt = text.substring(0, caret) + indent + text.substring(caret)
                return TextFieldValue(nt, TextRange(caret + indent.length))
            }
        }
        if (autoClose) {
            val next = text.getOrNull(caret)
            when (c) {
                '(' -> if (next == null || next.isWhitespace() || next == ')' || next == ';' || next == ',') {
                    return TextFieldValue(text.substring(0, caret) + ")" + text.substring(caret), TextRange(caret))
                }
                ')' -> if (next == ')') return TextFieldValue(text.removeRange(caret, caret + 1), TextRange(caret))
                '\'' -> {
                    val lineStart = text.lastIndexOf('\n', caret - 2) + 1
                    val quotesBefore = text.substring(lineStart, caret - 1).count { it == '\'' }
                    if (next == '\'' && quotesBefore % 2 == 1) return TextFieldValue(text.removeRange(caret, caret + 1), TextRange(caret))
                    val prev = text.getOrNull(caret - 2)
                    if (quotesBefore % 2 == 0 && (next == null || !next.isLetterOrDigit()) && (prev == null || !prev.isLetterOrDigit()))
                        return TextFieldValue(text.substring(0, caret) + "'" + text.substring(caret), TextRange(caret))
                }
            }
        }
    }
    return v
}

@Composable
fun CodeEditor(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: Int = 14,
    lineNumbers: Boolean = true,
    wrap: Boolean = true,
    errorLines: Set<Int> = emptySet(),
    problemLines: Map<Int, Boolean> = emptyMap(),
    search: String = "",
    autoIndent: Boolean = true,
    autoClose: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
    onShortcut: (String) -> Boolean = { false },
    readOnly: Boolean = false,
    /** What the last run covered; a new [flashKey] plays the sweep over [flashRange]. */
    flashRange: IntRange? = null,
    flashKey: Int = 0,
    /** Suggestions to show in a popup at the cursor (desktop, hardware keyboards); null hides it. */
    completion: List<dz.kay.sqlab.engine.Suggestion>? = null,
    onAcceptCompletion: (dz.kay.sqlab.engine.Suggestion) -> Unit = {},
    onDismissCompletion: () -> Unit = {},
    onRequestCompletion: () -> Unit = {},
) {
    val colors = LocalEditorColors.current
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var viewportHeight by remember { mutableStateOf(0) }
    val highlighter = remember(colors, search) { Highlighter(colors, search) }
    val textStyle = codeStyle(fontSize, colors.text)
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val lineCount = value.text.count { it == '\n' } + 1
    val gutterWidth = with(density) { (lineCount.toString().length.coerceAtLeast(2) * fontSize * 0.62f + 18).dp }
    var picked by remember(completion) { mutableStateOf(0) }
    val popup = completion?.takeIf { it.isNotEmpty() }

    // run flash: a band sweeps down over the statement that ran, then fades
    val sweep = remember { Animatable(1f) }
    val glow = remember { Animatable(0f) }
    LaunchedEffect(flashKey) {
        if (flashKey == 0 || flashRange == null) return@LaunchedEffect
        sweep.snapTo(0f); glow.snapTo(1f)
        sweep.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        glow.animateTo(0f, tween(700, delayMillis = 150))
    }

    // keep the cursor visible while typing
    LaunchedEffect(value.selection, layout, viewportHeight) {
        val l = layout ?: return@LaunchedEffect
        if (viewportHeight <= 0) return@LaunchedEffect
        val r = try { l.getCursorRect(value.selection.end.coerceIn(0, l.layoutInput.text.length)) } catch (_: Exception) { return@LaunchedEffect }
        val top = r.top.toInt()
        val bottom = r.bottom.toInt()
        val margin = with(density) { 24.dp.roundToPx() }
        if (top < vScroll.value) vScroll.scrollTo((top - margin).coerceAtLeast(0))
        else if (bottom > vScroll.value + viewportHeight) vScroll.scrollTo(bottom - viewportHeight + margin)
    }

    BoxWithConstraints(modifier.background(colors.background).onSizeChanged { viewportHeight = it.height }) {
        val viewportWidth = maxWidth
        Box(Modifier.fillMaxSize().verticalScroll(vScroll)) {
            Row(Modifier.fillMaxWidth()) {
                if (lineNumbers) {
                    val l = layout
                    val heightDp = with(density) { (l?.size?.height ?: 0).toDp() }
                    Canvas(Modifier.width(gutterWidth).height(heightDp + 24.dp).background(colors.gutter)) {
                        if (l == null) return@Canvas
                        // walk the text this layout was built from; value.text can be a frame ahead
                        val text = l.layoutInput.text.text
                        var lineStart = 0
                        var lineNo = 1
                        val gutterStyle = codeStyle(fontSize - 2, colors.gutterText)
                        while (lineStart <= text.length) {
                            val visual = l.getLineForOffset(lineStart.coerceAtMost(text.length))
                            val top = l.getLineTop(visual) + 8.dp.toPx()
                            val bottom = l.getLineBottom(visual) + 8.dp.toPx()
                            val label = measurer.measure(lineNo.toString(), gutterStyle)
                            val x = size.width - label.size.width - 8.dp.toPx()
                            val y = top + (bottom - top - label.size.height) / 2
                            drawText(label, topLeft = Offset(x, y))
                            val mark = when {
                                lineNo in errorLines -> colors.errorMark
                                problemLines[lineNo] == true -> colors.errorMark
                                problemLines[lineNo] == false -> colors.warningMark
                                else -> null
                            }
                            if (mark != null) drawRect(mark, topLeft = Offset(0f, top), size = Size(3.dp.toPx(), bottom - top))
                            val next = text.indexOf('\n', lineStart)
                            if (next < 0) break
                            lineStart = next + 1
                            lineNo++
                        }
                    }
                }
                val fieldModifier = Modifier
                    .padding(start = 10.dp, end = 12.dp, top = 8.dp, bottom = 16.dp)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val mod = e.isCtrlPressed || e.isMetaPressed
                        // the suggestion popup takes the arrows, Enter, Tab and Esc while it's open
                        if (popup != null) when (e.key) {
                            Key.DirectionDown -> { picked = (picked + 1) % popup.size; return@onPreviewKeyEvent true }
                            Key.DirectionUp -> { picked = (picked - 1 + popup.size) % popup.size; return@onPreviewKeyEvent true }
                            Key.Enter, Key.NumPadEnter, Key.Tab -> if (!mod) { onAcceptCompletion(popup[picked.coerceIn(0, popup.lastIndex)]); return@onPreviewKeyEvent true }
                            Key.Escape -> { onDismissCompletion(); return@onPreviewKeyEvent true }
                            else -> {}
                        }
                        when {
                            mod && e.key == Key.Spacebar -> { onRequestCompletion(); true }
                            mod && e.key == Key.Enter -> onShortcut(if (e.isShiftPressed) "runScript" else "run")
                            e.key == Key.F5 -> onShortcut("runScript")
                            mod && e.key == Key.Z -> onShortcut(if (e.isShiftPressed) "redo" else "undo")
                            mod && e.key == Key.Y -> onShortcut("redo")
                            mod && e.key == Key.F -> onShortcut("find")
                            mod && e.key == Key.S -> onShortcut("save")
                            e.key == Key.Tab && !readOnly -> {
                                val s = value.selection.start
                                onValueChange(TextFieldValue(value.text.substring(0, s) + "    " + value.text.substring(value.selection.end), TextRange(s + 4)))
                                true
                            }
                            else -> false
                        }
                    }
                    .drawBehind {
                        val l = layout ?: return@drawBehind
                        val text = l.layoutInput.text.text
                        fun lineRange(line: Int): Pair<Float, Float>? {
                            var start = 0
                            repeat(line - 1) { val n = text.indexOf('\n', start); if (n < 0) return null; start = n + 1 }
                            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
                            return l.getLineTop(l.getLineForOffset(start)) to l.getLineBottom(l.getLineForOffset(end))
                        }
                        // current line
                        val caret = value.selection.end.coerceIn(0, text.length)
                        val cl = l.getLineForOffset(caret)
                        drawRect(colors.currentLine, topLeft = Offset(-10.dp.toPx(), l.getLineTop(cl)), size = Size(size.width + 22.dp.toPx(), l.getLineBottom(cl) - l.getLineTop(cl)))
                        val g = glow.value
                        if (g > 0f && flashRange != null && text.isNotEmpty()) {
                            val first = flashRange.first.coerceIn(0, text.length)
                            // skip leading blank lines/comments' whitespace so the band starts on the code
                            var start = first
                            while (start < text.length - 1 && text[start].isWhitespace()) start++
                            val end = (flashRange.last + 1).coerceIn(start, text.length)
                            val top = l.getLineTop(l.getLineForOffset(start))
                            val bottom = l.getLineBottom(l.getLineForOffset((end - 1).coerceAtLeast(start)))
                            val h = (bottom - top) * sweep.value
                            drawRect(colors.keyword.copy(alpha = 0.16f * g), topLeft = Offset(-10.dp.toPx(), top), size = Size(size.width + 22.dp.toPx(), h))
                            drawRect(colors.keyword.copy(alpha = 0.9f * g), topLeft = Offset(-10.dp.toPx(), top), size = Size(3.dp.toPx(), h))
                        }
                        for (line in errorLines) {
                            val (t, b) = lineRange(line) ?: continue
                            drawRect(colors.errorLine, topLeft = Offset(-10.dp.toPx(), t), size = Size(size.width + 22.dp.toPx(), b - t))
                        }
                    }
                val field: @Composable (Modifier) -> Unit = { m -> Box {
                    BasicTextField(
                        value = value,
                        onValueChange = { nv -> onValueChange(smartEdit(value, nv, autoIndent, autoClose)) },
                        modifier = m,
                        readOnly = readOnly,
                        textStyle = textStyle,
                        cursorBrush = SolidColor(colors.keyword),
                        visualTransformation = highlighter,
                        onTextLayout = { layout = it },
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Ascii,
                        ),
                    )
                    // under the cursor, like an IDE; the editor keeps the focus
                    val l = layout
                    if (popup != null && l != null) {
                        val caret = value.selection.end.coerceIn(0, l.layoutInput.text.length)
                        val r = l.getCursorRect(caret)
                        val pad = with(density) { 10.dp.roundToPx() }
                        val top = with(density) { 8.dp.roundToPx() }
                        androidx.compose.ui.window.Popup(
                            offset = androidx.compose.ui.unit.IntOffset(r.left.toInt() + pad - with(density) { 8.dp.roundToPx() }, r.bottom.toInt() + top + 2),
                            properties = androidx.compose.ui.window.PopupProperties(focusable = false),
                            onDismissRequest = onDismissCompletion,
                        ) { CompletionPopup(popup, picked.coerceIn(0, popup.lastIndex), onAcceptCompletion) }
                    }
                } }
                if (wrap) {
                    field(fieldModifier.fillMaxWidth())
                } else {
                    Box(Modifier.horizontalScroll(hScroll)) {
                        field(fieldModifier.widthIn(min = viewportWidth - gutterWidth))
                    }
                }
            }
        }
    }
}

/** The suggestion list under the cursor: name, then what it is (column of which table, keyword…). */
@Composable
private fun CompletionPopup(items: List<dz.kay.sqlab.engine.Suggestion>, picked: Int, onPick: (dz.kay.sqlab.engine.Suggestion) -> Unit) {
    val colors = androidx.compose.material3.MaterialTheme.colorScheme
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(picked) { list.animateScrollToItem((picked - 3).coerceAtLeast(0)) }
    androidx.compose.material3.Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        color = colors.surfaceContainerHigh,
        shadowElevation = 8.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.widthIn(min = 220.dp, max = 360.dp).heightIn(max = 260.dp),
    ) {
        androidx.compose.foundation.lazy.LazyColumn(state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 4.dp)) {
            items(items.size) { i ->
                val s = items[i]
                val on = i == picked
                Row(
                    Modifier.fillMaxWidth().background(if (on) colors.secondaryContainer else Color.Transparent)
                        .clickable { onPick(s) }.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    androidx.compose.material3.Text(s.label, fontFamily = Mono, fontSize = 13.sp, maxLines = 1,
                        color = if (on) colors.onSecondaryContainer else colors.onSurface, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Text(
                        if (s.detail.isNotEmpty()) "${s.kind} · ${s.detail.lowercase()}" else s.kind,
                        fontSize = 11.sp, color = colors.outline, maxLines = 1, modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }
        }
    }
}
