package org.openfiles.app.data

import android.net.Uri

/** Which Android API a node was obtained from. Determines how it can be operated on. */
enum class Source { RAW, SAF, MEDIASTORE }

data class FileNode(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val mimeType: String?,
    val source: Source,
    /** Absolute path (RAW only). */
    val path: String? = null,
    /** Document or MediaStore URI (SAF / MEDIASTORE). */
    val uri: Uri? = null,
    /** The persisted tree grant this document belongs to (SAF only). */
    val treeUri: Uri? = null,
    /** MediaStore RELATIVE_PATH (MEDIASTORE only). */
    val relativePath: String? = null,
) {
    val key: String get() = path ?: uri.toString()
}

data class VolumeInfo(val label: String, val root: FileNode, val isPrimary: Boolean)

data class Grant(
    val treeUri: Uri,
    val label: String,
    val documentId: String,
    val writable: Boolean,
)

/** Every failure the UI can show. Nothing is ever silently turned into "empty folder". */
sealed class FsError(val message: String) {
    class PermissionMissing(message: String) : FsError(message)

    /** Android itself forbids this path for third-party apps. */
    class ProtectedByAndroid(
        val path: String,
        val kind: String,
        val packageName: String?,
        message: String,
    ) : FsError(message)

    class NotFound(message: String) : FsError(message)
    class AlreadyExists(message: String) : FsError(message)
    class Unsupported(message: String) : FsError(message)
    class Io(message: String) : FsError(message)
}

class FsException(val error: FsError) : Exception(error.message)
