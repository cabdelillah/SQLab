package dz.kay.sqlab.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

private val os = System.getProperty("os.name").lowercase()

actual object Fs {
    /** The usual per-user data folder of each OS. */
    actual fun appDir(): String {
        val home = System.getProperty("user.home")
        val dir = when {
            os.contains("mac") -> File(home, "Library/Application Support/SQLab")
            os.contains("win") -> File(System.getenv("APPDATA") ?: "$home/AppData/Roaming", "SQLab")
            else -> File(System.getenv("XDG_DATA_HOME") ?: "$home/.local/share", "sqlab")
        }
        dir.mkdirs()
        return dir.absolutePath
    }
    actual fun exists(path: String) = File(path).exists()
    actual fun mkdirs(path: String) { File(path).mkdirs() }
    actual fun list(dir: String): List<String> = File(dir).list()?.toList() ?: emptyList()
    actual fun readText(path: String): String? = File(path).takeIf { it.exists() }?.readText()
    actual fun writeText(path: String, text: String) { File(path).apply { parentFile?.mkdirs() }.writeText(text) }
    actual fun readBytes(path: String): ByteArray? = File(path).takeIf { it.exists() }?.readBytes()
    actual fun writeBytes(path: String, bytes: ByteArray) { File(path).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
    actual fun delete(path: String) { File(path).deleteRecursively() }
    actual fun rename(from: String, to: String) = File(from).renameTo(File(to))
    actual fun copy(from: String, to: String): Boolean = try { File(from).copyTo(File(to), overwrite = true); true } catch (_: Exception) { false }
}

actual val platformName: String = when {
    os.contains("mac") -> "macOS"
    os.contains("win") -> "Windows"
    else -> "Linux"
}

@Composable
actual fun rememberFileActions(): FileActions = remember {
    object : FileActions {
        // the OS's own file dialogs (Finder, Explorer, GTK)
        override fun pick(onResult: (PickedFile?) -> Unit) {
            val dialog = FileDialog(null as Frame?, "Open a script, database or exercise set", FileDialog.LOAD)
            dialog.isVisible = true
            val name = dialog.file
            val file = name?.let { File(dialog.directory, it) }
            onResult(file?.takeIf { it.isFile }?.let { PickedFile(it.name, it.readBytes()) })
        }

        // a desktop has no share sheet: save the file where the user wants it
        override fun share(fileName: String, bytes: ByteArray, mimeType: String) {
            val dialog = FileDialog(null as Frame?, "Save $fileName", FileDialog.SAVE)
            dialog.file = fileName
            dialog.isVisible = true
            val name = dialog.file ?: return
            File(dialog.directory, name).writeBytes(bytes)
        }

        override fun copyText(text: String) {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
    }
}

/** Desktops have no Back button; Escape could map here later. */
@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}

actual fun deviceLanguage(): String = java.util.Locale.getDefault().language

@androidx.compose.runtime.Composable
actual fun cameraOnRight(): Boolean = false
