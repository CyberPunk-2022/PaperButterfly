package com.xhyyxl.paperbutterfly.data.database

import androidx.sqlite.db.SupportSQLiteDatabase
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.domain.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

private val legacyJson = Json { ignoreUnknownKeys = true }

/** Room runs the whole migration in a transaction. A failed conversion must leave v7 intact. */
internal fun migrateMessages(db: SupportSQLiteDatabase) {
    db.query("SELECT * FROM messages ORDER BY conversationId, createdAt, rowid").use { cursor ->
        fun field(name: String): String? = cursor.getString(cursor.getColumnIndexOrThrow(name))
        var chat: String? = null
        var seq = 0L
        while (cursor.moveToNext()) {
            val id = checkNotNull(field("conversationId"))
            if (id != chat) {
                chat = id
                seq = 0L
            }
            val message = MessageEntity(
                id = checkNotNull(field("id")), conversationId = id,
                role = checkNotNull(field("role")), text = checkNotNull(field("text")),
                status = checkNotNull(field("status")), parentMessageId = field("parentMessageId"),
                clientRequestId = field("clientRequestId"), executionMode = field("executionMode"),
                errorMessage = field("errorMessage"), modelIdentifier = field("modelIdentifier"),
                imageAttachmentsJson = field("imageAttachmentsJson"), responseDetailsJson = field("responseDetailsJson"),
                createdAt = cursor.getLong(cursor.getColumnIndexOrThrow("createdAt"))
            )
            for (row in message.migrationRows(seq + 1)) {
                db.execSQL("INSERT INTO turn_events(id,conversationId,seq,kindRawValue,payloadJson,createdAt) VALUES (?,?,?,?,?,?)",
                    arrayOf(row.id, id, row.seq, row.kindRawValue, row.payloadJson, row.createdAt))
                seq = row.seq
            }
        }
    }
}

/** Called in the same Room transaction, before dropping the source table. */
internal fun verifyMigratedMessages(db: SupportSQLiteDatabase) {
    // Both IDs are primary keys. Prove a one-to-one match without counting auxiliary events.
    db.query("""
        SELECT (SELECT COUNT(*) FROM messages) =
               (SELECT COUNT(*) FROM turn_events WHERE kindRawValue IN ('userMessage','agentMessage'))
           AND NOT EXISTS (
               SELECT 1 FROM messages m LEFT JOIN turn_events e ON e.id = m.id
               WHERE e.id IS NULL OR e.conversationId <> m.conversationId OR e.createdAt <> m.createdAt
                  OR e.kindRawValue <> CASE WHEN m.role = 'user' THEN 'userMessage' ELSE 'agentMessage' END
           )
    """.trimIndent()).use {
        check(it.moveToFirst() && it.getInt(0) == 1) { "Chat history migration did not preserve every message" }
    }
}

// Only optional legacy JSON can be recovered locally. Database and required-field errors must roll back.
private inline fun <T> decodeLegacy(read: () -> T): T? = try {
    read()
} catch (_: IllegalArgumentException) {
    null
}

private inline fun <reified T> JsonElement.decodeLegacyValue(): T? =
    decodeLegacy { legacyJson.decodeFromJsonElement<T>(this) }

private fun salvageAttachments(raw: String): List<PersistedMessageImageAttachment> {
    val items = decodeLegacy { legacyJson.parseToJsonElement(raw) } as? JsonArray ?: return emptyList()
    return items.mapNotNull { item ->
        // A broken optional analysis must not take its image with it.
        item.decodeLegacyValue<PersistedMessageImageAttachment>()
            ?: (item as? JsonObject)?.let {
                JsonObject(it - "visionAnalyses").decodeLegacyValue<PersistedMessageImageAttachment>()
            }
    }.filter { it.fileURL.isNotBlank() }
}

private fun salvageDetails(raw: String): ChatResponseDetails? {
    val fields = decodeLegacy { legacyJson.parseToJsonElement(raw) } as? JsonObject ?: return null
    // Decode independently so e.g. one bad source cannot erase a valid submitted video ID.
    val recovered = buildJsonObject {
        for ((key, value) in fields) {
            fun valid(element: JsonElement) =
                JsonObject(mapOf(key to element)).decodeLegacyValue<ChatResponseDetails>() != null
            when {
                valid(value) -> put(key, value)
                value is JsonArray && valid(JsonArray(emptyList())) ->
                    put(key, JsonArray(value.filter { valid(JsonArray(listOf(it))) }))
            }
        }
    }
    return recovered.decodeLegacyValue()
}

