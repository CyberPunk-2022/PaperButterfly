package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.TurnMessageStatus
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

internal interface TurnExecutor {
    val mode: String
    suspend fun execute(userMessage: TurnEventEntity, assistantMessage: TurnEventEntity)
    fun cancel()
}

internal class TurnProgress {
    val status = MutableStateFlow<String?>(null)
    val response = MutableStateFlow<LiveChatResponse?>(null)

    fun responseDetailsJson(state: ActivityState): String? {
        val details = response.value?.details?.finishActivities(state)?.takeIf { it.hasSavedDetails }
        return details?.let { Json.encodeToString(ChatResponseDetails.serializer(), it) }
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
