package com.example.camera.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ThumbnailUtils
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.exifinterface.media.ExifInterface
import com.example.camera.model.CapturedMediaItem
import com.example.ui.theme.CinemaRed
import com.example.ui.theme.ObsidianCard
import com.example.ui.theme.ObsidianStroke
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.OpticalCyan
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GalleryScreen(
    items: List<CapturedMediaItem>,
    onBack: () -> Unit,
    onDeleteItem: (CapturedMediaItem) -> Unit
) {
    var selectedItem by remember { mutableStateOf<CapturedMediaItem?>(null) }

    BackHandler {
        if (selectedItem != null) {
            selectedItem = null
        } else {
            onBack()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianVoid)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = {
                        if (selectedItem != null) selectedItem = null else onBack()
                    },
                    modifier = Modifier.testTag("gallery_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Kembali",
                        tint = TextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        text = selectedItem?.displayName ?: "Galeri TioLensCam",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = "DCIM/TioLensCam · ${items.size} media",
                        style = MaterialTheme.typography.labelMedium,
                        color = OpticalCyan
                    )
                }
            }
        }

        val current = selectedItem
        if (current != null) {
            MediaDetailViewer(
                item = current,
                onDelete = {
                    onDeleteItem(current)
                    selectedItem = null
                }
            )
        } else if (items.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        tint = OpticalCyan,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Belum ada foto atau video",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Semua hasil tangkapan JPEG 100%, Live Photo, dan Video tersimpan otomatis di DCIM/TioLensCam.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                contentPadding = PaddingValues(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(items, key = { it.uri.toString() }) { item ->
                    GalleryGridTile(
                        item = item,
                        onClick = { selectedItem = item }
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryGridTile(
    item: CapturedMediaItem,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(initialValue = null, item.uri) {
        value = withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(item.uri, Size(320, 320), null).asImageBitmap()
                } else if (item.isVideo) {
                    item.uri.path?.let {
                        @Suppress("DEPRECATION")
                        ThumbnailUtils.createVideoThumbnail(it, MediaStore.Images.Thumbnails.MINI_KIND)?.asImageBitmap()
                    }
                } else {
                    context.contentResolver.openInputStream(item.uri)?.use { stream ->
                        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                        BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
                    }
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(ObsidianCard)
            .border(1.dp, ObsidianStroke, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb!!,
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        if (item.isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ObsidianVoid.copy(alpha = 0.78f))
                    .padding(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Videocam,
                    contentDescription = "Video",
                    tint = OpticalCyan,
                    modifier = Modifier.size(14.dp)
                )
            }
        } else if (item.isLivePhoto) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(ObsidianVoid.copy(alpha = 0.78f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "LIVE",
                    style = MaterialTheme.typography.labelSmall,
                    color = OpticalCyan
                )
            }
        }
    }
}

@Composable
private fun MediaDetailViewer(
    item: CapturedMediaItem,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var playLiveMotion by remember(item.uri) { mutableStateOf(false) }

    val fullBitmap by produceState<ImageBitmap?>(initialValue = null, item.uri) {
        value = if (!item.isVideo) {
            withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(item.uri)?.use { stream ->
                        val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                        BitmapFactory.decodeStream(stream, null, opts)?.asImageBitmap()
                    }
                } catch (_: Exception) {
                    null
                }
            }
        } else {
            null
        }
    }

    val exifSummary by produceState(initialValue = "Memuat info EXIF...", item.uri) {
        value = withContext(Dispatchers.IO) {
            readExifSummary(context, item)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(ObsidianSurface),
            contentAlignment = Alignment.Center
        ) {
            val activeVideoUri = when {
                item.isVideo -> item.uri
                playLiveMotion && item.pairedMotionUri != null -> item.pairedMotionUri
                else -> null
            }

            if (activeVideoUri != null) {
                AndroidView(
                    factory = { ctx ->
                        VideoView(ctx).apply {
                            setVideoURI(activeVideoUri)
                            setOnPreparedListener { mp ->
                                mp.isLooping = playLiveMotion
                                start()
                            }
                            setOnCompletionListener {
                                if (playLiveMotion) playLiveMotion = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            } else if (fullBitmap != null) {
                Image(
                    bitmap = fullBitmap!!,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }

            if (item.isLivePhoto && item.pairedMotionUri != null) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(ObsidianVoid.copy(alpha = 0.85f))
                        .border(1.dp, OpticalCyan, RoundedCornerShape(14.dp))
                        .clickable { playLiveMotion = !playLiveMotion }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (playLiveMotion) Icons.Rounded.MotionPhotosOn else Icons.Rounded.PlayArrow,
                        contentDescription = "Putar Live Photo",
                        tint = OpticalCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (playLiveMotion) "Memutar LIVE" else "Putar LIVE",
                        style = MaterialTheme.typography.labelMedium,
                        color = OpticalCyan
                    )
                }
            }
        }

        // Bottom EXIF + Share / Delete Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = exifSummary,
                    style = MaterialTheme.typography.labelMedium,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                val dateStr = SimpleDateFormat("dd MMM yyyy · HH:mm", Locale.getDefault())
                    .format(Date(item.dateAddedMillis))
                val sizeMb = String.format(Locale.US, "%.2f MB", item.sizeBytes / (1024.0 * 1024.0))
                Text(
                    text = "$dateStr · $sizeMb",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(
                    onClick = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = item.mimeType
                            putExtra(Intent.EXTRA_STREAM, item.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Bagikan Media"))
                    },
                    modifier = Modifier.testTag("gallery_share_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = "Bagikan",
                        tint = OpticalCyan
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("gallery_delete_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Hapus Media",
                        tint = CinemaRed
                    )
                }
            }
        }
    }
}

private fun readExifSummary(context: android.content.Context, item: CapturedMediaItem): String {
    if (item.isVideo) return "Video MP4 · DCIM/TioLensCam"
    return try {
        context.contentResolver.openInputStream(item.uri)?.use { stream ->
            val exif = ExifInterface(stream)
            val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
            val fNum = exif.getAttribute(ExifInterface.TAG_F_NUMBER)
            val exp = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.toDoubleOrNull()
            val expText = if (exp != null && exp > 0.0) {
                if (exp >= 0.35) String.format(Locale.US, "%.1fs", exp) else "1/${(1.0 / exp).toInt()}s"
            } else {
                null
            }
            listOfNotNull(
                fNum?.let { "f/$it" },
                expText,
                iso?.let { "ISO$it" }
            ).ifEmpty { listOf("JPEG 100% · TioLensCam") }.joinToString("  ·  ")
        } ?: "JPEG 100%"
    } catch (_: Exception) {
        "JPEG 100%"
    }
}
