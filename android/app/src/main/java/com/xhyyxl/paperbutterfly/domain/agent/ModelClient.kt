package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import kotlinx.serialization.Serializable

/** One model invocation. Tool execution belongs to the caller. */
internal fun interface ModelClient {
    suspend fun sample(step: ModelStep): ModelReply
}

internal data class ModelStep(
    val request: ChatRequest,
    val transcript: List<AgentMessage> = emptyList(),
    val tools: List<WebResearchTool> = emptyList(),
    val streaming: Boolean = true,
    val evidence: String? = null,
    val previousTrim: Int = 0,
    val lookup: Boolean = false
) {
    // Local help and draft tools must not shorten a normal chat's generation timeout.
    val hasRemoteTools get() = tools.any { it.function?.name != BundledSkill.TOOL_NAME && it.function?.name != CharacterDraft.TOOL }

    fun instructions(): String {
        val finalToolAnswer = (transcript.isNotEmpty() || evidence != null) && tools.isEmpty() && !request.webSearchEnabled
        return listOfNotNull(
            if (finalToolAnswer) WebResearchSession.FINAL_ANSWER_INSTRUCTIONS
            else WebResearchSession.INSTRUCTIONS.takeIf { request.webResearch != null },
            if (tools.any { it.function?.name == "report_progress" })
                AppLocalization.prompt("agent.progress") { "需要多步查证、检索后比较分析或长时间处理时，第一步必须先调用 report_progress 简述计划，再继续任务。可与第一批工具同时调用。之后只在有重要发现、遇到阻碍或改变方向时更新，内容要有依据，不重复。已获得资料时直接说明下一步。简单问题直接回答。不要在汇报中写内部推理、草稿或最终答案。用用户的语言。" } else null,
            ChatCreationTools.INSTRUCTIONS.takeIf { tools.any { tool -> ChatCreationTools.Tool.entries.any { it.wireName == tool.function?.name } } }
        ).joinToString("\n")
    }
}

@Serializable
internal data class AgentToolCall(val id: String, val name: String, val arguments: String)

@Serializable
internal sealed interface AgentMessage {
    @Serializable data class Assistant(val text: String, val calls: List<AgentToolCall>, val reasoning: String?) : AgentMessage
    @Serializable data class Result(val id: String, val output: String) : AgentMessage
    @Serializable data class Notice(val text: String) : AgentMessage
}

internal data class ModelReply(
    val text: String,
    val calls: List<AgentToolCall> = emptyList(),
    val reasoning: String = "",
    val finishReason: String? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val omitted: Int = 0,
    val malformedToolMarkup: Boolean = false
)

internal class ModelRejection(val parameter: Parameter, cause: Throwable) : Exception(cause.message, cause) {
    enum class Parameter { STREAMING, TOOLS, NATIVE_SEARCH, REASONING }
}
