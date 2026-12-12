package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Card validation may request a separate, tool-free repair after normal completion. */
internal class CardCompletion(private val client: ModelClient) {
    suspend fun finish(request: ChatRequest, text: String, reason: String?): String {
        val prompt = request.turnContext?.cardPrompt ?: return text
        val model = request.model ?: return text
        if (reason != "stop" || !request.allowsGenerativeUI) return text
        val completed = OpenUIRuntime.closeCompletedFence(text)
        val plan = OpenUIRuntime.repairPlan(text, prompt) ?: return completed
        request.onEvent(ChatResponseEvent.Answer)
        val repair = ChatRequest(
            provider = request.provider,
            model = model.copy(maximumOutputTokens = null, temperature = null),
            apiKey = request.apiKey,
            history = listOf(
                MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = plan.instructions),
                MessageEntityStub(role = MessageEntity.ROLE_USER, text = plan.input),
            ),
            allowsGenerativeUI = false,
            reasoningPreference = ReasoningPreference.LOWEST_SUPPORTED,
        )
        return try {
            val repaired = withTimeoutOrNull(15_000) {
                requestCardRepair(repair)?.let { OpenUIRuntime.repairedProgram(it, plan, prompt) }
            } ?: return completed
            completed.replaceRange(plan.start, plan.end, repaired + "\n")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            completed
        }
    }

    private suspend fun requestCardRepair(repair: ChatRequest): String? {
        var request = repair
        while (true) {
            try {
                val reply = client.sample(ModelStep(request.copy(onDraft = { require(it.length <= 8192) })))
                return reply.text.takeIf { reply.finishReason == "stop" }
            } catch (error: ModelRejection) {
                if (error.parameter != ModelRejection.Parameter.REASONING ||
                    request.reasoningPreference != ReasoningPreference.LOWEST_SUPPORTED
                ) throw error
                request = request.copy(reasoningPreference = ReasoningPreference.PROVIDER_DEFAULT)
            }
        }
    }
}
