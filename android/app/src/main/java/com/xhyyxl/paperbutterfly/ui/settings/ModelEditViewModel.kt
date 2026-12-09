package com.xhyyxl.paperbutterfly.ui.settings

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.withTransaction
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal data class ModelEditUiState(
    val providerId: String,
    val modelIdentifier: String = "",
    val displayName: String = "",
    val contextWindow: String = "",
    val supportsVision: Boolean = false,
    val isDefault: Boolean = false,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isLoadingModels: Boolean = false,
    val remoteModels: List<RemoteModelEntry> = emptyList(),
    val errorMessage: String? = null
) {
    val contextWindowTokens: Int? get() = contextWindow.trim().toIntOrNull()?.takeIf { it > 0 }
    val canSave: Boolean
        get() = !isLoading && !isSaving && modelIdentifier.isNotBlank() && displayName.isNotBlank() &&
            (contextWindow.isBlank() || contextWindowTokens != null)
}

internal class ModelEditViewModel(
    providerId: String,
    private val modelId: String?,
    private val database: AppDatabase,
    private val modelRepository: ModelRepository,
    private val providerRepository: ProviderRepository,
    private val apiKeyStore: ApiKeyStore
) : ViewModel() {
    private val httpClient = HttpClient()
    private val _uiState = MutableStateFlow(ModelEditUiState(providerId = providerId, isLoading = modelId != null))
    val uiState = _uiState.asStateFlow()

    val providers = providerRepository.getAllProvidersFlow()
        .map { providers -> providers.sortedBy { it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        if (modelId != null) {
            viewModelScope.launch {
                runCatching {
                    requireNotNull(modelRepository.getModelById(modelId)) { appText("模型已删除。") }
                }.onSuccess { model ->
                    _uiState.value = ModelEditUiState(
                        providerId = model.providerId,
                        modelIdentifier = model.modelIdentifier,
                        displayName = model.displayName,
                        contextWindow = model.contextWindowTokens?.toString().orEmpty(),
                        supportsVision = model.hasVisionCapability(),
                        isDefault = model.isDefault
                    )
                }.onFailure {
                    _uiState.value = _uiState.value.copy(isLoading = false, errorMessage = it.message ?: "无法读取模型。")
                }
            }
        }
    }

    fun onProviderChange(providerId: String) {
        val state = _uiState.value
        if (providerId != state.providerId) {
            _uiState.value = state.copy(providerId = providerId, contextWindow = "", remoteModels = emptyList(), errorMessage = null)
        }
    }

    fun onIdentifierChange(value: String) {
        val state = _uiState.value
        val window = if (state.modelIdentifier.trim() == value.trim()) state.contextWindow
            else state.remoteModels.firstOrNull { it.id == value.trim() }?.contextWindowTokens?.toString().orEmpty()
        _uiState.value = state.copy(modelIdentifier = value, contextWindow = window)
    }

    fun onContextWindowChange(value: String) {
        _uiState.value = _uiState.value.copy(contextWindow = value)
    }

    fun onDisplayNameChange(value: String) {
        _uiState.value = _uiState.value.copy(displayName = value)
    }

    fun onVisionChange(value: Boolean) {
        _uiState.value = _uiState.value.copy(supportsVision = value)
    }

    fun onDefaultChange(value: Boolean) {
        _uiState.value = _uiState.value.copy(isDefault = value)
    }

    fun dismissError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    fun onRemoteModelSelected(id: String) {
        val state = _uiState.value
        val model = state.remoteModels.firstOrNull { it.id == id } ?: return
        onIdentifierChange(id)
        _uiState.value = _uiState.value.copy(displayName = state.displayName.ifBlank { model.displayName })
    }

    fun loadRemoteModels() {
        val state = _uiState.value
        if (state.isLoadingModels || state.isSaving) return

        _uiState.value = state.copy(isLoadingModels = true, errorMessage = null)
        viewModelScope.launch {
            val result = runCatching {
                val provider = requireNotNull(providerRepository.getProviderById(state.providerId)) { appText("服务商已删除。") }
                RemoteModelsFetcher(httpClient).fetch(
                    provider.baseUrl, apiKeyStore.getApiKey(provider.id).orEmpty(), provider.providerType
                )
            }
            coroutineContext.ensureActive()
            val current = _uiState.value.copy(isLoadingModels = false)
            _uiState.value = result.fold(
                onSuccess = { models ->
                    val detectedWindow = models.firstOrNull { it.id == current.modelIdentifier.trim() }?.contextWindowTokens
                    current.copy(
                        remoteModels = models,
                        contextWindow = current.contextWindow.ifBlank { detectedWindow?.toString().orEmpty() }
                    )
                },
                onFailure = { current.copy(errorMessage = it.message ?: appText("获取模型列表失败。")) }
            )
        }
    }

    fun save(onSaved: () -> Unit) {
        val state = _uiState.value
        if (!state.canSave) return

        _uiState.value = state.copy(isSaving = true, errorMessage = null)
        viewModelScope.launch {
            runCatching {
                database.withTransaction {
                    requireNotNull(providerRepository.getProviderById(state.providerId)) { appText("服务商已删除。") }
                    val existingModel = modelId?.let {
                        requireNotNull(modelRepository.getModelById(it)) { appText("模型已删除。") }
                    }
                    val model = existingModel ?: ModelProfileEntity(
                        providerId = state.providerId,
                        modelIdentifier = "",
                        displayName = "",
                        capabilities = ModelProfileEntity.CAPABILITY_TEXT_ONLY or ModelProfileEntity.CAPABILITY_STREAMING
                    )
                    val capabilities = if (state.supportsVision) {
                        model.capabilities or ModelProfileEntity.CAPABILITY_VISION
                    } else {
                        model.capabilities and ModelProfileEntity.CAPABILITY_VISION.inv()
                    }
                    val configured = model.copy(
                        providerId = state.providerId,
                        modelIdentifier = state.modelIdentifier.trim(),
                        displayName = state.displayName.trim(),
                        contextWindowTokens = state.contextWindowTokens,
                        capabilities = capabilities,
                        isDefault = state.isDefault
                    )
                    if (existingModel == null) modelRepository.insertModel(configured)
                    else modelRepository.updateModel(configured)
                    if (state.isDefault) modelRepository.setDefaultModel(configured.id)
                }
            }.onSuccess {
                _uiState.value = _uiState.value.copy(isSaving = false)
                onSaved()
            }.onFailure {
                _uiState.value = _uiState.value.copy(isSaving = false, errorMessage = it.message ?: "保存失败。")
            }
        }
    }

    override fun onCleared() {
        httpClient.close()
        super.onCleared()
    }

    companion object {
        fun factory(application: PaperButterflyApplication, providerId: String, modelId: String?): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ModelEditViewModel(
                    providerId = providerId,
                    modelId = modelId,
                    database = application.database,
                    modelRepository = application.modelRepository,
                    providerRepository = application.providerRepository,
                    apiKeyStore = application.apiKeyStore
                )
            }
        }
    }
}
