package com.xhyyxl.paperbutterfly.ui.characters

import com.xhyyxl.paperbutterfly.localization.appText
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationSearchResult
import com.xhyyxl.paperbutterfly.ui.chat.ChatEmptyState
import com.xhyyxl.paperbutterfly.ui.chat.ConversationSearchFeedback
import com.xhyyxl.paperbutterfly.ui.chat.ConversationSearchRowText
import com.xhyyxl.paperbutterfly.ui.chat.conversationSearchHeader
import com.xhyyxl.paperbutterfly.ui.chat.rememberConversationSearch
import com.xhyyxl.paperbutterfly.ui.navigation.LocalTabBarPadding
import com.xhyyxl.paperbutterfly.ui.settings.EditorForm
import com.xhyyxl.paperbutterfly.ui.settings.SettingsAction
import com.xhyyxl.paperbutterfly.ui.settings.SettingsDivider
import com.xhyyxl.paperbutterfly.ui.settings.SettingsGroup
import com.xhyyxl.paperbutterfly.ui.settings.SettingsInput
import com.xhyyxl.paperbutterfly.ui.settings.SettingsNote
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorSheet
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CharacterChatsScreen(
    onOpenConversation: (String, String?) -> Unit,
    onOpenMatches: (ConversationSearchResult, String) -> Unit
) {
    val app = LocalContext.current.applicationContext as PaperButterflyApplication
    val repository = app.conversationRepository
    val characters by remember(repository) { repository.getCharactersFlow() }.collectAsState(emptyList())
    val models by remember(app) { app.modelRepository.getAllModelsFlow() }.collectAsState(emptyList())
    val providers by remember(app) { app.providerRepository.getAllProvidersFlow() }.collectAsState(emptyList())
    val availableModels = models.filter { model -> providers.any { it.id == model.providerId } }
    val scope = rememberCoroutineScope()
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var editingCharacter by remember { mutableStateOf<CharacterProfileEntity?>(null) }
    var opening by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val colors = MaterialTheme.colorScheme
    val search = rememberConversationSearch(repository, characters = true)
    val focus = LocalFocusManager.current
    val searchResults = search.results.orEmpty().associateBy { it.targetId }
    val rows = if (search.query.isEmpty()) characters else {
        val byId = characters.associateBy { it.id }
        search.results.orEmpty().mapNotNull { byId[it.targetId] }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(search.query) { if (search.query.isNotEmpty()) listState.scrollToItem(0) }
    var menuCharacterId by remember { mutableStateOf<String?>(null) }

    fun open(character: CharacterProfileEntity, result: ConversationSearchResult?) {
        focus.clearFocus()
        if (result != null && result.matchCount > 1) {
            onOpenMatches(result, search.query)
            return
        }
        opening = true
        scope.launch(Dispatchers.Main.immediate) {
            try {
                val model = checkNotNull(availableModels.firstOrNull { it.isDefault } ?: availableModels.firstOrNull()) {
                    appText("请在设置中配置可用的聊天模型。")
                }
                val ids = availableModels.map { it.id }.toSet()
                if (character.modelProfileId != null && character.modelProfileId !in ids) {
                    editingCharacter = character
                } else {
                    val match = result?.conversationId?.let { repository.getConversationById(it) }
                        ?.takeIf { it.characterId == character.id && it.modelProfileId in ids }
                    val destination = match?.id ?: repository.openCharacterConversation(character.id, model.id, ids)
                    onOpenConversation(destination, result?.messageId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: appText("无法打开角色对话。")
            } finally {
                opening = false
            }
        }
    }

    Surface(color = colors.surface) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(bottom = LocalTabBarPadding.current)
        ) {
            Box(Modifier.fillMaxWidth().heightIn(min = 44.dp), contentAlignment = Alignment.Center) {
                if (rows.isNotEmpty() && listState.firstVisibleItemIndex > 0) {
                    Text(appText("角色"), style = MaterialTheme.typography.titleMedium)
                }
                AppToolbarButton(
                    Icons.Default.Add, appText("新增角色"), onClick = { showEditor = true },
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp)
                )
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().testTag("chat.search.list")) {
                conversationSearchHeader(search, empty = rows.isEmpty(), title = { CharacterListTitle() }) {
                    if (search.query.isNotEmpty()) ConversationSearchFeedback(search, characters = true)
                    else ChatEmptyState(
                        Icons.Outlined.AccountCircle, appText("还没有角色"),
                        appText("点击右上角创建角色，设定故事从哪里开始。")
                    )
                }
                itemsIndexed(rows, key = { _, character -> character.id }) { index, character ->
                    val result = searchResults[character.id]
                    Box {
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp)
                                .combinedClickable(
                                    enabled = !opening,
                                    onLongClickLabel = appText("角色操作"),
                                    onLongClick = { menuCharacterId = character.id },
                                    onClick = { open(character, result) }
                                )
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CharacterAvatar(
                                character.name, character.avatar, 48.dp,
                                placeholderBackground = colors.primary.copy(alpha = 0.14f),
                                placeholderForeground = colors.primary
                            )
                            if (result != null) {
                                ConversationSearchRowText(result, Modifier.weight(1f))
                            } else Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                val preview by remember(character.id) {
                                    app.turnEventRepository.getLatestCharacterMessagePreviewFlow(character.id)
                                }.collectAsState(null)
                                Text(character.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    preview ?: character.greeting, style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                                tint = colors.outline, modifier = Modifier.size(16.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = menuCharacterId == character.id,
                            onDismissRequest = { menuCharacterId = null }
                        ) {
                            DropdownMenuItem(
                                text = { Text(appText("编辑角色")) },
                                onClick = {
                                    menuCharacterId = null
                                    editingCharacter = character
                                }
                            )
                        }
                    }
                    if (index < rows.lastIndex) {
                        HorizontalDivider(Modifier.padding(start = 76.dp, end = 16.dp))
                    }
                }
            }
        }
    }
    val editing = editingCharacter
    if (showEditor || editing != null) {
        CharacterEditor(
            character = editing,
            models = availableModels,
            providers = providers,
            onDismiss = { showEditor = false; editingCharacter = null },
            onSave = { profile ->
                if (editing == null) repository.insertCharacter(profile) else repository.updateCharacter(profile)
            },
            onDelete = editing?.let { profile -> { repository.deleteCharacter(profile.id, app) } }
        )
    }
    error?.let { CharacterError(it) { error = null } }
}

