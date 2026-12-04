package org.openfiles.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.openfiles.app.data.MediaAccess
import org.openfiles.app.data.MediaCategory

@Composable
fun HomeScreen(state: UiState, padding: PaddingValues, vm: BrowserViewModel, actions: Actions) {
    LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        item { PermissionCard(state, actions) }

        item { SectionHeader("Storage") }
        items(state.volumes) { v ->
            ListItem(
                headlineContent = { Text(v.label) },
                supportingContent = {
                    Text(if (state.allFilesAccess) "Browse with All files access" else "Needs All files access")
                },
                leadingContent = { Icon(if (v.isPrimary) Icons.Filled.Storage else Icons.Filled.SdCard, null) },
                modifier = Modifier.clickable { vm.openVolume(v) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Android/media") },
                supportingContent = { Text("Where many apps keep user-visible files. Readable with All files access.") },
                leadingContent = { Icon(Icons.Filled.FolderOpen, null) },
                modifier = Modifier.clickable { vm.openAndroidSubdir("media") },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Android/data") },
                supportingContent = { Text("Protected by Android. Tap to see what your device reports.") },
                leadingContent = { Icon(Icons.Filled.Lock, null) },
                modifier = Modifier.clickable { vm.openAndroidSubdir("data") },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Android/obb") },
                supportingContent = { Text("Protected by Android. Tap to see what your device reports.") },
                leadingContent = { Icon(Icons.Filled.Lock, null) },
                modifier = Modifier.clickable { vm.openAndroidSubdir("obb") },
            )
        }

        item { SectionHeader("Folders you granted (system picker)") }
        items(state.grants) { g ->
            ListItem(
                headlineContent = { Text(g.label) },
                supportingContent = { Text(if (g.writable) "Read and write" else "Read only") },
                leadingContent = { Icon(Icons.Filled.Folder, null) },
                trailingContent = {
                    IconButton(onClick = { vm.revokeGrant(g) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove permission")
                    }
                },
                modifier = Modifier.clickable { vm.openGrant(g) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Add a folder…") },
                supportingContent = { Text("The permission is remembered across restarts.") },
                leadingContent = { Icon(Icons.Filled.Add, null) },
                modifier = Modifier.clickable { actions.pickFolder(null) },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Add Android/media via picker") },
                supportingContent = { Text("Works without All files access.") },
                leadingContent = { Icon(Icons.Filled.Add, null) },
                modifier = Modifier.clickable { actions.pickFolder("Android/media") },
            )
        }
        item {
            ListItem(
                headlineContent = { Text("Diagnostic: try Android/data in the picker") },
                supportingContent = { Text("Android is documented to refuse this. Shows the real behavior on your device.") },
                leadingContent = { Icon(Icons.Filled.Info, null) },
                modifier = Modifier.clickable { actions.pickFolder("Android/data") },
            )
        }

        item { SectionHeader("Media library (MediaStore)") }
        items(MediaCategory.entries) { c ->
            ListItem(
                headlineContent = { Text(c.label) },
                supportingContent = {
                    Text(
                        if (c.needsAllFiles) "Needs All files access to show other apps' files"
                        else "Needs the media permission",
                    )
                },
                leadingContent = { Icon(mediaIcon(c), null) },
                modifier = Modifier.clickable { vm.openMedia(c) },
            )
        }

        item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
        item {
            ListItem(
                headlineContent = { Text("Android 16 restrictions and diagnostics") },
                supportingContent = { Text("What Android allows, what it blocks, and live probes from this device.") },
                leadingContent = { Icon(Icons.Filled.Info, null) },
                modifier = Modifier.clickable { vm.openRestrictions() },
            )
        }
    }
}

private fun mediaIcon(c: MediaCategory): ImageVector = when (c) {
    MediaCategory.IMAGES -> Icons.Filled.Image
    MediaCategory.VIDEOS -> Icons.Filled.Videocam
    MediaCategory.AUDIO -> Icons.Filled.Audiotrack
    MediaCategory.DOCUMENTS -> Icons.Filled.Description
    MediaCategory.DOWNLOADS -> Icons.Filled.Download
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 4.dp),
    )
}

@Composable
private fun PermissionCard(state: UiState, actions: Actions) {
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Permissions", style = MaterialTheme.typography.titleMedium)
            PermissionRow(
                title = "All files access",
                status = if (state.allFilesAccess) "Granted" else "Not granted",
                granted = state.allFilesAccess,
                buttonLabel = "Grant",
                onClick = actions.requestAllFiles,
            )
            PermissionRow(
                title = "Media access (images, video, audio)",
                status = when (state.mediaAccess) {
                    MediaAccess.FULL -> "Granted"
                    MediaAccess.PARTIAL -> "Partial: only items you selected or some types"
                    MediaAccess.NONE -> "Not granted"
                },
                granted = state.mediaAccess == MediaAccess.FULL,
                buttonLabel = "Allow",
                onClick = actions.requestMedia,
            )
            Text(
                "Neither permission opens other apps' Android/data or Android/obb folders. " +
                    "That is an Android rule, not a missing permission.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun PermissionRow(title: String, status: String, granted: Boolean, buttonLabel: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(status, style = MaterialTheme.typography.bodySmall)
        }
        if (!granted) Button(onClick = onClick) { Text(buttonLabel) }
    }
}
