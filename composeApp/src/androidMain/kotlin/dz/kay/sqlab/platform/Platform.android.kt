package dz.kay.sqlab.platform

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

@SuppressLint("StaticFieldLeak")
object AndroidPlatform {
    lateinit var context: Context
    fun init(ctx: Context) { context = ctx.applicationContext }
}

actual object Fs {
    actual fun appDir(): String = File(AndroidPlatform.context.filesDir, "sqlab").apply { mkdirs() }.absolutePath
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

actual val platformName: String = "Android"

private fun displayName(ctx: Context, uri: Uri): String {
    ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "file"
}

@Composable
actual fun rememberFileActions(): FileActions {
    val context = LocalContext.current
    val holder = remember { arrayOfNulls<(PickedFile?) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = holder[0] ?: return@rememberLauncherForActivityResult
        holder[0] = null
        if (uri == null) { cb(null); return@rememberLauncherForActivityResult }
        val bytes = try { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } } catch (_: Exception) { null }
        cb(bytes?.let { PickedFile(displayName(context, uri), it) })
    }
    return remember(context) {
        object : FileActions {
            override fun pick(onResult: (PickedFile?) -> Unit) {
                holder[0] = onResult
                launcher.launch(arrayOf("*/*"))
            }

            override fun share(fileName: String, bytes: ByteArray, mimeType: String) {
                val dir = File(context.cacheDir, "share").apply { mkdirs() }
                val file = File(dir, fileName).apply { writeBytes(bytes) }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, fileName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }

            override fun copyText(text: String) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("SQLab", text))
            }
        }
    }
}

@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) =
    androidx.activity.compose.BackHandler(enabled, onBack)

actual fun deviceLanguage(): String = java.util.Locale.getDefault().language

@Composable
actual fun cameraOnRight(): Boolean {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dir = androidx.compose.ui.platform.LocalLayoutDirection.current
    val cutout = androidx.compose.foundation.layout.WindowInsets.displayCutout
    val left = cutout.getLeft(density, dir)
    val right = cutout.getRight(density, dir)
    if (left != right) return right > left
    // no cutout inset: the device's top edge, where the camera is, follows the rotation
    androidx.compose.ui.platform.LocalConfiguration.current
    @Suppress("DEPRECATION")
    val rotation = (LocalContext.current.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation
    return rotation == android.view.Surface.ROTATION_270
}
