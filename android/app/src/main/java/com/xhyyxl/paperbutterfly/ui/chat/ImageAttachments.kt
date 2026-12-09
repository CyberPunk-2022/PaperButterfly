package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.xhyyxl.paperbutterfly.domain.DraftImageAttachment
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import java.io.File

/**
 * 草稿图片条（对应 iOS DraftImageStrip）：
 * 输入框上方的横向缩略图列表，右上角可移除
 */
@Composable
fun DraftImageStrip(
    attachments: List<DraftImageAttachment>,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
    ) {
        items(items = attachments, key = { it.id }) { attachment ->
            Box {
                AsyncImage(
                    model = ImageRequest.Builder(LocalContext.current)
                        .data(attachment.data)
                        .build(),
                    contentDescription = appText("待发送图片"),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(top = 6.dp, end = 6.dp)
                        .size(62.dp)
                        .clip(RoundedCornerShape(14.dp))
                )

                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.65f),
                    onClick = { onRemove(attachment.id) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(20.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = appText("移除图片"),
                        tint = Color.White,
                        modifier = Modifier.padding(4.dp)
                    )
                }
            }
        }
    }
}

/**
 * 消息内图片网格（对应 iOS MessageImageGrid）：
 * 88dp 方图，最多 3 列
 */
@Composable
fun MessageImageGrid(
    attachments: List<PersistedMessageImageAttachment>,
    modifier: Modifier = Modifier
) {
    if (attachments.size == 1) {
        MessageAttachmentThumbnail(attachments.single(), 88.dp, modifier)
        return
    }
    val spacing = 6.dp
    BoxWithConstraints(modifier = modifier) {
        val thumbnailSize = 88.dp.coerceAtMost(maxWidth)
        val fittingColumns = ((maxWidth + spacing) / (thumbnailSize + spacing)).toInt()
        val columns = minOf(attachments.size, 3, fittingColumns).coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            attachments.chunked(columns).forEach { rowItems ->
                Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    rowItems.forEach { attachment ->
                        MessageAttachmentThumbnail(attachment, thumbnailSize)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageAttachmentThumbnail(
    attachment: PersistedMessageImageAttachment,
    size: Dp,
    modifier: Modifier = Modifier
) {
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(File(attachment.fileURL)).build(),
        contentDescription = appText("消息图片"),
        contentScale = ContentScale.Crop,
        modifier = modifier.size(size).clip(RoundedCornerShape(14.dp))
    )
}
