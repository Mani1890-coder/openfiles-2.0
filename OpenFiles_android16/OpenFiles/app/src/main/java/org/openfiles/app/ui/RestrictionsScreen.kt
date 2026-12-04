package org.openfiles.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.openfiles.app.data.PathPolicy
import org.openfiles.app.data.ProbeResult
import org.openfiles.app.data.StorageRestrictions

private data class Rule(val title: String, val body: String)

private val rules = listOf(
    Rule(
        "All files access (MANAGE_EXTERNAL_STORAGE)",
        "Gives direct file-path access to shared storage, except Android/data and the other apps' " +
            "app-specific folders that live inside Android/data and Android/obb. Android's documentation " +
            "states that apps holding this permission still cannot access those directories.",
    ),
    Rule(
        "Folder picker (ACTION_OPEN_DOCUMENT_TREE)",
        "On Android 11 and later an app cannot request the storage root, the Download folder, " +
            "Android/data or Android/obb (including all subfolders). Android/media is not on that list. " +
            "Folders you do grant are remembered with persistable permissions.",
    ),
    Rule(
        "Storage Access Framework in general",
        "With the Storage Access Framework an app can only reach what it could reach without " +
            "All files access, so SAF is not a way around the Android/data restriction.",
    ),
    Rule(
        "MediaStore",
        "An index of shared storage. Images, video and audio need the READ_MEDIA permissions (or a " +
            "partial grant on Android 14+). Other apps' non-media files need All files access. " +
            "MediaStore is not a path into other apps' private folders.",
    ),
    Rule(
        "Your own app folders",
        "An app can always use its own Android/data/<package> and Android/obb/<package> folders. " +
            "OpenFiles treats exactly those paths as accessible.",
    ),
    Rule(
        "What OpenFiles does instead",
        "1) Reads Android/media with All files access or a picker grant. 2) Can ask the system Files " +
            "app to open a protected folder; that is a different app, and whether it shows the " +
            "folder depends on the device. 3) Recommends the owning app's own Save, Share or Export. " +
            "It never uses Shizuku, root, ADB or hidden APIs.",
    ),
    Rule(
        "Android 16 (API 36)",
        "These rules date from Android 11. The Android 16 behavior-change documentation lists " +
            "edge-to-edge enforcement and predictive back for apps targeting API 36, and no change to " +
            "Android/data access. The live probes above are the ground truth for your device.",
    ),
)

@Composable
fun RestrictionsScreen(state: UiState, padding: PaddingValues, vm: BrowserViewModel, actions: Actions) {
    LazyColumn(
        Modifier.padding(padding).fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("This device", style = MaterialTheme.typography.titleMedium)
                    Text(StorageRestrictions.deviceSummary())
                    Text("All files access: ${if (state.allFilesAccess) "granted" else "not granted"}")
                    Text("Folder grants remembered: ${state.grants.size}")
                }
            }
        }
        item { Text("Live probes (measured now)", style = MaterialTheme.typography.titleMedium) }
        items(state.probes) { ProbeCard(it) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { vm.openAndroidSubdir("media") }) { Text("Browse Android/media") }
                OutlinedButton(onClick = { actions.openSystemFiles("Android/data") }) {
                    Text("Open Android/data in the system Files app")
                }
            }
        }
        item { Text("What Android allows", style = MaterialTheme.typography.titleMedium) }
        items(rules) { rule ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(rule.title, style = MaterialTheme.typography.titleSmall)
                    Text(rule.body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun ProbeCard(p: ProbeResult) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.label, style = MaterialTheme.typography.titleSmall)
            Text(p.path, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            Text("exists=${p.exists}, canRead=${p.canRead}")
            Text(p.listing)
            Text(
                when (p.policy) {
                    PathPolicy.Allowed -> "Policy: normal shared-storage path."
                    PathPolicy.OwnAppDir -> "Policy: this app's own folder, always accessible."
                    is PathPolicy.Blocked ->
                        "Policy: blocked for third-party apps. OpenFiles never lists it, because a " +
                            "null or empty result here would not prove the folder is empty."
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
