package com.xhyyxl.paperbutterfly.data.dao

import androidx.room.*
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.repository.SearchCandidate
import com.xhyyxl.paperbutterfly.data.repository.SearchTarget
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

    @Query("""
        SELECT id, title, updatedAt FROM conversations
        WHERE NOT :characters AND characterId IS NULL
        UNION ALL
        SELECT p.id, p.name AS title, COALESCE(MAX(c.updatedAt), p.createdAt) AS updatedAt
        FROM character_profiles p LEFT JOIN conversations c ON c.characterId = p.id
        WHERE :characters GROUP BY p.id
    """)
    suspend fun searchTargets(characters: Boolean): List<SearchTarget>

    @Query("""
        SELECT m.id, COALESCE(c.characterId, c.id) AS targetId, m.conversationId, m.payloadJson AS text,
            m.createdAt,
            CASE WHEN m.kindRawValue = 'userMessage' THEN 'user' ELSE 'assistant' END AS role,
            (c.characterId IS NULL AND m.kindRawValue = 'agentMessage'
                AND (instr(m.payloadJson, :openUIFence) > 0 OR instr(m.payloadJson, :widgetFence) > 0)) AS hasCards
        FROM turn_events m JOIN conversations c ON m.conversationId = c.id
        WHERE (:characters AND c.characterId IS NOT NULL OR NOT :characters AND c.characterId IS NULL)
            AND (:targetId IS NULL OR COALESCE(c.characterId, c.id) = :targetId)
            AND m.kindRawValue IN ('userMessage', 'agentMessage')
            AND (:characters = 0 OR m.kindRawValue <> 'agentMessage' OR m.seq <> (
                SELECT MIN(earliest.seq) FROM turn_events AS earliest
                WHERE earliest.conversationId = m.conversationId
                    AND earliest.kindRawValue IN ('userMessage', 'agentMessage')
            ))
            AND CASE
                WHEN c.characterId IS NULL AND m.kindRawValue = 'agentMessage'
                    AND (instr(m.payloadJson, :openUIFence) > 0 OR instr(m.payloadJson, :widgetFence) > 0) THEN 1
                ELSE m.payloadJson LIKE '%' || :escapedQuery || '%' ESCAPE '\'
            END
        ORDER BY m.createdAt DESC, m.rowid DESC
    """)
    suspend fun searchCandidates(
        characters: Boolean,
        escapedQuery: String,
        openUIFence: String,
        widgetFence: String,
        targetId: String? = null
    ): List<SearchCandidate>

    @Query("SELECT * FROM character_profiles WHERE id = :id")
    suspend fun getCharacter(id: String): CharacterProfileEntity?

    @Query("SELECT * FROM character_profiles WHERE id = :id")
    fun getCharacterFlow(id: String): Flow<CharacterProfileEntity?>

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
