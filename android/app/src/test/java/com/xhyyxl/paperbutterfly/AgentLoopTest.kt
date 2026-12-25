package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AgentLoopTest {
    private val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://example.test")
    private val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "model")
    private val submitted = mutableListOf<String>()
    private var firstIntent: String? = null
    private var saved: String? = null
    private class Disconnect : Exception()

    private fun guide(language: String) = checkNotNull(BundledSkill.parse(
        checkNotNull(javaClass.getResource("/$language/paperbutterfly-docs/SKILL.md")).readText()
    ))

    @Test fun guideTopicsMatchAcrossLanguagesAndRejectUnknownInput() {
        val zh = guide("zh-Hans")
        val en = guide("en")
        assertEquals(zh.topics.keys, en.topics.keys)
        assertTrue(zh.topics.getValue("image_search").contains("保存博查 API Key"))
        assertTrue(en.topics.getValue("image_search").contains("Save Bocha API Key"))
        for (input in listOf("""{"name":"paperbutterfly-docs","topic":"../../key"}""",
            """{"name":"other","topic":"cards"}""",
            """{"name":"paperbutterfly-docs","topic":"cards","path":"x"}""", "invalid")) {
            assertEquals("""{"error":"invalid_skill_or_topic"}""", zh.read(input))
        }
    }

    @Test fun guideCheckpointResumesPendingReadAndPreservesOldToolSet() = runBlocking {
        fun checkpoint() = AgentCheckpoint("answer", model, provider, saved, 0) { saved = Json.encodeToString(it) }
        val client = ModelClient { step ->
            assertEquals(2, step.transcript.size)
            assertFalse(step.hasRemoteTools)
            ModelReply("done")
        }
        val store = checkpoint()
        val initial = ChatRequest(provider, model, null, emptyList())
        val original = ToolRegistry(client, initial, null)
        assertTrue(original.toolNames.isEmpty())
        store.commit(AgentState(3), original)
        val creator = checkNotNull(BundledSkill.parse(
            checkNotNull(javaClass.getResource("/en/character-creator/SKILL.md")).readText(), "character-creator"))
        val request = initial.copy(appGuide = guide("en"), characterCreator = creator, agentCheckpoint = checkpoint())
        assertTrue(ToolRegistry(client, request, null).toolNames.isEmpty())

        val fresh = request.copy(agentCheckpoint = store)
        val state = AgentState(3)
        val call = AgentToolCall("help", "read_skill", """{"name":"paperbutterfly-docs","topic":"cards"}""")
        state.accept(ModelReply("", calls = listOf(call)), fresh)
        store.commit(state, ToolRegistry(client, fresh, null))
        AgentLoop(client).run(request.copy(agentCheckpoint = checkpoint()))
        val resumed = checkNotNull(checkpoint().restored)
        assertEquals(2, resumed.state.remaining)
        val result = resumed.state.messages.last() as AgentMessage.Result
        assertEquals("help", result.id)
        assertTrue(result.output.contains("PaperButterfly (Android) · cards"))
    }

    private val loop = AgentLoop(ModelClient { step ->
        if (step.transcript.isEmpty()) ModelReply("", calls = listOf(
            AgentToolCall("one", "generate_image", """{"prompt":"blue"}"""),
            AgentToolCall("two", "generate_image", """{"prompt":"red"}""")
        )) else ModelReply(step.transcript.filterIsInstance<AgentMessage.Result>()
            .filter { it.output.contains("generated") }.joinToString(",") { it.id }, finishReason = "stop")
    })

    private suspend fun runTurn(media: Int, interruptBeforeSecond: Boolean = false, failWrite: Boolean = false): String {
        val tools = ChatCreationTools(true, false, true) { _, prompt ->
            submitted.add(prompt)
            if (prompt == "red") throw Disconnect()
            ChatCreationTools.Result.Generated
        }
        val checkpoint = AgentCheckpoint("answer", model, provider, saved, media) { snapshot ->
            if (failWrite && snapshot.state.creationInFlight != null) throw Disconnect()
            saved = Json.encodeToString(snapshot)
            if (snapshot.state.creationInFlight == "one") firstIntent = saved
            if (interruptBeforeSecond && snapshot.state.pending.size == 1) throw Disconnect()
        }
        return loop.run(ChatRequest(provider, model, "fixture-secret", emptyList(), creationTools = tools,
            agentCheckpoint = checkpoint)).text
    }

    @Test fun interruptedBatchResumesRemainingCallsAndReconcilesSavedMedia() = runBlocking {
        try { runTurn(0, interruptBeforeSecond = true); fail() } catch (_: Disconnect) {}
        assertEquals(listOf("blue"), submitted)
        try { runTurn(1); fail() } catch (_: Disconnect) {}
        assertEquals(listOf("blue", "red"), submitted)
        val intent = Json.decodeFromString<AgentSnapshot>(checkNotNull(saved))
        assertEquals(1, intent.state.creationMediaCount)
        assertEquals(6, intent.state.remaining)
        assertEquals("one,two", runTurn(2))
        assertEquals(listOf("blue", "red"), submitted)
    }

    @Test fun unknownSubmissionNeverReplaysAndInvalidCheckpointFailsClosed() = runBlocking {
        try { runTurn(0); fail() } catch (_: Disconnect) {}
        val warning = runTurn(1)
        assertTrue(warning.isNotEmpty())
        assertNotEquals("one,two", warning)
        assertEquals(listOf("blue", "red"), submitted)
        assertFalse(checkNotNull(saved).contains("fixture-secret"))
        assertThrows(IllegalStateException::class.java) {
            AgentCheckpoint("other", model, provider, saved, 1) {}
        }
        val damaged = checkNotNull(saved).replace("\"remaining\":6", "\"remaining\":999")
        assertThrows(IllegalStateException::class.java) {
            AgentCheckpoint("answer", model, provider, damaged, 1) {}
        }
        Unit
    }

    @Test fun twoInterruptionsBetweenMediaAndReceiptDoNotDoubleCount() = runBlocking {
        try { runTurn(0, interruptBeforeSecond = true); fail() } catch (_: Disconnect) {}
        saved = checkNotNull(firstIntent)
        try { runTurn(1); fail() } catch (_: Disconnect) {}
        assertEquals("one,two", runTurn(2))
        assertEquals(listOf("blue", "red"), submitted)
    }

    @Test fun checkpointKeepsPageEvidenceOnceAndOmitsLargeCacheAndKey() = runBlocking {
        val url = java.net.URI("https://example.test/news")
        val page = WebPageFetchResult(url, url, "News", WebPageFetchResult.Outcome.Read("selected", null),
            documentText = "x".repeat(80_000))
        val request = ChatRequest(provider, model, null, emptyList(),
            turnContext = ChatTurnContext(fetchedPages = listOf(page)),
            webResearch = WebResearchOptions("news", bochaApiKey = "secret-key"))
        val store = AgentCheckpoint("answer", model, provider, null, 0) { saved = Json.encodeToString(it) }
        val registry = ToolRegistry(ModelClient { error("unexpected sample") }, request, null)
        store.commit(AgentState(3), registry)
        assertFalse(checkNotNull(saved).contains("secret-key"))
        val restored = checkNotNull(AgentCheckpoint("answer", model, provider, saved, 0) {}.restored)
        assertEquals(WebPageFetchResult.Outcome.Read("selected", null), restored.pages.single().outcome)
        assertNull(restored.pages.single().documentText)
        assertEquals(0, restored.web?.pages?.size)
    }

    @Test fun failedWriteBlocksSubmission() = runBlocking {
        try { runTurn(0, failWrite = true); fail() } catch (_: Disconnect) {}
        assertTrue(submitted.isEmpty())
    }
}
