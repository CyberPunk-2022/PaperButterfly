package com.xhyyxl.paperbutterfly.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.SettingsInputAntenna
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.domain.ChatAPIFormat
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton
import java.text.NumberFormat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProviderEditScreen(providerId: String?, onBack: () -> Unit) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: ProviderEditViewModel = viewModel(
        key = "provider_edit_${providerId ?: "new"}",
        factory = ProviderEditViewModel.factory(application, providerId)
    )
    val state by viewModel.uiState.collectAsState()
    var pickingModels by rememberSaveable { mutableStateOf(false) }
    var pickingPreset by rememberSaveable { mutableStateOf(false) }

    BackHandler(enabled = state.isSaving || pickingModels || pickingPreset) {
        if (!state.isSaving) {
            pickingModels = false
            pickingPreset = false
        }
    }
    if (pickingPreset) {
        ProviderPresetPage(
            selected = state.preset,
            onBack = { pickingPreset = false },
            onSelect = { preset ->
                viewModel.selectPreset(preset)
                pickingPreset = false
            }
        )
        return
    }
    if (pickingModels && state.remoteModels.isNotEmpty()) {
        RemoteModelPicker(
            models = state.remoteModels,
            savedIds = state.savedModels.mapTo(mutableSetOf()) { it.modelIdentifier },
            selectedIds = state.remoteSelectionIds,
            onToggle = viewModel::toggleModel,
            onClose = { pickingModels = false }
        )
        return
    }
    EditorForm(
        title = if (providerId == null) "添加服务商" else "编辑服务商",
        onCancel = onBack,
        onSave = { viewModel.save(onBack) },
        canSave = state.canSave,
        canCancel = !state.isSaving
    ) {
        if (state.isLoading) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(24.dp))
            }
        } else {
            SettingsGroup("服务商") {
                ProviderPresetLink(state.preset, enabled = !state.isSaving) { pickingPreset = true }
                SettingsDivider()
                SettingsInput(
                    state.baseUrl, viewModel::onBaseUrlChange, "https://api.example.com/v1",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    enabled = !state.isSaving
                )
                if (state.preset == ProviderPreset.CUSTOM || state.apiFormat == ChatAPIFormat.ANTHROPIC) {
                    SettingsDivider()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("API 格式")
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            ChatAPIFormat.entries.forEachIndexed { index, format ->
                                SegmentedButton(
                                    selected = state.apiFormat == format,
                                    onClick = { viewModel.onFormatChange(format) },
                                    enabled = !state.isSaving,
                                    shape = SegmentedButtonDefaults.itemShape(index, ChatAPIFormat.entries.size)
                                ) { Text(format.label) }
                            }
                        }
                    }
                }
                SettingsDivider()
                SettingsInput(state.name, viewModel::onNameChange, "服务商名称", enabled = !state.isSaving)
                SettingsDivider()
                SettingsInput(
                    state.apiKey, viewModel::onApiKeyChange,
                    if (state.usesSavedKey) "留空则保留原 API Key" else "API Key（可选）",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !state.isSaving
                )
                if (state.originalBaseUrl != null && !state.usesSavedKey && parseProviderUrl(state.baseUrl) != null) {
                    SettingsNote("服务地址已更换。请输入新地址的 API Key（如需）。")
                }
            }
            SettingsGroup("模型配置") {
                SettingsAction(
                    label = if (state.isTesting) "正在获取模型…" else "测试连接并获取模型",
                    enabled = state.canConnect && !state.isTesting && !state.isSaving,
                    onClick = viewModel::testConnectionAndFetchModels
                ) {
                    if (state.isTesting) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Outlined.SettingsInputAntenna, null, Modifier.size(18.dp))
                }
                if (state.remoteModels.isNotEmpty()) {
                    SettingsDivider()
                    SettingsAction(
                        label = "勾选模型（已选 ${state.remoteSelectionCount}）",
                        enabled = !state.isSaving,
                        onClick = { pickingModels = true }
                    ) {
                        Icon(Icons.Outlined.Checklist, null, Modifier.size(18.dp))
                    }
                }
                state.infoMessage?.let { SettingsNote(it) }
                for (model in state.savedModels) {
                    SettingsDivider()
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        ModelChoiceText(model.displayName, model.modelIdentifier, model.contextWindowTokens)
                    }
                }
                for (draft in state.drafts) {
                    key(draft.model.id) {
                        SettingsDivider()
                        DraftModelRow(draft, viewModel, enabled = !state.isSaving)
                    }
                }
                SettingsDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        SettingsInput(state.manualModelId, viewModel::onManualModelIdChange, "手动输入模型 ID", enabled = !state.isSaving)
                    }
                    TextButton(
                        onClick = viewModel::addManualModel,
                        enabled = state.canAddManualModel && !state.isSaving,
                        modifier = Modifier.padding(end = 8.dp)
                    ) { Text("添加") }
                }
            }
        }
    }
    SettingsError("配置失败", state.errorMessage, viewModel::dismissError)
}

