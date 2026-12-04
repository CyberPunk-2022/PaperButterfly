package com.xhyyxl.paperbutterfly.data.dao

import androidx.room.*
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    fun getMessagesByConversationFlow(conversationId: String): Flow<List<MessageEntity>>

    @Query("""
        SELECT CASE WHEN trim(text, char(9, 10, 13, 32)) != '' THEN trim(text, char(9, 10, 13, 32))
                    ELSE '图片消息' END
        FROM messages
        WHERE conversationId = :conversationId
          AND (role = 'user' OR (role = 'assistant' AND clientRequestId IS NOT NULL))
          AND (trim(text, char(9, 10, 13, 32)) != '' OR imageAttachmentsJson IS NOT NULL)
        ORDER BY createdAt DESC, rowid DESC
        LIMIT 1
    """)
    fun getLatestCharacterMessagePreviewFlow(conversationId: String): Flow<String?>

    @Query("""
        SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC LIMIT 2
    """)
    suspend fun getFirstTwoMessages(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    suspend fun getMessagesByConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getMessageById(id: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE parentMessageId = :parentId ORDER BY createdAt ASC, rowid ASC")
    suspend fun getChildMessages(parentId: String): List<MessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity)

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Delete
    suspend fun deleteMessage(message: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessageById(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteMessagesByConversation(conversationId: String)

    @Query("UPDATE messages SET status = :status, updatedAt = :timestamp WHERE id = :messageId")
    suspend fun updateMessageStatus(
        messageId: String,
        status: String,
        timestamp: Long = System.currentTimeMillis()
    )

    @Query("UPDATE messages SET text = :text, updatedAt = :timestamp WHERE id = :messageId")
    suspend fun updateMessageText(
        messageId: String,
        text: String,
        timestamp: Long = System.currentTimeMillis()
    )

    @Query("UPDATE messages SET status = :status, errorMessage = :error, updatedAt = :timestamp WHERE id = :messageId")
    suspend fun updateMessageError(
        messageId: String,
        status: String,
        error: String,
        timestamp: Long = System.currentTimeMillis()
    )
}
