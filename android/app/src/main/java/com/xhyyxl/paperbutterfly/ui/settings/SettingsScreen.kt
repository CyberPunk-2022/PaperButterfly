package com.xhyyxl.paperbutterfly.ui.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import kotlinx.coroutines.CancellationException
import com.xhyyxl.paperbutterfly.ui.navigation.LocalTabBarPadding
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton
import com.xhyyxl.paperbutterfly.ui.theme.ServerRackIcon
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel
import kotlinx.coroutines.launch

@Composable
internal fun SettingsScreen(
    onAddProvider: () -> Unit,
    onEditProvider: (String) -> Unit,
    onOpenModels: () -> Unit,
    updates: UpdateViewModel
) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(application))
    val providers by viewModel.providers.collectAsState()
    val models by viewModel.models.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val update by updates.state.collectAsState()
    val modelsByProvider = remember(models) { models.groupBy { it.providerId } }
    val snackbarHostState = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var providerToDelete by remember { mutableStateOf<ProviderProfileEntity?>(null) }
    var isOverflowMenuOpen by rememberSaveable { mutableStateOf(false) }
    var importPreview by remember { mutableStateOf<ImportPreview?>(null) }
    var bochaKey by remember { mutableStateOf("") }
    var hasBochaKey by remember { mutableStateOf(false) }
    var mediaEditor by remember { mutableStateOf<CreatedMedia.Kind?>(null) }
    LaunchedEffect(viewModel) { hasBochaKey = viewModel.hasBochaKey() }
    LaunchedEffect(update.feedback) {
        val message = update.feedback ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        updates.clearFeedback()
    }

    fun showSnackbar(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    SettingsPage(
        title = "设置",
        snackbarHost = { SnackbarHost(snackbarHostState) },
        actions = {
            Box {
                AppToolbarButton(Icons.Outlined.MoreHoriz, "更多操作", onClick = { isOverflowMenuOpen = true })
                DropdownMenu(
                    expanded = isOverflowMenuOpen,
                    onDismissRequest = { isOverflowMenuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("导出配置到剪贴板") },
                        onClick = {
                            isOverflowMenuOpen = false
                            viewModel.exportConfig { json ->
                                if (json == null) {
                                    showSnackbar("没有可导出的配置。")
                                } else {
                                    clipboard.setText(AnnotatedString(json))
                                    showSnackbar("已导出配置到剪贴板（含明文 API Key，请注意保管）。")
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("从剪贴板导入配置") },
                        onClick = {
                            isOverflowMenuOpen = false
                            viewModel.previewImport(
                                clipboardText = clipboard.getText()?.text,
                                onPreview = { importPreview = it },
                                onError = ::showSnackbar
                            )
                        }
                    )
                }
            }
            AppToolbarButton(Icons.Default.Add, "添加服务商", onClick = onAddProvider)
        }
    ) {
        SettingsGroup("服务商与模型") {
            if (providers.isEmpty()) {
                SettingsEmptyState(
                    icon = ServerRackIcon,
                    title = "尚未配置模型",
                    description = "添加服务商后先测试连接，再选择模型。"
                )
            } else {
                providers.forEachIndexed { index, provider ->
                    key(provider.id) {
                        if (index != 0) SettingsDivider()
                        DeletableSettingsRow(
                            onClick = { onEditProvider(provider.id) },
                            onDelete = { providerToDelete = provider }
                        ) {
                            ProviderSummary(provider, modelsByProvider[provider.id].orEmpty())
                        }
                    }
                }
            }
        }
        SettingsGroup("实验功能") {
            var enabled by remember { mutableStateOf(com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.enabled(application)) }
            Row(Modifier.fillMaxWidth().padding(horizontal=16.dp, vertical=8.dp), verticalAlignment=Alignment.CenterVertically) {
                Text("生成式界面", Modifier.weight(1f))
                androidx.compose.material3.Switch(checked=enabled, onCheckedChange={ value ->
                    enabled=value
                    com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.preferences(application).edit().putBoolean("enabled",value).apply()
                })
            }
        }
        SettingsGroup("多步查证") {
            OutlinedTextField(
                value = bochaKey,
                onValueChange = { bochaKey = it },
                label = { Text(if (hasBochaKey) "博查 API Key 已配置" else "博查 API Key（可选）") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation()
            )
            Row(modifier = Modifier.padding(horizontal = 8.dp)) {
                if (bochaKey.isNotBlank()) {
                    TextButton(onClick = {
                        scope.launch {
                            if (viewModel.saveBochaKey(bochaKey)) {
                                hasBochaKey = true
                                bochaKey = ""
                            }
                        }
                    }) { Text("保存博查 API Key") }
                }
                if (hasBochaKey) {
                    TextButton(onClick = {
                        scope.launch {
                            if (viewModel.saveBochaKey(null)) {
                                hasBochaKey = false
                                bochaKey = ""
                            }
                        }
                    }) { Text("移除博查 API Key") }
                }
            }
            SettingsNote("优先使用模型的原生联网搜索。配置博查后，其他支持工具调用的模型也可以按需搜索。")
        }
        SettingsGroup("创作模型") {
            TextButton(onClick = { mediaEditor = CreatedMedia.Kind.IMAGE }) { Text("配置生图模型") }
            SettingsDivider()
            TextButton(onClick = { mediaEditor = CreatedMedia.Kind.VIDEO }) { Text("配置视频模型") }
        }
        SettingsGroup("图片") {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .clickable(role = Role.Button, onClick = onOpenModels)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Text("模型管理", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                SettingsChevron()
            }
            SettingsDivider()
            SettingsNote("为模型标记“支持图片”后，可在每个对话的右上角选择视觉辅助模型。")
        }
        SettingsGroup("说明") {
            SettingsNote("可为同一个服务商保存多个模型；对话中可随时切换主模型，历史消息保留原模型标识。")
        }
        SettingsGroup("应用版本") {
            SettingsNote("纸蝴蝶 ${updates.versionName}")
            TextButton(
                onClick = { updates.check(manual = true) },
                enabled = !update.checking && update.prompt == null
            ) { Text(if (update.checking) "正在检查…" else "检查更新") }
        }
    }

    SettingsError("操作失败", errorMessage, viewModel::dismissError)
    providerToDelete?.let { provider ->
        DeleteSettingsItem(
            title = "删除服务商",
            message = "同时删除 ${provider.name} 下的模型。",
            onDismiss = { providerToDelete = null },
            onDelete = { viewModel.deleteProvider(provider) }
        )
    }
    importPreview?.let { preview ->
        AlertDialog(
            onDismissRequest = { importPreview = null },
            title = { Text("导入 API 配置") },
            text = {
                Text(buildString {
                    if (preview.newProviderNames.isNotEmpty()) {
                        appendLine("新增 ${preview.newProviderNames.size} 个服务商：${preview.newProviderNames.joinToString("、")}")
                    }
                    if (preview.overwriteProviderNames.isNotEmpty()) {
                        appendLine("覆盖 ${preview.overwriteProviderNames.size} 个同名服务商：${preview.overwriteProviderNames.joinToString("、")}")
                    }
                    if (preview.payload.providers.isNotEmpty()) appendLine("共 ${preview.modelCount} 个聊天模型")
                    preview.payload.mediaModels.entries().forEach { (kind, model) ->
                        appendLine("${ApiConfigTransfer.mediaLabel(kind)} · ${model.modelIdentifier}")
                    }
                    if (preview.payload.mediaModels.entries().isNotEmpty()) appendLine("仅更新配置中列出的创作模型。")
                    if (preview.payload.bocha != null) appendLine(if (hasBochaKey) "更新博查 API Key" else "导入博查 API Key")
                    append("\n配置中的 API Key 会写入本机加密存储。")
                })
            },
            confirmButton = {
                TextButton(onClick = {
                    importPreview = null
                    viewModel.applyImport(preview, onDone = { notice ->
                        if (preview.payload.bocha != null) {
                            hasBochaKey = true
                            bochaKey = ""
                        }
                        showSnackbar(notice)
                    })
                }) { Text("确认导入") }
            },
            dismissButton = { TextButton(onClick = { importPreview = null }) { Text("取消") } }
        )
    }
    mediaEditor?.let { kind ->
        key(kind) { MediaModelDialog(viewModel, kind, onDismiss = { mediaEditor = null }) }
    }
}

@Composable
private fun MediaModelDialog(viewModel: SettingsViewModel, kind: CreatedMedia.Kind, onDismiss: () -> Unit) {
    val saved = remember(kind) { viewModel.mediaSettings(kind) }
    var baseUrl by remember { mutableStateOf(saved.baseUrl) }
    var model by remember { mutableStateOf(saved.model) }
    var apiKey by remember { mutableStateOf("") }
    var hasKey by remember { mutableStateOf(false) }
    var format by remember { mutableStateOf(viewModel.imageFormat()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val isImage = kind == CreatedMedia.Kind.IMAGE
    val example = if (isImage) MediaModelSettings.DEFAULT_IMAGE_MODEL else MediaModelSettings.DEFAULT_VIDEO_MODEL
    LaunchedEffect(kind) {
        try {
            hasKey = viewModel.hasMediaKey(kind)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            error = failure.message ?: "无法读取创作 API Key。"
        }
    }

    fun save(remove: Boolean = false) {
        saving = true
        scope.launch {
            try {
                viewModel.saveMediaSettings(kind, MediaModelSettings(baseUrl.trim(), model.trim()), format,
                    apiKey.takeIf { it.isNotBlank() }, remove)
                apiKey = ""
                if (remove) hasKey = false else onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: "保存创作模型失败。"
            } finally {
                saving = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(if (isImage) "生图模型" else "视频模型") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isImage) {
                    TextButton(onClick = {
                        format = if (format == MediaModelSettings.ImageFormat.ARK) MediaModelSettings.ImageFormat.OPENAI_COMPATIBLE
                        else MediaModelSettings.ImageFormat.ARK
                    }) {
                        Text(if (format == MediaModelSettings.ImageFormat.ARK) "接口格式 · 火山方舟" else "接口格式 · OpenAI 兼容（文生图）")
                    }
                } else Text("接口格式 · 火山方舟兼容")
                OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL") }, singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("模型 ID") }, singleLine = true)
                OutlinedTextField(apiKey, { apiKey = it }, label = { Text(if (hasKey) "API Key 已配置" else "API Key") },
                    singleLine = true, visualTransformation = PasswordVisualTransformation())
                if (model.isEmpty() && (!isImage || format == MediaModelSettings.ImageFormat.ARK)) {
                    TextButton(onClick = { model = example }) { Text("填入示例模型 ID") }
                }
                if (hasKey) TextButton(enabled = !saving, onClick = { save(remove = true) }) { Text("移除 API Key") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = !saving, onClick = { save() }) { Text("保存") } },
        dismissButton = { TextButton(enabled = !saving, onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun ProviderSummary(provider: ProviderProfileEntity, models: List<ModelProfileEntity>) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProviderLogo(ProviderPreset.matching(provider.baseUrl))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(provider.name, style = MaterialTheme.typography.titleMedium)
            Text(
                provider.baseUrl,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            models.forEach { model ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        if (model.hasVisionCapability()) Icons.Outlined.Visibility else Icons.Outlined.ChatBubbleOutline,
                        contentDescription = if (model.hasVisionCapability()) "支持图片" else "纯文本",
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        model.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (model.isDefault) {
                        Text("默认", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        SettingsChevron()
    }
}

@Composable
internal fun SettingsPage(
    title: String,
    onBack: (() -> Unit)? = null,
    snackbarHost: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val scrollState = rememberScrollState()
    val titleThreshold = with(LocalDensity.current) { 42.dp.roundToPx() }
    val showCompactTitle by remember(scrollState, titleThreshold) {
        derivedStateOf { scrollState.value > titleThreshold }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                    .heightIn(min = 44.dp)
            ) {
                if (showCompactTitle) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                ) {
                    if (onBack != null) {
                        AppToolbarButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "返回设置", onClick = onBack)
                    }
                    Box(Modifier.weight(1f))
                    actions()
                }
            }
        },
        snackbarHost = snackbarHost
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp + LocalTabBarPadding.current)
        ) {
            Text(title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(24.dp), content = content)
        }
    }
}

@Composable
internal fun SettingsChevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.size(18.dp)
    )
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun DeletableSettingsRow(
    onClick: () -> Unit,
    onDelete: () -> Unit,
    content: @Composable () -> Unit
) {
    val delete by rememberUpdatedState(onDelete)
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { value ->
        if (value == SwipeToDismissBoxValue.EndToStart) {
            delete()
            false
        } else {
            true
        }
    })
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            if (state.dismissDirection != SwipeToDismissBoxValue.Settled) {
                Box(
                    contentAlignment = Alignment.CenterEnd,
                    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 20.dp)
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onError)
                }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onDelete, onLongClickLabel = "删除")
                .semantics { customActions = listOf(CustomAccessibilityAction("删除") { onDelete(); true }) }
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            content()
        }
    }
}

@Composable
internal fun DeleteSettingsItem(title: String, message: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onDelete()
            }) { Text("删除", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}
