package com.xhyyxl.paperbutterfly.ui.settings

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import kotlinx.coroutines.CancellationException
import com.xhyyxl.paperbutterfly.ui.navigation.LocalTabBarPadding
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorSheet
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton
import com.xhyyxl.paperbutterfly.ui.theme.EditorButton
import com.xhyyxl.paperbutterfly.ui.theme.ServerRackIcon
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel
import kotlinx.coroutines.launch

@Composable
internal fun SettingsScreen(
    onAddProvider: () -> Unit,
    onEditProvider: (String) -> Unit,
    onOpenModels: () -> Unit,
    onOpenMedia: (CreatedMedia.Kind) -> Unit,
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
    val language by AppLocalization.selection.collectAsState()
    var chooseLanguage by remember { mutableStateOf(false) }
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
        title = appText("设置"),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        actions = {
            Box {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = 5.dp
                ) {
                    Row {
                        IconButton(onClick = { isOverflowMenuOpen = true }, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Outlined.MoreHoriz, appText("更多操作"))
                        }
                        IconButton(onClick = onAddProvider, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Default.Add, appText("添加服务商"))
                        }
                    }
                }
                DropdownMenu(
                    expanded = isOverflowMenuOpen,
                    onDismissRequest = { isOverflowMenuOpen = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(appText("导出配置到剪贴板")) },
                        onClick = {
                            isOverflowMenuOpen = false
                            viewModel.exportConfig { json ->
                                if (json == null) {
                                    showSnackbar(appText("没有可导出的配置。"))
                                } else {
                                    clipboard.setText(AnnotatedString(json))
                                    showSnackbar(appText("已导出配置到剪贴板（含明文 API Key，请注意保管）。"))
                                }
                            }
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(appText("从剪贴板导入配置")) },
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
        }
    ) {
        SettingsGroup(AppLocalization.text("语言")) {
            Box {
                SettingsLink(language.displayName) { chooseLanguage = true }
                DropdownMenu(expanded = chooseLanguage, onDismissRequest = { chooseLanguage = false }) {
                    for (option in AppLanguage.entries) {
                        DropdownMenuItem(
                            text = { Text(option.displayName) },
                            onClick = {
                                chooseLanguage = false
                                AppLocalization.select(option)
                            },
                        )
                    }
                }
            }
        }
        SettingsGroup(appText("服务商与模型")) {
            if (providers.isEmpty()) {
                SettingsEmptyState(
                    icon = ServerRackIcon,
                    title = appText("尚未配置模型"),
                    description = appText("添加服务商后先测试连接，再选择模型。")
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
        Column {
            SettingsGroup(appText("多步查证")) {
                SettingsInput(
                    bochaKey, { bochaKey = it },
                    if (hasBochaKey) appText("博查 API Key 已配置") else appText("博查 API Key（可选）"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation()
                )
                if (bochaKey.isNotBlank()) {
                    SettingsDivider()
                    SettingsAction(appText("保存博查 API Key"), enabled = true, onClick = {
                        scope.launch {
                            if (viewModel.saveBochaKey(bochaKey)) {
                                hasBochaKey = true
                                bochaKey = ""
                            }
                        }
                    }) {}
                }
                if (hasBochaKey) {
                    SettingsDivider()
                    SettingsAction(
                        appText("移除博查 API Key"), enabled = true, destructive = true, onClick = {
                            scope.launch {
                                if (viewModel.saveBochaKey(null)) {
                                    hasBochaKey = false
                                    bochaKey = ""
                                }
                            }
                        }
                    ) {}
                }
            }
            SettingsNote(appText("优先使用模型的原生联网搜索。配置博查后，其他支持工具调用的模型也可以按需搜索。"))
        }
        SettingsGroup(appText("图片")) {
            SettingsLink(appText("模型管理"), onClick = onOpenModels)
            SettingsDivider()
            SettingsNote(appText("为模型标记“支持图片”后，可在每个对话的右上角选择视觉辅助模型。"))
        }
        SettingsGroup(appText("创作模型")) {
            SettingsLink(appText("配置生图模型")) { onOpenMedia(CreatedMedia.Kind.IMAGE) }
            SettingsDivider()
            SettingsLink(appText("配置视频模型")) { onOpenMedia(CreatedMedia.Kind.VIDEO) }
        }
        Column {
            SettingsGroup(appText("实验功能")) {
                var enabled by remember { mutableStateOf(com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.enabled(application)) }
                SettingsToggle(appText("生成式界面"), enabled) { value ->
                    enabled = value
                    com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.preferences(application).edit()
                        .putBoolean("enabled", value).apply()
                }
            }
            SettingsNote(appText("在普通对话中用原生卡片展示对比、图表和可调参数。"))
        }
        SettingsGroup(appText("说明")) {
            SettingsNote(appText("可为同一个服务商保存多个模型；对话中可随时切换主模型，历史消息保留原模型标识。"))
        }
        SettingsGroup(appText("应用版本")) {
            SettingsNote(appText("纸蝴蝶 ${updates.versionName}", "PaperButterfly ${updates.versionName}"))
            TextButton(
                onClick = { updates.check(manual = true) },
                enabled = !update.checking && update.prompt == null
            ) { Text(if (update.checking) appText("正在检查…") else appText("检查更新")) }
        }
    }

    SettingsError(appText("操作失败"), errorMessage, viewModel::dismissError)
    providerToDelete?.let { provider ->
        DeleteSettingsItem(
            title = appText("删除服务商"),
            message = appText("同时删除 ${provider.name} 下的模型。", "This also deletes the models for ${provider.name}."),
            onDismiss = { providerToDelete = null },
            onDelete = { viewModel.deleteProvider(provider) }
        )
    }
    importPreview?.let { preview ->
        ImportConfigSheet(
            preview = preview,
            hasBochaKey = hasBochaKey,
            onDismiss = { importPreview = null },
            onImport = {
                importPreview = null
                viewModel.applyImport(preview, onDone = { notice ->
                    if (preview.payload.bocha != null) {
                        hasBochaKey = true
                        bochaKey = ""
                    }
                    showSnackbar(notice)
                })
            }
        )
    }
}

@Composable
private fun ImportConfigSheet(
    preview: ImportPreview,
    hasBochaKey: Boolean,
    onDismiss: () -> Unit,
    onImport: () -> Unit
) {
    AppEditorSheet(onDismiss = onDismiss) {
        EditorForm(
            title = appText("导入 API 配置"), onCancel = onDismiss, onSave = onImport,
            canSave = true, confirmLabel = appText("确认导入")
        ) {
            if (preview.payload.providers.isNotEmpty()) {
                SettingsGroup(appText("服务商与模型")) {
                    preview.payload.providers.forEachIndexed { index, provider ->
                        if (index > 0) SettingsDivider()
                        val name = provider.name.trim()
                        val action = if (name in preview.overwriteProviderNames) appText("更新") else appText("新增")
                        ImportSummaryRow(
                            "$action $name", provider.baseUrl,
                            provider.models.joinToString("、") { it.modelIdentifier }
                        )
                    }
                }
            }
            val media = preview.payload.mediaModels.entries()
            if (media.isNotEmpty()) {
                SettingsGroup(appText("创作模型")) {
                    media.forEachIndexed { index, (kind, model) ->
                        if (index > 0) SettingsDivider()
                        ImportSummaryRow("${ApiConfigTransfer.mediaLabel(kind)} · ${model.modelIdentifier}", model.baseUrl)
                    }
                }
            }
            if (preview.payload.bocha != null) {
                SettingsGroup(appText("联网搜索")) {
                    ImportSummaryRow(if (hasBochaKey) appText("更新博查 API Key") else appText("导入博查 API Key"))
                }
            }
            SettingsGroup { SettingsNote(appText("配置中的 API Key 会写入本机加密存储。")) }
        }
    }
}

@Composable
private fun ImportSummaryRow(title: String, endpoint: String = "", modelNames: String = "") {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        for (detail in listOf(endpoint, modelNames).filter { it.isNotEmpty() }) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun MediaModelScreen(kind: CreatedMedia.Kind, onBack: () -> Unit) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: SettingsViewModel = viewModel(factory = SettingsViewModel.factory(application))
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
            error = failure.message ?: appText("无法读取创作 API Key。")
        }
    }

    fun save(remove: Boolean = false) {
        saving = true
        scope.launch {
            try {
                viewModel.saveMediaSettings(kind, MediaModelSettings(baseUrl.trim(), model.trim()), format,
                    apiKey.takeIf { it.isNotBlank() }, remove)
                apiKey = ""
                if (remove) hasKey = false else onBack()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: appText("保存创作模型失败。")
            } finally {
                saving = false
            }
        }
    }

    BackHandler(enabled = saving) {}
    SettingsPage(
        title = if (isImage) appText("生图模型") else appText("视频模型"),
        onBack = { if (!saving) onBack() },
        actions = { EditorButton(appText("保存"), enabled = !saving, onClick = { save() }) }
    ) {
        SettingsGroup(appText("接口")) {
            if (isImage) {
                SettingsPicker(
                    appText("接口格式"), listOf(
                        MediaModelSettings.ImageFormat.ARK.name to appText("火山方舟（支持参考图）"),
                        MediaModelSettings.ImageFormat.OPENAI_COMPATIBLE.name to appText("OpenAI 兼容（文生图）")
                    ), format.name, enabled = !saving,
                    onSelect = { format = MediaModelSettings.ImageFormat.valueOf(it) }
                )
            } else {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 51.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(appText("接口格式"), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(appText("火山方舟兼容"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            SettingsDivider()
            SettingsInput(
                baseUrl, { baseUrl = it }, "Base URL", enabled = !saving,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            SettingsDivider()
            SettingsInput(
                model, { model = it }, example, enabled = !saving,
                modifier = Modifier.semantics { contentDescription = appText("模型 ID") }
            )
            SettingsDivider()
            SettingsInput(
                apiKey, { apiKey = it }, if (hasKey) appText("API Key 已配置") else "API Key", enabled = !saving,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation()
            )
            if (model.isEmpty() && (!isImage || format == MediaModelSettings.ImageFormat.ARK)) {
                SettingsDivider()
                SettingsAction(appText("填入示例模型 ID"), enabled = !saving, onClick = { model = example }) {}
            }
            if (hasKey) {
                SettingsDivider()
                SettingsAction(appText("移除 API Key"), enabled = !saving, destructive = true, onClick = { save(remove = true) }) {}
            }
            error?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun SettingsLink(label: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        SettingsChevron()
    }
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
                        contentDescription = if (model.hasVisionCapability()) appText("支持图片") else "纯文本",
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        model.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (model.isDefault) {
                        Text(appText("默认"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        AppToolbarButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, appText("返回设置"), onClick = onBack)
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
                .padding(bottom = LocalTabBarPadding.current)
                .verticalScroll(scrollState)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp)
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
                .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onDelete, onLongClickLabel = appText("删除"))
                .semantics { customActions = listOf(CustomAccessibilityAction(appText("删除")) { onDelete(); true }) }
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
            }) { Text(appText("删除"), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(appText("取消")) } }
    )
}
