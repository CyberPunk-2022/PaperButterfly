package com.xhyyxl.paperbutterfly.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import kotlinx.coroutines.flow.Flow

/**
 * 对话事件流 DAO。
 * 对应 iOS TurnEventStore，是 MessageDao 的完全替代。
 */
@Dao
interface TurnEventDao {
    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId ORDER BY seq ASC")
    fun eventsFlow(conversationId: String): Flow<List<TurnEventEntity>>

    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId ORDER BY seq ASC")
    suspend fun events(conversationId: String): List<TurnEventEntity>

    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId AND kindRawValue = :kind ORDER BY seq ASC")
    suspend fun eventsByKind(conversationId: String, kind: String): List<TurnEventEntity>

    @Query("SELECT COALESCE(MAX(seq), 0) + 1 FROM turn_events WHERE conversationId = :conversationId")
    suspend fun nextSeq(conversationId: String): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: TurnEventEntity): Long

    @Query("DELETE FROM turn_events WHERE conversationId = :conversationId AND kindRawValue = :kind")
    suspend fun deleteByKind(conversationId: String, kind: String)

    @Transaction
    suspend fun replaceLatest(event: TurnEventEntity) {
        deleteByKind(event.conversationId, event.kindRawValue)
        insert(event)
    }

    @Query("DELETE FROM turn_events WHERE conversationId = :conversationId")
    suspend fun deleteAll(conversationId: String)

    @Query("DELETE FROM turn_events WHERE id = :id")
    suspend fun deleteById(id: String)
}
