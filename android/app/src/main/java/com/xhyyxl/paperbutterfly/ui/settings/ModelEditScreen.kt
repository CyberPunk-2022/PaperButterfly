package com.xhyyxl.paperbutterfly.ui.settings

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.domain.FALLBACK_CONTEXT_WINDOW_TOKENS
import com.xhyyxl.paperbutterfly.domain.knownContextWindowTokens
import java.text.NumberFormat

@Composable
fun ModelEditScreen(providerId: String, modelId: String?, onBack: () -> Unit) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: ModelEditViewModel = viewModel(
        key = "model_edit_${modelId ?: "new_$providerId"}",
        factory = ModelEditViewModel.factory(application, providerId, modelId)
    )
    val state by viewModel.uiState.collectAsState()
    val providers by viewModel.providers.collectAsState()
    val hasProvider = providers.any { it.id == state.providerId }

    EditorForm(
        title = if (modelId == null) appText("添加模型") else appText("编辑模型"),
        onCancel = onBack,
        onSave = { viewModel.save(onBack) },
        canSave = state.canSave && hasProvider
    ) {
        if (state.isLoading) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp))
            }
        } else {
            SettingsGroup(appText("服务商")) {
                SettingsPicker(
                    appText("服务商"),
                    providers.map { it.id to it.name },
                    state.providerId,
                    viewModel::onProviderChange,
                    enabled = !state.isLoadingModels && !state.isSaving
                )
                SettingsDivider()
                SettingsAction(
                    label = if (state.isLoadingModels) appText("正在获取模型…") else appText("获取该服务商的模型列表"),
                    enabled = hasProvider && !state.isLoadingModels && !state.isSaving,
                    onClick = viewModel::loadRemoteModels
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
            SettingsGroup(appText("模型")) {
                SettingsInput(state.modelIdentifier, viewModel::onIdentifierChange, appText("模型 ID，例如 gpt-4o-mini"))
                if (state.remoteModels.isNotEmpty()) {
                    SettingsDivider()
                    SettingsPicker(
                        appText("远端模型"),
                        state.remoteModels.map { it.id to it.displayName },
                        state.modelIdentifier,
                        viewModel::onRemoteModelSelected
                    )
                }
                SettingsDivider()
                SettingsInput(state.displayName, viewModel::onDisplayNameChange, appText("显示名称"))
                SettingsDivider()
                SettingsToggle(appText("支持图片理解"), state.supportsVision, viewModel::onVisionChange)
                SettingsDivider()
                SettingsNote(VisionExplanation)
                SettingsDivider()
                SettingsToggle(appText("设为默认模型"), state.isDefault, viewModel::onDefaultChange)
            }
            SettingsGroup(appText("上下文窗口")) {
                SettingsInput(
                    state.contextWindow, viewModel::onContextWindowChange, appText("tokens（可留空）"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !state.isSaving
                )
                val fallback = providers.firstOrNull { it.id == state.providerId }
                    ?.knownContextWindowTokens(state.modelIdentifier.trim()) ?: FALLBACK_CONTEXT_WINDOW_TOKENS
                val help = if (state.contextWindow.isNotBlank() && state.contextWindowTokens == null) appText("请输入正整数。")
                    else appText("留空时使用 ${NumberFormat.getIntegerInstance().format(fallback)} tokens。获取模型列表后，可填入服务商公布的窗口。", "Leave blank to use ${NumberFormat.getIntegerInstance().format(fallback)} tokens. Fetch the model list to use the provider’s advertised context window.")
                SettingsNote(help)
            }
        }
    }
    SettingsError(appText("模型配置失败"), state.errorMessage, viewModel::dismissError)
}
