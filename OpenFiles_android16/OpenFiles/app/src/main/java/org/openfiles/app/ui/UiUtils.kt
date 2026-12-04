package org.openfiles.app.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.FileProvider
import org.openfiles.app.data.FileNode
import org.openfiles.app.data.Source
import java.io.File
import java.text.DateFormat
import java.util.Date

const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

/** Callbacks that need an Activity context; created once in [OpenFilesRoot]. */
class Actions(
    val requestAllFiles: () -> Unit,
    val requestMedia: () -> Unit,
    /** Opens the system folder picker, optionally starting at a path like "Android/media". */
    val pickFolder: (String?) -> Unit,
    /** Launches the system Files app at a path like "Android/data/some.package". */
    val openSystemFiles: (String) -> Unit,
    val openFile: (FileNode) -> Unit,
)

/** Documented EXTRA_INITIAL_URI hint for ACTION_OPEN_DOCUMENT_TREE. It is only a hint. */
fun initialPickerUri(relativePath: String): Uri =
    DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:$relativePath")

fun requestAllFilesAccess(context: Context) {
    val perApp = Intent(
        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.fromParts("package", context.packageName, null),
    )
    try {
        context.startActivity(perApp)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
    }
}

/** Returns an error message, or null on success. */
fun openNode(context: Context, node: FileNode): String? {
    val uri: Uri = try {
        when (node.source) {
            Source.RAW -> FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", File(node.path!!))
            else -> node.uri!!
        }
    } catch (e: IllegalArgumentException) {
        return "This path cannot be shared with other apps: ${e.message}"
    }
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, node.mimeType ?: "*/*")
        clipData = ClipData.newRawUri(node.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(view, node.name).apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return try {
        context.startActivity(chooser)
        null
    } catch (_: ActivityNotFoundException) {
        "No installed app can open ${node.name}."
    } catch (e: SecurityException) {
        "Android refused to hand this file to another app: ${e.message}"
    }
}

/**
 * Asks the system Files app (a separate, system-signed app) to show a folder. This does NOT give
 * OpenFiles any access; whether the target app shows the folder depends on the device.
 */
fun openInSystemFiles(context: Context, relativePath: String): String? {
    val uri = DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_AUTHORITY, "primary:$relativePath")
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
    return try {
        context.startActivity(intent)
        null
    } catch (_: ActivityNotFoundException) {
        "No system app on this device handles opening folders by link."
    } catch (e: SecurityException) {
        "Android refused to open that folder in the system Files app: ${e.message}"
    }
}

fun rowSubtitle(context: Context, node: FileNode, showLocation: Boolean): String {
    val parts = mutableListOf<String>()
    if (node.isDirectory) {
        parts += "Folder"
    } else {
        parts += if (node.size >= 0) Formatter.formatShortFileSize(context, node.size) else "Unknown size"
        parts += node.mimeType ?: "Unknown type"
    }
    if (node.lastModified > 0) parts += DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(node.lastModified))
    if (showLocation) {
        val where = when (node.source) {
            Source.RAW -> node.path?.let { File(it).parent }
            Source.MEDIASTORE -> node.relativePath
            Source.SAF -> null
        }
        if (!where.isNullOrEmpty()) parts += where
    }
    return parts.joinToString(" • ")
}

fun iconFor(node: FileNode): ImageVector {
    if (node.isDirectory) return Icons.Filled.Folder
    val mime = node.mimeType.orEmpty()
    return when {
        mime.startsWith("image/") -> Icons.Filled.Image
        mime.startsWith("video/") -> Icons.Filled.Videocam
        mime.startsWith("audio/") -> Icons.Filled.Audiotrack
        mime == "application/vnd.android.package-archive" -> Icons.Filled.Android
        mime == "application/zip" || mime.contains("compressed") || mime.contains("rar") || mime.contains("7z") ->
            Icons.Filled.Archive
        mime.startsWith("text/") || mime == "application/pdf" -> Icons.Filled.Description
        else -> Icons.AutoMirrored.Filled.InsertDriveFile
    }
}
