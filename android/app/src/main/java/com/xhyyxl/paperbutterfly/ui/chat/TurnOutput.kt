package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository
import com.xhyyxl.paperbutterfly.domain.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun TurnView.persistedImages() = attachments.mapNotNull {
    (it.payload as? TurnEventPayload.UserAttachment)?.payload?.let { file ->
        PersistedMessageImageAttachment(file.id, file.fileURL, file.mimeType, file.visionAnalyses)
    }
}

internal fun TurnView.userMessage(): MessageEntity {
    val files = persistedImages()
    return checkNotNull(userEvent.toMessageEntity()).copy(
        imageAttachmentsJson = files.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }
    )
}

internal fun TurnView.historyMessages(): List<MessageEntity> = buildList {
    if (!isOpening) add(userMessage())
    val answer = finalAnswer?.toMessageEntity() ?: return@buildList
    if (answer.status != MessageEntity.STATUS_COMPLETED) return@buildList
    val details = rebuildChatResponseDetails(agentEvents)
    val payload = (finalAnswer?.payload as? TurnEventPayload.AgentMessage)?.payload
    val draft = payload?.characterDraft?.takeIf { payload.createdCharacterId == null }
    add(answer.copy(
        text = answer.text + draft?.historyText.orEmpty(),
        clientRequestId = answer.clientRequestId.takeUnless { isOpening },
        responseDetailsJson = details.takeIf { it.hasSavedDetails }?.let { Json.encodeToString(it) }
    ))
}

/** Serialize non-suspending provider callbacks in arrival order, scoped to this answer. */
internal class TurnOutput(
    private val repository: TurnEventRepository,
    private val answer: TurnEventEntity,
    val history: List<MessageEntity>,
    turn: TurnView
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val original = json.decodeFromString<AgentMessagePayload>(answer.payloadJson)
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val reports = turn.progressMessages.map {
        (it.payload as TurnEventPayload.AgentMessage).payload.text
    }.toMutableSet()
    private val rows = mutableMapOf<String, TurnEventEntity>()
    private val previousEvents = turn.agentEvents
    val restoredDetails = rebuildChatResponseDetails(previousEvents)
    private var lastWrite = 0L
    private var references = original.references
    var characterDraft: CharacterDraft? = null

    suspend fun collectWhile(progress: TurnProgress, run: suspend () -> Unit) = coroutineScope {
        for (event in previousEvents) {
            val key = event.activity?.id?.let { "activity:$it" } ?: when (event.kind) {
                TurnEventKind.agentMessage -> continue
                TurnEventKind.webImage -> (event.payload as TurnEventPayload.WebImage).image.url
                TurnEventKind.createdMedia -> (event.payload as TurnEventPayload.CreatedMedia).media.id
                else -> event.kind.name
            }
            repository.event(event.id.toString())?.let { rows[key] = it }
        }
        val consumer = launch { for (write in writes) write() }
        var outcome = ActivityState.COMPLETED
        try {
            run()
        } catch (error: Throwable) {
            outcome = if (error is CancellationException) ActivityState.STOPPED else ActivityState.FAILED
            throw error
        } finally {
            writes.close()
            withContext(NonCancellable) {
                consumer.join()
                progress.response.value?.takeIf { it.messageId == answer.id }?.let {
                    save(it.details.finishActivities(outcome))
                }
            }
        }
    }

    fun checkpoint(model: ModelProfileEntity, provider: ProviderProfileEntity): AgentCheckpoint {
        val saved = rows[TurnEventKind.agentCheckpoint.name]?.payloadJson
        return AgentCheckpoint(answer.id, model, provider, saved, restoredDetails.media.size) { snapshot ->
            // Wait for preceding progress, source and media rows before advancing the cursor.
            flush()
            put(TurnEventKind.agentCheckpoint, snapshot)
        }
    }

    fun report(value: String) {
        val text = value.trim()
        if (text.isEmpty() || text.codePointCount(0, text.length) > 200) return
        writes.trySend {
            if (reports.add(text)) {
                val payload = AgentMessagePayload(text = text, phase = TurnMessagePhase.commentary)
                insert(TurnEventKind.agentMessage, Json.encodeToString(payload))
            }
        }
    }

    fun details(value: ChatResponseDetails) {
        writes.trySend { save(value) }
    }

    suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        writes.send { done.complete(Unit) }
        done.await()
    }

    suspend fun draft(text: String) {
        val now = System.nanoTime()
        if (text.isNotEmpty() && now - lastWrite < 60_000_000L) return
        lastWrite = now
        writeAnswer(text, TurnMessageStatus.streaming)
    }

    suspend fun complete(text: String) {
        flush()
        writeAnswer(text, TurnMessageStatus.completed)
    }

    private suspend fun writeAnswer(text: String, status: TurnMessageStatus) {
        currentCoroutineContext().ensureActive()
        val payload = original.copy(text = text, status = status, errorMessage = null, references = references,
            characterDraft = characterDraft.takeIf { status == TurnMessageStatus.completed })
        val current = checkNotNull(repository.event(answer.id))
        val row = current.copy(payloadJson = Json.encodeToString(payload))
        if (status == TurnMessageStatus.completed) repository.finishAnswer(row)
        else repository.append(row)
    }

    private suspend fun insert(kind: TurnEventKind, payload: String) = repository.insertInTurn(
        answer.id, TurnEventEntity(conversationId = answer.conversationId, seq = 0,
            kindRawValue = kind.name, payloadJson = payload)
    )

    private suspend inline fun <reified T> put(kind: TurnEventKind, item: T, key: String = kind.name) {
        val payload = Json.encodeToString(item)
        val existing = rows[key]
        if (existing?.payloadJson == payload) return
        rows[key] = existing?.copy(payloadJson = payload)?.also { repository.append(it) }
            ?: insert(kind, payload)
    }

    private suspend fun save(details: ChatResponseDetails) {
        details.referenceSnapshot?.let { references = it }
        for (activity in details.visibleActivities) {
            put(activity.eventKind, activity, "activity:" + activity.id)
        }
        details.executionRecord?.let { put(TurnEventKind.executionRecord, it) }
        details.galleryManifest?.let { put(TurnEventKind.galleryManifest, it) }
        details.webImages.forEach { put(TurnEventKind.webImage, it, it.url) }
        details.media.forEach { put(TurnEventKind.createdMedia, it, it.id) }
        if (details.videoTask != null) put(TurnEventKind.videoTask, details.videoTask)
        else rows.remove(TurnEventKind.videoTask.name)?.let { repository.deleteById(it.id) }
    }
}
