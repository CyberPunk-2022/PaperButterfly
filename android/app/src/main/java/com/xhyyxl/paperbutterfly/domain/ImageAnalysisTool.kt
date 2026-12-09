package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

data class ImageAnalysisToolInvocation(
    val attachmentIDs: List<String>,
    val prompt: String,
    val forceRefresh: Boolean
) {
    companion object {
        const val NAME = "analyze_images"
        val NONE = ImageAnalysisToolInvocation(emptyList(), "", false)
    }
}

class ImageAnalysisTool(
    private val client: HttpClient,
    private val imageForRequest: (File) -> ByteArray = ImageAttachmentStore::imageForRequest
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    suspend fun execute(
        invocation: ImageAnalysisToolInvocation,
        attachmentsByID: Map<String, PersistedMessageImageAttachment>,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        apiKey: String?,
        systemInstruction: String? = null,
        requiresStructuredResponse: Boolean = false,
        disableThinking: Boolean = false
    ): Map<String, ImageAnalysis> {
        val selectedAttachments = invocation.attachmentIDs.mapNotNull { attachmentsByID[it] }
        if (selectedAttachments.size != invocation.attachmentIDs.size) {
            throw IllegalArgumentException("无法找到需要分析的图片附件。")
        }

        val analyses = mutableMapOf<String, ImageAnalysis>()
        for (attachment in selectedAttachments) {
            val analysis = analyze(
                attachment = attachment,
                prompt = invocation.prompt,
                model = model,
                provider = provider,
                apiKey = apiKey,
                systemInstruction = systemInstruction,
                requiresStructuredResponse = requiresStructuredResponse,
                disableThinking = disableThinking
            )
            analyses[attachment.id] = analysis
        }
        return analyses
    }

    private suspend fun analyze(
        attachment: PersistedMessageImageAttachment,
        prompt: String,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        apiKey: String?,
        systemInstruction: String?,
        requiresStructuredResponse: Boolean,
        disableThinking: Boolean
    ): ImageAnalysis {
        // 创建一个 OpenAI 兼容的提供者专门来做单次的看图请求
        val tempProvider = OpenAICompatibleProvider(client, null, imageForRequest)

        val chatRequest = ChatRequest(
            provider = provider,
            model = model,
            apiKey = apiKey,
            history = listOf(
                MessageEntityStub(
                    role = ChatRole.SYSTEM.value,
                    text = (systemInstruction ?: SYSTEM_INSTRUCTION).trimIndent()
                ),
                MessageEntityStub(
                    role = ChatRole.USER.value,
                    text = prompt,
                    // 将图片序列化到 history 消息中
                    imageAttachmentsJson = json.encodeToString(
                        kotlinx.serialization.builtins.ListSerializer(PersistedMessageImageAttachment.serializer()),
                        listOf(attachment)
                    )
                )
            ),
            disableThinking = disableThinking
        )

        val response = tempProvider.respondDirectly(chatRequest)
        return parseResponse(response, requiresStructuredResponse)
    }

    private fun parseResponse(response: String, requiresStructuredResponse: Boolean): ImageAnalysis {
        val normalized = response.trim()
            .replace("```json", "")
            .replace("```", "")
            .trim()

        try {
            val jsonElement = json.parseToJsonElement(normalized).jsonObject
            val summary = jsonElement["summary"]?.jsonPrimitive?.contentOrNull ?: ""
            val visibleText = jsonElement["visibleText"]?.let {
                json.decodeFromJsonElement<List<String>>(it)
            } ?: emptyList()
            val relevantDetails = jsonElement["relevantDetails"]?.let {
                json.decodeFromJsonElement<List<String>>(it)
            } ?: emptyList()
            val uncertainties = jsonElement["uncertainties"]?.let {
                json.decodeFromJsonElement<List<String>>(it)
            } ?: emptyList()
            val relevant = jsonElement["relevant"]?.jsonPrimitive?.booleanOrNull

            return ImageAnalysis(
                summary = summary,
                visibleText = visibleText,
                relevantDetails = relevantDetails,
                uncertainties = uncertainties,
                relevant = relevant
            )
        } catch (e: Exception) {
            if (requiresStructuredResponse) return ImageAnalysis(summary = "")
            return ImageAnalysis(
                summary = if (normalized.isEmpty()) "视觉模型未返回可用描述。" else normalized,
                uncertainties = listOf("视觉模型未按结构化格式返回，以上为原始描述。")
            )
        }
    }

    companion object {
        private val SYSTEM_INSTRUCTION: String
            get() = AppLocalization.prompt("vision.analyze") { """
        你是视觉分析工具。请只依据图片中可确认的内容回答，不要编造图片外的事实。
        输出 JSON，不要使用 Markdown 代码块，字段必须为 summary、visibleText、relevantDetails、uncertainties。
        """ }

        val SEARCH_VERIFICATION_SYSTEM_INSTRUCTION: String
            get() = AppLocalization.prompt("vision.verify") { """
        你是图片相关性校验工具。请只依据图片中可确认的内容判断，不要编造图片外的事实。
        输出 JSON，不要使用 Markdown 代码块，字段必须为 summary（实际可见的画面描述）和 relevant（布尔值或 null）。
        """ }
    }
}
