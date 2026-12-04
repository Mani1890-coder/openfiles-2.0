package org.openfiles.app.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

enum class MediaAccess { NONE, PARTIAL, FULL }

object Permissions {
    private fun granted(context: Context, permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    /** Runtime permissions to request for MediaStore browsing on this Android version. */
    fun mediaPermissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_AUDIO,
        )
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    fun mediaAccess(context: Context): MediaAccess {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return if (granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)) MediaAccess.FULL else MediaAccess.NONE
        }
        val img = granted(context, Manifest.permission.READ_MEDIA_IMAGES)
        val vid = granted(context, Manifest.permission.READ_MEDIA_VIDEO)
        val aud = granted(context, Manifest.permission.READ_MEDIA_AUDIO)
        if (img && vid && aud) return MediaAccess.FULL
        val partial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        return if (img || vid || aud || partial) MediaAccess.PARTIAL else MediaAccess.NONE
    }

    fun canReadMedia(context: Context, category: MediaCategory): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return granted(context, Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val partial = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        return when (category) {
            MediaCategory.IMAGES -> granted(context, Manifest.permission.READ_MEDIA_IMAGES) || partial
            MediaCategory.VIDEOS -> granted(context, Manifest.permission.READ_MEDIA_VIDEO) || partial
            MediaCategory.AUDIO -> granted(context, Manifest.permission.READ_MEDIA_AUDIO)
            else -> false
        }
    }
}
