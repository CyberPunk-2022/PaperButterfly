package com.xhyyxl.paperbutterfly.data.dao

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * 消息 DAO（已废弃，仅保留接口供遗留代码编译）。
 * 存储已迁移到 TurnEventDao / TurnEventEntity。
 * @deprecated 使用 TurnEventDao
 */
@Suppress("DEPRECATION")
interface MessageDao {
    fun getMessagesByConversationFlow(conversationId: String): Flow<List<MessageEntity>>
    fun getLatestCharacterMessagePreviewFlow(conversationId: String): Flow<String?>
    suspend fun getFirstTwoMessages(conversationId: String): List<MessageEntity>
    suspend fun getMessagesByConversation(conversationId: String): List<MessageEntity>
    suspend fun getMessageById(id: String): MessageEntity?
    suspend fun getChildMessages(parentId: String): List<MessageEntity>
    suspend fun insertMessage(message: MessageEntity): Long
    suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity)
    suspend fun updateMessage(message: MessageEntity)
    suspend fun deleteMessage(message: MessageEntity)
    suspend fun deleteMessageById(id: String)
    suspend fun updateMessageStatus(messageId: String, status: String)
    suspend fun updateMessageText(messageId: String, text: String)
    suspend fun updateMessageError(messageId: String, status: String, error: String)
}

/** 空实现，用于不再需要消息存储的代码路径 */
class StubMessageDao : MessageDao {
    override fun getMessagesByConversationFlow(conversationId: String) = flowOf(emptyList<MessageEntity>())
    override fun getLatestCharacterMessagePreviewFlow(conversationId: String) = flowOf(null)
    override suspend fun getFirstTwoMessages(conversationId: String) = emptyList<MessageEntity>()
    override suspend fun getMessagesByConversation(conversationId: String) = emptyList<MessageEntity>()
    override suspend fun getMessageById(id: String) = null
    override suspend fun getChildMessages(parentId: String) = emptyList<MessageEntity>()
    override suspend fun insertMessage(message: MessageEntity): Long = -1
    override suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity) {}
    override suspend fun updateMessage(message: MessageEntity) {}
    override suspend fun deleteMessage(message: MessageEntity) {}
    override suspend fun deleteMessageById(id: String) {}
    override suspend fun updateMessageStatus(messageId: String, status: String) {}
    override suspend fun updateMessageText(messageId: String, text: String) {}
    override suspend fun updateMessageError(messageId: String, status: String, error: String) {}
}
