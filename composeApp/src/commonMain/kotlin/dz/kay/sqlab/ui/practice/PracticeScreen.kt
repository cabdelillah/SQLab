package dz.kay.sqlab.ui.practice

import androidx.compose.foundation.background
import dz.kay.sqlab.ui.trCount
import dz.kay.sqlab.ui.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.app.ExerciseSet
import dz.kay.sqlab.app.Question
import dz.kay.sqlab.engine.ResultCompare
import dz.kay.sqlab.engine.RunResult
import dz.kay.sqlab.platform.FileActions
import dz.kay.sqlab.ui.Mono
import dz.kay.sqlab.ui.common.ResultGrid
import dz.kay.sqlab.ui.editor.CodeEditor
import dz.kay.sqlab.ui.files.ConfirmDialog
import dz.kay.sqlab.ui.files.RenameDialog
import kotlinx.coroutines.launch

/**
 * Self-test: you write questions with a hidden reference query; later you (or a classmate,
 * after sharing the set) answer them and SQLab checks the result.
 */
@Composable
fun PracticeScreen(app: AppState, files: FileActions) {
    var openSet by remember { mutableStateOf<String?>(null) }
    var openQuestion by remember { mutableStateOf<String?>(null) }
    val set = app.exerciseSets.firstOrNull { it.id == openSet }
    val question = set?.questions?.firstOrNull { it.id == openQuestion }
    when {
        set != null && question != null -> QuestionView(app, set, question, onNext = { openQuestion = it }) { openQuestion = null }
        set != null -> SetView(app, files, set, onBack = { openSet = null }, onOpen = { openQuestion = it })
        else -> SetList(app, files) { openSet = it }
    }
}

@Composable
private fun SetList(app: AppState, files: FileActions, onOpen: (String) -> Unit) {
    var creating by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Practice"), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.width(8.dp))
                Text(tr("BETA"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = colors.onTertiary, maxLines = 1, softWrap = false,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.tertiary).padding(horizontal = 8.dp, vertical = 2.dp))
            }
            Text(tr("Practice is experimental: answer checking may judge some correct queries as wrong. Your sets are saved, but the format may change."),
                fontSize = 12.sp, color = colors.tertiary, modifier = Modifier.padding(top = 4.dp))
            Text(tr("Write your own questions with a hidden answer, then test yourself. Share a set with classmates as a .json file."),
                fontSize = 13.sp, color = colors.outline, modifier = Modifier.padding(vertical = 4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 6.dp)) {
                FilledTonalButton(onClick = { creating = true }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("New set")) }
                OutlinedButton(onClick = { files.pick { f -> if (f != null) app.importFile(f.name, f.bytes) } }) { Text(tr("Import set")) }
            }
        }
        itemsIndexed(app.exerciseSets, key = { _, s -> s.id }) { _, s ->
            val solved = s.questions.count { it.solved }
            Card(Modifier.fillMaxWidth().clickable { onOpen(s.id) }, colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.School, null, tint = colors.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title, fontWeight = FontWeight.SemiBold)
                        Text(tr("{0} questions · {1} solved · database {2}", s.questions.size, solved, s.database), fontSize = 12.sp, color = colors.outline)
                    }
                    if (s.questions.isNotEmpty()) Progress(solved, s.questions.size)
                }
            }
        }
    }
    if (creating) RenameDialog("New exercise set", "", { creating = false }) { title ->
        val id = app.newId()
        app.saveSet(ExerciseSet(id, title.trim(), database = app.currentDb ?: "commandes"))
        onOpen(id)
    }
}

@Composable
private fun Progress(done: Int, total: Int) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.width(54.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.surfaceVariant)) {
        Box(Modifier.fillMaxWidth(done.toFloat() / total).height(6.dp).clip(RoundedCornerShape(3.dp)).background(colors.primary))
    }
}

@Composable
private fun SetView(app: AppState, files: FileActions, set: ExerciseSet, onBack: () -> Unit, onOpen: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Question?>(null) }
    var adding by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(set.title, style = MaterialTheme.typography.titleMedium)
                Text(tr("Runs on database: {0}", set.database) + if (set.database != app.currentDb) tr(" (open it in Files)") else "", fontSize = 12.sp,
                    color = if (set.database != app.currentDb) colors.error else colors.outline)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Set actions") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(tr("Rename")) }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text(tr("Use the open database")) }, onClick = { menu = false; app.saveSet(set.copy(database = app.currentDb ?: set.database)) })
                    DropdownMenuItem(text = { Text(tr("Share with classmates")) }, onClick = {
                        menu = false
                        files.share(set.title.replace(Regex("[^A-Za-z0-9 _-]"), "_") + ".json", app.exportSet(set), "application/json")
                    })
                    DropdownMenuItem(text = { Text(tr("Reset progress")) }, onClick = {
                        menu = false; app.saveSet(set.copy(questions = set.questions.map { it.copy(solved = false, attempts = 0, lastAnswer = "") }))
                    })
                    DropdownMenuItem(text = { Text(tr("Delete set"), color = colors.error) }, onClick = { menu = false; deleting = true })
                }
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (set.questions.isEmpty()) item {
                Text(tr("No questions yet. Add one: write the question, and the query that answers it. The query stays hidden while you practice."),
                    color = colors.outline, modifier = Modifier.padding(vertical = 16.dp))
            }
            itemsIndexed(set.questions, key = { _, q -> q.id }) { i, q ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceContainerLow)
                        .clickable { onOpen(q.id) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (q.solved) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null,
                        tint = if (q.solved) colors.primary else colors.outline)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${i + 1}. ${q.text}", fontSize = 14.sp)
                        if (q.attempts > 0) Text(trCount(q.attempts, "{0} attempt", "{0} attempts"), fontSize = 11.sp, color = colors.outline)
                    }
                    TextButton(onClick = { editing = q }) { Text(tr("Edit")) }
                }
            }
        }
        Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().padding(12.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(tr("Add question"))
        }
    }
    if (adding || editing != null) {
        QuestionEditor(app, editing, onDismiss = { adding = false; editing = null }) { q ->
            val list = if (editing != null) set.questions.map { if (it.id == q.id) q else it } else set.questions + q
            app.saveSet(set.copy(questions = list))
            adding = false; editing = null
        }
    }
    if (renaming) RenameDialog("Rename set", set.title, { renaming = false }) { app.saveSet(set.copy(title = it.trim())) }
    if (deleting) ConfirmDialog(tr("Delete \"{0}\"?", set.title), "Its questions will be removed.", { deleting = false }) { app.deleteSet(set.id); onBack() }
}

