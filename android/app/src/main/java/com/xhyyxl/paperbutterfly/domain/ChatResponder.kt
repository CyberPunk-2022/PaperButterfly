package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity

enum class ReasoningPreference { PROVIDER_DEFAULT, LOWEST_SUPPORTED }

/**
 * 聊天补全请求上下文
 */
data class ChatRequest(
    val provider: ProviderProfileEntity?,
    val model: ModelProfileEntity?,
    val apiKey: String?,
    val history: List<MessageEntityStub>,
    val webSearchEnabled: Boolean = false,
    val coordinateNativeSearch: Boolean = false,
    val turnContext: ChatTurnContext? = null,
    val onEvent: (ChatResponseEvent) -> Unit = {},
    val onDraft: (suspend (String) -> Unit)? = null,
    val webResearch: WebResearchOptions? = null,
    val creationTools: ChatCreationTools? = null,
    val allowsGenerativeUI: Boolean = true,
    val disableThinking: Boolean = false,
    val reasoningPreference: ReasoningPreference = ReasoningPreference.PROVIDER_DEFAULT,
    val agentCheckpoint: AgentCheckpoint? = null,
    val appGuide: BundledSkill? = null,
    val characterCreator: BundledSkill? = null,
)

/** A turn-scoped responder. Only ordinary chat runs tools and card completion. */
fun interface ChatResponder {
    suspend fun respond(request: ChatRequest): String
    suspend fun respondOnce(request: ChatRequest): String = respond(request)
}

/**
 * 本地占位实现：回显用户最后一条消息，用于打通「发送 → 入库 → 渲染」链路。
 */
class StubChatResponder : ChatResponder {
    override suspend fun respond(request: ChatRequest): String {
        val lastUserMessage = request.history.lastOrNull {
            it.role == MessageEntity.ROLE_USER
        }?.text.orEmpty()

        return buildString {
            append("这是本地占位回复（网络层接入后将替换为真实模型输出）。")
            if (lastUserMessage.isNotBlank()) {
                append("\n\n你刚才说：")
                append(lastUserMessage.take(200))
            }
        }
    }
}
