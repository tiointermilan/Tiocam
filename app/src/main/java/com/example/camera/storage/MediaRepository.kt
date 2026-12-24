package com.example.camera.storage

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.camera.model.CapturedMediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

object MediaRepository {

    suspend fun loadTioLensMedia(context: Context): List<CapturedMediaItem> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            loadViaMediaStore(context)
        } else {
            loadLegacyFiles(context)
        }
    }

    private fun loadViaMediaStore(context: Context): List<CapturedMediaItem> {
        val items = mutableListOf<CapturedMediaItem>()
        val motionMap = mutableMapOf<String, Uri>()

        val videoUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val videoProjection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.MIME_TYPE,
            MediaStore.Video.Media.RELATIVE_PATH
        )
        context.contentResolver.query(
            videoUri,
            videoProjection,
            "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("%DCIM/tiocam%", "%DCIM/TioLensCam%"),
            "${MediaStore.Video.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: continue
                val uri = ContentUris.withAppendedId(videoUri, id)
                if (name.startsWith("TioLive_")) {
                    motionMap[name.substringBeforeLast(".")] = uri
                } else {
                    items.add(
                        CapturedMediaItem(
                            uri = uri,
                            displayName = name,
                            isVideo = true,
                            dateAddedMillis = cursor.getLong(dateCol) * 1000L,
                            sizeBytes = cursor.getLong(sizeCol),
                            mimeType = cursor.getString(mimeCol) ?: "video/mp4"
                        )
                    )
                }
            }
        }

        val imageUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val imageProjection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.RELATIVE_PATH
        )
        context.contentResolver.query(
            imageUri,
            imageProjection,
            "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? OR ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
            arrayOf("%DCIM/tiocam%", "%DCIM/TioLensCam%"),
            "${MediaStore.Images.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val name = cursor.getString(nameCol) ?: continue
                val uri = ContentUris.withAppendedId(imageUri, id)
                val baseKey = name.substringBeforeLast(".")
                val pairedMotion = motionMap[baseKey]
                items.add(
                    CapturedMediaItem(
                        uri = uri,
                        displayName = name,
                        isVideo = false,
                        isLivePhoto = name.startsWith("TioLive_") || pairedMotion != null,
                        pairedMotionUri = pairedMotion,
                        dateAddedMillis = cursor.getLong(dateCol) * 1000L,
                        sizeBytes = cursor.getLong(sizeCol),
                        mimeType = cursor.getString(mimeCol) ?: "image/jpeg"
                    )
                )
            }
        }

        return items.sortedByDescending { it.dateAddedMillis }
    }

    @Suppress("DEPRECATION")
    private fun loadLegacyFiles(context: Context): List<CapturedMediaItem> {
        val dcimRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
        val dirs = listOf(File(dcimRoot, "tiocam"), File(dcimRoot, "TioLensCam")).filter { it.exists() }
        if (dirs.isEmpty()) return emptyList()
        val files = dirs.flatMap { it.listFiles()?.toList().orEmpty() }
        val motionMap = files
            .filter { it.name.startsWith("TioLive_") && it.extension.equals("mp4", true) }
            .associate {
                it.nameWithoutExtension to FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    it
                )
            }

        return files
            .filter {
                it.extension.equals("jpg", true) ||
                    (it.extension.equals("mp4", true) && !it.name.startsWith("TioLive_"))
            }
            .map { file ->
                val isVid = file.extension.equals("mp4", true)
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val paired = if (!isVid) motionMap[file.nameWithoutExtension] else null
                CapturedMediaItem(
                    uri = uri,
                    displayName = file.name,
                    isVideo = isVid,
                    isLivePhoto = file.name.startsWith("TioLive_") || paired != null,
                    pairedMotionUri = paired,
                    dateAddedMillis = file.lastModified(),
                    sizeBytes = file.length(),
                    mimeType = if (isVid) "video/mp4" else "image/jpeg"
                )
            }
            .sortedByDescending { it.dateAddedMillis }
    }

    suspend fun deleteMedia(context: Context, item: CapturedMediaItem): Boolean = withContext(Dispatchers.IO) {
        try {
            if (item.uri.scheme == "content" && !item.uri.authority.orEmpty().endsWith("fileprovider")) {
                context.contentResolver.delete(item.uri, null, null) > 0
            } else {
                val path = item.uri.path ?: return@withContext false
                File(path).delete()
            }
        } catch (_: Exception) {
            false
        }
    }
}
