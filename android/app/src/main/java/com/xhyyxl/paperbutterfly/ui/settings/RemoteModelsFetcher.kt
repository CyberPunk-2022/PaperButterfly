package com.xhyyxl.paperbutterfly.ui.settings

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider

/**
 * 远端模型条目（对应 iOS 的 RemoteModel：displayName 缺省等于 id）
 */
data class RemoteModelEntry(
    val id: String,
    val displayName: String = id,
    val contextWindowTokens: Int? = null
)

/**
 * `/models` 拉取器（设置页使用）。
 *
 * 对应 iOS `OpenAICompatibleProvider.availableModels()`：
 * GET {baseUrl}/models → 解析 data[].id → 按 id 升序。
 *
 * 委托至 OpenAICompatibleProvider 实现，避免重复造轮子。
 */
class RemoteModelsFetcher(private val client: HttpClient) {

    /**
     * 拉取远端模型列表。
     * @param providerType 服务商格式；`anthropic` 使用 Anthropic Models API 的鉴权与响应。
     * @throws RemoteModelsException 连接失败、HTTP 错误或响应中没有任何模型
     */
    suspend fun fetch(
        baseUrl: String,
        apiKey: String,
        providerType: String = "openai_compatible"
    ): List<RemoteModelEntry> {
        val provider = OpenAICompatibleProvider(client, null)
        try {
            val models = provider.fetchAvailableModels(baseUrl, apiKey, providerType)
            if (models.isEmpty()) {
                throw RemoteModelsException("连接成功，但服务商没有返回任何模型。")
            }
            return models
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            throw RemoteModelsException(e.message ?: "拉取模型列表失败")
        }
    }
}

class RemoteModelsException(message: String) : Exception(message)
