package com.xhyyxl.paperbutterfly.ui.chat

import android.content.Context
import com.xhyyxl.paperbutterfly.domain.ChatResponder
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.domain.WebPageReader
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

// TurnTask interface is defined in ChatTasks.kt

/**
 * Task 执行时共享的基础设施：外部依赖、UI 状态、辅助方法。
 * 由 `DirectTurnExecutor` 构造并传入各 Task。
 */
internal class TurnTaskEnv(
    val appContext: Context,
    val conversationId: String,
    val events: TurnOutput,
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
        val details = transform(response.details)
        progress.response.value = response.copy(details = details)
        if (details != response.details) events.details(details)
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
