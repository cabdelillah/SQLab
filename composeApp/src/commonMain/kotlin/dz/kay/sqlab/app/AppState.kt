package dz.kay.sqlab.app

import androidx.compose.runtime.getValue
import dz.kay.sqlab.ui.tr
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import dz.kay.sqlab.engine.BundledConnection
import dz.kay.sqlab.engine.Level
import dz.kay.sqlab.engine.Lexer
import dz.kay.sqlab.engine.ResultCompare
import dz.kay.sqlab.engine.RowSet
import dz.kay.sqlab.engine.RunResult
import dz.kay.sqlab.engine.ScriptSplitter
import dz.kay.sqlab.engine.ObjectTypes
import dz.kay.sqlab.engine.Session
import dz.kay.sqlab.engine.UnitKind
import dz.kay.sqlab.platform.Fs
import dz.kay.sqlab.plsql.Checker
import dz.kay.sqlab.plsql.Parser
import dz.kay.sqlab.plsql.PlValues
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.TimeSource

/** A problem shown live in the editor gutter and the Problems tab. */
data class Problem(val line: Int, val error: Boolean, val message: String, val hint: String = "")

/** One open script. */
class EditorTab(val fileName: String, text: String) {
    var value by mutableStateOf(TextFieldValue(text))
    var result by mutableStateOf<RunResult?>(null)
    var selectedGrid by mutableStateOf(0)
    /** The text the last run covered, and a counter that changes on every run (drives the editor flash). */
    var runRange by mutableStateOf<IntRange?>(null)
    var runCount by mutableStateOf(0)
    /** The last run was ⏩ Run all (the whole script), not ▶ on one statement. */
    var runWhole by mutableStateOf(false)
    /** When the last run started and when its result arrived; run animations only play while these are recent. */
    var runAt: TimeSource.Monotonic.ValueTimeMark? = null
    var resultAt: TimeSource.Monotonic.ValueTimeMark? = null

    /** True within [ms] of [mark], so animations don't replay when a screen comes back. */
    fun recent(mark: TimeSource.Monotonic.ValueTimeMark?, ms: Long) = mark != null && mark.elapsedNow().inWholeMilliseconds < ms
    var problems by mutableStateOf<List<Problem>>(emptyList())
    var dirty by mutableStateOf(false)
    internal var lintJob: Job? = null
    internal var saveJob: Job? = null

    // undo / redo
    private val undo = ArrayList<TextFieldValue>()
    private val redo = ArrayList<TextFieldValue>()
    private var lastPush = TimeSource.Monotonic.markNow()
    val title get() = fileName.removeSuffix(".sql")
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun edit(newValue: TextFieldValue) {
        val old = value
        if (old.text != newValue.text) {
            val boundary = newValue.text.length != old.text.length && newValue.text.getOrNull(newValue.selection.start - 1)?.let { it == ' ' || it == '\n' || it == ';' } == true
            if (undo.isEmpty() || boundary || lastPush.elapsedNow().inWholeMilliseconds > 800) {
                undo += old
                if (undo.size > 200) undo.removeAt(0)
            }
            lastPush = TimeSource.Monotonic.markNow()
            redo.clear()
            dirty = true
        }
        value = newValue
    }

    fun undo() {
        val prev = undo.removeLastOrNull() ?: return
        redo += value
        value = prev
        dirty = true
    }

    fun redo() {
        val next = redo.removeLastOrNull() ?: return
        undo += value
        value = next
        dirty = true
    }
}

