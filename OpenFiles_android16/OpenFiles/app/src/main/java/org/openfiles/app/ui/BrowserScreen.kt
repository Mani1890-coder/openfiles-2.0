package org.openfiles.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openfiles.app.data.FileNode
import org.openfiles.app.data.FsError
import org.openfiles.app.data.MediaAccess

@Composable
fun BrowserBody(state: UiState, padding: PaddingValues, vm: BrowserViewModel, actions: Actions) {
    Column(Modifier.padding(padding).fillMaxSize()) {
        if (state.screen == Screen.BROWSER) Breadcrumbs(state.stack, vm::navigateTo)

        if (state.loading || state.searching || state.busy != null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        state.busy?.let { Banner(it) }
        if (state.screen == Screen.MEDIA && state.mediaAccess == MediaAccess.PARTIAL) {
            Banner("Partial media access: Android only shows the items you chose to share with OpenFiles.")
        }
        if (state.searchResults != null && state.searchSkipped.isNotEmpty()) {
            Banner(
                "${state.searchSkipped.size} folder(s) could not be searched, so results may be incomplete. " +
                    "First: ${state.searchSkipped.first()}",
            )
        }

        val error = state.error
        if (error != null) {
            ErrorPanel(state, error, vm, actions)
        } else {
            val rows = state.searchResults ?: state.entries
            if (rows.isEmpty() && !state.loading && !state.searching) {
                Text(
                    if (state.searchResults != null) "No matches in the folders that could be read."
                    else "This folder is empty. Android reported it as readable and returned no entries.",
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    items(rows, key = { it.key }) { node ->
                        FileRow(
                            node = node,
                            selected = node.key in state.selection,
                            selectionMode = state.selection.isNotEmpty(),
                            showLocation = state.searchResults != null || state.screen == Screen.MEDIA,
                            onClick = {
                                when {
                                    state.selection.isNotEmpty() -> vm.toggleSelect(node)
                                    node.isDirectory -> vm.enter(node)
                                    else -> actions.openFile(node)
                                }
                            },
                            onLongClick = { vm.toggleSelect(node) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Banner(text: String) {
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun Breadcrumbs(stack: List<FileNode>, onNavigate: (Int) -> Unit) {
    val listState = rememberLazyListState()
    LaunchedEffect(stack.size) {
        if (stack.isNotEmpty()) listState.animateScrollToItem(stack.lastIndex)
    }
    LazyRow(state = listState, contentPadding = PaddingValues(horizontal = 8.dp)) {
        itemsIndexed(stack) { index, node ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (index > 0) Text("›")
                TextButton(onClick = { onNavigate(index) }) {
                    Text(
                        node.name.ifEmpty { "/" },
                        fontWeight = if (index == stack.lastIndex) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    node: FileNode,
    selected: Boolean,
    selectionMode: Boolean,
    showLocation: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val context = LocalContext.current
    val trailing: (@Composable () -> Unit)? =
        if (selectionMode) ({ Checkbox(checked = selected, onCheckedChange = null) }) else null
    ListItem(
        headlineContent = { Text(node.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Text(rowSubtitle(context, node, showLocation), maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        leadingContent = { Icon(iconFor(node), contentDescription = null) },
        trailingContent = trailing,
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer
            else MaterialTheme.colorScheme.surface,
        ),
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
    )
}

@Composable
private fun ErrorPanel(state: UiState, error: FsError, vm: BrowserViewModel, actions: Actions) {
    val title = when (error) {
        is FsError.ProtectedByAndroid -> "Protected by Android"
        is FsError.PermissionMissing -> "Permission needed"
        is FsError.NotFound -> "Not found"
        else -> "Could not open this location"
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (error is FsError.ProtectedByAndroid || error is FsError.PermissionMissing) Icons.Filled.Lock
            else Icons.Filled.Warning,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(error.message, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))

        when (error) {
            is FsError.ProtectedByAndroid -> {
                val pkg = error.packageName
                Text(
                    buildString {
                        append("Since Android 11, the folders of other apps inside Android/${error.kind} are private ")
                        append("to the app that owns them. File managers cannot open them even with All files ")
                        append("access, and the system folder picker refuses them. OpenFiles does not use Shizuku, ")
                        append("root, ADB or hidden APIs, so it cannot show what is inside. ")
                        append("It will not show this folder as empty, because it is not known to be.")
                        if (pkg != null) {
                            append("\n\nOwner: $pkg. Some apps keep user-visible downloads in Android/media/$pkg ")
                            append("instead. You can also use the app's own Save, Share or Export option.")
                        }
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (pkg != null) {
                    Button(onClick = { vm.openAndroidSubdir("media/$pkg") }) { Text("Look in Android/media/$pkg") }
                } else {
                    Button(onClick = { vm.openAndroidSubdir("media") }) { Text("Browse Android/media instead") }
                }
                OutlinedButton(onClick = {
                    val relative = "Android/" + error.path.substringAfter("/Android/", error.kind)
                    actions.openSystemFiles(relative)
                }) { Text("Try the system Files app") }
                OutlinedButton(onClick = vm::openRestrictions) { Text("Why is this blocked?") }
            }
            is FsError.PermissionMissing -> {
                val category = state.mediaCategory
                if (state.screen == Screen.MEDIA && category != null && !category.needsAllFiles) {
                    Button(onClick = actions.requestMedia) { Text("Allow media access") }
                } else {
                    Button(onClick = actions.requestAllFiles) { Text("Grant All files access") }
                }
                OutlinedButton(onClick = { actions.pickFolder(null) }) { Text("Choose a folder instead") }
            }
            else -> Button(onClick = vm::reload) { Text("Retry") }
        }
    }
}
