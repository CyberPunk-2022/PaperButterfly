package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.localization.appText
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class AgentSnapshot(
    val version: Int,
    val scope: String,
    val state: AgentState,
    val web: WebResearchSession.Snapshot?,
    val toolNames: Set<String>,
    val pages: List<WebPageFetchResult>,
    val images: List<ChatWebImage>,
    val imageSearch: ImageDisplaySearchResult?
)

// Preserve the selected evidence without putting megabytes of full-text cache in a Room row.
internal fun WebPageFetchResult.checkpointPage() =
    if ((documentText?.encodeToByteArray()?.size ?: 0) > 32_768) copy(documentText = null) else this

/** Local-only handle for one answer. Never serialize the ChatRequest or credentials. */
class AgentCheckpoint internal constructor(
    answerId: String,
    model: ModelProfileEntity,
    provider: ProviderProfileEntity,
    saved: String?,
    internal val mediaCount: Int,
    private val save: suspend (AgentSnapshot) -> Unit
) {
    private val scope = MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(listOf(
        answerId, model.id, model.modelIdentifier, provider.id, provider.providerType, provider.baseUrl
    )).encodeToByteArray()).joinToString("") { "%02x".format(it) }

    internal val restored = saved?.let { raw ->
        val snapshot = runCatching { Json.decodeFromString<AgentSnapshot>(raw) }.getOrNull()
        check(snapshot != null && snapshot.version == 1 && snapshot.scope == scope && snapshot.state.isValid()) { invalid() }
        snapshot
    }
    internal var imageSearch: ImageDisplaySearchResult? = null

    internal suspend fun commit(state: AgentState, registry: ToolRegistry) {
        currentCoroutineContext().ensureActive()
        val context = registry.request.turnContext
        val pages = context?.fetchedPages.orEmpty().map { it.checkpointPage() }
        save(AgentSnapshot(1, scope, state, registry.session?.snapshot(pages), registry.toolNames,
            pages, context?.displayImages.orEmpty(), imageSearch))
        currentCoroutineContext().ensureActive()
    }

    internal companion object {
        fun invalid() = appText("无法恢复这次任务。请检查原模型和服务配置，或重新发起任务。")
    }
}

private fun AgentState.isValid(): Boolean {
    if (remaining !in 0..ToolLoopDetector.CREATION_ACTION_LIMIT ||
        creationMediaCount < 0 || omitted < 0 || progress.onlyRounds !in 0..3 ||
        (phase == AgentState.Phase.DISPATCH) != pending.isNotEmpty() || pending.size > 8 ||
        creationInFlight != null && creationInFlight != pending.firstOrNull()?.id) return false
    val expected = mutableListOf<AgentToolCall>()
    for (message in messages) {
        when (message) {
            is AgentMessage.Assistant -> {
                if (expected.isNotEmpty() || message.calls.size !in 1..8 ||
                    message.calls.distinctBy { it.id }.size != message.calls.size) return false
                expected.addAll(message.calls)
            }
            is AgentMessage.Result -> {
                if (expected.firstOrNull()?.id != message.id) return false
                expected.removeAt(0)
            }
            is AgentMessage.Notice -> if (expected.isNotEmpty()) return false
        }
    }
    return expected == pending
}

internal fun AgentState.reconcileCreation(mediaCount: Int): String? {
    val id = creationInFlight ?: return null
    val call = pending.first()
    check(call.id == id && ChatCreationTools.Tool.entries.any { it.wireName == call.name }) { AgentCheckpoint.invalid() }
    if (mediaCount <= creationMediaCount) {
        return appText("上次创作请求的提交结果未知。为避免重复扣费，未再次提交，请先在服务商处核对。")
    }
    successfulCreations.add(call.name + detector.canonicalArguments(call.arguments))
    creationInFlight = null
    record("""{"status":"generated","message":"成果已在对话中展示。"}""")
    return null
}
