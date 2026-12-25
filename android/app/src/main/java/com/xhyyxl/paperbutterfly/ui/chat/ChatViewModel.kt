package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.localization.appText

import android.content.Context
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.AgentLoop
import com.xhyyxl.paperbutterfly.domain.ModelClient
import com.xhyyxl.paperbutterfly.domain.AgentMessagePayload
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.DraftImageAttachment
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.ChatRole
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import com.xhyyxl.paperbutterfly.domain.activity
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.TurnMessageStatus
import com.xhyyxl.paperbutterfly.domain.TurnPhase
import com.xhyyxl.paperbutterfly.domain.UserMessagePayload
import com.xhyyxl.paperbutterfly.domain.UserAttachmentPayload
import com.xhyyxl.paperbutterfly.domain.TurnView
import com.xhyyxl.paperbutterfly.domain.groupIntoTurns
import com.xhyyxl.paperbutterfly.domain.TurnEvent
import com.xhyyxl.paperbutterfly.domain.TurnEventPayload
import com.xhyyxl.paperbutterfly.domain.rebuildChatResponseDetails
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
import kotlinx.coroutines.flow.map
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
    private val eventRepository: TurnEventRepository,
    private val modelRepository: ModelRepository,
    private val providerRepository: ProviderRepository,
    private val apiKeyStore: ApiKeyStore,
    private val chatProvider: OpenAICompatibleProvider,
    private val directExecutor: (ChatUiState, TurnProgress) -> DirectTurnExecutor,
    private val selectExecutor: (ChatUiState, TurnProgress) -> TurnExecutor = directExecutor,
    draftModelId: String? = null
) : ViewModel() {

    private val json = Json { ignoreUnknownKeys = true }
    private val progress = TurnProgress()
    private var activeExecutor: TurnExecutor? = null
    private val draftConversation = MutableStateFlow(draftModelId?.let {
        ConversationEntity(id = conversationId, title = "新对话", modelProfileId = it)
    })

    /** 事件流转换为 TurnView 列表（供 UI 渲染） */
    val turns: StateFlow<List<TurnView>?> =
        eventRepository.eventsFlow(conversationId)
            .map { events ->
                val turnEvents = events.compactMap()
                groupIntoTurns(turnEvents)
            }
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
    private var stopRequested = false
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

    private val _imageAttachments = MutableStateFlow<List<DraftImageAttachment>>(emptyList())
    val imageAttachments: StateFlow<List<DraftImageAttachment>> = _imageAttachments.asStateFlow()

    init {
        viewModelScope.launch {
            var openingPrepared = false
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
                    val provider = model?.let { m -> providers.firstOrNull { it.id == m.providerId } }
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
                if (saved && state.conversation?.characterId != null && !openingPrepared) {
                    try {
                        conversationRepository.prepareCharacterOpening(conversationId)
                        openingPrepared = true
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        _errorMessage.value = failure.message ?: appText("无法打开角色对话。")
                    }
                }
                _uiState.value = state
                if (saved) draftConversation.value = null
            }
        }
    }

    fun appendImageAttachment(attachment: DraftImageAttachment) {
        _imageAttachments.value = _imageAttachments.value + attachment
    }

    fun removeImageAttachment(id: String) {
        _imageAttachments.value = _imageAttachments.value.filterNot { it.id == id }
    }

    fun presentError(message: String) { _errorMessage.value = message }

    fun selectModel(model: ModelProfileEntity) {
        if (_isSending.value) { _errorMessage.value = "正在生成中，无法切换模型。"; return }
        val state = _uiState.value
        if (state.availableProviders.none { it.id == model.providerId }) {
            _errorMessage.value = "找不到 ${model.displayName} 对应的服务商配置。"; return
        }
        val conversation = state.conversation ?: return
        updateModelSelection(conversation.copy(modelProfileId = model.id), "切换模型失败")
    }

    suspend fun confirmCharacterDraft(answerId: String, profile: CharacterProfileEntity) =
        conversationRepository.confirmCharacterDraft(conversationId, answerId, profile)

    suspend fun saveCharacter(character: CharacterProfileEntity) {
        check(!_isSending.value) { "正在生成中，请先停止再编辑角色。" }
        conversationRepository.updateCharacter(character, conversationId)
        uiState.first { state ->
            val conversation = state.conversation
            state.character?.greeting == character.greeting &&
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
        if (_isSending.value) { _errorMessage.value = "正在生成中，无法切换视觉辅助模型。"; return }
        val conversation = _uiState.value.conversation ?: return
        updateModelSelection(conversation.copy(visionModelProfileId = model?.id), "切换视觉辅助模型失败")
    }

    private fun updateModelSelection(conversation: ConversationEntity, error: String) {
        if (draftConversation.value != null) { draftConversation.value = conversation; return }
        viewModelScope.launch {
            runCatching { conversationRepository.updateConversation(conversation) }
                .onFailure { _errorMessage.value = it.message ?: error }
        }
    }

    fun updateDraft(text: String) { _draft.value = text }

    fun send() = sendMessage(null)
    fun sendCardMessage(text: String) = sendMessage(text)

    private fun sendMessage(cardMessage: String?) {
        val content = (cardMessage ?: _draft.value).trim()
        val attachments = if (cardMessage == null) _imageAttachments.value else emptyList()
        val state = _uiState.value
        if ((content.isEmpty() && attachments.isEmpty()) || _isSending.value || state.isConfigurationMissing) return

        val newConversation = draftConversation.value
        val executor = selectExecutor(state, progress)
        val userId = UUID.randomUUID().toString()
        val agentId = UUID.randomUUID().toString()
        val characterId = state.conversation?.characterId
        val shouldGenerateInitialTitle = characterId == null
            && state.conversation?.title == "新对话"
            && content.isNotEmpty()
        if (!reserveCharacterTurn(characterId)) return
        if (cardMessage == null) {
            _draft.value = ""
            _imageAttachments.value = emptyList()
        }
        _statusMessage.value = "正在准备请求…"
        _lastSentAssistantId.value = agentId

        launchTurn(characterId) {
            val (userEvent, agentEvent) = withContext(NonCancellable) {
                try {
                    val saved = if (attachments.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
                        ImageAttachmentStore.persist(appContext, attachments, conversationId, userId)
                    }
                    val user = MessageEntity(id = userId, conversationId = conversationId,
                        text = content, clientRequestId = userId, executionMode = executor.mode,
                        imageAttachmentsJson = saved.takeIf { it.isNotEmpty() }?.let { json.encodeToString(it) })
                    val reply = MessageEntity(id = agentId, conversationId = conversationId,
                        role = MessageEntity.ROLE_ASSISTANT, parentMessageId = userId,
                        status = MessageEntity.STATUS_PENDING, modelIdentifier = state.model?.modelIdentifier,
                        clientRequestId = agentId, executionMode = executor.mode)
                    conversationRepository.insertTurn(user, reply, newConversation)
                    val userEntity = checkNotNull(eventRepository.event(userId))
                    val agentEntity = checkNotNull(eventRepository.event(agentId))
                    userEntity to agentEntity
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

            executePersistedTurn(agentId, executor) { executor.execute(userEvent, agentEvent) }
            if (shouldGenerateInitialTitle) {
                generateInitialTitle(content, state.model, state.provider)
            }
        }
    }

    private suspend fun generateInitialTitle(
        firstQuestion: String,
        model: ModelProfileEntity?,
        provider: ProviderProfileEntity?
    ) {
        if (model == null || provider == null) return
        val current = conversationRepository.getConversationById(conversationId)
        val prefixFallback = firstQuestion.take(20)
        if (current?.title != "新对话" && current?.title != prefixFallback) return
        try {
            val apiKey = withContext(Dispatchers.IO) {
                apiKeyStore.getApiKey(provider.id)?.trim()?.takeIf { it.isNotEmpty() }
            }
            val request = ChatRequest(
                provider = provider, model = model, apiKey = apiKey,
                history = listOf(
                    MessageEntityStub(role = ChatRole.SYSTEM.value, text = TITLE_SYSTEM_INSTRUCTION),
                    MessageEntityStub(role = ChatRole.USER.value, text = firstQuestion)
                ),
                disableThinking = true
            )
            val generated = chatProvider.respondDirectly(request)
            val title = TitleTextNormalizer.normalize(generated).ifEmpty { prefixFallback }
            if (title.isEmpty()) return
            conversationRepository.saveConversationTitle(conversationId, title)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
        }
    }

    private fun reserveCharacterTurn(characterId: String?): Boolean {
        if (characterId == null || conversationRepository.reserveCharacterActivity(characterId)) return true
        _errorMessage.value = "这个角色正在生成回复，请稍后再试。"
        return false
    }

    private fun launchTurn(characterId: String?, block: suspend () -> Unit) {
        stopRequested = false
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
        agentEventId: String,
        executor: TurnExecutor,
        operation: suspend () -> Unit
    ) {
        activeExecutor = executor
        try {
            currentCoroutineContext().ensureActive()
            operation()
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                // Cancelling the screen's scope must not discard a resumable tool batch.
                updateAgentEventStatus(agentEventId, if (stopRequested) TurnMessageStatus.cancelled else TurnMessageStatus.interrupted)
            }
            throw cancelled
        } catch (failure: Exception) {
            updateAgentEventStatus(agentEventId, TurnMessageStatus.interrupted,
                                   errorMessage = failure.message)
            throw failure
        }
    }

    private suspend fun updateAgentEventStatus(id: String, status: TurnMessageStatus, errorMessage: String? = null) {
        val events = eventRepository.events(conversationId)
        val entity = events.firstOrNull { it.id == id && it.kindRawValue == TurnEventKind.agentMessage.name } ?: return
        val payload = runCatching { json.decodeFromString<AgentMessagePayload>(entity.payloadJson) }.getOrNull() ?: return
        if (payload.status == TurnMessageStatus.completed) return
        // A stopped turn may never have written a text draft or a final answer.
        val snapshot = _liveResponse.value?.takeIf { it.messageId == id }?.details?.referenceSnapshot
        val updated = payload.copy(status = status, errorMessage = errorMessage ?: payload.errorMessage,
            references = snapshot ?: payload.references)
        val updatedJson = json.encodeToString(updated)
        val row = entity.copy(payloadJson = updatedJson)
        if (status == TurnMessageStatus.interrupted) eventRepository.append(row)
        else eventRepository.finishAnswer(row)
    }

    fun stop() {
        stopRequested = true
        val executor = activeExecutor
        if (executor != null) executor.cancel() else generationJob?.cancel()
    }

    fun resumeVideo(agentEventRef: TurnEventEntity, turns: List<TurnView>) {
        if (_isSending.value) return
        val turnView = turns.firstOrNull { it.finalAnswer?.id == agentEventRef.id } ?: return
        val task = turnView.videoTask ?: return
        val executor = directExecutor(_uiState.value, progress)
        val characterId = _uiState.value.conversation?.characterId
        if (!reserveCharacterTurn(characterId)) return
        launchTurn(characterId) {
            executePersistedTurn(agentEventRef.id, executor) {
                executor.resumeVideo(agentEventRef, task)
            }
        }
    }

    fun resumePendingVideoTasks(turns: List<TurnView>) {
        if (_isSending.value) return
        val answer = turns.firstOrNull { it.videoTask != null &&
            it.status in listOf(TurnMessageStatus.pending, TurnMessageStatus.streaming, TurnMessageStatus.interrupted)
        }?.finalAnswer ?: return
        resumeVideoById(answer.id, turns)
    }

    fun resumeVideoById(id: String, turns: List<TurnView>) {
        viewModelScope.launch { eventRepository.event(id)?.let { resumeVideo(it, turns) } }
    }

    fun classifyInterruptedTurns(turns: List<TurnView>) {
        if (_isSending.value) return
        viewModelScope.launch {
            for (turn in turns) {
                val answer = turn.finalAnswer ?: continue
                if (turn.status !in listOf(TurnMessageStatus.pending, TurnMessageStatus.streaming)) continue
                val entity = eventRepository.event(answer.id) ?: continue
                val payload = json.decodeFromString<AgentMessagePayload>(entity.payloadJson)
                if (_isSending.value || payload.status != turn.status) continue
                val status = if (turn.executionRecord?.phase == TurnPhase.FINISHED && payload.text.isNotBlank())
                    TurnMessageStatus.completed else TurnMessageStatus.interrupted
                for (event in turn.processEvents) {
                    val activity = event.activity ?: continue
                    if (activity.state != ActivityState.RUNNING) continue
                    val row = eventRepository.event(event.id) ?: continue
                    if (_isSending.value) return@launch
                    val outcome = if (status == TurnMessageStatus.completed) ActivityState.COMPLETED else ActivityState.STOPPED
                    eventRepository.append(row.copy(payloadJson = json.encodeToString(activity.copy(state = outcome))))
                }
                if (!_isSending.value) {
                    val row = entity.copy(payloadJson = json.encodeToString(payload.copy(status = status)))
                    if (status == TurnMessageStatus.completed) eventRepository.finishAnswer(row)
                    else eventRepository.append(row)
                }
            }
        }
    }

    fun retryById(id: String, turns: List<TurnView>) {
        viewModelScope.launch { eventRepository.event(id)?.let { retryInterrupted(it, turns) } }
    }

    fun retryInterrupted(agentEventRef: TurnEventEntity, turns: List<TurnView>) {
        val payload = json.decodeFromString<AgentMessagePayload>(agentEventRef.payloadJson)
        if (_isSending.value || !payload.isFinalAnswer || payload.status != TurnMessageStatus.interrupted) return
        val turn = turns.firstOrNull { it.finalAnswer?.id == agentEventRef.id } ?: return
        if (turn.videoTask != null) return resumeVideo(agentEventRef, turns)
        val characterId = _uiState.value.conversation?.characterId
        if (!reserveCharacterTurn(characterId)) return
        val executor = directExecutor(_uiState.value, progress)
        _lastSentAssistantId.value = agentEventRef.id
        launchTurn(characterId) {
            executePersistedTurn(agentEventRef.id, executor) {
                val user = checkNotNull(eventRepository.event(turn.userEvent.id))
                val reset = payload.copy(text = "", status = TurnMessageStatus.streaming, errorMessage = null)
                val answer = agentEventRef.copy(payloadJson = json.encodeToString(reset))
                eventRepository.append(answer)
                executor.execute(user, answer)
            }
        }
    }

    suspend fun rewriteCharacterReply(messageId: String, text: String) {
        check(!_isSending.value) { "正在生成中，请先停止再改写回复。" }
        conversationRepository.rewriteCharacterReply(conversationId, messageId, text)
    }

    suspend fun toolAvailability(): ChatToolAvailability = directExecutor(_uiState.value, progress).toolAvailability()

    fun rewindToTurn(targetTurn: TurnView, allTurns: List<TurnView>) {
        if (_isSending.value) { _errorMessage.value = "正在生成中，请先停止再回溯。"; return }
        val anchor = allTurns.indexOfFirst { it.userEvent.id == targetTurn.userEvent.id }
        if (anchor == -1) { _errorMessage.value = appText("找不到要回溯的消息。"); return }
        val targetIndex = if (allTurns[anchor].isOpening) anchor + 1 else anchor
        val restored = allTurns.getOrNull(targetIndex) ?: return
        val message = (restored.userEvent.payload as? TurnEventPayload.UserMessage)?.payload ?: return
        val removed = allTurns.subList(targetIndex, allTurns.size)
        val ids = removed.flatMap { turn ->
            listOf(turn.userEvent.id) + turn.attachments.map { it.id } + turn.agentEvents.map { it.id }
        }
        viewModelScope.launch {
            try {
                val draftImages = withContext(Dispatchers.IO) {
                    restored.persistedImages().mapNotNull { ImageAttachmentStore.loadDraftAttachment(appContext, it) }
                }
                if (draftImages.size != restored.attachments.size) {
                    _errorMessage.value = appText("无法读取原消息中的图片，已保留聊天记录。")
                    return@launch
                }
                withContext(NonCancellable) {
                    conversationRepository.rewind(conversationId, ids)
                    _imageAttachments.value = draftImages
                    _draft.value = message.text
                    _statusMessage.value = null
                    _errorMessage.value = null
                    withContext(Dispatchers.IO) {
                        removed.forEach { turn ->
                            turn.persistedImages().forEach { ImageAttachmentStore.deleteAttachment(appContext, it) }
                            val answerId = turn.finalAnswer?.id ?: return@forEach
                            for (event in turn.mediaEvents) {
                                val media = (event.payload as? TurnEventPayload.CreatedMedia)?.media ?: continue
                                ImageAttachmentStore.createdFile(appContext, media, conversationId, answerId)?.delete()
                            }
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _errorMessage.value = "回溯失败：${e.message}"
            }
        }
    }

    suspend fun renameConversation(title: String) {
        conversationRepository.saveConversationTitle(conversationId, title, draftConversation.value)
    }

    fun dismissError() { _errorMessage.value = null }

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
                    eventRepository = application.turnEventRepository,
                    modelRepository = application.modelRepository,
                    providerRepository = application.providerRepository,
                    apiKeyStore = application.apiKeyStore,
                    chatProvider = application.modelProvider,
                    draftModelId = draftModelId,
                    directExecutor = { state, progress ->
                        DirectTurnExecutor(
                            application.applicationContext, conversationId,
                            application.turnEventRepository,
                            application.apiKeyStore, AgentLoop(ModelClient(application.modelProvider::sample)),
                            application.imageUnderstandingPipeline,
                            state, progress
                        )
                    }
                )
            }
        }
    }
}

