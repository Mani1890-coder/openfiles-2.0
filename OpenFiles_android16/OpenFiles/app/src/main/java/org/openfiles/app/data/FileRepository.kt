package org.openfiles.app.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.nio.file.Files

/**
 * All file operations for RAW (java.io.File, needs All files access) and SAF
 * (DocumentsContract, needs a folder grant) nodes. Every failure is thrown as [FsException].
 */
class FileRepository(private val context: Context) {
    private val resolver: ContentResolver = context.contentResolver

    fun hasAllFilesAccess(): Boolean = Environment.isExternalStorageManager()

    // ---------- nodes ----------

    fun mimeFromName(name: String): String? {
        val ext = name.substringAfterLast('.', "").lowercase()
        return if (ext.isEmpty()) null else MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    fun rawNode(file: File): FileNode {
        val dir = file.isDirectory
        return FileNode(
            name = file.name.ifEmpty { file.path },
            isDirectory = dir,
            size = if (dir) -1L else file.length(),
            lastModified = file.lastModified(),
            mimeType = if (dir) null else mimeFromName(file.name),
            source = Source.RAW,
            path = file.path,
        )
    }

    /** A directory node that does not touch the disk (used for navigation stacks). */
    fun dirNode(file: File, name: String = file.name): FileNode =
        FileNode(name, true, -1L, 0L, null, Source.RAW, path = file.path)

    fun volumes(): List<VolumeInfo> {
        val sm = context.getSystemService(StorageManager::class.java)
        return sm.storageVolumes.mapNotNull { v ->
            val dir = v.directory ?: return@mapNotNull null
            if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) {
                return@mapNotNull null
            }
            val label = v.getDescription(context)
            VolumeInfo(label, dirNode(dir, label), v.isPrimary)
        }
    }

    fun safRoot(tree: Uri): FileNode {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val rootDoc = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        val path = id.substringAfter(':', "")
        val name = if (path.isEmpty()) FolderGrantStore.prettyName(id) else path.substringAfterLast('/')
        return FileNode(name, true, -1L, 0L, null, Source.SAF, uri = rootDoc, treeUri = tree)
    }

    // ---------- access rules ----------

    private fun requireRawAccess(file: File) {
        when (val policy = StorageRestrictions.classify(context, file)) {
            is PathPolicy.Blocked -> throw FsException(
                FsError.ProtectedByAndroid(
                    path = file.path,
                    kind = policy.kind,
                    packageName = policy.packageName,
                    message = "Android blocks third-party apps from ${file.path}. This is a platform " +
                        "rule (since Android 11); neither All files access nor the folder picker lifts it.",
                ),
            )
            PathPolicy.OwnAppDir -> return
            PathPolicy.Allowed -> Unit
        }
        if (!hasAllFilesAccess()) {
            throw FsException(
                FsError.PermissionMissing(
                    "All files access is not granted, so Android does not let OpenFiles read ${file.path} " +
                        "directly. You can grant it, or open a folder through the system picker instead.",
                ),
            )
        }
    }

    private fun requireNotSystemManaged(file: File) {
        if (StorageRestrictions.isSystemManaged(file)) {
            throw FsException(FsError.Unsupported("${file.path} is a storage root or the Android folder and cannot be changed."))
        }
    }

    private fun validateName(name: String) {
        if (name.isBlank() || name == "." || name == ".." || name.any { it == '/' || it == '\u0000' }) {
            throw FsException(FsError.Unsupported("\"$name\" is not a valid file name."))
        }
    }

    private fun isSymlink(file: File) = Files.isSymbolicLink(file.toPath())

    // ---------- listing ----------

    suspend fun list(dir: FileNode): List<FileNode> = withContext(Dispatchers.IO) { listBlocking(dir) }

    private fun listBlocking(dir: FileNode): List<FileNode> = when (dir.source) {
        Source.RAW -> listRaw(File(dir.path!!))
        Source.SAF -> listSaf(dir)
        Source.MEDIASTORE -> throw FsException(FsError.Unsupported("MediaStore items are not folders."))
    }