@Composable
private fun CharacterListTitle() {
    Text(
        appText("角色"),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineLarge
    )
}

@Composable
internal fun CharacterEditor(
    character: CharacterProfileEntity? = null,
    models: List<ModelProfileEntity>,
    providers: List<ProviderProfileEntity>,
    onDismiss: () -> Unit,
    onSave: suspend (CharacterProfileEntity) -> Unit,
    onDelete: (suspend () -> Unit)? = null,
    onDeleted: () -> Unit = {},
    draftPreview: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable(character?.id) { mutableStateOf(character?.name.orEmpty()) }
    var setting by rememberSaveable(character?.id) { mutableStateOf(character?.setting.orEmpty()) }
    var greeting by rememberSaveable(character?.id) { mutableStateOf(character?.greeting.orEmpty()) }
    var scene by rememberSaveable(character?.id) { mutableStateOf(character?.scene.orEmpty()) }
    var behaviorGuidelines by rememberSaveable(character?.id) { mutableStateOf(character?.behaviorGuidelines.orEmpty()) }
    var storyOutline by rememberSaveable(character?.id) { mutableStateOf(character?.storyOutline.orEmpty()) }
    var avatar by remember(character?.id) { mutableStateOf(character?.avatar) }
    var background by remember(character?.id) { mutableStateOf(character?.background) }
    var modelId by rememberSaveable(character?.id) { mutableStateOf(character?.modelProfileId) }
    var visionModelId by rememberSaveable(character?.id) { mutableStateOf(character?.visionModelProfileId) }
    var cropSource by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showsDeleteConfirmation by rememberSaveable { mutableStateOf(false) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try {
                    cropSource = withContext(Dispatchers.IO) { readCharacterPhoto(context.contentResolver, uri) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = appText("无法读取所选头像。")
                } finally {
                    busy = false
                }
            }
        }
    }
    val backgroundPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            busy = true
            scope.launch {
                try {
                    background = withContext(Dispatchers.IO) {
                        encodeCharacterPhoto(readCharacterPhoto(context.contentResolver, uri))
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    error = appText("无法读取所选聊天背景。")
                } finally {
                    busy = false
                }
            }
        }
    }
    val pickImage = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val available = models.filter { model -> providers.any { it.id == model.providerId } }
    val selectedModel = if (modelId != null) available.firstOrNull { it.id == modelId }
        else available.firstOrNull { it.isDefault } ?: available.firstOrNull()
    val canSave = !busy && name.isNotBlank() && setting.isNotBlank() && greeting.isNotBlank() &&
        (selectedModel != null || available.isEmpty())

    fun save() {
        busy = true
        scope.launch {
            try {
                val profile = character ?: CharacterProfileEntity(name = "", setting = "", greeting = "", scene = "")
                onSave(profile.copy(
                    name = name.trim(), setting = setting.trim(), greeting = greeting.trim(),
                    scene = scene.trim(), avatar = avatar, background = background,
                    modelProfileId = modelId ?: selectedModel?.id, visionModelProfileId = visionModelId,
                    behaviorGuidelines = behaviorGuidelines.trim().takeIf { it.isNotEmpty() },
                    storyOutline = storyOutline.trim().takeIf { it.isNotEmpty() }
                ))
                onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                error = failure.message ?: appText("无法保存角色。")
            } finally {
                busy = false
            }
        }
    }

    val colors = MaterialTheme.colorScheme
    val photos: @Composable () -> Unit = {
        SettingsGroup(if (draftPreview) appText("照片（选填）") else appText("照片")) {
            SettingsAction(if (avatar == null) appText("上传头像") else appText("更换头像"), !busy, { avatarPicker.launch(pickImage) }) {
                CharacterAvatar(
                    name, avatar, 34.dp,
                    placeholderBackground = colors.primary.copy(alpha = 0.14f),
                    placeholderForeground = colors.primary
                )
            }
            SettingsDivider()
            SettingsAction(
                if (background == null) appText("上传聊天背景") else appText("更换聊天背景"), !busy, { backgroundPicker.launch(pickImage) }
            ) {
                Icon(Icons.Outlined.Image, contentDescription = null)
            }
            if (avatar != null) {
                SettingsDivider()
                CharacterDestructiveAction(appText("移除头像"), !busy) { avatar = null }
            }
            if (background != null) {
                SettingsDivider()
                CharacterPhoto(
                    background, appText("聊天背景预览"), Modifier.fillMaxWidth().padding(16.dp).height(108.dp), ContentScale.Crop
                )
                SettingsDivider()
                CharacterDestructiveAction(appText("移除背景"), !busy) { background = null }
            }
        }
    }
    AppEditorSheet(onDismiss = onDismiss, canDismiss = !busy) {
        EditorForm(
            title = if (draftPreview) appText("角色预览") else if (character == null) appText("新增角色") else appText("编辑角色"),
            confirmLabel = if (draftPreview) appText("创建角色") else appText("保存"),
            onCancel = onDismiss,
            onSave = { save() },
            canSave = canSave,
            canCancel = !busy
        ) {
            if (draftPreview) photos()
            SettingsGroup(appText("角色")) {
                SettingsInput(
                    name, { name = it }, appText("角色名"), enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = appText("角色名") }
                )
                SettingsDivider()
                CharacterTextField(appText("角色设定"), setting, { setting = it }, 114.sp, enabled = !busy)
            }
            SettingsGroup(appText("开场")) {
                CharacterTextField(appText("角色开场白"), greeting, { greeting = it }, 68.sp, enabled = !busy)
                SettingsDivider()
                CharacterTextField(appText("故事背景（选填）"), scene, { scene = it }, 68.sp, enabled = !busy)
            }
            SettingsGroup {
                CharacterTextField(
                    appText("AI 行为准则（选填）"), behaviorGuidelines, { behaviorGuidelines = it }, 92.sp, enabled = !busy
                )
                SettingsDivider()
                CharacterTextField(appText("故事发展大纲（选填）"), storyOutline, { storyOutline = it }, 114.sp, enabled = !busy)
            }
            Column {
                SettingsGroup(appText("模型")) {
                    CharacterModelPicker(
                        appText("对话模型"), available, providers, selectedModel?.id ?: modelId,
                        if (available.isEmpty()) appText("尚未配置") else appText("原绑定的模型不可用"),
                        enabled = !busy, onSelect = { modelId = it }
                    )
                    val visionModels = available.filter { it.hasVisionCapability() }
                    if (selectedModel?.hasVisionCapability() != true && visionModels.isNotEmpty()) {
                        SettingsDivider()
                        CharacterModelPicker(
                            appText("视觉辅助模型"), visionModels, providers, visionModelId, appText("原绑定的模型不可用"),
                            enabled = !busy, automatic = true, onSelect = { visionModelId = it }
                        )
                    }
                }
                if (available.isEmpty()) SettingsNote(appText("在设置中添加模型后，就可以继续角色对话。"))
            }
            if (!draftPreview) photos()
            if (onDelete != null) {
                SettingsGroup {
                    CharacterDestructiveAction(appText("删除角色"), !busy) { showsDeleteConfirmation = true }
                }
            }
        }
    }
    cropSource?.let { bitmap ->
        AvatarCropDialog(bitmap, onDismiss = { cropSource = null }, onSave = {
            avatar = it
            cropSource = null
        })
    }
    if (showsDeleteConfirmation && onDelete != null) {
        AlertDialog(
            onDismissRequest = { showsDeleteConfirmation = false },
            title = { Text(appText("删除角色")) },
            text = { Text(appText("会同时删除这个角色的本地聊天记录和附件。")) },
            dismissButton = { TextButton(onClick = { showsDeleteConfirmation = false }) { Text(appText("取消")) } },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    enabled = !busy,
                    onClick = {
                        showsDeleteConfirmation = false
                        busy = true
                        scope.launch {
                            try {
                                onDelete()
                                onDismiss()
                                onDeleted()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                error = failure.message ?: appText("无法删除角色。")
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) { Text(appText("删除角色和聊天记录")) }
            }
        )
    }
    error?.let { CharacterError(it) { error = null } }
}

