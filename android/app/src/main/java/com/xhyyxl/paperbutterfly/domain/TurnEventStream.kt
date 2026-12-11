package com.xhyyxl.paperbutterfly.domain

import kotlinx.serialization.Serializable
import java.util.Date
import java.util.UUID

// ── Payload 结构体（对齐 iOS TurnEventStream.swift）────────────────────

@Serializable
data class UserMessagePayload(
    val text: String,
    val clientRequestId: String? = null,
    val executionMode: String? = null
)

@Serializable
data class UserAttachmentPayload(
    val id: String,
    val fileURL: String,     // 存文件路径字符串
    val mimeType: String = "image/jpeg"
) {
    val file: java.io.File get() = java.io.File(fileURL)
}

enum class TurnMessagePhase { finalAnswer, commentary, partialAnswer }
enum class TurnMessageStatus { pending, streaming, completed, failed, cancelled, interrupted, waitingForUser }

@Serializable
data class AgentMessagePayload(
    val text: String,
    val phase: TurnMessagePhase = TurnMessagePhase.finalAnswer,
    val status: TurnMessageStatus = TurnMessageStatus.completed,
    val errorMessage: String? = null,
    val modelIdentifier: String? = null
) {
    val isFinalAnswer: Boolean get() = phase == TurnMessagePhase.finalAnswer
    val isProgressMessage: Boolean get() = phase == TurnMessagePhase.commentary
}

// ── TurnEventPayload（sealed，对齐 iOS）───────────────────────────────

sealed interface TurnEventPayload {
    data class UserMessage(val payload: UserMessagePayload) : TurnEventPayload
    data class UserAttachment(val payload: UserAttachmentPayload) : TurnEventPayload
    data class AgentThinking(val activity: ChatActivity) : TurnEventPayload
    data class WebSearch(val activity: ChatActivity) : TurnEventPayload
    data class PageFetch(val activity: ChatActivity) : TurnEventPayload
    data class ImageSearch(val activity: ChatActivity) : TurnEventPayload
    data class ImageAnalysis(val activity: ChatActivity) : TurnEventPayload
    data class ContextTrim(val activity: ChatActivity) : TurnEventPayload
    data class ExecutionRecord(val record: TurnExecutionRecord) : TurnEventPayload
    data class AgentMessage(val payload: AgentMessagePayload) : TurnEventPayload
    data class WebImage(val image: ChatWebImage) : TurnEventPayload
    data class CreatedMedia(val media: com.xhyyxl.paperbutterfly.domain.CreatedMedia) : TurnEventPayload
    data class VideoTask(val task: SubmittedVideoTask) : TurnEventPayload
    // visionCache: stored as raw JSON only on Android (analysis not used in Android rendering path)
    data class RawJson(val kind: TurnEventKind, val json: String) : TurnEventPayload
}

// ── TurnEvent（内存模型）──────────────────────────────────────────────

data class TurnEvent(
    val id: UUID,
    val conversationId: UUID,
    val seq: Long,
    val kind: TurnEventKind,
    val payload: TurnEventPayload,
    val createdAt: Date = Date()
)

// ── TurnView（渲染模型）──────────────────────────────────────────────

data class TurnView(
    val userEvent: TurnEvent,
    val attachments: List<TurnEvent> = emptyList(),
    val agentEvents: List<TurnEvent> = emptyList()
) {
    val finalAnswer: TurnEvent?
        get() = agentEvents.lastOrNull {
            (it.payload as? TurnEventPayload.AgentMessage)?.payload?.isFinalAnswer == true
        }

    val progressMessages: List<TurnEvent>
        get() = agentEvents.filter {
            (it.payload as? TurnEventPayload.AgentMessage)?.payload?.isProgressMessage == true
        }

    val activityEvents: List<TurnEvent>
        get() = agentEvents.filter {
            it.kind in listOf(TurnEventKind.agentThinking, TurnEventKind.webSearch,
                TurnEventKind.pageFetch, TurnEventKind.imageSearch,
                TurnEventKind.imageAnalysis, TurnEventKind.contextTrim)
        }

    val mediaEvents: List<TurnEvent>
        get() = agentEvents.filter { it.kind == TurnEventKind.createdMedia }

    val webImageEvents: List<TurnEvent>
        get() = agentEvents.filter { it.kind == TurnEventKind.webImage }

    val status: TurnMessageStatus
        get() {
            val fa = finalAnswer
                ?: return if (agentEvents.isEmpty()) TurnMessageStatus.pending else TurnMessageStatus.streaming
            return (fa.payload as? TurnEventPayload.AgentMessage)?.payload?.status
                ?: TurnMessageStatus.streaming
        }

    val executionRecord: TurnExecutionRecord?
        get() = agentEvents.reversed().firstNotNullOfOrNull {
            (it.payload as? TurnEventPayload.ExecutionRecord)?.record
        }

    /** galleryManifest is stored as raw JSON in Android; not typed for rendering */
    val galleryManifestJson: String?
        get() = agentEvents.reversed().firstNotNullOfOrNull {
            val raw = it.payload as? TurnEventPayload.RawJson ?: return@firstNotNullOfOrNull null
            if (raw.kind == TurnEventKind.galleryManifest) raw.json else null
        }

    val videoTask: SubmittedVideoTask?
        get() = agentEvents.reversed().firstNotNullOfOrNull {
            (it.payload as? TurnEventPayload.VideoTask)?.task
        }
}

