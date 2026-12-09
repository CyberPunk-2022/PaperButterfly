package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.localization.appText
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class VisionAnalysisCandidate(
    val attachmentID: String,
    val analysis: ImageAnalysis
)

class VisionFollowUpPlanner(
    private val client: HttpClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    suspend fun decide(
        question: String,
        candidates: List<VisionAnalysisCandidate>,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        apiKey: String?
    ): ImageAnalysisToolInvocation {
        if (question.trim().isEmpty() || candidates.isEmpty()) {
            return ImageAnalysisToolInvocation.NONE
        }

        try {
            val tempProvider = OpenAICompatibleProvider(client, null)

            val chatRequest = ChatRequest(
                provider = provider,
                model = model,
                apiKey = apiKey,
                history = listOf(
                    MessageEntityStub(
                        role = ChatRole.SYSTEM.value,
                        text = SYSTEM_INSTRUCTION
                    ),
                    MessageEntityStub(
                        role = ChatRole.USER.value,
                        text = makePrompt(question, candidates)
                    )
                )
            )

            val response = tempProvider.respondDirectly(chatRequest)
            return parse(response, candidates)
        } catch (e: Exception) {
            return ImageAnalysisToolInvocation.NONE
        }
    }

    private fun makePrompt(question: String, candidates: List<VisionAnalysisCandidate>): String {
        val separator = appText("；", "; ")
        val imageList = candidates.joinToString("\n\n") { candidate ->
            """
            ${appText("图片 ID：", "Image ID: ")}${candidate.attachmentID}
            ${appText("已有概述：", "Previous summary: ")}${candidate.analysis.summary}
            ${appText("已有文字：", "Visible text: ")}${candidate.analysis.visibleText.take(12).joinToString(separator)}
            ${appText("已有细节：", "Observed details: ")}${candidate.analysis.relevantDetails.take(12).joinToString(separator)}
            ${appText("不确定项：", "Uncertainties: ")}${candidate.analysis.uncertainties.take(6).joinToString(separator)}
            """.trimIndent()
        }

        return """
            ${appText("用户追问：", "User follow-up")}
            $question

            ${appText("可复用的图片分析：", "Available image analyses")}
            $imageList
        """.trimIndent()
    }

    private fun parse(response: String, candidates: List<VisionAnalysisCandidate>): ImageAnalysisToolInvocation {
        val normalized = response.trim()
            .replace("```json", "")
            .replace("```", "")
            .trim()

        try {
            val jsonElement = json.parseToJsonElement(normalized).jsonObject
            val tool = jsonElement["tool"]?.jsonPrimitive?.contentOrNull
            if (tool != ImageAnalysisToolInvocation.NAME) {
                return ImageAnalysisToolInvocation.NONE
            }

            val arguments = jsonElement["arguments"]?.jsonObject ?: return ImageAnalysisToolInvocation.NONE
            val imageIDsElement = arguments["imageIDs"]?.jsonArray ?: return ImageAnalysisToolInvocation.NONE
            val prompt = arguments["prompt"]?.jsonPrimitive?.contentOrNull ?: ""

            val candidateIDs = candidates.map { it.attachmentID }.toSet()
            val selectedIDs = imageIDsElement.mapNotNull { it.jsonPrimitive.contentOrNull }
                .filter { candidateIDs.contains(it) }

            if (selectedIDs.isEmpty() || prompt.trim().isEmpty()) {
                return ImageAnalysisToolInvocation.NONE
            }

            return ImageAnalysisToolInvocation(
                attachmentIDs = selectedIDs,
                prompt = prompt,
                forceRefresh = false
            )
        } catch (e: Exception) {
            return ImageAnalysisToolInvocation.NONE
        }
    }

    companion object {
        private val SYSTEM_INSTRUCTION: String
            get() = AppLocalization.prompt("vision.followUp") { """
        你是图片追问的调度器，不直接回答用户。
        根据用户问题和已有图片分析，判断是否必须重新查看原图才能回答。
        仅当已有分析缺少用户明确需要的视觉细节时才调用工具；否则不调用工具。
        若要调用，只选最少数量的相关图片，不要因为存在多张图片就全部重看。
        只输出 JSON：
        {"tool":null}
        或 {"tool":"analyze_images","arguments":{"imageIDs":["UUID"],"prompt":"需要观察的具体细节"}}。
        """ }
    }
}
