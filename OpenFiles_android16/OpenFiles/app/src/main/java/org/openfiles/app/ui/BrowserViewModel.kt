package org.openfiles.app.ui

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openfiles.app.data.FileNode
import org.openfiles.app.data.FileRepository
import org.openfiles.app.data.FolderGrantStore
import org.openfiles.app.data.FsError
import org.openfiles.app.data.FsException
import org.openfiles.app.data.Grant
import org.openfiles.app.data.MediaAccess
import org.openfiles.app.data.MediaCategory
import org.openfiles.app.data.MediaStoreRepository
import org.openfiles.app.data.Permissions
import org.openfiles.app.data.ProbeResult
import org.openfiles.app.data.Source
import org.openfiles.app.data.StorageRestrictions
import org.openfiles.app.data.VolumeInfo
import java.io.File
import java.io.FileNotFoundException

enum class Screen { HOME, BROWSER, MEDIA, RESTRICTIONS }

data class Clipboard(val nodes: List<FileNode>, val parent: FileNode, val cut: Boolean)

data class UiState(
    val screen: Screen = Screen.HOME,
    val stack: List<FileNode> = emptyList(),
    val mediaCategory: MediaCategory? = null,
    val entries: List<FileNode> = emptyList(),
    val loading: Boolean = false,
    val error: FsError? = null,
    val message: String? = null,
    val selection: Set<String> = emptySet(),
    val clipboard: Clipboard? = null,
    val searchActive: Boolean = false,
    val searchQuery: String = "",
    val searchResults: List<FileNode>? = null,
    val searching: Boolean = false,
    val searchSkipped: List<String> = emptyList(),
    val allFilesAccess: Boolean = false,
    val mediaAccess: MediaAccess = MediaAccess.NONE,
    val grants: List<Grant> = emptyList(),
    val volumes: List<VolumeInfo> = emptyList(),
    val probes: List<ProbeResult> = emptyList(),
    val pendingDelete: IntentSender? = null,
    val busy: String? = null,
) {
    val currentDir: FileNode? get() = if (screen == Screen.BROWSER) stack.lastOrNull() else null
}