@Composable
private fun CharacterTextField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    editorHeight: TextUnit,
    enabled: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val height = with(LocalDensity.current) { editorHeight.toDp() }
    BasicTextField(
        value = value,
        onValueChange = onChange,
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        decorationBox = { field ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {}
                )
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(height), propagateMinConstraints = true) { field() }
            }
        }
    )
}

@Composable
private fun CharacterDestructiveAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().heightIn(min = 51.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun CharacterModelPicker(
    label: String,
    models: List<ModelProfileEntity>,
    providers: List<ProviderProfileEntity>,
    selectedId: String?,
    missingLabel: String,
    enabled: Boolean,
    automatic: Boolean = false,
    onSelect: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val selected = models.firstOrNull { it.id == selectedId }
    fun modelLabel(model: ModelProfileEntity): String = listOfNotNull(
        providers.firstOrNull { it.id == model.providerId }?.name, model.displayName
    ).joinToString(" · ")
    val selectable = enabled && models.isNotEmpty()
    val valueColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (selectable) 1f else 0.5f)
    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 51.dp)
                .clickable(enabled = selectable, role = Role.Button) {
                    focus.clearFocus()
                    expanded = true
                }
                .padding(horizontal = 16.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                selected?.let(::modelLabel) ?: if (selectedId == null && automatic) appText("自动选择") else missingLabel,
                style = MaterialTheme.typography.bodyLarge, color = valueColor,
                textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(Icons.Default.UnfoldMore, contentDescription = null, tint = valueColor, modifier = Modifier.size(16.dp))
        }
        DropdownMenu(expanded = expanded && selectable, onDismissRequest = { expanded = false }) {
            if (automatic) {
                DropdownMenuItem(
                    text = { Text(appText("自动选择")) }, onClick = { onSelect(null); expanded = false },
                    trailingIcon = { if (selectedId == null) Icon(Icons.Default.Check, null) }
                )
            }
            models.forEach { model ->
                DropdownMenuItem(
                    text = { Text(modelLabel(model)) }, onClick = { onSelect(model.id); expanded = false },
                    trailingIcon = { if (model.id == selectedId) Icon(Icons.Default.Check, null) }
                )
            }
        }
    }
}

@Composable
private fun CharacterError(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(appText("操作失败")) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(appText("好")) } }
    )
}
