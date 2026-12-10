package com.xhyyxl.paperbutterfly.ui.chat

import android.content.Context
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.domain.ChatImageSearch
import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import com.xhyyxl.paperbutterfly.domain.ChatResponder
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.MediaGenerationClient
import com.xhyyxl.paperbutterfly.domain.SubmittedVideoTask
import com.xhyyxl.paperbutterfly.domain.WebPageReader
import com.xhyyxl.paperbutterfly.domain.WebResearchOptions
import com.xhyyxl.paperbutterfly.domain.asChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.supportsDeepSeekWebSearch
import com.xhyyxl.paperbutterfly.localization.appText
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.chat.markdown.GalleryImageLoader
import com.xhyyxl.paperbutterfly.ui.chat.markdown.displayedGalleryImages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * 意图路由层。把用户消息交给 `ChatTurnPlanner` 识别路由，
 * 选择对应的 `TurnTask` 执行，自身不包含业务逻辑。
 * 与 iOS DirectTurnExecutor 对齐。
 */
internal class DirectTurnExecutor(
    private val appContext: Context,
    private val conversationId: String,
    private val turnEventRepository: com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository,
    private val apiKeyStore: ApiKeyStore,
    private val chatResponder: ChatResponder,
    private val imageUnderstandingPipeline: ImageUnderstandingPipeline,
    private val state: ChatUiState,
    private val progress: TurnProgress,
    private val searchImages: suspend (String, String) -> List<ChatWebImage> = { query, key ->
        ChatImageSearch.lookup(query, key)
    },
    private val loadSearchPreview: suspend (ChatWebImage) -> ByteArray? = GalleryImageLoader::previewBytes
) : TurnExecutor {
    // Legacy messageRepository stub for ReplyTask / TurnTaskEnv compatibility during migration
    private val messageRepository: MessageRepository by lazy {
        com.xhyyxl.paperbutterfly.data.repository.MessageRepository(
            com.xhyyxl.paperbutterfly.data.dao.StubMessageDao()
        )
    }
    override val mode: String = MODE

    private val json = Json { ignoreUnknownKeys = true }
    private val webPageReader = WebPageReader()
    private var operation: Job? = null

    override fun cancel() { operation?.cancel() }

    private suspend fun running(block: suspend CoroutineScope.() -> Unit) = coroutineScope {
        check(operation == null)
        operation = currentCoroutineContext().job
        try { block() } finally { operation = null }
    }

    override suspend fun execute(userMessage: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity,
                                  assistantMessage: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity) = running {
        val userPayload = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString<com.xhyyxl.paperbutterfly.domain.UserMessagePayload>(userMessage.payloadJson)
        }.getOrNull() ?: return@running
        val content = userPayload.text
        try {
            val rawEvents = turnEventRepository.events(conversationId)
            val attachmentIds = rawEvents
                .filter { it.kindRawValue == com.xhyyxl.paperbutterfly.domain.TurnEventKind.userAttachment.name }
                .mapNotNull { event ->
                    runCatching {
                        kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                            .decodeFromString<com.xhyyxl.paperbutterfly.domain.UserAttachmentPayload>(event.payloadJson).id
                    }.getOrNull()
                }
            val route = ChatTurnPlanner.plan(content, attachmentIds) {
                latestImageReferencesFromEvents(rawEvents, excluding = userMessage.id)
            }

            val env = makeEnv()

            val task: TurnTask = when (route) {
                is ChatTurnPlanner.Route.MediaAvailability -> CapabilityQueryTask(route.kind, env)
                is ChatTurnPlanner.Route.Reply             -> ReplyTask(route, env = env)
                is ChatTurnPlanner.Route.Creation          -> CreationTask(route.plan, env)
            }
            task.executeWithEvents(userMessage, assistantMessage)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            throw error
        }
    }

    suspend fun resumeVideo(
        agentEventRef: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity,
        task: SubmittedVideoTask
    ) = running {
        val details = ChatResponseDetails()
        progress.response.value = LiveChatResponse(agentEventRef.id, details)
        val env = makeEnv()
        val replyTask = ReplyTask(preparation = null, fallbackCreation = null, env = env)
        try {
            val video = replyTask.mediaClientPublic(CreatedMedia.Kind.VIDEO)
                ?: throw MediaGenerationClient.Failure("请先在设置中配置视频模型，再查询结果。")
            replyTask.waitForVideoEventPublic(task, video, agentEventRef)
            appText("视频已生成。")
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (error !is CancellationException) env.updateLiveDetails { it.failActiveCreation(error.message.orEmpty()) }
            throw error
        }
    }

    suspend fun toolAvailability(): ChatToolAvailability {
        val media = ReplyTask.mediaAvailability(makeEnv())
        val nativeSearch = state.provider?.let { provider ->
            state.model?.let { model -> supportsDeepSeekWebSearch(provider.baseUrl, model.modelIdentifier) }
        } ?: false
        val hasBocha = withContext(Dispatchers.IO) {
            runCatching { !apiKeyStore.getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID).isNullOrBlank() }.getOrDefault(false)
        }
        return ChatToolAvailability(nativeSearch || hasBocha, media.imageConfigured, media.videoConfigured)
    }

    // ── 路由阶段的图片引用解析（用于 ChatTurnPlanner.plan 的 latestImages lambda）──

    private fun latestImageReferences(history: List<MessageEntity>, excluding: String): List<ChatImageReference> {
        for (message in history.asReversed()) {
            if (message.id == excluding) continue
            val details = message.responseDetailsJson.asChatResponseDetails()
            val created = details?.media.orEmpty()
                .filter { it.kind == CreatedMedia.Kind.IMAGE }
                .map { ChatImageReference.Attachment(it.id) }
            if (message.status != MessageEntity.STATUS_COMPLETED) {
                if (created.isNotEmpty()) return created
                continue
            }
            val attachments = TurnTaskEnv.deserializeAttachments(message.imageAttachmentsJson)
                .map { ChatImageReference.Attachment(it.id) }
            val local = attachments + created
            val candidates = details?.webImages.orEmpty()
            val allowsGenerativeUI = state.conversation?.allowsGenerativeUI != false
            val webRefs = displayedGalleryImages(message.text, candidates, allowsGenerativeUI).mapNotNull { image ->
                ChatWebImage.secureUrl(image.url)?.let { ChatImageReference.Web(it.toASCIIString()) }
            }
            details?.galleryManifest?.resolve(message.id, local + webRefs)?.let { return it }
            val references = local + webRefs
            if (references.isNotEmpty()) return references
        }
        return emptyList()
    }

    private fun makeEnv() = TurnTaskEnv(
        appContext = appContext,
        conversationId = conversationId,
        messageRepository = messageRepository,
        apiKeyStore = apiKeyStore,
        chatResponder = chatResponder,
        imageUnderstandingPipeline = imageUnderstandingPipeline,
        state = state,
        progress = progress,
        searchImages = searchImages,
        loadSearchPreview = loadSearchPreview,
        json = json,
        webPageReader = webPageReader
    )

    /** 从事件流重建图片引用（供路由阶段使用） */
    private fun latestImageReferencesFromEvents(
        events: List<com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity>,
        excluding: String
    ): List<com.xhyyxl.paperbutterfly.domain.ChatImageReference> {
        // 把事件流转为 MessageEntity 列表，再走现有逻辑
        val fakeMessages = events.mapNotNull { it.toMessageEntity() }
        return latestImageReferences(fakeMessages, excluding = excluding)
    }

    companion object {
        const val MODE = "direct"
    }
}
