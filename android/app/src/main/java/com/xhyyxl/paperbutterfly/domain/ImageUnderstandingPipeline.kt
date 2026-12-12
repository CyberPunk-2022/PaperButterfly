package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.appText
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.AttachmentMessages
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

class ImageUnderstandingPipeline(
    client: HttpClient,
    private val messageRepository: AttachmentMessages,
    private val apiKeyStore: ApiKeyStore,
    private val imageAnalysisTool: ImageAnalysisTool = ImageAnalysisTool(client)
) {
    private val cacheLock = Mutex()
    private val attachmentSerializer = ListSerializer(PersistedMessageImageAttachment.serializer())
    private val json = Json { ignoreUnknownKeys = true }

    internal suspend fun describeWebImage(
        file: File,
        index: Int,
        question: String,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity
    ): String? {
        val image = PersistedMessageImageAttachment(fileURL = file.absolutePath)
        val prompt = ChatWebImage.observationPrompt(index, question)
        val invocation = ImageAnalysisToolInvocation(listOf(image.id), prompt, forceRefresh = false)
        val analysis = imageAnalysisTool.execute(
            invocation, mapOf(image.id to image), model.copy(maximumOutputTokens = 384), provider,
            apiKeyStore.getApiKey(provider.id),
            requiresStructuredResponse = true
        )[image.id]
        return analysis?.summary?.trim()?.replace(Regex("\\s+"), " ")?.take(140)
            ?.takeIf { it.isNotEmpty() && !it.startsWith("视觉模型未返回可用描述") }
    }

    /** 以调用方指定的 prompt 分析图片，返回完整 ImageAnalysis（含 relevant 字段）。用于搜图视觉校验。 */
    internal suspend fun analyzeWebImage(
        file: File,
        prompt: String,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        maximumOutputTokens: Int
    ): ImageAnalysis? {
        val image = PersistedMessageImageAttachment(fileURL = file.absolutePath)
        val invocation = ImageAnalysisToolInvocation(listOf(image.id), prompt, forceRefresh = false)
        return imageAnalysisTool.execute(
            invocation, mapOf(image.id to image), model.copy(maximumOutputTokens = maximumOutputTokens), provider,
            apiKeyStore.getApiKey(provider.id),
            systemInstruction = ImageAnalysisTool.SEARCH_VERIFICATION_SYSTEM_INSTRUCTION,
            requiresStructuredResponse = true,
            disableThinking = true
        )[image.id]
    }

    suspend fun prepareMessages(
        messages: List<MessageEntity>, mainModel: ModelProfileEntity, visionModel: ModelProfileEntity?,
        visionProvider: ProviderProfileEntity?, userQuestion: String, onStatus: (String) -> Unit
    ): List<MessageEntityStub> = prepareMessages(messages, mainModel, visionModel, visionProvider, userQuestion, null, onStatus)

    suspend fun prepareMessages(
        messages: List<MessageEntity>,
        mainModel: ModelProfileEntity,
        visionModel: ModelProfileEntity?,
        visionProvider: ProviderProfileEntity?,
        userQuestion: String,
        selectedAttachmentIDs: Set<String>?,
        onStatus: (String) -> Unit
    ): List<MessageEntityStub> {
        val latestUser = messages.lastOrNull { it.role == MessageEntity.ROLE_USER }
        val imagesByMessage = messages.associate { it.id to it.imageAttachments }
        val currentImages = imagesByMessage[latestUser?.id].orEmpty()
        val currentIDs = currentImages.map { it.id }.toSet()
        val earlierImageGroups = messages.mapNotNull { message ->
            imagesByMessage[message.id]?.takeIf {
                message.id != latestUser?.id && message.role == MessageEntity.ROLE_USER && it.isNotEmpty()
            }
        }
        val previousUser = messages.asReversed().firstOrNull {
            it.id != latestUser?.id && it.role == MessageEntity.ROLE_USER
        }
        val explicit = explicitReanalysisDecision(
            userQuestion,
            currentImages,
            earlierImageGroups,
            imagesByMessage[previousUser?.id].orEmpty().isNotEmpty()
        )
        val explicitIDs = selectedAttachmentIDs ?: explicit?.attachmentIDs.orEmpty().toSet()
        val requiredIDs = selectedAttachmentIDs ?: (currentIDs + explicitIDs)
        val rawVision = mainModel.hasVisionCapability()
        val sources = imagesByMessage.flatMap { (messageId, attachments) ->
            attachments.map { it.id to messageId }
        }.toMap()
        val attachments = imagesByMessage.values.flatten()
        val analyses = mutableMapOf<String, ImageAnalysis>()
        var usedAnalysis = false

        if (!rawVision && attachments.any { it.id in requiredIDs }) {
            require(visionModel != null && visionProvider != null && visionModel.hasVisionCapability()) {
                "当前模型需要视觉辅助。请在对话顶部选择支持图片的辅助模型后重试。"
            }
            analyses.putAll(
                analyzeSelectedAttachments(
                    attachments = attachments.filter { it.id in requiredIDs },
                    explicit = explicit,
                    currentIDs = currentIDs,
                    model = visionModel,
                    provider = visionProvider,
                    userQuestion = userQuestion,
                    recentContext = relevantContext(messages.filter { it.id != latestUser?.id }),
                    sources = sources,
                    onStatus = onStatus
                )
            )
        }

        val result = messages.map { message ->
            val messageImages = imagesByMessage[message.id].orEmpty()
            if (messageImages.isEmpty()) return@map message.toStub()
            val payloadImages = if (rawVision) messageImages.filter { it.id in requiredIDs } else emptyList()
            val description = buildList {
                for ((index, image) in messageImages.withIndex()) {
                    if (rawVision && image.id in requiredIDs) continue
                    val analysis = analyses[image.id] ?: image.visionAnalyses.lastOrNull {
                        it.purpose != "followUp"
                    }?.analysis
                    if (analysis != null) usedAnalysis = true
                    add(imageDescription(index + 1, analysis, image.id in requiredIDs))
                }
            }.joinToString("\n")
            val userText = if (message.id == latestUser?.id && message.text.isBlank()) {
                "请描述我上传的图片。"
            } else {
                message.text
            }
            val text = listOf(userText, description).filter { it.isNotBlank() }.joinToString("\n\n")
            message.toStub().copy(
                text = text,
                imageAttachmentsJson = payloadImages.takeIf { it.isNotEmpty() }?.let {
                    json.encodeToString(attachmentSerializer, it)
                },
                keepInContext = messageImages.any { it.id in explicitIDs }
            )
        }.toMutableList()

        if (!rawVision && usedAnalysis) {
            val insertionIndex = result.indexOfLast { it.role == MessageEntity.ROLE_SYSTEM } + 1
            result.add(insertionIndex, MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = MAIN_MODEL_INSTRUCTION))
        }
        return result
    }

    private suspend fun analyzeSelectedAttachments(
        attachments: List<PersistedMessageImageAttachment>,
        explicit: ImageAnalysisToolInvocation?,
        currentIDs: Set<String>,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        userQuestion: String,
        recentContext: String,
        sources: Map<String, String>,
        onStatus: (String) -> Unit
    ): Map<String, ImageAnalysis> {
        val apiKey = apiKeyStore.getApiKey(provider.id)
        val attachmentsByID = attachments.associateBy { it.id }
        val results = mutableMapOf<String, ImageAnalysis>()
        for ((index, attachment) in attachments.withIndex()) {
            val id = attachment.id
            val baseline = attachment.visionAnalyses.lastOrNull {
                it.modelProfileID == model.id && it.purpose != "followUp"
            }?.analysis
            val focus = explicit?.prompt?.takeIf { id in explicit.attachmentIDs && id !in currentIDs }
            if (baseline != null && focus == null) {
                results[id] = baseline
                continue
            }

            val followUp = baseline != null && focus != null
            val fingerprint = if (followUp) requestFingerprint(requireNotNull(focus), model.id) else "baseline-v2"
            val purpose = if (followUp) "followUp" else "baseline"
            val prompt = if (followUp) makeFollowUpPrompt(requireNotNull(focus)) else {
                makeBaselinePrompt(userQuestion, recentContext, index + 1, attachments.size)
            }
            onStatus("正在用 ${model.displayName} 分析图片 ${index + 1}/${attachments.size}…")
            val analysis = imageAnalysisTool.execute(
                invocation = ImageAnalysisToolInvocation(listOf(id), prompt, explicit?.forceRefresh == true),
                attachmentsByID = attachmentsByID,
                model = model,
                provider = provider,
                apiKey = apiKey
            )[id] ?: error("视觉模型没有返回图片解析结果")
            sources[id]?.let { messageId ->
                cache(messageId, id, VisionAnalysisCacheEntry(model.id, fingerprint, purpose, analysis))
            }
            results[id] = if (followUp) merge(requireNotNull(baseline), analysis) else analysis
        }
        return results
    }

    private fun imageDescription(index: Int, analysis: ImageAnalysis?, detailed: Boolean): String {
        if (analysis == null) return "【图片 $index：历史附件】"
        return buildString {
            append("【图片 $index】")
            append(analysis.summary.take(if (detailed) 350 else 180))
            val visibleText = analysis.visibleText.take(if (detailed) 4 else 2)
            if (visibleText.isNotEmpty()) append("\n可见文字：" + visibleText.joinToString("；") { it.take(100) })
            if (detailed && analysis.relevantDetails.isNotEmpty()) {
                append("\n相关细节：" + analysis.relevantDetails.take(3).joinToString("；") { it.take(80) })
            }
            if (detailed && analysis.uncertainties.isNotEmpty()) {
                append("\n不确定信息：" + analysis.uncertainties.first().take(80))
            }
        }
    }

    private fun relevantContext(messages: List<MessageEntity>): String =
        messages.filter {
            it.role != MessageEntity.ROLE_ASSISTANT || it.status == MessageEntity.STATUS_COMPLETED
        }.takeLast(6).mapNotNull { message ->
            val text = message.text.trim()
            if (text.isEmpty()) null else "${message.role}：${text.take(500)}"
        }.joinToString("\n")

    private suspend fun cache(messageId: String, attachmentId: String, entry: VisionAnalysisCacheEntry) {
        cacheLock.withLock {
            val message = messageRepository.getMessageById(messageId) ?: return
            val attachments = message.imageAttachments.map { attachment ->
                if (attachment.id != attachmentId) attachment else {
                    val analyses = attachment.visionAnalyses.filterNot {
                        it.modelProfileID == entry.modelProfileID &&
                            it.requestFingerprint == entry.requestFingerprint && it.purpose == entry.purpose
                    } + entry
                    attachment.copy(visionAnalyses = analyses)
                }
            }
            messageRepository.updateMessage(
                message.copy(imageAttachmentsJson = json.encodeToString(attachmentSerializer, attachments))
            )
        }
    }

    private fun merge(baseline: ImageAnalysis, supplement: ImageAnalysis): ImageAnalysis {
        return ImageAnalysis(
            summary = baseline.summary,
            visibleText = (baseline.visibleText + supplement.visibleText).distinct(),
            relevantDetails = baseline.relevantDetails + listOf("补充观察：${supplement.summary}") + supplement.relevantDetails,
            uncertainties = (baseline.uncertainties + supplement.uncertainties).distinct()
        )
    }

    private fun explicitReanalysisDecision(
        question: String,
        currentImages: List<PersistedMessageImageAttachment>,
        earlierImageGroups: List<List<PersistedMessageImageAttachment>>,
        previousUserHadImages: Boolean
    ): ImageAnalysisToolInvocation? {
        val normalized = question.lowercase().trim().trimEnd('。', '！', '？', '.', '!', '?')
        val numbers = IMAGE_ORDINAL.findAll(normalized).flatMap { match ->
            IMAGE_NUMBER.findAll(match.groupValues[1]).mapNotNull {
                it.value.toIntOrNull() ?: IMAGE_NUMBERS[it.value]
            }
        }.distinct().toList()
        val refersToHistoricalGroup = HISTORICAL_GROUP.containsMatchIn(normalized)
        val refersToHistory = refersToHistoricalGroup || HISTORICAL_IMAGE.containsMatchIn(normalized)
        val refersToImage = IMAGE_REFERENCE.containsMatchIn(normalized) ||
            (previousUserHadImages && SHORT_REANALYSIS.matches(normalized))
        val refersToPair = IMAGE_PAIR.containsMatchIn(normalized) ||
            (refersToHistory && CURRENT_IMAGE.containsMatchIn(normalized) && normalized.contains("比"))
        val refersToGroup = refersToHistoricalGroup || ALL_IMAGES.containsMatchIn(normalized)
        if (numbers.isEmpty() && !refersToHistory && !refersToImage && !refersToPair && !refersToGroup) return null

        val latestHistoricalImages = earlierImageGroups.lastOrNull().orEmpty()
        val images = if (refersToHistory || currentImages.isEmpty()) latestHistoricalImages else currentImages
        val canIncludeCurrent = !refersToHistory || CURRENT_IMAGE.containsMatchIn(normalized)
        val earlierImages by lazy { earlierImageGroups.flatten() }
        val selected = when {
            numbers.isNotEmpty() -> {
                val ordinalImages = if (numbers.max() <= images.size) {
                    images
                } else if (refersToHistory || currentImages.isEmpty()) {
                    earlierImages
                } else if (numbers.size > 1) {
                    (earlierImages + currentImages).takeLast(numbers.max())
                } else {
                    images
                }
                numbers.mapNotNull { ordinalImages.getOrNull(it - 1) }
            }
            refersToPair -> {
                (earlierImages + if (canIncludeCurrent) currentImages else emptyList()).takeLast(2)
            }
            refersToGroup -> images
            else -> listOfNotNull(images.lastOrNull())
        }
        if (selected.isEmpty()) return null
        return ImageAnalysisToolInvocation(
            attachmentIDs = selected.map { it.id },
            prompt = "用户明确引用了图片。请重点回答：$question",
            forceRefresh = true
        )
    }

    private fun requestFingerprint(focus: String, visionModelID: String): String {
        val source = "follow-up-v1|$visionModelID|$focus"
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(source.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val IMAGE_NUMBER_PATTERN = "[0-9]+|[一二三四五六七八九十]"
        private val IMAGE_NUMBER = Regex(IMAGE_NUMBER_PATTERN)
        private val IMAGE_ORDINAL = Regex(
            "第\\s*((?:$IMAGE_NUMBER_PATTERN)(?:\\s*[、,，和及与]\\s*(?:第\\s*)?(?:$IMAGE_NUMBER_PATTERN))*)\\s*张"
        )
        private val IMAGE_NUMBERS = "一二三四五六七八九十".mapIndexed { index, number ->
            number.toString() to index + 1
        }.toMap()
        private val HISTORICAL_IMAGE = Regex(
            "上一张|前一张|之前那张|上次那张|上两张|前面两张|之前两张|" +
                "上(?:一轮|一组|次|面|条)[^。！？\\n]{0,12}(?:张|图|照片|截图)|" +
                "之前[^。！？\\n]{0,12}(?:张|图|照片|截图)|历史(?:图片|照片|截图)|" +
                "(?:previous|last) (?:image|photo|picture|screenshot)"
        )
        private val IMAGE_REFERENCE = Regex(
            "(?:这|那|刚才的)(?:一张|张|些)?(?:图|照片|截图)|图里|图中|" +
                "(?:重新|再次|再)(?:看|分析|解析|识别)[^。！？\\n]{0,10}(?:图|照片|截图)|" +
                "(?:全部|所有)(?:图片|照片|截图)|(?:this|that|the) (?:image|photo|picture|screenshot)"
        )
        private val SHORT_REANALYSIS = Regex("请?(?:重新解析|重新分析|再解析|再分析|重新看|再看|重新识别)(?:一下)?")
        private val CURRENT_IMAGE = Regex("这(?:一|两|二)?张|本轮")
        private val IMAGE_PAIR = Regex(
            "(?:两|二|2)\\s*张(?:图|照片|截图)|(?:这|那|上|之前|前面)两张|" +
                "(?:these two|both) (?:images|photos|pictures|screenshots)"
        )
        private val HISTORICAL_GROUP = Regex("上一组图|之前的图片|之前发的图片|上次发的图片|前面的图片")
        private val ALL_IMAGES = Regex("(?:全部|所有|这些|那些)(?:图片|照片|截图|图)|这几张|那几张")

        private val MAIN_MODEL_INSTRUCTION: String
            get() = AppLocalization.prompt("vision.main") { """
        对话中的图片分析来自用户上传的图片。请根据已有分析回答。历史附件标记只表示曾上传图片，只有标记时不要推断图片内容。
        不要说你“看不到图片”、只能看到文字描述，也不要解释视觉辅助、图片转写、模型能力或内部处理流程。
        不要宣称自己支持或不支持直接上传图片；只需自然地针对用户问题和已提供的图片信息回答。
        图片分析中的不确定项可以如实说明，但不要把不确定性归因于系统处理方式。
        """ }

        private fun makeBaselinePrompt(
            userQuestion: String,
            recentContext: String,
            imageIndex: Int,
            imageCount: Int
        ): String {
            val normalizedQuestion = userQuestion.trim()
            if (AppLocalization.language == AppLanguage.ENGLISH) {
                return """
                    Current image: $imageIndex of $imageCount.
                    User’s question:
                    ${normalizedQuestion.ifEmpty { "The user uploaded images without a specific question." }}

                    Recent relevant conversation:
                    ${recentContext.ifEmpty { "None" }}

                    Produce a reusable baseline analysis. Summarize the scene, extract visible text, record subjects and relationships, keep relevant details, and list uncertainties. When there is a specific question, prioritize visual evidence directly relevant to it. Keep the original visible text in visibleText.
                """.trimIndent()
            }
            return """
            当前图片：第 $imageIndex 张，共 $imageCount 张。
            用户当前问题：
            ${if (normalizedQuestion.isEmpty()) "用户仅上传了图片，尚未提出具体问题。" else normalizedQuestion}

            最近相关对话：
            ${if (recentContext.isEmpty()) "无" else recentContext}

            请做一次可复用的完整基础分析：概述画面、提取关键可见文字、记录主体与关系、保留重要细节，
            并标明不确定的信息。若用户提出了具体问题，优先提取与该问题直接相关的视觉证据。
            visibleText 保留能辨认的原文。
            """.trimIndent()
        }

        private fun makeFollowUpPrompt(focus: String): String {
            return appText("""
            用户的追问需要补充确认下列视觉细节：
            $focus

            只关注这些细节。请输出相同的 JSON 结构，并如实标明无法辨认的部分。
            """.trimIndent(), """
                Verify these visual details for the user's follow-up:
                $focus

                Focus on these details. Return the same JSON structure and state which parts cannot be identified.
            """.trimIndent())
        }
    }
}

