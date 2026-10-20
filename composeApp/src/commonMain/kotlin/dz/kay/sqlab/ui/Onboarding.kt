package dz.kay.sqlab.ui

import androidx.compose.material.icons.filled.AccountTree
import dz.kay.sqlab.ui.common.IconText
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.ReportProblem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.platform.BackHandler
import kotlin.math.absoluteValue
import kotlinx.coroutines.launch

private class GuidePage(val title: String, val body: String, val art: @Composable () -> Unit)

/** First-launch guide. Swipe or tap Next; Skip or Back closes it. Replay it from Settings. */
@Composable
fun Onboarding(app: AppState) {
    // the samples question only belongs to a real first launch, not to a replay from Settings
    val firstLaunch = remember { app.setupPending }
    val pages = remember {
        listOfNotNull(
            GuidePage(
                "Oracle SQL in your pocket",
                "SQLab runs Oracle SQL and PL/SQL offline, with Oracle's error codes and a plain explanation for each. " +
                    "Swipe to see how it works.",
            ) { BigIcon(Icons.Filled.Storage) },
            GuidePage(
                "Two ways to run",
                "▶ Run runs only the statement under the cursor: put the cursor anywhere in it. " +
                    "⏩ Run all runs the whole script from top to bottom, with one result per query. " +
                    "End each statement with ; so they don't run together. Try the buttons above.",
            ) { RunArt() },
            GuidePage(
                "Read what came back",
                "Results shows the rows. Output shows messages, errors with their ORA code and a plain explanation, " +
                    "and DBMS_OUTPUT. Problems checks your code as you type. Drag the bar to resize the panel.",
            ) { PanelArt() },
            GuidePage(
                "Build your own",
                "Schema → New table designs a table with a form and shows the CREATE TABLE it writes. Add row fills it. " +
                    "Files → + Database starts a new database; Open imports .sql scripts and .db files.",
            ) { TableArt() },
            GuidePage(
                "See it as MCD or MLD",
                "Models turns any database into its Merise models: the MCD with entities, associations and cardinalities, " +
                    "or the MLD with keys underlined and foreign keys marked #. Design goes the other way: draw an MCD " +
                    "and SQLab writes the MLD and the CREATE TABLE.",
            ) { BigIcon(Icons.Filled.AccountTree) },
            GuidePage(
                "PL/SQL, step by step",
                "Write blocks, procedures, functions and triggers; DBMS_OUTPUT appears in Output. To see how a block runs, " +
                    "put the cursor in it and choose ⋮ → Debug PL/SQL: go line by line and watch each variable change. " +
                    "Tips appear around the app; turn them off, replay this guide, or turn on Practice (beta) in Settings.",
            ) { DebugArt() },
            if (firstLaunch) GuidePage(
                "Load the course samples?",
                "The samples are the exercise database commandes (client, article, commande, ligne_cmd) with test data, " +
                    "the revision sheet's 41 questions, and PL/SQL examples. You can add them later from Files.",
            ) { SamplesChoice(app) } else null,
        )
    }
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val last = pager.currentPage == pages.lastIndex

    BackHandler { if (pager.currentPage > 0) scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } else app.finishGuide() }

    Surface(Modifier.fillMaxSize(), color = colors.surface) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("SQLab"), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = colors.primary, modifier = Modifier.padding(start = 12.dp).weight(1f))
                // on a first launch Skip goes to the samples question instead of answering it silently
                if (!last) TextButton(onClick = {
                    if (firstLaunch) scope.launch { pager.animateScrollToPage(pages.lastIndex) } else app.finishGuide()
                }) { Text(tr("Skip")) }
            }
            HorizontalPager(pager, Modifier.weight(1f)) { i ->
                val p = pages[i]
                // the picture drifts slower than the text: a light parallax
                val offset = (pager.currentPage - i) + pager.currentPageOffsetFraction
                // clipped so a drifting picture never overlaps the neighbouring page mid-swipe
                Column(
                    Modifier.fillMaxSize().clipToBounds().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(24.dp))
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 200.dp).graphicsLayer {
                            translationX = offset * size.width * 0.35f
                            alpha = 1f - offset.absoluteValue.coerceAtMost(1f) * 0.6f
                        },
                        contentAlignment = Alignment.Center,
                    ) { p.art() }
                    Spacer(Modifier.height(28.dp))
                    Text(tr(p.title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    IconText(tr(p.body), fontSize = 15.sp, lineHeight = 22.sp, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                    // a quiet signature on the welcome page
                    if (i == 0) Text(tr("Designed by Abdelillah"), fontSize = 12.sp, fontStyle = FontStyle.Italic, color = colors.outline,
                        modifier = Modifier.padding(top = 20.dp))
                    Spacer(Modifier.height(24.dp))
                }
            }
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    pages.indices.forEach { i ->
                        val w by animateDpAsState(if (i == pager.currentPage) 22.dp else 8.dp, tween(220), label = "dot")
                        val c by animateColorAsState(if (i == pager.currentPage) colors.primary else colors.outlineVariant, tween(220), label = "dotColor")
                        Box(Modifier.height(8.dp).width(w).clip(CircleShape).background(c))
                    }
                }
                FilledTonalButton(onClick = {
                    if (last) app.finishGuide() else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                }) { Text(tr(if (last) "Start" else "Next")) }
            }
        }
    }
}

