package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.animation.core.animate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationSearchResult
import com.xhyyxl.paperbutterfly.ui.navigation.LocalTabBarPadding
import com.xhyyxl.paperbutterfly.ui.theme.AppToolbarButton
import com.xhyyxl.paperbutterfly.ui.theme.NewConversationIcon
import com.xhyyxl.paperbutterfly.ui.theme.ServerRackIcon
import com.xhyyxl.paperbutterfly.ui.util.RelativeTimeFormatter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ConversationListScreen(
    onOpenConversation: (String, String?) -> Unit,
    onOpenMatches: (ConversationSearchResult, String) -> Unit,
    onNewConversation: (String) -> Unit,
    onConfigureModel: () -> Unit
) {
    val application = LocalContext.current.applicationContext as PaperButterflyApplication
    val viewModel: ConversationListViewModel = viewModel(
        factory = ConversationListViewModel.factory(application)
    )
    val uiState by viewModel.uiState.collectAsState()
    val search = rememberConversationSearch(application.conversationRepository, characters = false)
    val focus = LocalFocusManager.current
    val searchResults = search.results.orEmpty().associateBy { it.targetId }
    val rows = if (search.query.isEmpty()) uiState.conversations else {
        val byId = uiState.conversations.associateBy { it.id }
        search.results.orEmpty().mapNotNull { byId[it.targetId] }
    }
    val listState = rememberLazyListState()
    val showsList = rows.isNotEmpty()
    LaunchedEffect(search.query) { if (search.query.isNotEmpty()) listState.scrollToItem(0) }
    val showsCompactTitle by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 }
    }
    var conversationToRename by rememberSaveable { mutableStateOf<String?>(null) }
    var openSwipeRow by remember { mutableStateOf<String?>(null) }

    val pageColor = if (showsList) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surface
    Surface(color = pageColor) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                .padding(bottom = LocalTabBarPadding.current)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                contentAlignment = Alignment.Center
            ) {
                if (showsList && showsCompactTitle) {
                    Text(appText("纸蝴蝶", "PaperButterfly"), style = MaterialTheme.typography.titleMedium)
                }
                AppToolbarButton(
                    icon = NewConversationIcon,
                    label = appText("新对话"),
                    onClick = { uiState.defaultModel?.let { onNewConversation(it.id) } },
                    enabled = uiState.defaultModel != null,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp)
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().testTag("chat.search.list"),
                state = listState,
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                conversationSearchHeader(search, empty = !showsList, grouped = showsList, title = { ConversationListTitle() }) {
                    when {
                        search.query.isNotEmpty() -> ConversationSearchFeedback(search)
                        uiState.isLoading -> CircularProgressIndicator(Modifier.size(26.dp))
                        !uiState.hasModels -> ChatEmptyState(
                            icon = ServerRackIcon,
                            title = appText("尚未配置模型"),
                            description = appText("添加服务商并选择模型，即可开始对话。", "Add a provider and choose a model to start chatting."),
                            action = {
                                Button(onClick = onConfigureModel) {
                                    Text(appText("配置聊天模型", "Set Up a Chat Model"))
                                }
                            }
                        )
                        else -> ChatEmptyState(
                            icon = Icons.Outlined.ChatBubbleOutline,
                            title = appText("还没有对话"),
                            description = appText("点击右上角按钮开始新对话。")
                        )
                    }
                }
                itemsIndexed(rows, key = { _, conversation -> conversation.id }) { index, conversation ->
                    ConversationRow(
                        conversation = conversation,
                        isFirst = index == 0,
                        isLast = index == rows.lastIndex,
                        searchResult = searchResults[conversation.id],
                        mayRemainOpen = openSwipeRow == conversation.id,
                        onSwipeOpened = { openSwipeRow = conversation.id },
                        onClick = {
                            focus.clearFocus()
                            val match = searchResults[conversation.id]
                            if (match != null && match.matchCount > 1) onOpenMatches(match, search.query)
                            else onOpenConversation(conversation.id, match?.messageId)
                        },
                        onRename = { conversationToRename = conversation.id },
                        onDelete = { viewModel.deleteConversation(conversation) }
                    )
                }
            }
        }
    }

    uiState.errorMessage?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text(appText("操作失败")) },
            text = { Text(error) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(appText("好")) } }
        )
    }

    uiState.conversations.firstOrNull { it.id == conversationToRename }?.let { conversation ->
        ConversationTitleSheet(
            initialTitle = conversation.title,
            onSave = { viewModel.renameConversation(conversation.id, it) },
            onDismiss = { conversationToRename = null }
        )
    }
}

