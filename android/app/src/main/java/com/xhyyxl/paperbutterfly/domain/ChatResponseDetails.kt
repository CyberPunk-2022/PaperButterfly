package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.domain.gateway.GalleryManifest
import com.xhyyxl.paperbutterfly.localization.appText

import java.net.URI
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Serializable
data class ChatWebSource(val url: String, val title: String? = null, val cited: Boolean = false)

@Serializable
data class ChatActivity(
    val id: String,
    val kind: ActivityKind,
    val state: ActivityState,
    val text: String = "",
    val queries: List<String> = emptyList(),
    val page: ChatWebSource? = null,
    val results: List<ChatWebSource> = emptyList(),
    val errorCode: String? = null,
    val step: Int? = null,
    val callOrder: Int? = null
) {
    val title: String
        get() = when (kind) {
            ActivityKind.THINKING -> "思考"
            ActivityKind.SEARCH -> "搜索网页"
            ActivityKind.IMAGE_SEARCH -> "搜索图片"
            ActivityKind.READ_PAGE -> "阅读网页"
            ActivityKind.FETCH_PAGE -> "读取网页"
            ActivityKind.CONTEXT_TRIM -> "已自动精简上下文"
            ActivityKind.RESEARCH -> "多步查证"
            ActivityKind.FIND_IN_PAGE -> "页内查找"
            ActivityKind.WEB -> "联网操作"
            ActivityKind.IMAGE -> text
            ActivityKind.CREATE_IMAGE -> "生成图片"
            ActivityKind.CREATE_VIDEO -> "生成视频"
        }
    val isWeb: Boolean get() = kind != ActivityKind.THINKING && kind != ActivityKind.IMAGE &&
        kind != ActivityKind.CONTEXT_TRIM && kind != ActivityKind.RESEARCH && kind != ActivityKind.CREATE_IMAGE && kind != ActivityKind.CREATE_VIDEO
    val isClientActivity: Boolean get() = kind == ActivityKind.IMAGE || kind == ActivityKind.FETCH_PAGE ||
        kind == ActivityKind.CONTEXT_TRIM || kind == ActivityKind.CREATE_IMAGE || kind == ActivityKind.CREATE_VIDEO
    val displayState: String get() = if (kind == ActivityKind.FETCH_PAGE && state == ActivityState.COMPLETED) "读取成功" else state.label
    val preview: String?
        get() = queries.firstOrNull()
            ?: text.takeIf { kind == ActivityKind.CONTEXT_TRIM }
            ?: page?.let { if (kind == ActivityKind.FETCH_PAGE) it.title ?: it.url else null }
            ?: text.takeIf { (kind == ActivityKind.FIND_IN_PAGE || kind == ActivityKind.CREATE_IMAGE || kind == ActivityKind.CREATE_VIDEO) && it.isNotBlank() }
            ?: page?.let { it.title ?: runCatching { URI(it.url).host }.getOrNull() }
    val hasDetails: Boolean
        get() = kind == ActivityKind.THINKING || queries.isNotEmpty() || page != null ||
            results.isNotEmpty() || errorCode != null
}

enum class ActivityKind { THINKING, SEARCH, IMAGE_SEARCH, READ_PAGE, FIND_IN_PAGE, WEB, IMAGE, FETCH_PAGE, CONTEXT_TRIM, RESEARCH, CREATE_IMAGE, CREATE_VIDEO }
enum class ActivityState(val label: String) {
    RUNNING("进行中"), COMPLETED("已完成"), FAILED("失败"), STOPPED("已停止"), UNCONFIRMED("结果未确认")
}

