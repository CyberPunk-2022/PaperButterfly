package com.xhyyxl.paperbutterfly.data.repository

import android.content.Context
import com.xhyyxl.paperbutterfly.localization.appText
import androidx.room.withTransaction
import com.xhyyxl.paperbutterfly.data.database.toEventRows
import com.xhyyxl.paperbutterfly.domain.UserAttachmentPayload
import com.xhyyxl.paperbutterfly.domain.UserMessagePayload
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import kotlinx.coroutines.flow.map
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.domain.AgentMessagePayload
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import com.xhyyxl.paperbutterfly.domain.TurnMessageStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

/**
 * 对话仓储
 */
class ConversationRepository(private val database: AppDatabase) {
    private val conversationDao = database.conversationDao()
    private val turnEventDao = database.turnEventDao()
    private val eventJson = Json { ignoreUnknownKeys = true }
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
                val firstUser = turnEventDao.firstUserSequence(conversationId)
                check(event != null && firstUser != null && event.seq > firstUser && text.isNotBlank()) {
                    "这条回复当前无法改写。"
                }
                val payload = eventJson.decodeFromString<AgentMessagePayload>(event.payloadJson)
                check(payload.isFinalAnswer && payload.status == TurnMessageStatus.completed)
                turnEventDao.insert(event.copy(payloadJson = eventJson.encodeToString(payload.copy(text = text))))
                conversationDao.touchConversation(conversationId)
            }
        } finally {
            releaseCharacterActivity(characterId)
        }
    }

    // The answer is the durable receipt. A repeat tap, retry or replay cannot insert a second role.
    suspend fun confirmCharacterDraft(chatId: String, answerId: String, profile: CharacterProfileEntity) {
        database.withTransaction {
            val row = turnEventDao.event(answerId)
            val message = row?.takeIf { it.conversationId == chatId && it.kindRawValue == TurnEventKind.agentMessage.name }
                ?.let { eventJson.decodeFromString<AgentMessagePayload>(it.payloadJson) }
            check(message != null && message.isFinalAnswer && message.status == TurnMessageStatus.completed &&
                message.characterDraft != null && message.createdCharacterId == null) {
                appText("这份角色草稿已失效或已创建。")
            }
            val receipt = message.copy(createdCharacterId = profile.id,
                text = appText("已创建角色「${profile.name}」。", "Created “${profile.name}”."))
            conversationDao.insertCharacter(profile)
            turnEventDao.insert(row.copy(payloadJson = eventJson.encodeToString(receipt)))
        }
    }

    suspend fun updateCharacter(
        profile: CharacterProfileEntity,
        editedConversationId: String = profile.id
    ) = database.withTransaction {
        checkNotNull(conversationDao.getCharacter(profile.id)) { "找不到角色。" }
        for (id in conversationDao.getCharacterConversationIds(profile.id)) {
            val existing = conversationDao.getConversationById(id) ?: continue
            prepareCharacterOpening(existing, profile)
            if (id != editedConversationId && id != profile.id) continue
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
            val conversation = existing ?: ConversationEntity(
                id = id, title = profile.name, modelProfileId = boundModel,
                visionModelProfileId = profile.visionModelProfileId,
                systemPrompt = profile.systemPrompt, characterId = id
            ).also { conversationDao.insertConversation(it) }
            prepareCharacterOpening(conversation, profile)
            if (profile.modelProfileId == null) {
                conversationDao.updateCharacter(profile.copy(modelProfileId = boundModel,
                    visionModelProfileId = existing?.visionModelProfileId ?: profile.visionModelProfileId))
            }
            id
        }

    internal suspend fun prepareCharacterOpening(conversationId: String) = database.withTransaction {
        val conversation = conversationDao.getConversationById(conversationId) ?: return@withTransaction
        val characterId = conversation.characterId ?: return@withTransaction
        val profile = conversationDao.getCharacter(characterId) ?: return@withTransaction
        prepareCharacterOpening(conversation, profile)
    }

    private suspend fun prepareCharacterOpening(
        conversation: ConversationEntity,
        profile: CharacterProfileEntity
    ) {
        val userSequence = turnEventDao.firstUserSequence(conversation.id)
        val opening = turnEventDao.openingCandidates(conversation.id, userSequence ?: Long.MAX_VALUE)
            .firstNotNullOfOrNull { event ->
                val payload = runCatching { eventJson.decodeFromString<AgentMessagePayload>(event.payloadJson) }.getOrNull()
                payload?.takeIf { it.isFinalAnswer && it.status == TurnMessageStatus.completed }
                    ?.let { event to it }
            }
        if (opening == null) {
            // Regular events start at 1. Keep existing event IDs and ordering intact.
            turnEventDao.insert(TurnEventEntity(
                conversationId = conversation.id, seq = 0, kindRawValue = TurnEventKind.agentMessage.name,
                payloadJson = eventJson.encodeToString(AgentMessagePayload(text = profile.greeting)),
                createdAt = conversation.createdAt
            ))
            return
        }
        val (event, payload) = opening
        if (payload.text != profile.greeting) {
            turnEventDao.insert(event.copy(payloadJson = eventJson.encodeToString(payload.copy(text = profile.greeting))))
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

    suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity, draft: ConversationEntity? = null) = database.withTransaction {
        val conversation = getOrInsertConversation(user.conversationId, draft)
        require(assistant.conversationId == user.conversationId)
        val rows = user.toEventRows(turnEventDao.nextSeq(user.conversationId))
        rows.forEach { turnEventDao.insertNew(it) }
        assistant.clientRequestId?.let { id ->
            if (turnEventDao.hasRequest(id)) throw android.database.sqlite.SQLiteConstraintException("duplicate request")
        }
        assistant.toEventRows(rows.last().seq + 1).forEach { turnEventDao.insertNew(it) }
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

    suspend fun rewind(conversationId: String, ids: List<String>) = database.withTransaction {
        // Stay below SQLite's bind limit, and never commit a partially rewound history.
        for (batch in ids.chunked(900)) {
            check(turnEventDao.deleteEvents(conversationId, batch) == batch.size) {
                com.xhyyxl.paperbutterfly.localization.appText("找不到要回溯的消息。")
            }
        }
        conversationDao.touchConversation(conversationId)
    }

    suspend fun touchConversation(conversationId: String) =
        conversationDao.touchConversation(conversationId)
}

/**
 * 消息仓储
 */
interface AttachmentMessages {
    suspend fun getMessageById(id: String): MessageEntity?
    suspend fun updateMessage(message: MessageEntity)
}

/** Local event store shared by chat execution and image analysis. */
class TurnEventRepository(private val dao: com.xhyyxl.paperbutterfly.data.dao.TurnEventDao) : AttachmentMessages {
    private val json = Json { ignoreUnknownKeys = true }

    private suspend fun attachmentRows(user: TurnEventEntity) =
        dao.attachments(user.conversationId, user.seq).map { it to json.decodeFromString<UserAttachmentPayload>(it.payloadJson) }

    override suspend fun getMessageById(id: String): MessageEntity? {
        val user = dao.event(id)?.takeIf { it.kindRawValue == TurnEventKind.userMessage.name } ?: return null
        val files = attachmentRows(user).map { (_, file) ->
            PersistedMessageImageAttachment(file.id, file.fileURL, file.mimeType, file.visionAnalyses)
        }
        return MessageEntity(id = id, conversationId = user.conversationId,
            text = json.decodeFromString<UserMessagePayload>(user.payloadJson).text,
            imageAttachmentsJson = json.encodeToString(files))
    }

    override suspend fun updateMessage(message: MessageEntity) {
        val user = dao.event(message.id)?.takeIf { it.kindRawValue == TurnEventKind.userMessage.name } ?: return
        val files = json.decodeFromString<List<PersistedMessageImageAttachment>>(message.imageAttachmentsJson ?: return)
        for ((row, file) in attachmentRows(user)) {
            val cached = files.firstOrNull { it.id == file.id } ?: continue
            if (file.visionAnalyses != cached.visionAnalyses) {
                dao.insert(row.copy(payloadJson = json.encodeToString(file.copy(visionAnalyses = cached.visionAnalyses))))
            }
        }
    }

    fun getLatestCharacterMessagePreviewFlow(chat: String): Flow<String?> = dao.eventsFlow(chat).map { rows ->
        val first = rows.indexOfFirst { it.kindRawValue == TurnEventKind.userMessage.name }
        if (first == -1) return@map null
        rows.subList(first, rows.size).asReversed().firstNotNullOfOrNull { row ->
            when (row.kindRawValue) {
                "agentMessage" -> json.decodeFromString<AgentMessagePayload>(row.payloadJson)
                    .takeIf { it.isFinalAnswer }?.text?.trim()?.ifEmpty { null }
                "userMessage" -> json.decodeFromString<UserMessagePayload>(row.payloadJson).text.trim().ifEmpty { null }
                "userAttachment" -> com.xhyyxl.paperbutterfly.localization.appText("图片消息")
                else -> null
            }
        }
    }

    suspend fun finishAnswer(answer: TurnEventEntity) = dao.finishAnswer(answer)
    suspend fun insertInTurn(answerId: String, row: TurnEventEntity) = dao.insertInTurn(answerId, row)
    suspend fun event(id: String) = dao.event(id)
    fun eventsFlow(conversationId: String) = dao.eventsFlow(conversationId)
    suspend fun events(conversationId: String) = dao.events(conversationId)
    suspend fun eventsByKind(conversationId: String, kind: com.xhyyxl.paperbutterfly.domain.TurnEventKind) =
        dao.eventsByKind(conversationId, kind.name)
    suspend fun nextSeq(conversationId: String) = dao.nextSeq(conversationId)

    suspend fun append(event: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity): Long = dao.insert(event)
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
