package com.xhyyxl.paperbutterfly.domain

internal enum class ChatAPIFormat(val storedValue: String, val label: String) {
    OPENAI("openai_compatible", "OpenAI"),
    ANTHROPIC("anthropic", "Anthropic");

    companion object {
        fun from(value: String): ChatAPIFormat = entries.firstOrNull { it.storedValue == value } ?: OPENAI
    }
}
