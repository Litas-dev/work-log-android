package com.worklog.app.ui

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.worklog.app.R
import com.worklog.app.data.database.JobPhotoEntity
import com.worklog.app.ui.components.SecondaryButton
import com.worklog.app.ui.components.SectionCard
import com.worklog.app.ui.theme.LocalWorkLogColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface PhotoBitmap {
    data object Loading : PhotoBitmap
    data object Missing : PhotoBitmap
    data class Loaded(val bitmap: ImageBitmap) : PhotoBitmap
}

/** Loads a picture file scaled down to about [maxSide] pixels, off the main thread. */
@Composable
private fun rememberPhotoBitmap(file: File?, maxSide: Int): PhotoBitmap {
    val state by produceState<PhotoBitmap>(initialValue = PhotoBitmap.Loading, file, maxSide) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                if (file == null || !file.exists()) return@runCatching PhotoBitmap.Missing
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
                BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.let { PhotoBitmap.Loaded(it.asImageBitmap()) } ?: PhotoBitmap.Missing
            }.getOrDefault(PhotoBitmap.Missing)
        }
    }
    return state
}

/**
 * Before and after photos for a job. Photos are kept in the app's private storage, made
 * smaller to save space, and are not part of the backup file.
 */
@Composable
fun JobPhotosSection(
    vm: WorkLogViewModel,
    jobId: Long,
    onMessage: (String) -> Unit,
) {
    val photos by remember(jobId) { vm.photos(jobId) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val extra = LocalWorkLogColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var openPhotoId by rememberSaveable { mutableStateOf<Long?>(null) }

    fun add(uri: Uri, cleanup: File? = null) {
        busy = true
        scope.launch {
            vm.addPhoto(jobId, uri).onFailure { onMessage(context.getString(R.string.error_photo_failed)) }
            cleanup?.delete()
            busy = false
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val file = cameraPath?.let { File(it) }
        if (saved && file != null && file.length() > 0) {
            add(Uri.fromFile(file), cleanup = file)
        } else {
            file?.delete()
        }
        cameraPath = null
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) add(uri)
    }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.photos_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
        if (photos.isEmpty()) {
            Text(
                text = stringResource(R.string.photos_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = extra.secondaryText,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            Spacer(Modifier.height(8.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(photos, key = { it.id }) { photo ->
                    PhotoThumbnail(
                        file = vm.photoFile(photo),
                        description = stringResource(R.string.photos_open),
                        onClick = { openPhotoId = photo.id },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            SecondaryButton(
                text = stringResource(R.string.photos_take),
                enabled = !busy,
                onClick = {
                    val file = vm.newCameraFile()
                    cameraPath = file.path
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    runCatching { camera.launch(uri) }.onFailure {
                        cameraPath = null
                        onMessage(context.getString(R.string.photos_no_camera))
                    }
                },
                modifier = Modifier.weight(1f),
            )
            SecondaryButton(
                text = stringResource(R.string.photos_pick),
                enabled = !busy,
                onClick = {
                    runCatching {
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = stringResource(R.string.photos_note),
            style = MaterialTheme.typography.bodySmall,
            color = extra.secondaryText,
            modifier = Modifier.padding(top = 6.dp),
        )
    }

    val open = photos.firstOrNull { it.id == openPhotoId }
    if (open != null) {
        PhotoViewer(
            photo = open,
            file = vm.photoFile(open),
            onDismiss = { openPhotoId = null },
            onDelete = {
                openPhotoId = null
                scope.launch { vm.deletePhoto(open.id) }
            },
        )
    }
}

@Composable
private fun PhotoThumbnail(file: File?, description: String, onClick: () -> Unit) {
    val extra = LocalWorkLogColors.current
    val photo = rememberPhotoBitmap(file, 300)
    Box(
        modifier = Modifier
            .size(96.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(extra.neutralContainer)
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        when (photo) {
            is PhotoBitmap.Loaded -> Image(bitmap = photo.bitmap, contentDescription = description, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            PhotoBitmap.Loading -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            PhotoBitmap.Missing -> Icon(Icons.Default.Warning, contentDescription = description, tint = extra.secondaryText)
        }
    }
}

@Composable
private fun PhotoViewer(photo: JobPhotoEntity, file: File?, onDismiss: () -> Unit, onDelete: () -> Unit) {
    val image = rememberPhotoBitmap(file, 1600)
    var confirmDelete by remember(photo.id) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (image) {
                    is PhotoBitmap.Loaded -> Image(bitmap = image.bitmap, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    PhotoBitmap.Loading -> CircularProgressIndicator()
                    PhotoBitmap.Missing -> Icon(Icons.Default.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                ) { Text(stringResource(R.string.action_close)) }
                Button(
                    onClick = { if (confirmDelete) onDelete() else confirmDelete = true },
                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E), contentColor = Color.White),
                ) { Text(stringResource(if (confirmDelete) R.string.photos_delete_confirm else R.string.action_delete)) }
            }
        }
    }
}