private fun MessageEntity.migrationRows(start: Long): List<TurnEventEntity> {
    val user = role == MessageEntity.ROLE_USER
    val raw = (if (user) imageAttachmentsJson else responseDetailsJson)?.takeIf { it.isNotBlank() }
        ?: return toEventRows(start)
    val rows = if (user) {
        val files = decodeLegacy { legacyJson.decodeFromString<List<PersistedMessageImageAttachment>>(raw) }
        if (files != null && files.all { it.fileURL.isNotBlank() }) return eventRows(start, files, null)
        eventRows(start, salvageAttachments(raw), null)
    } else {
        val details = decodeLegacy { legacyJson.decodeFromString<ChatResponseDetails>(raw) }
        if (details != null) return eventRows(start, emptyList(), details)
        eventRows(start, emptyList(), salvageDetails(raw))
    }
    // Kept in the same turn for rewind/deletion. Never rendered, searched or sent to a model.
    val backup = buildJsonObject {
        put("messageId", id)
        put(if (user) "imageAttachmentsJson" else "responseDetailsJson", raw)
    }
    return rows + TurnEventEntity(conversationId = conversationId, seq = start + rows.size,
        kindRawValue = TurnEventKind.legacyMetadata.name, payloadJson = backup.toString(), createdAt = createdAt)
}

internal fun MessageEntity.toEventRows(start: Long): List<TurnEventEntity> = eventRows(
    start,
    imageAttachmentsJson?.takeIf { role == MessageEntity.ROLE_USER && it.isNotBlank() }
        ?.let { legacyJson.decodeFromString<List<PersistedMessageImageAttachment>>(it) } ?: emptyList(),
    responseDetailsJson?.takeIf { role != MessageEntity.ROLE_USER && it.isNotBlank() }
        ?.let { legacyJson.decodeFromString<ChatResponseDetails>(it) }
)

private fun MessageEntity.eventRows(
    start: Long, files: List<PersistedMessageImageAttachment>, details: ChatResponseDetails?
): List<TurnEventEntity> = buildList {
    fun addRow(kind: TurnEventKind, json: String, rowId: String = java.util.UUID.randomUUID().toString()) {
        add(TurnEventEntity(rowId, conversationId, start + size, kind.name, json, createdAt))
    }
    if (role == MessageEntity.ROLE_USER) {
        addRow(TurnEventKind.userMessage, Json.encodeToString(UserMessagePayload(text, clientRequestId, executionMode)), id)
        for (file in files) {
            addRow(TurnEventKind.userAttachment, Json.encodeToString(
                UserAttachmentPayload(file.id, file.fileURL, file.mimeType, file.visionAnalyses)))
        }
    } else {
        val phase = if (executionMode == MessageEntity.EXECUTION_MODE_PROGRESS_REPORT) TurnMessagePhase.commentary
            else TurnMessagePhase.finalAnswer
        val state = TurnMessageStatus.entries.firstOrNull { it.name == status } ?: TurnMessageStatus.interrupted
        val references = details?.let {
            ChatResponseDetails(reasoning = it.reasoning, usedWebSearch = it.usedWebSearch, sources = it.sources,
                queries = it.queries, imageComparison = it.imageComparison, webSearchEnabled = it.webSearchEnabled)
        }?.takeUnless { it == ChatResponseDetails() }
        val payload = AgentMessagePayload(text, phase, state, errorMessage, modelIdentifier,
            clientRequestId, executionMode, parentMessageId, references)
        addRow(TurnEventKind.agentMessage, Json.encodeToString(payload), id)
        details?.activities?.forEach { addRow(it.eventKind, Json.encodeToString(it)) }
        details?.webImages?.forEach { addRow(TurnEventKind.webImage, Json.encodeToString(it)) }
        details?.media?.forEach { addRow(TurnEventKind.createdMedia, Json.encodeToString(it)) }
        details?.videoTask?.let { addRow(TurnEventKind.videoTask, Json.encodeToString(it)) }
        details?.galleryManifest?.let { addRow(TurnEventKind.galleryManifest, Json.encodeToString(it)) }
        details?.executionRecord?.let { addRow(TurnEventKind.executionRecord, Json.encodeToString(it)) }
    }
}
