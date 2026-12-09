package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.localization.appText
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xhyyxl.paperbutterfly.PaperButterflyApplication
import com.xhyyxl.paperbutterfly.data.repository.ConversationMessageMatch
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.ConversationSearchResult
import com.xhyyxl.paperbutterfly.data.repository.SearchSnippet
import com.xhyyxl.paperbutterfly.data.repository.normalizeSearchQuery
import com.xhyyxl.paperbutterfly.ui.characters.CharacterAvatar
import com.xhyyxl.paperbutterfly.ui.util.RelativeTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

internal class ConversationSearchUi(
    val text: String,
    val query: String,
    val onTextChange: (String) -> Unit,
    val results: List<ConversationSearchResult>?,
    val failed: Boolean
)

internal class ConversationSearchViewModel(private val savedState: SavedStateHandle) : ViewModel() {
    var text: String by mutableStateOf(savedState.get<String>("searchText").orEmpty())
        private set
    var query: String? by mutableStateOf(null)
    var results: List<ConversationSearchResult>? by mutableStateOf(null)
    var failed by mutableStateOf(false)

    fun updateText(text: String) {
        begin(normalizeSearchQuery(text))
        this.text = text
        savedState["searchText"] = text
    }

    fun begin(query: String) {
        if (this.query == query) return
        this.query = query
        results = null
        failed = false
    }
}

@Composable
internal fun rememberConversationSearch(
    repository: ConversationRepository,
    characters: Boolean
): ConversationSearchUi {
    val owner: ConversationSearchViewModel = viewModel()
    val text = owner.text
    val query = normalizeSearchQuery(text)
    LaunchedEffect(repository, characters, query) {
        owner.begin(query)
        if (query.isEmpty()) return@LaunchedEffect
        if (owner.results == null) delay(300)
        try {
            repository.searchConversations(query, characters).collect {
                if (owner.query == query) {
                    owner.results = it
                    owner.failed = false
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (owner.query == query) owner.failed = true
        }
    }
    return ConversationSearchUi(
        text, query,
        onTextChange = owner::updateText,
        results = owner.results.takeIf { owner.query == query },
        failed = owner.query == query && owner.failed
    )
}

@Composable
internal fun ConversationSearchBar(search: ConversationSearchUi, background: Color) {
    var focused by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicTextField(
            value = search.text,
            onValueChange = search.onTextChange,
            modifier = Modifier.weight(1f).testTag("chat.search").onFocusChanged { focused = it.isFocused },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 44.dp)
                        .background(background, RoundedCornerShape(12.dp))
                        .padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Search, null, tint = colors.onSurfaceVariant, modifier = Modifier.size(19.dp))
                    Box(Modifier.weight(1f).padding(start = 8.dp, end = 8.dp)) {
                        if (search.text.isEmpty()) Text(appText("搜索"), color = colors.onSurfaceVariant)
                        input()
                    }
                    if (search.text.isNotEmpty()) {
                        IconButton(onClick = { search.onTextChange("") }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Default.Close, appText("清除搜索"), modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }
        )
        if (focused) TextButton(onClick = {
            search.onTextChange("")
            focus.clearFocus()
        }) { Text(appText("取消")) }
    }
}

@Composable
internal fun ConversationSearchFeedback(search: ConversationSearchUi, characters: Boolean = false) {
    when {
        search.failed -> Text(appText("搜索失败，请重试"))
        search.results == null -> CircularProgressIndicator(Modifier.size(26.dp))
        search.results.isEmpty() -> Text(if (characters) appText("没有找到相关角色") else appText("没有找到相关对话"))
    }
}

internal fun LazyListScope.conversationSearchHeader(
    search: ConversationSearchUi,
    empty: Boolean,
    grouped: Boolean = false,
    title: @Composable () -> Unit,
    feedback: @Composable () -> Unit
) {
    item(key = "chat.search.header") {
        Column(if (empty) Modifier.fillParentMaxHeight() else Modifier) {
            title()
            val colors = MaterialTheme.colorScheme
            val background = if (grouped && colors.surface != colors.background) colors.surface else colors.surfaceContainer
            ConversationSearchBar(search, background)
            if (empty) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    feedback()
                }
            }
        }
    }
}

