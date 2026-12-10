package com.xhyyxl.paperbutterfly.ui.chat

import android.content.Context
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.domain.ChatResponder
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.domain.WebPageReader
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * 一轮对话按意图分派的执行单元。`DirectTurnExecutor` 只负责路由，
 * 各意图的业务逻辑由对应的 Task 承担。与 iOS TurnTask protocol 对齐。
 */
internal interface TurnTask {
    suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity)
}

/**
 * Task 执行时共享的基础设施：外部依赖、UI 状态、辅助方法。
 * 由 `DirectTurnExecutor` 构造并传入各 Task。
 */
internal class TurnTaskEnv(
    val appContext: Context,
    val conversationId: String,
    val messageRepository: MessageRepository,
    val apiKeyStore: ApiKeyStore,
    val chatResponder: ChatResponder,
    val imageUnderstandingPipeline: ImageUnderstandingPipeline,
    val state: ChatUiState,
    val progress: TurnProgress,
    val searchImages: suspend (String, String) -> List<ChatWebImage>,
    val loadSearchPreview: suspend (ChatWebImage) -> ByteArray?,
    val json: Json,
    val webPageReader: WebPageReader,
) {
    fun updateLiveDetails(transform: (ChatResponseDetails) -> ChatResponseDetails) {
        val response = progress.response.value ?: return
        progress.response.value = response.copy(details = transform(response.details))
    }

    companion object {
        fun deserializeAttachments(json: String?): List<PersistedMessageImageAttachment> {
            if (json.isNullOrBlank()) return emptyList()
            return try {
                Json.decodeFromString(ListSerializer(PersistedMessageImageAttachment.serializer()), json)
            } catch (_: Exception) { emptyList() }
        }
    }
}
