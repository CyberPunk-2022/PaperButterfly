package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.AppLocalization

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatRole
import com.xhyyxl.paperbutterfly.domain.DraftImageAttachment
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.domain.asChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.TitleTextNormalizer
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

data class ChatUiState(
    val conversation: ConversationEntity? = null,
    val model: ModelProfileEntity? = null,
    val provider: ProviderProfileEntity? = null,
    val availableModels: List<ModelProfileEntity> = emptyList(),
    val availableProviders: List<ProviderProfileEntity> = emptyList(),
    val isConfigurationMissing: Boolean = false,
    val character: CharacterProfileEntity? = null
)

data class LiveChatResponse(val messageId: String, val details: ChatResponseDetails)

class ChatViewModel internal constructor(
    private val appContext: Context,
    private val conversationId: String,
    private val conversationRepository: ConversationRepository,
    private val messageRepository: MessageRepository,
    private val modelRepository: ModelRepository,
    private val providerRepository: ProviderRepository,
    private val apiKeyStore: ApiKeyStore,
    private val chatProvider: OpenAICompatibleProvider,
    private val directExecutor: (ChatUiState, TurnProgress) -> DirectTurnExecutor,
    private val selectExecutor: (ChatUiState, TurnProgress) -> TurnExecutor = directExecutor,
    draftModelId: String? = null
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val progress = TurnProgress(messageRepository)
    private var activeExecutor: TurnExecutor? = null
    private val draftConversation = MutableStateFlow(draftModelId?.let {
        ConversationEntity(id = conversationId, title = "新对话", modelProfileId = it)
    })

    val messages: StateFlow<List<MessageEntity>?> =
        messageRepository.getMessagesByConversationFlow(conversationId)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = null
            )

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _draft = MutableStateFlow("")
    val draft: StateFlow<String> = _draft.asStateFlow()

    private var generationJob: Job? = null
    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _statusMessage = progress.status
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()
    private val _liveResponse = progress.response
    val liveResponse: StateFlow<LiveChatResponse?> = _liveResponse.asStateFlow()
    private val _lastSentAssistantId = MutableStateFlow<String?>(null)
    val lastSentAssistantId: StateFlow<String?> = _lastSentAssistantId.asStateFlow()

    /** 草稿图片附件（对应 iOS ChatSessionController.imageAttachments） */
    private val _imageAttachments = MutableStateFlow<List<DraftImageAttachment>>(emptyList())
    val imageAttachments: StateFlow<List<DraftImageAttachment>> = _imageAttachments.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                conversationRepository.getConversationByIdFlow(conversationId),
                draftConversation,
                modelRepository.getAllModelsFlow(),
                providerRepository.getAllProvidersFlow(),
                conversationRepository.getCharacterForConversationFlow(conversationId)
            ) { saved, draft, models, providers, character ->
                val conversation = saved ?: draft
                val state = if (conversation == null) {
                    ChatUiState(isConfigurationMissing = true)
                } else {
                    val model = models.firstOrNull { it.id == conversation.modelProfileId }
                    val provider = model?.let { m ->
                        providers.firstOrNull { it.id == m.providerId }
                    }
                    ChatUiState(
                        conversation = conversation,
                        model = model,
                        provider = provider,
                        availableModels = models,
                        availableProviders = providers,
                        isConfigurationMissing = model == null || provider == null,
                        character = character
                    )
                }
                state to (saved != null)
            }.collect { (state, saved) ->
                _uiState.value = state
                if (saved) draftConversation.value = null
            }
        }
    }

    // ─── 草稿图片附件 ───

    fun appendImageAttachment(attachment: DraftImageAttachment) {
        _imageAttachments.value = _imageAttachments.value + attachment
    }

    fun removeImageAttachment(id: String) {
        _imageAttachments.value = _imageAttachments.value.filterNot { it.id == id }
    }

    fun presentError(message: String) {
        _errorMessage.value = message
    }

    // ─── 模型切换（对应 iOS selectModel / selectVisionModel） ───

    fun selectModel(model: ModelProfileEntity) {
        if (_isSending.value) {
            _errorMessage.value = "正在生成中，无法切换模型。"
            return
        }
        val state = _uiState.value
        if (state.availableProviders.none { it.id == model.providerId }) {
            _errorMessage.value = "找不到 ${model.displayName} 对应的服务商配置。"
            return
        }
        val conversation = state.conversation ?: return
        updateModelSelection(conversation.copy(modelProfileId = model.id), "切换模型失败")
    }

    suspend fun saveCharacter(character: CharacterProfileEntity) {
        check(!_isSending.value) { "正在生成中，请先停止再编辑角色。" }
        conversationRepository.updateCharacter(character)
        // The existing composer can send immediately after the editor closes.
        uiState.first { state ->
            val conversation = state.conversation
            conversation != null && conversation.systemPrompt == character.systemPrompt &&
                (character.modelProfileId == null || conversation.modelProfileId == character.modelProfileId) &&
                conversation.visionModelProfileId == character.visionModelProfileId
        }
    }

    suspend fun deleteCharacter(characterId: String) {
        check(!_isSending.value) { "请先停止这个角色的回复，再删除角色。" }
        conversationRepository.deleteCharacter(characterId, appContext)
    }

    fun selectVisionModel(model: ModelProfileEntity?) {
        if (_isSending.value) {
            _errorMessage.value = "正在生成中，无法切换视觉辅助模型。"
            return
        }
        val conversation = _uiState.value.conversation ?: return
        updateModelSelection(conversation.copy(visionModelProfileId = model?.id), "切换视觉辅助模型失败")
    }

    private fun updateModelSelection(conversation: ConversationEntity, error: String) {
        if (draftConversation.value != null) {
            draftConversation.value = conversation
            return
        }
        viewModelScope.launch {
            runCatching { conversationRepository.updateConversation(conversation) }
                .onFailure { _errorMessage.value = it.message ?: error }
        }
    }

    fun updateDraft(text: String) {
        _draft.value = text
    }

    fun send() = sendMessage(null)

    fun sendCardMessage(text: String) = sendMessage(text)

    private fun sendMessage(cardMessage: String?) {
        val content = (cardMessage ?: _draft.value).trim()
        val attachments = if (cardMessage == null) _imageAttachments.value else emptyList()
        val state = _uiState.value
        if ((content.isEmpty() && attachments.isEmpty()) || _isSending.value || state.isConfigurationMissing) return

        val newConversation = draftConversation.value
        val executor = selectExecutor(state, progress)
        val requestId = UUID.randomUUID().toString()
        val userId = UUID.randomUUID().toString()
        val assistant = MessageEntity(
            conversationId = conversationId,
            parentMessageId = userId,
            role = MessageEntity.ROLE_ASSISTANT,
            text = "",
            status = MessageEntity.STATUS_STREAMING,
            modelIdentifier = state.model?.modelIdentifier,
            clientRequestId = requestId,
            executionMode = executor.mode
        )
        val characterId = state.conversation?.characterId
        // 角色对话不生成标题（与 iOS 保持一致）
        val shouldGenerateInitialTitle = characterId == null
            && state.conversation?.title == "新对话"
            && content.isNotEmpty()
        if (!reserveCharacterTurn(characterId)) return
        if (cardMessage == null) {
            _draft.value = ""
            _imageAttachments.value = emptyList()
        }
        _statusMessage.value = "正在准备请求…"
        _lastSentAssistantId.value = assistant.id
        launchTurn(characterId) {
            // Complete the local admission transaction even when Stop arrives during a file write.
            val user = withContext(NonCancellable) {
                try {
                    val saved = if (attachments.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
                        ImageAttachmentStore.persist(appContext, attachments, conversationId, userId)
                    }
                    val message = MessageEntity(
                        id = userId,
                        conversationId = conversationId,
                        role = MessageEntity.ROLE_USER,
                        text = content,
                        imageAttachmentsJson = serializeAttachments(saved),
                        createdAt = assistant.createdAt
                    )
                    conversationRepository.insertTurn(message, assistant, newConversation)
                    message
                } catch (failure: Exception) {
                    if (cardMessage == null) {
                        _draft.value = content
                        _imageAttachments.value = attachments + _imageAttachments.value
                    }
                    if (attachments.isNotEmpty()) withContext(Dispatchers.IO) {
                        ImageAttachmentStore.discardStagedFiles(appContext, conversationId, userId)
                    }
                    throw failure
                }
            }
            executePersistedTurn(assistant.id, executor) { executor.execute(user, assistant) }
            if (shouldGenerateInitialTitle) {
                generateInitialTitle(content, state.model, state.provider)
            }
        }
    }

    /**
     * 首轮回复完成后请求模型生成会话标题，与 iOS ChatSessionController.generateInitialTitle 对齐。
     * insertTurn 已把标题置为首问前 20 字，模型结果随后覆盖；模型输出不可用（如整段能力声明）时保留前缀。
     */
    private suspend fun generateInitialTitle(
        firstQuestion: String,
        model: ModelProfileEntity?,
        provider: ProviderProfileEntity?
    ) {
        if (model == null || provider == null) return
        val current = conversationRepository.getConversationById(conversationId)
        // 用户在生成期间手动改过标题则跳过（此时既不是前缀兜底也不是新对话占位）。
        val prefixFallback = firstQuestion.take(20)
        if (current?.title != "新对话" && current?.title != prefixFallback) return

        try {
            val apiKey = withContext(Dispatchers.IO) {
                apiKeyStore.getApiKey(provider.id)?.trim()?.takeIf { it.isNotEmpty() }
            }
            val request = ChatRequest(
                provider = provider,
                model = model,
                apiKey = apiKey,
                history = listOf(
                    MessageEntityStub(
                        role = ChatRole.SYSTEM.value,
                        text = TITLE_SYSTEM_INSTRUCTION
                    ),
                    MessageEntityStub(
                        role = ChatRole.USER.value,
                        text = firstQuestion
                    )
                ),
                disableThinking = true
            )
            val generated = chatProvider.respondDirectly(request)
            val title = TitleTextNormalizer.normalize(generated).ifEmpty { prefixFallback }
            if (title.isEmpty()) return
            conversationRepository.saveConversationTitle(conversationId, title)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // 标题生成失败保留现有兜底标题，不影响聊天。
        }
    }

    private fun reserveCharacterTurn(characterId: String?): Boolean {
        if (characterId == null || conversationRepository.reserveCharacterActivity(characterId)) return true
        _errorMessage.value = "这个角色正在生成回复，请稍后再试。"
        return false
    }

    private fun launchTurn(characterId: String?, block: suspend () -> Unit) {
        _isSending.value = true
        val language = AppLocalization.selection.value
        generationJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                AppLocalization.inTurn(language, block)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                _errorMessage.value = failure.message ?: "生成失败"
            } finally {
                _isSending.value = false
                _statusMessage.value = null
                _liveResponse.value = null
                activeExecutor = null
                generationJob = null
            }
        }
        generationJob?.let { job ->
            if (characterId != null) job.invokeOnCompletion { conversationRepository.releaseCharacterActivity(characterId) }
            job.start()
        }
    }

    private suspend fun executePersistedTurn(
        messageId: String,
        executor: TurnExecutor,
        operation: suspend () -> Unit
    ) {
        activeExecutor = executor
        try {
            currentCoroutineContext().ensureActive()
            operation()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                progress.saveInterruptedActivity(messageId, MessageEntity.STATUS_CANCELLED, ActivityState.STOPPED)
            }
            throw cancelled
        } catch (failure: Exception) {
            progress.saveInterruptedActivity(messageId, MessageEntity.STATUS_FAILED, ActivityState.FAILED, failure.message)
            throw failure
        }
    }

    fun stop() {
        val executor = activeExecutor
        if (executor != null) executor.cancel() else generationJob?.cancel()
    }

    fun resumeVideo(message: MessageEntity) {
        if (_isSending.value || (message.executionMode != null && message.executionMode != DirectTurnExecutor.MODE)) return
        val details = message.responseDetailsJson.asChatResponseDetails() ?: return
        val task = details.videoTask ?: return
        val executor = directExecutor(_uiState.value, progress)
        val characterId = _uiState.value.conversation?.characterId
        if (!reserveCharacterTurn(characterId)) return
        launchTurn(characterId) {
            executePersistedTurn(message.id, executor) { executor.resumeVideo(message, details, task) }
        }
    }

    /** 扫描当前对话里所有未完成的视频任务，自动开始查询。
     *  App 进前台或对话打开时调用，不需要用户手动点击"查询视频结果"。 */
    fun resumePendingVideoTasks(messages: List<MessageEntity>) {
        if (_isSending.value) return
        val pending = messages.firstOrNull {
            it.role == MessageEntity.ROLE_ASSISTANT &&
            (it.status == MessageEntity.STATUS_STREAMING || it.status == MessageEntity.STATUS_INTERRUPTED) &&
            it.responseDetailsJson.asChatResponseDetails()?.videoTask != null &&
            (it.executionMode == null || it.executionMode == DirectTurnExecutor.MODE)
        } ?: return
        resumeVideo(pending)
    }

    /** App 启动或对话打开时调用：把进程被杀时遗留的 streaming 消息修正为正确状态。 */
    fun classifyInterruptedMessages(messages: List<MessageEntity>) {
        if (_isSending.value) return
        viewModelScope.launch {
            var changed = false
            messages.filter { it.role == MessageEntity.ROLE_ASSISTANT && it.status == MessageEntity.STATUS_STREAMING }.forEach { message ->
                val details = message.responseDetailsJson.asChatResponseDetails()
                val newStatus = if (details?.executionRecord?.phase == com.xhyyxl.paperbutterfly.domain.TurnPhase.FINISHED) {
                    MessageEntity.STATUS_COMPLETED
                } else {
                    MessageEntity.STATUS_INTERRUPTED
                }
                messageRepository.updateMessage(message.copy(status = newStatus))
                changed = true
            }
        }
    }

    /** 恢复一条被中断的助手消息，重新执行该 turn。 */
    fun retryInterrupted(assistantMessage: MessageEntity, messages: List<MessageEntity>) {
        if (_isSending.value || assistantMessage.status != MessageEntity.STATUS_INTERRUPTED) return
        val userMessage = messages.lastOrNull {
            it.role == MessageEntity.ROLE_USER && it.createdAt <= assistantMessage.createdAt
        } ?: return
        val characterId = _uiState.value.conversation?.characterId
        if (!reserveCharacterTurn(characterId)) return
        val executor = directExecutor(_uiState.value, progress)
        // 重置 executionRecord.phase 为 CONTEXT_ASSEMBLY，保留已完成的素材
        viewModelScope.launch {
            val details = assistantMessage.responseDetailsJson.asChatResponseDetails()
            val updatedRecord = details?.executionRecord?.copy(
                phase = com.xhyyxl.paperbutterfly.domain.TurnPhase.CONTEXT_ASSEMBLY,
                interrupted = false
            )
            val updatedDetails = details?.copy(executionRecord = updatedRecord)
                ?: com.xhyyxl.paperbutterfly.domain.ChatResponseDetails(
                    executionRecord = com.xhyyxl.paperbutterfly.domain.TurnExecutionRecord(
                        phase = com.xhyyxl.paperbutterfly.domain.TurnPhase.CONTEXT_ASSEMBLY))
            messageRepository.updateMessage(
                assistantMessage.copy(
                    status = MessageEntity.STATUS_STREAMING,
                    errorMessage = null,
                    responseDetailsJson = kotlinx.serialization.json.Json.encodeToString(updatedDetails)
                )
            )
            launchTurn(characterId) {
                executePersistedTurn(assistantMessage.id, executor) {
                    executor.execute(userMessage, messageRepository.getMessageById(assistantMessage.id) ?: assistantMessage)
                }
            }
        }
    }

    suspend fun rewriteCharacterReply(messageId: String, text: String) {
        check(!_isSending.value) { "正在生成中，请先停止再改写回复。" }
        conversationRepository.rewriteCharacterReply(conversationId, messageId, text)
    }

    suspend fun toolAvailability(): ChatToolAvailability = directExecutor(_uiState.value, progress).toolAvailability()

    private fun serializeAttachments(
        attachments: List<PersistedMessageImageAttachment>
    ): String? {
        if (attachments.isEmpty()) return null
        return json.encodeToString(
            ListSerializer(PersistedMessageImageAttachment.serializer()),
            attachments
        )
    }

    suspend fun renameConversation(title: String) {
        conversationRepository.saveConversationTitle(conversationId, title, draftConversation.value)
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    /**
     * 回溯到指定消息（对应 iOS ChatSessionController.rewind）
     *
     * 逻辑：
     * - 回溯用户消息：删除该消息及其后所有消息，将该消息的文字和图片恢复至草稿
     * - 回溯未完成的助手消息（failed/cancelled/pending）：删除该消息及其后所有消息
     * - 回溯已完成的助手消息：保留该消息，删除下一条用户消息及其后所有消息，
     *   并将下一条用户消息的文字和图片恢复至草稿
     */
    fun rewindToMessage(targetMessage: MessageEntity, allMessages: List<MessageEntity>) {
        if (_isSending.value) {
            _errorMessage.value = "正在生成中，请先停止再回溯。"
            return
        }

        val targetIndex = allMessages.indexOfFirst { it.id == targetMessage.id }
        if (targetIndex == -1) {
            _errorMessage.value = "找不到要回溯的消息。"
            return
        }

        val rewindPlan = makeRewindPlan(targetMessage, targetIndex, allMessages)
        if (rewindPlan.deleteStartIndex == null) {
            _errorMessage.value = "已经在这条消息的位置，无需回溯。"
            return
        }

        viewModelScope.launch {
            runCatching {
                // 恢复消息到草稿
                rewindPlan.messageToRestore?.let { message ->
                    restoreMessageToDraft(message)
                }

                // 删除后续消息
                val messagesToDelete = allMessages.subList(
                    rewindPlan.deleteStartIndex,
                    allMessages.size
                )
                messagesToDelete.forEach { message ->
                    deleteImageFiles(message)
                    messageRepository.deleteMessage(message)
                }

                conversationRepository.touchConversation(conversationId)
                _statusMessage.value = null
                _errorMessage.value = null
            }.onFailure { e ->
                _errorMessage.value = "回溯失败：${e.message}"
            }
        }
    }

    /**
     * 制定回溯计划（对应 iOS makeRewindPlan）
     */
    private fun makeRewindPlan(
        targetMessage: MessageEntity,
        targetIndex: Int,
        messages: List<MessageEntity>
    ): RewindPlan {
        // 用户消息：删除自己及其后所有消息，恢复自己到草稿
        if (targetMessage.role == MessageEntity.ROLE_USER) {
            return RewindPlan(
                deleteStartIndex = targetIndex,
                messageToRestore = targetMessage
            )
        }

        // 未完成的助手消息：删除自己及其后所有消息
        if (targetMessage.role == MessageEntity.ROLE_ASSISTANT &&
            (targetMessage.status == MessageEntity.STATUS_FAILED ||
             targetMessage.status == MessageEntity.STATUS_CANCELLED ||
             targetMessage.status == MessageEntity.STATUS_PENDING)
        ) {
            return RewindPlan(
                deleteStartIndex = targetIndex,
                messageToRestore = null
            )
        }

        // 已完成的助手消息：保留自己，删除下一条消息及其后，恢复下一条用户消息到草稿
        val nextIndex = targetIndex + 1
        if (nextIndex >= messages.size) {
            return RewindPlan(deleteStartIndex = null, messageToRestore = null)
        }

        val nextMessage = messages[nextIndex]
        return if (nextMessage.role == MessageEntity.ROLE_USER) {
            RewindPlan(
                deleteStartIndex = nextIndex,
                messageToRestore = nextMessage
            )
        } else {
            RewindPlan(deleteStartIndex = nextIndex, messageToRestore = null)
        }
    }

    /**
     * 恢复消息到草稿（对应 iOS makeDraftAttachments + 设置 draft）
     */
    private suspend fun restoreMessageToDraft(message: MessageEntity) {
        // 恢复图片附件
        val attachments = deserializeAttachments(message.imageAttachmentsJson)
        val draftAttachments = attachments.mapNotNull { attachment ->
            ImageAttachmentStore.loadDraftAttachment(appContext, attachment)
        }
        _imageAttachments.value = draftAttachments

        _draft.value = message.text
    }

    /**
     * 删除消息关联的图片文件
     */
    private fun deleteImageFiles(message: MessageEntity) {
        val attachments = deserializeAttachments(message.imageAttachmentsJson)
        attachments.forEach { attachment ->
            ImageAttachmentStore.deleteAttachment(appContext, attachment)
        }
        message.responseDetailsJson.asChatResponseDetails()?.media.orEmpty().forEach { media ->
            ImageAttachmentStore.createdFile(appContext, media, conversationId, message.id)?.delete()
        }
    }

    companion object {
        internal val TITLE_SYSTEM_INSTRUCTION get() = TitleTextNormalizer.SYSTEM_INSTRUCTION

        fun factory(
            application: PaperButterflyApplication,
            conversationId: String,
            draftModelId: String? = null
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ChatViewModel(
                    appContext = application.applicationContext,
                    conversationId = conversationId,
                    conversationRepository = application.conversationRepository,
                    messageRepository = application.messageRepository,
                    modelRepository = application.modelRepository,
                    providerRepository = application.providerRepository,
                    apiKeyStore = application.apiKeyStore,
                    chatProvider = application.titleProvider,
                    draftModelId = draftModelId,
                    directExecutor = { state, progress ->
                        DirectTurnExecutor(
                            application.applicationContext, conversationId, application.messageRepository,
                            application.apiKeyStore, application.chatResponder, application.imageUnderstandingPipeline,
                            state, progress
                        )
                    }
                )
            }
        }
    }
}
