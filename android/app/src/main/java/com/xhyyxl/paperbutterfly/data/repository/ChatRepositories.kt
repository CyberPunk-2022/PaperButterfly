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
    private val messageDao = database.messageDao()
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
        database.invalidationTracker.createFlow("conversations", "character_profiles", "messages").mapLatest {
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
        return database.invalidationTracker.createFlow("conversations", "messages").mapLatest {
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
                    messageDao.deleteMessagesByConversation(conversationId)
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
                val message = messageDao.getMessageById(messageId)
                check(message?.conversationId == conversationId && message.canRewriteCharacterReply && text.isNotBlank()) {
                    "这条回复当前无法改写。"
                }
                messageDao.updateMessageText(messageId, text)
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
                messageDao.insertMessage(MessageEntity(
                    conversationId = id, role = MessageEntity.ROLE_ASSISTANT, text = profile.greeting
                ))
            }
            if (profile.modelProfileId == null) {
                conversationDao.updateCharacter(profile.copy(modelProfileId = boundModel,
                    visionModelProfileId = existing?.visionModelProfileId ?: profile.visionModelProfileId))
            }
            id
        }

    private suspend fun updateCharacterOpening(profile: CharacterProfileEntity, untouchedGreeting: String? = null) {
        val messages = messageDao.getFirstTwoMessages(profile.id)
        val first = messages.firstOrNull() ?: return
        if (first.role != MessageEntity.ROLE_ASSISTANT || first.status != MessageEntity.STATUS_COMPLETED ||
            first.clientRequestId != null) return

        val updated = when {
            messages.size == 1 && untouchedGreeting != null -> untouchedGreeting
            first.text == profile.legacyOpeningMessage -> profile.greeting
            else -> first.text
        }
        if (updated != first.text) messageDao.updateMessage(first.copy(text = updated))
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
        messageDao.deleteMessagesByConversation(id)
        conversationDao.deleteConversationById(id)
    }

    suspend fun saveConversationTitle(id: String, title: String, draft: ConversationEntity? = null) = database.withTransaction {
        val conversation = getOrInsertConversation(id, draft)
        updateConversation(conversation.copy(title = title))
    }

    suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity, draft: ConversationEntity? = null) = database.withTransaction {
        require(assistant.parentMessageId == user.id && assistant.conversationId == user.conversationId)
        require(assistant.clientRequestId != null && assistant.executionMode != null)
        val conversation = getOrInsertConversation(user.conversationId, draft)
        messageDao.insertTurn(user, assistant)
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
