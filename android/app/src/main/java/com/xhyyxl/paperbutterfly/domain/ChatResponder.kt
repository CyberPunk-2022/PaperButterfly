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
    val turnContext: ChatTurnContext? = null,
    val onEvent: (ChatResponseEvent) -> Unit = {},
    val webResearch: WebResearchOptions? = null,
    val creationTools: ChatCreationTools? = null,
    val allowsGenerativeUI: Boolean = true,
    val disableThinking: Boolean = false,
    val reasoningPreference: ReasoningPreference = ReasoningPreference.PROVIDER_DEFAULT,
)

/**
 * 聊天响应生成器——UI 层与网络层之间的接缝。
 *
 * 当前由 [StubChatResponder] 提供本地占位实现，保证最小流程可验证；
 * 网络层（SSE Parser + OpenAI Compatible Provider）落地后，
 * 在 [com.xhyyxl.paperbutterfly.PaperButterflyApplication] 中替换实现即可，UI 层零改动。
 */
fun interface ChatResponder {
    /**
     * 基于完整历史生成回复，返回完整文本。
     * 流式能力接入后可在实现内部逐步写库，UI 通过 Flow 自动刷新。
     */
    suspend fun respond(request: ChatRequest): String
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
