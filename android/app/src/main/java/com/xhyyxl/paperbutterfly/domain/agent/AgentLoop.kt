package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.appText
import io.ktor.client.HttpClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Advance by one model invocation or one tool receipt at a time. */
internal class AgentLoop(private val client: ModelClient, private val searchClient: HttpClient? = null) : ChatResponder {
    override suspend fun respond(request: ChatRequest): String {
        val reply = run(request)
        return CardCompletion(client).finish(request, reply.text, reply.finishReason)
    }

    override suspend fun respondOnce(request: ChatRequest): String = client.sample(ModelStep(request)).text

    suspend fun run(request: ChatRequest): ModelReply {
        val checkpoint = request.agentCheckpoint
        val saved = checkpoint?.restored
        val registry = ToolRegistry(client, request, searchClient)
        if (saved?.state?.nativeDisabled == true) registry.disableNativeSearch()
        var reasoning = request.reasoningPreference
        val state = saved?.state ?: AgentState(registry.actionLimit)
        suspend fun prefetch() {
            state.evidence = registry.session?.searchRequestedQuestion {
                request.onEvent(ChatResponseEvent.ResearchActivity(it))
            }
            if (state.evidence != null) state.remaining--
        }
        if (saved != null) {
            check(saved.toolNames == registry.toolNames && state.remaining <= registry.actionLimit &&
                (saved.web != null) == (registry.session != null)) { AgentCheckpoint.invalid() }
            saved.web?.let { registry.session?.restore(it) }
            state.reconcileCreation(checkpoint.mediaCount)?.let { warning ->
                request.onDraft?.invoke(warning)
                return ModelReply(warning, finishReason = "stop")
            }
        } else if (!request.webSearchEnabled) prefetch()
        // Rebase after reconciling a receipt saved just before process termination.
        state.creationMediaCount = checkpoint?.mediaCount ?: 0
        val hasPreparedInput = request.turnContext?.fetchedPages?.isNotEmpty() == true ||
            request.turnContext?.displayImages?.isNotEmpty() == true || checkpoint?.imageSearch != null
        while (true) {
            currentCoroutineContext().ensureActive()
            val route = registry.request
            if (state.nativeDisabled || hasPreparedInput || state.messages.isNotEmpty() || state.evidence != null) checkpoint?.commit(state, registry)
            when (state.phase) {
                AgentState.Phase.SAMPLING -> {
                    val tools = registry.definitions()
                    if (tools.isEmpty()) {
                        state.phase = AgentState.Phase.FINAL_ANSWER
                        continue
                    }
                    if (state.messages.isNotEmpty()) request.onEvent(ChatResponseEvent.Status(appText("正在整理工具结果…")))
                    val functionRequest = route.copy(webSearchEnabled = false,
                        webResearch = route.webResearch.takeUnless { route.webSearchEnabled })
                    val step = ModelStep(functionRequest, state.messages.toList(), tools, state.streaming, state.evidence, state.omitted)
                    val reply = try {
                        client.sample(step)
                    } catch (error: ModelRejection) {
                        when {
                            error.parameter == ModelRejection.Parameter.STREAMING && state.streaming -> state.streaming = false
                            error.parameter == ModelRejection.Parameter.TOOLS && state.messages.isEmpty() ->
                                state.phase = AgentState.Phase.FINAL_ANSWER
                            else -> throw error
                        }
                        continue
                    }
                    state.omitted = reply.omitted
                    if (reply.malformedToolMarkup) {
                        state.phase = AgentState.Phase.FINAL_ANSWER
                        continue
                    }
                    if (reply.calls.isEmpty()) {
                        if (reply.text.isNotBlank()) return reply
                        check(state.successfulCreations.isNotEmpty()) { "模型没有返回可显示的回答。" }
                        return reply.copy(text = appText("创作已完成。"))
                    }
                    // A preview is a terminal text-only action. Never dispatch sibling media calls.
                    val draft = reply.calls.firstOrNull { it.name == CharacterDraft.TOOL }
                    state.accept(if (draft != null && CharacterDraft.TOOL in registry.toolNames)
                        reply.copy(calls = listOf(draft)) else reply, route)
                }
                AgentState.Phase.DISPATCH -> {
                    val call = state.pending.first()
                    try {
                        val output = registry.execute(call, state)
                        registry.characterDraft?.let { draft ->
                            currentCoroutineContext().ensureActive()
                            request.onEvent(ChatResponseEvent.CharacterPreview(draft))
                            return ModelReply(draft.summary, finishReason = "stop")
                        }
                        state.record(output)
                    } catch (error: ModelRejection) {
                        if (error.parameter != ModelRejection.Parameter.NATIVE_SEARCH ||
                            !route.webSearchEnabled || call.name != "use_native_web_search") throw error
                        // Keep this call pending. Save the new tool set before dispatching its fallback.
                        state.nativeDisabled = true
                        registry.disableNativeSearch()
                    }
                }
                AgentState.Phase.FINAL_ANSWER -> {
                    val final = if (state.messages.isEmpty()) route.copy(webResearch = null, reasoningPreference = reasoning) else {
                        request.onEvent(ChatResponseEvent.Status(appText("正在根据工具结果回答…")))
                        route.copy(webSearchEnabled = false, reasoningPreference = reasoning)
                    }
                    try {
                        return client.sample(ModelStep(final, state.messages.toList(), evidence = state.evidence, previousTrim = state.omitted))
                    } catch (error: ModelRejection) {
                        when {
                            error.parameter == ModelRejection.Parameter.NATIVE_SEARCH && final.webSearchEnabled -> {
                                state.nativeDisabled = true
                                registry.disableNativeSearch()
                                prefetch()
                                state.phase = AgentState.Phase.SAMPLING
                            }
                            error.parameter == ModelRejection.Parameter.REASONING &&
                                reasoning == ReasoningPreference.LOWEST_SUPPORTED ->
                                reasoning = ReasoningPreference.PROVIDER_DEFAULT
                            else -> throw error
                        }
                    }
                }
            }
        }
    }
}