@Composable
private fun ConversationListTitle() {
    Text(
        text = appText("纸蝴蝶", "PaperButterfly"),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp).semantics { heading() },
        style = MaterialTheme.typography.headlineLarge
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(
    conversation: ConversationEntity,
    isFirst: Boolean,
    isLast: Boolean,
    searchResult: ConversationSearchResult?,
    mayRemainOpen: Boolean,
    onSwipeOpened: () -> Unit,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var showsMenu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val reverseDirection = LocalLayoutDirection.current == LayoutDirection.Rtl
    val actionWidth = 76.dp
    val actionWidthPx = with(density) { actionWidth.toPx() }
    val swipe = remember(actionWidthPx) { ConversationSwipeState(actionWidthPx) }
    val offset = swipe.offset

    LaunchedEffect(mayRemainOpen) {
        if (!mayRemainOpen && swipe.offset != 0f) {
            swipe.close()
        }
    }

    val groupShape = RoundedCornerShape(
        topStart = if (isFirst) 24.dp else 0.dp,
        topEnd = if (isFirst) 24.dp else 0.dp,
        bottomStart = if (isLast) 24.dp else 0.dp,
        bottomEnd = if (isLast) 24.dp else 0.dp
    )
    Box(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).clip(groupShape)
            .onSizeChanged { swipe.updateWidth(it.width) }
            .draggable(
                state = swipe.dragState,
                orientation = Orientation.Horizontal,
                reverseDirection = reverseDirection,
                onDragStarted = { onSwipeOpened() },
                onDragStopped = {
                    if (swipe.settle()) {
                        onDelete()
                        swipe.close()
                    }
                }
            )
    ) {
        if (offset > 0f) {
            Box(Modifier.matchParentSize()) {
                SwipeAction(
                    title = appText("改名"),
                    icon = Icons.Outlined.Edit,
                    background = MaterialTheme.colorScheme.primary,
                    foreground = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.CenterStart).width(actionWidth),
                    onClick = {
                        scope.launch { swipe.close() }
                        onRename()
                    }
                )
            }
        } else if (offset < 0f) {
            Box(Modifier.matchParentSize()) {
                SwipeAction(
                    title = appText("删除"),
                    icon = Icons.Outlined.DeleteOutline,
                    background = MaterialTheme.colorScheme.error,
                    foreground = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.align(Alignment.CenterEnd)
                        .width(maxOf(actionWidth, with(density) { (-offset).toDp() })),
                    onClick = {
                        scope.launch { swipe.close() }
                        onDelete()
                    }
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().offset { IntOffset(offset.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(appText("修改标题")) {
                            onRename()
                            true
                        },
                        CustomAccessibilityAction(appText("删除")) {
                            onDelete()
                            true
                        }
                    )
                }
                .combinedClickable(
                    onLongClickLabel = appText("修改标题"),
                    onLongClick = { showsMenu = true },
                    onClick = {
                        if (offset == 0f) onClick()
                        else scope.launch { swipe.close() }
                    }
                )
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (searchResult != null) {
                    ConversationSearchRowText(searchResult, Modifier.weight(1f))
                } else Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (conversation.title == "新对话") appText("新对话") else conversation.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = RelativeTimeFormatter.format(conversation.updatedAt),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
            if (!isLast) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }

        DropdownMenu(expanded = showsMenu, onDismissRequest = { showsMenu = false }) {
            DropdownMenuItem(
                text = { Text(appText("修改标题")) },
                trailingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                onClick = {
                    showsMenu = false
                    scope.launch { swipe.close() }
                    onRename()
                }
            )
        }
    }
}

private class ConversationSwipeState(private val revealWidth: Float) {
    private var rowWidth = 0f
    private val actionWidth get() = minOf(revealWidth, rowWidth)

    var offset by mutableFloatStateOf(0f)
        private set

    val dragState = DraggableState { delta ->
        offset = (offset + delta).coerceIn(-rowWidth, actionWidth)
    }

    fun updateWidth(width: Int) {
        rowWidth = width.toFloat()
        offset = offset.coerceIn(-rowWidth, actionWidth)
    }

    suspend fun settle(): Boolean {
        val shouldDelete = rowWidth > 0f && offset <= -rowWidth * 0.6f
        val target = when {
            shouldDelete -> -rowWidth
            offset < -actionWidth / 2f -> -actionWidth
            offset > actionWidth / 2f -> actionWidth
            else -> 0f
        }
        animateTo(target)
        return shouldDelete
    }

    suspend fun close() = animateTo(0f)

    private suspend fun animateTo(target: Float) {
        dragState.drag {
            animate(initialValue = offset, targetValue = target) { value, _ ->
                dragBy(value - offset)
            }
        }
    }
}

@Composable
private fun SwipeAction(
    title: String,
    icon: ImageVector,
    background: Color,
    foreground: Color,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier.fillMaxSize().background(background).clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = foreground, modifier = Modifier.size(21.dp))
        Text(title, style = MaterialTheme.typography.bodySmall, color = foreground)
    }
}
