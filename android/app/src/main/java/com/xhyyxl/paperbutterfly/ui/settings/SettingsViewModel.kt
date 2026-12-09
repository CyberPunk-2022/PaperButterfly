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
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import com.xhyyxl.paperbutterfly.domain.MediaPreferences
import com.xhyyxl.paperbutterfly.domain.WebResearchOptions
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 导入预览：向用户展示将要发生什么，确认后才落库 */
data class ImportPreview(
    val payload: ApiConfigTransfer.Payload,
    val newProviderNames: List<String>,
    val overwriteProviderNames: List<String>,
    val modelCount: Int
)

class SettingsViewModel internal constructor(
    private val database: AppDatabase,
    private val providerRepository: ProviderRepository,
    private val modelRepository: ModelRepository,
    private val apiKeyStore: ApiKeyStore,
    private val mediaPreferences: MediaPreferences
) : ViewModel() {

    val providers: StateFlow<List<ProviderProfileEntity>> =
        providerRepository.getAllProvidersFlow()
            .map { providers -> providers.sortedByDescending { it.updatedAt } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList()
            )

    val models: StateFlow<List<ModelProfileEntity>> =
        modelRepository.getAllModelsFlow()
            .map { models -> models.sortedByDescending { it.updatedAt } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5_000),
                initialValue = emptyList()
            )

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    fun deleteProvider(provider: ProviderProfileEntity) {
        viewModelScope.launch {
            runCatching {
                database.withTransaction {
                    modelRepository.getModelsByProviderFlow(provider.id).first()
                        .forEach { modelRepository.deleteModel(it) }
                    providerRepository.deleteProvider(provider)
                }
                apiKeyStore.removeApiKey(provider.id)
            }.onFailure { _errorMessage.value = it.message ?: "删除服务商失败。" }
        }
    }

    fun deleteModel(model: ModelProfileEntity) {
        viewModelScope.launch {
            runCatching {
                database.withTransaction {
                    val existing = modelRepository.getModelById(model.id) ?: return@withTransaction
                    modelRepository.deleteModel(existing)
                    if (existing.isDefault) {
                        modelRepository.getAllModelsFlow().first().maxByOrNull { it.updatedAt }?.let {
                            modelRepository.setDefaultModel(it.id)
                        }
                    }
                }
            }.onFailure { _errorMessage.value = it.message ?: "删除模型失败。" }
        }
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    internal fun mediaSettings(kind: CreatedMedia.Kind) = mediaPreferences.settings(kind)

    internal fun imageFormat() = mediaPreferences.imageFormat()

    internal suspend fun hasMediaKey(kind: CreatedMedia.Kind): Boolean = withContext(Dispatchers.IO) {
        val stored = apiKeyStore.getApiKey(mediaPreferences.credentialId(kind))
        !mediaPreferences.key(stored, mediaPreferences.settings(kind)).isNullOrBlank()
    }

    internal suspend fun saveMediaSettings(
        kind: CreatedMedia.Kind,
        settings: MediaModelSettings,
        format: MediaModelSettings.ImageFormat,
        apiKey: String?,
        remove: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val credentialId = mediaPreferences.credentialId(kind)
        if (remove) {
            apiKeyStore.removeApiKey(credentialId)
        } else {
            val endpoint = requireNotNull(settings.endpoint) { appText("Base URL 必须是有效的 HTTPS 地址。") }
            if (!apiKey.isNullOrBlank()) {
                apiKeyStore.setApiKey(credentialId, mediaPreferences.credential(apiKey.trim(), endpoint))
            } else if (apiKey != null || mediaPreferences.settings(kind).endpoint != endpoint) {
                apiKeyStore.removeApiKey(credentialId)
            }
            mediaPreferences.save(kind, settings, format)
        }
    }

    suspend fun hasBochaKey(): Boolean = withContext(Dispatchers.IO) {
        try {
            !apiKeyStore.getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID).isNullOrBlank()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _errorMessage.value = appText("无法读取博查 API Key。")
            false
        }
    }

    suspend fun saveBochaKey(value: String?): Boolean = withContext(Dispatchers.IO) {
        try {
            val id = WebResearchOptions.BOCHA_CREDENTIAL_ID
            if (value == null) apiKeyStore.removeApiKey(id) else apiKeyStore.setApiKey(id, value.trim())
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _errorMessage.value = appText("无法保存博查 API Key。")
            false
        }
    }

    // ─── 导出 ───

    /**
     * 构建导出 JSON（含明文 API Key），通过回调交给 UI 写入剪贴板。
     * 没有可导出的配置时回调 null。
     */
    fun exportConfig(onResult: (String?) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val allProviders = providerRepository.getAllProviders()
                val media = withContext(Dispatchers.IO) {
                    ApiConfigTransfer.MediaModelsPayload(
                        image = exportMediaModel(CreatedMedia.Kind.IMAGE, mediaPreferences.imageFormat()),
                        video = exportMediaModel(CreatedMedia.Kind.VIDEO, MediaModelSettings.ImageFormat.ARK)
                    )
                }
                val hasMedia = media.entries().isNotEmpty()
                val bocha = withContext(Dispatchers.IO) {
                    apiKeyStore.getApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID)?.trim()
                        ?.takeIf { it.isNotEmpty() }?.let { ApiConfigTransfer.BochaPayload(it) }
                }
                if (allProviders.isEmpty() && !hasMedia && bocha == null) return@runCatching null

                val allModels = modelRepository.getAllModelsFlow().first()
                    .groupBy { it.providerId }

                val payload = ApiConfigTransfer.Payload(
                    format = ApiConfigTransfer.FORMAT,
                    version = if (hasMedia || bocha != null) ApiConfigTransfer.SUPPORTED_VERSION else ApiConfigTransfer.CHAT_ONLY_VERSION,
                    providers = allProviders.map { provider ->
                        ApiConfigTransfer.ProviderPayload(
                            name = provider.name,
                            providerType = provider.providerType,
                            baseUrl = provider.baseUrl,
                            apiKey = apiKeyStore.getApiKey(provider.id).orEmpty(),
                            models = allModels[provider.id].orEmpty().map { model ->
                                ApiConfigTransfer.ModelPayload(
                                    modelIdentifier = model.modelIdentifier,
                                    displayName = model.displayName,
                                    capabilities = model.capabilities,
                                    isDefault = model.isDefault,
                                    contextWindowTokens = model.contextWindowTokens,
                                    temperature = model.temperature,
                                    maximumOutputTokens = model.maximumOutputTokens
                                )
                            }
                        )
                    },
                    mediaModels = media,
                    bocha = bocha
                )
                ApiConfigTransfer.serialize(payload)
            }.onSuccess(onResult)
                .onFailure { _errorMessage.value = appText("导出失败：${it.message}", "Export failed: ${it.message}") }
        }
    }

    private fun exportMediaModel(kind: CreatedMedia.Kind, format: MediaModelSettings.ImageFormat): ApiConfigTransfer.MediaModelPayload? {
        val settings = mediaPreferences.settings(kind)
        if (settings.model.isBlank()) return null
        val stored = apiKeyStore.getApiKey(mediaPreferences.credentialId(kind))
        return ApiConfigTransfer.MediaModelPayload(
            baseUrl = settings.baseUrl,
            modelIdentifier = settings.model,
            apiKey = mediaPreferences.key(stored, settings).orEmpty(),
            apiFormat = format
        )
    }

    // ─── 导入 ───

    /**
     * 解析剪贴板文本并生成导入预览；校验失败时通过 onError 返回可读原因。
     */
    fun previewImport(
        clipboardText: String?,
        onPreview: (ImportPreview) -> Unit,
        onError: (String) -> Unit
    ) {
        val payload = try {
            ApiConfigTransfer.validateAndParse(clipboardText.orEmpty())
        } catch (e: ApiConfigException) {
            onError(e.message ?: appText("配置校验失败。"))
            return
        }

        viewModelScope.launch {
            val existingNames = providerRepository.getAllProviders().map { it.name }.toSet()
            val overwrite = payload.providers.map { it.name }.filter { existingNames.contains(it) }
            val fresh = payload.providers.map { it.name }.filterNot { existingNames.contains(it) }
            onPreview(
                ImportPreview(
                    payload = payload,
                    newProviderNames = fresh,
                    overwriteProviderNames = overwrite,
                    modelCount = payload.providers.sumOf { it.models.size }
                )
            )
        }
    }

    /**
     * 应用导入（覆盖策略）：
     * - 服务商按「名称」匹配：同名 → 更新 Base URL/类型并替换 API Key（空 Key 表示清除）；
     *   未匹配 → 新建服务商并写入 Key。
     * - 模型按「modelIdentifier」匹配：同名 → 更新显示名/能力；未匹配 → 新增；
     *   现有但不在导入内容中的模型保持不动（安全合并，不删除）。
     * - 导入内容中标记 isDefault 的模型最后统一设为全局默认。
     */
    fun applyImport(preview: ImportPreview, onDone: (String) -> Unit) {
        viewModelScope.launch {
            runCatching {
                var defaultModelId: String? = null

                preview.payload.providers.forEach { providerPayload ->
                    val existing = providerRepository.getAllProviders()
                        .firstOrNull { it.name == providerPayload.name }

                    val provider = if (existing != null) {
                        existing.copy(
                            providerType = providerPayload.providerType,
                            baseUrl = providerPayload.baseUrl.trim()
                        ).also { providerRepository.updateProvider(it) }
                    } else {
                        ProviderProfileEntity(
                            name = providerPayload.name.trim(),
                            providerType = providerPayload.providerType,
                            baseUrl = providerPayload.baseUrl.trim()
                        ).also { providerRepository.insertProvider(it) }
                    }

                    val apiKey = providerPayload.apiKey.trim()
                    if (apiKey.isNotEmpty()) {
                        apiKeyStore.setApiKey(provider.id, apiKey)
                    } else {
                        apiKeyStore.removeApiKey(provider.id)
                    }

                    val existingModels = modelRepository
                        .getModelsByProviderFlow(provider.id).first()
                        .associateBy { it.modelIdentifier }

                    providerPayload.models.forEach { modelPayload ->
                        val matched = existingModels[modelPayload.modelIdentifier]
                        val model = if (matched != null) {
                            matched.copy(
                                displayName = modelPayload.displayName.ifBlank { modelPayload.modelIdentifier },
                                capabilities = modelPayload.capabilities,
                                contextWindowTokens = modelPayload.contextWindowTokens ?: matched.contextWindowTokens,
                                temperature = modelPayload.temperature ?: matched.temperature,
                                maximumOutputTokens = modelPayload.maximumOutputTokens ?: matched.maximumOutputTokens
                            ).also { modelRepository.updateModel(it) }
                        } else {
                            ModelProfileEntity(
                                providerId = provider.id,
                                displayName = modelPayload.displayName.ifBlank { modelPayload.modelIdentifier },
                                modelIdentifier = modelPayload.modelIdentifier,
                                capabilities = modelPayload.capabilities,
                                isDefault = false,
                                contextWindowTokens = modelPayload.contextWindowTokens,
                                temperature = modelPayload.temperature,
                                maximumOutputTokens = modelPayload.maximumOutputTokens
                            ).also { modelRepository.insertModel(it) }
                        }
                        if (modelPayload.isDefault) {
                            defaultModelId = model.id
                        }
                    }
                }

                defaultModelId?.let { modelRepository.setDefaultModel(it) }
                preview.payload.mediaModels.entries().forEach { (kind, model) ->
                    saveMediaSettings(kind, model.settings(), model.apiFormat, model.apiKey)
                }
                preview.payload.bocha?.let { bocha ->
                    withContext(Dispatchers.IO) {
                        apiKeyStore.setApiKey(WebResearchOptions.BOCHA_CREDENTIAL_ID, bocha.apiKey)
                    }
                }
            }.onSuccess {
                val parts = mutableListOf<String>()
                if (preview.payload.providers.isNotEmpty()) parts.add("${preview.payload.providers.size} 个服务商、${preview.modelCount} 个聊天模型")
                preview.payload.mediaModels.entries().forEach { (kind, _) -> parts.add(ApiConfigTransfer.mediaLabel(kind)) }
                if (preview.payload.bocha != null) parts.add(appText("博查 API Key"))
                onDone("已导入${parts.joinToString("、")}。")
            }.onFailure {
                _errorMessage.value = appText("导入失败：${it.message}", "Import failed: ${it.message}")
            }
        }
    }

    companion object {
        fun factory(application: PaperButterflyApplication): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    database = application.database,
                    providerRepository = application.providerRepository,
                    modelRepository = application.modelRepository,
                    apiKeyStore = application.apiKeyStore,
                    mediaPreferences = MediaPreferences(application)
                )
            }
        }
    }
}
