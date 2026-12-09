package com.xhyyxl.paperbutterfly.ui.settings

import com.xhyyxl.paperbutterfly.localization.appText
import com.xhyyxl.paperbutterfly.domain.ChatAPIFormat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.withTransaction
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

internal data class ProviderModelDraft(
    val model: RemoteModelEntry,
    val isRemote: Boolean,
    val supportsVision: Boolean = false,
    val window: String = model.contextWindowTokens?.toString().orEmpty()
) {
    val contextWindowTokens: Int? get() = window.trim().toIntOrNull()?.takeIf { it > 0 }
    val hasValidWindow: Boolean get() = window.isBlank() || contextWindowTokens != null
}

internal data class ProviderEditUiState(
    val name: String = "",
    val baseUrl: String = "",
    val originalBaseUrl: String? = null,
    val providerType: String = ChatAPIFormat.OPENAI.storedValue,
    val apiKey: String = "",
    val manualModelId: String = "",
    val savedModels: List<ModelProfileEntity> = emptyList(),
    val drafts: List<ProviderModelDraft> = emptyList(),
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val isTesting: Boolean = false,
    val remoteModels: List<RemoteModelEntry> = emptyList(),
    val infoMessage: String? = null,
    val errorMessage: String? = null
) {
    val normalizedBaseUrl: String get() = baseUrl.trim().trimEnd('/')
    val canConnect: Boolean get() = !isLoading && name.isNotBlank() && parseProviderUrl(baseUrl) != null
    val usesSavedKey: Boolean get() = originalBaseUrl?.let { hasSameProviderOrigin(it, baseUrl) } == true
    val preset: ProviderPreset get() = ProviderPreset.matching(baseUrl)
    val apiFormat: ChatAPIFormat get() = ChatAPIFormat.from(providerType)
    val remoteSelectionIds: Set<String> get() = remoteModels.map { it.id }.intersect(drafts.map { it.model.id }.toSet())
    val remoteSelectionCount: Int get() = remoteSelectionIds.size
    val canAddManualModel: Boolean get() = manualModelId.isNotBlank() &&
        savedModels.none { it.modelIdentifier == manualModelId.trim() } && drafts.none { it.model.id == manualModelId.trim() }
    val canSave: Boolean get() = canConnect && !isSaving &&
        (originalBaseUrl != null || drafts.isNotEmpty()) && drafts.all(ProviderModelDraft::hasValidWindow)
}

