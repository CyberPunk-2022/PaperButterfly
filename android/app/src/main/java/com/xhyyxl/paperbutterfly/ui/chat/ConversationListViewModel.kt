package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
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

    fun deleteConversation(conversation: ConversationEntity) {
        viewModelScope.launch {
            runCatching {
                conversationRepository.deleteConversation(conversation)
                withContext(Dispatchers.IO) { ImageAttachmentStore.removeConversationFiles(appContext, conversation.id) }
            }.onFailure { errorMessage.value = it.message ?: appText("删除对话失败") }
        }
    }

    suspend fun renameConversation(conversationId: String, title: String) {
        conversationRepository.saveConversationTitle(conversationId, title)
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
