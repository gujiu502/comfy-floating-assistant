package com.gujiu.imagegen.data.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat

data class ScreenshotCandidate(
    val uri: Uri,
    val displayName: String,
    val takenAtMillis: Long,
)

class ScreenshotFinder(private val context: Context) {
    fun latestScreenshot(
        nowMillis: Long = System.currentTimeMillis(),
        rejectedUri: String? = null,
    ): ScreenshotCandidate? {
        if (!hasImageReadPermission()) return null

        val projection = mutableListOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_TAKEN,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection.add(MediaStore.Images.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            projection.add(MediaStore.Images.Media.DATA)
        }

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val sort = "${MediaStore.Images.Media.DATE_ADDED} DESC"
        val cursor = context.contentResolver.query(collection, projection.toTypedArray(), null, null, sort)
            ?: return null

        cursor.use {
            val idColumn = it.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameColumn = it.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val addedColumn = it.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val takenColumn = it.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
            val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                it.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                it.getColumnIndex(MediaStore.Images.Media.DATA)
            }

            var scanned = 0
            while (it.moveToNext() && scanned < MAX_ROWS_TO_SCAN) {
                scanned += 1
                val name = it.getString(nameColumn).orEmpty()
                val path = if (pathColumn >= 0) it.getString(pathColumn).orEmpty() else ""
                val addedMillis = it.getLong(addedColumn) * 1000L
                val takenMillis = it.getLong(takenColumn)
                val timestamp = maxOf(addedMillis, takenMillis)
                val uri = ContentUris.withAppendedId(collection, it.getLong(idColumn))
                if (
                    uri.toString() != rejectedUri &&
                    isRecent(timestamp, nowMillis) &&
                    isScreenshotName(name, path)
                ) {
                    return ScreenshotCandidate(uri, name, timestamp)
                }
            }
        }
        return null
    }

    private fun hasImageReadPermission(): Boolean {
        val permission = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Manifest.permission.READ_MEDIA_IMAGES
            else -> Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val hasFull = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        val hasSelected = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
            ) == PackageManager.PERMISSION_GRANTED
        return hasFull || hasSelected
    }

    companion object {
        const val RECENT_WINDOW_MILLIS = 5 * 60 * 1000L
        private const val MAX_ROWS_TO_SCAN = 20

        fun isRecent(candidateMillis: Long, nowMillis: Long): Boolean =
            candidateMillis in (nowMillis - RECENT_WINDOW_MILLIS)..(nowMillis + 5_000L)

        fun isScreenshotName(displayName: String, path: String): Boolean {
            val text = "$displayName $path".lowercase()
            return "screenshot" in text ||
                "screenshots" in text ||
                "截屏" in text ||
                "截图" in text
        }
    }
}