internal class ProviderEditViewModel(
    private val providerId: String?,
    private val database: AppDatabase,
    private val providerRepository: ProviderRepository,
    private val modelRepository: ModelRepository,
    private val apiKeyStore: ApiKeyStore
) : ViewModel() {
    private val httpClient = HttpClient()
    private val _uiState = MutableStateFlow(ProviderEditUiState(isLoading = providerId != null))
    val uiState: StateFlow<ProviderEditUiState> = _uiState.asStateFlow()
    private var testJob: Job? = null

    init {
        if (providerId != null) {
            viewModelScope.launch {
                try {
                    val provider = requireNotNull(providerRepository.getProviderById(providerId)) { appText("服务商已删除。") }
                    _uiState.value = ProviderEditUiState(
                        name = provider.name,
                        baseUrl = provider.baseUrl,
                        originalBaseUrl = provider.baseUrl,
                        providerType = provider.providerType,
                        savedModels = modelRepository.getModelsByProviderFlow(providerId).first()
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    _uiState.value = ProviderEditUiState(errorMessage = error.message ?: "无法读取服务商。")
                }
            }
        }
    }

    fun onNameChange(value: String) {
        _uiState.value = _uiState.value.copy(name = value)
    }

    fun selectPreset(preset: ProviderPreset) {
        val state = _uiState.value
        if (preset == state.preset) return
        if (preset != ProviderPreset.CUSTOM && (state.name.isBlank() || state.name == state.preset.label)) {
            onNameChange(preset.label)
        }
        if (preset != ProviderPreset.CUSTOM) onFormatChange(ChatAPIFormat.OPENAI)
        onBaseUrlChange(preset.baseUrl)
    }

    fun onBaseUrlChange(value: String) {
        val state = _uiState.value
        testJob?.cancel()
        _uiState.value = state.copy(
            baseUrl = value,
            apiKey = state.apiKey.takeIf { hasSameProviderOrigin(state.baseUrl, value) }.orEmpty(),
            isTesting = false,
            drafts = state.drafts.filterNot(ProviderModelDraft::isRemote),
            remoteModels = emptyList(),
            infoMessage = null
        )
    }

    fun onFormatChange(format: ChatAPIFormat) {
        val state = _uiState.value
        if (state.providerType == format.storedValue) return
        testJob?.cancel()
        _uiState.value = state.copy(
            providerType = format.storedValue,
            isTesting = false,
            drafts = state.drafts.filterNot(ProviderModelDraft::isRemote),
            remoteModels = emptyList(),
            infoMessage = null,
            errorMessage = null
        )
    }

    fun onApiKeyChange(value: String) {
        testJob?.cancel()
        _uiState.value = _uiState.value.copy(apiKey = value, isTesting = false, remoteModels = emptyList(), infoMessage = null)
    }

    fun onManualModelIdChange(value: String) {
        _uiState.value = _uiState.value.copy(manualModelId = value)
    }

    fun addManualModel() {
        val state = _uiState.value
        if (!state.canAddManualModel) return
        val id = state.manualModelId.trim()
        val remote = state.remoteModels.firstOrNull { it.id == id }
        val draft = ProviderModelDraft(remote ?: RemoteModelEntry(id), isRemote = remote != null)
        _uiState.value = state.copy(drafts = state.drafts + draft, manualModelId = "")
    }

    fun toggleModel(model: RemoteModelEntry) {
        val state = _uiState.value
        if (state.savedModels.any { it.modelIdentifier == model.id }) return
        if (state.drafts.any { it.model.id == model.id }) {
            removeDraft(model.id)
        } else {
            _uiState.value = state.copy(drafts = state.drafts + ProviderModelDraft(model, isRemote = true))
        }
    }

    fun removeDraft(id: String) {
        val state = _uiState.value
        _uiState.value = state.copy(drafts = state.drafts.filterNot { it.model.id == id })
    }

    fun changeVision(id: String, vision: Boolean) = updateDraft(id) { it.copy(supportsVision = vision) }

    fun changeWindow(id: String, window: String) = updateDraft(id) { it.copy(window = window) }

    private fun updateDraft(id: String, change: (ProviderModelDraft) -> ProviderModelDraft) {
        val state = _uiState.value
        _uiState.value = state.copy(drafts = state.drafts.map { if (it.model.id == id) change(it) else it })
    }

    fun dismissError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    fun testConnectionAndFetchModels() {
        val state = _uiState.value
        if (!state.canConnect || state.isTesting || state.isSaving) return

        _uiState.value = state.copy(isTesting = true, errorMessage = null, infoMessage = null)
        testJob = viewModelScope.launch {
            val result = runCatching {
                val savedKey = if (state.usesSavedKey) providerId?.let(apiKeyStore::getApiKey) else null
                val key = state.apiKey.trim().ifEmpty { savedKey.orEmpty() }
                RemoteModelsFetcher(httpClient).fetch(state.normalizedBaseUrl, key, state.providerType)
            }
            coroutineContext.ensureActive()
            val current = _uiState.value.copy(isTesting = false)
            _uiState.value = result.fold(
                onSuccess = { models ->
                    current.copy(remoteModels = models, infoMessage = appText("已获取 ${models.size} 个模型。", "Fetched ${models.size} models."))
                },
                onFailure = { current.copy(errorMessage = it.message ?: appText("连接测试失败。")) }
            )
        }
    }

    fun save(onSaved: () -> Unit) {
        val state = _uiState.value
        if (!state.canSave) return

        testJob?.cancel()
        _uiState.value = state.copy(isSaving = true, isTesting = false, errorMessage = null)
        viewModelScope.launch {
            var keyToRestore: Pair<String, String?>? = null
            try {
                database.withTransaction {
                    val currentProvider = providerId?.let {
                        requireNotNull(providerRepository.getProviderById(it)) { appText("服务商已删除。") }
                    }
                    val name = state.name.trim()
                    val baseUrl = state.normalizedBaseUrl
                    val provider = currentProvider?.copy(name = name, baseUrl = baseUrl, providerType = state.providerType)
                        ?: ProviderProfileEntity(name = name, baseUrl = baseUrl, providerType = state.providerType)
                    if (currentProvider == null) providerRepository.insertProvider(provider)
                    else providerRepository.updateProvider(provider)

                    val stored = modelRepository.getModelsByProviderFlow(provider.id).first()
                    val storedIDs = stored.mapTo(mutableSetOf(), ModelProfileEntity::modelIdentifier)
                    val windows = state.remoteModels.associate { it.id to it.contextWindowTokens }
                    for (model in stored) {
                        val window = windows[model.modelIdentifier] ?: continue
                        if (model.contextWindowTokens == null) {
                            modelRepository.updateModel(model.copy(contextWindowTokens = window))
                        }
                    }

                    var needsDefault = modelRepository.getAllModelsFlow().first().isEmpty()
                    for (draft in state.drafts.filterNot { it.model.id in storedIDs }) {
                        val baseCapabilities = ModelProfileEntity.CAPABILITY_TEXT_ONLY or ModelProfileEntity.CAPABILITY_STREAMING
                        modelRepository.insertModel(
                            ModelProfileEntity(
                                providerId = provider.id,
                                modelIdentifier = draft.model.id,
                                displayName = draft.model.displayName,
                                capabilities = if (draft.supportsVision) baseCapabilities or ModelProfileEntity.CAPABILITY_VISION else baseCapabilities,
                                contextWindowTokens = draft.contextWindowTokens,
                                isDefault = needsDefault
                            )
                        )
                        needsDefault = false
                    }

                    val key = state.apiKey.trim()
                    if (key.isNotEmpty() || (currentProvider != null && !state.usesSavedKey)) {
                        keyToRestore = provider.id to apiKeyStore.getApiKey(provider.id)
                        writeKey(provider.id, key.ifEmpty { null })
                    }
                }
            } catch (error: Exception) {
                val recovery = runCatching { keyToRestore?.let { (id, key) -> writeKey(id, key) } }
                if (error is CancellationException) throw error
                val message = if (recovery.isFailure) "配置保存失败，恢复 API Key 时也遇到错误。" else error.message ?: "保存失败。"
                _uiState.value = _uiState.value.copy(isSaving = false, errorMessage = message)
                return@launch
            }
            _uiState.value = _uiState.value.copy(isSaving = false)
            onSaved()
        }
    }

    private fun writeKey(id: String, key: String?) {
        if (key == null) apiKeyStore.removeApiKey(id) else apiKeyStore.setApiKey(id, key)
    }

    override fun onCleared() {
        httpClient.close()
        super.onCleared()
    }

    companion object {
        fun factory(application: PaperButterflyApplication, providerId: String?): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ProviderEditViewModel(
                    providerId = providerId,
                    database = application.database,
                    providerRepository = application.providerRepository,
                    modelRepository = application.modelRepository,
                    apiKeyStore = application.apiKeyStore
                )
            }
        }
    }
}
