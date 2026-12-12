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
 * 对应 iOS TurnEventStore。
 */
@Dao
interface TurnEventDao {
    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId ORDER BY seq ASC")
    fun eventsFlow(conversationId: String): Flow<List<TurnEventEntity>>

    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId ORDER BY seq ASC")
    suspend fun events(conversationId: String): List<TurnEventEntity>

    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId AND kindRawValue = :kind ORDER BY seq ASC")
    suspend fun eventsByKind(conversationId: String, kind: String): List<TurnEventEntity>

    @Query("SELECT MIN(seq) FROM turn_events WHERE conversationId = :conversationId AND kindRawValue = 'userMessage'")
    suspend fun firstUserSequence(conversationId: String): Long?

    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId AND kindRawValue = 'agentMessage' AND seq < :before ORDER BY seq")
    suspend fun openingCandidates(conversationId: String, before: Long): List<TurnEventEntity>

    @Query("SELECT COALESCE(MAX(seq), 0) + 1 FROM turn_events WHERE conversationId = :conversationId")
    suspend fun nextSeq(conversationId: String): Long

    @Query("""SELECT * FROM turn_events WHERE conversationId = :chat AND kindRawValue = 'userAttachment'
        AND seq > :after AND seq < COALESCE((SELECT MIN(seq) FROM turn_events
        WHERE conversationId = :chat AND kindRawValue = 'userMessage' AND seq > :after), 9223372036854775807)
        ORDER BY seq""")
    suspend fun attachments(chat: String, after: Long): List<TurnEventEntity>

    @Query("""SELECT EXISTS(SELECT 1 FROM turn_events WHERE kindRawValue = 'agentMessage'
        AND instr(payloadJson, '"clientRequestId":"' || :id || '"') > 0)""")
    suspend fun hasRequest(id: String): Boolean

    @Insert
    suspend fun insertNew(row: TurnEventEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: TurnEventEntity): Long

    @Query("SELECT * FROM turn_events WHERE id = :id")
    suspend fun event(id: String): TurnEventEntity?

    @Query("SELECT MIN(seq) FROM turn_events WHERE conversationId = :chat AND seq > :after AND kindRawValue = 'userMessage'")
    suspend fun nextUser(chat: String, after: Long): Long?

    @Query("UPDATE turn_events SET seq = seq + 1 WHERE conversationId = :chat AND seq >= :fromSeq")
    suspend fun makeRoom(chat: String, fromSeq: Long)

    // A resumed turn can precede newer messages. Never append its output to the newest turn.
    @Transaction
    suspend fun insertInTurn(answerId: String, row: TurnEventEntity): TurnEventEntity {
        val anchor = checkNotNull(event(answerId))
        check(anchor.conversationId == row.conversationId && anchor.kindRawValue == "agentMessage")
        val next = nextUser(row.conversationId, anchor.seq)
        if (next != null) makeRoom(row.conversationId, next)
        return row.copy(seq = next ?: nextSeq(row.conversationId)).also { insert(it) }
    }

    @Query("""DELETE FROM turn_events WHERE conversationId = :chat AND kindRawValue = 'agentCheckpoint'
        AND seq > :after AND seq < COALESCE((SELECT MIN(seq) FROM turn_events WHERE conversationId = :chat
        AND kindRawValue = 'userMessage' AND seq > :after), 9223372036854775807)""")
    suspend fun deleteCheckpoint(chat: String, after: Long)

    @Transaction
    suspend fun finishAnswer(answer: TurnEventEntity) {
        val current = checkNotNull(event(answer.id))
        check(current.conversationId == answer.conversationId && current.kindRawValue == "agentMessage")
        insert(current.copy(payloadJson = answer.payloadJson))
        deleteCheckpoint(current.conversationId, current.seq)
    }

    @Query("DELETE FROM turn_events WHERE conversationId = :conversationId")
    suspend fun deleteAll(conversationId: String)

    @Query("DELETE FROM turn_events WHERE conversationId = :conversationId AND id IN (:ids)")
    suspend fun deleteEvents(conversationId: String, ids: List<String>): Int

    @Query("DELETE FROM turn_events WHERE id = :id")
    suspend fun deleteById(id: String)
}