@Serializable
data class ChatResponseDetails(
    val reasoning: String = "",
    val webSearchEnabled: Boolean = false,
    val usedWebSearch: Boolean = false,
    val queries: List<String> = emptyList(),
    val sources: List<ChatWebSource> = emptyList(),
    val activities: List<ChatActivity> = emptyList(),
    val webImages: List<ChatWebImage> = emptyList(),
    val imageComparison: Boolean = false,
    val media: List<CreatedMedia> = emptyList(),
    val videoTask: SubmittedVideoTask? = null,
    val galleryManifest: GalleryManifest? = null,
    /** 本轮执行进度记录。进程被杀后从此字段恢复执行位置。旧消息无此字段时为 null。 */
    val executionRecord: TurnExecutionRecord? = null
) {
    // Keep the same source snapshot for completed, cancelled and interrupted answers.
    val referenceSnapshot: ChatResponseDetails? get() =
        if (usedWebSearch || imageComparison) ChatResponseDetails(usedWebSearch = usedWebSearch,
            sources = sources, queries = queries, imageComparison = imageComparison) else null

    val hasSavedDetails: Boolean get() = webSearchEnabled || usedWebSearch || reasoning.isNotEmpty() || activities.isNotEmpty() ||
        webImages.isNotEmpty() || media.isNotEmpty() || videoTask != null || executionRecord != null
    val visibleActivities: List<ChatActivity>
        get() {
            val rows = activities.filterNotTo(mutableListOf()) { it.kind == ActivityKind.THINKING }
            // Old clients opened create:IMAGE before reference lookup and copied its error onto both rows.
            val index = rows.indexOfFirst { it.id == "create:IMAGE" && it.kind == ActivityKind.CREATE_IMAGE && it.state == ActivityState.FAILED }
            if (index >= 0 && rows[index].errorCode in legacyReferenceErrors && media.none { it.kind == CreatedMedia.Kind.IMAGE }) {
                val reason = rows[index].errorCode
                val hasSameSearchFailure = rows.subList(index + 1, rows.size).any {
                    it.kind == ActivityKind.IMAGE_SEARCH && it.id.startsWith("creation-reference:") && it.state == ActivityState.FAILED && it.errorCode == reason
                }
                if (hasSameSearchFailure) rows.removeAt(index)
            }
            return rows
        }
    companion object {
        private val legacyReferenceErrors = setOf(
            "没有找到可核对且能读取的参考图。", "参考图搜索没有返回图片。",
            "搜索结果中没有可核对角色名称或别名的参考图。", "找到了参考图，但未能读取图片内容。"
        )
    }
    val runningWebActivity: ChatActivity? get() = activities.lastOrNull { it.isWeb && it.state == ActivityState.RUNNING }

    val activitySummary: String?
        get() {
            val searches = activities.count { it.kind == ActivityKind.SEARCH } +
                activities.filter { it.kind == ActivityKind.IMAGE_SEARCH }.sumOf { it.queries.size.coerceAtLeast(1) }
            val reads = activities.count { it.kind == ActivityKind.READ_PAGE }
            val fetches = activities.count { it.kind == ActivityKind.FETCH_PAGE }
            val finds = activities.count { it.kind == ActivityKind.FIND_IN_PAGE }
            val other = activities.count { it.kind == ActivityKind.WEB }
            return buildList {
                if (activities.any { it.kind == ActivityKind.CONTEXT_TRIM }) add(appText("已自动精简上下文"))
                if (activities.any { it.kind == ActivityKind.RESEARCH }) add(appText("查证受限"))
                if (searches > 0) add(appText("搜索 $searches 次", "Searches: $searches"))
                if (reads > 0) add(appText("阅读网页 $reads 次", "Pages read: $reads"))
                if (fetches > 0) add(appText("读取网页 $fetches 次", "Pages fetched: $fetches"))
                if (finds > 0) add(appText("页内查找 $finds 次", "Page matches: $finds"))
                if (other > 0) add(appText("联网操作 $other 次", "Web actions: $other"))
                if (activities.any { it.kind == ActivityKind.IMAGE }) add(appText("图片分析"))
                if (visibleActivities.any { it.kind == ActivityKind.CREATE_IMAGE }) add(appText("生成图片"))
                if (activities.any { it.kind == ActivityKind.CREATE_VIDEO }) add(appText("生成视频"))
            }.joinToString(" · ").ifEmpty { null }
        }

    internal fun startCreation(kind: CreatedMedia.Kind, detail: String = ""): ChatResponseDetails {
        val activityKind = if (kind == CreatedMedia.Kind.IMAGE) ActivityKind.CREATE_IMAGE else ActivityKind.CREATE_VIDEO
        return recordResearchActivity(ChatActivity("create:${kind.name}:${UUID.randomUUID()}", activityKind, ActivityState.RUNNING, text = detail))
    }

    fun recordCreation(kind: CreatedMedia.Kind, state: ActivityState, detail: String = "", error: String? = null): ChatResponseDetails {
        val activityKind = if (kind == CreatedMedia.Kind.IMAGE) ActivityKind.CREATE_IMAGE else ActivityKind.CREATE_VIDEO
        val id = activities.lastOrNull { it.kind == activityKind }?.id ?: "create:${kind.name}"
        return recordResearchActivity(ChatActivity(id, activityKind, state, text = detail, errorCode = error))
    }

    internal fun failActiveCreation(error: String): ChatResponseDetails {
        val running = activities.lastOrNull { it.state == ActivityState.RUNNING &&
            (it.kind == ActivityKind.CREATE_IMAGE || it.kind == ActivityKind.CREATE_VIDEO) } ?: return this
        return recordResearchActivity(running.copy(state = ActivityState.FAILED, errorCode = error))
    }

    internal fun startPageFetch(url: URI): ChatResponseDetails = copy(activities = activities + ChatActivity(
        id = "fetch:$url", kind = ActivityKind.FETCH_PAGE, state = ActivityState.RUNNING, page = ChatWebSource(url.toString())
    ))

    internal fun startImageSearch(query: String, id: String = "image-search"): ChatResponseDetails =
        recordResearchActivity(ChatActivity(id, ActivityKind.IMAGE_SEARCH, ActivityState.RUNNING, queries = listOf(query)))

    internal fun finishImageSearch(images: List<ChatWebImage>, error: String? = null, id: String = "image-search"): ChatResponseDetails = copy(
        webImages = images.take(ChatWebImage.LIMIT),
        activities = activities.map {
            if (it.id != id) it
            else it.copy(state = if (error == null) ActivityState.COMPLETED else ActivityState.FAILED,
                errorCode = error, results = images.map { image -> ChatWebSource(image.sourceUrl ?: image.url, image.title) })
        }
    )

    internal fun finishPageFetch(result: WebPageFetchResult): ChatResponseDetails = copy(activities = activities.map { activity ->
        if (activity.id != "fetch:${result.requestedUrl}") return@map activity
        val notes = buildList {
            if (result.requestedUrl != result.url) add("原链接 ${result.requestedUrl}")
            (result.outcome as? WebPageFetchResult.Outcome.Read)?.selection?.let { add(it.note) }
        }
        val failed = result.outcome as? WebPageFetchResult.Outcome.Failed
        activity.copy(
            page = ChatWebSource(result.url.toString(), result.title),
            state = if (failed == null) ActivityState.COMPLETED else ActivityState.FAILED,
            errorCode = failed?.reason,
            text = notes.joinToString("\n")
        )
    })

    fun recordContextTrim(omittedMessages: Int): ChatResponseDetails {
        if (omittedMessages <= 0) return this
        return recordResearchActivity(ChatActivity(
            id = "context-trim", kind = ActivityKind.CONTEXT_TRIM, state = ActivityState.COMPLETED,
            text = "本轮请求省略了 $omittedMessages 条较早的消息。"
        ))
    }

    fun recordResearchActivity(activity: ChatActivity): ChatResponseDetails {
        if (activity.kind == ActivityKind.SEARCH) {
            val phase = if (activity.state == ActivityState.RUNNING) SearchPhase.STARTED else SearchPhase.FINISHED
            return record(ChatResponseEvent.WebSearch(phase, activity.id, activity.queries, activity.results, listOf(activity)),
                includeReasoning = false)
        }
        val index = activities.indexOfFirst { it.id == activity.id }
        if (index < 0) return copy(activities = activities + activity)
        val updated = activities.toMutableList()
        updated[index] = activity
        return copy(activities = updated)
    }

    fun appendReasoning(text: String): ChatResponseDetails {
        val last = activities.lastOrNull()
        if (last?.kind == ActivityKind.THINKING && last.state == ActivityState.RUNNING) {
            return copy(activities = activities.dropLast(1) + last.copy(text = last.text + text))
        }
        if (text.isBlank()) return this
        return copy(activities = activities + ChatActivity(
            UUID.randomUUID().toString(), ActivityKind.THINKING, ActivityState.RUNNING, text
        ))
    }

    fun completeReasoning(step: Int? = null): ChatResponseDetails =
        finishLast(ActivityKind.THINKING, step)

    fun startImageActivity(description: String): ChatResponseDetails {
        val settled = completeImageActivity()
        val title = description.removePrefix("正在").removeSuffix("…")
        return settled.copy(activities = settled.activities + ChatActivity(
            UUID.randomUUID().toString(), ActivityKind.IMAGE, ActivityState.RUNNING, title
        ))
    }

    fun completeImageActivity(errorMessage: String? = null): ChatResponseDetails {
        if (errorMessage == null) return finishLast(ActivityKind.IMAGE)
        val index = activities.indexOfLast { it.kind == ActivityKind.IMAGE && it.state == ActivityState.RUNNING }
        if (index < 0) return this
        val timeline = activities.toMutableList()
        timeline[index] = timeline[index].copy(state = ActivityState.FAILED, errorCode = errorMessage)
        return copy(activities = timeline)
    }

    private fun finishLast(kind: ActivityKind, step: Int? = null): ChatResponseDetails {
        val index = activities.indexOfLast { it.kind == kind && it.state == ActivityState.RUNNING }
        if (index < 0) return this
        val timeline = activities.toMutableList()
        timeline[index] = timeline[index].copy(state = ActivityState.COMPLETED, step = step)
        return copy(activities = timeline)
    }

    fun finishActivities(state: ActivityState): ChatResponseDetails = copy(activities = activities.map { activity ->
        if (activity.state != ActivityState.RUNNING) activity else {
            val outcome = if (activity.isWeb && state == ActivityState.COMPLETED) ActivityState.UNCONFIRMED else state
            activity.copy(state = outcome)
        }
    })

    fun record(update: ChatResponseEvent.WebSearch, includeReasoning: Boolean = true): ChatResponseDetails {
        val merged = sources.associateBy { it.url }.toMutableMap()
        for (source in update.sources) {
            val previous = merged[source.url]
            val existingTitle = previous?.title?.takeUnless { it.isBlank() || it == source.url }
            merged[source.url] = source.copy(
                title = existingTitle ?: source.title,
                cited = source.cited || previous?.cited == true
            )
        }
        val first = update.activities.firstOrNull()
        val base = if (first != null && update.phase != SearchPhase.SUMMARY && activities.none { it.id == first.id }) {
            completeReasoning(first.step)
        } else this
        val visible = if (includeReasoning) update.activities else update.activities.filterNot { it.kind == ActivityKind.THINKING }
        // A single-search summary can be attributed even after a report splits the turn.
        val search = if (update.phase == SearchPhase.SUMMARY) visible.singleOrNull { it.isWeb } else null
        val incoming = if (search?.kind == ActivityKind.SEARCH && search.state == ActivityState.COMPLETED) {
            visible.map { if (it === search) it.copy(results = (it.results + update.sources).distinctBy { hit -> hit.url }) else it }
        } else visible
        return base.copy(
            usedWebSearch = true,
            queries = (queries + update.queries).filter { it.isNotBlank() }.distinct(),
            sources = merged.values.toList(),
            activities = base.mergeActivities(incoming, update.phase == SearchPhase.SUMMARY)
        )
    }

    private fun mergeActivities(incoming: List<ChatActivity>, reconcile: Boolean): List<ChatActivity> {
        if (incoming.isEmpty()) return activities
        val timeline = activities.toMutableList()
        if (reconcile && timeline.none { it.kind == ActivityKind.THINKING && it.step != null }) {
            val tail = timeline.indexOfLast { it.kind == ActivityKind.THINKING && it.step == null }
            val prefix = incoming.filter { it.kind == ActivityKind.THINKING }.joinToString("") { it.text }
            if (tail >= 0 && prefix.isNotEmpty() && timeline[tail].text.startsWith(prefix)) {
                val remainder = timeline[tail].text.removePrefix(prefix)
                if (remainder.isBlank()) timeline.removeAt(tail)
                else timeline[tail] = timeline[tail].copy(text = remainder)
            }
        }
        for (activity in incoming) {
            val index = timeline.indexOfFirst { original ->
                original.id == activity.id ||
                    (activity.kind == ActivityKind.THINKING && original.kind == ActivityKind.THINKING && original.step == activity.step)
            }
            if (index < 0) {
                timeline.add(activity)
                continue
            }
            val previous = timeline[index]
            val kind = if (activity.kind == ActivityKind.WEB) previous.kind else activity.kind
            timeline[index] = activity.copy(
                id = previous.id,
                kind = kind,
                state = if (activity.state == ActivityState.UNCONFIRMED && previous.state != ActivityState.RUNNING) previous.state else activity.state,
                text = activity.text.ifEmpty { previous.text },
                queries = activity.queries.ifEmpty { previous.queries },
                page = activity.page?.takeIf { it.title != null } ?: previous.page ?: activity.page,
                results = when {
                    activity.results.isEmpty() -> previous.results
                    kind == ActivityKind.SEARCH && previous.results.isNotEmpty() ->
                        (previous.results + activity.results).distinctBy { it.url }
                    else -> activity.results
                },
                errorCode = activity.errorCode ?: previous.errorCode,
                step = activity.step ?: previous.step,
                callOrder = activity.callOrder ?: previous.callOrder
            )
        }
        if (reconcile) {
            // Provider step numbers order its own events. Keep locally observed tool calls in place.
            val providerSlots = timeline.indices.filter { timeline[it].step != null || timeline[it].kind == ActivityKind.THINKING }
            val ordered = providerSlots.map { timeline[it] }
                .sortedWith(compareBy<ChatActivity> { it.step ?: Int.MAX_VALUE }.thenBy { it.callOrder ?: -1 })
            providerSlots.forEachIndexed { position, index -> timeline[index] = ordered[position] }
        }
        return timeline
    }
}

