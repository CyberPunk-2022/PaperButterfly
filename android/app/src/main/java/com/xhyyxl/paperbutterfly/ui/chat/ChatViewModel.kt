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
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.AgentMessagePayload
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.DraftImageAttachment
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.ChatRole
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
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

    /**
     * 兼容桥接：把 TurnView 列表展开为 MessageEntity 列表，供 ChatScreen 现有渲染使用。
     * 待 ChatScreen 完成迁移后删除。
     */
    @Suppress("DEPRECATION")
    val messages: StateFlow<List<com.xhyyxl.paperbutterfly.data.entity.MessageEntity>?> =
        turns.map { turnList ->
            turnList?.flatMap { turn ->
                val list = mutableListOf<com.xhyyxl.paperbutterfly.data.entity.MessageEntity>()
                val uid = turn.userEvent.id.toString()
                val uPayload = (turn.userEvent.payload as? TurnEventPayload.UserMessage)?.payload
                if (uPayload != null) {
                    list.add(com.xhyyxl.paperbutterfly.data.entity.MessageEntity(
                        id = uid, conversationId = conversationId,
                        role = com.xhyyxl.paperbutterfly.data.entity.MessageEntity.ROLE_USER,
                        text = uPayload.text,
                        status = com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_COMPLETED,
                        createdAt = turn.userEvent.createdAt.time
                    ))
                }
                val fa = turn.finalAnswer
                if (fa != null) {
                    val aPayload = (fa.payload as? TurnEventPayload.AgentMessage)?.payload
                    if (aPayload != null) {
                        val details = rebuildChatResponseDetails(turn.agentEvents)
                        val detailsJson = if (details.hasSavedDetails)
                            json.encodeToString(ChatResponseDetails.serializer(), details) else null
                        list.add(com.xhyyxl.paperbutterfly.data.entity.MessageEntity(
                            id = fa.id.toString(), conversationId = conversationId,
                            parentMessageId = uid,
                            role = com.xhyyxl.paperbutterfly.data.entity.MessageEntity.ROLE_ASSISTANT,
                            text = aPayload.text,
                            status = when (aPayload.status) {
                                TurnMessageStatus.pending -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_PENDING
                                TurnMessageStatus.streaming -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_STREAMING
                                TurnMessageStatus.completed -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_COMPLETED
                                TurnMessageStatus.failed -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_FAILED
                                TurnMessageStatus.cancelled -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_CANCELLED
                                TurnMessageStatus.interrupted -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_INTERRUPTED
                                else -> com.xhyyxl.paperbutterfly.data.entity.MessageEntity.STATUS_STREAMING
                            },
                            modelIdentifier = aPayload.modelIdentifier,
                            errorMessage = aPayload.errorMessage,
                            responseDetailsJson = detailsJson,
                            clientRequestId = fa.id.toString(),
                            executionMode = DirectTurnExecutor.MODE,
                            createdAt = fa.createdAt.time
                        ))
                    }
                }
                list
            }
        }.stateIn(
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

    suspend fun saveCharacter(character: CharacterProfileEntity) {
        check(!_isSending.value) { "正在生成中，请先停止再编辑角色。" }
        conversationRepository.updateCharacter(character)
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
                    // 写入 userMessage 事件
                    if (newConversation != null) conversationRepository.insertConversation(newConversation)
                    val userPayload = UserMessagePayload(
                        text = content,
                        clientRequestId = userId,
                        executionMode = executor.mode
                    )
                    val uPayloadJson = json.encodeToString(userPayload)
                    val uSeq = eventRepository.nextSeq(conversationId)
                    val userEntity = TurnEventEntity(
                        id = userId, conversationId = conversationId, seq = uSeq,
                        kindRawValue = TurnEventKind.userMessage.name, payloadJson = uPayloadJson
                    )
                    eventRepository.append(userEntity)

                    // 写入 userAttachment 事件
                    for (attachment in saved) {
                        val attachPayload = UserAttachmentPayload(id = attachment.id, fileURL = attachment.fileURL, mimeType = attachment.mimeType)
                        val attachPayloadJson = json.encodeToString(attachPayload)
                        val aSeq = eventRepository.nextSeq(conversationId)
                        eventRepository.append(TurnEventEntity(
                            conversationId = conversationId, seq = aSeq,
                            kindRawValue = TurnEventKind.userAttachment.name, payloadJson = attachPayloadJson
                        ))
                    }

                    // 写入 agentMessage 占位事件（status = pending）
                    val agentPayload = AgentMessagePayload(
                        text = "", phase = com.xhyyxl.paperbutterfly.domain.TurnMessagePhase.finalAnswer,
                        status = TurnMessageStatus.pending,
                        modelIdentifier = state.model?.modelIdentifier
                    )
                    val agPayloadJson = json.encodeToString(agentPayload)
                    val agSeq = eventRepository.nextSeq(conversationId)
                    val agentEntity = TurnEventEntity(
                        id = agentId, conversationId = conversationId, seq = agSeq,
                        kindRawValue = TurnEventKind.agentMessage.name, payloadJson = agPayloadJson
                    )
                    eventRepository.append(agentEntity)

                    // 更新会话标题前缀
                    val conversation = conversationRepository.getConversationById(conversationId)
                    if (conversation != null && conversation.title == "新对话" && content.isNotEmpty()) {
                        conversationRepository.updateConversation(conversation.copy(title = content.take(20)))
                    }
                    conversationRepository.touchConversation(conversationId)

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
                updateAgentEventStatus(agentEventId, TurnMessageStatus.cancelled)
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
        val updated = payload.copy(status = status, errorMessage = errorMessage ?: payload.errorMessage)
        val updatedJson = json.encodeToString(updated)
        eventRepository.append(entity.copy(payloadJson = updatedJson))
    }

    fun stop() {
        val executor = activeExecutor
        if (executor != null) executor.cancel() else generationJob?.cancel()
    }

    fun resumeVideo(agentEventRef: TurnEventEntity, turns: List<TurnView>) {
        if (_isSending.value) return
        val turnView = turns.firstOrNull { it.agentEvents.any { e -> e.id.toString() == agentEventRef.id } } ?: return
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
        val turnView = turns.firstOrNull { it.videoTask != null } ?: return
        val agentEvent = turnView.agentEvents.lastOrNull { it.kind == TurnEventKind.agentMessage } ?: return
        val events = eventRepository.eventsFlow(conversationId)
        viewModelScope.launch {
            val allEvents = events.first()
            val entity = allEvents.firstOrNull { it.id == agentEvent.id.toString() } ?: return@launch
            resumeVideo(entity, turns)
        }
    }

    fun classifyInterruptedTurns(turns: List<TurnView>) {
        if (_isSending.value) return
        viewModelScope.launch {
            val allEvents = eventRepository.events(conversationId)
            for (turn in turns) {
                val finalAnswer = turn.finalAnswer ?: continue
                if (finalAnswer.payload !is com.xhyyxl.paperbutterfly.domain.TurnEventPayload ||
                    true /* always process streaming ones */) {
                    val entity = allEvents.firstOrNull { it.id == finalAnswer.id.toString() } ?: continue
                    val payload = runCatching { json.decodeFromString<AgentMessagePayload>(entity.payloadJson) }.getOrNull() ?: continue
                    if (payload.status != TurnMessageStatus.streaming) continue
                    val record = turn.executionRecord
                    val newStatus = if (record?.phase == TurnPhase.FINISHED) TurnMessageStatus.completed else TurnMessageStatus.interrupted
                    val updatedPayload = payload.copy(status = newStatus)
                    eventRepository.append(entity.copy(payloadJson = json.encodeToString(updatedPayload)))
                }
            }
        }
    }

    fun retryInterrupted(agentEventRef: TurnEventEntity, turns: List<TurnView>) {
        val payload = runCatching { json.decodeFromString<AgentMessagePayload>(agentEventRef.payloadJson) }.getOrNull() ?: return
        if (_isSending.value || payload.status != TurnMessageStatus.interrupted) return
        val turnView = turns.firstOrNull { it.agentEvents.any { e -> e.id.toString() == agentEventRef.id } } ?: return
        val characterId = _uiState.value.conversation?.characterId
        if (!reserveCharacterTurn(characterId)) return
        val executor = directExecutor(_uiState.value, progress)
        viewModelScope.launch {
            // 重置 executionRecord phase
            val allEvents = eventRepository.events(conversationId)
            val record = turnView.executionRecord
            if (record != null) {
                val reset = record.copy(phase = TurnPhase.CONTEXT_ASSEMBLY, interrupted = false)
                val resetJson = json.encodeToString(reset)
                val existingRecord = allEvents.firstOrNull { it.kindRawValue == TurnEventKind.executionRecord.name && it.conversationId == conversationId }
                if (existingRecord != null) {
                    eventRepository.append(existingRecord.copy(payloadJson = resetJson))
                }
            }
            // 重置 agentMessage 状态
            val updatedPayload = payload.copy(status = TurnMessageStatus.streaming, errorMessage = null)
            eventRepository.append(agentEventRef.copy(payloadJson = json.encodeToString(updatedPayload)))

            // 找用户消息事件
            val userEntity = allEvents.firstOrNull { it.id == turnView.userEvent.id.toString() } ?: return@launch
            launchTurn(characterId) {
                executePersistedTurn(agentEventRef.id, executor) {
                    executor.execute(userEntity, agentEventRef)
                }
            }
        }
    }

    suspend fun rewriteCharacterReply(messageId: String, text: String) {
        check(!_isSending.value) { "正在生成中，请先停止再改写回复。" }
        conversationRepository.rewriteCharacterReply(conversationId, messageId, text)
    }

    suspend fun toolAvailability(): ChatToolAvailability = directExecutor(_uiState.value, progress).toolAvailability()

    // ── ChatScreen 兼容桥接（待 ChatScreen 迁移后删除）────────────────

    /** 桥接：从 MessageEntity.id 找到对应的 TurnEventEntity 并恢复视频 */
    @JvmName("resumeVideoLegacy")
    @Suppress("DEPRECATION")
    fun resumeVideo(message: com.xhyyxl.paperbutterfly.data.entity.MessageEntity) {
        val currentTurns = turns.value ?: return
        val agentEvent = findAgentEventEntity(message.id, currentTurns) ?: return
        resumeVideo(agentEvent, currentTurns)
    }

    /** 桥接：从 List<MessageEntity> 扫描视频任务 */
    @JvmName("resumePendingVideoTasksLegacy")
    @Suppress("DEPRECATION")
    fun resumePendingVideoTasks(messages: List<com.xhyyxl.paperbutterfly.data.entity.MessageEntity>) {
        val currentTurns = turns.value ?: return
        resumePendingVideoTasks(currentTurns)
    }

    /** 桥接：从 List<MessageEntity> 分类中断消息 */
    @JvmName("classifyInterruptedMessagesLegacy")
    @Suppress("DEPRECATION")
    fun classifyInterruptedMessages(messages: List<com.xhyyxl.paperbutterfly.data.entity.MessageEntity>) {
        val currentTurns = turns.value ?: return
        classifyInterruptedTurns(currentTurns)
    }

    /** 桥接：从 MessageEntity 重试中断 */
    @JvmName("retryInterruptedLegacy")
    @Suppress("DEPRECATION")
    fun retryInterrupted(assistantMessage: com.xhyyxl.paperbutterfly.data.entity.MessageEntity,
                         messages: List<com.xhyyxl.paperbutterfly.data.entity.MessageEntity>) {
        val currentTurns = turns.value ?: return
        val agentEvent = findAgentEventEntity(assistantMessage.id, currentTurns) ?: return
        retryInterrupted(agentEvent, currentTurns)
    }

    /** 桥接：从 MessageEntity 回溯 */
    @Suppress("DEPRECATION")
    fun rewindToMessage(targetMessage: com.xhyyxl.paperbutterfly.data.entity.MessageEntity,
                        allMessages: List<com.xhyyxl.paperbutterfly.data.entity.MessageEntity>) {
        val currentTurns = turns.value ?: return
        // 找到包含该消息的 turn
        val targetTurn = currentTurns.firstOrNull { turn ->
            turn.userEvent.id.toString() == targetMessage.id ||
            turn.agentEvents.any { it.id.toString() == targetMessage.id }
        } ?: return
        rewindToTurn(targetTurn, currentTurns)
    }

    private fun findAgentEventEntity(id: String, turns: List<TurnView>): com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity? {
        viewModelScope.launch {
            // async lookup; for now return null and let the coroutine handle it
        }
        // synchronous best-effort: look at last sent
        return null // will be fixed when ChatScreen is migrated
    }

    fun rewindToTurn(targetTurn: TurnView, allTurns: List<TurnView>) {
        if (_isSending.value) { _errorMessage.value = "正在生成中，请先停止再回溯。"; return }
        val targetIndex = allTurns.indexOfFirst { it.userEvent.id == targetTurn.userEvent.id }
        if (targetIndex == -1) { _errorMessage.value = "找不到要回溯的 turn。"; return }

        viewModelScope.launch {
            runCatching {
                // 恢复用户消息到草稿
                val userPayload = (targetTurn.userEvent.payload as? com.xhyyxl.paperbutterfly.domain.TurnEventPayload.UserMessage)?.payload
                if (userPayload != null) {
                    // 恢复附件（从文件系统加载）
                    val draftAttachments = targetTurn.attachments.mapNotNull { event ->
                        (event.payload as? com.xhyyxl.paperbutterfly.domain.TurnEventPayload.UserAttachment)?.payload?.let { p ->
                            ImageAttachmentStore.loadDraftAttachment(appContext,
                                com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment(
                                    id = p.id,
                                    fileURL = p.fileURL,
                                    mimeType = p.mimeType
                                ))
                        }
                    }
                    _imageAttachments.value = draftAttachments
                    _draft.value = userPayload.text
                }

                // 删除目标 turn 及之后的全部事件
                val turnsToDelete = allTurns.subList(targetIndex, allTurns.size)
                val idsToDelete = turnsToDelete.flatMap { turn ->
                    (listOf(turn.userEvent) + turn.attachments + turn.agentEvents).map { it.id.toString() }
                }.toSet()
                val allEvents = eventRepository.events(conversationId)
                for (event in allEvents) {
                    if (event.id in idsToDelete) {
                        // 清理附件文件
                        val p = runCatching { json.decodeFromString<UserAttachmentPayload>(event.payloadJson) }.getOrNull()
                        p?.let { ImageAttachmentStore.deleteAttachment(appContext,
                            com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment(
                                id = it.id, fileURL = it.fileURL, mimeType = it.mimeType)) }
                        eventRepository.deleteById(event.id)
                    }
                }
                conversationRepository.touchConversation(conversationId)
                _statusMessage.value = null
                _errorMessage.value = null
            }.onFailure { e ->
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
                    chatProvider = application.titleProvider,
                    draftModelId = draftModelId,
                    directExecutor = { state, progress ->
                        DirectTurnExecutor(
                            application.applicationContext, conversationId,
                            application.turnEventRepository,
                            application.apiKeyStore, application.chatResponder,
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
private fun List<TurnEventEntity>.compactMap(): List<TurnEvent> = mapNotNull { entity ->
    val kind = TurnEventKind.entries.firstOrNull { it.name == entity.kindRawValue } ?: return@mapNotNull null
    val payload = decodePayload(kind, entity.payloadJson) ?: return@mapNotNull null
    TurnEvent(
        id = java.util.UUID.fromString(entity.id),
        conversationId = java.util.UUID.fromString(entity.conversationId),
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
            TurnEventKind.generativeReply -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.RawJson(TurnEventKind.generativeReply, payloadJson)
            TurnEventKind.galleryManifest -> com.xhyyxl.paperbutterfly.domain.TurnEventPayload.RawJson(TurnEventKind.galleryManifest, payloadJson)
        }
    }.getOrNull()
}
