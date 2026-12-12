package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.appText
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Value state for one answer, independent of HTTP clients, API keys and UI callbacks. */
@Serializable
internal class AgentState(var remaining: Int) {
    enum class Phase { SAMPLING, DISPATCH, FINAL_ANSWER }
    var phase = Phase.SAMPLING
    val messages = mutableListOf<AgentMessage>()
    var omitted = 0
    var streaming = true
    var nativeDisabled = false
    var creationInFlight: String? = null
    var creationMediaCount = 0
    var evidence: String? = null
    val detector = ToolLoopDetector()
    val progress = ProgressReporter()
    val nativeResults = mutableMapOf<String, String>()
    val successfulCreations = mutableSetOf<String>()
    val pending = mutableListOf<AgentToolCall>()
    var reports: Map<String, String> = emptyMap()
    var deferCreation = false
    private var warn = false

    suspend fun accept(reply: ModelReply, request: ChatRequest) {
        val calls = reply.calls
        messages.add(AgentMessage.Assistant(reply.text, calls, reply.reasoning.takeIf { it.isNotEmpty() }))
        val actions = calls.filterNot { it.name == "report_progress" }
        progress.onlyRounds = if (actions.isEmpty()) progress.onlyRounds + 1 else 0
        val decision = when {
            progress.onlyRounds > 2 -> ToolLoopDetector.Action.STOP
            actions.isEmpty() -> ToolLoopDetector.Action.PROCEED
            else -> detector.observe(actions)
        }
        if (decision == ToolLoopDetector.Action.STOP) {
            for (call in calls) {
                messages.add(AgentMessage.Result(call.id, """{"error":"检测到重复工具调用，本批次未执行。请根据已有结果回复。"}"""))
            }
            request.onEvent(ChatResponseEvent.ToolLoopStopped)
            phase = Phase.FINAL_ANSWER
            return
        }
        warn = decision == ToolLoopDetector.Action.WARN
        deferCreation = request.webSearchEnabled && calls.any { it.name == "use_native_web_search" }
        pending.addAll(calls)
        reports = progress.deliver(calls, request)
        phase = Phase.DISPATCH
    }

    fun record(output: String) {
        messages.add(AgentMessage.Result(pending.removeAt(0).id, output))
        if (pending.isEmpty()) {
            if (warn) messages.add(AgentMessage.Notice(
                appText("检测到重复工具调用。请根据已有结果收尾，只有取得新信息或需要执行不同操作时才继续调用。")
            ))
            reports = emptyMap()
            phase = if (remaining > 0) Phase.SAMPLING else Phase.FINAL_ANSWER
        }
    }
}

@Serializable
internal class ProgressReporter {
    val delivered = mutableSetOf<String>()
    var onlyRounds = 0

    suspend fun deliver(calls: List<AgentToolCall>, request: ChatRequest): Map<String, String> {
        return calls.filter { it.name == "report_progress" }.associate { call ->
            currentCoroutineContext().ensureActive()
            val text = runCatching {
                Json.decodeFromString<Map<String, String>>(call.arguments)["message"]?.trim()
            }.getOrNull().orEmpty()
            call.id to when {
                text.isEmpty() || text.codePointCount(0, text.length) > 200 -> """{"error":"invalid_progress"}"""
                !delivered.add(text) -> """{"status":"duplicate"}"""
                else -> {
                    request.onEvent(ChatResponseEvent.ProgressReport(text))
                    """{"status":"delivered"}"""
                }
            }
        }
    }
}

@Serializable
internal class ToolLoopDetector {
    enum class Action { PROCEED, WARN, STOP }

    @Serializable private data class Signature(val name: String, val arguments: String)

    private val recent = mutableListOf<List<Signature>>()

    fun observe(calls: List<AgentToolCall>): Action {
        val batch = calls.map { Signature(it.name, canonicalArguments(it.arguments)) }
            .sortedWith(compareBy<Signature> { it.name }.thenBy { it.arguments })
        recent.add(batch)
        if (recent.size > WINDOW_SIZE) recent.removeAt(0)
        return when (recent.count { it == batch }) {
            in 5..WINDOW_SIZE -> Action.STOP
            3 -> Action.WARN
            else -> Action.PROCEED
        }
    }

    fun canonicalArguments(raw: String): String {
        val element = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return raw.trim()
        return canonicalJson(element).toString()
    }

    private fun canonicalJson(value: JsonElement): JsonElement = when (value) {
        is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonicalJson(it.value) })
        is JsonArray -> JsonArray(value.map(::canonicalJson))
        else -> value
    }

    companion object {
        const val CREATION_ACTION_LIMIT = 8
        private const val WINDOW_SIZE = 20
    }
}
