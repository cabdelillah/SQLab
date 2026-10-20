package dz.kay.sqlab.ui.models

import androidx.compose.animation.animateContentSize
import dz.kay.sqlab.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.engine.Normalizer
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.platform.FileActions
import dz.kay.sqlab.ui.LocalEditorColors
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.schema.Picker

private const val EXAMPLE_ATTRS = "num_cmd, date_cmd, num_cli, nom_cli, num_art, designation, prix, qte"
private const val EXAMPLE_FDS = "num_cmd -> date_cmd, num_cli\nnum_cli -> nom_cli\nnum_art -> designation, prix\nnum_cmd, num_art -> qte"

/** Type a relation's attributes and functional dependencies; see its keys, normal form and 3NF decomposition. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NormalizeView(app: AppState, files: FileActions, tables: List<Session.TableInfo>) {
    val colors = MaterialTheme.colorScheme
    var attrs by rememberSaveable { mutableStateOf("") }
    var fds by rememberSaveable { mutableStateOf("") }
    val analysis = remember(attrs, fds) {
        if (attrs.isBlank() && fds.isBlank()) null else runCatching { Normalizer.analyse(attrs, fds) }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AssistChip(onClick = { attrs = EXAMPLE_ATTRS; fds = EXAMPLE_FDS }, label = { Text(tr("Example: flat COMMANDE")) },
                    leadingIcon = { Icon(Icons.Filled.Lightbulb, null, Modifier.size(16.dp)) })
                if (tables.isNotEmpty()) Picker(tr("From a table"), tables.map { it.name.uppercase() }, Modifier.width(180.dp)) { name ->
                    val t = tables.first { it.name.equals(name, ignoreCase = true) }
                    attrs = t.columns.joinToString(", ") { it.name.lowercase() }
                    val key = t.columns.filter { it.pk }.map { it.name.lowercase() }
                    val rest = t.columns.filter { !it.pk }.map { it.name.lowercase() }
                    fds = if (key.isNotEmpty() && rest.isNotEmpty()) "${key.joinToString(", ")} -> ${rest.joinToString(", ")}" else ""
                }
                if (attrs.isNotEmpty() || fds.isNotEmpty()) TextButton(onClick = { attrs = ""; fds = "" }) { Text(tr("Clear")) }
            }
        }
        item {
            OutlinedTextField(attrs, { attrs = it }, Modifier.fillMaxWidth(), label = { Text(tr("Attributes of the relation")) },
                placeholder = { Text(tr("num_cmd, date_cmd, num_cli…"), fontFamily = Mono) }, singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
        }
        item {
            OutlinedTextField(fds, { fds = it }, Modifier.fillMaxWidth(), label = { Text(tr("Functional dependencies, one per line")) },
                placeholder = { Text(tr("num_cmd -> date_cmd, num_cli\nnum_cli -> nom_cli"), fontFamily = Mono) }, minLines = 4,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                supportingText = { Text(tr("a, b -> c means: knowing a and b gives exactly one c.")) })
        }

        when {
            analysis == null -> item {
                Text(tr("Type the attributes and their dependencies, or tap the example, to see the keys, the normal form and how to decompose."),
                    fontSize = 13.sp, color = colors.outline, modifier = Modifier.padding(top = 8.dp))
            }
            analysis.isFailure -> item {
                Text(analysis.exceptionOrNull()?.message ?: "", fontSize = 13.sp, color = colors.error)
            }
            else -> {
                val a = analysis.getOrThrow()
                item { Ladder(a) }
                if (a.added.isNotEmpty()) item {
                    Text(tr("Added from the dependencies: {0}", a.added.joinToString(", ")), fontSize = 12.sp, color = colors.outline)
                }
                item {
                    Card(if (a.keys.size == 1) "Candidate key" else "Candidate keys") {
                        a.keys.forEach { k -> Text(underlined(k.sorted(), k), fontFamily = Mono, fontSize = 14.sp) }
                        Text(tr("Prime attributes (in a key): {0}", a.prime.sorted().joinToString(", ")), fontSize = 12.sp, color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
                if (a.secondNf.isNotEmpty()) item { Violations("Why not 2NF", "Partial dependency: an attribute depends on only part of the key.", a.secondNf) }
                if (a.thirdNf.isNotEmpty()) item { Violations("Why not 3NF", "Transitive dependency: an attribute depends on something that isn't a key.", a.thirdNf) }
                if (a.bcnf.isNotEmpty() && a.thirdNf.isEmpty()) item { Violations("Why not BCNF", "Every determinant must be a key.", a.bcnf) }
                item {
                    Card("Minimal cover") {
                        a.minimalCover.forEach { Text(it.toString(), fontFamily = Mono, fontSize = 13.sp) }
                    }
                }
                item {
                    val text = a.decomposition.joinToString("\n") { r ->
                        r.name + " (" + r.attributes.joinToString(", ") { if (it in r.key) "_${it}_" else it } + ")"
                    }
                    Card("3NF decomposition", action = { files.copyText(text); app.message = tr("Decomposition copied.") }) {
                        a.decomposition.forEach { r ->
                            Text(buildAnnotatedString {
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = colors.primary)) { append(r.name) }
                                append(" (")
                                append(underlined(r.attributes, r.key))
                                append(")")
                            }, fontFamily = Mono, fontSize = 14.sp, modifier = Modifier.padding(vertical = 2.dp))
                        }
                        Text(
                            if (a.thirdNf.isEmpty() && a.bcnf.isNotEmpty())
                                "Already in 3NF. Reaching BCNF would mean losing a dependency, so most courses stop at 3NF here."
                            else "One relation per determinant (its key is underlined). Every dependency is kept and joining them gives back the original rows. Rename R1, R2… to meaningful names.",
                            fontSize = 12.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun underlined(attrs: List<String>, key: Set<String>) = buildAnnotatedString {
    attrs.forEachIndexed { i, x ->
        if (i > 0) append(", ")
        if (x in key) withStyle(SpanStyle(textDecoration = TextDecoration.Underline, fontWeight = FontWeight.SemiBold)) { append(x) } else append(x)
    }
}

/** 1NF ✓ 2NF ✗ … : how far the relation goes. */
@Composable
private fun Ladder(a: Normalizer.Analysis) {
    val colors = MaterialTheme.colorScheme
    val ok = listOf("1NF" to true, "2NF" to a.secondNf.isEmpty(), "3NF" to (a.secondNf.isEmpty() && a.thirdNf.isEmpty()),
        "BCNF" to (a.secondNf.isEmpty() && a.thirdNf.isEmpty() && a.bcnf.isEmpty()))
    Column(Modifier.animateContentSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ok.forEach { (name, pass) ->
                val tint: Color = if (pass) colors.primary else colors.error
                Row(Modifier.clip(RoundedCornerShape(50)).background(tint.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (pass) Icons.Filled.Check else Icons.Filled.Close, null, Modifier.size(14.dp), tint = tint)
                    Spacer(Modifier.width(4.dp))
                    Text(tr(name), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = tint, maxLines = 1, softWrap = false)
                }
            }
        }
        Text(tr("This relation is in {0}.", tr(a.highestForm)), fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun Card(title: String, action: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerLow).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr(title).uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = colors.outline, modifier = Modifier.weight(1f))
            if (action != null) TextButton(onClick = action) {
                Icon(Icons.Filled.ContentCopy, null, Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)); Text(tr("Copy"), fontSize = 12.sp)
            }
        }
        Spacer(Modifier.size(4.dp))
        content()
    }
}

@Composable
private fun Violations(title: String, rule: String, list: List<Normalizer.Violation>) {
    val warn = LocalEditorColors.current.warningMark
    Card(title) {
        Text(tr(rule), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 6.dp))
        list.forEach { v ->
            Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(8.dp)).background(warn.copy(alpha = 0.10f)).padding(10.dp)) {
                Text(v.fd.toString(), fontFamily = Mono, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(v.why, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
