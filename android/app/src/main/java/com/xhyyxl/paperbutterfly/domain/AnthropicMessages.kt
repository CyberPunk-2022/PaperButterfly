package com.xhyyxl.paperbutterfly.domain

import io.ktor.http.URLBuilder
import io.ktor.http.encodedPath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Converts the shared chat pipeline's messages and tool transcript at the HTTP boundary. */
internal object AnthropicMessages {
    const val API_VERSION = "2023-06-01"

    fun endpoint(baseUrl: String, resource: String): String = URLBuilder(baseUrl).apply {
        val prefix = encodedPath.trimEnd('/')
        encodedPath = if (prefix.substringAfterLast('/') == "v1") "$prefix/$resource" else "$prefix/v1/$resource"
    }.buildString()

    fun encode(request: JsonObject, defaultMaxTokens: Int): ByteArray {
        val tools = request.objects("tools").mapNotNull { it.obj("function") }.map { function ->
            buildJsonObject {
                put("name", function.getValue("name"))
                put("description", function.getValue("description"))
                put("input_schema", function.getValue("parameters"))
            }
        }
        val history = request.objects("messages")
        val outgoing = if (tools.isEmpty()) messagesWithToolEvidence(history) else history
        val system = mutableListOf<JsonObject>()
        val messages = mutableListOf<Message>()
        for (message in outgoing) {
            val role = requireNotNull(message.string("role"))
            if (role == "system") {
                system += contentBlocks(message)
                continue
            }
            val blocks = message.string("tool_call_id")?.let { id ->
                mutableListOf(buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", id)
                    put("content", message.string("content").orEmpty())
                })
            } ?: contentBlocks(message).toMutableList()
            for (call in message.objects("tool_calls")) {
                val function = requireNotNull(call.obj("function"))
                // The tool runner already returns an error for invalid arguments. Preserve its call ID.
                val input = runCatching { Json.parseToJsonElement(function.string("arguments").orEmpty()) as? JsonObject }
                    .getOrNull() ?: JsonObject(emptyMap())
                blocks += buildJsonObject {
                    put("type", "tool_use")
                    put("id", requireNotNull(call.string("id")))
                    put("name", requireNotNull(function.string("name")))
                    put("input", input)
                }
            }
            if (blocks.isEmpty()) continue
            val nativeRole = if (role == "assistant") "assistant" else "user"
            val previous = messages.lastOrNull()
            if (previous?.role == nativeRole) previous.content.addAll(blocks)
            else messages += Message(nativeRole, blocks)
        }

