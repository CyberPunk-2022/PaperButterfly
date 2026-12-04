package com.xhyyxl.paperbutterfly.ui.characters

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.ui.navigation.LocalTabBarPadding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun CharacterChatsScreen(onOpenConversation: (String) -> Unit) {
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("角色") },
                actions = {
                    IconButton(onClick = { showEditor = true }) {
                        Icon(Icons.Default.Add, contentDescription = "新增角色")
                    }
                }
            )
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { padding ->
        if (characters.isEmpty()) {
            Box(
                Modifier.fillMaxSize().padding(padding).padding(bottom = LocalTabBarPadding.current),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(
                        Icons.Default.Person, null, Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text("还没有角色", style = MaterialTheme.typography.titleLarge)
                    Text("点击右上角创建角色，设定故事从哪里开始。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(bottom = LocalTabBarPadding.current)
            ) {
                items(characters, key = { it.id }) { character ->
                    val preview by remember(character.id) {
                        app.messageRepository.getLatestCharacterMessagePreviewFlow(character.id)
                    }.collectAsState(null)
                    ListItem(
                        headlineContent = { Text(character.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(preview ?: character.greeting, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { CharacterAvatar(character.name, character.avatar, 48.dp) },
                        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                        modifier = Modifier.combinedClickable(
                            enabled = !opening,
                            onLongClickLabel = "编辑角色",
                            onLongClick = { editingCharacter = character },
                            onClick = {
                                opening = true
                                scope.launch {
                                    try {
                                        val model = availableModels.firstOrNull { it.isDefault } ?: availableModels.firstOrNull()
                                        checkNotNull(model) { "请在设置中配置可用的聊天模型。" }
                                        val ids = availableModels.map { it.id }.toSet()
                                        if (character.modelProfileId != null && character.modelProfileId !in ids) {
                                            editingCharacter = character
                                        } else {
                                            val id = repository.openCharacterConversation(character.id, model.id, ids)
                                            onOpenConversation(id)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        error = failure.message ?: "无法打开角色对话。"
                                    } finally {
                                        opening = false
                                    }
                                }
                            }
                        )
                    )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CharacterEditor(
    character: CharacterProfileEntity? = null,
    models: List<ModelProfileEntity>,
    providers: List<ProviderProfileEntity>,
    onDismiss: () -> Unit,
    onSave: suspend (CharacterProfileEntity) -> Unit,
    onDelete: (suspend () -> Unit)? = null,
    onDeleted: () -> Unit = {}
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
                    error = "无法读取所选头像。"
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
                    error = "无法读取所选聊天背景。"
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

    Dialog(
        onDismissRequest = { if (!busy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize().imePadding(),
            topBar = {
                TopAppBar(
                    title = { Text(if (character == null) "新增角色" else "编辑角色") },
                    navigationIcon = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
                    actions = {
                        TextButton(
                            enabled = canSave,
                            onClick = {
                                busy = true
                                scope.launch {
                                    try {
                                        val profile = character ?: CharacterProfileEntity(
                                            name = "", setting = "", greeting = "", scene = ""
                                        )
                                        onSave(profile.copy(
                                            name = name.trim(), setting = setting.trim(), greeting = greeting.trim(),
                                            scene = scene.trim(), avatar = avatar, background = background,
                                            modelProfileId = selectedModel?.id ?: modelId, visionModelProfileId = visionModelId,
                                            behaviorGuidelines = behaviorGuidelines.trim().takeIf { it.isNotEmpty() },
                                            storyOutline = storyOutline.trim().takeIf { it.isNotEmpty() }
                                        ))
                                        onDismiss()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        error = failure.message ?: "无法保存角色。"
                                    } finally {
                                        busy = false
                                    }
                                }
                            }
                        ) { Text("保存") }
                    }
                )
            }
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("角色名") }, singleLine = true)
                OutlinedTextField(setting, { setting = it }, Modifier.fillMaxWidth(), label = { Text("角色设定") }, minLines = 3, maxLines = 8)
                OutlinedTextField(greeting, { greeting = it }, Modifier.fillMaxWidth(), label = { Text("角色开场白") }, minLines = 2, maxLines = 6)
                OutlinedTextField(scene, { scene = it }, Modifier.fillMaxWidth(), label = { Text("故事背景（选填）") }, minLines = 2, maxLines = 6)
                HorizontalDivider()
                OutlinedTextField(behaviorGuidelines, { behaviorGuidelines = it }, Modifier.fillMaxWidth(),
                    label = { Text("AI 行为准则（选填）") }, minLines = 3, maxLines = 8)
                OutlinedTextField(storyOutline, { storyOutline = it }, Modifier.fillMaxWidth(),
                    label = { Text("故事发展大纲（选填）") }, minLines = 3, maxLines = 8)
                HorizontalDivider()
                CharacterModelPicker(
                    "对话模型", available, providers, selectedModel?.id ?: modelId,
                    if (available.isEmpty()) "尚未配置" else "原绑定的模型不可用", onSelect = { modelId = it }
                )
                val visionModels = available.filter { it.hasVisionCapability() }
                if (selectedModel?.hasVisionCapability() != true && visionModels.isNotEmpty()) {
                    CharacterModelPicker(
                        "视觉辅助模型", visionModels, providers, visionModelId, "原绑定的模型不可用",
                        automatic = true, onSelect = { visionModelId = it }
                    )
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CharacterAvatar(name, avatar, 40.dp)
                    TextButton(onClick = { avatarPicker.launch(pickImage) }, enabled = !busy) {
                        Text(if (avatar == null) "上传头像" else "更换头像")
                    }
                    if (avatar != null) {
                        TextButton(onClick = { avatar = null }, enabled = !busy) { Text("移除头像") }
                    }
                }
                TextButton(onClick = { backgroundPicker.launch(pickImage) }, enabled = !busy) {
                    Text(if (background == null) "上传聊天背景" else "更换聊天背景")
                }
                if (background != null) {
                    CharacterPhoto(background, "聊天背景预览", Modifier.fillMaxWidth().height(112.dp), ContentScale.Crop)
                    TextButton(onClick = { background = null }, enabled = !busy) { Text("移除背景") }
                }
                if (onDelete != null) {
                    HorizontalDivider()
                    TextButton(
                        onClick = { showsDeleteConfirmation = true },
                        enabled = !busy,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text("删除角色") }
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
            title = { Text("删除角色") },
            text = { Text("会同时删除这个角色的本地聊天记录和附件。") },
            dismissButton = { TextButton(onClick = { showsDeleteConfirmation = false }) { Text("取消") } },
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
                                error = failure.message ?: "无法删除角色。"
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) { Text("删除角色和聊天记录") }
            }
        )
    }
    error?.let { CharacterError(it) { error = null } }
}

@Composable
private fun CharacterModelPicker(
    label: String,
    models: List<ModelProfileEntity>,
    providers: List<ProviderProfileEntity>,
    selectedId: String?,
    missingLabel: String,
    automatic: Boolean = false,
    onSelect: (String?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = models.firstOrNull { it.id == selectedId }
    fun modelLabel(model: ModelProfileEntity): String = listOfNotNull(
        providers.firstOrNull { it.id == model.providerId }?.name, model.displayName
    ).joinToString(" · ")
    Box {
        OutlinedButton(
            onClick = { expanded = true }, enabled = models.isNotEmpty(), modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelMedium)
                Text(selected?.let(::modelLabel) ?: if (selectedId == null && automatic) "自动选择" else missingLabel,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (automatic) {
                DropdownMenuItem(text = { Text("自动选择") }, onClick = { onSelect(null); expanded = false })
            }
            models.forEach { model ->
                DropdownMenuItem(text = { Text(modelLabel(model)) }, onClick = { onSelect(model.id); expanded = false })
            }
        }
    }
}

@Composable
private fun CharacterError(message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("操作失败") },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("好") } }
    )
}
