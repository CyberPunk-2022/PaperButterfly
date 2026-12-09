package com.xhyyxl.paperbutterfly.ui.settings

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton

@Composable
fun ModelManagementScreen(
    onBack: () -> Unit,
    onAddModel: (String) -> Unit,
    onEditModel: (String, String) -> Unit
) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(application))
    val models by viewModel.models.collectAsState()
    val providers by viewModel.providers.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val providersById = remember(providers) { providers.associateBy { it.id } }
    val firstProvider = remember(providers) { providers.minByOrNull { it.name } }
    var modelToDelete by remember { mutableStateOf<ModelProfileEntity?>(null) }

    SettingsPage(
        title = appText("模型管理"),
        onBack = onBack,
        actions = {
            AppToolbarButton(Icons.Default.Add, appText("添加模型"), enabled = firstProvider != null) {
                firstProvider?.let { onAddModel(it.id) }
            }
        }
    ) {
        SettingsGroup {
            if (models.isEmpty()) {
                SettingsEmptyState(
                    icon = Icons.Outlined.Memory,
                    title = appText("还没有模型"),
                    description = appText("先添加一个服务商，再为它添加模型。")
                )
            } else {
                models.forEachIndexed { index, model ->
                    key(model.id) {
                        if (index != 0) SettingsDivider()
                        DeletableSettingsRow(
                            onClick = { onEditModel(model.providerId, model.id) },
                            onDelete = { modelToDelete = model }
                        ) {
                            ModelSummary(model, providersById[model.providerId]?.name ?: appText("未知服务商"))
                        }
                    }
                }
            }
        }
    }
    SettingsError(appText("操作失败"), errorMessage, viewModel::dismissError)
    modelToDelete?.let { model ->
        DeleteSettingsItem(
            title = appText("删除模型"),
            message = model.displayName,
            onDismiss = { modelToDelete = null },
            onDelete = { viewModel.deleteModel(model) }
        )
    }
}

@Composable
private fun ModelSummary(model: ModelProfileEntity, providerName: String) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(model.displayName, style = MaterialTheme.typography.titleMedium)
        Text("$providerName · ${model.modelIdentifier}", style = MaterialTheme.typography.labelMedium, color = secondary)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(
                if (model.hasVisionCapability()) Icons.Outlined.Visibility else Icons.Outlined.ChatBubbleOutline,
                contentDescription = null,
                tint = secondary,
                modifier = Modifier.size(12.dp)
            )
            Text(
                if (model.hasVisionCapability()) appText("支持图片") else "纯文本",
                style = MaterialTheme.typography.labelSmall,
                color = secondary
            )
            if (model.isDefault) {
                Text(appText("默认"), style = MaterialTheme.typography.labelSmall, color = secondary)
            }
        }
    }
}
