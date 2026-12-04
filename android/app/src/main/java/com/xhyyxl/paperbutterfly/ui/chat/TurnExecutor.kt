package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

internal interface TurnExecutor {
    val mode: String
    suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity)
    fun cancel()
}

internal class TurnProgress(private val messageRepository: MessageRepository) {
    val status = MutableStateFlow<String?>(null)
    val response = MutableStateFlow<LiveChatResponse?>(null)

    fun responseDetailsJson(state: ActivityState): String? {
        val details = response.value?.details?.finishActivities(state)?.takeIf { it.hasSavedDetails }
        return details?.let { Json.encodeToString(ChatResponseDetails.serializer(), it) }
    }

    suspend fun saveInterruptedActivity(id: String, status: String, state: ActivityState, error: String? = null) {
        val message = messageRepository.getMessageById(id) ?: return
        if (message.status == MessageEntity.STATUS_COMPLETED) return
        messageRepository.updateMessage(message.copy(
            status = status,
            errorMessage = error,
            updatedAt = System.currentTimeMillis(),
            responseDetailsJson = responseDetailsJson(state)
        ))
    }
}

private val attachmentJson = Json { ignoreUnknownKeys = true }

internal fun deserializeAttachments(json: String?): List<PersistedMessageImageAttachment> {
    if (json.isNullOrBlank()) return emptyList()
    return runCatching {
        attachmentJson.decodeFromString(
            ListSerializer(PersistedMessageImageAttachment.serializer()),
            json
        )
    }.getOrElse { emptyList() }
}