@Composable
private fun QuestionEditor(app: AppState, existing: Question?, onDismiss: () -> Unit, onSave: (Question) -> Unit) {
    var text by remember { mutableStateOf(existing?.text ?: "") }
    var ref by remember { mutableStateOf(existing?.reference ?: "") }
    var ordered by remember { mutableStateOf(existing?.orderMatters ?: false) }
    var test by remember { mutableStateOf<RunResult?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(if (existing == null) "New question" else "Edit question")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(text, { text = it }, label = { Text(tr("Question")) }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(ref, { ref = it; test = null }, label = { Text(tr("Reference query (hidden while practicing)")) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = Mono), modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text(tr("Row order matters"), Modifier.weight(1f))
                    Switch(ordered, { ordered = it })
                }
                TextButton(onClick = { scope.launch { test = app.runQuery(ref) } }) { Text(tr("Test the reference query")) }
                test?.let { r ->
                    val err = r.log.firstOrNull { it.kind == dz.kay.sqlab.engine.LogKind.ERROR }
                    if (err != null) Text(err.text.lines().last(), color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    else Text(tr("{0} row(s) returned.", r.grids.firstOrNull()?.totalRows ?: 0), fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = text.isNotBlank() && ref.isNotBlank(), onClick = {
                onSave((existing ?: Question(app.newId(), "", "")).copy(text = text.trim(), reference = ref.trim(), orderMatters = ordered))
            }) { Text(tr("Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun QuestionView(app: AppState, set: ExerciseSet, q: Question, onNext: (String) -> Unit, onBack: () -> Unit) {
    var answer by remember(q.id) { mutableStateOf(TextFieldValue(q.lastAnswer)) }
    var outcome by remember(q.id) { mutableStateOf<ResultCompare.Outcome?>(null) }
    var mine by remember(q.id) { mutableStateOf<RunResult?>(null) }
    var checking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val index = set.questions.indexOfFirst { it.id == q.id }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(tr("Question {0} of {1}", index + 1, set.questions.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (q.solved) Icon(Icons.Filled.CheckCircle, "Solved", tint = colors.primary, modifier = Modifier.padding(end = 12.dp))
        }
        Text(q.text, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (q.orderMatters) Text(tr("The order of the rows matters."), fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(horizontal = 16.dp))
        CodeEditor(
            value = answer,
            onValueChange = { answer = it },
            modifier = Modifier.fillMaxWidth().height(170.dp).padding(12.dp).clip(RoundedCornerShape(10.dp)),
            fontSize = app.settings.fontSize,
            lineNumbers = false,
            autoIndent = app.settings.autoIndent,
            autoClose = app.settings.autoClose,
        )
        Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !checking && answer.text.isNotBlank(), onClick = {
                checking = true
                scope.launch {
                    val o = app.checkAnswer(q, answer.text)
                    outcome = o
                    mine = app.runQuery(answer.text.trim().trimEnd(';'))
                    app.saveSet(set.copy(questions = set.questions.map {
                        if (it.id == q.id) it.copy(attempts = it.attempts + 1, solved = it.solved || o.correct, lastAnswer = answer.text) else it
                    }))
                    checking = false
                }
            }) { Text(tr("Check")) }
            if (index + 1 < set.questions.size) OutlinedButton(onClick = { onNext(set.questions[index + 1].id) }) { Text(tr("Next question")) }
        }
        outcome?.let { o ->
            Column(Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(10.dp))
                .background(if (o.correct) colors.primaryContainer else colors.errorContainer).padding(12.dp)) {
                Text(tr(if (o.correct) "Correct" else "Not yet"), fontWeight = FontWeight.SemiBold,
                    color = if (o.correct) colors.onPrimaryContainer else colors.onErrorContainer)
                Text(o.summary, fontSize = 14.sp, color = if (o.correct) colors.onPrimaryContainer else colors.onErrorContainer)
                if (o.missing.isNotEmpty()) Text("Missing, e.g.: " + o.missing.first().joinToString(" | "), fontFamily = Mono, fontSize = 12.sp, color = colors.onErrorContainer)
                if (o.extra.isNotEmpty()) Text("Not expected, e.g.: " + o.extra.first().joinToString(" | "), fontFamily = Mono, fontSize = 12.sp, color = colors.onErrorContainer)
            }
        }
        mine?.grids?.firstOrNull()?.let { g ->
            Text(tr("Your result"), fontSize = 12.sp, color = colors.outline, modifier = Modifier.padding(horizontal = 16.dp))
            ResultGrid(g.columns, g.rows, Modifier.fillMaxWidth().weight(1f).padding(horizontal = 4.dp))
        }
    }
}