/** Kotlin 扩展：把 TurnEventEntity 列表转为 TurnEvent 列表 */
internal fun List<TurnEventEntity>.compactMap(): List<TurnEvent> = mapNotNull { entity ->
    val kind = TurnEventKind.entries.firstOrNull { it.name == entity.kindRawValue } ?: return@mapNotNull null
    val payload = decodePayload(kind, entity.payloadJson) ?: return@mapNotNull null
    TurnEvent(
        id = entity.id,
        conversationId = entity.conversationId,
        seq = entity.seq,
        kind = kind,
        payload = payload,
        createdAt = java.util.Date(entity.createdAt)
    )
}

private val _payloadJson = Json { ignoreUnknownKeys = true }

private fun decodePayload(kind: TurnEventKind, payloadJson: String): com.xhyyxl.paperbutterfly.domain.TurnEventPayload? {
    return runCatching {
        when (kind) {
            TurnEventKind.userMessage -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.UserMessage(
                _payloadJson.decodeFromString<UserMessagePayload>(payloadJson))
            TurnEventKind.userAttachment -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.UserAttachment(
                _payloadJson.decodeFromString<UserAttachmentPayload>(payloadJson))
            TurnEventKind.agentMessage -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.AgentMessage(
                _payloadJson.decodeFromString<AgentMessagePayload>(payloadJson))
            TurnEventKind.webSearch, TurnEventKind.agentThinking, TurnEventKind.pageFetch,
            TurnEventKind.imageSearch, TurnEventKind.imageAnalysis, TurnEventKind.contextTrim -> {
                val activity = _payloadJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.ChatActivity>(payloadJson)
                when (kind) {
                    TurnEventKind.agentThinking -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.AgentThinking(activity)
                    TurnEventKind.webSearch -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.WebSearch(activity)
                    TurnEventKind.pageFetch -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.PageFetch(activity)
                    TurnEventKind.imageSearch -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.ImageSearch(activity)
                    TurnEventKind.imageAnalysis -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.ImageAnalysis(activity)
                    TurnEventKind.contextTrim -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.ContextTrim(activity)
                    else -> null
                }
            }
            TurnEventKind.executionRecord -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.ExecutionRecord(
                _payloadJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.TurnExecutionRecord>(payloadJson))
            TurnEventKind.webImage -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.WebImage(
                _payloadJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.ChatWebImage>(payloadJson))
            TurnEventKind.createdMedia -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.CreatedMedia(
                _payloadJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.CreatedMedia>(payloadJson))
            TurnEventKind.videoTask -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.VideoTask(
                _payloadJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.SubmittedVideoTask>(payloadJson))
            TurnEventKind.agentCheckpoint -> TurnEventPayload.Checkpoint
            TurnEventKind.visionCache, TurnEventKind.generativeReply, TurnEventKind.galleryManifest,
            TurnEventKind.legacyMetadata -> TurnEventPayload.RawJson(kind, payloadJson)
        }
    }.getOrNull()
}
