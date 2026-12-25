package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
import android.animation.ValueAnimator
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FindInPage
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Collections
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.domain.TurnView
import com.xhyyxl.paperbutterfly.domain.TurnEventPayload
import com.xhyyxl.paperbutterfly.domain.TurnMessageStatus
import com.xhyyxl.paperbutterfly.domain.AgentMessagePayload
import com.xhyyxl.paperbutterfly.domain.TurnProcessRow
import com.xhyyxl.paperbutterfly.domain.SearchProcess
import com.xhyyxl.paperbutterfly.domain.processRows
import com.xhyyxl.paperbutterfly.domain.rebuildChatResponseDetails
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.ActivityKind
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatActivity
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatWebSource
import com.xhyyxl.paperbutterfly.domain.citedSources
import com.xhyyxl.paperbutterfly.domain.referenceSources
import com.xhyyxl.paperbutterfly.domain.DraftImageAttachment
import com.xhyyxl.paperbutterfly.domain.ImageAttachmentStore
import com.xhyyxl.paperbutterfly.domain.asChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.imageAttachments
import com.xhyyxl.paperbutterfly.ui.chat.markdown.ChatImageGallery
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import com.xhyyxl.paperbutterfly.openui.REPLY_TEXT_INTERVAL_MS
import com.xhyyxl.paperbutterfly.openui.replyCharacterEnds
import com.xhyyxl.paperbutterfly.openui.replyTextEnd
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.ui.characters.CharacterAvatar
import com.xhyyxl.paperbutterfly.ui.characters.CharacterEditor
import com.xhyyxl.paperbutterfly.ui.characters.CharacterDraftWidget
import com.xhyyxl.paperbutterfly.ui.characters.CharacterPhoto
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownMessageText
import com.xhyyxl.paperbutterfly.ui.navigation.LocalTabBarPadding
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorBar
import com.xhyyxl.paperbutterfly.ui.theme.AppEditorSheet
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private const val WEB_SOURCE_PREVIEW_LIMIT = 3
private const val WEB_SOURCE_INITIAL_SCALE = 0.88f
private val webSourceScale = spring<Float>(dampingRatio = 0.56f, stiffness = Spring.StiffnessMedium)

internal val LocalBeforeSearchPosition = staticCompositionLocalOf<suspend (String) -> Unit> { {} }

data class ChatToolAvailability(val search: Boolean, val image: Boolean, val video: Boolean)

/**
 * 聊天页
 * 对应 iOS 端的 ConversationView：消息列表 + 图片附件 + 输入发送 + 模型选择
 */
/** Minimal assistant message info extracted from TurnView, for ChatScreen state tracking. */
private data class AgentMessageInfo(
    val id: String,
    val text: String,
    val status: TurnMessageStatus,
    val details: ChatResponseDetails
)

