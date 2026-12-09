package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun GeneratedImageCard(media: CreatedMedia, conversationId: String, messageId: String, url: Uri) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var failed by remember(url) { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var pendingExport by remember { mutableStateOf<GeneratedImageFile?>(null) }
    val saveDocument = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val image = pendingExport
        val destination = result.data?.data
        pendingExport = null
        if (result.resultCode == Activity.RESULT_OK && image != null && destination != null) {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { copyImage(context, image.file, destination) }
                    Toast.makeText(context, appText("图片已保存。"), Toast.LENGTH_SHORT).show()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Toast.makeText(context, appText("保存图片失败。"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun perform(share: Boolean) {
        menu = false
        scope.launch {
            try {
                val image = resolveImageFile(context, media, conversationId, messageId)
                if (share) {
                    val sharedFile = withContext(Dispatchers.IO) {
                        val directory = File(context.cacheDir, "shared-images").apply { mkdirs() }
                        image.file.copyTo(File.createTempFile("PaperButterfly-", ".${image.extension}", directory), overwrite = true)
                    }
                    val shared = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", sharedFile)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = image.mimeType
                        putExtra(Intent.EXTRA_STREAM, shared)
                        clipData = ClipData.newUri(context.contentResolver, appText("图片"), shared)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, appText("分享图片")))
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saveToGallery(context, image)
                    Toast.makeText(context, appText("图片已保存到相册。"), Toast.LENGTH_SHORT).show()
                } else {
                    pendingExport = image
                    saveDocument.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = image.mimeType
                        putExtra(Intent.EXTRA_TITLE, image.name)
                    })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Toast.makeText(context, if (share) appText("分享图片失败。") else appText("保存图片失败。"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    if (failed) {
        Text(appText("图片暂时无法打开"))
        return
    }
    Box {
        AsyncImage(
            model = url,
            contentDescription = appText("生成的图片"),
            modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp).clip(RoundedCornerShape(12.dp))
                .combinedClickable(role = Role.Button, onClickLabel = appText("查看大图"), onLongClickLabel = appText("保存或分享图片"),
                    onClick = { expanded = true }, onLongClick = { menu = true }),
            onError = { failed = true }
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(appText("保存图片")) }, onClick = { perform(share = false) })
            DropdownMenuItem(text = { Text(appText("分享图片")) }, onClick = { perform(share = true) })
        }
    }
    if (expanded) GeneratedImagePreview(url, onDismiss = { expanded = false })
}

@Composable
private fun GeneratedImagePreview(url: Uri, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val image = remember(context, url) { ImageRequest.Builder(context).data(url).size(4096).build() }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var size by remember { mutableStateOf(IntSize.Zero) }
        var zoom by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { amount, pan, _ ->
            zoom = (zoom * amount).coerceIn(1f, 5f)
            val x = (size.width * (zoom - 1)) / 2f
            val y = (size.height * (zoom - 1)) / 2f
            offset = Offset((offset.x + pan.x).coerceIn(-x, x), (offset.y + pan.y).coerceIn(-y, y))
        }
        Box(modifier = Modifier.fillMaxSize().clipToBounds().background(Color.Black)) {
            AsyncImage(
                model = image, contentDescription = appText("大图预览"), contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().onSizeChanged { size = it }.transformable(transform)
                    .pointerInput(url) { detectTapGestures(onDoubleTap = { zoom = if (zoom > 1f) 1f else 2.5f; offset = Offset.Zero }) }
                    .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y }
            )
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
                Icon(Icons.Default.Close, appText("关闭大图"), tint = Color.White)
            }
        }
    }
}

private data class GeneratedImageFile(val file: File, val mimeType: String, val extension: String) {
    val name: String get() = "PaperButterfly-${file.nameWithoutExtension}.$extension"
}

private suspend fun resolveImageFile(context: Context, media: CreatedMedia, conversationId: String, messageId: String): GeneratedImageFile =
    withContext(Dispatchers.IO) {
        val file = requireNotNull(ImageAttachmentStore.createdFile(context, media, conversationId, messageId))
        if (!file.isFile) ImageAttachmentStore.saveCreatedMedia(context, media, conversationId, messageId)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val mime = requireNotNull(bounds.outMimeType)
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: file.extension
        GeneratedImageFile(file, mime, extension)
    }

private suspend fun saveToGallery(context: Context, image: GeneratedImageFile) = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, image.name)
        put(MediaStore.Images.Media.MIME_TYPE, image.mimeType)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PaperButterfly")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val destination = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
    try {
        copyImage(context, image.file, destination)
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(destination, values, null, null)
    } catch (error: Exception) {
        resolver.delete(destination, null, null)
        throw error
    }
}

private fun copyImage(context: Context, file: File, destination: Uri) {
    requireNotNull(context.contentResolver.openOutputStream(destination)).use { output ->
        file.inputStream().use { it.copyTo(output) }
    }
}
