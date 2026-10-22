package dz.kay.sqlab.ui

import dz.kay.sqlab.platform.APP_VERSION
import dz.kay.sqlab.ui.common.IconText
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.platform.platformName

@Composable
fun SettingsScreen(app: AppState) {
    val s = app.settings
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Settings"), style = MaterialTheme.typography.titleLarge)

        Label("Language")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // language names stay in their own language, so anyone can find theirs
            listOf("system" to tr("Automatic"), "en" to "English", "fr" to "Français").forEach { (k, l) ->
                FilterChip(selected = s.language == k, onClick = { app.updateSettings { it.copy(language = k) } }, label = { Text(l) })
            }
        }
        Text(tr("Automatic follows your device's language. Oracle error codes stay in English, as Oracle shows them."),
            fontSize = 12.sp, color = colors.outline)

        Label("Appearance")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("system" to "System", "light" to "Light", "dark" to "Dark").forEach { (k, l) ->
                FilterChip(selected = s.theme == k, onClick = { app.updateSettings { it.copy(theme = k) } }, label = { Text(tr(l)) })
            }
        }
        Text(tr("Editor text size: {0}", s.fontSize), fontSize = 14.sp)
        Slider(value = s.fontSize.toFloat(), onValueChange = { v -> app.updateSettings { it.copy(fontSize = v.toInt()) } }, valueRange = 11f..22f, steps = 10)

        Label("Editor")
        Toggle("Line numbers", null, s.lineNumbers) { v -> app.updateSettings { it.copy(lineNumbers = v) } }
        Toggle("Auto-indent", "New lines keep the indentation, and indent after BEGIN, THEN, LOOP…", s.autoIndent) { v -> app.updateSettings { it.copy(autoIndent = v) } }
        Toggle("Close brackets and quotes", "Typing ( or ' adds the closing one.", s.autoClose) { v -> app.updateSettings { it.copy(autoClose = v) } }

        Label("Oracle")
        Toggle("Strict Oracle mode", "Refuse what real Oracle refuses (\"text\" in double quotes, LIMIT, AS before a table alias, GROUP BY mistakes…). Turn off to only get warnings.",
            s.strictOracle) { v -> app.updateSettings { it.copy(strictOracle = v) } }
        Text(tr("Date format for PL/SQL output"), fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("DD/MM/RR", "DD-MON-RR", "YYYY-MM-DD").forEach { f ->
                FilterChip(selected = s.dateFormat == f, onClick = { app.updateSettings { it.copy(dateFormat = f) } }, label = { Text(f, fontSize = 12.sp) })
            }
        }
        Text(tr("DD/MM/RR is Oracle's default with French settings; DD-MON-RR with English ones."), fontSize = 12.sp, color = colors.outline)
        Text(tr("Stop PL/SQL after {0} seconds", s.maxSeconds), fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Slider(value = s.maxSeconds.toFloat(), onValueChange = { v -> app.updateSettings { it.copy(maxSeconds = v.toInt()) } }, valueRange = 5f..120f)
        Text(tr("Protects you from infinite loops. You can also tap Stop while code runs."), fontSize = 12.sp, color = colors.outline)

        Label("Running")
        Text(tr("Main Run button"), fontSize = 15.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = s.mainRun != "script", onClick = { app.updateSettings { it.copy(mainRun = "statement") } },
                label = { IconText(tr("▶ Run first")) })
            FilterChip(selected = s.mainRun == "script", onClick = { app.updateSettings { it.copy(mainRun = "script") } },
                label = { IconText(tr("⏩ Run all first")) })
        }
        IconText(tr("Both buttons are always there; this picks the big one. ▶ Run runs the statement under the cursor, " +
                "⏩ Run all runs the whole script. Ctrl+Enter is ▶ and Ctrl+Shift+Enter or F5 is ⏩ on a keyboard, like SQL Developer."),
            fontSize = 12.sp, color = colors.outline,
        )

        Label("Tabs")
        Toggle("Show Practice (beta)", "Self-test questions with hidden answers. Still experimental, so it's hidden by default.", s.showPractice) { v ->
            app.updateSettings { it.copy(showPractice = v) }
        }

        Label("Help")
        Toggle("Show hints", "Small tip cards around the app. Close one with ✕ to hide it for good.", s.showHints) { v ->
            app.updateSettings { it.copy(showHints = v) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            OutlinedButton(onClick = { app.guideOpen = true }) { Text(tr("Show the guide again")) }
            if (s.dismissedHints.isNotEmpty()) TextButton(onClick = {
                app.updateSettings { it.copy(dismissedHints = emptyList(), showHints = true) }
                app.message = tr("Hidden hints are back.")
            }) { Text(trCount(s.dismissedHints.size, "Bring back {0} hidden hint", "Bring back {0} hidden hints")) }
        }

        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        Label("About")
        Text("SQLab $APP_VERSION · $platformName", fontWeight = FontWeight.SemiBold)
        Text(tr("Designed by Abdelillah"), fontSize = 13.sp, fontStyle = FontStyle.Italic, color = colors.primary)
        Text(tr("Runs offline on SQLite, with Oracle behavior and error codes emulated. PL/SQL runs in a simulator that covers " +
                "blocks, variables, %TYPE and %ROWTYPE, IF, CASE, loops, cursors, exceptions, procedures, functions and triggers. " +
                "It is not real Oracle: before an exam, check important code on a real Oracle database too."),
            fontSize = 13.sp, color = colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun Label(t: String) {
    Text(tr(t).uppercase(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 14.dp, bottom = 2.dp))
}

@Composable
private fun Toggle(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(tr(title), fontSize = 15.sp)
            if (subtitle != null) Text(tr(subtitle), fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
        }
        Switch(checked, onChange)
    }
}