@Composable
fun ChatScreen(
    conversationId: String,
    onBack: () -> Unit,
    isCharacterRoute: Boolean = false,
    draftModelId: String? = null,
    initialScrollToMessageId: String? = null,
    onConfigureTool: (CreatedMedia.Kind?) -> Unit = {}
) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: ChatViewModel = viewModel(
        key = "chat_$conversationId",
        factory = ChatViewModel.factory(application, conversationId, draftModelId)
    )
    val uiState by viewModel.uiState.collectAsState()
    val character = uiState.character
    val allowsCardMarkup = !isCharacterRoute && uiState.conversation?.allowsGenerativeUI != false
    // Keep the lazy item content and its presentation state on the same message snapshot.
    val loadedTurns by viewModel.turns.collectAsState()
    val turns = loadedTurns.orEmpty()
    val isSending by viewModel.isSending.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val liveResponse by viewModel.liveResponse.collectAsState()
    val lastSentAssistantId = viewModel.lastSentAssistantId.collectAsState().value
    val draftAttachments by viewModel.imageAttachments.collectAsState()
    val draft by viewModel.draft.collectAsState()
    var toolAvailability by remember { mutableStateOf<ChatToolAvailability?>(null) }
    var showingTools by remember { mutableStateOf(false) }
    var isRenaming by rememberSaveable { mutableStateOf(false) }
    var isEditingCharacter by rememberSaveable { mutableStateOf(false) }
    var replyToRewrite by remember { mutableStateOf<String?>(null) } // agent event id
    val listState = rememberLazyListState()
    val focusManager = LocalFocusManager.current

    val lastTurn = turns.lastOrNull()
    val lastFinalAnswer = lastTurn?.finalAnswer
    val lastAgentPayload = (lastFinalAnswer?.payload as? TurnEventPayload.AgentMessage)?.payload
    var targetConsumed by rememberSaveable(initialScrollToMessageId) { mutableStateOf(false) }
    val pendingSearchTarget = initialScrollToMessageId?.takeUnless { targetConsumed }
    val beforeSearchPosition = LocalBeforeSearchPosition.current
    var followsLatest by rememberSaveable(conversationId) { mutableStateOf(initialScrollToMessageId == null) }
    val replyOnEntry = remember(conversationId) { lastSentAssistantId }
    var presentedCards by remember(lastSentAssistantId) { mutableStateOf(emptySet<Pair<Int, String>>()) }
    var replayAfter by remember(lastSentAssistantId) { mutableStateOf<Pair<Int, String>?>(null) }
    var proseVisible by remember(lastSentAssistantId) { mutableIntStateOf(0) }
    var revealedSources by remember(lastSentAssistantId) { mutableIntStateOf(0) }
    var sourcesSettled by remember(lastSentAssistantId) { mutableStateOf(false) }
    var presentationSkipped by remember(lastSentAssistantId) { mutableStateOf(false) }
    val currentAssistant: AgentMessageInfo? = lastFinalAnswer?.let { fa ->
        val p = lastAgentPayload ?: return@let null
        if (fa.id.toString() == lastSentAssistantId && fa.id.toString() != replyOnEntry &&
            (p.status == TurnMessageStatus.pending || p.status == TurnMessageStatus.streaming || p.status == TurnMessageStatus.completed))
            AgentMessageInfo(id = fa.id.toString(), text = p.text, status = p.status,
                             details = rebuildChatResponseDetails(lastTurn?.agentEvents.orEmpty()))
        else null
    }
    val activeBlocks = remember(currentAssistant?.text, currentAssistant?.status, allowsCardMarkup) {
        currentAssistant?.let {
            MarkdownBlockParser.parse(it.text, allowsCardMarkup, it.status == TurnMessageStatus.streaming)
        }
    }
    fun trailingProse(card: Pair<Int, String>): MarkdownBlockParser.CardProse? {
        val assistant = currentAssistant ?: return null
        val block = activeBlocks?.getOrNull(card.first) as? MarkdownBlock.OpenUI ?: return null
        if (block.program != card.second) return null
        return MarkdownBlockParser.proseAfterCard(
            assistant.text, block, assistant.status == TurnMessageStatus.streaming,
        )
    }
    val replaySource = remember(replayAfter, currentAssistant?.text, currentAssistant?.status) {
        replayAfter?.let(::trailingProse)
    }
    val replayText = replaySource?.text.orEmpty()
    val characterEnds = remember(replayText) { replyCharacterEnds(replayText) }
    val playingReplay = replaySource != null
    val activePlayback = replayAfter != null &&
        (replaySource?.waiting != true || proseVisible < characterEnds.size)
    val latestCharacterEnds by rememberUpdatedState(characterEnds)
    val latestReplayText by rememberUpdatedState(replayText)
    val waitingForText by rememberUpdatedState(replaySource?.waiting == true)
    val replayCard = replayAfter
    val activeDisplayBlocks = if (replaySource == null || replayCard == null) activeBlocks else {
        val end = characterEnds.getOrNull(minOf(proseVisible, characterEnds.size) - 1) ?: 0
        val prefix = replayText.substring(0, end)
        activeBlocks.orEmpty().take(replayCard.first + 1) +
            if (prefix.isBlank()) emptyList() else MarkdownBlockParser.parse(prefix, isStreaming = true)
    }
    val pendingCard = if (allowsCardMarkup && !presentationSkipped && !playingReplay && OpenUIRuntime.enabled(application)) activeBlocks?.withIndex()
        ?.firstNotNullOfOrNull { (index, block) ->
            (block as? MarkdownBlock.OpenUI)?.let { index to it.program }?.takeUnless { it in presentedCards }
        } else null
    val animateSourcePreview = !presentationSkipped && currentAssistant?.status == TurnMessageStatus.completed &&
        ValueAnimator.areAnimatorsEnabled()
    val sourceDetails = remember(currentAssistant?.id, currentAssistant?.details) {
        currentAssistant?.details
    }
    val primarySourceCount = remember(sourceDetails, currentAssistant?.text) {
        sourceDetails?.citedSources(currentAssistant?.text.orEmpty())?.size ?: 0
    }
    val sourcePreviewCount = if (animateSourcePreview && !isSending && pendingCard == null && !playingReplay) {
        minOf(WEB_SOURCE_PREVIEW_LIMIT, primarySourceCount)
    } else 0
    val awaitingFinalMessage = lastFinalAnswer != null &&
        lastFinalAnswer.id.toString() == lastSentAssistantId &&
        lastFinalAnswer.id.toString() != replyOnEntry &&
        (lastAgentPayload?.status == TurnMessageStatus.pending || lastAgentPayload?.status == TurnMessageStatus.streaming)
    val isPresenting = !presentationSkipped &&
        (awaitingFinalMessage || pendingCard != null || playingReplay || (sourcePreviewCount > 0 && !sourcesSettled))
    val composerBusy = isSending || isPresenting
    LaunchedEffect(composerBusy) {
        if (composerBusy) focusManager.clearFocus()
    }
    LaunchedEffect(currentAssistant?.id, sourcePreviewCount) {
        if (sourcePreviewCount == 0 || sourcesSettled) return@LaunchedEffect
        while (revealedSources < sourcePreviewCount) {
            delay(175)
            revealedSources++
        }
        // Allow the last row to mount and finish the same spring used by its entrance.
        withFrameNanos { }
        animate(WEB_SOURCE_INITIAL_SCALE, 1f, animationSpec = webSourceScale) { _, _ -> }
        sourcesSettled = true
    }
    LaunchedEffect(replayAfter, activePlayback) {
        while (activePlayback) {
            if (proseVisible >= latestCharacterEnds.size) {
                if (!waitingForText) replayAfter = null
                break
            }
            delay(REPLY_TEXT_INTERVAL_MS)
            withFrameNanos {
                proseVisible = replyTextEnd(latestReplayText, latestCharacterEnds, proseVisible, proseVisible + 12)
            }
        }
    }
    LaunchedEffect(lastSentAssistantId) {
        if (lastSentAssistantId != null && pendingSearchTarget == null) followsLatest = true
    }
    LaunchedEffect(pendingSearchTarget, loadedTurns, uiState.conversation?.id, uiState.isConfigurationMissing) {
        val target = pendingSearchTarget ?: return@LaunchedEffect
        if (uiState.isConfigurationMissing) {
            targetConsumed = true
            return@LaunchedEffect
        }
        if (loadedTurns == null || uiState.conversation == null) return@LaunchedEffect
        // Find turn index by user event id or agent event id
        val index = turns.indexOfFirst { turn ->
            turn.userEvent.id.toString() == target ||
            turn.agentEvents.any { it.id.toString() == target }
        }
        if (index >= 0) {
            beforeSearchPosition(target)
            snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > index }
            if (listState.layoutInfo.visibleItemsInfo.none { it.key == turns[index].userEvent.id }) {
                listState.scrollToItem(index)
            }
        } else {
            followsLatest = true
        }
        targetConsumed = true
    }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(listState) {
        var userScroll = false
        snapshotFlow { dragged to listState.isScrollInProgress }.collect { (drag, scrolling) ->
            if (drag) {
                userScroll = true
                followsLatest = false
            }
            if (userScroll && !drag && !scrolling) {
                followsLatest = !listState.canScrollForward
                userScroll = false
            }
        }
    }
    LaunchedEffect(currentAssistant?.id, pendingCard) {
        if (pendingSearchTarget == null && pendingCard != null && currentAssistant != null && followsLatest &&
            !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.none { it.key == turns.lastOrNull()?.userEvent?.id }) {
            listState.scrollToItem(turns.lastIndex)
        }
    }
    LaunchedEffect(lastFinalAnswer?.id, turns.size, uiState.isConfigurationMissing, pendingCard, pendingSearchTarget) {
        if (pendingSearchTarget == null && lastTurn != null && !uiState.isConfigurationMissing && pendingCard == null) {
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == turns.lastOrNull()?.userEvent?.id }?.size }
                .collect {
                    if (followsLatest && !listState.isScrollInProgress) listState.scrollToItem(turns.size)
                }
        }
    }

    // ─── 视频自动轮询 ───
    LaunchedEffect(conversationId, loadedTurns != null) {
        if (loadedTurns == null) return@LaunchedEffect
        viewModel.classifyInterruptedTurns(turns)
        viewModel.resumePendingVideoTasks(turns)
    }
    val latestTurnsForVideo by rememberUpdatedState(turns)
    val activityForVideoPolling = LocalContext.current as? androidx.activity.ComponentActivity
    DisposableEffect(conversationId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.resumePendingVideoTasks(latestTurnsForVideo)
            }
        }
        activityForVideoPolling?.lifecycle?.addObserver(observer)
        onDispose { activityForVideoPolling?.lifecycle?.removeObserver(observer) }
    }

    // ─── 图片选取（相册 & 相机） ───
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun appendImagesFromUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            var firstError: String? = null
            uris.forEach { uri ->
                runCatching {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalArgumentException(appText("无法读取这张图片。"))
                    ImageAttachmentStore.makeDraftAttachment(bytes)
                }.onSuccess { attachment ->
                    withContext(Dispatchers.Main) {
                        viewModel.appendImageAttachment(attachment)
                    }
                }.onFailure {
                    if (firstError == null) firstError = it.message
                }
            }
            firstError?.let { message ->
                withContext(Dispatchers.Main) { viewModel.presentError(message) }
            }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 8)
    ) { uris ->
        appendImagesFromUris(uris.orEmpty())
    }

    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraFile
        val uri = pendingCameraUri
        pendingCameraFile = null
        pendingCameraUri = null
        if (success && file != null && uri != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val bytes = file.readBytes()
                    ImageAttachmentStore.makeDraftAttachment(bytes)
                }.onSuccess { attachment ->
                    withContext(Dispatchers.Main) {
                        viewModel.appendImageAttachment(attachment)
                    }
                }.onFailure {
                    withContext(Dispatchers.Main) {
                        viewModel.presentError(it.message ?: appText("无法读取这张图片。"))
                    }
                }
                file.delete()
            }
        } else {
            file?.delete()
        }
    }

    fun openCamera() {
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            viewModel.presentError(appText("当前设备不可用相机。"))
            return
        }
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "capture_${UUID.randomUUID()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        pendingCameraFile = file
        pendingCameraUri = uri
        cameraLauncher.launch(uri)
    }

    val colors = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier
            .background(colors.surface)
            .padding(bottom = LocalTabBarPadding.current)
            .imePadding(),
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            ChatNavigationBar(
                uiState = uiState,
                onBack = onBack,
                onRename = { isRenaming = true },
                onEditCharacter = { isEditingCharacter = true },
                isSending = isSending,
                onSelectModel = viewModel::selectModel,
                onSelectVisionModel = viewModel::selectVisionModel
            )
        }
    ) { innerPadding ->
        if (uiState.isConfigurationMissing) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                ChatEmptyState(
                    icon = Icons.Outlined.WarningAmber,
                    title = appText("无法打开对话"),
                    description = appText("对话使用的模型配置已经不存在。")
                )
            }
        } else if (uiState.conversation != null) {
            Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (character?.background != null) {
                        CharacterPhoto(character.background, null, Modifier.matchParentSize(), ContentScale.Crop)
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxSize()
                            .pointerInput(focusManager) {
                                detectTapGestures(onTap = { focusManager.clearFocus() })
                            },
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (turns.isEmpty()) {
                            item {
                                ChatEmptyState(
                                    icon = ChatBubblesOutline,
                                    title = appText("开始对话"),
                                    description = appText("在下方输入消息。"),
                                    modifier = Modifier.fillMaxWidth().padding(top = 88.dp),
                                    iconSize = 66.dp
                                )
                            }
                        }

                        items(items = turns, key = { it.userEvent.id.toString() }) { turnView ->
                            TurnBubbleGroup(
                                turnView = turnView,
                                models = uiState.availableModels,
                                providers = uiState.availableProviders,
                                onCreateCharacter = viewModel::confirmCharacterDraft,
                                character = character,
                                allowsCardMarkup = allowsCardMarkup,
                                liveDetails = liveResponse?.takeIf {
                                    turnView.agentEvents.any { e -> e.id.toString() == it.messageId }
                                }?.details,
                                liveStatus = liveResponse?.takeIf {
                                    turnView.agentEvents.any { e -> e.id.toString() == it.messageId }
                                }?.let { statusMessage },
                                currentAssistantId = currentAssistant?.id,
                                activeDisplayBlocks = activeDisplayBlocks,
                                presentationSkipped = presentationSkipped,
                                pendingCard = pendingCard,
                                playingReplay = playingReplay,
                                revealedSources = revealedSources,
                                animateSourcePreview = animateSourcePreview,
                                followsLatest = followsLatest,
                                onSearchExpand = { followsLatest = false },
                                dragged = dragged,
                                presentedCards = presentedCards,
                                onCardPresented = { card ->
                                    val assistantId = currentAssistant?.id
                                    val isCurrentTurn = turnView.agentEvents.any { it.id.toString() == assistantId }
                                    if (!presentationSkipped && isCurrentTurn && card !in presentedCards) {
                                        val prose = trailingProse(card)
                                        if (ValueAnimator.areAnimatorsEnabled() && prose != null && (prose.text.isNotEmpty() || prose.waiting)) {
                                            proseVisible = 0
                                            replayAfter = card
                                        }
                                        presentedCards = presentedCards + card
                                    }
                                },
                                canRewind = !composerBusy && (!turnView.isOpening || turns.size > 1),
                                onCardSend = if (composerBusy || !allowsCardMarkup) null else viewModel::sendCardMessage,
                                onRewind = { viewModel.rewindToTurn(turnView, turns) },
                                onRewrite = { agentEventId -> replyToRewrite = agentEventId },
                                onResumeVideo = { entity -> viewModel.resumeVideoById(entity, turns) },
                                onRetryInterrupted = { entity -> viewModel.retryById(entity, turns) }
                            )
                        }
                        if (turns.isNotEmpty()) {
                            item(key = "end") { Spacer(Modifier.size(0.dp)) }
                        }
                    }
                }

                statusMessage?.takeIf { liveResponse == null || turns.none { turn -> turn.agentEvents.any { it.id.toString() == liveResponse?.messageId } } }?.let { status ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant
                        )
                    }
                }

                Composer(
                    draft = draft,
                    onDraftChange = viewModel::updateDraft,
                    attachments = draftAttachments,
                    onRemoveAttachment = viewModel::removeImageAttachment,
                    isBusy = composerBusy,
                    stopLabel = if (isSending) appText("停止生成") else appText("显示完整回复"),
                    onShowCapabilities = {
                        showingTools = true
                        scope.launch { toolAvailability = viewModel.toolAvailability() }
                    },
                    onOpenCamera = ::openCamera,
                    onOpenGallery = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onSend = viewModel::send,
                    onStop = {
                        if (isSending) viewModel.stop() else {
                            presentationSkipped = true
                            replayAfter = null
                        }
                    }
                )
            }
        }
    }

    if (showingTools) {
        ChatToolsSheet(toolAvailability, onDismiss = { showingTools = false }) { kind ->
            showingTools = false
            onConfigureTool(kind)
        }
    }

    if (isRenaming && !uiState.isConfigurationMissing) {
        ConversationTitleSheet(
            initialTitle = uiState.conversation?.title.orEmpty(),
            onSave = viewModel::renameConversation,
            onDismiss = { isRenaming = false }
        )
    }

    if (isEditingCharacter && character != null) {
        CharacterEditor(
            character = character,
            models = uiState.availableModels,
            providers = uiState.availableProviders,
            onDismiss = { isEditingCharacter = false },
            onSave = viewModel::saveCharacter,
            onDelete = { viewModel.deleteCharacter(character.id) },
            onDeleted = onBack
        )
    }

    replyToRewrite?.let { agentEventId ->
        // 找到原始文字用于编辑初始值
        val originalText = turns.flatMap { it.agentEvents }
            .firstOrNull { it.id.toString() == agentEventId }
            ?.let { event ->
                (event.payload as? TurnEventPayload.AgentMessage)?.payload?.text
            } ?: ""
        CharacterReplyDialog(
            initialText = originalText,
            onDismiss = { replyToRewrite = null },
            onSave = { viewModel.rewriteCharacterReply(agentEventId, it) }
        )
    }

    errorMessage?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(appText("生成失败")) },
            text = { Text(error) },
            confirmButton = {
                TextButton(onClick = viewModel::dismissError) { Text(appText("好")) }
            }
        )
    }
}