class BrowserViewModel(app: Application) : AndroidViewModel(app) {
    private val files = FileRepository(app)
    private val media = MediaStoreRepository(app)
    private val grantStore = FolderGrantStore(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var searchJob: Job? = null
    private var searchToken = 0

    init {
        refreshPermissions()
    }

    // ---------- permissions / environment ----------

    fun refreshPermissions() {
        val ctx = getApplication<Application>()
        _state.update {
            it.copy(allFilesAccess = files.hasAllFilesAccess(), mediaAccess = Permissions.mediaAccess(ctx))
        }
        viewModelScope.launch {
            val grants = withContext(Dispatchers.IO) { grantStore.list() }
            val volumes = withContext(Dispatchers.IO) { files.volumes() }
            val probes = withContext(Dispatchers.IO) { StorageRestrictions.runProbes(ctx) }
            _state.update { it.copy(grants = grants, volumes = volumes, probes = probes) }
            val s = _state.value
            if (s.error is FsError.PermissionMissing && (s.screen == Screen.BROWSER || s.screen == Screen.MEDIA)) {
                reload()
            }
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun postMessage(message: String) = _state.update { it.copy(message = message) }

    private fun post(message: String) = postMessage(message)

    // ---------- navigation ----------

    private fun UiState.resetBrowsing(): UiState = copy(
        selection = emptySet(), searchActive = false, searchQuery = "", searchResults = null,
        searching = false, searchSkipped = emptyList(), error = null, entries = emptyList(),
    )

    fun openRoot(node: FileNode) {
        cancelSearch()
        _state.update { it.resetBrowsing().copy(screen = Screen.BROWSER, stack = listOf(node), mediaCategory = null) }
        reload()
    }

    fun openVolume(v: VolumeInfo) = openRoot(v.root)

    fun openGrant(g: Grant) = openRoot(files.safRoot(g.treeUri))

    /** Opens Internal storage > Android > [relative] (e.g. "media", "data", "media/org.some.app"). */
    fun openAndroidSubdir(relative: String) {
        cancelSearch()
        val root = StorageRestrictions.primaryRoot(getApplication())
        var current = File(root, "Android")
        val stack = mutableListOf(files.dirNode(root, "Internal storage"), files.dirNode(current))
        relative.split('/').filter { it.isNotEmpty() }.forEach { segment ->
            current = File(current, segment)
            stack += files.dirNode(current)
        }
        _state.update { it.resetBrowsing().copy(screen = Screen.BROWSER, stack = stack, mediaCategory = null) }
        reload()
    }

    fun openMedia(category: MediaCategory) {
        cancelSearch()
        _state.update { it.resetBrowsing().copy(screen = Screen.MEDIA, stack = emptyList(), mediaCategory = category) }
        reload()
    }

    fun openRestrictions() = _state.update { it.copy(screen = Screen.RESTRICTIONS) }

    fun enter(node: FileNode) {
        if (!node.isDirectory) return
        cancelSearch()
        _state.update { it.resetBrowsing().copy(stack = it.stack + node) }
        reload()
    }

    fun navigateTo(index: Int) {
        val s = _state.value
        if (index !in s.stack.indices || index == s.stack.lastIndex) return
        cancelSearch()
        _state.update { it.resetBrowsing().copy(stack = it.stack.take(index + 1)) }
        reload()
    }

    fun onBack() {
        val s = _state.value
        when {
            s.selection.isNotEmpty() -> clearSelection()
            s.searchActive -> closeSearch()
            s.screen == Screen.BROWSER && s.stack.size > 1 -> navigateTo(s.stack.lastIndex - 1)
            s.screen != Screen.HOME -> {
                cancelSearch()
                loadJob?.cancel()
                _state.update { it.resetBrowsing().copy(screen = Screen.HOME, loading = false) }
            }
        }
    }

    // ---------- loading ----------

    fun reload() {
        loadJob?.cancel()
        val s = _state.value
        loadJob = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val result: List<FileNode> = when (s.screen) {
                    Screen.BROWSER -> sortNodes(files.list(s.stack.last()))
                    Screen.MEDIA -> withContext(Dispatchers.IO) { mediaQuery(s.mediaCategory!!, null) }
                    else -> emptyList()
                }
                _state.update { it.copy(entries = result, loading = false, selection = emptySet()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(entries = emptyList(), loading = false, error = toFsError(e)) }
            }
        }
    }

    private fun mediaQuery(category: MediaCategory, filter: String?): List<FileNode> {
        media.checkAccess(category, files.hasAllFilesAccess())?.let { throw FsException(it) }
        val all = media.query(category)
        return if (filter.isNullOrBlank()) all else all.filter { it.name.contains(filter, ignoreCase = true) }
    }

    private fun sortNodes(nodes: List<FileNode>): List<FileNode> = nodes.sortedWith(
        compareByDescending<FileNode> { it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
    )

    private fun toFsError(e: Exception): FsError = when (e) {
        is FsException -> e.error
        is SecurityException -> FsError.PermissionMissing(e.message ?: "Permission denied by Android.")
        is FileNotFoundException -> FsError.NotFound(e.message ?: "File not found.")
        else -> FsError.Io(e.message ?: e::class.java.simpleName)
    }

    // ---------- search ----------

    fun openSearch() = _state.update { it.copy(searchActive = true, selection = emptySet()) }

    fun closeSearch() {
        cancelSearch()
        _state.update { it.copy(searchActive = false, searchQuery = "", searchResults = null, searching = false, searchSkipped = emptyList()) }
    }

    private fun cancelSearch() {
        searchToken++
        searchJob?.cancel()
    }

    fun runSearch(query: String) {
        val s = _state.value
        val q = query.trim()
        cancelSearch()
        if (q.isEmpty()) {
            _state.update { it.copy(searchResults = null, searching = false, searchSkipped = emptyList()) }
            return
        }
        val token = searchToken
        _state.update {
            it.copy(searchQuery = query, searchResults = emptyList(), searching = true, searchSkipped = emptyList(), selection = emptySet())
        }
        searchJob = viewModelScope.launch {
            try {
                if (s.screen == Screen.MEDIA) {
                    val r = withContext(Dispatchers.IO) { mediaQuery(s.mediaCategory!!, q) }
                    _state.update { it.copy(searchResults = r) }
                } else {
                    files.search(
                        root = s.stack.last(), query = q, limit = 500,
                        onHit = { hit -> _state.update { st -> st.copy(searchResults = (st.searchResults ?: emptyList()) + hit) } },
                        onSkipped = { why -> _state.update { st -> if (why in st.searchSkipped) st else st.copy(searchSkipped = st.searchSkipped + why) } },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                post("Search failed: ${toFsError(e).message}")
            } finally {
                if (token == searchToken) _state.update { it.copy(searching = false) }
            }
        }
    }

    // ---------- selection / clipboard ----------

    fun selectedNodes(): List<FileNode> {
        val s = _state.value
        val source = s.searchResults ?: s.entries
        return source.filter { it.key in s.selection }
    }

    fun toggleSelect(node: FileNode) = _state.update {
        it.copy(selection = if (node.key in it.selection) it.selection - node.key else it.selection + node.key)
    }

    fun selectAll() = _state.update { s -> s.copy(selection = (s.searchResults ?: s.entries).map { it.key }.toSet()) }

    fun clearSelection() = _state.update { it.copy(selection = emptySet()) }

    fun copySelection(cut: Boolean) {
        val s = _state.value
        val nodes = selectedNodes()
        if (nodes.isEmpty()) return
        if (s.screen == Screen.MEDIA && cut) {
            post("Media library items can be copied or deleted, not moved.")
            return
        }
        val parent = s.currentDir ?: nodes.first().let { n -> files.dirNode(File(n.path ?: "/"), "") }
        _state.update { it.copy(clipboard = Clipboard(nodes, parent, cut), selection = emptySet()) }
        post("${nodes.size} item(s) ${if (cut) "cut" else "copied"}. Open the destination folder and tap Paste.")
    }

    fun cancelClipboard() = _state.update { it.copy(clipboard = null) }

    // ---------- operations ----------

    private fun runOp(label: String, block: suspend () -> String) {
        if (_state.value.busy != null) return
        viewModelScope.launch {
            _state.update { it.copy(busy = label) }
            val msg = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                toFsError(e).message
            }
            cancelSearch()
            _state.update {
                it.copy(busy = null, message = msg, searchResults = null, searching = false, searchActive = false, searchQuery = "")
            }
            reload()
        }
    }

    fun paste() {
        val s = _state.value
        val clip = s.clipboard ?: return
        val dest = s.currentDir ?: return
        runOp(if (clip.cut) "Moving…" else "Copying…") {
            var ok = 0
            val failures = mutableListOf<String>()
            for (n in clip.nodes) {
                try {
                    if (clip.cut) files.move(n, clip.parent, dest) else files.copyInto(n, dest)
                    ok++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += "${n.name}: ${toFsError(e).message}"
                }
            }
            if (clip.cut && failures.isEmpty()) _state.update { it.copy(clipboard = null) }
            buildString {
                append("$ok of ${clip.nodes.size} item(s) ${if (clip.cut) "moved" else "copied"}.")
                if (failures.isNotEmpty()) append(" Failed: ").append(failures.joinToString("; "))
            }
        }
    }

    fun createFolder(name: String) {
        val dir = _state.value.currentDir ?: return
        runOp("Creating folder…") {
            files.createFolder(dir, name.trim())
            "Folder \"${name.trim()}\" created."
        }
    }

    fun rename(node: FileNode, newName: String) = runOp("Renaming…") {
        files.rename(node, newName.trim())
        "Renamed to \"${newName.trim()}\"."
    }

    fun deleteNodes(nodes: List<FileNode>) {
        if (nodes.isEmpty()) return
        if (nodes.all { it.source == Source.MEDIASTORE }) {
            deleteMedia(nodes)
            return
        }
        runOp("Deleting…") {
            var ok = 0
            val failures = mutableListOf<String>()
            for (n in nodes) {
                try {
                    files.delete(n)
                    ok++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += "${n.name}: ${toFsError(e).message}"
                }
            }
            buildString {
                append("$ok of ${nodes.size} item(s) deleted.")
                if (failures.isNotEmpty()) append(" Failed: ").append(failures.joinToString("; "))
            }
        }
    }

    private fun deleteMedia(nodes: List<FileNode>) {
        val category = _state.value.mediaCategory
        viewModelScope.launch {
            _state.update { it.copy(busy = "Deleting…") }
            val needsRequest = withContext(Dispatchers.IO) {
                val failed = mutableListOf<FileNode>()
                for (n in nodes) {
                    try {
                        media.delete(n.uri!!)
                    } catch (e: SecurityException) {
                        failed += n
                    }
                }
                failed
            }
            if (needsRequest.isEmpty()) {
                _state.update { it.copy(busy = null, message = "${nodes.size} item(s) deleted.") }
                reload()
            } else if (category != null && !category.needsAllFiles) {
                // Items owned by other apps: Android requires the user to confirm in a system dialog.
                val sender = media.createDeleteRequest(needsRequest.mapNotNull { it.uri })
                _state.update { it.copy(busy = null, pendingDelete = sender) }
            } else {
                _state.update { it.copy(busy = null, message = "Android did not allow deleting ${needsRequest.size} item(s).") }
            }
        }
    }

    fun clearPendingDelete() = _state.update { it.copy(pendingDelete = null) }

    fun onDeleteRequestResult(ok: Boolean) {
        post(if (ok) "Deleted after system confirmation." else "Deletion was cancelled or refused by Android.")
        reload()
    }

    // ---------- SAF grants ----------

    fun onTreePicked(uri: Uri?) {
        if (uri == null) {
            post("No folder was selected.")
            return
        }
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    val writable = grantStore.persist(uri)
                    // Verify the grant is actually usable before presenting it as accessible.
                    val root = files.safRoot(uri)
                    files.list(root)
                    Result.success(writable)
                } catch (e: Exception) {
                    grantStore.release(uri)
                    Result.failure(e)
                }
            }
            val failure = outcome.exceptionOrNull()
            if (failure != null) {
                post("The folder could not be used: ${toFsError(failure as Exception).message}")
            } else {
                if (outcome.getOrDefault(true).not()) post("Granted read-only access.")
                refreshPermissions()
                openRoot(files.safRoot(uri))
            }
        }
    }

    fun revokeGrant(g: Grant) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { grantStore.release(g.treeUri) }
            post("Permission for ${g.label} removed.")
            refreshPermissions()
        }
    }
}
