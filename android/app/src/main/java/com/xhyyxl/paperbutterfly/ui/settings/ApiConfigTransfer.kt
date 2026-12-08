package com.xhyyxl.paperbutterfly.ui.settings

import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 剪贴板格式。v1 保存聊天服务商和模型，v2 支持创作模型及博查配置。 */
object ApiConfigTransfer {

    const val FORMAT = "paperbutterfly-api-config"
    const val CHAT_ONLY_VERSION = 1
    const val SUPPORTED_VERSION = 2

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    @Serializable
    data class Payload(
        val format: String,
        val version: Int,
        val exportedAt: Long = System.currentTimeMillis(),
        val providers: List<ProviderPayload> = emptyList(),
        val mediaModels: MediaModelsPayload = MediaModelsPayload(),
        val bocha: BochaPayload? = null
    )

    @Serializable
    data class BochaPayload(val apiKey: String)

    @Serializable
    data class ProviderPayload(
        val name: String,
        val providerType: String = "openai_compatible",
        val baseUrl: String,
        val apiKey: String = "",
        val models: List<ModelPayload> = emptyList()
    )

    @Serializable
    data class ModelPayload(
        val modelIdentifier: String,
        val displayName: String,
        val capabilities: Int = 1,
        val isDefault: Boolean = false,
        val contextWindowTokens: Int? = null,
        val temperature: Double? = null,
        val maximumOutputTokens: Int? = null
    )

    @Serializable
    data class MediaModelsPayload(val image: MediaModelPayload? = null, val video: MediaModelPayload? = null) {
        fun entries(): List<Pair<CreatedMedia.Kind, MediaModelPayload>> = listOfNotNull(
            image?.let { CreatedMedia.Kind.IMAGE to it }, video?.let { CreatedMedia.Kind.VIDEO to it }
        )
    }

    @Serializable
    data class MediaModelPayload(
        val baseUrl: String,
        val modelIdentifier: String,
        val apiKey: String? = null,
        val apiFormat: MediaModelSettings.ImageFormat = MediaModelSettings.ImageFormat.ARK
    ) {
        fun settings() = MediaModelSettings(baseUrl.trim(), modelIdentifier.trim())
    }

    internal fun mediaLabel(kind: CreatedMedia.Kind): String = if (kind == CreatedMedia.Kind.IMAGE) "生图模型" else "视频模型"

    /** 导出：序列化为稳定 JSON 文本 */
    fun serialize(payload: Payload): String = json.encodeToString(Payload.serializer(), payload)

    /**
     * 导入前校验 + 解析。
     * @throws ApiConfigException 中文可读的具体错误原因
     */
    fun validateAndParse(text: String): Payload {
        if (text.isBlank()) {
            throw ApiConfigException("剪贴板内容为空，请先复制导出的配置。")
        }

        val payload = runCatching {
            json.decodeFromString(Payload.serializer(), text.trim())
        }.getOrElse {
            throw ApiConfigException("不是有效的纸蝴蝶配置（JSON 解析失败）。")
        }

        if (payload.format != FORMAT) {
            throw ApiConfigException("不是有效的纸蝴蝶配置（format 标识不匹配）。")
        }
        if (payload.version > SUPPORTED_VERSION) {
            throw ApiConfigException("配置版本过新（v${payload.version}），请升级应用后再导入。")
        }
        val media = payload.mediaModels.entries()
        if (payload.version < CHAT_ONLY_VERSION ||
            (payload.version == CHAT_ONLY_VERSION && (media.isNotEmpty() || payload.bocha != null))) {
            throw ApiConfigException("配置内容与版本不匹配。")
        }
        if (payload.bocha?.apiKey?.isBlank() == true) throw ApiConfigException("博查 API Key 不能为空。")
        if (payload.providers.isEmpty() && media.isEmpty() && payload.bocha == null) {
            throw ApiConfigException("配置中没有服务商、创作模型或博查设置。")
        }

        media.forEach { (kind, model) ->
            val label = mediaLabel(kind)
            val settings = model.settings()
            if (settings.model.isEmpty()) throw ApiConfigException("$label 缺少模型 ID。")
            if (settings.endpoint == null) throw ApiConfigException("$label 的 Base URL 必须是有效的 HTTPS 地址。")
            if (kind == CreatedMedia.Kind.VIDEO && model.apiFormat != MediaModelSettings.ImageFormat.ARK) {
                throw ApiConfigException("视频模型只支持火山方舟兼容接口。")
            }
        }

        payload.providers.forEachIndexed { index, provider ->
            val label = "第 ${index + 1} 个服务商"
            if (provider.name.isBlank()) {
                throw ApiConfigException("$label 缺少名称。")
            }
            val normalizedUrl = provider.baseUrl.trim()
            if (!normalizedUrl.startsWith("http://") && !normalizedUrl.startsWith("https://")) {
                throw ApiConfigException("服务商「${provider.name}」的 Base URL 无效（需以 http:// 或 https:// 开头）。")
            }
            provider.models.forEachIndexed { modelIndex, model ->
                if (model.modelIdentifier.isBlank()) {
                    throw ApiConfigException("服务商「${provider.name}」的第 ${modelIndex + 1} 个模型缺少模型 ID。")
                }
                if (model.contextWindowTokens != null && model.contextWindowTokens <= 0) {
                    throw ApiConfigException("模型「${model.modelIdentifier}」的上下文窗口必须是正整数。")
                }
            }
        }

        return payload.copy(bocha = payload.bocha?.let { BochaPayload(it.apiKey.trim()) })
    }
}

class ApiConfigException(message: String) : Exception(message)
