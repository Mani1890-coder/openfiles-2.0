package org.openfiles.app.data

import android.content.Context
import android.os.Build
import android.os.storage.StorageManager
import java.io.File
import java.io.IOException

/** Result of asking "may a third-party app touch this path on Android 11+?" */
sealed interface PathPolicy {
    /** Normal shared-storage path (still needs all-files access or a SAF grant). */
    data object Allowed : PathPolicy

    /** This app's own Android/data/<pkg> or Android/obb/<pkg>: always accessible to us. */
    data object OwnAppDir : PathPolicy

    /** Another app's directory under Android/data or Android/obb (or those roots themselves). */
    data class Blocked(val kind: String, val packageName: String?) : PathPolicy
}

data class ProbeResult(
    val label: String,
    val path: String,
    val exists: Boolean,
    val canRead: Boolean,
    val listing: String,
    val policy: PathPolicy,
)

object StorageRestrictions {
    private val protectedRegex = Regex(
        "^(?:/storage/emulated/\\d+|/storage/[A-Za-z0-9-]+|/sdcard|/mnt/sdcard)" +
            "/Android/(data|obb)(?:/([^/]+))?(?:/.*)?$",
    )
    private val volumeOrAndroidRegex = Regex(
        "^(?:/storage/emulated/\\d+|/storage/[A-Za-z0-9-]+)(?:/Android)?$",
    )

    fun canonical(file: File): String =
        try { file.canonicalPath } catch (_: IOException) { file.absolutePath }

    fun classify(context: Context, file: File): PathPolicy {
        val match = protectedRegex.matchEntire(canonical(file)) ?: return PathPolicy.Allowed
        val kind = match.groupValues[1]
        val pkg = match.groupValues[2].ifEmpty { null }
        return if (pkg == context.packageName) PathPolicy.OwnAppDir else PathPolicy.Blocked(kind, pkg)
    }

    /** Volume roots and the top-level "Android" folder must never be renamed/moved/deleted. */
    fun isSystemManaged(file: File): Boolean = volumeOrAndroidRegex.matches(canonical(file))

    /** Primary shared-storage directory, via the non-deprecated StorageVolume API (API 30+). */
    fun primaryRoot(context: Context): File =
        context.getSystemService(StorageManager::class.java).primaryStorageVolume.directory
            ?: File("/storage/emulated/0")

    private fun probe(context: Context, label: String, file: File): ProbeResult {
        val listing = try {
            val names = file.list()
            if (names == null) {
                "list() returned null: Android refused the listing (or this is not a directory)"
            } else {
                "list() returned ${names.size} entries"
            }
        } catch (e: SecurityException) {
            "SecurityException: ${e.message}"
        }
        return ProbeResult(
            label = label,
            path = file.path,
            exists = file.exists(),
            canRead = file.canRead(),
            listing = listing,
            policy = classify(context, file),
        )
    }

    /** Live measurements from THIS device. Shown on the Restrictions screen. */
    fun runProbes(context: Context): List<ProbeResult> {
        val root = primaryRoot(context)
        val results = mutableListOf(
            probe(context, "Android/data (shared root)", File(root, "Android/data")),
            probe(context, "Android/obb (shared root)", File(root, "Android/obb")),
            probe(context, "Android/media (shared root)", File(root, "Android/media")),
        )
        context.getExternalFilesDir(null)?.let {
            results += probe(context, "This app's own Android/data folder", it)
        }
        return results
    }

    fun deviceSummary(): String =
        "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}"
}