// ── groupIntoTurns ────────────────────────────────────────────────────

fun groupIntoTurns(events: List<TurnEvent>): List<TurnView> {
    val sorted = events.sortedBy { it.seq }
    val turns = mutableListOf<TurnView>()
    var currentUser: TurnEvent? = null
    val currentAttachments = mutableListOf<TurnEvent>()
    val currentAgentEvents = mutableListOf<TurnEvent>()

    fun flushOpening(nextEvent: TurnEvent) {
        if (currentAgentEvents.isNotEmpty()) {
            // 开场白：agent 事件在首个 userMessage 之前（如角色开场白），合成空占位
            val placeholder = TurnEvent(
                id = java.util.UUID.randomUUID(),
                conversationId = nextEvent.conversationId,
                seq = -1L,
                kind = TurnEventKind.userMessage,
                payload = TurnEventPayload.UserMessage(UserMessagePayload(text = "")),
                createdAt = nextEvent.createdAt
            )
            turns.add(TurnView(placeholder, emptyList(), currentAgentEvents.toList()))
            currentAgentEvents.clear()
        }
    }

    for (event in sorted) {
        when (event.kind) {
            TurnEventKind.userMessage -> {
                currentUser?.let {
                    turns.add(TurnView(it, currentAttachments.toList(), currentAgentEvents.toList()))
                } ?: flushOpening(event)
                currentUser = event
                currentAttachments.clear()
                currentAgentEvents.clear()
            }
            TurnEventKind.userAttachment -> currentAttachments.add(event)
            else -> currentAgentEvents.add(event)
        }
    }
    currentUser?.let {
        turns.add(TurnView(it, currentAttachments.toList(), currentAgentEvents.toList()))
    } ?: run {
        // 整个事件流只有 agent 事件（极少见）
        if (currentAgentEvents.isNotEmpty()) {
            val first = currentAgentEvents[0]
            val placeholder = TurnEvent(
                id = java.util.UUID.randomUUID(),
                conversationId = first.conversationId,
                seq = -1L,
                kind = TurnEventKind.userMessage,
                payload = TurnEventPayload.UserMessage(UserMessagePayload(text = "")),
                createdAt = first.createdAt
            )
            turns.add(TurnView(placeholder, emptyList(), currentAgentEvents.toList()))
        }
    }
    return turns
}

// ── ChatResponseDetails.rebuild ───────────────────────────────────────

fun rebuildChatResponseDetails(agentEvents: List<TurnEvent>): ChatResponseDetails {
    var details = ChatResponseDetails()
    for (event in agentEvents) {
        when (val payload = event.payload) {
            is TurnEventPayload.AgentThinking -> details = details.appendReasoning(payload.activity.text)
            is TurnEventPayload.WebSearch -> details = details.recordResearchActivity(payload.activity)
            is TurnEventPayload.PageFetch -> details = details.recordResearchActivity(payload.activity)
            is TurnEventPayload.ImageSearch -> details = details.recordResearchActivity(payload.activity)
            is TurnEventPayload.ImageAnalysis -> details = details.recordResearchActivity(payload.activity)
            is TurnEventPayload.ContextTrim -> details = details.recordResearchActivity(payload.activity)
            is TurnEventPayload.WebImage -> {
                val current = details.webImages.toMutableList()
                current.add(payload.image)
                details = details.copy(webImages = current)
            }
            is TurnEventPayload.CreatedMedia -> details = details.copy(media = details.media + payload.media)
            is TurnEventPayload.VideoTask -> details = details.copy(videoTask = payload.task)
            is TurnEventPayload.ExecutionRecord -> details = details.copy(executionRecord = payload.record)
            is TurnEventPayload.RawJson -> { /* galleryManifest stored as raw JSON */ }
            is TurnEventPayload.UserMessage -> { /* not an agent event */ }
            is TurnEventPayload.UserAttachment -> { /* not an agent event */ }
            is TurnEventPayload.AgentMessage -> { /* text already in agentMessage events */ }
        }
    }
    return details
}
