package dz.kay.sqlab.ui

import dz.kay.sqlab.ui.models.ModelsScreen
import dz.kay.sqlab.ui.ide.IdeShell
import dz.kay.sqlab.ui.ide.IdeView
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Badge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import dz.kay.sqlab.ui.common.rememberImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import dz.kay.sqlab.platform.cameraOnRight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dz.kay.sqlab.app.AppState
import dz.kay.sqlab.platform.BackHandler
import dz.kay.sqlab.platform.rememberFileActions
import dz.kay.sqlab.ui.editor.EditorScreen
import dz.kay.sqlab.ui.files.FilesScreen
import dz.kay.sqlab.ui.practice.PracticeScreen
import dz.kay.sqlab.ui.schema.SchemaScreen

private enum class Screen(val label: String) { EDITOR("Editor"), SCHEMA("Schema"), MODELS("Models"), FILES("Files"), PRACTICE("Practice") }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun App() {
    val scope = rememberCoroutineScope()
    val app = remember { AppState(scope).also { it.start() } }
    SqlabTheme(app.settings.theme) {
        val files = rememberFileActions()
        var screen by remember { mutableStateOf(Screen.EDITOR) }
        var settingsOpen by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val imeVisible = rememberImeVisible()

        // Back: close settings, then return to the editor, then leave the app
        BackHandler(enabled = settingsOpen || screen != Screen.EDITOR) {
            if (settingsOpen) settingsOpen = false else { screen = Screen.EDITOR }
        }

        // turning Practice off while on it goes back to the editor
        LaunchedEffect(app.settings.showPractice) { if (!app.settings.showPractice && screen == Screen.PRACTICE) screen = Screen.EDITOR }

        LaunchedEffect(app.message) {
            val m = app.message ?: return@LaunchedEffect
            snackbar.showSnackbar(m)
            app.message = null
        }

        Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
        // wide windows (desktop, tablets): IDE layout; phones keep the bottom bar
        if (maxWidth >= 900.dp) {
            val view = when {
                settingsOpen -> IdeView.SETTINGS
                else -> when (screen) {
                    Screen.EDITOR -> IdeView.EDITOR; Screen.SCHEMA -> IdeView.SCHEMA; Screen.MODELS -> IdeView.MODELS
                    Screen.FILES -> IdeView.FILES; Screen.PRACTICE -> IdeView.PRACTICE
                }
            }
            Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                    IdeShell(app, view, onView = { v ->
                        if (v == IdeView.SETTINGS) settingsOpen = true
                        else {
                            settingsOpen = false
                            screen = when (v) {
                                IdeView.SCHEMA -> Screen.SCHEMA; IdeView.MODELS -> Screen.MODELS; IdeView.FILES -> Screen.FILES
                                IdeView.PRACTICE -> Screen.PRACTICE; else -> Screen.EDITOR
                            }
                            if (screen != Screen.EDITOR) app.saveAll()
                        }
                    }) { v ->
                        if (!app.ready) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        else AnimatedContent(v, transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(100))) }, label = "ide") { s ->
                            when (s) {
                                IdeView.SETTINGS -> SettingsScreen(app)
                                IdeView.EDITOR -> EditorScreen(app, files)
                                IdeView.SCHEMA -> SchemaScreen(app) { screen = Screen.EDITOR }
                                IdeView.FILES -> FilesScreen(app, files, goToSchema = { screen = Screen.SCHEMA }) { screen = Screen.EDITOR }
                                IdeView.MODELS -> ModelsScreen(app, files) { screen = Screen.EDITOR }
                                IdeView.PRACTICE -> PracticeScreen(app, files)
                            }
                        }
                    }
                }
            }
        } else {
        // a phone turned sideways: the bottom bar would eat the little height there is, so a side rail
        val landscape = maxWidth > maxHeight && maxHeight < 600.dp
        val showNav = !imeVisible && !settingsOpen
        // Practice is beta: only in the bar when turned on in Settings
        val navScreens = Screen.entries.filter { it != Screen.PRACTICE || app.settings.showPractice }
        fun go(s: Screen) { settingsOpen = false; screen = s; if (s != Screen.EDITOR) app.saveAll() }
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            // in landscape the rail and the content each take the cutout on their own side (below)
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
            bottomBar = {
                if (showNav && !landscape) {
                    NavigationBar {
                        navScreens.forEach { s ->
                            NavigationBarItem(
                                selected = screen == s,
                                onClick = { go(s) },
                                icon = { NavIcon(s) },
                                label = { Text(tr(s.label)) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            // the rail sits away from the camera, at the hand's end of the phone
            val railRight = landscape && !cameraOnRight()
            val rail: @Composable () -> Unit = {
                if (showNav && landscape) {
                    NavigationRail(windowInsets = WindowInsets.displayCutout.only(if (railRight) WindowInsetsSides.Right else WindowInsetsSides.Left)) {
                        Spacer(Modifier.weight(1f))
                        navScreens.forEach { s ->
                            NavigationRailItem(selected = screen == s, onClick = { go(s) }, icon = { NavIcon(s) }, label = { Text(tr(s.label)) })
                        }
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
            // the content keeps clear of the cutout on the sides the rail doesn't cover
            val contentSides = when {
                !landscape -> null
                !(showNav) -> WindowInsetsSides.Horizontal
                railRight -> WindowInsetsSides.Left
                else -> WindowInsetsSides.Right
            }
            Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            if (!railRight) rail()
            Column(Modifier.weight(1f).fillMaxHeight().let { m -> contentSides?.let { m.windowInsetsPadding(WindowInsets.displayCutout.only(it)) } ?: m }) {
                TopBar(app, settingsOpen, onSettings = { settingsOpen = !settingsOpen })
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (!app.ready) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    } else {
                        // settings is a page on top; tabs slide toward the one you picked
                        // replaying the guide from Settings returns to Settings afterwards
                        val target: Screen? = if (settingsOpen) null else screen
                        AnimatedContent(
                            targetState = target,
                            transitionSpec = {
                                val from = initialState?.ordinal ?: Screen.entries.size
                                val to = targetState?.ordinal ?: Screen.entries.size
                                val dir = if (to > from) 1 else -1
                                (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { dir * it / 6 } + fadeIn(tween(220, 40)))
                                    .togetherWith(slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -dir * it / 8 } + fadeOut(tween(140)))
                            },
                            label = "screen",
                        ) { s ->
                            when (s) {
                                null -> SettingsScreen(app)
                                Screen.EDITOR -> EditorScreen(app, files)
                                Screen.SCHEMA -> SchemaScreen(app) { screen = Screen.EDITOR }
                                Screen.FILES -> FilesScreen(app, files, goToSchema = { screen = Screen.SCHEMA }) { screen = Screen.EDITOR }
                                Screen.MODELS -> ModelsScreen(app, files) { screen = Screen.EDITOR }
                                Screen.PRACTICE -> PracticeScreen(app, files)
                            }
                        }
                    }
                }
            }
            if (railRight) rail()
            }
        }
        }
        }
        // the guide sits over everything, bottom bar included
        AnimatedVisibility(app.ready && app.guideOpen, enter = fadeIn(tween(250)), exit = fadeOut(tween(250))) {
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { Onboarding(app) }
        }
        }
    }
}