    private fun listRaw(dir: File): List<FileNode> {
        requireRawAccess(dir)
        if (!dir.exists()) throw FsException(FsError.NotFound("${dir.path} does not exist."))
        if (!dir.isDirectory) throw FsException(FsError.Unsupported("${dir.path} is not a folder."))
        val children = dir.listFiles() ?: throw FsException(
            FsError.Io("Android refused to list ${dir.path} (listFiles() returned null). This is not an empty folder."),
        )
        return children.map { rawNode(it) }
    }

    private val safProjection = arrayOf(
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
        DocumentsContract.Document.COLUMN_MIME_TYPE,
        DocumentsContract.Document.COLUMN_SIZE,
        DocumentsContract.Document.COLUMN_LAST_MODIFIED,
    )

    private fun listSaf(dir: FileNode): List<FileNode> {
        val tree = dir.treeUri ?: throw FsException(FsError.Io("Missing folder grant for ${dir.name}."))
        val dirUri = dir.uri ?: throw FsException(FsError.Io("Missing document for ${dir.name}."))
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
            tree,
            DocumentsContract.getDocumentId(dirUri),
        )
        val out = ArrayList<FileNode>()
        try {
            val cursor = resolver.query(childrenUri, safProjection, null, null, null)
                ?: throw FsException(FsError.Io("The document provider returned no result for ${dir.name}."))
            cursor.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val mime = c.getString(2)
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    out += FileNode(
                        name = c.getString(1) ?: id,
                        isDirectory = isDir,
                        size = if (isDir || c.isNull(3)) -1L else c.getLong(3),
                        lastModified = if (c.isNull(4)) 0L else c.getLong(4),
                        mimeType = if (isDir) null else mime,
                        source = Source.SAF,
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                        treeUri = tree,
                    )
                }
            }
        } catch (e: SecurityException) {
            throw FsException(
                FsError.PermissionMissing("The folder permission was revoked or is no longer valid. Grant the folder again."),
            )
        }
        return out
    }

    // ---------- create / rename / delete ----------

    suspend fun createFolder(parent: FileNode, name: String): FileNode =
        withContext(Dispatchers.IO) { createFolderBlocking(parent, name) }

    private fun createFolderBlocking(parent: FileNode, name: String): FileNode {
        validateName(name)
        return when (parent.source) {
            Source.RAW -> {
                val dir = File(parent.path!!)
                requireRawAccess(dir)
                val target = File(dir, name)
                if (target.exists()) throw FsException(FsError.AlreadyExists("\"$name\" already exists."))
                if (!target.mkdir()) throw FsException(FsError.Io("Could not create ${target.path}."))
                rawNode(target)
            }
            Source.SAF -> {
                val uri = DocumentsContract.createDocument(
                    resolver, parent.uri!!, DocumentsContract.Document.MIME_TYPE_DIR, name,
                ) ?: throw FsException(FsError.Io("The provider refused to create \"$name\"."))
                FileNode(name, true, -1L, System.currentTimeMillis(), null, Source.SAF, uri = uri, treeUri = parent.treeUri)
            }
            Source.MEDIASTORE -> throw FsException(FsError.Unsupported("Cannot create folders in the media library."))
        }
    }

    suspend fun rename(node: FileNode, newName: String): FileNode = withContext(Dispatchers.IO) {
        validateName(newName)
        when (node.source) {
            Source.RAW -> {
                val src = File(node.path!!)
                requireRawAccess(src)
                requireNotSystemManaged(src)
                val dst = File(src.parentFile, newName)
                requireRawAccess(dst)
                if (dst.exists()) throw FsException(FsError.AlreadyExists("\"$newName\" already exists."))
                if (!src.renameTo(dst)) throw FsException(FsError.Io("Could not rename ${src.name}."))
                rawNode(dst)
            }
            Source.SAF -> {
                val uri = DocumentsContract.renameDocument(resolver, node.uri!!, newName)
                    ?: throw FsException(FsError.Io("The provider refused to rename ${node.name}."))
                node.copy(name = newName, uri = uri)
            }
            Source.MEDIASTORE -> throw FsException(
                FsError.Unsupported("Renaming media owned by other apps needs a system write request, which OpenFiles does not implement."),
            )
        }
    }

    suspend fun delete(node: FileNode) = withContext(Dispatchers.IO) { deleteBlocking(node) }

    private fun deleteBlocking(node: FileNode) {
        when (node.source) {
            Source.RAW -> {
                val f = File(node.path!!)
                requireRawAccess(f)
                requireNotSystemManaged(f)
                deleteRaw(f)
            }
            Source.SAF -> {
                if (!DocumentsContract.deleteDocument(resolver, node.uri!!)) {
                    throw FsException(FsError.Io("The provider refused to delete ${node.name}."))
                }
            }
            Source.MEDIASTORE -> throw FsException(FsError.Unsupported("Use the media delete request for media items."))
        }
    }

    private fun deleteRaw(f: File) {
        if (f.isDirectory && !isSymlink(f)) {
            val children = f.listFiles()
                ?: throw FsException(FsError.Io("Could not list ${f.path} while deleting."))
            children.forEach {
                requireRawAccess(it)
                deleteRaw(it)
            }
        }
        if (!f.delete()) throw FsException(FsError.Io("Could not delete ${f.path}."))
    }

    // ---------- copy / move ----------

    suspend fun copyInto(src: FileNode, destDir: FileNode): FileNode = withContext(Dispatchers.IO) {
        if (src.isDirectory && isSameOrDescendant(destDir, src)) {
            throw FsException(FsError.Unsupported("Cannot copy a folder into itself."))
        }
        copyTree(src, destDir, resolveConflict = true)
    }

    private suspend fun copyTree(src: FileNode, destDir: FileNode, resolveConflict: Boolean): FileNode {
        currentCoroutineContext().ensureActive()
        val name = if (resolveConflict) uniqueName(destDir, src.name) else src.name
        if (!src.isDirectory) return copyFileBlocking(src, destDir, name)
        val newDir = createFolderBlocking(destDir, name)
        for (child in listBlocking(src)) copyTree(child, newDir, resolveConflict = false)
        return newDir
    }

    private fun copyFileBlocking(src: FileNode, destDir: FileNode, name: String): FileNode {
        validateName(name)
        return openInput(src).use { input ->
            when (destDir.source) {
                Source.RAW -> {
                    val dir = File(destDir.path!!)
                    requireRawAccess(dir)
                    val target = File(dir, name)
                    try {
                        FileOutputStream(target).use { input.copyTo(it) }
                    } catch (e: Exception) {
                        target.delete()
                        throw e
                    }
                    rawNode(target)
                }
                Source.SAF -> {
                    val uri = DocumentsContract.createDocument(
                        resolver, destDir.uri!!, src.mimeType ?: "application/octet-stream", name,
                    ) ?: throw FsException(FsError.Io("The provider refused to create \"$name\"."))
                    try {
                        val out = resolver.openOutputStream(uri, "w")
                            ?: throw FsException(FsError.Io("Could not open \"$name\" for writing."))
                        out.use { input.copyTo(it) }
                    } catch (e: Exception) {
                        try { DocumentsContract.deleteDocument(resolver, uri) } catch (_: Exception) { }
                        throw e
                    }
                    FileNode(name, false, src.size, System.currentTimeMillis(), src.mimeType, Source.SAF, uri = uri, treeUri = destDir.treeUri)
                }
                Source.MEDIASTORE -> throw FsException(FsError.Unsupported("Cannot copy into the media library."))
            }
        }
    }

    private fun openInput(node: FileNode): InputStream = when (node.source) {
        Source.RAW -> {
            val f = File(node.path!!)
            requireRawAccess(f)
            FileInputStream(f)
        }
        else -> resolver.openInputStream(node.uri!!)
            ?: throw FsException(FsError.Io("Could not open ${node.name} for reading."))
    }

    private fun uniqueName(dir: FileNode, name: String): String {
        val existing = listBlocking(dir).mapTo(HashSet()) { it.name }
        if (name !in existing) return name
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            val candidate = "$base ($i)$ext"
            if (candidate !in existing) return candidate
            i++
        }
    }

    private fun isSameOrDescendant(dest: FileNode, src: FileNode): Boolean {
        if (dest.source == Source.RAW && src.source == Source.RAW) {
            val d = StorageRestrictions.canonical(File(dest.path!!))
            val s = StorageRestrictions.canonical(File(src.path!!))
            return d == s || d.startsWith("$s/")
        }
        if (dest.source == Source.SAF && src.source == Source.SAF && dest.uri != null && src.uri != null) {
            if (dest.uri.authority != src.uri.authority) return false
            val d = DocumentsContract.getDocumentId(dest.uri)
            val s = DocumentsContract.getDocumentId(src.uri)
            return d == s || d.startsWith("$s/")
        }
        return false
    }

    /**
     * Moves [src]. Tries a cheap rename (RAW) or provider move (SAF) first, then falls back to
     * copy-then-delete. The source is only deleted after the copy fully succeeded.
     */
    suspend fun move(src: FileNode, srcParent: FileNode, destDir: FileNode): FileNode =
        withContext(Dispatchers.IO) {
            if (src.source == Source.MEDIASTORE) {
                throw FsException(FsError.Unsupported("Media library items can be copied or deleted, not moved."))
            }
            if (src.isDirectory && isSameOrDescendant(destDir, src)) {
                throw FsException(FsError.Unsupported("Cannot move a folder into itself."))
            }
            if (src.source == Source.RAW) requireNotSystemManaged(File(src.path!!))

            if (src.source == Source.RAW && destDir.source == Source.RAW) {
                val s = File(src.path!!)
                val d = File(destDir.path!!)
                requireRawAccess(s)
                requireRawAccess(d)
                val target = File(d, uniqueName(destDir, src.name))
                if (s.renameTo(target)) return@withContext rawNode(target)
            }
            if (src.source == Source.SAF && destDir.source == Source.SAF &&
                src.uri?.authority == destDir.uri?.authority &&
                srcParent.source == Source.SAF
            ) {
                try {
                    val moved = DocumentsContract.moveDocument(resolver, src.uri!!, srcParent.uri!!, destDir.uri!!)
                    if (moved != null) return@withContext src.copy(uri = moved, treeUri = destDir.treeUri)
                } catch (_: Exception) {
                    // Provider cannot move here; fall back to copy + delete.
                }
            }
            val copied = copyTree(src, destDir, resolveConflict = true)
            deleteBlocking(src)
            copied
        }

    // ---------- search ----------

    /**
     * Breadth-first name search below [root]. Folders that cannot be read (including those
     * Android blocks) are reported through [onSkipped]; they are never treated as "no matches".
     */
    suspend fun search(
        root: FileNode,
        query: String,
        limit: Int,
        onHit: (FileNode) -> Unit,
        onSkipped: (String) -> Unit,
    ) = withContext(Dispatchers.IO) { searchLoop(root, query.trim(), limit, onHit, onSkipped) }

    private fun CoroutineScope.searchLoop(
        root: FileNode,
        q: String,
        limit: Int,
        onHit: (FileNode) -> Unit,
        onSkipped: (String) -> Unit,
    ) {
        val queue = ArrayDeque<FileNode>()
        queue.add(root)
        var hits = 0
        while (queue.isNotEmpty() && hits < limit) {
            ensureActive()
            val dir = queue.removeFirst()
            val children = try {
                listBlocking(dir)
            } catch (e: FsException) {
                onSkipped("${dir.path ?: dir.name}: ${e.error.message}")
                continue
            } catch (e: Exception) {
                onSkipped("${dir.path ?: dir.name}: ${e.message ?: e::class.java.simpleName}")
                continue
            }
            for (c in children) {
                if (c.name.contains(q, ignoreCase = true)) {
                    onHit(c)
                    hits++
                    if (hits >= limit) break
                }
                if (c.isDirectory && !(c.source == Source.RAW && isSymlink(File(c.path!!)))) queue.add(c)
            }
        }
    }
}
