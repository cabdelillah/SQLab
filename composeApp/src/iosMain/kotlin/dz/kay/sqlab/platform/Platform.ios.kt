@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package dz.kay.sqlab.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.dataWithContentsOfURL
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIPasteboard
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTTypeItem
import platform.darwin.NSObject
import platform.posix.memcpy

private fun NSData.toByteArray(): ByteArray {
    val size = length.toInt()
    val out = ByteArray(size)
    if (size > 0) out.usePinned { memcpy(it.addressOf(0), bytes, length) }
    return out
}

private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

actual object Fs {
    private val fm get() = NSFileManager.defaultManager

    actual fun appDir(): String {
        val docs = NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).first() as String
        val dir = "$docs/SQLab"
        mkdirs(dir)
        return dir
    }

    actual fun exists(path: String) = fm.fileExistsAtPath(path)
    actual fun mkdirs(path: String) { fm.createDirectoryAtPath(path, true, null, null) }

    @Suppress("UNCHECKED_CAST")
    actual fun list(dir: String): List<String> = (fm.contentsOfDirectoryAtPath(dir, null) as? List<String>) ?: emptyList()

    actual fun readText(path: String): String? = readBytes(path)?.decodeToString()

    actual fun writeText(path: String, text: String) = writeBytes(path, text.encodeToByteArray())

    actual fun readBytes(path: String): ByteArray? = NSData.dataWithContentsOfFile(path)?.toByteArray()

    actual fun writeBytes(path: String, bytes: ByteArray) {
        mkdirs(path.substringBeforeLast('/'))
        bytes.toNSData().writeToFile(path, true)
    }

    actual fun delete(path: String) { fm.removeItemAtPath(path, null) }

    actual fun rename(from: String, to: String): Boolean = fm.moveItemAtPath(from, to, null)

    actual fun copy(from: String, to: String): Boolean {
        if (exists(to)) delete(to)
        return fm.copyItemAtPath(from, to, null)
    }
}

actual val platformName: String = "iOS"

private fun topController(): UIViewController? {
    var vc = UIApplication.sharedApplication.keyWindow?.rootViewController
    while (vc?.presentedViewController != null) vc = vc.presentedViewController
    return vc
}

private class PickerDelegate(val onResult: (PickedFile?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
        val data = url?.let { NSData.dataWithContentsOfURL(it) }
        onResult(if (url != null && data != null) PickedFile(url.lastPathComponent ?: "file", data.toByteArray()) else null)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = onResult(null)
}

@Composable
actual fun rememberFileActions(): FileActions = remember {
    object : FileActions {
        private var delegate: PickerDelegate? = null

        override fun pick(onResult: (PickedFile?) -> Unit) {
            val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeItem), asCopy = true)
            val d = PickerDelegate { f -> delegate = null; onResult(f) }
            delegate = d // keep a strong reference while the picker is open
            picker.delegate = d
            topController()?.presentViewController(picker, animated = true, completion = null)
        }

        override fun share(fileName: String, bytes: ByteArray, mimeType: String) {
            val path = NSTemporaryDirectory() + fileName
            Fs.writeBytes(path, bytes)
            val url = NSURL.fileURLWithPath(path)
            val sheet = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
            val top = topController() ?: return
            sheet.popoverPresentationController?.sourceView = top.view
            top.presentViewController(sheet, animated = true, completion = null)
        }

        override fun copyText(text: String) {
            UIPasteboard.generalPasteboard.string = text
        }
    }
}

/** iPhones have no Back button; screens use their own close buttons. */
@Composable
actual fun BackHandler(enabled: Boolean, onBack: () -> Unit) {}

actual fun deviceLanguage(): String =
    (NSLocale.preferredLanguages.firstOrNull() as? String)?.substringBefore('-') ?: "en"

private fun islandOnRight(): Boolean {
    val scene = UIApplication.sharedApplication.connectedScenes.firstOrNull() as? platform.UIKit.UIWindowScene
    // interface landscape-left has the device's top, and the Dynamic Island, on the right
    return scene?.interfaceOrientation == platform.UIKit.UIInterfaceOrientationLandscapeLeft
}

@Composable
actual fun cameraOnRight(): Boolean {
    var onRight by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(islandOnRight()) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // a quarter turn changes the window size (and an orientation set by code sends no device notification)
    val size = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    androidx.compose.runtime.LaunchedEffect(size) { onRight = islandOnRight() }
    // a half turn keeps the window size, so nothing else would recompose: listen for the rotation
    androidx.compose.runtime.DisposableEffect(Unit) {
        val center = platform.Foundation.NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(platform.UIKit.UIDeviceOrientationDidChangeNotification, null,
            platform.Foundation.NSOperationQueue.mainQueue) { _ ->
            // the interface turns a moment after the device
            scope.launch { kotlinx.coroutines.delay(400); onRight = islandOnRight() }
        }
        onDispose { center.removeObserver(observer) }
    }
    return onRight
}
