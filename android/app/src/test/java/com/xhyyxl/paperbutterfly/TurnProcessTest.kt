package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.*
import org.junit.Assert.*
import org.junit.Test

class TurnProcessTest {
    private fun event(seq: Long, kind: TurnEventKind, payload: TurnEventPayload) =
        TurnEvent("e$seq", "chat", seq, kind, payload)

    private val user = event(0, TurnEventKind.userMessage, TurnEventPayload.UserMessage(UserMessagePayload("查证")))

    @Test fun searchRowsKeepAnchorAndSplitAtReports() {
        val search = ChatActivity("first", ActivityKind.SEARCH, ActivityState.RUNNING, queries = listOf("book fair"))
        val first = event(1, TurnEventKind.webSearch, TurnEventPayload.WebSearch(search))
        val pending = TurnView(user, agentEvents = listOf(first)).processRows(null).single() as TurnProcessRow.Search
        assertTrue(pending.group.isRunning)
        assertTrue(pending.group.pages.isEmpty())
        val end = event(2, TurnEventKind.webSearch, TurnEventPayload.WebSearch(search.copy(
            state = ActivityState.COMPLETED, results = listOf(ChatWebSource("https://example.org/one#date", "one")))))
        val read = ChatActivity("read", ActivityKind.FETCH_PAGE, ActivityState.COMPLETED, page = ChatWebSource("https://example.org/one", "Official"))
        val page = event(3, TurnEventKind.pageFetch, TurnEventPayload.PageFetch(read))
        val report = event(4, TurnEventKind.agentMessage, TurnEventPayload.AgentMessage(AgentMessagePayload("核对地址", TurnMessagePhase.commentary)))
        val failed = ChatActivity("failed", ActivityKind.FETCH_PAGE, ActivityState.FAILED, page = ChatWebSource("https://example.org/two", "two"))
        val turn = TurnView(user, agentEvents = listOf(first, end, page, report,
            event(5, TurnEventKind.pageFetch, TurnEventPayload.PageFetch(failed))))
        val rows = turn.processRows(rebuildChatResponseDetails(turn.agentEvents))
        assertEquals(3, rows.size)
        assertEquals(pending.key, rows.first().key)
        val group = (rows.first() as TurnProcessRow.Search).group
        assertEquals(listOf("Official"), group.pages.map { it.title })
        assertEquals(listOf("book fair"), group.queries)
        assertFalse(group.isRunning)
        assertTrue(rows[1] is TurnProcessRow.Commentary)
        assertTrue((rows.last() as TurnProcessRow.Search).group.pages.isEmpty())
    }

    @Test fun searchSnapshotAndShorterUpdatesStayWithOriginalGroup() {
        val urls = (1..3).map { ChatWebSource("https://example.org/$it") }
        val first = ChatActivity("a", ActivityKind.SEARCH, ActivityState.COMPLETED, results = urls.take(2))
        val details = ChatResponseDetails().recordResearchActivity(first).record(ChatResponseEvent.WebSearch(
            SearchPhase.SUMMARY, sources = listOf(urls[0], urls[2]), activities = listOf(first.copy(results = urls.take(1)))))
        val events = listOf(
            event(1, TurnEventKind.webSearch, TurnEventPayload.WebSearch(details.visibleActivities.single())),
            event(2, TurnEventKind.agentMessage, TurnEventPayload.AgentMessage(AgentMessagePayload("核对利率", TurnMessagePhase.commentary))),
            event(3, TurnEventKind.webSearch, TurnEventPayload.WebSearch(ChatActivity("b", ActivityKind.SEARCH, ActivityState.RUNNING)))
        )
        val rows = TurnView(user, agentEvents = events).processRows(rebuildChatResponseDetails(events))
        assertEquals(urls.toSet(), (rows.first() as TurnProcessRow.Search).group.pages.toSet())
        assertTrue((rows.last() as TurnProcessRow.Search).group.pages.isEmpty())
    }

    @Test fun searchSnapshotKeepsConfirmedPagesDuringNextRead() {
        val hit = ChatWebSource("https://example.org/a", "A")
        val pending = ChatWebSource("https://example.org/b", "B")
        val search = ChatActivity("a", ActivityKind.SEARCH, ActivityState.COMPLETED, queries = listOf("gold"))
        val turn = TurnView(user)
        for (state in ActivityState.entries) {
            val read = ChatActivity("b", ActivityKind.READ_PAGE, state, page = pending)
            val details = ChatResponseDetails(usedWebSearch = true, sources = listOf(hit, pending), activities = listOf(search, read))
            val group = (turn.processRows(details).single() as TurnProcessRow.Search).group
            assertEquals(state.name, if (state == ActivityState.COMPLETED) listOf(hit, pending) else listOf(hit), group.pages)
        }
    }

    @Test fun imageSearchDoesNotBecomeAnotherWebSummary() {
        val hit = ChatWebSource("https://example.org/image", "图")
        val image = ChatActivity("image", ActivityKind.IMAGE_SEARCH, ActivityState.COMPLETED, queries = listOf("图"), results = listOf(hit))
        val details = ChatResponseDetails(usedWebSearch = true, queries = listOf("图"), sources = listOf(hit), activities = listOf(image))
        val group = (TurnView(user).processRows(details).single() as TurnProcessRow.Search).group
        assertTrue(group.isImageSearch)
        assertFalse(group.includesSourceIndex)
    }

    @Test fun searchSnapshotDoesNotEraseEarlierActivity() {
        val snapshot = ChatResponseDetails(usedWebSearch = true, queries = listOf("query"), sources = listOf(ChatWebSource("https://example.org/b", "B")))
        val read = ChatActivity("a", ActivityKind.READ_PAGE, ActivityState.COMPLETED, page = ChatWebSource("https://example.org/a", "A"))
        val answer = AgentMessagePayload("ok", references = snapshot)
        val turn = TurnView(user, agentEvents = listOf(event(1, TurnEventKind.pageFetch, TurnEventPayload.PageFetch(read)),
            event(2, TurnEventKind.agentMessage, TurnEventPayload.AgentMessage(answer))))
        val rows = turn.processRows(rebuildChatResponseDetails(turn.agentEvents))
        val group = (rows.single() as TurnProcessRow.Search).group
        assertEquals(listOf("A", "B"), group.pages.map { it.title })
        assertEquals(listOf("query"), group.queries)
    }
}
