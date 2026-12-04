package com.xhyyxl.paperbutterfly.domain

/**
 * Server-Sent Event 数据结构
 */
data class ServerSentEvent(
    val event: String? = null,
    val data: String,
    val id: String? = null
)

/**
 * Server-Sent Event 解析器。解析多行 SSE 数据流。
 */
class ServerSentEventParser {
    private var event: String? = null
    private val dataLines = mutableListOf<String>()
    private var id: String? = null

    fun consume(line: String): ServerSentEvent? {
        val trimmedLine = line.trim()
        if (trimmedLine.isEmpty()) {
            return dispatch()
        }

        if (trimmedLine.startsWith(":")) {
            return null
        }

        val separator = trimmedLine.indexOf(":")
        val field: String
        val value: String

        if (separator != -1) {
            field = trimmedLine.substring(0, separator).trim()
            val rawValue = trimmedLine.substring(separator + 1)
            value = if (rawValue.startsWith(" ")) rawValue.substring(1) else rawValue
        } else {
            field = trimmedLine
            value = ""
        }

        when (field) {
            "event" -> event = value
            "data" -> dataLines.add(value)
            "id" -> id = value
        }

        return null
    }

    fun finish(): ServerSentEvent? {
        return dispatch()
    }

    private fun dispatch(): ServerSentEvent? {
        if (dataLines.isEmpty()) {
            event = null
            id = null
            return null
        }

        val serverEvent = ServerSentEvent(
            event = event,
            data = dataLines.joinToString("\n"),
            id = id
        )

        event = null
        dataLines.clear()
        id = null
        return serverEvent
    }
}