data class SchemaSnapshot(
    val tables: List<Session.TableInfo> = emptyList(),
    val views: List<String> = emptyList(),
    val sequences: List<String> = emptyList(),
    val objects: List<Session.ObjectInfo> = emptyList(),
    /** CREATE TYPE: object types, VARRAYs and nested tables. */
    val types: List<ObjectTypes.UserType> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class AppState(private val scope: CoroutineScope) {
    companion object {
        const val EMPTY_DB = "mydb"
        /** Course scripts are a few KB; beyond this the editor is too slow to draw on a phone. */
        const val MAX_SCRIPT_BYTES = 200 * 1024
    }

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    val dir = Fs.appDir()
    private val dbDir = "$dir/databases"
    private val scriptDir = "$dir/scripts"
    private val practiceDir = "$dir/practice"
    private val modelsDir = "$dir/models"
    private val settingsPath = "$dir/settings.json"
    private val historyPath = "$dir/history.json"

    /** Every database call runs here, one at a time. */
    private val db = Dispatchers.Default.limitedParallelism(1)
    private var session: Session? = null

    var settings by mutableStateOf(Settings())
        private set
    val databases = mutableStateListOf<String>()
    val scripts = mutableStateListOf<String>()
    var currentDb by mutableStateOf<String?>(null)
        private set
    var schema by mutableStateOf(SchemaSnapshot())
        private set
    val tabs = mutableStateListOf<EditorTab>()
    var activeTab by mutableStateOf(0)
    var running by mutableStateOf(false)
        private set
    var ready by mutableStateOf(false)
        private set
    val history = mutableStateListOf<HistoryItem>()
    val exerciseSets = mutableStateListOf<ExerciseSet>()
    var message by mutableStateOf<String?>(null)
    /** The onboarding guide is on screen (first launch, or replayed from Settings). */
    var guideOpen by mutableStateOf(false)

    /** First launch: the guide asks whether to load the course samples before anything is created. */
    var setupPending by mutableStateOf(false)
        private set
    var setupWithSamples by mutableStateOf(true)

    fun finishGuide() {
        if (setupPending) completeSetup(setupWithSamples)
        guideOpen = false
        if (!settings.guideSeen) updateSettings { it.copy(guideSeen = true) }
    }

    fun hintVisible(id: String) = settings.showHints && id !in settings.dismissedHints
    fun dismissHint(id: String) = updateSettings { it.copy(dismissedHints = (it.dismissedHints + id).distinct()) }

    /** Set when a new empty database should open straight into the table designer. */
    var designerRequested by mutableStateOf(false)

    val active: EditorTab? get() = tabs.getOrNull(activeTab)

    // ================================================================ startup

    fun start() {
        scope.launch {
            withContext(db) {
                Fs.mkdirs(dbDir); Fs.mkdirs(scriptDir); Fs.mkdirs(practiceDir); Fs.mkdirs(modelsDir)
            }
            settings = Fs.readText(settingsPath)?.let { runCatching { json.decodeFromString<Settings>(it) }.getOrNull() } ?: Settings()
            applySettings()
            guideOpen = !settings.guideSeen
            val firstRun = Fs.list(dbDir).none { it.endsWith(".db") }
            refreshLists()
            Fs.readText(historyPath)?.let { runCatching { json.decodeFromString<List<HistoryItem>>(it) }.getOrNull() }?.let { history.addAll(it) }
            loadExercises()
            if (firstRun) {
                // nothing is created until the user picks in the guide (or skips it: samples)
                setupPending = true
                guideOpen = true
                ready = true
                return@launch
            }
            val dbName = settings.lastDatabase?.takeIf { it in databases } ?: databases.firstOrNull() ?: Samples.SAMPLE_DB
            openDatabase(dbName)
            val toOpen = settings.openScripts.filter { it in scripts }.ifEmpty {
                listOf("Bienvenue.sql", "TP Rappel SQL.sql").filter { it in scripts }
            }
            toOpen.forEach { openScript(it, activate = false) }
            activeTab = tabs.indexOfFirst { it.fileName == settings.activeScript }.coerceAtLeast(0)
            ready = true
        }
    }

    private fun completeSetup(withSamples: Boolean) {
        setupPending = false
        scope.launch {
            withContext(db) { if (withSamples) createSamples() else createEmptyStart() }
            refreshLists()
            openDatabase(if (withSamples) Samples.SAMPLE_DB else EMPTY_DB)
            val first = if (withSamples) listOf("Bienvenue.sql", "TP Rappel SQL.sql") else listOf("Script 1.sql")
            first.filter { it in scripts }.forEach { openScript(it, activate = false) }
            activeTab = 0
        }
    }

    /** The course samples: the exercise sheet's database and the three scripts. Existing scripts are kept. */
    private fun createSamples() {
        if (!Fs.exists("$dbDir/${Samples.SAMPLE_DB}.db")) {
            val s = Session(BundledConnection("$dbDir/${Samples.SAMPLE_DB}.db"))
            s.run(Samples.sampleDatabase)
            s.conn.close()
        }
        listOf("Bienvenue.sql" to Samples.welcomeScript(), "TP Rappel SQL.sql" to Samples.revisionSheet, "Exemples PL-SQL.sql" to Samples.plsqlTour)
            .forEach { (name, text) -> if (!Fs.exists("$scriptDir/$name")) Fs.writeText("$scriptDir/$name", text) }
    }

    private fun createEmptyStart() {
        Session(BundledConnection("$dbDir/$EMPTY_DB.db")).conn.close()
        Fs.writeText("$scriptDir/Script 1.sql", "-- Your first script. Create a table here with CREATE TABLE,\n-- or use Schema → New table.\n\n")
    }

    /** Files → Add the course samples: brings back whatever of them is missing, without touching the rest. */
    fun addCourseSamples() {
        scope.launch {
            withContext(db) { createSamples() }
            refreshLists()
            listOf("Bienvenue.sql", "TP Rappel SQL.sql").forEach { if (tabs.none { t -> t.fileName == it }) openScript(it, activate = false) }
            openDatabase(Samples.SAMPLE_DB)
            message = tr("Course samples added: commandes and the revision scripts.")
        }
    }

    /** True when some of the course samples aren't on the phone (started empty, or deleted). */
    val courseSamplesMissing: Boolean
        get() = Samples.SAMPLE_DB !in databases || listOf("Bienvenue.sql", "TP Rappel SQL.sql", "Exemples PL-SQL.sql").any { it !in scripts }

    private fun refreshLists() {
        databases.clear(); databases.addAll(Fs.list(dbDir).filter { it.endsWith(".db") }.map { it.removeSuffix(".db") }.sorted())
        scripts.clear(); scripts.addAll(Fs.list(scriptDir).filter { it.endsWith(".sql") }.sortedBy { it.lowercase() })
    }

    fun updateSettings(change: (Settings) -> Settings) {
        settings = change(settings)
        applySettings()
        saveSettings()
    }

    private fun applySettings() {
        dz.kay.sqlab.ui.I18n.set(when (settings.language) { "fr" -> true; "en" -> false; else -> dz.kay.sqlab.platform.deviceLanguage() == "fr" })
        PlValues.defaultDateFormat = settings.dateFormat
        val st = settings
        scope.launch(db) {
            session?.strict = st.strictOracle
            session?.plsql?.maxSeconds = st.maxSeconds
        }
    }

    private fun saveSettings() {
        val s = settings.copy(openScripts = tabs.map { it.fileName }, activeScript = active?.fileName, lastDatabase = currentDb)
        settings = s
        Fs.writeText(settingsPath, json.encodeToString(s))
    }

    // ================================================================ databases

    fun openDatabase(name: String) {
        scope.launch {
            withContext(db) {
                closeSession()
                val s = Session(BundledConnection("$dbDir/$name.db"))
                s.strict = settings.strictOracle
                s.plsql.maxSeconds = settings.maxSeconds
                session = s
            }
            currentDb = name
            refreshSchema()
            saveSettings()
            tabs.forEach { lint(it) }
        }
    }

    fun createDatabase(name: String, withSample: Boolean) {
        val clean = safeName(name)
        if (clean.isEmpty() || clean in databases) { message = tr("A database called \"{0}\" already exists.", clean); return }
        scope.launch {
            withContext(db) {
                val s = Session(BundledConnection("$dbDir/$clean.db"))
                if (withSample) s.run(Samples.sampleDatabase)
                s.conn.close()
            }
            refreshLists()
            openDatabase(clean)
            message = tr("Database {0} created.", clean)
        }
    }

    /**
     * New database from a file: a .db is copied in as it is, a .sql script is run into an empty
     * database. The message says how many statements of the script failed.
     */
    fun createDatabaseFromFile(name: String, fileName: String, bytes: ByteArray) {
        val clean = safeName(name)
        if (clean.isEmpty() || clean in databases) { message = tr("A database called \"{0}\" already exists.", clean); return }
        val lower = fileName.lowercase()
        scope.launch {
            if (lower.endsWith(".db") || lower.endsWith(".sqlite") || lower.endsWith(".sqlite3")) {
                withContext(db) { Fs.writeBytes("$dbDir/$clean.db", bytes) }
                refreshLists()
                openDatabase(clean)
                message = tr("Database {0} created from {1}.", clean, fileName)
            } else {
                notScript(fileName, bytes)?.let { message = it; return@launch }
                val text = bytes.decodeToString().removePrefix("﻿")
                val (total, failed) = withContext(db) {
                    val s = Session(BundledConnection("$dbDir/$clean.db"))
                    s.strict = settings.strictOracle
                    val units = ScriptSplitter.split(text)
                    val r = s.runUnits(units)
                    s.commit()
                    s.conn.close()
                    units.size to r.errorLines.size
                }
                refreshLists()
                openDatabase(clean)
                message = if (failed == 0) tr("Database {0} created: the {1} statements of {2} ran.", clean, total, fileName)
                else tr("Database {0} created: {1} of {2} statements failed. Open {3} and run it to see the errors.", clean, failed, total, fileName)
            }
        }
    }

    /** The database as an Oracle script (tables, data, views, PL/SQL), opened as a new script. */
    fun openDatabaseScript(name: String) {
        scope.launch {
            val text = withContext(db) {
                if (name == currentDb) session?.let { s -> dz.kay.sqlab.engine.ScriptExport.export(s, name) } ?: ""
                else {
                    val s = Session(BundledConnection("$dbDir/$name.db"))
                    try { dz.kay.sqlab.engine.ScriptExport.export(s, name) } finally { s.conn.close() }
                }
            }
            importFile("$name.sql", text.encodeToByteArray())
        }
    }

    fun deleteDatabase(name: String) {
        scope.launch {
            withContext(db) {
                if (currentDb == name) { closeSession(); session = null }
                Fs.delete("$dbDir/$name.db"); Fs.delete("$dbDir/$name.db-wal"); Fs.delete("$dbDir/$name.db-shm")
            }
            refreshLists()
            message = tr("Database {0} deleted.", name)
            if (currentDb == name) {
                val next = databases.firstOrNull()
                if (next != null) openDatabase(next)
                else {
                    // the editor needs a database to run in: start an empty one, never bring the samples back
                    withContext(db) { Session(BundledConnection("$dbDir/$EMPTY_DB.db")).conn.close() }
                    refreshLists()
                    openDatabase(EMPTY_DB)
                    message = tr("Database {0} deleted. It was the last one, so an empty database \"{1}\" is open.", name, EMPTY_DB)
                }
            }
        }
    }

    fun renameDatabase(old: String, new: String) {
        val clean = safeName(new)
        if (clean.isEmpty() || clean in databases) { message = tr("That name is already used."); return }
        scope.launch {
            val wasCurrent = currentDb == old
            withContext(db) {
                if (wasCurrent) { closeSession(); session = null }
                Fs.rename("$dbDir/$old.db", "$dbDir/$clean.db")
            }
            refreshLists()
            if (wasCurrent) openDatabase(clean)
        }
    }

    fun duplicateDatabase(name: String) {
        var copy = "$name copy"
        var i = 2
        while (copy in databases) copy = "$name copy ${i++}"
        scope.launch {
            withContext(db) { Fs.copy("$dbDir/$name.db", "$dbDir/$copy.db") }
            refreshLists()
            message = tr("Copied to {0}.", copy)
        }
    }

    fun resetSampleDatabase() {
        scope.launch {
            withContext(db) {
                if (currentDb == Samples.SAMPLE_DB) { closeSession(); session = null }
                Fs.delete("$dbDir/${Samples.SAMPLE_DB}.db")
                val s = Session(BundledConnection("$dbDir/${Samples.SAMPLE_DB}.db"))
                s.run(Samples.sampleDatabase)
                s.conn.close()
            }
            refreshLists()
            openDatabase(Samples.SAMPLE_DB)
            message = tr("The sample database was restored.")
        }
    }

    suspend fun databaseBytes(name: String): ByteArray? = withContext(db) { Fs.readBytes("$dbDir/$name.db") }

    fun importFile(fileName: String, bytes: ByteArray) {
        val lower = fileName.lowercase()
        when {
            lower.endsWith(".db") || lower.endsWith(".sqlite") || lower.endsWith(".sqlite3") -> {
                var name = safeName(fileName.substringBeforeLast('.'))
                while (name in databases) name += "_2"
                scope.launch {
                    withContext(db) { Fs.writeBytes("$dbDir/$name.db", bytes) }
                    refreshLists()
                    openDatabase(name)
                    message = tr("Database {0} imported.", name)
                }
            }
            lower.endsWith(".json") -> importExercises(bytes.decodeToString())
            else -> {
                notScript(fileName, bytes)?.let { message = it; return }
                var name = safeName(fileName.substringBeforeLast('.')).ifEmpty { "Imported" } + ".sql"
                var i = 2
                while (name in scripts) name = safeName(fileName.substringBeforeLast('.')) + " $i.sql".also { i++ }
                Fs.writeText("$scriptDir/$name", bytes.decodeToString().removePrefix("﻿"))
                refreshLists()
                openScript(name)
                message = tr("Opened {0}.", name)
            }
        }
    }

    private fun safeName(n: String) = n.trim().replace(Regex("[/\\\\:*?\"<>|]"), "_").take(60)

    // ================================================================ scripts / tabs

    /**
     * Why a file can't be a script, or null. Audio, images or PDFs picked by mistake would fill the
     * editor with garbage, and a very long text freezes it (the whole text is drawn and highlighted).
     */
    private fun notScript(fileName: String, bytes: ByteArray): String? = when {
        bytes.take(8192).any { it == 0.toByte() } ->
            tr("{0} isn't a text file. SQLab opens .sql and .txt scripts, and .db databases.", fileName)
        bytes.size > MAX_SCRIPT_BYTES -> tr("{0} is too large for the editor ({1} KB; the limit is {2} KB).", fileName, bytes.size / 1024, MAX_SCRIPT_BYTES / 1024)
        else -> null
    }

    fun openScript(name: String, activate: Boolean = true) {
        val existing = tabs.indexOfFirst { it.fileName == name }
        if (existing >= 0) { if (activate) activeTab = existing; return }
        val text = Fs.readText("$scriptDir/$name") ?: ""
        // a file imported before this check existed: don't let it freeze the app at every launch
        if (text.length > MAX_SCRIPT_BYTES || text.take(8192).any { it == '\u0000' || it == '\uFFFD' }) {
            message = tr("{0} isn't a script SQLab can open (not text, or too large). Delete it in Files.", name)
            saveSettings()
            return
        }
        val tab = EditorTab(name, text)
        tabs += tab
        if (activate) activeTab = tabs.size - 1
        lint(tab)
        saveSettings()
    }

    fun newScript(initial: String = "") {
        var i = 1
        var name = "Script $i.sql"
        while (name in scripts) { i++; name = "Script $i.sql" }
        Fs.writeText("$scriptDir/$name", initial)
        refreshLists()
        openScript(name)
    }

    fun closeTab(index: Int) {
        val tab = tabs.getOrNull(index) ?: return
        save(tab)
        tabs.removeAt(index)
        if (activeTab >= tabs.size) activeTab = (tabs.size - 1).coerceAtLeast(0)
        saveSettings()
    }

    fun renameScript(old: String, new: String) {
        var n = safeName(new)
        if (!n.endsWith(".sql")) n += ".sql"
        if (n in scripts) { message = tr("A script called {0} already exists.", n); return }
        tabs.firstOrNull { it.fileName == old }?.let { save(it) }
        Fs.rename("$scriptDir/$old", "$scriptDir/$n")
        val idx = tabs.indexOfFirst { it.fileName == old }
        if (idx >= 0) {
            val t = tabs[idx]
            val nt = EditorTab(n, t.value.text).also { it.result = t.result }
            tabs[idx] = nt
        }
        refreshLists()
        saveSettings()
    }

    fun deleteScript(name: String) {
        val idx = tabs.indexOfFirst { it.fileName == name }
        if (idx >= 0) { tabs.removeAt(idx); if (activeTab >= tabs.size) activeTab = (tabs.size - 1).coerceAtLeast(0) }
        Fs.delete("$scriptDir/$name")
        refreshLists()
        saveSettings()
    }

    fun scriptText(name: String): String = tabs.firstOrNull { it.fileName == name }?.value?.text ?: Fs.readText("$scriptDir/$name") ?: ""

    fun save(tab: EditorTab) {
        if (!tab.dirty) return
        Fs.writeText("$scriptDir/${tab.fileName}", tab.value.text)
        tab.dirty = false
    }

    fun saveAll() { tabs.forEach { save(it) }; saveSettings() }

    /** Called on every edit: autosave and live checks, both debounced. */
    fun onEdited(tab: EditorTab) {
        tab.saveJob?.cancel()
        tab.saveJob = scope.launch { delay(1200); save(tab) }
        lint(tab)
    }

    fun insertText(text: String) {
        val tab = active ?: return
        val v = tab.value
        val start = minOf(v.selection.start, v.selection.end)
        val end = maxOf(v.selection.start, v.selection.end)
        val caretMark = text.indexOf('|')
        val clean = text.replace("|", "")
        val newText = v.text.substring(0, start) + clean + v.text.substring(end)
        val caret = start + (if (caretMark >= 0) caretMark else clean.length)
        tab.edit(TextFieldValue(newText, TextRange(caret)))
        onEdited(tab)
    }

    fun goToLine(line: Int) {
        val tab = active ?: return
        val text = tab.value.text
        var offset = 0
        var l = 1
        while (l < line && offset < text.length) { if (text[offset] == '\n') l++; offset++ }
        tab.value = tab.value.copy(selection = TextRange(offset))
    }

    // ================================================================ running

    fun runStatement() = run(wholeScript = false)
    fun runScript() = run(wholeScript = true)

    private fun run(wholeScript: Boolean) {
        val tab = active ?: return
        if (running) return
        val text = tab.value.text
        val sel = tab.value.selection
        tab.runRange = when {
            !sel.collapsed -> minOf(sel.start, sel.end) until maxOf(sel.start, sel.end)
            wholeScript -> 0 until text.length
            else -> ScriptSplitter.unitAt(text, sel.start)?.let { it.startOffset until it.endOffset }
        }
        tab.runWhole = wholeScript && sel.collapsed
        tab.runCount++
        tab.runAt = TimeSource.Monotonic.markNow()
        running = true
        scope.launch {
            val r = withContext(db) {
                val s = session ?: return@withContext null
                val result = when {
                    !sel.collapsed -> s.run(text, minOf(sel.start, sel.end) until maxOf(sel.start, sel.end))
                    wholeScript -> s.run(text)
                    else -> s.runAt(text, sel.start)
                }
                result
            }
            running = false
            uncommitted = withContext(db) { session?.inTransaction == true }
            if (r != null) {
                tab.resultAt = TimeSource.Monotonic.markNow()
                tab.result = r
                tab.selectedGrid = 0
                val ran = if (!sel.collapsed) text.substring(minOf(sel.start, sel.end), maxOf(sel.start, sel.end))
                else if (wholeScript) text else ScriptSplitter.unitAt(text, sel.start)?.text ?: ""
                if (ran.isNotBlank()) addHistory(ran.trim(), !r.hasErrors)
                refreshSchema()
            }
        }
    }

    fun cancelRun() {
        session?.plsql?.cancelRequested = true
    }

    private fun addHistory(sql: String, ok: Boolean) {
        val db = currentDb ?: return
        history.removeAll { it.sql == sql && it.database == db }
        history.add(0, HistoryItem(sql.take(4000), db, ok, 0))
        while (history.size > 150) history.removeAt(history.size - 1)
        Fs.writeText(historyPath, json.encodeToString(history.toList()))
    }

    fun clearHistory() {
        history.clear()
        Fs.writeText(historyPath, "[]")
    }

    fun refreshSchema() {
        scope.launch {
            val snap = withContext(db) {
                val s = session ?: return@withContext SchemaSnapshot()
                try { SchemaSnapshot(s.schema(), s.views(), s.sequences(), s.objects(), s.types.all().values.toList()) } catch (_: Exception) { SchemaSnapshot() }
            }
            schema = snap
        }
    }

    suspend fun tableData(table: String, limit: Int = 300): RowSet = withContext(db) {
        val s = session ?: return@withContext RowSet.EMPTY
        try { s.conn.query("SELECT * FROM ${s.quoteIdent(table)} LIMIT $limit") } catch (_: Exception) { RowSet.EMPTY }
    }

    /** Tables of any database, open or not (Models tab). */
    suspend fun schemaOf(name: String): List<Session.TableInfo> = withContext(db) {
        if (name == currentDb) return@withContext try { session?.schema() } catch (_: Exception) { null } ?: emptyList()
        val path = "$dbDir/$name.db"
        if (!Fs.exists(path)) return@withContext emptyList()
        val s = Session(BundledConnection(path))
        try { s.schema() } catch (_: Exception) { emptyList() } finally { s.conn.close() }
    }

    // ================================================================ MCD designs

    private val designsDir get() = "$modelsDir/designs"

    /** Saved MCD designs, by name. */
    fun designNames(): List<String> = Fs.list(designsDir).filter { it.endsWith(".json") }.map { it.removeSuffix(".json") }.sortedBy { it.lowercase() }

    fun loadDesign(name: String): dz.kay.sqlab.engine.MeriseDesign.Design? =
        Fs.readText("$designsDir/${safeName(name)}.json")?.let { runCatching { json.decodeFromString<dz.kay.sqlab.engine.MeriseDesign.Design>(it) }.getOrNull() }

    fun saveDesign(d: dz.kay.sqlab.engine.MeriseDesign.Design) {
        val n = safeName(d.name).ifEmpty { return }
        Fs.mkdirs(designsDir)
        Fs.writeText("$designsDir/$n.json", json.encodeToString(d))
    }

    fun deleteDesign(name: String) = Fs.delete("$designsDir/${safeName(name)}.json")

    /** A database built from the design's CREATE TABLE statements. */
    fun createDatabaseFromDesign(dbName: String, d: dz.kay.sqlab.engine.MeriseDesign.Design) =
        createDatabaseFromFile(dbName, "${safeName(d.name).ifEmpty { "mcd" }}.sql", dz.kay.sqlab.engine.MeriseDesign.sql(d).encodeToByteArray())

    /** Names the user gave MCD associations, per database (the tables don't store them). */
    fun associationNames(dbName: String): Map<String, String> =
        Fs.readText("$modelsDir/$dbName.json")?.let { runCatching { json.decodeFromString<Map<String, String>>(it) }.getOrNull() } ?: emptyMap()

    fun renameAssociation(dbName: String, id: String, name: String) {
        val names = associationNames(dbName).toMutableMap()
        if (name.isBlank()) names.remove(id) else names[id] = name.trim()
        Fs.writeText("$modelsDir/$dbName.json", json.encodeToString(names.toMap()))
    }

    suspend fun ddlOf(table: String): String = withContext(db) { session?.ddlOf(table) ?: "" }

    suspend fun completion(text: String, cursor: Int) = withContext(db) {
        dz.kay.sqlab.engine.Completion(session).suggest(text, cursor)
    }

    // ================================================================ live checks

    private fun lint(tab: EditorTab) {
        tab.lintJob?.cancel()
        tab.lintJob = scope.launch {
            delay(700)
            val text = tab.value.text
            val problems = withContext(db) {
                val s = session ?: return@withContext emptyList()
                val out = ArrayList<Problem>()
                for (m in ScriptSplitter.missingTerminators(text)) {
                    out += Problem(
                        m.line, false, dz.kay.sqlab.ui.tr("Missing ; at the end of this statement"),
                        dz.kay.sqlab.ui.tr("Without it, this statement runs on into the one on line {0} and both fail together. ▶ on a single statement works without it, but ⏩ scripts and SQL*Plus need it.", m.nextLine),
                    )
                }
                for (u in ScriptSplitter.split(text)) {
                    try {
                        when (u.kind) {
                            UnitKind.SQL -> s.checks.check(Lexer.significant(u.text)).forEach { f ->
                                out += Problem(u.startLine + f.line - 1, f.level == Level.ERROR, f.message, f.error?.hint ?: "")
                            }
                            UnitKind.PLSQL -> {
                                val unit = try { Parser(u.text).parseUnit() } catch (e: dz.kay.sqlab.engine.OraException) {
                                    out += Problem(u.startLine + (e.line ?: 1) - 1, true, e.oraMessage, e.hint); null
                                }
                                val checker = Checker(s, s.plsql)
                                val problem = when (unit) {
                                    is dz.kay.sqlab.plsql.AnonymousUnit -> checker.checkBlock(unit.block)
                                    is dz.kay.sqlab.plsql.CreateSubprogramUnit -> checker.checkSubprogram(unit.sub)
                                    is dz.kay.sqlab.plsql.CreateTriggerUnit -> if (s.columnsOf(unit.header.table) != null) checker.checkTrigger(unit.header, unit.block) else null
                                    null -> null
                                }
                                problem?.let { out += Problem(u.startLine + (it.line ?: 1) - 1, true, it.oraMessage, it.hint) }
                            }
                            UnitKind.COMMAND -> {}
                        }
                    } catch (_: Exception) {}
                }
                out
            }
            tab.problems = problems.sortedBy { it.line }
        }
    }

    // ================================================================ practice

    private fun loadExercises() {
        exerciseSets.clear()
        Fs.list(practiceDir).filter { it.endsWith(".json") }.sorted().forEach { f ->
            Fs.readText("$practiceDir/$f")?.let { runCatching { json.decodeFromString<ExerciseSet>(it) }.getOrNull() }?.let { exerciseSets += it }
        }
    }

    fun saveSet(set: ExerciseSet) {
        val i = exerciseSets.indexOfFirst { it.id == set.id }
        if (i >= 0) exerciseSets[i] = set else exerciseSets += set
        Fs.writeText("$practiceDir/${set.id}.json", json.encodeToString(set))
    }

    fun deleteSet(id: String) {
        exerciseSets.removeAll { it.id == id }
        Fs.delete("$practiceDir/$id.json")
    }

    fun newId(): String {
        val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
        return (1..10).map { chars[kotlin.random.Random.nextInt(chars.length)] }.joinToString("")
    }

    fun exportSet(set: ExerciseSet): ByteArray {
        val clean = set.copy(questions = set.questions.map { it.copy(solved = false, attempts = 0, lastAnswer = "") })
        return json.encodeToString(ExerciseExport(set = clean)).encodeToByteArray()
    }

    private fun importExercises(text: String) {
        val set = runCatching { json.decodeFromString<ExerciseExport>(text).set }.getOrNull()
            ?: runCatching { json.decodeFromString<ExerciseSet>(text) }.getOrNull()
        if (set == null) { message = tr("This file isn't a SQLab exercise set."); return }
        val fresh = set.copy(id = newId())
        saveSet(fresh)
        message = tr("Exercise set \"{0}\" imported.", fresh.title)
    }

    /** Runs the reference and the answer, compares. Only queries are allowed, so the database isn't changed. */
    suspend fun checkAnswer(q: Question, answer: String): ResultCompare.Outcome = withContext(db) {
        val s = session ?: return@withContext ResultCompare.Outcome(false, "No database is open.")
        fun isQuery(sql: String) = Lexer.significant(sql).firstOrNull()?.isWord("SELECT", "WITH") == true
        val ans = answer.trim().trimEnd(';').trim()
        if (!isQuery(ans)) return@withContext ResultCompare.Outcome(false, "Write a SELECT query as your answer.")
        val expected = s.run(q.reference.trim().trimEnd(';'))
        if (expected.hasErrors || expected.grids.isEmpty())
            return@withContext ResultCompare.Outcome(false, "The reference query fails on this database: " +
                expected.log.firstOrNull { it.kind == dz.kay.sqlab.engine.LogKind.ERROR }?.text?.lines()?.lastOrNull())
        val actual = s.run(ans)
        if (actual.hasErrors) {
            val e = actual.log.firstOrNull { it.kind == dz.kay.sqlab.engine.LogKind.ERROR }
            return@withContext ResultCompare.Outcome(false, (e?.text?.lines()?.lastOrNull() ?: "Error") + (e?.hint?.let { "\n$it" } ?: ""))
        }
        val eg = expected.grids.first(); val ag = actual.grids.first()
        ResultCompare.compare(RowSet(eg.columns, eg.rows), RowSet(ag.columns, ag.rows), q.orderMatters)
    }

    suspend fun runQuery(sql: String): RunResult? = withContext(db) { session?.run(sql) }

    /** Runs SQL built by a form (table designer, row editor): kept in History, schema refreshed. */
    suspend fun execute(sql: String): RunResult? {
        val r = withContext(db) {
            val s = session ?: return@withContext null
            // a form commits its own change, but never the user's open transaction
            val wasOpen = s.inTransaction
            val out = s.run(sql)
            if (!wasOpen && !out.hasErrors) s.commit()
            out
        } ?: return null
        uncommitted = withContext(db) { session?.inTransaction == true }
        addHistory(sql.trim(), !r.hasErrors)
        refreshSchema()
        return r
    }

    // ================================================================ explain

    /** The statement under the cursor, explained step by step; or why it can't be. */
    suspend fun explain(text: String, cursor: Int): Pair<String, Result<List<dz.kay.sqlab.engine.QueryExplainer.Step>>> =
        withContext(db) {
            val unit = ScriptSplitter.unitAt(text, cursor)?.text ?: ""
            val s = session ?: return@withContext unit to Result.failure(IllegalStateException("No database is open."))
            unit to runCatching { dz.kay.sqlab.engine.QueryExplainer(s).explain(unit) }
        }

    // ================================================================ debugger

    /**
     * Runs the statement under the cursor (or the selection) while recording each PL/SQL step.
     * It really runs, like Run: the output pane shows its result and its changes stay uncommitted.
     */
    suspend fun debug(text: String, start: Int, end: Int): dz.kay.sqlab.plsql.Debugger.Trace? {
        val tab = active ?: return null
        if (running) return null
        running = true
        val trace = try {
            withContext(db) {
                val s = session ?: return@withContext null
                val units = if (start != end) ScriptSplitter.split(text).filter { it.endOffset >= minOf(start, end) && it.startOffset < maxOf(start, end) }
                else listOfNotNull(ScriptSplitter.unitAt(text, start))
                dz.kay.sqlab.plsql.Debugger(s).run(units)
            }
        } finally {
            running = false
        }
        uncommitted = withContext(db) { session?.inTransaction == true }
        if (trace != null) {
            tab.resultAt = TimeSource.Monotonic.markNow()
            tab.result = trace.result
            tab.selectedGrid = 0
            refreshSchema()
        }
        return trace
    }

    // ================================================================ transactions

    /** INSERT/UPDATE/DELETE not yet committed (Oracle keeps them until COMMIT). */
    var uncommitted by mutableStateOf(false)
        private set

    /** COMMIT or ROLLBACK from the editor's transaction bar; shown in Output like a typed statement. */
    fun endTransaction(commit: Boolean) {
        scope.launch {
            val r = withContext(db) { session?.run(if (commit) "COMMIT" else "ROLLBACK") } ?: return@launch
            uncommitted = withContext(db) { session?.inTransaction == true }
            active?.let { it.result = r }
            message = if (commit) "Changes committed." else "Changes rolled back."
            refreshSchema()
        }
    }

    /** Switching or closing a database commits, like SQL*Plus on exit. */
    private fun closeSession() {
        session?.let { s -> try { s.commit() } catch (_: Exception) {}; s.conn.close() }
        uncommitted = false
    }
}
