package org.openfiles.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract

/**
 * Remembers folders granted through ACTION_OPEN_DOCUMENT_TREE.
 * The source of truth is the system's own persisted-permission list, so grants survive
 * app restarts and reboots and we never keep a second copy that could go stale.
 */
class FolderGrantStore(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun list(): List<Grant> = resolver.persistedUriPermissions
        .filter { DocumentsContract.isTreeUri(it.uri) && it.isReadPermission }
        .map { p ->
            val id = DocumentsContract.getTreeDocumentId(p.uri)
            Grant(p.uri, prettyName(id), id, p.isWritePermission)
        }

    /** Takes the persistable permission. Returns true if read+write was granted, false if read-only. */
    fun persist(uri: Uri): Boolean {
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return try {
            resolver.takePersistableUriPermission(uri, rw)
            true
        } catch (_: SecurityException) {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            false
        }
    }

    fun release(uri: Uri) {
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.releasePersistableUriPermission(uri, rw)
        } catch (_: SecurityException) {
            // Already released.
        }
    }

    companion object {
        /** "primary:Android/media" -> "Internal storage/Android/media" */
        fun prettyName(documentId: String): String {
            val volume = documentId.substringBefore(':')
            val path = documentId.substringAfter(':', "")
            val volumeLabel = if (volume == "primary") "Internal storage" else volume
            return if (path.isEmpty()) volumeLabel else "$volumeLabel/$path"
        }
    }
}
