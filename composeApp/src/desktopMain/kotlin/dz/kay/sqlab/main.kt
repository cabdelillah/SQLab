package dz.kay.sqlab

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dz.kay.sqlab.ui.App
import java.awt.Taskbar
import javax.imageio.ImageIO

private val isMac = System.getProperty("os.name").lowercase().contains("mac")

/** The same icon as the phone apps; macOS gets its rounded-square version. */
private fun iconResource() = if (isMac) "sqlab-icon-mac.png" else "sqlab-icon.png"

fun main() {
    // Dock / taskbar icon while running (installed apps also get it from the installer)
    runCatching {
        val image = Thread.currentThread().contextClassLoader.getResourceAsStream(iconResource())!!.use { ImageIO.read(it) }
        if (Taskbar.isTaskbarSupported() && Taskbar.getTaskbar().isSupported(Taskbar.Feature.ICON_IMAGE)) Taskbar.getTaskbar().iconImage = image
    }
    application {
        val icon = BitmapPainter(Thread.currentThread().contextClassLoader.getResourceAsStream(iconResource())!!.use { loadImageBitmap(it) })
        Window(
            onCloseRequest = ::exitApplication,
            title = "SQLab",
            icon = icon,
            state = rememberWindowState(width = 1100.dp, height = 800.dp),
        ) {
            window.minimumSize = java.awt.Dimension(420, 560)
            App()
        }
    }
}
