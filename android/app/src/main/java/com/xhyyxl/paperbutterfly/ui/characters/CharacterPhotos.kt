package com.xhyyxl.paperbutterfly.ui.characters

import com.xhyyxl.paperbutterfly.localization.appText
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorBar
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorSheet
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_PHOTO_SIDE = 1600
private const val MAX_PHOTO_BYTES = 750_000
private const val AVATAR_SIDE = 512

internal fun readCharacterPhoto(resolver: ContentResolver, uri: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = MAX_PHOTO_SIDE.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1) {
                decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
            }
        }
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (max(options.outWidth, options.outHeight) / options.inSampleSize > MAX_PHOTO_SIDE * 2) {
        options.inSampleSize *= 2
    }
    val bitmap = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
    val orientation = runCatching {
        resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
    }.getOrNull()
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
    }
    val scale = (MAX_PHOTO_SIDE.toFloat() / max(bitmap.width, bitmap.height)).coerceAtMost(1f)
    matrix.postScale(scale, scale)
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

internal fun encodeCharacterPhoto(bitmap: Bitmap): ByteArray {
    val output = ByteArrayOutputStream()
    var quality = 88
    do {
        output.reset()
        check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output))
        quality -= 12
    } while (output.size() > MAX_PHOTO_BYTES && quality >= 16)
    check(output.size() <= MAX_PHOTO_BYTES) { appText("照片压缩后仍然太大。") }
    return output.toByteArray()
}

@Composable
internal fun CharacterAvatar(
    name: String,
    bytes: ByteArray?,
    size: Dp,
    placeholderBackground: Color = MaterialTheme.colorScheme.secondaryContainer,
    placeholderForeground: Color = MaterialTheme.colorScheme.onSecondaryContainer
) {
    Box(
        Modifier.size(size).clip(CircleShape).background(placeholderBackground),
        contentAlignment = Alignment.Center
    ) {
        if (bytes == null) {
            Text(
                text = name.trim().take(1).ifBlank { "＋" },
                style = if (size >= 40.dp) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                color = placeholderForeground
            )
        } else {
            CharacterPhoto(bytes, null, Modifier.fillMaxSize(), ContentScale.Crop)
        }
    }
}

@Composable
internal fun CharacterPhoto(bytes: ByteArray?, label: String?, modifier: Modifier, scale: ContentScale) {
    val image = remember(bytes) {
        bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }
    }
    if (image != null) Image(image, label, modifier, contentScale = scale)
}

@Composable
internal fun AvatarCropDialog(bitmap: Bitmap, onDismiss: () -> Unit, onSave: (ByteArray) -> Unit) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    AppEditorSheet(onDismiss = onDismiss) {
        AppEditorBar(
            title = appText("裁剪头像"), onCancel = onDismiss, confirmLabel = appText("使用头像"),
            onConfirm = {
                val side = AVATAR_SIDE.toFloat()
                val cropped = Bitmap.createBitmap(AVATAR_SIDE, AVATAR_SIDE, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = android.graphics.Canvas(cropped)
                    canvas.drawColor(android.graphics.Color.WHITE)
                    canvas.drawBitmap(bitmap, null, cropBounds(side, bitmap, zoom, offset * side),
                        Paint(Paint.FILTER_BITMAP_FLAG))
                    onSave(encodeCharacterPhoto(cropped))
                } finally {
                    cropped.recycle()
                }
            }
        )
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            val side = minOf(maxWidth, (maxHeight - 120.dp).coerceAtLeast(1.dp), 320.dp)
            val pixels = with(LocalDensity.current) { side.toPx() }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Canvas(
                    Modifier.size(side).clip(CircleShape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .semantics { contentDescription = appText("圆形头像裁剪区域") }
                        .pointerInput(bitmap, pixels) {
                            detectTransformGestures { _, pan, pinch, _ ->
                                zoom = (zoom * pinch).coerceIn(1f, 5f)
                                offset = constrainOffset(1f, bitmap, zoom, offset + pan / pixels)
                            }
                        }
                ) {
                    val bounds = cropBounds(size.width, bitmap, zoom, offset * size.width)
                    drawImage(
                        image,
                        dstOffset = IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt()),
                        dstSize = IntSize(bounds.width().roundToInt(), bounds.height().roundToInt())
                    )
                }
                Slider(
                    value = zoom,
                    onValueChange = {
                        zoom = it
                        offset = constrainOffset(1f, bitmap, zoom, offset)
                    },
                    valueRange = 1f..5f,
                    modifier = Modifier.width(side).semantics { contentDescription = appText("缩放头像") }
                )
                Text(
                    appText("拖动并缩放照片，圆内内容会显示为头像。"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun constrainOffset(side: Float, bitmap: Bitmap, zoom: Float, offset: Offset): Offset {
    val scale = max(side / bitmap.width, side / bitmap.height) * zoom
    val x = max(0f, (bitmap.width * scale - side) / 2)
    val y = max(0f, (bitmap.height * scale - side) / 2)
    return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
}

private fun cropBounds(side: Float, bitmap: Bitmap, zoom: Float, offset: Offset): RectF {
    val scale = max(side / bitmap.width, side / bitmap.height) * zoom
    val placement = constrainOffset(side, bitmap, zoom, offset)
    val width = bitmap.width * scale
    val height = bitmap.height * scale
    val left = (side - width) / 2 + placement.x
    val top = (side - height) / 2 + placement.y
    return RectF(left, top, left + width, top + height)
}
