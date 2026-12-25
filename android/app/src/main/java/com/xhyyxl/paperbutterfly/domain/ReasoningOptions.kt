package com.xhyyxl.paperbutterfly.domain

import kotlinx.serialization.Serializable
import java.net.URI
import java.util.Locale

/** Wire parameters for the lowest reasoning mode supported by a model at this endpoint. */
internal data class ReasoningOptions(
    val thinking: Thinking? = null,
    val reasoningEffort: String? = null,
    val outputConfig: OutputConfig? = null,
    val enableThinking: Boolean? = null,
) {
    @Serializable
    data class Thinking(val type: String)

    @Serializable
    data class OutputConfig(val effort: String)

    fun isRejected(status: Int, detail: String): Boolean {
        if (status !in listOf(200, 400, 422)) return false
        val message = detail.lowercase(Locale.ROOT)
        val words = errorWords.findAll(message).map { it.value }.toSet()
        val rejectedField = (thinking != null && "thinking" in words) ||
            (reasoningEffort != null && "reasoning_effort" in words) ||
            (outputConfig != null && ("output_config" in words || "effort" in words)) ||
            (enableThinking != null && "enable_thinking" in words)
        return rejectedField && rejectionTerms.any { it in message }
    }

    companion object {
        private val errorWords = Regex("[\\p{L}\\p{N}_]+")
        private val rejectionTerms = listOf(
            "unsupported", "not support", "unknown", "unrecognized", "unexpected", "not allowed",
            "not permitted", "invalid", "extra inputs", "extra_forbidden", "cannot be disabled",
            "不支持", "无效", "未知", "不允许",
        )
        private val disabled = ReasoningOptions(thinking = Thinking("disabled"))

        fun resolve(preference: ReasoningPreference, modelId: String, baseUrl: String, format: ChatAPIFormat): ReasoningOptions {
            if (preference != ReasoningPreference.LOWEST_SUPPORTED) return ReasoningOptions()
            val model = modelId.lowercase(Locale.ROOT)
            val host = runCatching { URI(baseUrl).host?.lowercase(Locale.ROOT) }.getOrNull()
            val isOfficialMiniMax = host == "api.minimax.io" || host == "api.minimaxi.com"
            fun matches(vararg families: String): Boolean = families.any { model == it || model.startsWith("$it-") }
            val claudeCanDisableThinking = matches("claude-haiku-5-5", "claude-opus-4", "claude-sonnet-4", "claude-haiku-4") ||
                listOf("claude-opus-5", "claude-sonnet-5").any { family ->
                    val suffix = model.removePrefix("$family-")
                    model == family || (suffix.length == 8 && suffix.all(Char::isDigit))
                }

            // Native Messages remains the selected protocol on custom gateways.
            if (format == ChatAPIFormat.ANTHROPIC) {
                return when {
                    isOfficialMiniMax && matches("minimax-m4", "minimax-m3.1-flash") ->
                        ReasoningOptions(outputConfig = OutputConfig("low"))
                    isOfficialMiniMax && matches("minimax-m3") -> disabled
                    matches("claude-opus-5-5", "claude-fable-5", "claude-mythos-5", "claude-mythos-preview") ->
                        ReasoningOptions(outputConfig = OutputConfig("low"))
                    matches("claude-sonnet-5-5") ->
                        ReasoningOptions(thinking = Thinking("between_tools"), outputConfig = OutputConfig("low"))
                    claudeCanDisableThinking -> disabled
                    host == "api.deepseek.com" -> disabled
                    else -> ReasoningOptions()
                }
            }

            when (host) {
                "api.deepseek.com" -> return disabled
                "api.anthropic.com" -> {
                    // The OpenAI compatibility endpoint documents the thinking extension.
                    if (matches("claude-sonnet-5-5")) return ReasoningOptions(thinking = Thinking("between_tools"))
                    if (claudeCanDisableThinking) return disabled
                }
                "api.openai.com" -> {
                    if ("-chat" in model || model.endsWith("-pro")) return ReasoningOptions()
                    if (matches("gpt-5.1", "gpt-5.2", "gpt-5.4", "gpt-5.5", "gpt-5.6", "gpt-6.1-terra", "gpt-6-luna")) {
                        return ReasoningOptions(reasoningEffort = "none")
                    }
                    if (matches("gpt-5", "gpt-5-mini", "gpt-5-nano")) return ReasoningOptions(reasoningEffort = "minimal")
                    if (matches("o1", "o3", "o4-mini", "gpt-6-astra", "gpt-6.1-sol", "gpt-6.2")) {
                        return ReasoningOptions(reasoningEffort = "low")
                    }
                }
                "open.bigmodel.cn", "api.z.ai" -> {
                    if (matches("glm-5.3", "glm-5.4")) {
                        return ReasoningOptions(thinking = Thinking("enabled"), reasoningEffort = "low")
                    }
                    if (matches("glm-4.5", "glm-4.6", "glm-4.7", "glm-5", "glm-5.1", "glm-5.2")) return disabled
                }
                "ark.cn-beijing.volces.com" -> {
                    if (matches("doubao-seed-1-6", "doubao-seed-1-8", "doubao-seed-2-0", "doubao-seed-2-1")) return disabled
                }
                "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com" -> {
                    if (isHybridQwen(model) || matches("deepseek-v4-pro")) return ReasoningOptions(enableThinking = false)
                }
                "qianfan.baidubce.com" -> {
                    if (matches("ernie-5.5-flash-preview", "ernie-light-dt-1.0",
                            "deepseek-v4-pro", "deepseek-v4.1-flash", "deepseek-v4-flash-0731",
                            "glm-5", "glm-5.1", "glm-5.2")) return disabled
                    if (model.startsWith("qwen3-") && isHybridQwen(model)) return ReasoningOptions(enableThinking = false)
                }
                "generativelanguage.googleapis.com" -> {
                    if (matches("gemini-2.5-flash")) return ReasoningOptions(reasoningEffort = "none")
                    if (matches("gemini-3-flash", "gemini-3.1-flash-lite")) return ReasoningOptions(reasoningEffort = "minimal")
                    if (matches("gemini-2.5-pro", "gemini-3-pro", "gemini-3.1-pro", "gemini-3.8-flash", "gemini-4")) {
                        return ReasoningOptions(reasoningEffort = "low")
                    }
                }
                "api.moonshot.cn", "api.moonshot.ai" -> {
                    if (matches("kimi-k2.5", "kimi-k2.6")) return disabled
                }
                "api.x.ai", "api.grok.com" -> {
                    if (matches("grok-4.3")) return ReasoningOptions(reasoningEffort = "none")
                    if (matches("grok-4.5", "grok-4.6", "grok-4.7")) return ReasoningOptions(reasoningEffort = "low")
                }
                "api.minimax.io", "api.minimaxi.com" -> {
                    if (matches("minimax-m4", "minimax-m3.1-flash")) return ReasoningOptions(reasoningEffort = "low")
                    if (matches("minimax-m3")) return disabled
                }
            }
            return ReasoningOptions()
        }

        private fun isHybridQwen(model: String): Boolean {
            if ("-thinking" in model || "-instruct" in model) return false
            return listOf(
                "qwen4-max", "qwen4-35b-a3b", "qwen3.8-", "qwen3.7-", "qwen3.6-", "qwen3.5-",
                "qwen3-235b-a22b", "qwen3-32b", "qwen3-30b-a3b", "qwen3-14b",
                "qwen3-8b", "qwen3-4b", "qwen-plus-2025-04-28",
            ).any { if (it.endsWith("-")) model.startsWith(it) else model == it || model.startsWith("$it-") }
        }
    }
}