@Composable
private fun BigIcon(icon: ImageVector) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(140.dp).clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(64.dp), tint = colors.onPrimaryContainer)
    }
}

/** A mini editor: tapping ▶ or ⏩ highlights what each one would run. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunArt() {
    val colors = MaterialTheme.colorScheme
    var all by remember { mutableStateOf(false) }
    val lines = listOf("SELECT nom FROM client;", "", "SELECT * FROM article", "WHERE prix > 100;")
    MockCard {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MockButton(Icons.Filled.PlayArrow, "Run", filled = true) { all = false }
            MockButton(Icons.Filled.FastForward, "Run all", filled = false) { all = true }
        }
        Spacer(Modifier.height(10.dp))
        lines.forEachIndexed { i, l ->
            val on = all && l.isNotEmpty() || (!all && i >= 2)
            val bg by animateColorAsState(if (on) colors.primary.copy(alpha = 0.16f) else colors.surface.copy(alpha = 0f), tween(250), label = "line")
            Row(Modifier.fillMaxWidth().background(bg).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", fontFamily = Mono, fontSize = 11.sp, color = colors.outline, modifier = Modifier.width(18.dp))
                Text(l, fontFamily = Mono, fontSize = 12.sp, maxLines = 1)
                if (i == 3 && !all) Box(Modifier.padding(start = 1.dp).width(2.dp).height(14.dp).background(colors.primary))
            }
        }
        Spacer(Modifier.height(8.dp))
        IconText(tr(if (all) "⏩ runs both queries: 2 results" else "▶ runs the query the cursor is in"), fontSize = 12.sp, color = colors.primary)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelArt() {
    val colors = MaterialTheme.colorScheme
    MockCard {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MockPill(Icons.Filled.TableChart, "Results", true)
            MockPill(Icons.Filled.Terminal, "Output", false)
            MockPill(Icons.Filled.ReportProblem, "Problems", false)
        }
        Spacer(Modifier.height(8.dp))
        Text(tr("3 rows  ·  <1 ms"), fontSize = 11.sp, color = colors.outline)
        listOf("#  NOM        VILLE", "1  Benali     Alger", "2  Haddad     Oran", "3  Kaci       (null)").forEachIndexed { i, r ->
            Text(r, fontFamily = Mono, fontSize = 12.sp, fontWeight = if (i == 0) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier.fillMaxWidth().background(if (i == 0) colors.surfaceContainerHigh else if (i % 2 == 0) colors.surfaceContainerLow else colors.surface)
                    .padding(horizontal = 6.dp, vertical = 3.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TableArt() {
    val colors = MaterialTheme.colorScheme
    MockCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.TableChart, null, Modifier.size(16.dp), tint = colors.primary)
            Spacer(Modifier.width(6.dp))
            Text(tr("ETUDIANT"), fontFamily = Mono, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        Spacer(Modifier.height(6.dp))
        listOf(Triple(Icons.Filled.Key, "matricule", "NUMBER(6)"), Triple(null, "nom", "VARCHAR2(30)"), Triple(Icons.Filled.Link, "num_dep", "→ DEPARTEMENT"))
            .forEach { (icon, name, type) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(20.dp)) { icon?.let { Icon(it, null, Modifier.size(14.dp), tint = colors.secondary) } }
                    Text(name, fontFamily = Mono, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text(type, fontFamily = Mono, fontSize = 11.sp, color = colors.onSurfaceVariant)
                }
            }
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MockButton(null, "+ New table", filled = true) {}
            MockButton(null, "+ Add row", filled = false) {}
        }
    }
}

/** A tiny debugger: the line about to run, and the variable the previous step changed. */
@Composable
private fun DebugArt() {
    val colors = MaterialTheme.colorScheme
    MockCard {
        listOf("FOR i IN 1..3 LOOP", "  v := v + i;", "END LOOP;").forEachIndexed { i, l ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)).background(if (i == 1) colors.secondaryContainer else colors.surfaceContainerLow)
                .padding(horizontal = 6.dp, vertical = 3.dp)) {
                Text(if (i == 1) "▶" else " ", Modifier.width(14.dp), fontSize = 11.sp, color = colors.primary)
                Text(l, fontFamily = Mono, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(8.dp))
        listOf(Triple("v", "3", true), Triple("i", "3", true)).forEach { (n, v, changed) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(4.dp))
                .background(if (changed) colors.tertiaryContainer else colors.surfaceContainerLow).padding(horizontal = 6.dp, vertical = 3.dp)) {
                Text(n, Modifier.weight(1f), fontFamily = Mono, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(v, fontFamily = Mono, fontSize = 12.sp, color = colors.onTertiaryContainer)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("◀   4 / 5   ▶", fontFamily = Mono, fontSize = 12.sp, color = colors.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun MockCard(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surfaceContainerLow)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.5f), RoundedCornerShape(16.dp)).padding(14.dp),
    ) { content() }
}

