package com.xhyyxl.paperbutterfly

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class GenerativeReplyContractTest {
    @Serializable
    private data class Fixture(val name: String, val events: List<Event>, val expected: List<Block>)

    @Serializable
    private data class Event(val textDelta: String? = null, val draftInvalidated: Boolean = false)

    @Serializable
    private data class Block(val kind: String, val text: String, val closed: Boolean? = null)

    @Test
    fun sharedCasesPreserveOrderAfterTransportReassembly() {
        val cases = requireNotNull(javaClass.getResourceAsStream("/generative-reply-stream.json"))
            .bufferedReader().use { Json.decodeFromString<List<Fixture>>(it.readText()) }

        for (fixture in cases) {
            val reply = buildString {
                for (event in fixture.events) {
                    if (event.draftInvalidated) setLength(0)
                    event.textDelta?.let { append(it) }
                }
            }
            assertEquals(fixture.name, fixture.expected, splitCommittedText(reply))
        }
    }

    // Reference consumer for the Android whole-response transport. The app still uses native Widgets.
    private fun splitCommittedText(reply: String): List<Block> = buildList {
        val buffer = StringBuilder()
        var openUi = false
        var ordinaryFence: String? = null
        for (line in Regex("[^\\n]*\\n|[^\\n]+").findAll(reply).map { it.value }) {
            val marker = line.trim()
            val activeFence = ordinaryFence
            when {
                activeFence != null -> {
                    buffer.append(line)
                    if (marker.length >= activeFence.length && marker.all { it == activeFence.first() }) {
                        ordinaryFence = null
                    }
                }
                openUi && marker == "```" -> {
                    add(Block("openui", buffer.toString(), closed = true))
                    buffer.clear()
                    openUi = false
                }
                !openUi && marker == "```openui-lang" -> {
                    if (buffer.isNotEmpty()) add(Block("markdown", buffer.toString()))
                    buffer.clear()
                    openUi = true
                }
                else -> {
                    buffer.append(line)
                    if (!openUi) {
                        ordinaryFence = Regex("^(`{3,}|~{3,})").find(marker)?.value
                    }
                }
            }
        }
        if (openUi) add(Block("openui", buffer.toString(), closed = false))
        else if (buffer.isNotEmpty()) add(Block("markdown", buffer.toString()))
    }
}
