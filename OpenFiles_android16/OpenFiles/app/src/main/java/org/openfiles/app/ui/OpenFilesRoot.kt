package org.openfiles.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.openfiles.app.data.FileNode
import org.openfiles.app.data.Permissions

sealed interface PendingDialog {
    data object NewFolder : PendingDialog
    data class Rename(val node: FileNode) : PendingDialog
    data class Delete(val nodes: List<FileNode>) : PendingDialog
}

@Composable
fun OpenFilesRoot(vm: BrowserViewModel = viewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var dialog by remember { mutableStateOf<PendingDialog?>(null) }

    // Permissions can change while the app is in the background (Settings, system dialogs).
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshPermissions() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    BackHandler(enabled = state.screen != Screen.HOME) { vm.onBack() }

    val treeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        vm.onTreePicked(uri)
    }
    val mediaPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshPermissions()
    }
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        vm.onDeleteRequestResult(result.resultCode == Activity.RESULT_OK)
    }
    LaunchedEffect(state.pendingDelete) {
        state.pendingDelete?.let {
            deleteLauncher.launch(IntentSenderRequest.Builder(it).build())
            vm.clearPendingDelete()
        }
    }

    val actions = Actions(
        requestAllFiles = { requestAllFilesAccess(context) },
        requestMedia = { mediaPermissionLauncher.launch(Permissions.mediaPermissions()) },
        pickFolder = { relative -> treeLauncher.launch(relative?.let { initialPickerUri(it) }) },
        openSystemFiles = { relative -> openInSystemFiles(context, relative)?.let { vm.postMessage(it) } },
        openFile = { node -> openNode(context, node)?.let { vm.postMessage(it) } },
    )

    Scaffold(
        topBar = {
            AppTopBar(
                state = state,
                vm = vm,
                onRename = { vm.selectedNodes().singleOrNull()?.let { dialog = PendingDialog.Rename(it) } },
                onDelete = {
                    val nodes = vm.selectedNodes()
                    if (nodes.isNotEmpty()) dialog = PendingDialog.Delete(nodes)
                },
            )
        },
        bottomBar = {
            if (state.clipboard != null && state.currentDir != null && state.searchResults == null) {
                PasteBar(state, vm)
            }
        },
        floatingActionButton = {
            if (state.currentDir != null && state.error == null && state.selection.isEmpty() && !state.searchActive) {
                FloatingActionButton(onClick = { dialog = PendingDialog.NewFolder }) {
                    Icon(Icons.Filled.CreateNewFolder, contentDescription = "New folder")
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        when (state.screen) {
            Screen.HOME -> HomeScreen(state, padding, vm, actions)
            Screen.RESTRICTIONS -> RestrictionsScreen(state, padding, vm, actions)
            Screen.BROWSER, Screen.MEDIA -> BrowserBody(state, padding, vm, actions)
        }
    }

    when (val d = dialog) {
        null -> Unit
        PendingDialog.NewFolder -> NameDialog("New folder", "", "Create", { dialog = null }) {
            vm.createFolder(it)
            dialog = null
        }
        is PendingDialog.Rename -> NameDialog("Rename", d.node.name, "Rename", { dialog = null }) {
            vm.rename(d.node, it)
            dialog = null
        }
        is PendingDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Delete ${d.nodes.size} item(s)?") },
            text = { Text("This cannot be undone. Folders are deleted with everything inside them.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteNodes(d.nodes)
                    dialog = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
        confirmButton = {
            TextButton(onClick = { onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun PasteBar(state: UiState, vm: BrowserViewModel) {
    val clip = state.clipboard ?: return
    Surface(tonalElevation = 3.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${clip.nodes.size} item(s) to ${if (clip.cut) "move" else "copy"}",
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = vm::cancelClipboard) { Text("Cancel") }
            Button(onClick = vm::paste, enabled = state.busy == null) {
                Icon(Icons.Filled.ContentPaste, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Paste here")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppTopBar(state: UiState, vm: BrowserViewModel, onRename: () -> Unit, onDelete: () -> Unit) {
    val back: @Composable () -> Unit = {
        IconButton(onClick = vm::onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
        }
    }
    when {
        state.selection.isNotEmpty() -> TopAppBar(
            title = { Text("${state.selection.size} selected") },
            navigationIcon = {
                IconButton(onClick = vm::clearSelection) {
                    Icon(Icons.Filled.Close, contentDescription = "Clear selection")
                }
            },
            actions = {
                IconButton(onClick = vm::selectAll) { Icon(Icons.Filled.SelectAll, contentDescription = "Select all") }
                IconButton(onClick = { vm.copySelection(cut = false) }) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy")
                }
                IconButton(onClick = { vm.copySelection(cut = true) }) {
                    Icon(Icons.Filled.ContentCut, contentDescription = "Cut")
                }
                if (state.selection.size == 1) {
                    IconButton(onClick = onRename) {
                        Icon(Icons.Filled.DriveFileRenameOutline, contentDescription = "Rename")
                    }
                }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "Delete") }
            },
        )
        state.searchActive -> {
            var text by remember { mutableStateOf(state.searchQuery) }
            TopAppBar(
                title = {
                    TextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        placeholder = { Text("Search by name") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.runSearch(text) }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                },
                navigationIcon = {
                    IconButton(onClick = vm::closeSearch) { Icon(Icons.Filled.Close, contentDescription = "Close search") }
                },
            )
        }
        state.screen == Screen.HOME -> TopAppBar(title = { Text("OpenFiles") })
        state.screen == Screen.RESTRICTIONS -> TopAppBar(
            title = { Text("Android 16 storage restrictions") },
            navigationIcon = back,
        )
        else -> TopAppBar(
            title = {
                Text(state.mediaCategory?.label ?: state.stack.lastOrNull()?.name.orEmpty())
            },
            navigationIcon = back,
            actions = {
                IconButton(onClick = vm::openSearch) { Icon(Icons.Filled.Search, contentDescription = "Search") }
                IconButton(onClick = vm::reload) { Icon(Icons.Filled.Refresh, contentDescription = "Refresh") }
            },
        )
    }
}