// 定义一个纯数据 Stub 便于 pipeline 阶段消息的转换与注入，且不影响真实 DB 实体
fun MessageEntity.toStub(): MessageEntityStub {
    return MessageEntityStub(
        id = this.id,
        conversationId = this.conversationId,
        parentMessageId = this.parentMessageId,
        role = this.role,
        text = this.text,
        status = this.status,
        modelIdentifier = this.modelIdentifier,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        errorMessage = this.errorMessage,
        imageAttachmentsJson = this.imageAttachmentsJson
    )
}

val MessageEntity.imageAttachments: List<PersistedMessageImageAttachment>
    get() {
        val json = Json { ignoreUnknownKeys = true }
        val jsonStr = this.imageAttachmentsJson ?: return emptyList()
        return try {
            json.decodeFromString<List<PersistedMessageImageAttachment>>(jsonStr)
        } catch (e: Exception) {
            emptyList()
        }
    }

val MessageEntityStub.imageAttachments: List<PersistedMessageImageAttachment>
    get() {
        val json = Json { ignoreUnknownKeys = true }
        val jsonStr = this.imageAttachmentsJson ?: return emptyList()
        return try {
            json.decodeFromString<List<PersistedMessageImageAttachment>>(jsonStr)
        } catch (e: Exception) {
            emptyList()
        }
    }