private val ChatBubblesOutline = ImageVector.Builder(
    name = "ChatBubblesOutline",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f
).apply {
    path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.4f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round
    ) {
        moveTo(10.5f, 15f)
        lineTo(7.7f, 15f)
        lineTo(4.2f, 18.1f)
        lineTo(4.2f, 15f)
        curveTo(2.2f, 15f, 1f, 14f, 1f, 12.2f)
        lineTo(1f, 5.7f)
        curveTo(1f, 4f, 2.2f, 3f, 4f, 3f)
        lineTo(14.7f, 3f)
        curveTo(16.5f, 3f, 17.5f, 4f, 17.5f, 5.7f)
        lineTo(17.5f, 7f)

        moveTo(12.9f, 7f)
        lineTo(20.2f, 7f)
        curveTo(22f, 7f, 23f, 8.1f, 23f, 9.7f)
        lineTo(23f, 14.9f)
        curveTo(23f, 16.6f, 22f, 17.6f, 20.2f, 17.6f)
        lineTo(19.1f, 17.6f)
        lineTo(19.1f, 20.8f)
        lineTo(15.5f, 17.6f)
        lineTo(12.9f, 17.6f)
        curveTo(11.1f, 17.6f, 10.2f, 16.6f, 10.2f, 14.9f)
        lineTo(10.2f, 9.7f)
        curveTo(10.2f, 8.1f, 11.1f, 7f, 12.9f, 7f)
        close()
    }
}.build()

