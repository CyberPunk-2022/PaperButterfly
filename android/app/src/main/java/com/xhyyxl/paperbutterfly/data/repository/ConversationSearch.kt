package com.xhyyxl.paperbutterfly.data.repository

import android.icu.text.BreakIterator
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

data class SearchTarget(val id: String, val title: String, val updatedAt: Long)
data class SearchCandidate(
    val id: String,
    val targetId: String,
    val conversationId: String,
    val text: String,
    val createdAt: Long,
    val role: String,
    val hasCards: Boolean
)

data class SearchSnippet(val text: String, val highlightStart: Int, val highlightEnd: Int)

data class ConversationMessageMatch(
    val id: String,
    val conversationId: String,
    val time: Long,
    val isUser: Boolean,
    val snippet: SearchSnippet
)

data class ConversationSearchResult(
    val targetId: String,
    val title: String,
    val time: Long,
    val conversationId: String? = null,
    val messageId: String? = null,
    val matchCount: Int = 0,
    val snippet: SearchSnippet? = null
)

fun normalizeSearchQuery(text: String): String = text.trim {
    it in '\u0009'..'\u000D' || it in '\u2000'..'\u200A' ||
        it in "\u0020\u0085\u00A0\u1680\u2028\u2029\u202F\u205F\u3000"
}

// SQLite prefilters the encoded payload. Match its escaping before escaping LIKE metacharacters.
internal fun escapeSearchQuery(query: String): String =
    Json.encodeToString(query).removeSurrounding("\"")
        .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

internal class ConversationSearchMatcher(query: String) {
    private val keyword = asciiLower(query)

    private fun indexIn(text: String): Int = asciiLower(text).indexOf(keyword)

    fun matches(text: String): Boolean = indexIn(text) >= 0

    fun snippet(text: String): SearchSnippet? {
        val index = indexIn(text)
        if (index < 0) return null
        val end = index + keyword.length
        val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
        val matchStart = if (boundaries.isBoundary(index)) index else boundaries.preceding(index)
        val matchEnd = if (boundaries.isBoundary(end)) end else boundaries.following(end)
        boundaries.isBoundary(matchStart)
        val left = boundaries.next(-20).takeUnless { it == BreakIterator.DONE } ?: 0
        boundaries.isBoundary(matchEnd)
        val right = boundaries.next(20).takeUnless { it == BreakIterator.DONE } ?: text.length
        val prefix = if (left > 0) "…" else ""
        val suffix = if (right < text.length) "…" else ""
        return SearchSnippet(
            prefix + text.substring(left, right) + suffix,
            prefix.length + matchStart - left,
            prefix.length + matchEnd - left
        )
    }

    private fun asciiLower(value: String): String = buildString(value.length) {
        value.forEach { append(if (it in 'A'..'Z') it + 32 else it) }
    }
}

internal suspend fun collectSearchResults(
    matcher: ConversationSearchMatcher,
    targets: List<SearchTarget>,
    candidates: List<SearchCandidate>
): List<ConversationSearchResult> {
    data class Hit(val message: SearchCandidate, val snippet: SearchSnippet, var count: Int = 1)
    val hits = mutableMapOf<String, Hit>()
    for (message in candidates) {
        val snippet = message.matchingSnippet(matcher) ?: continue
        // The database returns newest messages first, with the same rowid tie-break as history.
        val lastHit = hits[message.targetId]
        if (lastHit == null) hits[message.targetId] = Hit(message, snippet) else lastHit.count++
    }
    return targets.mapNotNull { target ->
        val hit = hits[target.id]
        when {
            hit != null -> ConversationSearchResult(
                target.id, target.title, hit.message.createdAt,
                hit.message.conversationId, hit.message.id, hit.count, hit.snippet
            )
            matcher.matches(target.title) -> ConversationSearchResult(target.id, target.title, target.updatedAt)
            else -> null
        }
    }.sortedWith(
        compareByDescending<ConversationSearchResult> { it.messageId != null }
            .thenByDescending { it.time }
            .thenBy { it.targetId }
    )
}

internal suspend fun collectMessageMatches(
    matcher: ConversationSearchMatcher,
    candidates: List<SearchCandidate>
): List<ConversationMessageMatch> = candidates.mapNotNull { message ->
    val snippet = message.matchingSnippet(matcher) ?: return@mapNotNull null
    ConversationMessageMatch(message.id, message.conversationId, message.createdAt, message.role == "user", snippet)
}

private val eventJson = Json { ignoreUnknownKeys = true }

private suspend fun SearchCandidate.matchingSnippet(matcher: ConversationSearchMatcher): SearchSnippet? {
    currentCoroutineContext().ensureActive()
    val body = if (role == "assistant") {
        val payload = eventJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.AgentMessagePayload>(text)
        if (!payload.isFinalAnswer || payload.status != com.xhyyxl.paperbutterfly.domain.TurnMessageStatus.completed) return null
        payload.text
    } else eventJson.decodeFromString<com.xhyyxl.paperbutterfly.domain.UserMessagePayload>(text).text
    val parts = if (hasCards) cardMessageText(body) else listOf(body)
    currentCoroutineContext().ensureActive()
    return parts.firstNotNullOfOrNull(matcher::snippet)
}

private suspend fun cardMessageText(text: String): List<String> =
    MarkdownBlockParser.parse(text, widgetsEnabled = true, validateCards = false).flatMap { block ->
        when (block) {
            is MarkdownBlock.Heading -> listOf(block.text)
            is MarkdownBlock.Paragraph -> listOf(block.text)
            is MarkdownBlock.ListBlock -> block.items
            is MarkdownBlock.Quote -> listOf(block.text)
            is MarkdownBlock.CodeBlock -> listOf(block.code)
            is MarkdownBlock.Table -> (block.headers + block.rows.flatten())
            is MarkdownBlock.Widget -> listOf(block.spec.plainText)
            is MarkdownBlock.OpenUI -> OpenUIRuntime.searchText(block.program)
            MarkdownBlock.UnavailableWidget, MarkdownBlock.Divider -> emptyList()
        }
    }

internal val openUISearchFence = ChatWidget.OPENUI_FENCE
internal val widgetSearchFence = ChatWidget.FENCE
