package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 能力询问：用户问"你能生图吗"这类问题，直接返回配置状态，不经过模型。
 * 与 iOS CapabilityQueryTask 对齐。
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
 * 创作执行：planner 识别出的创作计划。创作步骤优先交给模型在 react loop
 * 里通过工具派发，模型未派发的部分由 ReplyTask 末尾兜底补齐。
 * 与 iOS CreationTask 对齐。
 */
internal class CreationTask(
    private val plan: ChatCreationPlan,
    private val env: TurnTaskEnv
) : TurnTask {
    override suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity) {
        ReplyTask(preparation = null, fallbackCreation = plan, env = env)
            .execute(userMessage, assistantMessage)
    }
}