        return buildJsonObject {
            put("model", request.getValue("model"))
            put("stream", request.getValue("stream"))
            put("max_tokens", request.string("max_tokens")?.toIntOrNull()?.takeIf { it > 0 } ?: defaultMaxTokens)
            request["temperature"]?.let { put("temperature", it) }
            request["thinking"]?.let { put("thinking", it) }
            request["output_config"]?.let { put("output_config", it) }
            if (system.isNotEmpty()) put("system", JsonArray(system))
            put("messages", JsonArray(messages.map { message ->
                buildJsonObject {
                    put("role", message.role)
                    put("content", JsonArray(message.content))
                }
            }))
            if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        }.toString().encodeToByteArray()
    }

    private fun messagesWithToolEvidence(history: List<JsonObject>): List<JsonObject> {
        val messages = mutableListOf<JsonObject>()
        val calls = mutableMapOf<String, JsonObject>()
        val evidence = mutableListOf<JsonObject>()
        for (message in history) {
            val toolCalls = message.objects("tool_calls")
            val resultId = message.string("tool_call_id")
            when {
                toolCalls.isNotEmpty() -> for (call in toolCalls) {
                    val id = call.string("id")
                    val function = call.obj("function")
                    if (id != null && function != null) calls[id] = function
                }
                resultId != null -> evidence += buildJsonObject {
                    calls[resultId]?.forEach { (key, value) -> put(key, value) }
                    put("result", message.string("content").orEmpty())
                }
                else -> messages += message
            }
        }
        if (evidence.isNotEmpty()) {
            // Some gateways continue an assistant tool turn even after tools are removed.
            messages += buildJsonObject {
                put("role", "user")
                put("content", "【本轮工具取得的资料】\n" + JsonArray(evidence))
            }
        }
        return messages
    }

    private data class Message(val role: String, val content: MutableList<JsonObject>)

    private fun contentBlocks(message: JsonObject): List<JsonObject> {
        val text = message.string("content")
        if (text != null) return if (text.isEmpty()) emptyList() else listOf(buildJsonObject {
            put("type", "text")
            put("text", text)
        })
        return message.objects("content").mapNotNull { part ->
            val partText = part.string("text")
            if (partText != null) return@mapNotNull part.takeIf { partText.isNotEmpty() }
            val url = part.obj("image_url")?.string("url").orEmpty()
            val delimiter = url.indexOf(";base64,")
            require(url.startsWith("data:") && delimiter >= "data:".length) { "Anthropic 需要可读取的内联图片。" }
            buildJsonObject {
                put("type", "image")
                put("source", buildJsonObject {
                    put("type", "base64")
                    put("media_type", url.substring("data:".length, delimiter))
                    put("data", url.substring(delimiter + ";base64,".length))
                })
            }
        }
    }

    class Response {
        private val toolIndices = mutableMapOf<Int, Int>()

        fun translate(payload: String): String? {
            val event = Json.parseToJsonElement(payload) as? JsonObject
                ?: error("Anthropic 需要 JSON 对象。")
            return when (event.string("type")) {
                "content_block_start" -> {
                    val index = event.string("index")?.toIntOrNull() ?: return null
                    val block = event.obj("content_block") ?: return null
                    if (block.string("type") == "tool_use") {
                        val slot = toolIndices.getOrPut(index) { toolIndices.size }
                        toolChunk(toolCall(block, slot, streaming = true))
                    } else textChunk(block, "text", "thinking")
                }
                "content_block_delta" -> {
                    val delta = event.obj("delta") ?: return null
                    if (delta.string("type") == "input_json_delta") {
                        val slot = toolIndices[event.string("index")?.toIntOrNull()] ?: return null
                        toolChunk(buildJsonObject {
                            put("index", slot)
                            put("function", buildJsonObject { put("arguments", delta.string("partial_json").orEmpty()) })
                        })
                    } else textChunk(delta, "text_delta", "thinking_delta")
                }
                "message_delta" -> chunk(stop = event.obj("delta")?.string("stop_reason"))
                "message" -> {
                    val blocks = event.objects("content")
                    val calls = blocks.filter { it.string("type") == "tool_use" }.mapIndexed { index, block ->
                        toolCall(block, index, streaming = false)
                    }
                    chunk(buildJsonObject {
                        put("content", blocks.mapNotNull { it.string("text") }.joinToString(""))
                        put("reasoning_content", blocks.mapNotNull { it.string("thinking") }.joinToString(""))
                        if (calls.isNotEmpty()) put("tool_calls", JsonArray(calls))
                    }, event.string("stop_reason"))
                }
                "error" -> payload
                null -> error("Anthropic 响应缺少事件类型。")
                else -> null
            }
        }

        private fun textChunk(block: JsonObject, textType: String, thinkingType: String): String? =
            when (block.string("type")) {
                textType -> chunk(JsonObject(mapOf("content" to JsonPrimitive(block.string("text").orEmpty()))))
                thinkingType -> chunk(JsonObject(mapOf("reasoning_content" to JsonPrimitive(block.string("thinking").orEmpty()))))
                else -> null
            }

        private fun toolCall(block: JsonObject, index: Int, streaming: Boolean): JsonObject {
            val id = requireNotNull(block.string("id")) { "Anthropic 返回了无效的工具请求。" }
            val name = requireNotNull(block.string("name")) { "Anthropic 返回了无效的工具请求。" }
            val input = block.obj("input") ?: JsonObject(emptyMap())
            return buildJsonObject {
                put("index", index)
                put("id", id)
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", name)
                    put("arguments", if (streaming && input.isEmpty()) "" else input.toString())
                })
            }
        }

        private fun toolChunk(call: JsonObject): String? = chunk(buildJsonObject {
            put("tool_calls", JsonArray(listOf(call)))
        })

        private fun chunk(delta: JsonObject = JsonObject(emptyMap()), stop: String? = null): String? {
            if (delta.isEmpty() && stop == null) return null
            val choice = buildJsonObject {
                put("delta", delta)
                if (stop != null) put("finish_reason", if (stop == "end_turn" || stop == "stop_sequence") "stop" else stop)
            }
            return JsonObject(mapOf("choices" to JsonArray(listOf(choice)))).toString()
        }
    }
}
