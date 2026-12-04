package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import java.net.URI

internal fun ProviderProfileEntity.isOfficialDeepSeek(): Boolean =
    runCatching { URI(baseUrl.trim()).host.equals("api.deepseek.com", ignoreCase = true) }.getOrDefault(false)

internal data class BudgetedHistory(val messages: List<MessageEntityStub>, val omittedMessages: Int)

internal const val FALLBACK_CONTEXT_WINDOW_TOKENS = 16_384

private val deepSeekLongContextModels = setOf(
    "deepseek-flash", "deepseek-v4-pro", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp"
)

internal fun ProviderProfileEntity.knownContextWindowTokens(modelIdentifier: String): Int? =
    1_048_576.takeIf { isOfficialDeepSeek() && modelIdentifier in deepSeekLongContextModels }

internal fun budgetChatHistory(
    history: List<MessageEntityStub>,
    provider: ProviderProfileEntity,
    model: ModelProfileEntity,
    reservedInputTokens: Long = 0
): BudgetedHistory {
    val eligible = history.filterNot {
        it.role == MessageEntity.ROLE_ASSISTANT &&
            (it.status != MessageEntity.STATUS_COMPLETED || it.text.isBlank())
    }
    val knownWindow = model.contextWindowTokens?.takeIf { it > 0 }
        ?: provider.knownContextWindowTokens(model.modelIdentifier)
    val contextWindow = (knownWindow ?: FALLBACK_CONTEXT_WINDOW_TOKENS).toLong()
    val outputBudget = model.maximumOutputTokens?.takeIf { it > 0 }?.toLong() ?: minOf(2_048L, contextWindow / 2)
    val maximumReservation = if (knownWindow == null) contextWindow / 2 else contextWindow
    val inputBudget = contextWindow - minOf(outputBudget, maximumReservation)
    val estimatedTokens = eligible.map { message ->
        val asciiBytes = message.text.count { it.code < 128 }.toLong()
        val otherBytes = message.text.toByteArray(Charsets.UTF_8).size - asciiBytes
        val textTokens = (asciiBytes + 2) / 3 + (otherBytes + 1) / 2
        val imageTokens = if (model.hasVisionCapability()) message.imageAttachments.size * 1_024L else 0
        8 + textTokens + imageTokens
    }

    val turns = mutableListOf<MutableList<Int>>()
    val systemMessages = mutableListOf<Int>()
    for ((index, message) in eligible.withIndex()) {
        when {
            message.role == MessageEntity.ROLE_SYSTEM -> systemMessages.add(index)
            message.role == MessageEntity.ROLE_USER -> turns.add(mutableListOf(index))
            turns.isNotEmpty() -> turns.last().add(index)
        }
    }

    val requiredTurns = turns.indices.filter { index ->
        index == turns.lastIndex || turns[index].any { eligible[it].keepInContext }
    }.toSet()
    val kept = systemMessages.toMutableSet()
    requiredTurns.forEach { kept.addAll(turns[it]) }
    var cost = reservedInputTokens + kept.sumOf { estimatedTokens[it] }
    require(cost <= inputBudget) {
        "当前消息和所选图片超出模型的上下文预算。请拆分输入、减少图片或降低最大输出长度。"
    }
    for (index in turns.indices.reversed()) {
        if (index in requiredTurns) continue
        val turn = turns[index]
        val turnCost = turn.sumOf { estimatedTokens[it] }
        if (cost + turnCost > inputBudget) break
        kept.addAll(turn)
        cost += turnCost
    }

    val messages = eligible.filterIndexed { index, _ -> index in kept }
    val omittedMessages = turns.sumOf { turn -> turn.count { it !in kept } }
    return BudgetedHistory(messages, omittedMessages)
}
