package com.xhyyxl.paperbutterfly.ui.chat

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ConversationListUiState(
    val conversations: List<ConversationEntity> = emptyList(),
    val models: List<ModelProfileEntity> = emptyList(),
    val isLoading: Boolean = true,
    val errorMessage: String? = null
) {
    val hasModels: Boolean get() = models.isNotEmpty()
    val defaultModel: ModelProfileEntity?
        get() = models.firstOrNull { it.isDefault } ?: models.firstOrNull()
}

class ConversationListViewModel(
    private val conversationRepository: ConversationRepository,
    private val modelRepository: ModelRepository,
    private val appContext: Context
) : ViewModel() {

    private val errorMessage = MutableStateFlow<String?>(null)
    private var createJob: Job? = null

    val uiState: StateFlow<ConversationListUiState> = combine(
        conversationRepository.getRegularConversationsFlow(),
        modelRepository.getAllModelsFlow(),
        errorMessage
    ) { conversations, models, error ->
        ConversationListUiState(
            conversations = conversations,
            models = models,
            isLoading = false,
            errorMessage = error
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ConversationListUiState()
    )

    /**
     * 使用默认模型创建新对话，成功后通过回调导航到聊天页
     */
    fun createConversation(onCreated: (String) -> Unit) {
        if (createJob?.isActive == true) return
        val model = uiState.value.defaultModel ?: return
        createJob = viewModelScope.launch {
            runCatching {
                val conversation = ConversationEntity(
                    title = "新对话",
                    modelProfileId = model.id
                )
                conversationRepository.insertConversation(conversation)
                conversation.id
            }.onSuccess(onCreated)
                .onFailure { errorMessage.value = it.message ?: "创建对话失败" }
        }
    }

    fun deleteConversation(conversation: ConversationEntity) {
        viewModelScope.launch {
            runCatching {
                conversationRepository.deleteConversation(conversation)
                withContext(Dispatchers.IO) { ImageAttachmentStore.removeConversationFiles(appContext, conversation.id) }
            }.onFailure { errorMessage.value = it.message ?: "删除对话失败" }
        }
    }

    suspend fun renameConversation(conversationId: String, title: String) {
        val conversation = checkNotNull(conversationRepository.getConversationById(conversationId)) {
            "对话已经不存在。"
        }
        conversationRepository.updateConversation(conversation.copy(title = title))
    }

    fun dismissError() {
        errorMessage.value = null
    }

    companion object {
        fun factory(application: PaperButterflyApplication): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ConversationListViewModel(
                    conversationRepository = application.conversationRepository,
                    modelRepository = application.modelRepository,
                    appContext = application
                )
            }
        }
    }
}
