package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.appText

/** Presentation only. The first call stays the anchor as more results arrive. */
class SearchProcess(val activities: List<ChatActivity>, snapshot: ChatResponseDetails? = null) {
    val isImageSearch = activities.firstOrNull()?.kind == ActivityKind.IMAGE_SEARCH
    val isRunning = activities.any { it.state == ActivityState.RUNNING }
    val queries = (activities.flatMap { it.queries } + snapshot?.queries.orEmpty()).filter { it.isNotEmpty() }.distinct()
    val pages: List<ChatWebSource>
    // Only a complete, unambiguous match can replace the numbered sources below the reply.
    val includesSourceIndex: Boolean

    init {
        val completed = activities.filter { it.state == ActivityState.COMPLETED }
        // Prefer the actual read title, counting repeat reads and fragments only once.
        fun key(source: ChatWebSource) = source.url.substringBefore('#')
        val sources = snapshot?.referenceSources.orEmpty()
        // A pending or failed request alone is not evidence. Keep earlier summary-only
        // hits, completed calls and explicit citations while other calls are running.
        val unresolved = activities.filter { it.state != ActivityState.COMPLETED }
            .flatMap { it.results + listOfNotNull(it.page) }.mapTo(mutableSetOf(), ::key)
        val confirmed = sources.filter { it.cited || key(it) !in unresolved }
        val unique = (completed.mapNotNull { it.page } + completed.flatMap { it.results } + confirmed).distinctBy(::key)
        includesSourceIndex = sources.isNotEmpty() && sources.size == unique.size &&
            sources.map(::key).toSet() == unique.map(::key).toSet()
        pages = if (includesSourceIndex) {
            val byUrl = unique.associateBy(::key)
            sources.map { if (it.cited) it else byUrl.getValue(key(it)) }
        } else unique
    }

    val title: String get() {
        val count = pages.size
        if (!isImageSearch && count > 0) {
            return appText("找到 $count 篇网页", if (count == 1) "Found 1 page" else "Found $count pages")
        }
        if (isRunning) return appText(if (isImageSearch) "正在搜索图片…" else "正在搜索网页…")
        return when (activities.lastOrNull()?.state) {
            ActivityState.FAILED -> appText("搜索失败")
            ActivityState.STOPPED -> appText("搜索已停止")
            ActivityState.UNCONFIRMED -> appText("结果未确认")
            else -> if (isImageSearch) {
                val times = activities.size
                appText("搜图 $times 次", if (times == 1) "1 image search" else "$times image searches")
            } else appText("未找到网页")
        }
    }
}

sealed class TurnProcessRow(val key: String) {
    class Commentary(id: String, val text: String) : TurnProcessRow("message:$id")
    class Search(val group: SearchProcess) : TurnProcessRow("search:" + (group.activities.firstOrNull()?.id ?: "summary"))
    class Activity(val activity: ChatActivity) : TurnProcessRow("activity:" + activity.id)
}

/** Keep reports between calls. Never move a later search above a visible report. */
fun TurnView.processRows(details: ChatResponseDetails?): List<TurnProcessRow> {
    val events = processEvents
    val hasReports = events.any { it.kind == TurnEventKind.agentMessage }
    val activities = if (hasReports) events.mapNotNull { it.activity }
        else details?.visibleActivities ?: events.mapNotNull { it.activity }
    val webCount = activities.count { it.isWeb }
    if (!hasReports && webCount == 0 && details?.usedWebSearch != true) return emptyList()
    val rows = mutableListOf<TurnProcessRow>()
    val pending = mutableListOf<ChatActivity>()
    fun flush() {
        if (pending.isEmpty()) return
        // Summary-only providers can omit result URLs on individual calls.
        val useSnapshot = pending.first().kind != ActivityKind.IMAGE_SEARCH && pending.size == webCount
        rows.add(TurnProcessRow.Search(SearchProcess(pending.toList(), details.takeIf { useSnapshot })))
        pending.clear()
    }
    fun append(activity: ChatActivity) {
        if (!activity.isWeb) {
            flush()
            rows.add(TurnProcessRow.Activity(activity))
            return
        }
        if (pending.isNotEmpty() && (pending.first().kind == ActivityKind.IMAGE_SEARCH) !=
            (activity.kind == ActivityKind.IMAGE_SEARCH)) flush()
        pending.add(activity)
    }
    if (hasReports) {
        for (event in events) {
            val message = (event.payload as? TurnEventPayload.AgentMessage)?.payload
            if (message != null) {
                flush()
                rows.add(TurnProcessRow.Commentary(event.id, message.text))
            } else event.activity?.let(::append)
        }
    } else activities.forEach(::append)
    flush()
    if (webCount == 0 && details?.usedWebSearch == true && (details.queries.isNotEmpty() || details.sources.isNotEmpty())) {
        rows.add(TurnProcessRow.Search(SearchProcess(emptyList(), details)))
    }
    return rows
}
