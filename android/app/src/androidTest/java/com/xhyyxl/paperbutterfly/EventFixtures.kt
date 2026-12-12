package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.database.toEventRows
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository
import com.xhyyxl.paperbutterfly.domain.*
import com.xhyyxl.paperbutterfly.ui.chat.compactMap
import com.xhyyxl.paperbutterfly.ui.chat.toMessageEntity
import com.xhyyxl.paperbutterfly.ui.chat.userMessage
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun AppDatabase.eventRepository() = TurnEventRepository(turnEventDao())

internal suspend fun TurnEventRepository.insertMessage(message: MessageEntity) {
    message.toEventRows(nextSeq(message.conversationId)).forEach { append(it) }
}

internal suspend fun TurnEventRepository.updateFixture(message: MessageEntity) {
    val original = checkNotNull(event(message.id))
    message.toEventRows(original.seq).forEach { append(it) }
}

internal suspend fun TurnEventRepository.savedMessage(id: String): MessageEntity? =
    event(id)?.let { getMessagesByConversation(it.conversationId).firstOrNull { row -> row.id == id } }

internal suspend fun TurnEventRepository.getMessagesByConversation(id: String): List<MessageEntity> =
    groupIntoTurns(events(id).compactMap()).flatMap { turn ->
        val details = rebuildChatResponseDetails(turn.agentEvents).takeIf { it.hasSavedDetails }
        listOfNotNull(
            if (turn.userEvent.seq >= 0) turn.userMessage() else null,
            turn.finalAnswer?.toMessageEntity()?.copy(responseDetailsJson = details?.let { Json.encodeToString(it) })
        )
    }