/** A tab's icon; Practice is experimental for now, and a small Beta badge says so. */
@Composable
private fun NavIcon(s: Screen) {
    BadgedBox(badge = { if (s == Screen.PRACTICE) Badge(containerColor = MaterialTheme.colorScheme.tertiary) { Text(tr("Beta"), fontSize = 9.sp, maxLines = 1, softWrap = false) } }) {
        Icon(when (s) {
            Screen.EDITOR -> Icons.Filled.Code
            Screen.SCHEMA -> Icons.Filled.TableChart
            Screen.FILES -> Icons.Filled.Folder
            Screen.MODELS -> Icons.Filled.AccountTree
            Screen.PRACTICE -> Icons.Filled.School
        }, null)
    }
}

/** Slim top bar: app name, the open database (tap to switch), settings. */
@Composable
private fun TopBar(app: AppState, settingsOpen: Boolean, onSettings: () -> Unit) {
    var dbMenu by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surface) {
        Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (settingsOpen) {
                IconButton(onClick = onSettings) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            } else {
                Text(tr("SQLab"), fontWeight = FontWeight.Bold, fontSize = 18.sp, color = colors.primary, modifier = Modifier.padding(start = 8.dp))
            }
            Spacer(Modifier.width(12.dp))
            Box {
                Row(
                    Modifier.clip(RoundedCornerShape(16.dp)).clickable { dbMenu = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Storage, null, Modifier.size(16.dp), tint = colors.secondary)
                    Spacer(Modifier.width(6.dp))
                    Text(app.currentDb ?: "…", fontSize = 14.sp, maxLines = 1)
                    Icon(Icons.Filled.ArrowDropDown, "Switch database")
                }
                DropdownMenu(dbMenu, { dbMenu = false }) {
                    app.databases.forEach { d ->
                        DropdownMenuItem(text = { Text(d, fontWeight = if (d == app.currentDb) FontWeight.SemiBold else FontWeight.Normal) },
                            onClick = { dbMenu = false; app.openDatabase(d) })
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (!settingsOpen) IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
        }
    }
}
