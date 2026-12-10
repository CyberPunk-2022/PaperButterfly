package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.appText
import com.xhyyxl.paperbutterfly.domain.TurnExecutionRecord
import com.xhyyxl.paperbutterfly.domain.StepKind
import com.xhyyxl.paperbutterfly.domain.TurnPhase
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.ActivityKind
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatActivity
import com.xhyyxl.paperbutterfly.domain.ChatImageSearch
import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import com.xhyyxl.paperbutterfly.domain.ChatMediaAvailability
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatResponseEvent
import com.xhyyxl.paperbutterfly.domain.ChatTurnContext
import com.xhyyxl.paperbutterfly.domain.ChatWebTurn
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan
import com.xhyyxl.paperbutterfly.domain.ChatCreationTools
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.ImageCreationAgent
import com.xhyyxl.paperbutterfly.domain.ImageReferencePlanner
import com.xhyyxl.paperbutterfly.domain.ImageDisplaySearchResult
import com.xhyyxl.paperbutterfly.domain.MediaGenerationClient
import com.xhyyxl.paperbutterfly.domain.MediaPreferences
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.SearchPhase
import com.xhyyxl.paperbutterfly.domain.SubmittedVideoTask
import com.xhyyxl.paperbutterfly.domain.VerifiedPortraits
import com.xhyyxl.paperbutterfly.domain.VideoCreationAgent
import com.xhyyxl.paperbutterfly.domain.WebResearchOptions
import com.xhyyxl.paperbutterfly.domain.WebPageFetchResult
import com.xhyyxl.paperbutterfly.domain.WebPageReader
import com.xhyyxl.paperbutterfly.domain.asChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.gateway.GalleryManifest
import com.xhyyxl.paperbutterfly.domain.referenceSources
import com.xhyyxl.paperbutterfly.domain.supportsDeepSeekWebSearch
import com.xhyyxl.paperbutterfly.ui.chat.markdown.GalleryImageLoader
import com.xhyyxl.paperbutterfly.ui.chat.markdown.displayedGalleryImages
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.util.Base64
import java.util.UUID

/**
 * 普通回复（含联网搜索、图片理解）及创作辅助的完整执行流水线。
 * - preparation != null → 普通回复路径
 * - fallbackCreation != null → 创作路径（模型工具调用 + 兜底补步）
 *
 * 与 iOS ReplyTask 对齐。
 */
