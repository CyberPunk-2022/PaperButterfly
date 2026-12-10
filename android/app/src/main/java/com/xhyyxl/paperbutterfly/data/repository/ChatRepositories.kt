package com.xhyyxl.paperbutterfly.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.xhyyxl.paperbutterfly.data.dao.MessageDao
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * 对话仓储
 */
class ConversationRepository(private val database: AppDatabase) {
    private val conversationDao = database.conversationDao()
    private val turnEventDao = database.turnEventDao()
    private val activeCharacters = ConcurrentHashMap.newKeySet<String>()

    fun reserveCharacterActivity(id: String): Boolean = activeCharacters.add(id)

    fun releaseCharacterActivity(id: String) {
        activeCharacters.remove(id)
    }

    fun getRegularConversationsFlow(): Flow<List<ConversationEntity>> =
        conversationDao.getRegularConversationsFlow()

    fun getCharactersFlow(): Flow<List<CharacterProfileEntity>> =
        conversationDao.getCharactersFlow()

    fun getCharacterFlow(id: String): Flow<CharacterProfileEntity?> = conversationDao.getCharacterFlow(id)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun searchConversations(query: String, characters: Boolean): Flow<List<ConversationSearchResult>> =
        database.invalidationTracker.createFlow("conversations", "character_profiles", "turn_events").mapLatest {
            val (targets, candidates) = database.withTransaction {
                conversationDao.searchTargets(characters) to conversationDao.searchCandidates(
                    characters, escapeSearchQuery(query), openUISearchFence, widgetSearchFence
                )
            }
            withContext(Dispatchers.Default) {
                collectSearchResults(ConversationSearchMatcher(query), targets, candidates)
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun searchMessages(query: String, targetId: String, characters: Boolean): Flow<List<ConversationMessageMatch>> {
        if (query.isEmpty()) return flowOf(emptyList())
        return database.invalidationTracker.createFlow("conversations", "turn_events").mapLatest {
            val candidates = conversationDao.searchCandidates(
                characters, escapeSearchQuery(query), openUISearchFence, widgetSearchFence, targetId
            )
            withContext(Dispatchers.Default) {
                collectMessageMatches(ConversationSearchMatcher(query), candidates)
            }
        }
    }

    fun getCharacterForConversationFlow(id: String): Flow<CharacterProfileEntity?> =
        conversationDao.getCharacterForConversationFlow(id)

    suspend fun insertCharacter(profile: CharacterProfileEntity) = conversationDao.insertCharacter(profile)

    suspend fun deleteCharacter(id: String, context: Context) {
        check(reserveCharacterActivity(id)) { "请先停止这个角色的回复，再删除角色。" }
        try {
            val conversationIds = database.withTransaction {
                val ids = conversationDao.getCharacterConversationIds(id).toSet() + id
                for (conversationId in ids) {
                    turnEventDao.deleteAll(conversationId)
                    conversationDao.deleteConversationById(conversationId)
                }
                conversationDao.deleteCharacter(id)
                ids
            }
            withContext(NonCancellable + Dispatchers.IO) {
                conversationIds.forEach { ImageAttachmentStore.removeConversationFiles(context, it) }
            }
        } finally {
            releaseCharacterActivity(id)
        }
    }

    suspend fun rewriteCharacterReply(conversationId: String, messageId: String, text: String) {
        val characterId = checkNotNull(conversationDao.getConversationById(conversationId)?.characterId) {
            "找不到角色对话。"
        }
        check(reserveCharacterActivity(characterId)) { "请先停止这个角色的回复，再改写消息。" }
        try {
            database.withTransaction {
                // 更新事件流中的 agentMessage 事件
                val event = turnEventDao.eventsByKind(conversationId, "agentMessage")
                    .firstOrNull { it.id == messageId }
                check(event != null && text.isNotBlank()) { "这条回复当前无法改写。" }
                // 更新 payloadJson 里的 text 字段（简单字符串替换，保持其他字段不变）
                val updatedPayload = event.payloadJson.replace(
                    Regex(""""text"\s*:\s*"[^"]*"""")
                ) { """"text":"${text.replace("\\", "\\\\").replace("\"", "\\\"")}"""" }
                turnEventDao.insert(event.copy(payloadJson = updatedPayload))
                conversationDao.touchConversation(conversationId)
            }
        } finally {
            releaseCharacterActivity(characterId)
        }
    }

    suspend fun updateCharacter(profile: CharacterProfileEntity) = database.withTransaction {
        val original = checkNotNull(conversationDao.getCharacter(profile.id)) { "找不到角色。" }
        conversationDao.getConversationById(profile.id)?.let { existing ->
            updateCharacterOpening(original, untouchedGreeting = profile.greeting)
            conversationDao.updateConversation(existing.copy(
                title = profile.name,
                modelProfileId = profile.modelProfileId ?: existing.modelProfileId,
                visionModelProfileId = profile.visionModelProfileId,
                systemPrompt = profile.systemPrompt
            ))
        }
        conversationDao.updateCharacter(profile)
    }

    suspend fun openCharacterConversation(id: String, modelId: String, availableModelIds: Set<String>): String =
        database.withTransaction {
            val profile = checkNotNull(conversationDao.getCharacter(id)) { "找不到角色。" }
            val existing = conversationDao.getConversationById(id)
            val boundModel = profile.modelProfileId ?: existing?.modelProfileId ?: modelId
            check(boundModel in availableModelIds) { "角色绑定的模型不可用，请编辑角色并选择模型。" }
            if (existing != null) {
                updateCharacterOpening(profile)
            } else {
                conversationDao.insertConversation(
                    ConversationEntity(
                        id = id, title = profile.name, modelProfileId = boundModel,
                        visionModelProfileId = profile.visionModelProfileId,
                        systemPrompt = profile.systemPrompt, characterId = id
                    )
                )
                // 角色开场白写入事件流
                val escapedGreeting = profile.greeting.replace("\\", "\\\\").replace("\"", "\\\"")
                val greetingPayload = """{"text":"$escapedGreeting","phase":"finalAnswer","status":"completed"}"""
                val seq = turnEventDao.nextSeq(id)
                turnEventDao.insert(com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity(
                    conversationId = id, seq = seq, kindRawValue = "agentMessage", payloadJson = greetingPayload
                ))
            }
            if (profile.modelProfileId == null) {
                conversationDao.updateCharacter(profile.copy(modelProfileId = boundModel,
                    visionModelProfileId = existing?.visionModelProfileId ?: profile.visionModelProfileId))
            }
            id
        }

    private suspend fun updateCharacterOpening(profile: CharacterProfileEntity, untouchedGreeting: String? = null) {
        val events = turnEventDao.eventsByKind(profile.id, "agentMessage")
        val firstEvent = events.firstOrNull() ?: return
        // 只更新没有 clientRequestId（开场白）的第一条事件
        val payloadStr = firstEvent.payloadJson
        // 简单检查：开场白事件的 payloadJson 应该不含 clientRequestId 字段
        if (payloadStr.contains("\"clientRequestId\"")) return

        val currentText = Regex(""""text"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(payloadStr)?.groupValues?.get(1) ?: return
        val updated = when {
            events.size == 1 && untouchedGreeting != null -> untouchedGreeting
            currentText == profile.legacyOpeningMessage -> profile.greeting
            else -> currentText
        }
        if (updated != currentText) {
            val escaped = updated.replace("\\", "\\\\").replace("\"", "\\\"")
            val newPayload = payloadStr.replace(
                Regex(""""text"\s*:\s*"(?:[^"\\]|\\.)*"""")
            ) { """"text":"$escaped"""" }
            turnEventDao.insert(firstEvent.copy(payloadJson = newPayload))
        }
    }

    suspend fun getAllConversations(): List<ConversationEntity> =
        conversationDao.getAllConversations()

    fun getConversationByIdFlow(id: String): Flow<ConversationEntity?> =
        conversationDao.getConversationByIdFlow(id)

    suspend fun getConversationById(id: String): ConversationEntity? =
        conversationDao.getConversationById(id)

    suspend fun insertConversation(conversation: ConversationEntity) =
        conversationDao.insertConversation(conversation)

    suspend fun updateConversation(conversation: ConversationEntity) {
        conversationDao.updateConversation(
            conversation.copy(updatedAt = System.currentTimeMillis())
        )
    }

    suspend fun deleteConversation(conversation: ConversationEntity) =
        deleteConversationById(conversation.id)

    suspend fun deleteConversationById(id: String) = database.withTransaction {
        turnEventDao.deleteAll(id)
        conversationDao.deleteConversationById(id)
    }

    suspend fun saveConversationTitle(id: String, title: String, draft: ConversationEntity? = null) = database.withTransaction {
        val conversation = getOrInsertConversation(id, draft)
        updateConversation(conversation.copy(title = title))
    }

    /** 已废弃：事件流重构后 turn 写入由 ChatViewModel / DirectTurnExecutor 通过 TurnEventRepository 完成 */
    @Suppress("DEPRECATION")
    suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity, draft: ConversationEntity? = null) = database.withTransaction {
        // 迁移到事件流后这个方法不再写入消息，只更新会话标题
        val conversation = getOrInsertConversation(user.conversationId, draft)
        val title = if (conversation.characterId == null && conversation.title == "新对话" && user.text.isNotEmpty()) {
            user.text.take(20)
        } else conversation.title
        conversationDao.updateConversation(conversation.copy(title = title, updatedAt = System.currentTimeMillis()))
    }

    private suspend fun getOrInsertConversation(id: String, draft: ConversationEntity?): ConversationEntity {
        conversationDao.getConversationById(id)?.let { return it }
        val newConversation = checkNotNull(draft?.takeIf { it.id == id && it.characterId == null }) { "找不到对话。" }
        conversationDao.insertConversation(newConversation)
        return newConversation
    }

    suspend fun touchConversation(conversationId: String) =
        conversationDao.touchConversation(conversationId)
}

/**
 * 消息仓储
 */
class MessageRepository(private val dao: MessageDao) {
    fun getLatestCharacterMessagePreviewFlow(conversationId: String): Flow<String?> =
        dao.getLatestCharacterMessagePreviewFlow(conversationId)

    fun getMessagesByConversationFlow(conversationId: String): Flow<List<MessageEntity>> =
        dao.getMessagesByConversationFlow(conversationId)

    suspend fun getMessagesByConversation(conversationId: String): List<MessageEntity> =
        dao.getMessagesByConversation(conversationId)

    suspend fun getMessageById(id: String): MessageEntity? = dao.getMessageById(id)

    suspend fun getChildMessages(parentId: String): List<MessageEntity> =
        dao.getChildMessages(parentId)

    suspend fun insertMessage(message: MessageEntity): Long = dao.insertMessage(message)

    suspend fun updateMessage(message: MessageEntity) = dao.updateMessage(message)

    suspend fun deleteMessage(message: MessageEntity) = dao.deleteMessage(message)

    suspend fun deleteMessageById(id: String) = dao.deleteMessageById(id)

    suspend fun updateMessageStatus(messageId: String, status: String) =
        dao.updateMessageStatus(messageId, status)

    suspend fun updateMessageText(messageId: String, text: String) =
        dao.updateMessageText(messageId, text)

    suspend fun updateMessageError(messageId: String, status: String, error: String) =
        dao.updateMessageError(messageId, status, error)
}

/**
 * 事件流仓储 — 替代 MessageRepository。
 * 对应 iOS TurnEventStore。
 */
class TurnEventRepository(private val dao: com.xhyyxl.paperbutterfly.data.dao.TurnEventDao) {
    fun eventsFlow(conversationId: String) = dao.eventsFlow(conversationId)
    suspend fun events(conversationId: String) = dao.events(conversationId)
    suspend fun eventsByKind(conversationId: String, kind: com.xhyyxl.paperbutterfly.domain.TurnEventKind) =
        dao.eventsByKind(conversationId, kind.name)
    suspend fun nextSeq(conversationId: String) = dao.nextSeq(conversationId)

    suspend fun append(event: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity): Long = dao.insert(event)
    suspend fun replaceLatest(event: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity) = dao.replaceLatest(event)
    suspend fun deleteAll(conversationId: String) = dao.deleteAll(conversationId)
    suspend fun deleteById(id: String) = dao.deleteById(id)

    /** 便利：直接追加 payload */
    suspend fun append(
        conversationId: String,
        kind: com.xhyyxl.paperbutterfly.domain.TurnEventKind,
        payloadJson: String
    ): com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity {
        val seq = nextSeq(conversationId)
        val entity = com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity(
            conversationId = conversationId, seq = seq,
            kindRawValue = kind.name, payloadJson = payloadJson
        )
        dao.insert(entity)
        return entity
    }
}