@Composable
internal fun ConversationSearchRowText(result: ConversationSearchResult, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(result.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.width(8.dp))
            Text(RelativeTimeFormatter.format(result.time), style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant)
        }
        result.snippet?.let { snippet ->
            SearchSnippetText(snippet)
        }
        if (result.matchCount > 1) {
            val matchColor = searchMatchColor()
            Text(buildAnnotatedString {
                append(appText("共 ", ""))
                withStyle(SpanStyle(color = matchColor, fontWeight = FontWeight.Bold)) {
                    append(result.matchCount.toString())
                }
                append(appText(" 条相关聊天记录", " matching messages"))
            }, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun searchMatchColor(): Color = if (MaterialTheme.colorScheme.surface.luminance() < 0.25f) {
    Color(0xFF7CB8FF)
} else {
    Color(0xFF005FCC)
}

@Composable
private fun SearchSnippetText(snippet: SearchSnippet, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val matchColor = searchMatchColor()
    Text(
        buildAnnotatedString {
            append(snippet.text.substring(0, snippet.highlightStart))
            withStyle(SpanStyle(color = matchColor, fontWeight = FontWeight.SemiBold)) {
                append(snippet.text.substring(snippet.highlightStart, snippet.highlightEnd))
            }
            append(snippet.text.substring(snippet.highlightEnd))
        },
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
internal fun ConversationSearchMatchesScreen(
    targetId: String,
    title: String,
    query: String,
    characters: Boolean,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onOpen: (String, String?) -> Unit
) {
    val app = LocalContext.current.applicationContext as PaperButterflyApplication
    val avatar = if (characters) {
        val profile by remember(app, targetId) { app.conversationRepository.getCharacterFlow(targetId) }.collectAsState(null)
        profile?.avatar
    } else null
    var matches by remember(targetId, query, characters) { mutableStateOf<List<ConversationMessageMatch>?>(null) }
    var failed by remember(targetId, query, characters) { mutableStateOf(false) }
    LaunchedEffect(app, targetId, query, characters) {
        try {
            app.conversationRepository.searchMessages(query, targetId, characters).collect { loaded ->
                matches = loaded
                failed = false
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        }
    }

    val colors = MaterialTheme.colorScheme
    Scaffold(containerColor = colors.surface,
        topBar = {
            MatchScopeBar(title, query, onBack, onCancel)
        }
    ) { insets ->
        Column(Modifier.fillMaxSize().padding(insets)) {
            val conversationId = matches?.firstOrNull()?.conversationId
            Row(Modifier.fillMaxWidth().clickable(enabled = conversationId != null) {
                if (conversationId != null) onOpen(conversationId, null)
            }.testTag("chat.search.matches.conversation").padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MatchAvatar(title, avatar)
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.fillMaxWidth().height(8.dp).background(colors.surfaceContainer))
            Text(appText("相关聊天记录"), Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            val messages = matches
            if (failed || messages.isNullOrEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when {
                        failed -> Text(appText("搜索失败，请重试"))
                        messages == null -> CircularProgressIndicator(Modifier.size(26.dp))
                        else -> Text(appText("没有找到相关聊天记录"))
                    }
                }
            } else {
                LazyColumn {
                    items(messages, key = { it.id }) { message ->
                        val sender = if (message.isUser) appText("我") else if (characters) title else appText("助手")
                        MessageMatchRow(message, sender, if (message.isUser) null else avatar) {
                            onOpen(message.conversationId, message.id)
                        }
                        HorizontalDivider(Modifier.padding(start = 62.dp, end = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MatchScopeBar(title: String, query: String, onBack: () -> Unit, onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainer)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
        .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp, 44.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
            Icon(Icons.AutoMirrored.Filled.ArrowBackIos, appText("返回"), Modifier.size(18.dp))
        }
        Row(Modifier.weight(1f).height(40.dp).background(colors.surface, RoundedCornerShape(10.dp))
            .testTag("chat.search.matches.scope").padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Search, null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
            Text(title, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                color = searchMatchColor(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(query, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.height(44.dp).clickable(role = Role.Button, onClick = onCancel), contentAlignment = Alignment.Center) {
            Text(appText("取消"), style = MaterialTheme.typography.bodyMedium, color = colors.primary)
        }
    }
}

@Composable
private fun MessageMatchRow(message: ConversationMessageMatch, sender: String, avatar: ByteArray?, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MatchAvatar(sender, avatar)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(sender, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(RelativeTimeFormatter.format(message.time), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant)
            }
            SearchSnippetText(message.snippet, color = colors.onSurface)
        }
    }
}

@Composable
private fun MatchAvatar(name: String, avatar: ByteArray?) {
    val primary = MaterialTheme.colorScheme.primary
    Box(Modifier.clearAndSetSemantics { }) {
        CharacterAvatar(name, avatar, 36.dp, placeholderBackground = primary.copy(alpha = 0.14f), placeholderForeground = primary)
    }
}
