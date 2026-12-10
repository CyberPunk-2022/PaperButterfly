package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 一轮对话按意图分派的执行单元。
 * 现在接受 TurnEventEntity（事件流），内部通过 bridge 转换到旧 MessageEntity API。
 * 与 iOS TurnTask protocol 对齐。
 */
internal interface TurnTask {
    suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity)

    /** 事件流版本入口：把 TurnEventEntity 桥接到旧 MessageEntity API */
    suspend fun executeWithEvents(
        userEvent: TurnEventEntity,
        agentEvent: TurnEventEntity
    ) {
        val userMsg = userEvent.toMessageEntity() ?: return
        val agentMsg = agentEvent.toMessageEntity() ?: return
        execute(userMsg, agentMsg)
    }
}

/**
 * 把 TurnEventEntity 桥接成 MessageEntity（供 ReplyTask 等旧 API 使用）。
 * 临时桥接，待 ReplyTask 完全迁移到事件流后删除。
 */
internal fun TurnEventEntity.toMessageEntity(): MessageEntity? {
    return when (kindRawValue) {
        "userMessage" -> {
            val p = runCatching {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString<com.xhyyxl.paperbutterfly.domain.UserMessagePayload>(payloadJson)
            }.getOrNull() ?: return null
            MessageEntity(
                id = id, conversationId = conversationId,
                role = MessageEntity.ROLE_USER, text = p.text,
                status = MessageEntity.STATUS_COMPLETED,
                clientRequestId = p.clientRequestId,
                executionMode = p.executionMode,
                createdAt = createdAt
            )
        }
        "agentMessage" -> {
            val p = runCatching {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString<com.xhyyxl.paperbutterfly.domain.AgentMessagePayload>(payloadJson)
            }.getOrNull() ?: return null
            MessageEntity(
                id = id, conversationId = conversationId,
                role = MessageEntity.ROLE_ASSISTANT, text = p.text,
                status = when (p.status) {
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.pending -> MessageEntity.STATUS_PENDING
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.streaming -> MessageEntity.STATUS_STREAMING
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.completed -> MessageEntity.STATUS_COMPLETED
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.failed -> MessageEntity.STATUS_FAILED
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.cancelled -> MessageEntity.STATUS_CANCELLED
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.interrupted -> MessageEntity.STATUS_INTERRUPTED
                    else -> MessageEntity.STATUS_STREAMING
                },
                modelIdentifier = p.modelIdentifier,
                errorMessage = p.errorMessage,
                clientRequestId = id,
                executionMode = "direct",
                createdAt = createdAt
            )
        }
        else -> null
    }
}

/**
 * 能力询问：直接返回配置状态，不经过模型。
 */
internal class CapabilityQueryTask(
    private val mediaKind: CreatedMedia.Kind,
    private val env: TurnTaskEnv
) : TurnTask {
    override suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity) {
        env.progress.status.value = "正在检查创作配置…"
        val reply = ReplyTask.mediaAvailability(env).reply(mediaKind)
        currentCoroutineContext().ensureActive()
        ReplyTask.completeAssistantReply(assistantMessage, reply, env)
    }
}

/**
 * 创作执行：planner 识别出的创作计划。
 */
internal class CreationTask(
    private val plan: ChatCreationPlan,
    private val env: TurnTaskEnv
) : TurnTask {
    override suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity) {
        ReplyTask(preparation = null, fallbackCreation = null, env = env)
            .execute(userMessage, assistantMessage)
    }
}

/** Convert TurnEvent (domain) to MessageEntity for legacy rendering. */
internal fun com.xhyyxl.paperbutterfly.domain.TurnEvent.toMessageEntity(): MessageEntity? {
    return when (payload) {
        is com.xhyyxl.paperbutterfly.domain.TurnEventPayload.UserMessage -> {
            val p = (payload as com.xhyyxl.paperbutterfly.domain.TurnEventPayload.UserMessage).payload
            MessageEntity(
                id = id.toString(), conversationId = conversationId.toString(),
                role = MessageEntity.ROLE_USER, text = p.text,
                status = MessageEntity.STATUS_COMPLETED,
                clientRequestId = p.clientRequestId,
                executionMode = p.executionMode,
                createdAt = createdAt.time
            )
        }
        is com.xhyyxl.paperbutterfly.domain.TurnEventPayload.AgentMessage -> {
            val p = (payload as com.xhyyxl.paperbutterfly.domain.TurnEventPayload.AgentMessage).payload
            MessageEntity(
                id = id.toString(), conversationId = conversationId.toString(),
                role = MessageEntity.ROLE_ASSISTANT, text = p.text,
                status = when (p.status) {
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.pending -> MessageEntity.STATUS_PENDING
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.streaming -> MessageEntity.STATUS_STREAMING
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.completed -> MessageEntity.STATUS_COMPLETED
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.failed -> MessageEntity.STATUS_FAILED
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.cancelled -> MessageEntity.STATUS_CANCELLED
                    com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.interrupted -> MessageEntity.STATUS_INTERRUPTED
                    else -> MessageEntity.STATUS_STREAMING
                },
                modelIdentifier = p.modelIdentifier,
                errorMessage = p.errorMessage,
                clientRequestId = id.toString(),
                executionMode = "direct",
                createdAt = createdAt.time
            )
        }
        else -> null
    }
}
