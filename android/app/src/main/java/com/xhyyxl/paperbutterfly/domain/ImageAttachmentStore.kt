package com.xhyyxl.paperbutterfly.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.util.UUID

object ImageAttachmentStore {
    private const val MAX_REQUEST_EDGE = 1600
    private const val MAX_REQUEST_IMAGE_BYTES = 640 * 1024

    internal fun createdFile(context: Context, media: CreatedMedia, conversationID: String, messageID: String): File? {
        if (runCatching { UUID.fromString(media.id) }.isFailure) return null
        val extension = if (media.kind == CreatedMedia.Kind.IMAGE) "png" else "mp4"
        return File(getAttachmentDirectory(context, conversationID, messageID), "${media.id}.$extension")
    }

    internal fun removeConversationFiles(context: Context, conversationId: String) {
        if (runCatching { UUID.fromString(conversationId) }.isSuccess) {
            File(File(context.filesDir, "MessageAttachments"), conversationId).deleteRecursively()
        }
    }

    internal suspend fun saveCreatedMedia(context: Context, media: CreatedMedia, conversationID: String, messageID: String, bytes: ByteArray? = null) =
        withContext(Dispatchers.IO) {
            val destination = createdFile(context, media, conversationID, messageID)
                ?: throw MediaGenerationClient.Failure("无法保存创作文件。")
            val directory = destination.parentFile ?: error("无法保存创作文件。")
            directory.mkdirs()
            val temporary = File.createTempFile("media-", ".part", directory)
            try {
                if (bytes != null) {
                    temporary.writeBytes(bytes)
                } else {
                    val url = media.remoteUrl?.let(ChatWebImage::secureUrl) ?: return@withContext
                    val connection = url.toURL().openConnection() as HttpURLConnection
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 30_000
                    try {
                        if (connection.responseCode !in 200..299) return@withContext
                        connection.inputStream.use { input ->
                            temporary.outputStream().use { output ->
                                val buffer = ByteArray(32 * 1024)
                                var total = 0
                                while (true) {
                                    ensureActive()
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    total += count
                                    if (total > 150 * 1024 * 1024) return@withContext
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                    } finally {
                        connection.disconnect()
                    }
                }
                ensureActive()
                check(temporary.length() > 0 && temporary.renameTo(destination)) { "无法保存创作文件。" }
            } finally {
                temporary.delete()
            }
        }

    internal fun imageForRequest(file: File): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取需要发送的图片。" }

        val edge = maxOf(bounds.outWidth, bounds.outHeight)
        if (edge <= MAX_REQUEST_EDGE && bounds.outMimeType == "image/jpeg" &&
            file.length() <= MAX_REQUEST_IMAGE_BYTES
        ) {
            return file.readBytes()
        }

        var sample = 1
        while (edge / sample > MAX_REQUEST_EDGE * 2) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = requireNotNull(BitmapFactory.decodeFile(file.path, options)) {
            "无法读取需要发送的图片。"
        }
        var bitmap = decoded
        try {
            val output = ByteArrayOutputStream()
            val qualities = listOf(85, 72, 58)
            for (targetEdge in listOf(MAX_REQUEST_EDGE, 1200, 900, 640, 480)) {
                val currentEdge = maxOf(bitmap.width, bitmap.height)
                if (currentEdge > targetEdge) {
                    val resized = Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width.toLong() * targetEdge / currentEdge).toInt().coerceAtLeast(1),
                        (bitmap.height.toLong() * targetEdge / currentEdge).toInt().coerceAtLeast(1),
                        true
                    )
                    if (resized !== bitmap) bitmap.recycle()
                    bitmap = resized
                }
                for (quality in qualities) {
                    output.reset()
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                        "无法压缩需要发送的图片。"
                    }
                    if (output.size() <= MAX_REQUEST_IMAGE_BYTES) return output.toByteArray()
                }
            }
        } finally {
            bitmap.recycle()
        }
        throw IllegalArgumentException("图片压缩后仍然过大，请缩小后重试。")
    }

    fun makeDraftAttachment(data: ByteArray): DraftImageAttachment {
        val bitmap = BitmapFactory.decodeByteArray(data, 0, data.size)
            ?: throw IllegalArgumentException("无法读取这张图片。")

        val outputStream = ByteArrayOutputStream()
        // 使用 88% JPEG 压缩率，与 iOS 保持一致
        bitmap.compress(Bitmap.CompressFormat.JPEG, 88, outputStream)
        val normalizedData = outputStream.toByteArray()

        return DraftImageAttachment(
            id = UUID.randomUUID().toString(),
            mimeType = "image/jpeg",
            data = normalizedData
        )
    }

    fun persist(
        context: Context,
        attachments: List<DraftImageAttachment>,
        conversationID: String,
        messageID: String
    ): List<PersistedMessageImageAttachment> {
        val directory = getAttachmentDirectory(context, conversationID, messageID)
        if (!directory.exists()) {
            directory.mkdirs()
        }

        return attachments.map { attachment ->
            val file = File(directory, "${attachment.id}.jpg")
            FileOutputStream(file).use { out ->
                out.write(attachment.data)
                out.flush()
            }

            if (!file.exists()) {
                throw IllegalStateException("图片保存失败：${file.name}")
            }

            PersistedMessageImageAttachment(
                id = attachment.id,
                fileURL = file.absolutePath,
                mimeType = attachment.mimeType
            )
        }
    }

    internal fun discardStagedFiles(context: Context, conversationId: String, messageId: String) {
        getAttachmentDirectory(context, conversationId, messageId).deleteRecursively()
    }

    private fun getAttachmentDirectory(
        context: Context,
        conversationID: String,
        messageID: String
    ): File {
        val baseDir = context.filesDir // 使用 files 目录，避免缓存被随便清掉
        return File(File(File(baseDir, "MessageAttachments"), conversationID), messageID)
    }

    /**
     * 从持久化附件加载为草稿附件（用于回溯恢复）
     * 对应 iOS ChatSessionController.makeDraftAttachments
     */
    fun loadDraftAttachment(
        context: Context,
        attachment: PersistedMessageImageAttachment
    ): DraftImageAttachment? {
        val file = File(attachment.fileURL)
        if (!file.exists()) return null

        return runCatching {
            val data = file.readBytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            DraftImageAttachment(
                id = attachment.id,
                mimeType = attachment.mimeType,
                data = data
            )
        }.getOrNull()
    }

    /**
     * 删除附件文件
     * 对应 iOS ChatSessionController.deleteImageFiles
     */
    fun deleteAttachment(context: Context, attachment: PersistedMessageImageAttachment) {
        val file = File(attachment.fileURL)
        if (file.exists()) {
            file.delete()
        }
    }
}
