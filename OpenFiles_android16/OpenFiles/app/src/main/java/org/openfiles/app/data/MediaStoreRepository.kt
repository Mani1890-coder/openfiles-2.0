package org.openfiles.app.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore

enum class MediaCategory(
    val label: String,
    val collection: Uri,
    /** Non-media collections are only fully visible to apps holding All files access. */
    val needsAllFiles: Boolean,
    val extraSelection: String? = null,
) {
    IMAGES("Images", MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false),
    VIDEOS("Videos", MediaStore.Video.Media.EXTERNAL_CONTENT_URI, false),
    AUDIO("Audio", MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, false),
    DOCUMENTS(
        "Documents",
        MediaStore.Files.getContentUri("external"),
        true,
        "(${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'application/%' OR " +
            "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE 'text/%')",
    ),
    DOWNLOADS("Downloads", MediaStore.Downloads.EXTERNAL_CONTENT_URI, true),
}

class MediaStoreRepository(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    /** Returns an error if the query would silently return nothing because of missing access. */
    fun checkAccess(category: MediaCategory, allFiles: Boolean): FsError? {
        if (category.needsAllFiles) {
            return if (allFiles) null else FsError.PermissionMissing(
                "Without All files access, MediaStore only shows non-media files that OpenFiles " +
                    "itself created, so an empty list here would be misleading. " +
                    "Grant All files access, or pick a folder with the system picker.",
            )
        }
        return if (Permissions.canReadMedia(context, category)) null else FsError.PermissionMissing(
            "The media permission for ${category.label.lowercase()} is not granted.",
        )
    }

    fun query(category: MediaCategory, limit: Int = 5000): List<FileNode> {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH,
        )
        val args = Bundle().apply {
            category.extraSelection?.let { putString(ContentResolver.QUERY_ARG_SQL_SELECTION, it) }
            putString(
                ContentResolver.QUERY_ARG_SQL_SORT_ORDER,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )
            putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
        }
        val out = ArrayList<FileNode>()
        val cursor = resolver.query(category.collection, projection, args, null)
            ?: throw FsException(FsError.Io("MediaStore returned no result for ${category.label}."))
        cursor.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += FileNode(
                    name = c.getString(1) ?: id.toString(),
                    isDirectory = false,
                    size = if (c.isNull(2)) -1L else c.getLong(2),
                    lastModified = if (c.isNull(3)) 0L else c.getLong(3) * 1000L,
                    mimeType = c.getString(4),
                    source = Source.MEDIASTORE,
                    uri = ContentUris.withAppendedId(category.collection, id),
                    relativePath = c.getString(5),
                )
            }
        }
        return out
    }

    /** Direct delete. Throws SecurityException for items this app does not own. */
    fun delete(uri: Uri): Int = resolver.delete(uri, null, null)

    /** System-confirmed delete for items owned by other apps (API 30+). */
    fun createDeleteRequest(uris: List<Uri>) =
        MediaStore.createDeleteRequest(resolver, uris).intentSender
}