@Composable
private fun ProviderPresetLink(selected: ProviderPreset, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ProviderLogo(selected)
        Text("Base URL", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(selected.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp))
    }
}

@Composable
private fun ProviderPresetPage(
    selected: ProviderPreset,
    onBack: () -> Unit,
    onSelect: (ProviderPreset) -> Unit
) {
    ProviderEditorPage("Base URL", onBack) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            SettingsGroup {
                ProviderPreset.entries.forEachIndexed { index, preset ->
                    if (index > 0) SettingsDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp)
                            .clickable(role = Role.Button) { onSelect(preset) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ProviderLogo(preset)
                        Text(preset.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        if (selected == preset) Icon(Icons.Default.Check, "当前选项", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderEditorPage(
    title: String,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            AppToolbarButton(
                Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回", onClick = onBack,
                modifier = Modifier.align(Alignment.CenterStart)
            )
        }
        content()
    }
}

@Composable
private fun DraftModelRow(draft: ProviderModelDraft, viewModel: ProviderEditViewModel, enabled: Boolean) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val id = draft.model.id
    SettingsAction(draft.model.displayName, enabled, { expanded = !expanded }) {
        Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
    }
    if (expanded) {
        SettingsNote("上下文窗口（tokens）")
        SettingsInput(
            draft.window,
            { viewModel.changeWindow(id, it) },
            "自动",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            enabled = enabled
        )
        if (!draft.hasValidWindow) SettingsNote("上下文窗口请输入正整数。")
        SettingsToggle("支持图片理解", draft.supportsVision) { if (enabled) viewModel.changeVision(id, it) }
        TextButton(onClick = { viewModel.removeDraft(id) }, enabled = enabled) { Text("移除") }
    }
}

@Composable
private fun RemoteModelPicker(
    models: List<RemoteModelEntry>,
    savedIds: Set<String>,
    selectedIds: Set<String>,
    onToggle: (RemoteModelEntry) -> Unit,
    onClose: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = models.filter { it.id.contains(query, true) || it.displayName.contains(query, true) }
    ProviderEditorPage("勾选模型", onClose) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            SettingsGroup { SettingsInput(query, { query = it }, "搜索模型") }
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 12.dp)) {
            items(filtered, key = { it.id }) { model ->
                val saved = model.id in savedIds
                val checked = saved || model.id in selectedIds
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp)
                                .toggleable(checked, enabled = !saved, role = Role.Checkbox) { onToggle(model) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.weight(1f)) {
                                ModelChoiceText(model.displayName, model.id, model.contextWindowTokens)
                            }
                            if (saved) Text("已添加", style = MaterialTheme.typography.bodySmall)
                            Checkbox(checked, onCheckedChange = null, enabled = !saved)
                        }
                        SettingsDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelChoiceText(name: String, id: String, window: Int?) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(name, style = MaterialTheme.typography.bodyLarge)
        if (id != name) Text(id, style = MaterialTheme.typography.bodySmall)
        if (window != null) {
            Text("上下文 ${NumberFormat.getIntegerInstance().format(window)} tokens", style = MaterialTheme.typography.bodySmall)
        }
    }
}
