package com.xhyyxl.paperbutterfly.domain

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 图像分析结果实体，与 iOS 端的 ImageAnalysis 对齐
 */
@Serializable
data class ImageAnalysis(
    val summary: String,
    val visibleText: List<String> = emptyList(),
    val relevantDetails: List<String> = emptyList(),
    val uncertainties: List<String> = emptyList(),
    /** 视觉校验的相关性判断。null 表示无法判断或缺少校验结果。 */
    val relevant: Boolean? = null
)

/**
 * 视觉分析缓存条目，用于持久化缓存，与 iOS 端的 VisionAnalysisCacheEntry 对齐
 */
@Serializable
data class VisionAnalysisCacheEntry(
    val modelProfileID: String,
    val requestFingerprint: String,
    val purpose: String? = null,
    val analysis: ImageAnalysis,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * 持久化的消息图片附件实体，与 iOS 端的 PersistedMessageImageAttachment 对齐
 */
@Serializable
data class PersistedMessageImageAttachment(
    val id: String = UUID.randomUUID().toString(),
    val fileURL: String, // 本地文件路径
    val mimeType: String = "image/jpeg",
    val visionAnalyses: List<VisionAnalysisCacheEntry> = emptyList()
)

/**
 * 草稿状态的图片附件（还未保存到 Message 中）
 */
data class DraftImageAttachment(
    val id: String = UUID.randomUUID().toString(),
    val mimeType: String = "image/jpeg",
    val data: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as DraftImageAttachment

        if (id != other.id) return false
        if (mimeType != other.mimeType) return false
        if (!data.contentEquals(other.data)) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + data.contentHashCode()
        return result
    }
}

/**
 * 对应 iOS 的 ChatRole 与 ChatMessage，在 Kotlin 中我们也有对应的表达
 */
enum class ChatRole(val value: String) {
    SYSTEM("system"),
    USER("user"),
    ASSISTANT("assistant"),
    TOOL("tool")
}

@Serializable
sealed class MessageContent {
    @Serializable
    data class Text(val text: String) : MessageContent()

    @Serializable
    data class Image(val attachment: PersistedMessageImageAttachment) : MessageContent()

    @Serializable
    data class ImageAnalysisContent(val analysis: ImageAnalysis) : MessageContent()
}

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: ChatRole,
    val content: List<MessageContent>,
    val createdAt: Long = System.currentTimeMillis()
)
