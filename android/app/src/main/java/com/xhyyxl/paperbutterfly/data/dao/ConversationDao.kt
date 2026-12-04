package com.xhyyxl.paperbutterfly.data.dao

import androidx.room.*
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE characterId IS NULL ORDER BY updatedAt DESC")
    fun getRegularConversationsFlow(): Flow<List<ConversationEntity>>

    @Query("""
        SELECT profile.* FROM character_profiles AS profile
        LEFT JOIN conversations AS chat ON chat.id = profile.id
        ORDER BY COALESCE(chat.updatedAt, profile.createdAt) DESC
    """)
    fun getCharactersFlow(): Flow<List<CharacterProfileEntity>>

    @Query("SELECT * FROM character_profiles WHERE id = :id")
    suspend fun getCharacter(id: String): CharacterProfileEntity?

    @Query("SELECT * FROM character_profiles WHERE id = (SELECT characterId FROM conversations WHERE id = :conversationId)")
    fun getCharacterForConversationFlow(conversationId: String): Flow<CharacterProfileEntity?>

    @Insert
    suspend fun insertCharacter(profile: CharacterProfileEntity)

    @Update
    suspend fun updateCharacter(profile: CharacterProfileEntity)

    @Query("DELETE FROM character_profiles WHERE id = :id")
    suspend fun deleteCharacter(id: String)

    @Query("SELECT id FROM conversations WHERE characterId = :characterId")
    suspend fun getCharacterConversationIds(characterId: String): List<String>

    @Query("SELECT * FROM conversations ORDER BY updatedAt DESC")
    suspend fun getAllConversations(): List<ConversationEntity>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun getConversationById(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun getConversationByIdFlow(id: String): Flow<ConversationEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertConversation(conversation: ConversationEntity)

    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Delete
    suspend fun deleteConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversationById(id: String)

    @Query("UPDATE conversations SET updatedAt = :timestamp WHERE id = :conversationId")
    suspend fun touchConversation(conversationId: String, timestamp: Long = System.currentTimeMillis())
}
