package dz.kay.sqlab.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dz.kay.sqlab.engine.Lang

/**
 * Interface language. Texts are written in English in the code; [tr] returns the French
 * version from [French] when French is on, and fills {0}, {1}… placeholders.
 * Reading [I18n.french] inside a composable makes it recompose when the language changes.
 */
object I18n {
    var french by mutableStateOf(false)
        private set

    fun set(fr: Boolean) {
        french = fr
        Lang.french = fr
    }
}

fun tr(en: String, vararg args: Any?): String {
    val text = if (I18n.french) French.texts[en] ?: en else en
    if (args.isEmpty()) return text
    var out = text
    args.forEachIndexed { i, a -> out = out.replace("{$i}", a.toString()) }
    return out
}

/** "1 row" / "3 rows", "1 ligne" / "3 lignes". */
fun trCount(n: Int, singular: String, plural: String) = tr(if (n == 1) singular else plural, n)
