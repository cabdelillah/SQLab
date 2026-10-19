package dz.kay.sqlab

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dz.kay.sqlab.ui.App

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "SQLab",
        state = rememberWindowState(width = 1100.dp, height = 800.dp),
    ) {
        window.minimumSize = java.awt.Dimension(420, 560)
        App()
    }
}