@Composable
private fun MockButton(icon: ImageVector?, label: String, filled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (filled) colors.secondaryContainer else colors.surface)
            .border(1.dp, if (filled) colors.secondaryContainer else colors.outline, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { Icon(it, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)) }
        Text(tr(label), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MockPill(icon: ImageVector, label: String, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(if (selected) colors.secondaryContainer else colors.surface)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(13.dp))
        Spacer(Modifier.width(3.dp))
        Text(tr(label), fontSize = 11.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun SamplesChoice(app: AppState) {
    Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ChoiceCard(
            selected = app.setupWithSamples, title = "Course samples", badge = "Recommended",
            text = "Start with commandes and the revision scripts open.",
        ) { app.setupWithSamples = true }
        ChoiceCard(
            selected = !app.setupWithSamples, title = "Start empty", badge = null,
            text = "An empty database, mydb, and a blank script.",
        ) { app.setupWithSamples = false }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceCard(selected: Boolean, title: String, badge: String?, text: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val border by animateColorAsState(if (selected) colors.primary else colors.outlineVariant, tween(200), label = "choiceBorder")
    val bg by animateColorAsState(if (selected) colors.primary.copy(alpha = 0.08f) else colors.surfaceContainerLow, tween(200), label = "choiceBg")
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(bg)
            .border(if (selected) 2.dp else 1.dp, border, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            // the badge moves under the title when large fonts leave no room, instead of breaking the word
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr(title), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.align(Alignment.CenterVertically))
                badge?.let {
                    Text(tr(it), fontSize = 11.sp, color = colors.onPrimary, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                        modifier = Modifier.align(Alignment.CenterVertically).clip(RoundedCornerShape(50)).background(colors.primary)
                            .padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
            Text(tr(text), fontSize = 13.sp, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
