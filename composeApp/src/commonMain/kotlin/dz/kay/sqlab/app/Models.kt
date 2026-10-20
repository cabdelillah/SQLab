package dz.kay.sqlab.app

import kotlinx.serialization.Serializable

@Serializable
data class Settings(
    val theme: String = "system",          // system / light / dark
    val fontSize: Int = 14,
    val strictOracle: Boolean = true,
    val lineNumbers: Boolean = true,
    val autoIndent: Boolean = true,
    val autoClose: Boolean = true,
    val dateFormat: String = "DD/MM/RR",
    val maxSeconds: Int = 20,
    val lastDatabase: String? = null,
    val openScripts: List<String> = emptyList(),
    val activeScript: String? = null,
    /** The first-launch guide was finished or skipped. */
    val guideSeen: Boolean = false,
    /** Small tip cards around the app. */
    val showHints: Boolean = true,
    /** Practice is beta and hidden from the bottom bar unless turned on. */
    val showPractice: Boolean = false,
    /** "system" (follow the device), "en" or "fr". */
    val language: String = "system",
    /** Which run is the big button: "statement" (▶ first, the default) or "script" (⏩ first). */
    val mainRun: String = "statement",
    val dismissedHints: List<String> = emptyList(),
)

@Serializable
data class HistoryItem(val sql: String, val database: String, val ok: Boolean, val at: Long)

/** A self-test question: a statement and a hidden reference query. */
@Serializable
data class Question(
    val id: String,
    val text: String,
    val reference: String,
    val orderMatters: Boolean = false,
    val solved: Boolean = false,
    val attempts: Int = 0,
    val lastAnswer: String = "",
)

@Serializable
data class ExerciseSet(
    val id: String,
    val title: String,
    val database: String = Samples.SAMPLE_DB,
    val questions: List<Question> = emptyList(),
)

/** File format used to share a set with classmates (answers stay hidden in the app). */
@Serializable
data class ExerciseExport(val format: String = "sqlab-exercises", val version: Int = 1, val set: ExerciseSet)