sealed interface ChatResponseEvent {
    data class Status(val text: String) : ChatResponseEvent
    data class ResearchActivity(val activity: ChatActivity) : ChatResponseEvent
    data class ContextTrimmed(val omittedMessages: Int) : ChatResponseEvent
    data object ToolLoopStopped : ChatResponseEvent
    data class Reasoning(val text: String) : ChatResponseEvent
    data class ReasoningStepCompleted(val step: Int) : ChatResponseEvent
    data class WebSearch(
        val phase: SearchPhase,
        val id: String? = null,
        val queries: List<String> = emptyList(),
        val sources: List<ChatWebSource> = emptyList(),
        val activities: List<ChatActivity> = emptyList()
    ) : ChatResponseEvent
    data object Answer : ChatResponseEvent
    /** 模型调用 report_progress 工具时发出。客户端写入一条进度消息后继续循环。 */
    data class ProgressReport(val text: String) : ChatResponseEvent
    data class CharacterPreview(val draft: CharacterDraft) : ChatResponseEvent
}

enum class SearchPhase { STARTED, FINISHED, SUMMARY }

internal fun supportsDeepSeekWebSearch(baseUrl: String?, model: String?): Boolean {
    if (baseUrl == null) return false
    val endpoint = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return false
    return endpoint.scheme.equals("https", ignoreCase = true) &&
        endpoint.host.equals("api.deepseek.com", ignoreCase = true) &&
        model in setOf("deepseek-flash", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp")
}

internal fun String?.asChatResponseDetails(): ChatResponseDetails? =
    this?.let { runCatching { Json.decodeFromString<ChatResponseDetails>(it) }.getOrNull() }

internal fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
internal fun JsonObject.objects(key: String): List<JsonObject> =
    (get(key) as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

internal fun JsonObject.webSearchProgress(): ChatResponseEvent.WebSearch? {
    val call = obj("call")?.takeIf { it.isWebSearch() } ?: return null
    val phase = when (string("type")) {
        "call_started" -> SearchPhase.STARTED
        "call_completed" -> SearchPhase.FINISHED
        else -> return null
    }
    val step = string("step")?.toIntOrNull() ?: 0
    val id = call.key(step, 0)
    val state = if (phase == SearchPhase.STARTED) ActivityState.RUNNING else ActivityState.COMPLETED
    return ChatResponseEvent.WebSearch(phase, id, call.queries(), call.links(), listOf(call.activity(step, 0, state)))
}

internal fun JsonObject.webSearchSummary(): ChatResponseEvent.WebSearch? {
    val calls = mutableListOf<JsonObject>()
    val activities = mutableListOf<ChatActivity>()
    for ((offset, step) in objects("server_tool_calls").withIndex()) {
        val index = step.string("index")?.toIntOrNull() ?: offset
        val webCalls = step.objects("calls").withIndex().filter { it.value.isWebSearch() }
        if (webCalls.isEmpty()) continue
        step.string("reasoning_content")?.takeIf { it.isNotBlank() }?.let {
            activities.add(ChatActivity("thinking:$index", ActivityKind.THINKING, ActivityState.COMPLETED, text = it, step = index))
        }
        for ((order, call) in webCalls) {
            calls.add(call)
            activities.add(call.activity(index, order, ActivityState.UNCONFIRMED))
        }
    }
    val citations = objects("annotations").filter { it.string("type") == "url_citation" }
        .mapNotNull { (it.obj("url_citation") ?: it).webSource(cited = true) }
    if (calls.isEmpty() && citations.isEmpty()) return null
    return ChatResponseEvent.WebSearch(
        phase = SearchPhase.SUMMARY,
        queries = calls.flatMap { it.queries() },
        sources = calls.flatMap { it.links() } + citations,
        activities = activities
    )
}

private fun JsonObject.isWebSearch(): Boolean =
    string("type").let { it == null || it == "deepseek_web_search" || it == "deepseek_read_url" }

private fun JsonObject.key(step: Int, order: Int): String =
    string("index")?.let { "$step:$it" } ?: string("id") ?: "$step:$order"

private fun JsonObject.activity(step: Int, order: Int, fallback: ActivityState): ChatActivity {
    val action = obj("action")
    val kind = when (action?.string("type")) {
        "search" -> if (string("kind")?.contains("image_search") == true) ActivityKind.IMAGE_SEARCH else ActivityKind.SEARCH
        "open_page", "read_link" -> ActivityKind.READ_PAGE
        "find_in_page" -> ActivityKind.FIND_IN_PAGE
        else -> when {
            queries().isNotEmpty() -> ActivityKind.SEARCH
            string("type") == "deepseek_read_url" -> ActivityKind.READ_PAGE
            else -> ActivityKind.WEB
        }
    }
    val failure = obj("error")
    val state = when {
        string("status") == "failed" || failure != null -> ActivityState.FAILED
        string("status") == "completed" || links().isNotEmpty() -> ActivityState.COMPLETED
        else -> fallback
    }
    return ChatActivity(
        id = "web:" + key(step, order),
        kind = kind,
        state = state,
        text = action?.string("pattern").orEmpty(),
        queries = queries(),
        page = obj("page")?.webSource() ?: action?.webSource(),
        results = objects("sources").mapNotNull { it.webSource() },
        errorCode = failure?.string("code"),
        step = step,
        callOrder = string("index")?.toIntOrNull() ?: order
    )
}

private fun JsonObject.queries(): List<String> =
    (obj("action")?.get("queries") as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

private fun JsonObject.links(): List<ChatWebSource> =
    objects("sources").mapNotNull { it.webSource() } + listOfNotNull(obj("page")?.webSource())

private fun JsonObject.webSource(cited: Boolean = false): ChatWebSource? {
    val url = string("url") ?: return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (!(uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) || uri.host.isNullOrEmpty()) {
        return null
    }
    return ChatWebSource(url, string("title"), cited)
}
