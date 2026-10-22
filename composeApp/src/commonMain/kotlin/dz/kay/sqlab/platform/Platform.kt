package dz.kay.sqlab.platform

import androidx.compose.runtime.Composable

/** Simple file access in the app's private folder. */
expect object Fs {
    /** Folder where SQLab keeps its databases, scripts and settings. */
    fun appDir(): String
    fun exists(path: String): Boolean
    fun mkdirs(path: String)
    fun list(dir: String): List<String>
    fun readText(path: String): String?
    fun writeText(path: String, text: String)
    fun readBytes(path: String): ByteArray?
    fun writeBytes(path: String, bytes: ByteArray)
    fun delete(path: String)
    fun rename(from: String, to: String): Boolean
    fun copy(from: String, to: String): Boolean
}

/** A file the user picked from the phone. */
class PickedFile(val name: String, val bytes: ByteArray) {
    val text: String get() = bytes.decodeToString().removePrefix("﻿")
}

/** Opening files from the phone and sharing files out of the app. */
interface FileActions {
    /** Shows the system file picker. [onResult] gets null when the user cancels. */
    fun pick(onResult: (PickedFile?) -> Unit)

    /** Opens the share sheet (save to Files, WhatsApp, Telegram, Drive…). */
    fun share(fileName: String, bytes: ByteArray, mimeType: String)

    /** Copies text to the clipboard. */
    fun copyText(text: String)
}

@Composable
expect fun rememberFileActions(): FileActions

expect val platformName: String

/** Runs [onBack] instead of the system Back action while [enabled]. Inner handlers win. */
@Composable
expect fun BackHandler(enabled: Boolean = true, onBack: () -> Unit)

/** Two-letter language code of the device, like "fr" or "en". */
expect fun deviceLanguage(): String

/** Phone on its side: is the camera (cutout, Dynamic Island) on the right? The tab rail goes on the other side. */
@androidx.compose.runtime.Composable
expect fun cameraOnRight(): Boolean

/** Shown in Settings and the desktop status bar; keep it in step with versionName in build.gradle.kts. */
const val APP_VERSION = "1.2"