internal class ReplyTask(
    private val preparation: ChatTurnPlanner.Route.Reply?,
    private val fallbackCreation: ChatCreationPlan?,
    private val env: TurnTaskEnv
) : TurnTask {

    private val appContext get() = env.appContext
    private val conversationId get() = env.conversationId
    private val messageRepository get() = env.messageRepository
    private val apiKeyStore get() = env.apiKeyStore
    private val chatResponder get() = env.chatResponder
    private val imageUnderstandingPipeline get() = env.imageUnderstandingPipeline
    private val state get() = env.state
    private val progress get() = env.progress
    private val searchImages get() = env.searchImages
    private val loadSearchPreview get() = env.loadSearchPreview
    private val json get() = env.json
    private val webPageReader get() = env.webPageReader

    private val mediaPreferences = MediaPreferences(env.appContext)
    private val allowsGenerativeUI: Boolean get() = state.conversation?.allowsGenerativeUI != false

    override suspend fun execute(userMessage: MessageEntity, assistantMessage: MessageEntity) {
        val content = userMessage.text
        var isCreation = false
        try {
            val rawHistory = messageRepository.getMessagesByConversation(conversationId)
            val attachmentIds = TurnTaskEnv.deserializeAttachments(userMessage.imageAttachmentsJson).map { it.id }
            isCreation = fallbackCreation != null

            // 初始化执行记录，phase = CONTEXT_ASSEMBLY
            updateLiveDetails { it.copy(executionRecord = TurnExecutionRecord(phase = TurnPhase.CONTEXT_ASSEMBLY)) }

            val webTurn = ChatWebTurn(content) {
                rawHistory.asReversed().asSequence().filter {
                    it.role == MessageEntity.ROLE_ASSISTANT && it.status == MessageEntity.STATUS_COMPLETED
                }.mapNotNull { it.responseDetailsJson.asChatResponseDetails() }.firstOrNull { it.referenceSources.isNotEmpty() }
            }
            val links = webTurn.pageLinks(preparation?.pageLinks.orEmpty())
            val imageLookup = preparation?.imageLookup?.takeIf { webTurn.allowsSearch }
            val inspectionQuestion = content.takeIf { preparation?.inspectImages == true }
            val searchKey = if (webTurn.allowsSearch) withContext(Dispatchers.IO) {
                apiKeyStore.getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID)?.trim()?.takeIf { it.isNotEmpty() }
            } else null
            var prefetchedImages: ImageDisplaySearchResult? = null
            progress.response.value = LiveChatResponse(assistantMessage.id, ChatResponseDetails())

            // ── 阶段 1: 图片预搜快捷路径 ────────────────────────────────
            if (imageLookup?.imagesOnly == true && links.isEmpty()) {
                updateLiveDetails { it.copy(executionRecord = it.executionRecord?.copy(phase = TurnPhase.PREFETCH)) }
                val initial = searchDisplayImages(imageLookup, searchKey, rawHistory, userMessage.id, inspectionQuestion)
                val main = state.model
                val imageModel = main?.let { if (it.hasVisionCapability()) it else configuredVisionModel(it) }
                val imageProvider = imageModel?.let { model ->
                    if (model.id == main?.id) state.provider else state.availableProviders.firstOrNull { it.id == model.providerId }
                }
                if (initial.images.isNotEmpty()) {
                    if (!initial.handledVisualAnalysis && initial.images.any { it.caption == null } &&
                        imageModel?.hasVisionCapability() == true && imageProvider != null
                    ) {
                        val described = describeWebImages(initial.images, content, imageModel, imageProvider, limit = 2)
                        updateLiveDetails { it.copy(webImages = described) }
                    }
                    currentCoroutineContext().ensureActive()
                    completeAssistantReply(assistantMessage, imageLookup.reply(initial.images, null), env)
                    return
                }
                if (VerifiedPortraits.forImageQuery(appContext, imageLookup.query) != null && initial.notice != null) {
                    completeAssistantReply(assistantMessage, initial.notice, env)
                    return
                }
                prefetchedImages = initial
            }

            // ── 阶段 2: 上下文组装 ────────────────────────────────────────
            updateLiveDetails { it.copy(executionRecord = it.executionRecord?.copy(phase = TurnPhase.CONTEXT_ASSEMBLY)) }
            val mainModel = state.model ?: throw IllegalStateException("主模型未设置")
            val mainProvider = state.provider ?: throw IllegalStateException("主服务商未设置")
            val usesWebSearch = webTurn.allowsSearch && supportsDeepSeekWebSearch(mainProvider.baseUrl, mainModel.modelIdentifier)
            val visionModel = configuredVisionModel(mainModel)
            val visionProvider = visionModel?.let { vm -> state.availableProviders.firstOrNull { it.id == vm.providerId } }

            val hasAttachments = TurnTaskEnv.deserializeAttachments(userMessage.imageAttachmentsJson).isNotEmpty()
            val hasWebImages = preparation?.referencedImages?.isNotEmpty() == true
            if (hasAttachments || hasWebImages) {
                updateLiveDetails { it.copy(executionRecord = it.executionRecord?.beginStep(StepKind.IMAGE_UNDERSTANDING)) }
            }
            val processedHistory = imageUnderstandingPipeline.prepareMessages(
                // 进度消息不加入模型上下文
                messages = rawHistory.filterNot { it.executionMode == MessageEntity.EXECUTION_MODE_PROGRESS_REPORT },
                mainModel = mainModel,
                visionModel = visionModel,
                visionProvider = visionProvider,
                userQuestion = content,
                selectedAttachmentIDs = if (fallbackCreation != null) emptySet() else preparation?.referencedImages
                    ?.filterIsInstance<ChatImageReference.Attachment>()?.map { it.id }?.toSet(),
                onStatus = { status ->
                    progress.status.value = status
                    updateLiveDetails { it.startImageActivity(status) }
                }
            )
            updateLiveDetails { it.completeImageActivity() }
            if (hasAttachments || hasWebImages) {
                updateLiveDetails { it.copy(executionRecord = it.executionRecord?.finishStep(StepKind.IMAGE_UNDERSTANDING)) }
            }

            var displayImages = if (webTurn.allowsNetwork) preparation?.displayImages.orEmpty() else emptyList()
            updateLiveDetails { it.copy(webImages = displayImages) }
            val fetchedPages = links.map { url ->
                progress.status.value = "正在读取网页…"
                updateLiveDetails { it.startPageFetch(url) }
                updateLiveDetails { it.copy(executionRecord = it.executionRecord?.beginStep(StepKind.PAGE_FETCH)) }
                webPageReader.fetch(url, question = content, pageCount = links.size, sameHostRedirectsOnly = webTurn.isHistorical(url)).also { result ->
                    updateLiveDetails { it.finishPageFetch(result) }
                    updateLiveDetails { it.copy(executionRecord = it.executionRecord?.finishStep(StepKind.PAGE_FETCH)) }
                }
            }
            val imageSearch = imageLookup?.let {
                prefetchedImages ?: searchDisplayImages(it, searchKey, rawHistory, userMessage.id, inspectionQuestion)
            }
            if (imageSearch != null) displayImages = imageSearch.images
            val imageModel = if (mainModel.hasVisionCapability()) mainModel else visionModel
            val imageProvider = if (mainModel.hasVisionCapability()) mainProvider else visionProvider
            if (displayImages.isNotEmpty() && imageSearch?.handledVisualAnalysis != true && inspectionQuestion != null &&
                imageModel?.hasVisionCapability() == true && imageProvider != null
            ) {
                displayImages = describeWebImages(displayImages, inspectionQuestion, imageModel, imageProvider)
            }
            updateLiveDetails { it.copy(webImages = displayImages, imageComparison = preparation?.compareImages == true) }
            currentCoroutineContext().ensureActive()

            // ── 阶段 3: 模型请求 ──────────────────────────────────────────
            progress.status.value = appText("正在请求 {model}…").replace("{model}", mainModel.displayName)
            updateLiveDetails { it.copy(executionRecord = it.executionRecord
                ?.copy(phase = TurnPhase.MODEL_REQUEST)
                ?.beginStep(StepKind.MODEL_REQUEST)) }
            messageRepository.updateMessage(
                assistantMessage.copy(responseDetailsJson = progress.responseDetailsJson(ActivityState.RUNNING))
            )

            val searchAgain: (suspend (String) -> ImageDisplaySearchResult)? =
                if (imageLookup != null && imageSearch?.query != null && imageSearch.images.isEmpty() && searchKey != null) {
                    val attempted = mutableSetOf(imageQueryKey(imageSearch.query))
                    var found: ImageDisplaySearchResult? = null
                    { query: String ->
                        found ?: if (attempted.add(imageQueryKey(query))) {
                            searchDisplayImages(query, searchKey, imageLookup.count, inspectionQuestion).also {
                                if (it.images.isNotEmpty()) found = it
                            }
                        } else ImageDisplaySearchResult(query = query, notice = "这个搜索词本轮已试过，请改用同一主体的其他名称或解释已有结果。")
                    }
                } else null

            val research = WebResearchOptions.automatic(
                content, fetchedPages.isNotEmpty(), searchKey, searchAgain,
                searchFirst = webTurn.requestsWebSearch && links.isEmpty() && imageLookup == null
            )
            val media = mediaAvailability()
            currentCoroutineContext().ensureActive()

            val previousReply = rawHistory.lastOrNull {
                it.role == MessageEntity.ROLE_ASSISTANT && it.status == MessageEntity.STATUS_COMPLETED
            }?.text
            val dispatched = mutableSetOf<CreatedMedia.Kind>()
            val creationTools = ChatCreationTools(media.imageConfigured, media.videoConfigured,
                fallbackCreation != null || ChatTurnPlanner.allowsModelCreation(content, previousReply)) { tool, prompt ->
                val current = messageRepository.getMessageById(assistantMessage.id)
                val history = rawHistory.filterNot { it.id == assistantMessage.id } + listOfNotNull(current)
                val plan = if (fallbackCreation != null) {
                    val step = fallbackCreation.steps.firstOrNull { it.mediaKind == tool.kind }
                        ?: return@ChatCreationTools ChatCreationTools.Result.Message("这项创作不在用户本轮要求中。")
                    val generatedImage = progress.response.value?.details?.media?.lastOrNull { it.kind == CreatedMedia.Kind.IMAGE }
                        ?.let { ChatImageReference.Attachment(it.id) }
                    val resolved = step.usingPreviousImage(generatedImage)
                    if (resolved == ChatCreationPlan.Step.ImageToVideo(ChatCreationPlan.ImageInput.PreviousStep)) {
                        return@ChatCreationTools ChatCreationTools.Result.Message("需要先完成用户要求的生图。")
                    }
                    ChatCreationPlan(content, listOf(resolved), usesConversationContext = false)
                } else ChatTurnPlanner.planTool(tool, content, attachmentIds) {
                    latestImageReferences(history, excluding = userMessage.id)
                }
                dispatched.add(tool.kind)
                val stepKind = if (tool.kind == CreatedMedia.Kind.IMAGE) StepKind.IMAGE_CREATION else StepKind.VIDEO_CREATION
                updateLiveDetails { it.copy(executionRecord = it.executionRecord?.beginStep(stepKind)) }
                val countBefore = progress.response.value?.details?.media.orEmpty().size
                try {
                    val message = executeCreation(plan, history, assistantMessage, preparedPrompt = prompt)
                    val generated = progress.response.value?.details?.media.orEmpty().size > countBefore
                    updateLiveDetails { it.copy(executionRecord = it.executionRecord?.finishStep(stepKind, failed = !generated)) }
                    if (generated) ChatCreationTools.Result.Generated else ChatCreationTools.Result.Message(message)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    updateLiveDetails { it.copy(executionRecord = it.executionRecord?.finishStep(stepKind, failed = true)) }
                    val message = error.message ?: "创作工具调用失败。"
                    markCreationFailed(message)
                    ChatCreationTools.Result.Message(message)
                }
            }

            val evidence = preparation?.referencedImages?.takeIf { preparation.referencesHistory || it.isEmpty() }?.let {
                referencedImageEvidence(it, preparation.referencedPositions, rawHistory, userMessage.id, content, imageModel, imageProvider, webTurn.allowsNetwork)
            }
            val useGenerativeUI = allowsGenerativeUI && OpenUIRuntime.enabled(appContext)
            val opening = rawHistory.firstOrNull()?.takeIf {
                state.conversation?.characterId != null && it.role == MessageEntity.ROLE_ASSISTANT &&
                    it.status == MessageEntity.STATUS_COMPLETED && it.clientRequestId == null
            }
            val roleVoice = state.conversation?.characterId?.let {
                AppLocalization.prompt("character.voice") { "你就是你扮演的角色。括号内的动作、神态和心理描写使用第一人称或省略主语，避免第三人称指代，例如用「他」「她」或角色名指代自己。" }
            }
            val systemPrompt = listOfNotNull(
                conversationPrompt()?.takeIf { it.isNotBlank() },
                roleVoice,
                opening?.let { appText("【角色已经说过的开场白】\n", "[Opening line already spoken by the character]\n") + it.text }
            ).joinToString("\n\n")
            val systemMessages = listOfNotNull(systemPrompt.takeIf { it.isNotEmpty() }?.let {
                MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = it)
            })
            val historyWithEvidence = processedHistory.filterNot { it.id == opening?.id }.map {
                if (evidence != null && it.id == userMessage.id) it.copy(text = it.text + "\n\n" + evidence) else it
            }
            var toolLoopStopped = false
            val pendingProgressReports = mutableListOf<String>()
            val request = ChatRequest(
                provider = mainProvider,
                model = mainModel,
                apiKey = apiKeyStore.getApiKey(mainProvider.id),
                history = systemMessages + historyWithEvidence,
                allowsGenerativeUI = allowsGenerativeUI,
                webSearchEnabled = usesWebSearch,
                turnContext = ChatTurnContext(fetchedPages = fetchedPages, displayImages = displayImages,
                    imageOrigin = if (imageLookup != null) ChatTurnContext.ImageOrigin.WEB_SEARCH else ChatTurnContext.ImageOrigin.USER_LINK,
                    imageSearchNotice = imageSearch?.takeIf { it.notice != null }?.modelEvidence,
                    mediaAvailability = media, sourceNotice = webTurn.sourceNotice,
                    cardPrompt = if (fallbackCreation == null && useGenerativeUI) {
                        val recentQuestions = rawHistory.asReversed()
                            .filter { it.id != userMessage.id && it.role == MessageEntity.ROLE_USER }
                            .take(2).map { it.text }
                        OpenUIRuntime.promptFor(listOf(content) + recentQuestions,
                            network = webTurn.allowsNetwork, searchImages = !searchKey.isNullOrBlank())
                    } else null
                ),
                onEvent = { event ->
                    if (event == ChatResponseEvent.ToolLoopStopped) toolLoopStopped = true
                    handleResponseEvent(event, onProgressReport = { text -> pendingProgressReports.add(text) })
                },
                webResearch = research,
                creationTools = creationTools
            )

            val imagesOnly = imageLookup?.imagesOnly == true && links.isEmpty()
            var reply = try {
                chatResponder.respond(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (!imagesOnly || progress.response.value?.details?.webImages.isNullOrEmpty()) throw error
                ""
            }
            currentCoroutineContext().ensureActive()
            updateLiveDetails { it.copy(executionRecord = it.executionRecord?.finishStep(StepKind.MODEL_REQUEST)) }

            // 把本轮收集到的进度消息批量写入库，保证在正式回复前呈现
            for (reportText in pendingProgressReports) {
                val conversationId = state.conversation?.id ?: break
                messageRepository.insertMessage(
                    com.xhyyxl.paperbutterfly.data.entity.MessageEntity(
                        conversationId = conversationId,
                        role = MessageEntity.ROLE_ASSISTANT,
                        text = reportText,
                        status = MessageEntity.STATUS_COMPLETED,
                        executionMode = MessageEntity.EXECUTION_MODE_PROGRESS_REPORT
                    )
                )
            }

            val recoveredImages = progress.response.value?.details?.webImages.orEmpty()
            if (imagesOnly && imageLookup != null && recoveredImages.isNotEmpty()) {
                completeAssistantReply(assistantMessage, imageLookup.reply(recoveredImages, null), env)
                return
            }

            // ── 阶段 4: 创作兜底补步 ──────────────────────────────────────
            if (fallbackCreation != null && !toolLoopStopped) {
                val generatedImage = progress.response.value?.details?.media?.lastOrNull { it.kind == CreatedMedia.Kind.IMAGE }
                    ?.let { ChatImageReference.Attachment(it.id) }
                val remaining = fallbackCreation.steps.filterNot { it.mediaKind in dispatched }
                if (remaining.isNotEmpty() && (dispatched.isEmpty() || generatedImage != null)) {
                    updateLiveDetails { it.copy(executionRecord = it.executionRecord?.copy(phase = TurnPhase.CREATION)) }
                    messageRepository.updateMessage(
                        assistantMessage.copy(responseDetailsJson = progress.responseDetailsJson(ActivityState.RUNNING))
                    )
                    val pending = fallbackCreation.copy(steps = remaining.map { it.usingPreviousImage(generatedImage) })
                    val current = messageRepository.getMessageById(assistantMessage.id)
                    val history = rawHistory.filterNot { it.id == assistantMessage.id } + listOfNotNull(current)
                    reply = executeCreation(pending, history, assistantMessage)
                }
            }

            if (preparation != null && useGenerativeUI && webTurn.allowsNetwork &&
                preparation.imageLookup == null && preparation.referencedImages == null &&
                preparation.displayImages.isEmpty() && attachmentIds.isEmpty() && ChatWebImage.allowsAutomaticPortrait(content)) {
                val profile = com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser.parse(reply, widgetsEnabled = true)
                    .filterIsInstance<com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock.OpenUI>()
                    .mapNotNull { block -> OpenUIRuntime.result(block.program)?.optJSONObject("portraitSubject")?.let {
                        kotlinx.serialization.json.Json.decodeFromString<ChatWidget.Profile>(it.toString())
                    } }.singleOrNull()
                val verified = VerifiedPortraits.forIntroduction(appContext, content)
                if (verified != null) {
                    val matchingProfile = profile?.takeIf { VerifiedPortraits.forImageQuery(appContext, it.title)?.url == verified.url }
                    loadVerifiedPortrait(verified, content, matchingProfile)
                } else if (profile != null && content.contains(profile.title, ignoreCase = true)) {
                    loadProfilePortraits(profile, fetchedPages, searchKey)
                }
            }

            check(reply.isNotBlank()) { "模型没有返回可显示的回答。" }
            // 正常完成，标记 FINISHED
            updateLiveDetails { it.copy(executionRecord = it.executionRecord?.copy(phase = TurnPhase.FINISHED)) }
            completeAssistantReply(assistantMessage, reply, env)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error !is CancellationException && isCreation) markCreationFailed(error.message.orEmpty())
            throw error
        }
    }

    // ── 헬퍼 메서드들 ────────────────────────────────────────────────────────

    private suspend fun mediaClient(kind: CreatedMedia.Kind): MediaGenerationClient? {
        val settings = mediaPreferences.settings(kind)
        if (settings.model.isBlank()) return null
        val stored = withContext(Dispatchers.IO) { apiKeyStore.getApiKey(mediaPreferences.credentialId(kind)) }
        val key = mediaPreferences.key(stored, settings)
        if (key.isNullOrBlank()) return null
        return MediaGenerationClient(settings, key)
    }

    suspend fun mediaAvailability(): ChatMediaAvailability {
        suspend fun isConfigured(kind: CreatedMedia.Kind): Boolean = try {
            mediaClient(kind) != null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { false }
        return ChatMediaAvailability(isConfigured(CreatedMedia.Kind.IMAGE), isConfigured(CreatedMedia.Kind.VIDEO))
    }

    /** 供 resumeVideo 查询视频客户端。 */
    suspend fun mediaClientPublic(kind: CreatedMedia.Kind): MediaGenerationClient? = mediaClient(kind)

    /** 供 resumeVideo 等待视频任务。 */
    suspend fun waitForVideoPublic(task: SubmittedVideoTask, client: MediaGenerationClient, assistant: MessageEntity) {
        waitForVideo(task, client, assistant)
    }

    internal suspend fun executeCreation(plan: ChatCreationPlan, history: List<MessageEntity>,
                                         assistant: MessageEntity, preparedPrompt: String? = null): String {
        val required = plan.steps.map { it.capability }.toSet()
        val image = if (ChatCreationPlan.Capability.IMAGE in required) mediaClient(CreatedMedia.Kind.IMAGE) else null
        val video = if (ChatCreationPlan.Capability.TEXT_TO_VIDEO in required || ChatCreationPlan.Capability.IMAGE_TO_VIDEO in required) {
            mediaClient(CreatedMedia.Kind.VIDEO)
        } else null
        val capabilities = buildSet {
            if (image != null) add(ChatCreationPlan.Capability.IMAGE)
            if (video != null) addAll(listOf(ChatCreationPlan.Capability.TEXT_TO_VIDEO, ChatCreationPlan.Capability.IMAGE_TO_VIDEO))
        }
        plan.preflightMessage(capabilities)?.let { return if (capabilities.containsAll(required)) it else "$it 可在设置的「创作模型」中配置。" }

        val prompt = preparedPrompt ?: creationPrompt(plan, history.filterNot { it.id == assistant.parentMessageId })
            ?: return "前文的画面设定还不够明确。你可以补一句想画的角色或场景，我就可以继续生成。"
        var output: CreatedMedia? = null
        for (step in plan.steps) {
            currentCoroutineContext().ensureActive()
            when (step) {
                is ChatCreationPlan.Step.Image -> {
                    checkNotNull(image)
                    val format = mediaPreferences.imageFormat()
                    val supplied = (step.references as? ChatCreationPlan.ImageReferences.Input)
                        ?.let { imageInputs(it.source, history, ChatWebTurn.allowsNetwork(plan.request)) }.orEmpty()
                    val key = withContext(Dispatchers.IO) { apiKeyStore.getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID)?.trim().orEmpty() }
                    val planner = ImageReferencePlanner(model = ::runCreativeAgent,
                        search = { query -> searchImages(query, key) },
                        sample = { img -> GalleryImageLoader.sample(img, logReference = true) },
                        emit = { activity ->
                            if (activity.state == ActivityState.RUNNING) progress.status.value = "正在为生图准备参考图…"
                            updateLiveDetails { it.recordResearchActivity(activity) }
                        })
                    progress.status.value = "正在规划生图任务…"
                    val brief = if (plan.steps.size > 1) "先生成一张静态图，作为视频参考。\n$prompt" else prompt
                    val task = planner.prepare(plan.request, brief, step.references, supplied, format, key.isNotEmpty() && ChatWebTurn(plan.request).allowsSearch)
                    progress.status.value = "生图 Agent 正在整理提示词…"
                    val result = ImageCreationAgent(model = ::runCreativeAgent).run(task, format, image) {
                        progress.status.value = "生图 Agent 正在生成图片…"
                        updateLiveDetails { it.startCreation(CreatedMedia.Kind.IMAGE) }
                    }
                    output = when (result) {
                        is MediaGenerationClient.ImageResult.Link -> CreatedMedia(CreatedMedia.Kind.IMAGE, result.url).also { saveCreatedResult(it, assistant) }
                        is MediaGenerationClient.ImageResult.Bytes -> CreatedMedia(CreatedMedia.Kind.IMAGE, null).also { saveCreatedResult(it, assistant, result.data) }
                    }
                }
                ChatCreationPlan.Step.TextToVideo, is ChatCreationPlan.Step.ImageToVideo -> {
                    if (progress.response.value?.details?.videoTask != null) {
                        return "已有视频任务待查询，请先查询原任务的结果。"
                    }
                    checkNotNull(video)
                    val references = mutableListOf<MediaGenerationClient.VideoReference>()
                    if (step is ChatCreationPlan.Step.ImageToVideo) {
                        val urls = if (step.input == ChatCreationPlan.ImageInput.PreviousStep && output != null) {
                            listOf(createdImageInput(output, assistant.id, ChatWebTurn.allowsNetwork(plan.request)))
                        } else imageInputs(step.input, history, ChatWebTurn.allowsNetwork(plan.request))
                        references.addAll(urls.map { MediaGenerationClient.VideoReference(MediaGenerationClient.ReferenceKind.IMAGE, it) })
                    }
                    for (url in WebPageReader.links(plan.request, limit = 12)) {
                        if (!ChatWebTurn.allowsNetwork(plan.request)) break
                        val safe = com.xhyyxl.paperbutterfly.domain.ChatWebImage.secureUrl(url.toASCIIString()) ?: continue
                        val kind = when (safe.path.substringAfterLast('.', "").lowercase()) {
                            "mp4", "mov" -> MediaGenerationClient.ReferenceKind.VIDEO
                            "mp3", "wav", "m4a" -> MediaGenerationClient.ReferenceKind.AUDIO
                            else -> continue
                        }
                        references.add(MediaGenerationClient.VideoReference(kind, safe.toASCIIString()))
                    }
                    progress.status.value = "视频 Agent 正在准备镜头…"
                    val task = VideoCreationAgent(model = ::runCreativeAgent).submit(plan.request, prompt, references, video) {
                        progress.status.value = "视频 Agent 正在提交任务…"
                        updateLiveDetails { it.startCreation(CreatedMedia.Kind.VIDEO, "提交任务") }
                    }
                    updateLiveDetails { it.copy(videoTask = task) }
                    persistMediaDetails(assistant.id)
                    waitForVideo(task, video, assistant)
                }
            }
        }
        return when {
            video == null -> appText("图片已生成。")
            image == null -> appText("视频已生成。")
            else -> appText("图片和视频已生成。")
        }
    }

    internal suspend fun waitForVideo(task: SubmittedVideoTask, client: MediaGenerationClient, assistant: MessageEntity) {
        repeat(120) { attempt ->
            if (attempt > 0) delay(4_000)
            when (val st = client.videoState(task)) {
                MediaGenerationClient.VideoState.Queued -> {
                    progress.status.value = "视频正在排队…"
                    updateLiveDetails { it.recordCreation(CreatedMedia.Kind.VIDEO, ActivityState.RUNNING, "排队中") }
                }
                MediaGenerationClient.VideoState.Running -> {
                    progress.status.value = "正在生成视频…"
                    updateLiveDetails { it.recordCreation(CreatedMedia.Kind.VIDEO, ActivityState.RUNNING, "生成中") }
                }
                is MediaGenerationClient.VideoState.Succeeded -> {
                    saveCreatedResult(CreatedMedia(CreatedMedia.Kind.VIDEO, st.url), assistant)
                    return
                }
                is MediaGenerationClient.VideoState.Failed -> {
                    updateLiveDetails { it.copy(videoTask = null).recordCreation(CreatedMedia.Kind.VIDEO, ActivityState.FAILED, error = st.message) }
                    throw MediaGenerationClient.Failure(st.message)
                }
            }
        }
        throw MediaGenerationClient.Failure("视频仍在服务端生成，可以稍后查询结果。")
    }

    private suspend fun saveCreatedResult(media: CreatedMedia, assistant: MessageEntity, bytes: ByteArray? = null) {
        try {
            ImageAttachmentStore.saveCreatedMedia(appContext, media, conversationId, assistant.id, bytes)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (media.remoteUrl == null) throw failure
        }
        updateLiveDetails { details ->
            details.copy(media = details.media + media, videoTask = if (media.kind == CreatedMedia.Kind.VIDEO) null else details.videoTask)
                .recordCreation(media.kind, ActivityState.COMPLETED)
        }
        persistMediaDetails(assistant.id)
    }

    private suspend fun persistMediaDetails(messageId: String) {
        val details = progress.response.value?.details ?: return
        val message = messageRepository.getMessageById(messageId) ?: return
        messageRepository.updateMessage(message.copy(responseDetailsJson = kotlinx.serialization.json.Json.encodeToString(details)))
    }

    private fun markCreationFailed(error: String) { updateLiveDetails { it.failActiveCreation(error) } }

    private fun updateLiveDetails(transform: (ChatResponseDetails) -> ChatResponseDetails) = env.updateLiveDetails(transform)

    private suspend fun creationPrompt(plan: ChatCreationPlan, earlierMessages: List<MessageEntity>): String? {
        val request = plan.request.replace(Regex("https?://[^\\s，。；]+", RegexOption.IGNORE_CASE), "").trim()
        if (!plan.usesConversationContext) return request
        val earlier = earlierMessages.filter {
            it.status == MessageEntity.STATUS_COMPLETED &&
                (it.role == MessageEntity.ROLE_USER || it.role == MessageEntity.ROLE_ASSISTANT) && it.text.isNotBlank()
        }.takeLast(8).map { "${appText(if (it.role == MessageEntity.ROLE_USER) "用户" else "助手")} ${it.text.take(1_200)}" }
        val setting = conversationPrompt()?.trim().orEmpty()
        if (earlier.isEmpty() && setting.isEmpty()) return null
        progress.status.value = "正在根据前文整理画面设定…"
        val settingLabel = appText("会话设定", "Conversation setting")
        val context = listOfNotNull(setting.takeIf { it.isNotEmpty() }?.let { "$settingLabel ${it.take(1_200)}" }) + earlier
        val contextLabel = appText("前文", "Earlier conversation")
        val requestLabel = appText("当前创作请求", "Current creation request")
        val provider = checkNotNull(state.provider) { "主服务商未设置。" }
        val model = checkNotNull(state.model) { "主模型未设置。" }.copy(maximumOutputTokens = 512)
        val key = withContext(Dispatchers.IO) { apiKeyStore.getApiKey(provider.id) }
        val description = chatResponder.respond(ChatRequest(provider, model, key, listOf(
            MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = ChatCreationPlan.CONTEXT_INSTRUCTIONS),
            MessageEntityStub(role = MessageEntity.ROLE_USER, text = "$contextLabel\n${context.joinToString("\n\n")}\n\n$requestLabel\n$request")
        )))
        currentCoroutineContext().ensureActive()
        return plan.resolvedPrompt(description, request)
    }

    private fun conversationPrompt(): String? {
        val stored = state.conversation?.systemPrompt
        val profile = state.character ?: return stored
        return if (AppLocalization.language == AppLanguage.ENGLISH && profile.systemPrompt == stored) {
            profile.systemPrompt(AppLanguage.ENGLISH)
        } else stored
    }

    private suspend fun requestText(instructions: String, input: String, maximumOutputTokens: Int): String {
        val provider = checkNotNull(state.provider) { "主服务商未设置。" }
        val model = checkNotNull(state.model) { "主模型未设置。" }.copy(maximumOutputTokens = maximumOutputTokens)
        val key = withContext(Dispatchers.IO) { apiKeyStore.getApiKey(provider.id) }
        return chatResponder.respond(ChatRequest(provider, model, key, listOf(
            MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = instructions),
            MessageEntityStub(role = MessageEntity.ROLE_USER, text = input)
        )))
    }

    private suspend fun runCreativeAgent(instructions: String, input: String): String =
        requestText(instructions, input, maximumOutputTokens = 2_048)

    private fun handleResponseEvent(event: ChatResponseEvent, onProgressReport: (String) -> Unit = {}) {
        when (event) {
            is ChatResponseEvent.Status -> progress.status.value = event.text
            is ChatResponseEvent.ResearchActivity -> {
                updateLiveDetails { it.recordResearchActivity(event.activity) }
                progress.status.value = if (event.activity.state == ActivityState.RUNNING) "正在${event.activity.title}…" else "正在整理资料…"
            }
            is ChatResponseEvent.ContextTrimmed -> updateLiveDetails { it.recordContextTrim(event.omittedMessages) }
            ChatResponseEvent.ToolLoopStopped -> Unit
            is ChatResponseEvent.Reasoning -> {
                if (progress.response.value?.details?.runningWebActivity == null) progress.status.value = "正在思考…"
            }
            is ChatResponseEvent.ReasoningStepCompleted -> Unit
            is ChatResponseEvent.WebSearch -> {
                updateLiveDetails { it.record(event, includeReasoning = false) }
                if (event.phase != SearchPhase.SUMMARY) {
                    val title = progress.response.value?.details?.runningWebActivity?.title
                    progress.status.value = if (title == null) "正在整理资料…" else "正在$title…"
                }
            }
            ChatResponseEvent.Answer -> progress.status.value = "正在回答…"
            is ChatResponseEvent.ProgressReport -> onProgressReport(event.text)
        }
    }

    private fun configuredVisionModel(mainModel: com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity? = state.model): com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity? {
        val m = mainModel ?: return null
        if (m.hasVisionCapability()) return null
        val configuredId = state.conversation?.visionModelProfileId
        if (configuredId != null) return state.availableModels.firstOrNull { it.id == configuredId }
        return state.availableModels.firstOrNull { it.hasVisionCapability() }
    }

    private fun latestImageReferences(history: List<MessageEntity>, excluding: String): List<ChatImageReference> {
        for (message in history.asReversed()) {
            if (message.id == excluding) continue
            val details = message.responseDetailsJson.asChatResponseDetails()
            val created = details?.media.orEmpty().filter { it.kind == CreatedMedia.Kind.IMAGE }.map { ChatImageReference.Attachment(it.id) }
            if (message.status != MessageEntity.STATUS_COMPLETED) {
                if (created.isNotEmpty()) return created
                continue
            }
            val attachments = TurnTaskEnv.deserializeAttachments(message.imageAttachmentsJson).map { ChatImageReference.Attachment(it.id) }
            val local = attachments + created
            val candidates = details?.webImages.orEmpty()
            details?.galleryManifest?.resolve(message.id, local + webReferences(candidates))?.let { return it }
            val references = local + webReferences(displayedGalleryImages(message.text, candidates, allowsGenerativeUI))
            if (references.isNotEmpty()) return references
        }
        return emptyList()
    }

    private fun webReferences(images: List<ChatWebImage>): List<ChatImageReference> = images.mapNotNull { image ->
        ChatWebImage.secureUrl(image.url)?.let { ChatImageReference.Web(it.toASCIIString()) }
    }

    private fun imageQueryKey(text: String): String = text.trim().replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)

    private suspend fun imageInputs(input: ChatCreationPlan.ImageInput, history: List<MessageEntity>, allowsNetwork: Boolean): List<String> {
        if (input !is ChatCreationPlan.ImageInput.Assets) throw MediaGenerationClient.Failure("缺少可用的参考图。")
        require(input.images.size <= 4) { "最多支持 4 张参考图，请指定需要使用的图片序号。" }
        return input.images.map { reference ->
            when (reference) {
                is ChatImageReference.Web -> {
                    require(allowsNetwork) { "本轮已关闭联网，请上传参考图后重试。" }
                    reference.url
                }
                is ChatImageReference.Attachment -> attachmentInput(reference.id, history, allowsNetwork)
            }
        }
    }

    private suspend fun attachmentInput(id: String, history: List<MessageEntity>, allowsNetwork: Boolean): String {
        for (message in history.asReversed()) {
            TurnTaskEnv.deserializeAttachments(message.imageAttachmentsJson).firstOrNull { it.id == id }?.let { return encodedImage(File(it.fileURL)) }
            message.responseDetailsJson.asChatResponseDetails()?.media?.firstOrNull {
                it.id == id && it.kind == CreatedMedia.Kind.IMAGE
            }?.let { return createdImageInput(it, message.id, allowsNetwork) }
        }
        throw MediaGenerationClient.Failure("找不到参考图，请重新上传或贴上图片链接。")
    }

    private suspend fun createdImageInput(image: CreatedMedia, messageId: String, allowsNetwork: Boolean): String {
        val file = ImageAttachmentStore.createdFile(appContext, image, conversationId, messageId)
        if (file != null && file.isFile) return encodedImage(file)
        require(allowsNetwork) { "本轮已关闭联网，无法读取远程参考图。" }
        return image.remoteUrl ?: throw MediaGenerationClient.Failure("无法读取生成的参考图。")
    }

    private suspend fun encodedImage(file: File): String = withContext(Dispatchers.IO) {
        "data:image/jpeg;base64,${Base64.getEncoder().encodeToString(ImageAttachmentStore.imageForRequest(file))}"
    }

    private suspend fun searchDisplayImages(
        lookup: ChatWebImage.Lookup, apiKey: String?, history: List<MessageEntity>,
        currentUserId: String, inspectionQuestion: String?
    ): ImageDisplaySearchResult {
        if (lookup.refersToPreviousSearch) {
            val message = history.lastOrNull { it.role == MessageEntity.ROLE_ASSISTANT && it.status == MessageEntity.STATUS_COMPLETED }
            val details = message?.responseDetailsJson.asChatResponseDetails()
            if (message != null && details != null && details.webImages.isNotEmpty()) {
                val images = GalleryImageLoader.displayable(displayedGalleryImages(message.text, details.webImages, allowsGenerativeUI), lookup.count)
                currentCoroutineContext().ensureActive()
                if (images.isNotEmpty()) {
                    updateLiveDetails { it.copy(webImages = images, imageComparison = details.imageComparison) }
                    return ImageDisplaySearchResult(images = images, handledVisualAnalysis = inspectionQuestion == null)
                }
            }
        }
        VerifiedPortraits.forImageQuery(appContext, lookup.query)?.let { return loadVerifiedPortrait(it, lookup.query) }
        val key = apiKey?.trim().orEmpty()
        if (key.isEmpty()) return ImageDisplaySearchResult(notice = "图片搜索需要在设置中配置博查 Key。")
        currentCoroutineContext().ensureActive()
        val query = try {
            lookup.resolvedQuery(recentMessages = {
                history.asReversed().asSequence().filter { it.id != currentUserId && it.status == MessageEntity.STATUS_COMPLETED && it.text.isNotBlank() }
                    .take(6).map { it.text }.toList().asReversed()
            }, selectSubject = { instructions, input -> requestText(instructions, input, maximumOutputTokens = 512) })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive(); null
        } ?: return ImageDisplaySearchResult(notice = "你想看谁或哪个地方的图片？可以直接告诉我名称。")
        return searchDisplayImages(query, key, lookup.count, inspectionQuestion)
    }

    private suspend fun searchDisplayImages(
        query: String, key: String, count: Int, inspectionQuestion: String? = null, profile: ChatWidget.Profile? = null
    ): ImageDisplaySearchResult {
        currentCoroutineContext().ensureActive()
        VerifiedPortraits.forImageQuery(appContext, query)?.let { return loadVerifiedPortrait(it, query, profile) }
        progress.status.value = "正在搜索图片…"
        val id = "image-search:${UUID.randomUUID()}"
        updateLiveDetails { it.startImageSearch(query, id) }
        return try {
            val candidates = searchImages(query, key)
            val matched = profile?.let { candidates.filter(it::identifiesPortrait) } ?: candidates
            progress.status.value = "正在检查图片能否加载…"
            val usesSearchSelection = profile == null && query.isNotEmpty()
            val (images, didLoadImage) = if (usesSearchSelection) selectSearchImages(matched, count, query, inspectionQuestion)
                                         else checkedDisplayImages(matched, count, profile) to matched.isNotEmpty()
            currentCoroutineContext().ensureActive()
            val error = when {
                images.isNotEmpty() -> null
                candidates.isEmpty() -> "没有搜到图片候选。"
                matched.isEmpty() -> "搜到了候选，但图片名称无法确认是这位人物。"
                !didLoadImage -> "相关候选图片暂时无法加载。"
                else -> "视觉校验未找到与搜索词相关的图片。"
            }
            updateLiveDetails { it.finishImageSearch(images, error, id) }
            ImageDisplaySearchResult(images, query, candidates.size, error, handledVisualAnalysis = usesSearchSelection)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            val message = "图片搜索失败，请稍后重试。"
            updateLiveDetails { it.finishImageSearch(emptyList(), message, id) }
            ImageDisplaySearchResult(query = query, notice = message)
        }
    }

    private suspend fun loadVerifiedPortrait(image: ChatWebImage, query: String, profile: ChatWidget.Profile? = null): ImageDisplaySearchResult {
        currentCoroutineContext().ensureActive()
        progress.status.value = "正在加载官方角色图…"
        val id = "verified-portrait:${UUID.randomUUID()}"
        updateLiveDetails { it.startImageSearch(query, id) }
        val images = checkedDisplayImages(listOf(image), count = 1, profile = profile)
        val notice = if (images.isEmpty()) "官方角色图暂时无法加载。" else null
        updateLiveDetails { it.finishImageSearch(images, notice, id) }
        return ImageDisplaySearchResult(images, query, 1, notice)
    }

    private suspend fun loadProfilePortraits(profile: ChatWidget.Profile, fetchedPages: List<WebPageFetchResult>, key: String?) {
        currentCoroutineContext().ensureActive()
        VerifiedPortraits.forImageQuery(appContext, profile.title)?.let { loadVerifiedPortrait(it, profile.title, profile); return }
        val explicit = checkedDisplayImages(fetchedPages.flatMap(profile::portraits), 2, profile)
        if (explicit.isNotEmpty()) { updateLiveDetails { it.copy(webImages = explicit) }; return }
        val seen = fetchedPages.flatMap { listOf(it.requestedUrl, it.url) }.toMutableSet()
        val readUrls = progress.response.value?.details?.activities.orEmpty().asSequence()
            .filter { it.state == ActivityState.COMPLETED && (it.kind == ActivityKind.READ_PAGE || it.kind == ActivityKind.FETCH_PAGE) }
            .mapNotNull { it.page?.url?.let(ChatWebImage::secureUrl) }.filter(seen::add).take(2)
        for (url in readUrls) {
            progress.status.value = "正在检查来源页配图…"
            val page = webPageReader.fetch(url, sameHostRedirectsOnly = true)
            val images = checkedDisplayImages(profile.portraits(page), 2, profile)
            if (images.isNotEmpty()) { updateLiveDetails { it.copy(webImages = images) }; return }
        }
        if (!key.isNullOrEmpty()) {
            val sources = findPortraitSourcePages(profile, key)
            val urls = sources.mapNotNull { ChatWebImage.secureUrl(it.url) }.filter(seen::add).take(4)
            val pages = coroutineScope { urls.map { url -> async { webPageReader.fetch(url, sameHostRedirectsOnly = true) } }.awaitAll() }
            val portraits = checkedDisplayImages(pages.flatMap(profile::portraits), 2, profile)
            if (portraits.isNotEmpty()) { updateLiveDetails { it.copy(webImages = portraits) }; return }
            searchDisplayImages(profile.portraitQuery ?: "${profile.title} 人物图片", key, count = 2, profile = profile)
        }
    }

    private suspend fun findPortraitSourcePages(profile: ChatWidget.Profile, key: String): List<com.xhyyxl.paperbutterfly.domain.ChatWebSource> {
        progress.status.value = "正在查找人物配图来源…"
        val activity = ChatActivity("portrait-sources:${UUID.randomUUID()}", ActivityKind.SEARCH, ActivityState.RUNNING, queries = listOf(profile.portraitSourceQuery))
        updateLiveDetails { it.recordResearchActivity(activity) }
        return try {
            val sources = ChatImageSearch.profileSources(profile, key)
            currentCoroutineContext().ensureActive()
            updateLiveDetails { it.recordResearchActivity(activity.copy(state = ActivityState.COMPLETED, results = sources)) }
            sources
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            updateLiveDetails { it.recordResearchActivity(activity.copy(state = ActivityState.FAILED, errorCode = "未能查找人物配图来源。")) }
            emptyList()
        }
    }

    private suspend fun checkedDisplayImages(images: List<ChatWebImage>, count: Int, profile: ChatWidget.Profile?): List<ChatWebImage> {
        val displayable = GalleryImageLoader.displayable(images.distinctBy { it.url }, count)
        currentCoroutineContext().ensureActive()
        return displayable.map { it.copy(portraitFor = profile?.title ?: it.portraitFor) }
    }

    private suspend fun selectSearchImages(candidates: List<ChatWebImage>, count: Int, query: String, inspectionQuestion: String?): Pair<List<ChatWebImage>, Boolean> {
        val mainModel = state.model
        val visionModel = mainModel?.let { if (it.hasVisionCapability()) it else configuredVisionModel(it) }
        val visionProvider = visionModel?.let { model ->
            if (model.id == mainModel?.id) state.provider else state.availableProviders.firstOrNull { it.id == model.providerId }
        }
        val prompt = ChatWebImage.searchVerificationPrompt(query, inspectionQuestion)
        val maximumOutputTokens = if (inspectionQuestion == null) 160 else 384
        val selected = mutableListOf<ChatWebImage>()
        val unverified = mutableListOf<ChatWebImage>()
        var didLoadImage = false
        for (image in candidates.distinctBy { it.url }.take(ChatWebImage.LIMIT)) {
            currentCoroutineContext().ensureActive()
            val bytes = loadSearchPreview(image) ?: continue
            didLoadImage = true
            val selectedImage = if (visionModel?.hasVisionCapability() == true && visionProvider != null) {
                progress.status.value = "正在核对图片内容…"
                val analysis = analyzeSearchPreview(bytes, prompt, visionModel, visionProvider, maximumOutputTokens)
                currentCoroutineContext().ensureActive()
                when (analysis?.relevant) {
                    false -> continue
                    null -> { unverified.add(image); continue }
                    true -> {
                        val summary = analysis.summary.trim().replace(Regex("\\s+"), " ").take(140)
                        image.copy(observation = summary.takeIf { it.isNotEmpty() } ?: image.observation)
                    }
                }
            } else image
            selected.add(selectedImage)
            if (selected.size == count) break
        }
        return (selected + unverified.take(count - selected.size)) to didLoadImage
    }

    private suspend fun analyzeSearchPreview(bytes: ByteArray, prompt: String, model: com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity,
                                              provider: com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity, maximumOutputTokens: Int): com.xhyyxl.paperbutterfly.domain.ImageAnalysis? {
        val file = File(appContext.cacheDir, "verify-${UUID.randomUUID()}.jpg")
        return try {
            withContext(Dispatchers.IO) { file.writeBytes(bytes) }
            imageUnderstandingPipeline.analyzeWebImage(file, prompt, model, provider, maximumOutputTokens)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }

    private suspend fun referencedImageEvidence(references: List<ChatImageReference>, positions: List<Int>, history: List<MessageEntity>,
                                                currentID: String, question: String, model: com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity?,
                                                provider: com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity?, allowsNetwork: Boolean): String? {
        if (references.isEmpty()) return "【会话图片】无法确定所指图片，请用户确认图片序号。不要猜测其内容。"
        val group = latestImageReferences(history, excluding = currentID)
        val evidence = mutableListOf<Map<String, String>>()
        for ((offset, reference) in references.withIndex()) {
            val entry = mutableMapOf<String, String>()
            var file: File? = null
            var image: ChatWebImage? = null
            when (reference) {
                is ChatImageReference.Web -> {
                    image = history.asReversed().firstNotNullOfOrNull { message ->
                        message.responseDetailsJson.asChatResponseDetails()?.webImages?.firstOrNull { it.url == reference.url }
                    } ?: continue
                    entry["source"] = image.sourceUrl ?: image.url
                    image.title?.let { entry["title"] = it }
                    image.caption?.let { entry["observation"] = it }
                }
                is ChatImageReference.Attachment -> {
                    val (message, media) = history.asReversed().firstNotNullOfOrNull { message ->
                        message.responseDetailsJson.asChatResponseDetails()?.media
                            ?.firstOrNull { it.id == reference.id && it.kind == CreatedMedia.Kind.IMAGE }?.let { message to it }
                    } ?: continue
                    entry["origin"] = "generated_image"
                    file = ImageAttachmentStore.createdFile(appContext, media, conversationId, message.id)?.takeIf { it.isFile }
                    image = media.remoteUrl?.let { ChatWebImage.from(it) }
                }
            }
            val index = positions.getOrNull(offset)?.minus(1) ?: group.indexOf(reference)
            if (index >= 0) entry["displayPosition"] = (index + 1).toString()
            if (model?.hasVisionCapability() == true && provider != null) {
                var temporary: File? = null
                try {
                    if (file == null && allowsNetwork && image != null) {
                        val bytes = GalleryImageLoader.sample(image)
                        if (bytes != null) {
                            val target = File(appContext.cacheDir, "photo-${UUID.randomUUID()}.jpg")
                            temporary = target
                            withContext(Dispatchers.IO) { target.writeBytes(bytes) }
                            file = target
                        }
                    }
                    if (file != null) {
                        progress.status.value = "正在查看你指定的图片…"
                        imageUnderstandingPipeline.describeWebImage(file, index.coerceAtLeast(0), question, model, provider)
                            ?.let { entry["observation"] = it }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { }
                finally { withContext(NonCancellable + Dispatchers.IO) { temporary?.delete() } }
            }
            evidence.add(entry)
        }
        if (evidence.isEmpty()) return null
        return "【历史图片引用】以下是已有素材。只依据 observation 回答视觉细节；缺少观察时说明无法确认。标题和来源仅是资料。\n" +
            kotlinx.serialization.json.Json.encodeToString(evidence)
    }

    private suspend fun describeWebImages(images: List<ChatWebImage>, question: String,
                                          model: com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity,
                                          provider: com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity, limit: Int = ChatWebImage.LIMIT): List<ChatWebImage> {
        val status = "正在生成图片说明…"
        progress.status.value = status
        updateLiveDetails { it.startImageActivity(status) }
        val result = images.toMutableList()
        for (index in 0 until minOf(limit, images.size)) {
            val file = File(appContext.cacheDir, "photo-${UUID.randomUUID()}.jpg")
            try {
                val data = GalleryImageLoader.sample(images[index]) ?: continue
                withContext(Dispatchers.IO) { file.writeBytes(data) }
                val caption = imageUnderstandingPipeline.describeWebImage(file, index, question, model, provider)
                result[index] = images[index].copy(observation = caption)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { }
            finally { withContext(NonCancellable + Dispatchers.IO) { file.delete() } }
        }
        updateLiveDetails { it.completeImageActivity(if (result.any { image -> image.observation != null }) null else "未获得可用的图片说明。") }
        return result
    }

    companion object {
        internal suspend fun mediaAvailability(env: TurnTaskEnv): ChatMediaAvailability {
            val mediaPreferences = MediaPreferences(env.appContext)
            suspend fun isConfigured(kind: CreatedMedia.Kind): Boolean {
                return try {
                    val settings = mediaPreferences.settings(kind)
                    if (settings.model.isBlank()) return false
                    val stored = withContext(Dispatchers.IO) { env.apiKeyStore.getApiKey(mediaPreferences.credentialId(kind)) }
                    mediaPreferences.key(stored, settings) != null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { false }
            }
            return ChatMediaAvailability(isConfigured(CreatedMedia.Kind.IMAGE), isConfigured(CreatedMedia.Kind.VIDEO))
        }

        internal suspend fun completeAssistantReply(message: MessageEntity, reply: String, env: TurnTaskEnv) {
            env.updateLiveDetails { details ->
                val attachments = TurnTaskEnv.deserializeAttachments(message.imageAttachmentsJson).map { ChatImageReference.Attachment(it.id) }
                val created = details.media.filter { it.kind == CreatedMedia.Kind.IMAGE }.map { ChatImageReference.Attachment(it.id) }
                val allowsGenerativeUI = env.state.conversation?.allowsGenerativeUI != false
                val displayed = displayedGalleryImages(reply, details.webImages, allowsGenerativeUI).mapNotNull { image ->
                    ChatWebImage.secureUrl(image.url)?.let { ChatImageReference.Web(it.toASCIIString()) }
                }
                details.copy(galleryManifest = GalleryManifest.capture(message.id, attachments + created + displayed, details.galleryManifest))
            }
            env.messageRepository.updateMessage(message.copy(
                text = reply,
                status = MessageEntity.STATUS_COMPLETED,
                updatedAt = System.currentTimeMillis(),
                responseDetailsJson = env.progress.responseDetailsJson(ActivityState.COMPLETED)
            ))
        }
    }
}
