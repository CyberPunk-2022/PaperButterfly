package com.xhyyxl.paperbutterfly.data.entity

import com.xhyyxl.paperbutterfly.localization.AppLanguage

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * 服务商配置实体
 * 对应 iOS 端的 ProviderProfileEntity
 */
@Entity(tableName = "provider_profiles")
data class ProviderProfileEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val providerType: String, // Provider protocol identifier.
    val baseUrl: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * 模型配置实体
 * 对应 iOS 端的 ModelProfileEntity
 */
@Entity(tableName = "model_profiles")
data class ModelProfileEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val providerId: String,
    val displayName: String,
    val modelIdentifier: String,
    val capabilities: Int = CAPABILITY_TEXT_ONLY, // Bitmap: 1=text, 2=vision, 4=streaming, 8=tools
    val temperature: Double? = null,
    val maximumOutputTokens: Int? = null,
    val contextWindowTokens: Int? = null,
    val isDefault: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val CAPABILITY_TEXT_ONLY = 1
        const val CAPABILITY_VISION = 2
        const val CAPABILITY_STREAMING = 4
        const val CAPABILITY_TOOLS = 8
    }

    fun hasVisionCapability(): Boolean = (capabilities and CAPABILITY_VISION) != 0
    fun hasStreamingCapability(): Boolean = (capabilities and CAPABILITY_STREAMING) != 0
    fun hasToolsCapability(): Boolean = (capabilities and CAPABILITY_TOOLS) != 0
}

/**
 * 对话会话实体
 * 对应 iOS 端的 ConversationEntity
 */
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val modelProfileId: String,
    val visionModelProfileId: String? = null,
    val systemPrompt: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val characterId: String? = null
) {
    val allowsGenerativeUI: Boolean get() = characterId == null
}

@Entity(tableName = "character_profiles")
data class CharacterProfileEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val setting: String,
    val greeting: String,
    val scene: String,
    val avatar: ByteArray? = null,
    val background: ByteArray? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val modelProfileId: String? = null,
    val visionModelProfileId: String? = null,
    val behaviorGuidelines: String? = null,
    val storyOutline: String? = null
) {
    val systemPrompt: String
        get() = systemPrompt(AppLanguage.CHINESE)

    fun systemPrompt(language: AppLanguage): String = buildString {
        if (language == AppLanguage.ENGLISH) {
            append("Continue a roleplay conversation as “$name”. Preserve the character’s voice, profile, and story continuity. Use ordinary text or Markdown.")
            append("\n\nCharacter profile\n$setting\n\nOpening scene\n$scene")
            behaviorGuidelines?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n\nAI behavior guidelines\n$it") }
            storyOutline?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append("\n\nStory outline (advance gradually in response to the user's actions)\n$it")
            }
        } else {
            append("你正在与用户进行角色对话。以「$name」的身份继续对话，保持角色的语气、设定和故事连续性。使用普通文本或 Markdown。")
            append("\n\n角色设定\n$setting\n\n故事开场背景\n$scene")
            behaviorGuidelines?.trim()?.takeIf { it.isNotEmpty() }?.let { append("\n\nAI 行为准则\n$it") }
            storyOutline?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append("\n\n故事发展大纲（结合用户行动逐步推进）\n$it")
            }
        }
    }

    val legacyOpeningMessage: String
        get() = if (scene.isBlank()) greeting else {
            scene.lineSequence().joinToString("\n") { "> $it" } + "\n\n" + greeting
        }
}

/**
 * 消息实体（已废弃，仅保留常量供遗留代码编译）。
 * 存储已迁移到 TurnEventEntity 事件流。
 * @deprecated 使用 TurnEventEntity 和 TurnEventKind
 */
@Suppress("DEPRECATION")
data class MessageEntity(
    val id: String = java.util.UUID.randomUUID().toString(),
    val conversationId: String = "",
    val parentMessageId: String? = null,
    val role: String = ROLE_USER,
    val text: String = "",
    val status: String = STATUS_COMPLETED,
    val modelIdentifier: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val errorMessage: String? = null,
    val imageAttachmentsJson: String? = null,
    val responseDetailsJson: String? = null,
    val clientRequestId: String? = null,
    val executionMode: String? = null
) {
    val canRewriteCharacterReply: Boolean
        get() = role == ROLE_ASSISTANT && status == STATUS_COMPLETED && clientRequestId != null && text.isNotBlank()

    companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_SYSTEM = "system"

        const val STATUS_PENDING = "pending"
        const val STATUS_STREAMING = "streaming"
        const val STATUS_COMPLETED = "completed"
        const val STATUS_FAILED = "failed"
        const val STATUS_CANCELLED = "cancelled"
        const val STATUS_INTERRUPTED = "interrupted"
        const val EXECUTION_MODE_PROGRESS_REPORT = "progressReport"
    }
}

/**
 * 对话事件流实体（Room，替代 MessageEntity）。
 */
@androidx.room.Entity(
    tableName = "turn_events",
    indices = [androidx.room.Index(value = ["conversationId", "seq"])]
)
data class TurnEventEntity(
    @androidx.room.PrimaryKey
    val id: String = java.util.UUID.randomUUID().toString(),
    val conversationId: String,
    val seq: Long,
    val kindRawValue: String,
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis()
)