@Composable
private fun ChatNavigationBar(
    uiState: ChatUiState,
    onBack: () -> Unit,
    onRename: () -> Unit,
    onEditCharacter: () -> Unit,
    isSending: Boolean,
    onSelectModel: (ModelProfileEntity) -> Unit,
    onSelectVisionModel: (ModelProfileEntity?) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val conversation = uiState.conversation
    val showActions = conversation != null && !uiState.isConfigurationMissing
    var isModelMenuOpen by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
            .background(colors.surface)
            .padding(horizontal = 16.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.width(100.dp)
        ) {
            AppToolbarButton(Icons.AutoMirrored.Filled.ArrowBackIos, appText("返回"), onClick = onBack)
            if (showActions && conversation?.characterId == null) {
                AppToolbarButton(Icons.Default.Edit, appText("修改标题"), onClick = onRename)
            }
        }
        Text(
            text = conversation?.title.takeIf { showActions || uiState.character != null }
                ?.let { if (uiState.character == null && it == "新对话") appText("新对话") else it }.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(Modifier.width(100.dp), contentAlignment = Alignment.CenterEnd) {
            if (uiState.character != null) {
                AppToolbarButton(Icons.Default.Tune, appText("编辑角色"), enabled = !isSending, onClick = onEditCharacter)
            } else if (showActions && conversation?.characterId == null) {
                Box {
                    AppToolbarButton(
                        Icons.Default.Tune,
                        appText("选择对话模型和视觉辅助模型"),
                        onClick = { isModelMenuOpen = true }
                    )
                    ModelSelectionMenu(
                        expanded = isModelMenuOpen,
                        onDismiss = { isModelMenuOpen = false },
                        uiState = uiState,
                        onSelectModel = {
                            onSelectModel(it)
                            isModelMenuOpen = false
                        },
                        onSelectVisionModel = {
                            onSelectVisionModel(it)
                            isModelMenuOpen = false
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TurnBubbleGroup(
    turnView: TurnView,
    models: List<ModelProfileEntity>,
    providers: List<ProviderProfileEntity>,
    onCreateCharacter: suspend (String, CharacterProfileEntity) -> Unit,
    character: CharacterProfileEntity?,
    allowsCardMarkup: Boolean,
    liveDetails: ChatResponseDetails?,
    liveStatus: String?,
    currentAssistantId: String?,
    activeDisplayBlocks: List<MarkdownBlock>?,
    presentationSkipped: Boolean,
    pendingCard: Pair<Int, String>?,
    playingReplay: Boolean,
    revealedSources: Int,
    animateSourcePreview: Boolean,
    followsLatest: Boolean,
    onSearchExpand: () -> Unit,
    dragged: Boolean,
    presentedCards: Set<Pair<Int, String>>,
    onCardPresented: (Pair<Int, String>) -> Unit,
    canRewind: Boolean,
    onCardSend: ((String) -> Unit)?,
    onRewind: () -> Unit,
    onRewrite: (String) -> Unit,
    onResumeVideo: (String) -> Unit,
    onRetryInterrupted: (String) -> Unit
) {
    val context = LocalContext.current

    // ── 用户气泡（开场白占位符 seq=-1 时不渲染）──────────────────────
    val userPayload = (turnView.userEvent.payload as? TurnEventPayload.UserMessage)?.payload
    if (userPayload != null && !turnView.isOpening) {
        val userMsg = turnView.userMessage()
        if (userMsg != null) {
            MessageBubble(
                message = userMsg,
                character = character,
                allowsCardMarkup = false,
                liveDetails = null,
                liveStatus = null,
                preparedBlocks = null,
                batchLiveProse = false,
                pendingCard = null,
                isRevealingText = false,
                visibleSourceCount = null,
                followPendingCard = false,
                onCardPresented = {},
                canRewind = canRewind,
                onCardSend = null,
                onRewind = onRewind,
                onRewrite = {},
                onResumeVideo = {},
                onRetryInterrupted = {}
            )
        }
    }

    val details = liveDetails ?: remember(turnView.agentEvents) {
        rebuildChatResponseDetails(turnView.agentEvents).takeIf { it.hasSavedDetails }
    }
    val rows = remember(turnView.agentEvents, details) { turnView.processRows(details) }
    for (row in rows) key(row.key) {
        when (row) {
            is TurnProcessRow.Commentary -> {
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(row.text, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            is TurnProcessRow.Search -> Column(Modifier.padding(horizontal = 4.dp)) {
                SearchProcessDisclosure(row.group, row.group.isRunning || (row == rows.last() && liveStatus != null), onSearchExpand)
            }
            is TurnProcessRow.Activity -> Column(Modifier.padding(4.dp)) { MessageActivityRow(row.activity) }
        }
    }

    // ── 助手正式回复 ──────────────────────────────────────────────────
    val finalAnswer = turnView.finalAnswer
    if (finalAnswer != null) {
        val agentMsg = finalAnswer.toMessageEntity() ?: return
        val isCurrentTurn = finalAnswer.id.toString() == currentAssistantId
        MessageBubble(
            message = agentMsg,
            draftContent = {
                val answer = (finalAnswer.payload as? TurnEventPayload.AgentMessage)?.payload
                if (character == null && answer?.status == TurnMessageStatus.completed && answer.characterDraft != null) {
                    CharacterDraftWidget(answer.characterDraft, answer.createdCharacterId != null,
                        models, providers) { profile ->
                        onCreateCharacter(finalAnswer.id, profile)
                    }
                }
            },
            isOpening = turnView.isOpening,
            character = character,
            allowsCardMarkup = allowsCardMarkup,
            liveDetails = details,
            liveStatus = liveStatus,
            processRows = rows,
            preparedBlocks = if (isCurrentTurn) activeDisplayBlocks else null,
            batchLiveProse = isCurrentTurn && !presentationSkipped &&
                allowsCardMarkup && com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.enabled(context) &&
                android.animation.ValueAnimator.areAnimatorsEnabled(),
            pendingCard = if (isCurrentTurn) pendingCard else null,
            isRevealingText = playingReplay && isCurrentTurn,
            visibleSourceCount = revealedSources.takeIf { animateSourcePreview && isCurrentTurn },
            followPendingCard = followsLatest && !dragged,
            onCardPresented = onCardPresented,
            canRewind = canRewind,
            onCardSend = if (canRewind && allowsCardMarkup) onCardSend else null,
            onRewind = onRewind,
            onRewrite = { onRewrite(finalAnswer.id.toString()) },
            onResumeVideo = { onResumeVideo(finalAnswer.id) },
            onRetryInterrupted = { onRetryInterrupted(finalAnswer.id) }
        )
    }
}

@Composable
private fun CreatedMediaCard(media: CreatedMedia, conversationId: String, messageId: String) {
    val context = LocalContext.current
    val file = remember(media.id) { ImageAttachmentStore.createdFile(context, media, conversationId, messageId) }
    val url = if (file != null && file.isFile) Uri.fromFile(file) else media.remoteUrl?.let(Uri::parse)
    if (url == null) {
        Text(appText("创作文件暂时无法打开"))
        return
    }
    if (media.kind == CreatedMedia.Kind.IMAGE) {
        GeneratedImageCard(media, conversationId, messageId, url)
    } else {
        var playing by remember { mutableStateOf(false) }
        TextButton(onClick = { playing = true }) { Text(appText("播放视频")) }
        if (playing) {
            AppEditorSheet(onDismiss = { playing = false }) {
                AppEditorBar(
                    title = appText("生成的视频"), onCancel = null, onConfirm = { playing = false }, confirmLabel = appText("完成")
                )
                Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
                    AndroidView(
                        factory = { activity ->
                            VideoView(activity).apply {
                                val controls = MediaController(activity)
                                controls.setAnchorView(this)
                                setMediaController(controls)
                                setVideoURI(url)
                                setOnPreparedListener { start() }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { it.stopPlayback() }
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(
    message: MessageEntity,
    character: CharacterProfileEntity?,
    allowsCardMarkup: Boolean,
    liveDetails: ChatResponseDetails?,
    liveStatus: String?,
    preparedBlocks: List<MarkdownBlock>?,
    batchLiveProse: Boolean,
    pendingCard: Pair<Int, String>?,
    isRevealingText: Boolean,
    visibleSourceCount: Int?,
    followPendingCard: Boolean,
    onCardPresented: (Pair<Int, String>) -> Unit,
    canRewind: Boolean,
    onCardSend: ((String) -> Unit)?,
    onRewind: () -> Unit,
    onRewrite: () -> Unit,
    onResumeVideo: () -> Unit,
    isOpening: Boolean = false,
    processRows: List<TurnProcessRow> = emptyList(),
    onRetryInterrupted: () -> Unit = {},
    draftContent: (@Composable () -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val isUser = message.role == MessageEntity.ROLE_USER
    val isAssistant = message.role == MessageEntity.ROLE_ASSISTANT
    val isConversationReply = isAssistant && character == null
    val attachments = remember(message.imageAttachmentsJson) { message.imageAttachments }
    val storedDetails = remember(message.responseDetailsJson) { message.responseDetailsJson.asChatResponseDetails() }
    val details = liveDetails ?: storedDetails
    val hasSearchStatus = processRows.lastOrNull() is TurnProcessRow.Search ||
        processRows.any { it is TurnProcessRow.Search && it.group.isRunning }
    val includesSourceIndex = processRows.any { it is TurnProcessRow.Search && it.group.includesSourceIndex }
    val showSources = isAssistant && pendingCard == null && !isRevealingText && liveStatus == null
    val citedSources = remember(showSources, details, message.text, message.status) {
        if (showSources && message.status == MessageEntity.STATUS_COMPLETED) details?.citedSources(message.text).orEmpty()
        else emptyList()
    }
    val pacesLead = batchLiveProse && isAssistant && message.status == MessageEntity.STATUS_STREAMING &&
        !isRevealingText && preparedBlocks?.none { it is MarkdownBlock.OpenUI } == true
    var displayedLead by remember(message.id) { mutableStateOf("") }
    val latestLead by rememberUpdatedState(message.text)
    LaunchedEffect(message.text.isEmpty()) {
        if (message.text.isEmpty()) displayedLead = ""
    }
    LaunchedEffect(pacesLead, message.status) {
        while (pacesLead) {
            delay(REPLY_TEXT_INTERVAL_MS)
            if (displayedLead != latestLead) displayedLead = latestLead
        }
        if (message.status == MessageEntity.STATUS_PENDING) displayedLead = ""
    }
    val canRewrite = character != null && !isOpening && canRewind && message.canRewriteCharacterReply
    var showReplyActions by remember { mutableStateOf(false) }
    var selectingText by remember { mutableStateOf(false) }
    var confirmingRewind by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val lift by animateFloatAsState(
        if (isUser && showReplyActions && ValueAnimator.areAnimatorsEnabled()) 1.025f else 1f,
        animationSpec = tween(120), label = "message menu lift"
    )

    Row(
        modifier = Modifier.fillMaxWidth().padding(
            start = if (isUser) 48.dp else 0.dp,
            end = if (isUser || isConversationReply) 0.dp else if (character == null) 48.dp else 12.dp
        ),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.spacedBy(8.dp)
    ) {
        if (!isUser && character != null) {
            Box(Modifier.padding(top = 4.dp)) {
                CharacterAvatar(
                    character.name, character.avatar, 36.dp,
                    placeholderBackground = colors.primary.copy(alpha = 0.14f),
                    placeholderForeground = colors.primary
                )
            }
        }
        Surface(
            modifier = if (isUser || canRewrite) {
                Modifier.pointerInput(message.id) {
                    detectTapGestures(onLongPress = { showReplyActions = true })
                }.semantics {
                    onLongClick(label = appText("消息操作")) {
                        showReplyActions = true
                        true
                    }
                }.graphicsLayer { scaleX = lift; scaleY = lift }
            } else if (isConversationReply) Modifier.fillMaxWidth() else Modifier,
            shape = RoundedCornerShape(16.dp),
            color = if (character?.background != null) {
                if (isUser) colors.primaryContainer else colors.surfaceContainer
            } else if (isUser) colors.primary.copy(alpha = 0.16f)
            else if (isConversationReply) Color.Transparent else colors.outline.copy(alpha = 0.12f),
            contentColor = if (isUser && character?.background != null) colors.onPrimaryContainer else colors.onSurface
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(if (isConversationReply) 4.dp else 12.dp)
            ) {
                if (attachments.isNotEmpty()) {
                    MessageImageGrid(attachments = attachments)
                }

                if (details != null) {
                    // 长任务进度卡：有 ≥2 步骤时显示
                    val record = details.executionRecord
                    if (processRows.isEmpty() && record != null && record.steps.size >= 2) {
                        TurnProgressCard(record = record, liveStatus = liveStatus)
                    }
                    if (processRows.isEmpty()) {
                        MessageActivityTimeline(details, liveStatus,
                            showLivePreview = message.text.isEmpty() && liveStatus != null)
                    } else if (liveStatus != null && message.text.isEmpty() && !hasSearchStatus) {
                        MessageActivityTimeline(ChatResponseDetails(), liveStatus, showLivePreview = false)
                    }
                    details.media.forEach { result ->
                        key(result.id) { CreatedMediaCard(result, message.conversationId, message.id) }
                    }
                    if (details.videoTask != null && canRewind) {
                        TextButton(onClick = onResumeVideo) { Text(appText("查询视频结果")) }
                    }
                }

                val images = if (isAssistant) details?.webImages.orEmpty() else emptyList()
                val comparesImages = details?.imageComparison == true
                if (message.text.isEmpty() && images.isNotEmpty()) {
                    ChatImageGallery(images, comparison = comparesImages && images.size == 2)
                }

                if (visibleSourceCount != 0) citedSources.firstOrNull()?.let { lead ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(appText("关键来源", "Key Source"), style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant)
                        WebSourceLink(lead)
                    }
                }

                when {
                    message.text.isNotEmpty() -> MarkdownMessageText(
                        markdown = if (pacesLead) displayedLead else message.text,
                        widgetsEnabled = allowsCardMarkup && isAssistant,
                        isStreaming = isRevealingText || message.status == MessageEntity.STATUS_PENDING ||
                            message.status == MessageEntity.STATUS_STREAMING,
                        images = images,
                        comparesImages = comparesImages,
                        onCardSend = onCardSend,
                        preparedBlocks = preparedBlocks.takeUnless { pacesLead },
                        pendingCard = pendingCard,
                        followPendingCard = followPendingCard,
                        onCardPresented = onCardPresented,
                    )
                    message.status == MessageEntity.STATUS_FAILED -> {
                        Text(if (details?.visibleActivities?.any { it.kind == ActivityKind.CREATE_IMAGE || it.kind == ActivityKind.CREATE_VIDEO } == true) {
                            appText("创作未完成")
                        } else appText("请求未完成"), fontWeight = FontWeight.SemiBold)
                    }
                    details == null && !hasSearchStatus &&
                        (message.status == MessageEntity.STATUS_PENDING || message.status == MessageEntity.STATUS_STREAMING) -> {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }

                draftContent?.invoke()
                if (showSources && details != null && (citedSources.isNotEmpty() || (details.usedWebSearch && !includesSourceIndex))) {
                    MessageWebSources(details, message.status == MessageEntity.STATUS_COMPLETED, citedSources, visibleSourceCount)
                }

                when (message.status) {
                    MessageEntity.STATUS_FAILED -> {
                        val error = message.errorMessage.orEmpty().ifEmpty { appText("生成失败") }
                        val errorDisplay = if (error.length <= 90) error else "${error.take(90)}…"
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.WarningAmber, null, tint = colors.error, modifier = Modifier.size(13.dp))
                            Text(errorDisplay, style = MaterialTheme.typography.bodySmall, color = colors.error)
                        }
                    }
                    MessageEntity.STATUS_CANCELLED -> {
                        Text(appText("已停止"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    MessageEntity.STATUS_INTERRUPTED -> if (details?.videoTask == null) {
                        // 中断恢复按钮
                        TextButton(
                            onClick = onRetryInterrupted,
                            enabled = canRewind,
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                        ) {
                            Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(appText("任务中断，点击继续"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                if (!isUser && pendingCard == null && !isRevealingText && (message.text.isNotBlank() || canRewind)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        copyTextFor(message, allowsCardMarkup)?.let { CopyButton(text = it) }
                        if (!isOpening || canRewind) {
                            RewindButton(message, enabled = canRewind, isOpening = isOpening, onConfirm = onRewind)
                        }
                    }
                }
                DropdownMenu(expanded = (isUser || canRewrite) && showReplyActions, onDismissRequest = { showReplyActions = false }) {
                    if (isUser) {
                        copyTextFor(message, allowsCardMarkup)?.let { text ->
                            DropdownMenuItem(text = { Text(appText("复制")) }, onClick = {
                                clipboard.setText(AnnotatedString(text))
                                showReplyActions = false
                            })
                            DropdownMenuItem(text = { Text(appText("选择文字", "Select Text")) }, onClick = {
                                showReplyActions = false
                                selectingText = true
                            })
                        }
                        DropdownMenuItem(text = { Text(appText("回溯到这里")) }, enabled = canRewind, onClick = {
                            showReplyActions = false
                            confirmingRewind = true
                        })
                    } else {
                        DropdownMenuItem(text = { Text(appText("改写")) }, onClick = {
                            showReplyActions = false
                            onRewrite()
                        })
                    }
                }
                RewindConfirmation(message, confirmingRewind && canRewind, { confirmingRewind = false }, onRewind)
            }
        }
    }
    if (selectingText) MessageTextSelection(message.text) { selectingText = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageTextSelection(text: String, onDone: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDone) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(appText("选择文字", "Select Text"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDone) { Text(appText("完成")) }
            }
            SelectionContainer(Modifier.heightIn(min = 160.dp, max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun CharacterReplyDialog(initialText: String, onDismiss: () -> Unit, onSave: suspend (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initialText) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    AppEditorSheet(onDismiss = onDismiss, canDismiss = !saving) {
        AppEditorBar(
            title = appText("改写回复"),
            onCancel = onDismiss,
            canConfirm = !saving && text.isNotBlank(),
            canCancel = !saving,
            onConfirm = {
                saving = true
                scope.launch {
                    try {
                        onSave(text)
                        onDismiss()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        error = failure.message ?: appText("无法改写回复。")
                    } finally {
                        saving = false
                    }
                }
            }
        )
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            enabled = !saving,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            modifier = Modifier.fillMaxWidth().weight(1f).padding(16.dp)
                .semantics { contentDescription = appText("回复正文") }
        )
    }
    error?.let { message ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(appText("无法改写回复")) },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text(appText("好")) } }
        )
    }
}

@Composable
private fun SearchProcessDisclosure(group: SearchProcess, active: Boolean, onExpand: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ActivityDisclosure(
        title = group.title, icon = Icons.Default.Search, emphasis = colors.onSurfaceVariant,
        isActive = active, compact = true, onExpand = onExpand
    ) {
        Column(Modifier.padding(start = 22.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (query in group.queries) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(14.dp))
                    ActivityText(query)
                }
            }
            for (activity in group.activities) {
                if ((activity.kind == ActivityKind.FIND_IN_PAGE || activity.kind == ActivityKind.IMAGE_SEARCH) && activity.text.isNotEmpty()) {
                    ActivityText(appText(activity.text))
                }
                if (activity.errorCode != null) {
                    Text(appText(activity.errorCode), style = MaterialTheme.typography.bodySmall, color = colors.error)
                } else if (activity.state != ActivityState.COMPLETED && activity.state != ActivityState.RUNNING) {
                    ActivityText(appText(activity.displayState))
                }
                if (activity.state != ActivityState.COMPLETED) activity.page?.let { WebSourceLink(it) }
            }
            group.pages.forEachIndexed { index, source ->
                WebSourceLink(source, number = if (group.includesSourceIndex) index + 1 else null)
            }
        }
    }
}

@Composable
private fun MessageActivityTimeline(details: ChatResponseDetails, liveStatus: String?, showLivePreview: Boolean) {
    val colors = MaterialTheme.colorScheme
    val activities = details.visibleActivities
    val staged = showLivePreview && ValueAnimator.areAnimatorsEnabled()
    var revealedIds by remember { mutableStateOf(emptySet<String>()) }
    val visible = if (showLivePreview) activities.filter { !staged || it.id in revealedIds }.takeLast(3) else activities
    LaunchedEffect(staged, activities.map { it.id }) {
        if (staged) for (activity in activities) {
            if (activity.id in revealedIds) continue
            delay(125)
            revealedIds = revealedIds + activity.id
        }
    }
    if (activities.isNotEmpty()) {
        val timelineColor = colors.onSurfaceVariant.copy(alpha = 0.22f)
        ActivityDisclosure(
            title = appText("执行过程"),
            subtitle = liveStatus?.let { appText(it) } ?: details.activitySummary,
            icon = Icons.AutoMirrored.Filled.List,
            emphasis = colors.onSurfaceVariant,
            isActive = liveStatus != null,
            openByDefault = showLivePreview,
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.drawBehind {
                    val x = 1.dp.toPx() / 2
                    drawLine(timelineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                }.padding(start = 12.dp)
            ) {
                for (activity in visible) {
                    key(activity.id) {
                        if (staged) {
                            var entered by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) { withFrameNanos { entered = true } }
                            AnimatedVisibility(entered, enter = fadeIn(tween(180)) +
                                expandVertically(tween(160), expandFrom = Alignment.Top)) {
                                MessageActivityRow(activity)
                            }
                        } else MessageActivityRow(activity)
                    }
                }
            }
        }
    } else if (liveStatus != null) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 32.dp)) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(8.dp))
            Text(appText(liveStatus), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun MessageActivityRow(activity: ChatActivity) {
    val icon = when (activity.kind) {
        ActivityKind.THINKING -> Icons.Outlined.Sms
        ActivityKind.READ_PAGE, ActivityKind.FETCH_PAGE -> Icons.AutoMirrored.Filled.Article
        ActivityKind.CONTEXT_TRIM -> Icons.Default.UnfoldLess
        ActivityKind.SEARCH -> Icons.Default.Search
        ActivityKind.IMAGE_SEARCH -> Icons.Outlined.Collections
        ActivityKind.FIND_IN_PAGE -> Icons.Default.FindInPage
        ActivityKind.WEB, ActivityKind.RESEARCH -> Icons.Default.Language
        ActivityKind.IMAGE, ActivityKind.CREATE_IMAGE, ActivityKind.CREATE_VIDEO -> Icons.Outlined.Image
    }
    val detail = listOfNotNull(
        activity.displayState.takeUnless { activity.kind == ActivityKind.CONTEXT_TRIM }?.let { appText(it) },
        activity.preview,
        activity.results.takeIf { it.isNotEmpty() }?.let { appText("${it.size} 条结果", "${it.size} results") }
    ).joinToString(" · ")
    val colors = MaterialTheme.colorScheme
    val emphasis = if (activity.state == ActivityState.FAILED) colors.error else colors.onSurface
    if (activity.hasDetails) {
        ActivityDisclosure(appText(activity.title), detail, icon, emphasis) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = 20.dp, bottom = 4.dp)
            ) {
                if (activity.text.isNotEmpty()) ActivityText(activity.text)
                for (query in activity.queries) ActivityText(query)
                activity.page?.let { WebSourceLink(it, showsFullUrl = activity.kind == ActivityKind.FETCH_PAGE) }
                for (source in activity.results) WebSourceLink(source)
                activity.errorCode?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.heightIn(min = 44.dp)
        ) {
            Icon(icon, contentDescription = null, tint = emphasis, modifier = Modifier.size(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(appText(activity.title), style = MaterialTheme.typography.bodySmall, color = emphasis)
                Text(detail, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ActivityText(text: String) {
    SelectionContainer {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ActivityDisclosure(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    emphasis: Color = MaterialTheme.colorScheme.onSurface,
    isActive: Boolean = false,
    openByDefault: Boolean = false,
    compact: Boolean = false,
    onExpand: () -> Unit = {},
    content: @Composable () -> Unit
) {
    var expansionOverride by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val expanded = expansionOverride ?: openByDefault
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button) {
                    if (!expanded) onExpand()
                    expansionOverride = !expanded
                }
                .semantics { stateDescription = if (expanded) appText("已展开") else appText("已收起") }
                .padding(vertical = 2.dp)
                .heightIn(min = 44.dp)
        ) {
            if (isActive) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = emphasis)
            } else if (icon != null) {
                Icon(icon, contentDescription = null, tint = emphasis, modifier = Modifier.size(16.dp))
            }
            Column(
                modifier = Modifier.weight(1f, fill = !compact),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(title, style = MaterialTheme.typography.bodySmall, color = emphasis)
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle, maxLines = 2,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Icon(
                if (expanded) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = emphasis,
                modifier = Modifier.size(15.dp)
            )
        }
        if (expanded) content()
    }
}

@Composable
private fun MessageWebSources(details: ChatResponseDetails, isComplete: Boolean, citedSources: List<ChatWebSource>, visibleCount: Int?) {
    val sources = details.referenceSources
    val preview = citedSources.take(WEB_SOURCE_PREVIEW_LIMIT)
    val colors = MaterialTheme.colorScheme
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 6.dp)
    ) {
        val title = when {
            sources.isNotEmpty() -> appText("来源（${sources.size}）", "Sources (${sources.size})")
            isComplete -> appText("搜索未返回可用来源")
            else -> appText("联网搜索")
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(Icons.Default.Language, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(13.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                color = colors.onSurfaceVariant
            )
        }
        preview.drop(1).forEachIndexed { index, source ->
            key(source.url) {
                if (visibleCount == null) {
                    WebSourceLink(source)
                } else {
                    AnimatedVisibility(
                        visible = index + 1 < visibleCount,
                        enter = fadeIn(tween(145)) +
                            scaleIn(webSourceScale, WEB_SOURCE_INITIAL_SCALE) +
                            expandVertically(tween(175), expandFrom = Alignment.Top, clip = false),
                    ) {
                        WebSourceLink(source)
                    }
                }
            }
        }
        if ((visibleCount ?: preview.size) >= preview.size &&
            (details.queries.isNotEmpty() || sources.isNotEmpty())) {
            ActivityDisclosure(title = appText("搜索详情")) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    if (details.queries.isNotEmpty()) {
                        Text(appText("搜索关键词"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        for (query in details.queries) ActivityText(query)
                    }
                    sources.forEachIndexed { index, source -> WebSourceLink(source, number = index + 1) }
                }
            }
        }
    }
}

@Composable
private fun WebSourceLink(source: ChatWebSource, showsFullUrl: Boolean = false, number: Int? = null) {
    val uriHandler = LocalUriHandler.current
    val uri = remember(source.url) { Uri.parse(source.url) }
    val host = uri.host ?: return
    if (uri.scheme?.lowercase() !in listOf("http", "https")) return
    val title = source.title?.takeIf { it.isNotBlank() } ?: host
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.clickable(role = Role.Button) {
            runCatching { uriHandler.openUri(source.url) }
        }
    ) {
        Text(
            if (number == null) title else "$number. $title",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = if (showsFullUrl) source.url else if (source.cited) appText("已引用 · $host", "Cited · $host") else host,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 复制按钮（对应 iOS MessageBubble 的复制按钮）：
 * 点击复制到系统剪贴板，图标翻转为对勾 1.2 秒作为成功反馈。
 */
@Composable
private fun CopyButton(text: String) {
    val clipboard = LocalClipboardManager.current
    var didCopy by remember { mutableStateOf(false) }

    LaunchedEffect(didCopy) {
        if (didCopy) {
            kotlinx.coroutines.delay(1_200)
            didCopy = false
        }
    }

    IconButton(
        onClick = {
            clipboard.setText(AnnotatedString(text))
            didCopy = true
        },
        modifier = Modifier.size(24.dp)
    ) {
        Icon(
            imageVector = if (didCopy) Icons.Default.Check else Icons.Default.ContentCopy,
            contentDescription = if (didCopy) appText("已复制") else appText("复制消息"),
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(14.dp)
        )
    }
}

@Composable
private fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    attachments: List<DraftImageAttachment>,
    onRemoveAttachment: (String) -> Unit,
    isBusy: Boolean,
    stopLabel: String,
    onShowCapabilities: () -> Unit,
    onOpenCamera: () -> Unit,
    onOpenGallery: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val canSend = draft.isNotBlank() || attachments.isNotEmpty()
    val controlTint = colors.onSurface.copy(alpha = if (isBusy) 0.38f else 1f)
    var showingOptions by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(23.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.outline.copy(alpha = 0.18f)),
        shadowElevation = 4.dp
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            if (attachments.isNotEmpty()) {
                DraftImageStrip(attachments = attachments, onRemove = onRemoveAttachment)
            }

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box {
                    IconButton(onClick = { showingOptions = true }, enabled = !isBusy, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Add, appText("附件和工具", "Attachments and Tools"), tint = controlTint)
                    }
                    ChatPopupMenu(showingOptions && !isBusy, { showingOptions = false }, Modifier) {
                        DropdownMenuItem(text = { Text(appText("拍照上传")) }, leadingIcon = {
                            Icon(Icons.Outlined.PhotoCamera, null)
                        }, onClick = { showingOptions = false; onOpenCamera() })
                        DropdownMenuItem(text = { Text(appText("从相册选择图片")) }, leadingIcon = {
                            Icon(Icons.Outlined.Image, null)
                        }, onClick = { showingOptions = false; onOpenGallery() })
                        DropdownMenuItem(text = { Text(appText("工具", "Tools")) }, leadingIcon = {
                            Icon(Icons.Outlined.AutoAwesome, null)
                        }, onClick = { showingOptions = false; onShowCapabilities() })
                    }
                }

                BasicTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    enabled = !isBusy,
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = controlTint),
                    cursorBrush = SolidColor(colors.primary),
                    modifier = Modifier.weight(1f).padding(vertical = 7.dp),
                    decorationBox = { innerTextField ->
                        Box {
                            if (draft.isEmpty()) {
                                Text(
                                    appText("发消息…"),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colors.onSurfaceVariant.copy(alpha = 0.40f)
                                )
                            }
                            innerTextField()
                        }
                    }
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (isBusy || canSend) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.14f)
                        )
                        .clickable(
                            enabled = isBusy || canSend,
                            role = Role.Button,
                            onClick = if (isBusy) onStop else onSend
                        )
                ) {
                    Icon(
                        if (isBusy) Icons.Default.Stop else Icons.Default.ArrowUpward,
                        contentDescription = if (isBusy) stopLabel else appText("发送"),
                        tint = colors.surface,
                        modifier = Modifier.size(if (isBusy) 18.dp else 20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatToolsSheet(
    tools: ChatToolAvailability?,
    onDismiss: () -> Unit,
    onConfigure: (CreatedMedia.Kind?) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(appText("工具", "Tools"), style = MaterialTheme.typography.titleLarge)
            if (tools == null) CircularProgressIndicator(Modifier.padding(top = 16.dp).size(24.dp))
            else {
                ChatToolRow(appText("网页读取", "Read Pages"), appText("发送链接即可", "Send a link"))
                ChatToolRow(appText("联网搜索", "Web Search"), if (tools.search) appText("可用", "Available") else null) { onConfigure(null) }
                ChatToolRow(appText("生图", "Image Generation"), if (tools.image) appText("可用", "Available") else null) { onConfigure(CreatedMedia.Kind.IMAGE) }
                ChatToolRow(appText("视频", "Video Generation"), if (tools.video) appText("可用", "Available") else null) { onConfigure(CreatedMedia.Kind.VIDEO) }
            }
        }
    }
}

@Composable
private fun ChatToolRow(title: String, status: String?, onConfigure: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        if (status == null) TextButton(onClick = onConfigure) { Text(appText("去配置", "Set Up")) }
        else Text(status, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * 模型选择菜单（对应 iOS modelSelectionMenu）：
 * 对话模型切换 + 视觉辅助模型选择（主模型不支持视觉且存在视觉模型时展示）
 */
@Composable
private fun ModelSelectionMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    uiState: ChatUiState,
    onSelectModel: (ModelProfileEntity) -> Unit,
    onSelectVisionModel: (ModelProfileEntity?) -> Unit
) {
    val conversation = uiState.conversation
    val currentModelSupportsVision = uiState.model?.hasVisionCapability() == true
    val visionModels = uiState.availableModels.filter { it.hasVisionCapability() }

    fun providerName(model: ModelProfileEntity): String =
        uiState.availableProviders.firstOrNull { it.id == model.providerId }?.name ?: appText("未知服务商")

    ChatPopupMenu(expanded, onDismiss, Modifier.widthIn(min = 200.dp, max = 252.dp)) {
        Text(
            text = appText("对话模型"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
        uiState.availableModels.forEach { model ->
            val selected = conversation?.modelProfileId == model.id
            DropdownMenuItem(
                text = { Text("${providerName(model)} · ${model.displayName}") },
                leadingIcon = {
                    Icon(
                        imageVector = if (selected) {
                            Icons.Filled.CheckCircle
                        } else {
                            Icons.Outlined.Circle
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onSelectModel(model) }
            )
        }

        if (!currentModelSupportsVision && visionModels.isNotEmpty()) {
            Text(
                text = appText("视觉辅助模型"),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            )

            val autoSelected = conversation?.visionModelProfileId == null
            DropdownMenuItem(
                text = { Text(appText("自动选择")) },
                leadingIcon = {
                    Icon(
                        imageVector = if (autoSelected) {
                            Icons.Filled.CheckCircle
                        } else {
                            Icons.Outlined.Circle
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                },
                onClick = { onSelectVisionModel(null) }
            )

            visionModels.forEach { model ->
                val selected = conversation?.visionModelProfileId == model.id
                DropdownMenuItem(
                    text = { Text("${providerName(model)} · ${model.displayName}") },
                    leadingIcon = {
                        Icon(
                            imageVector = if (selected) {
                                Icons.Filled.CheckCircle
                            } else {
                                Icons.Outlined.Circle
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    onClick = { onSelectVisionModel(model) }
                )
            }
        }
    }
}

@Composable
private fun ChatPopupMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    MaterialTheme(shapes = MaterialTheme.shapes.copy(extraSmall = RoundedCornerShape(24.dp))) {
        DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = modifier, content = content)
    }
}

@Composable
private fun RewindButton(message: MessageEntity, enabled: Boolean, isOpening: Boolean, onConfirm: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var isConfirmationOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { isConfirmationOpen = true },
            enabled = enabled,
            modifier = Modifier.size(24.dp)
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Undo,
                contentDescription = appText("回溯到这条消息"),
                tint = colors.outline.copy(alpha = if (enabled) 1f else 0.38f),
                modifier = Modifier.size(14.dp)
            )
        }
        RewindConfirmation(message, isConfirmationOpen && enabled, { isConfirmationOpen = false }, onConfirm, isOpening)
    }
}

@Composable
private fun RewindConfirmation(
    message: MessageEntity,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    isOpening: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    ChatPopupMenu(expanded, onDismiss, Modifier.width(240.dp)) {
            Text(
                text = if (isOpening) {
                    appText("将保留开场白，删除之后的所有消息，并将第一条用户消息的文字和图片放回输入框。")
                } else getRewindDescription(message),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 26.dp, vertical = 12.dp)
            )
            TextButton(
                onClick = {
                    onDismiss()
                    onConfirm()
                },
                colors = ButtonDefaults.textButtonColors(
                    containerColor = colors.secondaryContainer,
                    contentColor = colors.error
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Text(appText("回溯到这里"), style = MaterialTheme.typography.bodyLarge)
            }
    }
}

/**
 * 生成回溯描述文字（对应 iOS rewindDescription）
 */
private fun getRewindDescription(message: MessageEntity): String {
    return when {
        message.role == MessageEntity.ROLE_USER -> {
            appText("将删除这条用户消息及其后的内容，并将文字和图片放回输入框。")
        }
        message.role == MessageEntity.ROLE_ASSISTANT &&
            (message.status == MessageEntity.STATUS_FAILED ||
             message.status == MessageEntity.STATUS_CANCELLED ||
             message.status == MessageEntity.STATUS_PENDING) -> {
            appText("将删除这条未完成的助手消息，以及它之后的所有消息。")
        }
        else -> {
            appText("将保留这条助手答复，并将下一条用户消息的文字和图片放回输入框。")
        }
    }
}

/**
 * 长任务进度卡。读取 TurnExecutionRecord.steps 渲染步骤列表，
 * 在创作类任务（≥2 步）时显示。原生 Compose 组件，不经过 OpenUI 管线。
 */
@Composable
private fun TurnProgressCard(record: com.xhyyxl.paperbutterfly.domain.TurnExecutionRecord, liveStatus: String?) {
    val isActive = record.phase != com.xhyyxl.paperbutterfly.domain.TurnPhase.FINISHED
    androidx.compose.foundation.layout.Column(
        modifier = androidx.compose.ui.Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
            .padding(10.dp)
    ) {
        // 标题行
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            if (isActive) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = androidx.compose.ui.Modifier.size(12.dp),
                    strokeWidth = 1.5.dp
                )
                Spacer(modifier = androidx.compose.ui.Modifier.width(6.dp))
            } else {
                Text("✓", style = MaterialTheme.typography.labelSmall.copy(color = androidx.compose.ui.graphics.Color(0xFF34A853)))
                Spacer(modifier = androidx.compose.ui.Modifier.width(6.dp))
            }
            Text(
                text = if (isActive) liveStatus?.let { appText(it) } ?: appText("正在执行任务…") else appText("任务完成"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = androidx.compose.ui.Modifier.height(6.dp))
        // 步骤列表
        record.steps.forEach { step ->
            TurnProgressStepRow(step)
            Spacer(modifier = androidx.compose.ui.Modifier.height(3.dp))
        }
        // 完成摘要
        if (!isActive) {
            val firstStart = record.steps.mapNotNull { it.startedAt }.minOrNull()
            val lastComplete = record.steps.mapNotNull { it.completedAt }.maxOrNull()
            if (firstStart != null && lastComplete != null) {
                val seconds = ((lastComplete - firstStart) / 1000).toInt()
                val labels = record.steps.filter { it.status == com.xhyyxl.paperbutterfly.domain.StepStatus.COMPLETED }
                    .mapNotNull { it.displayLabel }.take(3).joinToString(" · ")
                if (labels.isNotEmpty()) {
                    Text(
                        text = if (seconds > 0) "$labels，共 ${seconds}s" else labels,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    )
                }
            }
        }
    }
}

@Composable
private fun TurnProgressStepRow(step: com.xhyyxl.paperbutterfly.domain.StepRecord) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        when (step.status) {
            com.xhyyxl.paperbutterfly.domain.StepStatus.COMPLETED ->
                Text("✓", style = MaterialTheme.typography.labelSmall.copy(color = androidx.compose.ui.graphics.Color(0xFF34A853)))
            com.xhyyxl.paperbutterfly.domain.StepStatus.FAILED ->
                Text("✗", style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.error))
            com.xhyyxl.paperbutterfly.domain.StepStatus.RUNNING ->
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = androidx.compose.ui.Modifier.size(10.dp), strokeWidth = 1.dp)
            com.xhyyxl.paperbutterfly.domain.StepStatus.PENDING ->
                Text("○", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
        }
        Spacer(modifier = androidx.compose.ui.Modifier.width(6.dp))
        Text(
            text = step.title,
            style = MaterialTheme.typography.labelSmall,
            color = if (step.status == com.xhyyxl.paperbutterfly.domain.StepStatus.PENDING)
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = androidx.compose.ui.Modifier.weight(1f)
        )
        val start = step.startedAt
        val end = step.completedAt
        if (step.status == com.xhyyxl.paperbutterfly.domain.StepStatus.COMPLETED && start != null && end != null) {
            val secs = (end - start) / 1000f
            if (secs >= 1f) {
                Text(
                    text = String.format("%.1fs", secs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                )
            }
        }
    }
}
