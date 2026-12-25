package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.TurnEvent
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import com.xhyyxl.paperbutterfly.domain.TurnEventPayload
import com.xhyyxl.paperbutterfly.domain.TurnProcessRow
import com.xhyyxl.paperbutterfly.domain.TurnView
import com.xhyyxl.paperbutterfly.domain.UserMessagePayload
import com.xhyyxl.paperbutterfly.domain.processRows
import com.xhyyxl.paperbutterfly.domain.ActivityKind
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatActivity
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.ImageDisplaySearchResult
import com.xhyyxl.paperbutterfly.domain.ChatCreationTools
import com.xhyyxl.paperbutterfly.domain.CharacterDraft
import com.xhyyxl.paperbutterfly.domain.ChatImageCards
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.domain.ChatImageSearch
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ChatWebTurn
import com.xhyyxl.paperbutterfly.domain.referenceSources
import com.xhyyxl.paperbutterfly.domain.AgentCheckpoint
import com.xhyyxl.paperbutterfly.domain.BundledSkill
import com.xhyyxl.paperbutterfly.domain.AgentLoop
import com.xhyyxl.paperbutterfly.domain.AgentSnapshot
import com.xhyyxl.paperbutterfly.domain.ModelClient
import com.xhyyxl.paperbutterfly.domain.AgentToolCall
import com.xhyyxl.paperbutterfly.domain.ModelStep
import com.xhyyxl.paperbutterfly.domain.WebResearchTool
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatResponseEvent
import com.xhyyxl.paperbutterfly.domain.ChatTurnContext
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.domain.ReasoningPreference
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.domain.SearchPhase
import com.xhyyxl.paperbutterfly.domain.WebPageReader
import com.xhyyxl.paperbutterfly.domain.WebPageFetchResult
import com.xhyyxl.paperbutterfly.domain.WebResearchOptions
import com.xhyyxl.paperbutterfly.domain.WebResearchSession
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.http.encodedPath
import io.ktor.serialization.kotlinx.json.json
import java.time.ZonedDateTime
import java.net.URI
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

class OpenAICompatibleProviderTest {
    private fun agent(client: HttpClient): AgentLoop =
        AgentLoop(ModelClient(OpenAICompatibleProvider(client)::sample), searchClient = client)


    private fun guide() = checkNotNull(BundledSkill.parse(
        checkNotNull(javaClass.getResource("/en/paperbutterfly-docs/SKILL.md")).readText()
    ))

    @Test fun characterToolReturnsOneEditableDraftAndIgnoresSiblingGeneration() = runBlocking {
        fun creator(language: String) = checkNotNull(BundledSkill.parse(
            checkNotNull(javaClass.getResource("/$language/character-creator/SKILL.md")).readText(), "character-creator"))
        assertEquals(CharacterDraft.fields, creator("zh-Hans").topics.keys)
        val setting = "雨".repeat(850)
        val arguments = """{"name":"Lin","setting":"$setting","greeting":"Hello"}"""
        assertEquals(null, CharacterDraft.parse("""{"name":"Lin","setting":"owner","greeting":"Hello","avatar":"URL"}"""))
        assertEquals(null, CharacterDraft.parse("""{"name":"Lin","setting":"owner","greeting":" "}"""))
        val tools = ChatCreationTools(true, false, true) { _, _ -> error("A character draft must never generate media") }
        val engine = MockEngine { request ->
            val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val functions = Json.parseToJsonElement(raw).jsonObject.getValue("tools").jsonArray
                .map { it.jsonObject.getValue("function").jsonObject }
            val tool = functions.single { it.getValue("name").jsonPrimitive.content == "create_character" }
            val params = tool.getValue("parameters").jsonObject
            assertEquals(CharacterDraft.fields, params.getValue("properties").jsonObject.keys)
            assertEquals(CharacterDraft.required, params.getValue("required").jsonArray.map { it.jsonPrimitive.content })
            val encoded = JsonPrimitive(arguments)
            respond("""{"choices":[{"message":{"tool_calls":[{"id":"image","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"portrait\"}"}},{"id":"role","type":"function","function":{"name":"create_character","arguments":$encoded}}]},"finish_reason":"tool_calls"}]}""")
        }
        HttpClient(engine).use { client ->
            val drafts = mutableListOf<CharacterDraft>()
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "Make a character")))
                .copy(characterCreator = creator("en"), creationTools = tools, onEvent = {
                    if (it is ChatResponseEvent.CharacterPreview) drafts += it.draft
                })
            val answer = agent(client).respond(request)
            assertEquals(listOf(checkNotNull(CharacterDraft.parse(arguments))), drafts)
            assertEquals(drafts.single().summary, answer)
        }
    }

    @Test fun onlyRequestedGuideSectionReachesModelWithoutWebTools() = runBlocking {
        var requests = 0
        val engine = MockEngine { request ->
            val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(raw).jsonObject
            val tool = payload.getValue("tools").jsonArray.single().jsonObject.getValue("function").jsonObject
            assertEquals("read_skill", tool.getValue("name").jsonPrimitive.content)
            if (++requests == 1) {
                assertTrue("paperbutterfly-docs" in raw && "cards" in raw)
                assertFalse("Experimental Features" in raw)
                respond("""{"choices":[{"message":{"tool_calls":[{"id":"doc","type":"function","function":{"name":"read_skill","arguments":"{\"name\":\"paperbutterfly-docs\",\"topic\":\"cards\"}"}}]},"finish_reason":"tool_calls"}]}""")
            } else {
                val result = payload.getValue("messages").jsonArray.last().jsonObject
                assertEquals("doc", result.getValue("tool_call_id").jsonPrimitive.content)
                val body = result.getValue("content").jsonPrimitive.content
                assertTrue("Settings → Experimental Features → Generative UI" in body)
                assertFalse("Bocha" in body)
                respond("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""")
            }
        }
        HttpClient(engine).use { client ->
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "How do I enable charts?")))
                .copy(appGuide = guide(), onEvent = { assertFalse(it is ChatResponseEvent.ResearchActivity) })
            assertEquals("ok", agent(client).respond(request))
            assertEquals(2, requests)
        }
    }

    @Test fun guideRejectionFallsBackToOrdinaryChat() = runBlocking {
        var requests = 0
        val engine = MockEngine { request ->
            val payload = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            if (++requests == 1) {
                assertTrue("tools" in payload)
                respond("""{"error":{"message":"tools are not supported"}}""", HttpStatusCode.BadRequest)
            } else {
                assertFalse("tools" in payload)
                respond("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""")
            }
        }
        HttpClient(engine).use { client ->
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "Hello"))).copy(appGuide = guide())
            assertEquals("ok", agent(client).respond(request))
            assertEquals(2, requests)
        }
    }

    @Test fun toolSamplingDoesNotSendLowestReasoningParameters() = runBlocking {
        val engine = MockEngine { request ->
            val payload = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertTrue("tools" in payload)
            assertFalse(payload.keys.any { it in setOf("thinking", "reasoning_effort", "output_config", "enable_thinking") })
            respond("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""")
        }
        HttpClient(engine).use { client ->
            val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://api.openai.com/v1")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "gpt-5-mini")
            val request = ChatRequest(provider, model, null, listOf(MessageEntityStub(role = "user", text = "Test")),
                webResearch = WebResearchOptions("Test", bochaApiKey = "fixture"), reasoningPreference = ReasoningPreference.LOWEST_SUPPORTED)
            assertEquals("ok", agent(client).respond(request))
        }
    }

    @Test fun oneSampleReturnsToolCallAndUsageWithoutDispatching() = runBlocking {
        var requests = 0
        val client = HttpClient(MockEngine {
            requests++
            respond("""
                data: {"choices":[{"delta":{"content":"draft","tool_calls":[{"index":0,"id":"a","type":"function","function":{"name":"web_search","arguments":"{\"query\":"}}]}}]}

                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"price\"}"}}]},"finish_reason":"tool_calls"}]}

                data: {"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":20}}

                data: [DONE]

            """.trimIndent(), headers = headersOf("Content-Type", "text/event-stream"))
        })
        try {
            val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://example.test")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "test")
            val input = ChatRequest(provider, model, null, listOf(MessageEntityStub(role = "user", text = "price")))
            val step = ModelStep(input, tools = listOf(WebResearchTool.function("web_search", "search", emptyMap())))
            val result = OpenAICompatibleProvider(client).sample(step)
            assertEquals(1, requests)
            assertEquals(listOf(AgentToolCall("a", "web_search", """{"query":"price"}""")), result.calls)
            assertEquals("draft", result.text)
            assertEquals("tool_calls", result.finishReason)
            assertEquals(100, result.inputTokens)
            assertEquals(20, result.outputTokens)
        } finally { client.close() }
    }

    @Test
    fun lowestReasoningIsEncodedForTheSelectedEndpointAndModel() = runBlocking {
        data class Route(val host: String, val model: String, val wire: String, val native: Boolean = false)
        val routes = listOf(
            Route("example.com", "claude-opus-5-5", """{"output_config":{"effort":"low"}}""", native = true),
            Route("example.com", "claude-sonnet-5-5", """{"thinking":{"type":"between_tools"},"output_config":{"effort":"low"}}""", native = true),
            Route("example.com", "claude-sonnet-4-6", """{"thinking":{"type":"disabled"}}""", native = true),
            Route("example.com", "claude-opus-5-unknown", "{}", native = true),
            Route("example.com", "claude-opus-5-5", "{}"),
            Route("api.anthropic.com", "claude-opus-5-5", "{}"),
            Route("api.deepseek.com", "deepseek-flash", """{"thinking":{"type":"disabled"}}"""),
            Route("api.openai.com", "gpt-5-mini", """{"reasoning_effort":"minimal"}"""),
            Route("api.openai.com", "gpt-5.5", """{"reasoning_effort":"none"}"""),
            Route("api.openai.com", "o3", """{"reasoning_effort":"low"}"""),
            Route("ark.cn-beijing.volces.com", "doubao-seed-2-1-lite-260915", """{"thinking":{"type":"disabled"}}"""),
            Route("open.bigmodel.cn", "glm-5.3-flash", """{"thinking":{"type":"enabled"},"reasoning_effort":"low"}"""),
            Route("dashscope.aliyuncs.com", "qwen3.6-plus", """{"enable_thinking":false}"""),
            Route("dashscope.aliyuncs.com", "qwen3-235b-a22b-thinking-2507", "{}"),
            Route("qianfan.baidubce.com", "ernie-5.5-flash-preview", """{"thinking":{"type":"disabled"}}"""),
            Route("generativelanguage.googleapis.com", "gemini-3-flash-preview", """{"reasoning_effort":"minimal"}"""),
            Route("api.moonshot.ai", "kimi-k2.6", """{"thinking":{"type":"disabled"}}"""),
            Route("api.x.ai", "grok-4.7", """{"reasoning_effort":"low"}"""),
            Route("api.grok.com", "grok-4.7", """{"reasoning_effort":"low"}"""),
            Route("api.minimax.io", "MiniMax-M4", """{"reasoning_effort":"low"}"""),
            Route("api.minimax.io", "MiniMax-M4", """{"output_config":{"effort":"low"}}""", native = true),
        )
        for (route in routes) {
            for (preference in ReasoningPreference.entries) {
                val engine = MockEngine { request ->
                    val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
                    val fields = body.filterKeys { it in setOf("thinking", "reasoning_effort", "output_config", "enable_thinking") }
                    val expected = if (preference == ReasoningPreference.LOWEST_SUPPORTED) route.wire else "{}"
                    assertEquals("${route.host} ${route.model} $preference", Json.parseToJsonElement(expected).jsonObject, fields)
                    if (route.native) {
                        respond("""{"type":"message","content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}""")
                    } else {
                        respond("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""")
                    }
                }
                HttpClient(engine).use { client ->
                    val provider = ProviderProfileEntity(name = "Test", providerType = if (route.native) "anthropic" else "openai_compatible",
                        baseUrl = "https://${route.host}/v1")
                    val model = ModelProfileEntity(providerId = provider.id, displayName = route.model, modelIdentifier = route.model)
                    val request = ChatRequest(provider, model, null, listOf(MessageEntityStub(role = "user", text = "Test")),
                        reasoningPreference = preference)
                    assertEquals("ok", agent(client).respond(request))
                }
            }
        }
    }

    @Test
    fun anthropicUsesNativeModelDiscoveryStreamingAndDirectRequests() = runBlocking {
        var completions = 0
        val engine = MockEngine { request ->
            assertEquals("fixture-key", request.headers["x-api-key"])
            assertEquals("2023-06-01", request.headers["anthropic-version"])
            assertEquals(null, request.headers["Authorization"])
            if (request.method == io.ktor.http.HttpMethod.Get) {
                assertEquals("/proxy/v1/models", request.url.encodedPath)
                respond("""{"data":[{"id":"claude-test","display_name":"Claude Test"}]}""")
            } else {
                completions++
                assertEquals("/proxy/v1/messages", request.url.encodedPath)
                val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                val body = Json.parseToJsonElement(raw).jsonObject
                assertEquals("2048", body.getValue("max_tokens").jsonPrimitive.content)
                assertEquals("角色设定", body.getValue("system").jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content)
                val user = body.getValue("messages").jsonArray.single().jsonObject
                assertEquals("user", user.getValue("role").jsonPrimitive.content)
                assertEquals("你好", user.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content)
                if (body.getValue("stream").jsonPrimitive.boolean) {
                    respond("""
                        event: content_block_delta
                        data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"你好"}}

                        event: message_delta
                        data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}

                        event: message_stop
                        data: {"type":"message_stop"}
                    """.trimIndent())
                } else respond("""{"type":"message","content":[{"type":"text","text":"你好"}],"stop_reason":"end_turn"}""")
            }
        }
        HttpClient(engine).use { client ->
            val provider = ProviderProfileEntity(name = "Custom", providerType = "anthropic", baseUrl = "https://example.com/proxy")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Claude Test", modelIdentifier = "claude-test")
            val llm = OpenAICompatibleProvider(client)
            assertEquals("Claude Test", llm.fetchAvailableModels(provider.baseUrl, "fixture-key", provider.providerType).single().displayName)
            val request = ChatRequest(provider, model, "fixture-key", listOf(
                MessageEntityStub(role = "system", text = "角色设定"),
                MessageEntityStub(role = "user", text = "你好")
            ))
            assertEquals("你好", AgentLoop(ModelClient(llm::sample)).respond(request))
            assertEquals("你好", llm.respondDirectly(request))
        }
        assertEquals(2, completions)
    }

    @Test
    fun anthropicToolFragmentsBecomeNativeToolResultOnNextRequest() = runBlocking {
        var requests = 0
        var generated = false
        val engine = MockEngine { request ->
            assertEquals("/v1/messages", request.url.encodedPath)
            val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val body = Json.parseToJsonElement(raw).jsonObject
            if (++requests == 1) {
                val tool = body.getValue("tools").jsonArray
                    .map { it.jsonObject }
                    .first { it["name"]?.jsonPrimitive?.content == "generate_image" }
                assertEquals("generate_image", tool.getValue("name").jsonPrimitive.content)
                assertEquals("object", tool.getValue("input_schema").jsonObject.getValue("type").jsonPrimitive.content)
                respond("""
                    data: {"type":"content_block_start","index":9,"content_block":{"type":"tool_use","id":"toolu_test","name":"generate_image","input":{}}}

                    data: {"type":"content_block_delta","index":9,"delta":{"type":"input_json_delta","partial_json":"{\"prompt\":"}}

                    data: {"type":"content_block_delta","index":9,"delta":{"type":"input_json_delta","partial_json":"\"山水\"}"}}

                    data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}
                """.trimIndent())
            } else {
                val history = body.getValue("messages").jsonArray
                val tool = history[history.lastIndex - 1].jsonObject.getValue("content").jsonArray.last().jsonObject
                assertEquals("tool_use", tool.getValue("type").jsonPrimitive.content)
                assertEquals("山水", tool.getValue("input").jsonObject.getValue("prompt").jsonPrimitive.content)
                val result = history.last().jsonObject.getValue("content").jsonArray.first().jsonObject
                assertEquals("tool_result", result.getValue("type").jsonPrimitive.content)
                assertEquals("toolu_test", result.getValue("tool_use_id").jsonPrimitive.content)
                respond("""{"type":"message","content":[{"type":"text","text":"完成"}],"stop_reason":"end_turn"}""")
            }
        }
        HttpClient(engine).use { client ->
            val provider = ProviderProfileEntity(name = "Custom", providerType = "anthropic", baseUrl = "https://example.com/v1/")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Claude Test", modelIdentifier = "claude-test")
            val creation = ChatCreationTools(imageConfigured = true, videoConfigured = false, allowExecution = true) { _, prompt ->
                assertEquals("山水", prompt)
                generated = true
                ChatCreationTools.Result.Generated
            }
            val llm = agent(client)
            val output = llm.respond(ChatRequest(provider, model, "fixture-key", listOf(
                MessageEntityStub(role = "user", text = "生成山水图")
            ), creationTools = creation))
            assertEquals("完成", output)
        }
        assertEquals(true, generated)
        assertEquals(2, requests)
    }

    @Test
    fun anthropicFinalAnswerGetsEvidenceWithoutAnOpenToolTurn() = runBlocking {
        var modelRequests = 0
        val engine = MockEngine { request ->
            if (request.url.encodedPath == "/v1/web-search") {
                return@MockEngine respond("""
                    {"code":200,"data":{"webPages":{"value":[{"name":"行情样本","url":"https://source.example.com/market","snippet":"样本价格 512 元/克"}]}}}
                """.trimIndent())
            }
            assertEquals("/v1/messages", request.url.encodedPath)
            val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val body = Json.parseToJsonElement(raw).jsonObject
            if (++modelRequests == 1) {
                // report_progress 始终加入工具列表，size 至少为 3
                assertTrue(body.getValue("tools").jsonArray.size >= 3)
                val calls = (1..3).joinToString(",") { i ->
                    """{"type":"tool_use","id":"search-$i","name":"web_search","input":{"query":"行情 $i"}}"""
                }
                return@MockEngine respond("""{"type":"message","content":[$calls],"stop_reason":"tool_use"}""")
            }
            assertEquals(null, body["tools"])
            val system = body.getValue("system").jsonArray.joinToString()
            assertTrue(system.contains("工具阶段已结束"))
            assertTrue(system.contains("OpenUI"))
            val messages = body.getValue("messages").jsonArray
            val blocks = messages.last().jsonObject.getValue("content").jsonArray.map { it.jsonObject }
            assertEquals(listOf("text", "text"), blocks.map { it.getValue("type").jsonPrimitive.content })
            assertEquals("行情走势", blocks.first().getValue("text").jsonPrimitive.content)
            val evidence = blocks.last().getValue("text").jsonPrimitive.content
            assertTrue(evidence.contains("source.example.com/market"))
            assertTrue(evidence.contains("行情 3"))
            respond("""{"type":"message","content":[{"type":"text","text":"根据样本，价格为 512 元/克。"}],"stop_reason":"end_turn"}""")
        }
        HttpClient(engine).use { client ->
            val provider = ProviderProfileEntity(name = "Custom", providerType = "anthropic", baseUrl = "https://example.com")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Claude", modelIdentifier = "claude-test")
            val llm = agent(client)
            val output = llm.respond(ChatRequest(provider, model, "fixture-key", listOf(
                MessageEntityStub(role = "system", text = "可以使用 OpenUI 作答。"),
                MessageEntityStub(role = "user", text = "行情走势")
            ), webResearch = WebResearchOptions(question = "行情走势", bochaApiKey = "fixture")))
            assertEquals("根据样本，价格为 512 元/克。", output)
        }
        assertEquals(2, modelRequests)
    }

    @Test
    fun providerSummaryKeepsLocalReferenceSearchBeforeImageGeneration() {
        val native = ChatActivity("native", ActivityKind.SEARCH, ActivityState.COMPLETED, step = 0, callOrder = 0)
        val summary = ChatResponseEvent.WebSearch(SearchPhase.SUMMARY, activities = listOf(native))
        val details = ChatResponseDetails()
            .record(ChatResponseEvent.WebSearch(SearchPhase.STARTED, id = native.id, activities = listOf(native)))
            .recordResearchActivity(ChatActivity("creation-reference:x", ActivityKind.IMAGE_SEARCH, ActivityState.COMPLETED))
            .recordCreation(CreatedMedia.Kind.IMAGE, ActivityState.RUNNING)
            .record(summary)
            .recordCreation(CreatedMedia.Kind.IMAGE, ActivityState.FAILED, error = "HTTP 502")
            .record(summary)
        val restored = Json.decodeFromString<ChatResponseDetails>(Json.encodeToString(ChatResponseDetails.serializer(), details))
        assertEquals(listOf(ActivityKind.SEARCH, ActivityKind.IMAGE_SEARCH, ActivityKind.CREATE_IMAGE), restored.visibleActivities.map { it.kind })
        assertEquals("HTTP 502", restored.visibleActivities.last().errorCode)
    }

    @Test
    fun legacyFailedReferenceOnlyHidesTheProvenDuplicateInTheDisplayedHistory() {
        fun restored(error: String): ChatResponseDetails {
            val details = ChatResponseDetails().recordCreation(CreatedMedia.Kind.IMAGE, ActivityState.FAILED, error = error)
                .recordResearchActivity(ChatActivity("creation-reference:x", ActivityKind.IMAGE_SEARCH, ActivityState.FAILED, errorCode = error))
            return Json.decodeFromString(Json.encodeToString(ChatResponseDetails.serializer(), details))
        }
        val known = restored("没有找到可核对且能读取的参考图。")
        assertEquals(2, known.activities.size)
        assertEquals(listOf(ActivityKind.IMAGE_SEARCH), known.visibleActivities.map { it.kind })
        assertEquals("搜索 1 次", known.activitySummary)
        val ambiguous = restored("网络超时")
        assertEquals(listOf(ActivityKind.CREATE_IMAGE, ActivityKind.IMAGE_SEARCH), ambiguous.visibleActivities.map { it.kind })
    }

    @Test
    fun imageCardsUseCurrentImageIdsAndVerifiedDescriptions() {
        val first = ChatWebImage.from("https://photos.example.test/a.jpg", title = "来源 A")!!
            .copy(observation = "水面将远处的山倒映出来。")
        val second = ChatWebImage.from("https://photos.example.test/b.jpg", title = "来源 B")!!
        val payload = """{"version":2,"type":"image_cards","title":"外观对比","layout":"comparison","items":[{"image":2,"title":"未知外观"},{"image":1,"title":"有倒影"}],"note":"仅用于构图比较。"}"""
        val cards = ChatWidget.decode(payload) as ChatImageCards
        val resolved = cards.resolve(listOf(first, second))!!
        assertEquals(listOf(second.url, first.url), resolved.map { it.url })
        assertEquals(listOf("来源 B", "有倒影"), resolved.map { it.title })
        assertEquals(first.observation, resolved[1].observation)
        assertEquals(null, cards.resolve(listOf(first)))
        assertEquals(null, ChatWidget.decode(payload.replace(""""image":2""", """"image":1""")))
        assertFalse(ChatWebImage.wantsObservation("只展示图片，不要分析画面"))
        assertTrue(ChatWebImage.wantsObservation("并排对比并写图注"))
        assertEquals(first.observation, first.caption)
        val legacy = first.copy(observation = "{\"summary\":\"截断")
        val restored = Json.decodeFromString(ChatWebImage.serializer(), Json.encodeToString(ChatWebImage.serializer(), legacy))
        assertEquals(null, restored.caption)
    }

    @Test
    fun imageSearchKeepsSourceAndDeduplicatesSecureImages() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("api.bocha.cn", request.url.host)
            assertEquals("Bearer fixture-key", request.headers["Authorization"])
            val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            assertEquals("故宫照片", Json.parseToJsonElement(raw).jsonObject.getValue("query").jsonPrimitive.content)
            respond("""
                {"code":200,"data":{"images":{"value":[
                  {"contentUrl":"https://cdn.example.test/a.jpg","thumbnailUrl":"https://cdn.example.test/a-small.jpg","hostPageUrl":"https://photos.example.test/a","name":"故宫"},
                  {"contentUrl":"https://cdn.example.test/a.jpg"},
                  {"contentUrl":"https://127.0.0.1/private.jpg"},
                  {"contentUrl":"http://cdn.example.test/b.jpg","thumbnailUrl":"https://cdn.example.test/b-small.jpg"}
                ]}}}
            """.trimIndent())
        }
        HttpClient(engine).use { client ->
            val images = ChatImageSearch.lookup("故宫照片", "fixture-key", client)
            assertEquals(listOf("https://cdn.example.test/a.jpg", "https://cdn.example.test/b-small.jpg"), images.map { it.url })
            assertEquals("https://cdn.example.test/a-small.jpg", images[0].thumbnailUrl)
            assertEquals("https://photos.example.test/a", images[0].sourceUrl)

            val details = ChatResponseDetails().startImageSearch("故宫照片").finishImageSearch(images)
            val restored = Json.decodeFromString(ChatResponseDetails.serializer(), Json.encodeToString(ChatResponseDetails.serializer(), details))
            assertEquals(images, restored.webImages)
            assertEquals(ActivityKind.IMAGE_SEARCH, restored.visibleActivities.last().kind)
            assertEquals(ActivityState.COMPLETED, restored.visibleActivities.last().state)
        }
    }

    @Test
    fun untitledImageOnlyInheritsEvidenceFromItsOwnUnambiguousSourcePage() = runBlocking {
        val engine = MockEngine {
            respond("""
                {"code":200,"data":{"webPages":{"value":[
                  {"url":"https://source.example/p?id=1","name":"铃屋什造 角色资料"},
                  {"url":"https://source.example/cast","name":"铃屋什造与其他角色"},
                  {"url":"https://source.example/p?id=9","name":"其他角色"}
                ]},"images":{"value":[
                  {"contentUrl":"https://cdn.example/a.jpg","hostPageUrl":"https://source.example/p?id=1#art","name":" "},
                  {"contentUrl":"https://cdn.example/b.jpg","hostPageUrl":"https://source.example/cast"},
                  {"contentUrl":"https://cdn.example/c.jpg","hostPageUrl":"https://source.example/cast"},
                  {"contentUrl":"https://cdn.example/d.jpg","hostPageUrl":"https://source.example/p?id=8"},
                  {"contentUrl":"https://cdn.example/e.jpg","hostPageUrl":"https://source.example/p?id=9","name":"海报原题"}
                ]}}}
            """.trimIndent())
        }
        HttpClient(engine).use { client ->
            val images = ChatImageSearch.lookup("铃屋什造", "fixture", client)
            assertEquals(listOf(null, null, null, null, "海报原题"), images.map { it.title })
            assertEquals(listOf("铃屋什造 角色资料", null, null, null, null), images.map { it.sourcePageTitle })
        }
    }

    @Test
    fun imageSearchRetrySendsDisplayableCountsBackToMainModel() = runBlocking {
        val query = "铃屋什造的图"
        val alternate = "鈴屋什造 角色图"
        val initial = ImageDisplaySearchResult(query = query, candidateCount = 1, notice = "图片暂时无法加载。")
        val selected = ChatWebImage.from("https://images.example.test/retry.png", title = "鈴屋什造")!!
            .copy(observation = "能看到浅色头发和深色衣领。")
        val attempts = mutableListOf<String>()
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            val messages = payload.getValue("messages").jsonArray.map { it.jsonObject }
            assertTrue(messages.any { "\"displayable_count\":0" in (it["content"] as? JsonPrimitive)?.content.orEmpty() })
            if (attempts.isEmpty()) {
                assertTrue("search_images" in payload.getValue("tools").toString())
                respond("""
                    data: {"choices":[{"message":{"tool_calls":[{"id":"image-retry","type":"function","function":{"name":"search_images","arguments":"{\"query\":\"$alternate\"}"}}]}}]}
                """.trimIndent())
            } else {
                val tool = messages.last()
                assertEquals("image-retry", tool.getValue("tool_call_id").jsonPrimitive.content)
                val result = Json.parseToJsonElement(tool.getValue("content").jsonPrimitive.content).jsonObject
                assertEquals("1", result.getValue("displayable_count").jsonPrimitive.content)
                val image = result.getValue("images").jsonArray.single().jsonObject
                assertEquals(selected.caption, image.getValue("observation").jsonPrimitive.content)
                respond("""data: {"choices":[{"delta":{"content":"换个搜索词后找到了一张。"}}]}""")
            }
        }
        HttpClient(engine).use { client ->
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "你能找个铃屋什造的图给我看吗")))
                .copy(turnContext = ChatTurnContext(imageSearchNotice = initial.modelEvidence),
                    webResearch = WebResearchOptions(question = query, searchImages = {
                        attempts.add(it)
                        ImageDisplaySearchResult(listOf(selected), it, 1)
                    }))
            assertEquals("换个搜索词后找到了一张。", agent(client).respond(request))
        }
        assertEquals(listOf(alternate), attempts)
    }

    @Test
    fun imagesUseExplicitRequestsOrDirectLinks() {
        assertEquals("铃屋什造的图", ChatWebImage.lookup("你能找个铃屋什造的图给我看吗")?.query)
        val text = "给我找三张滕王阁的照片"
        assertEquals("滕王阁的照片", ChatWebImage.lookup(text)?.query)
        assertEquals(3, ChatWebImage.requestedCount(text))
        assertEquals(null, ChatWebImage.lookup("滕王阁是谁建的？"))
        assertEquals(null, ChatWebImage.lookup("新版本支持配置图片解析吗？"))
        assertEquals(null, ChatWebImage.lookup("不要展示图片，给我文字介绍"))
        val links = WebPageReader.links("https://example.test/page https://cdn.example.test/a.png?w=640")
        assertEquals(listOf("https://cdn.example.test/a.png?w=640"), ChatWebImage.references(links).map { it.url })
    }

    @Test
    fun webImageEvidenceIdentifiesItsOriginWithoutAddingAUserAttachment() {
        val image = ChatWebImage("https://cdn.example.test/preview.png", title = "瀑布")
        val user = MessageEntityStub(role = "user", text = "展示图片并介绍它")
        for (origin in ChatTurnContext.ImageOrigin.entries) {
            val messages = ChatTurnContext(displayImages = listOf(image), imageOrigin = origin)
                .applyTo(listOf(user), webSearchEnabled = true)
            assertTrue(messages.last().text.contains("\"origin\":\"${origin.wireValue}\""))
            assertEquals(null, messages.last().imageAttachmentsJson)
        }
    }

    @Test
    fun researchFeedsObservationsBackAndStopsAtTheToolLimit() = runBlocking {
        val url = URI("https://www.example.test/terms")
        val page = WebPageFetchResult(url, url, "条款", WebPageFetchResult.Outcome.Read("网页简介。", null),
            documentText = "迁移宽限期是四十七天。\n生效日期是十二月一日。")
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(raw).jsonObject
            val messages = payload.getValue("messages").jsonArray.map { it.jsonObject }
            when (requests) {
                1 -> {
                    assertTrue(payload.getValue("stream").jsonPrimitive.boolean)
                    val toolNames = payload.getValue("tools").jsonArray.map {
                        it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
                    }
                    assertTrue("web_fetch" in toolNames)
                    assertTrue("find_in_page" in toolNames)
                    assertTrue("report_progress" in toolNames)
                    respond(
                        """
                        data: {"choices":[{"delta":{"content":"正在查看。"}}]}
                        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"find_in_page","arguments":"{\"url\":\"$url\",\"pattern\":"}}]}}]}
                        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"迁移宽限期\"}"}}]}}]}
                        data: [DONE]
                        """.trimIndent()
                    )
                }
                2 -> {
                    assertEquals("tool", messages.last()["role"]?.jsonPrimitive?.content)
                    assertEquals("call-1", messages.last()["tool_call_id"]?.jsonPrimitive?.content)
                    assertTrue("四十七天" in messages.last().getValue("content").jsonPrimitive.content)
                    respond(researchToolReply(url, 2, 4, "生效日期"))
                }
                else -> {
                    assertEquals(3, requests)
                    val instructions = messages.filter { it["role"]?.jsonPrimitive?.content == "system" }
                        .joinToString("\n") { it.getValue("content").jsonPrimitive.content }
                    assertTrue(WebResearchSession.FINAL_ANSWER_INSTRUCTIONS in instructions)
                    assertFalse(WebResearchSession.INSTRUCTIONS in instructions)
                    assertFalse(payload.containsKey("tools"))
                    assertTrue(payload.getValue("stream").jsonPrimitive.boolean)
                    val toolMessages = messages.filter { it["role"]?.jsonPrimitive?.content == "tool" }
                    assertEquals((1..4).map { "call-$it" }, toolMessages.map { it.getValue("tool_call_id").jsonPrimitive.content })
                    assertTrue("十二月一日" in toolMessages[1].getValue("content").jsonPrimitive.content)
                    assertTrue("上限" in toolMessages.last().getValue("content").jsonPrimitive.content)
                    respond("data: {\"choices\":[{\"delta\":{\"content\":\"证据核对完成。\"}}]}\n\ndata: [DONE]\n\n")
                }
            }
        }
        HttpClient(engine).use { client ->
            val events = mutableListOf<ChatResponseEvent>()
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "查证条款"))).copy(
                turnContext = ChatTurnContext(fetchedPages = listOf(page)),
                webResearch = WebResearchOptions.automatic("查证条款", hasPages = true, bochaApiKey = null),
                onEvent = events::add
            )
            assertEquals("证据核对完成。", agent(client).respond(request))
            assertEquals(3, requests)
            val activities = events.filterIsInstance<ChatResponseEvent.ResearchActivity>().map { it.activity }
            assertEquals(3, activities.count { it.state == ActivityState.COMPLETED })
            assertTrue(activities.all { it.kind == ActivityKind.FIND_IN_PAGE })
        }
    }

    private val twoNativeSearches = """{"choices":[{"message":{"tool_calls":[{"id":"a","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"first\"}"}},{"id":"b","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"second\"}"}}]},"finish_reason":"tool_calls"}]}"""

    @Test fun nativeRejectionWithoutBochaEndsBatchButTemporaryFailureIsRetryable() = runBlocking {
        for (status in listOf(HttpStatusCode.BadRequest, HttpStatusCode.ServiceUnavailable)) {
            var count = 0
            val engine = MockEngine { request ->
                val payload = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
                when (++count) {
                    1 -> respond(twoNativeSearches)
                    2 -> {
                        assertEquals("deepseek_web_search", payload.getValue("tools").jsonArray.single().jsonObject.getValue("type").jsonPrimitive.content)
                        respond("""{"error":{"message":"deepseek_web_search is not available"}}""", status)
                    }
                    else -> {
                        assertFalse("tools" in payload)
                        respond("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""")
                    }
                }
            }
            val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://api.deepseek.com")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "deepseek-flash")
            val request = ChatRequest(provider, model, null, listOf(MessageEntityStub(role = "user", text = "news")),
                webSearchEnabled = true, coordinateNativeSearch = true)
            HttpClient(engine).use { client ->
                val result = runCatching { agent(client).respond(request) }
                if (status == HttpStatusCode.BadRequest) {
                    assertEquals("ok", result.getOrThrow())
                    assertEquals(3, count)
                } else {
                    assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("503"))
                    assertEquals(2, count)
                }
            }
        }
    }

    @Test fun nativeRejectionSwitchesPendingBatchAndResumesWithBocha() = runBlocking {
        val requests = mutableListOf<String>()
        val engine = MockEngine { request ->
            val payload = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            val tools = payload["tools"]?.jsonArray
            when {
                request.url.host == "api.bocha.cn" -> {
                    requests += payload.getValue("query").jsonPrimitive.content
                    respond("""{"code":200,"data":{"webPages":{"value":[{"url":"https://example.org/news","name":"news","snippet":"facts"}]}}}""")
                }
                tools?.first()?.jsonObject?.get("type")?.jsonPrimitive?.content == "deepseek_web_search" -> {
                    requests += "native"
                    respond("""{"error":{"message":"deepseek_web_search is not available for this account"}}""", HttpStatusCode.BadRequest)
                }
                else -> {
                    val names = checkNotNull(tools).map { it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content }
                    if ("use_native_web_search" in names) {
                        requests += "start"
                        respond(twoNativeSearches)
                    } else {
                        assertTrue("web_search" in names)
                        assertEquals(listOf("a", "b"), payload.getValue("messages").jsonArray.mapNotNull {
                            it.jsonObject["tool_call_id"]?.jsonPrimitive?.content
                        })
                        requests += "done"
                        respond("""{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}""")
                    }
                }
            }
        }
        val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://api.deepseek.com")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "deepseek-flash")
        var saved: String? = null
        class Pause : Exception()
        HttpClient(engine).use { client ->
            val loop = agent(client)
            for (restart in listOf(false, true)) {
                val checkpoint = AgentCheckpoint("answer", model, provider, saved, 0) {
                    saved = Json.encodeToString(AgentSnapshot.serializer(), it)
                    if (!restart && it.state.nativeDisabled) throw Pause()
                }
                val input = ChatRequest(provider, model, null, listOf(MessageEntityStub(role = "user", text = "news")),
                    webSearchEnabled = true, coordinateNativeSearch = true, agentCheckpoint = checkpoint,
                    webResearch = WebResearchOptions("news", "fixture", searchFirst = true))
                try {
                    assertEquals("ok", loop.run(input).text)
                    assertTrue(restart)
                } catch (_: Pause) { assertFalse(restart) }
            }
        }
        assertEquals(1, Json.decodeFromString<AgentSnapshot>(checkNotNull(saved)).state.remaining)
        assertEquals(listOf("start", "native", "first", "second", "done"), requests)
    }

    @Test
    fun explicitSearchPassesBochaEvidenceToModelsThatRejectTools() = runBlocking {
        val question = "请联网查一下最新条款"
        val source = "https://rules.example.test/latest"
        for (native in listOf(false, true)) {
            val requests = mutableListOf<String>()
            val engine = MockEngine { request ->
                val body = when (val content = request.body) {
                    is OutgoingContent.ByteArrayContent -> content.bytes().decodeToString()
                    else -> error("Unexpected request body: ${content::class}")
                }
                val payload = Json.parseToJsonElement(body).jsonObject
                when {
                    request.url.host == "api.bocha.cn" -> {
                        requests += "bocha"
                        assertEquals(question, payload["query"]?.jsonPrimitive?.content)
                        assertEquals("Bearer fixture-search", request.headers["Authorization"])
                        respond("""{"code":200,"data":{"webPages":{"value":[{"url":"$source","name":"新条款","snippet":"版本公告"}]}}}""")
                    }
                    payload["tools"]?.jsonArray?.first()?.jsonObject?.get("type")?.jsonPrimitive?.content == "deepseek_web_search" -> {
                        requests += "native"
                        respond("""{"error":{"message":"deepseek_web_search is not available for this account"}}""", HttpStatusCode.BadRequest)
                    }
                    else -> {
                        val messages = payload.getValue("messages").jsonArray
                        val user = messages.last().jsonObject.getValue("content").jsonPrimitive.content
                        assertTrue(user.contains("【网页搜索结果】"))
                        assertTrue(user.contains(source))
                        assertTrue(user.contains("版本公告"))
                        if (payload.containsKey("tools")) {
                            requests += "tool-request"
                            respond("""{"error":{"message":"tools are not supported"}}""", HttpStatusCode.BadRequest)
                        } else {
                            requests += "plain-request"
                            val system = messages.first().jsonObject.getValue("content").jsonPrimitive.content
                            assertTrue(system.contains(WebResearchSession.FINAL_ANSWER_INSTRUCTIONS))
                            respond("""data: {"choices":[{"delta":{"content":"已查证。"}}]}""")
                        }
                    }
                }
            }
            val original = chatRequest(listOf(MessageEntityStub(role = "user", text = question)))
            var details = ChatResponseDetails()
            val request = original.copy(
                provider = if (native) original.provider?.copy(baseUrl = "https://api.deepseek.com/v1") else original.provider,
                model = if (native) original.model?.copy(modelIdentifier = "deepseek-flash") else original.model,
                webSearchEnabled = native,
                webResearch = WebResearchOptions.automatic(
                    question, hasPages = false, bochaApiKey = "fixture-search",
                    searchFirst = ChatWebTurn(question).requestsWebSearch
                ),
                onEvent = { if (it is ChatResponseEvent.ResearchActivity) details = details.recordResearchActivity(it.activity) }
            )
            HttpClient(engine).use { client ->
                assertEquals("已查证。", agent(client).respond(request))
            }
            val nativeRequests = if (native) listOf("native") else emptyList()
            assertEquals(nativeRequests + listOf("bocha", "tool-request", "plain-request"), requests)
            assertEquals(listOf(source), details.referenceSources.map { it.url })
        }
    }

    @Test
    fun automaticResearchStillStreamsOrdinaryChatWithoutExecutingTools() = runBlocking {
        assertEquals(null, WebResearchOptions.automatic("你好", hasPages = false, bochaApiKey = " "))
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            assertTrue(payload.getValue("stream").jsonPrimitive.boolean)
            assertTrue(payload.getValue("tools").jsonArray.isNotEmpty())
            respond("""
                data: {"choices":[{"delta":{"content":"你好"}}]}
                data: {"choices":[{"delta":{"content":"，请问有什么可以帮你？"}}]}
                data: [DONE]
            """.trimIndent())
        }
        HttpClient(engine).use { client ->
            val events = mutableListOf<ChatResponseEvent>()
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "你好"))).copy(
                webResearch = WebResearchOptions.automatic("你好", hasPages = false, bochaApiKey = "fixture-key"),
                onEvent = events::add
            )
            assertEquals("你好，请问有什么可以帮你？", agent(client).respond(request))
            assertEquals(1, requests)
            assertEquals(2, events.count { it is ChatResponseEvent.Answer })
            assertTrue(events.none { it is ChatResponseEvent.ResearchActivity })
        }
    }

    private fun researchToolReply(url: URI, first: Int, last: Int, pattern: String): String {
        val calls = (first..last).joinToString(",") { id ->
            """{"id":"call-$id","type":"function","function":{"name":"find_in_page","arguments":"{\"url\":\"$url\",\"pattern\":\"$pattern\"}"}}"""
        }
        return """{"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[$calls]}}]}"""
    }

    @Test
    fun researchCanSearchReadAndFindWithoutSendingSearchKeyToThePage() = runBlocking {
        val paths = mutableListOf<String>()
        val engine = MockEngine { request ->
            paths.add(request.url.encodedPath)
            if (request.url.host == "api.bocha.cn") {
                assertEquals("Bearer fixture-key", request.headers["Authorization"])
                val search = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                assertEquals("最新条款", Json.parseToJsonElement(search).jsonObject["query"]?.jsonPrimitive?.content)
                respond("""{"code":200,"data":{"webPages":{"value":[{"url":"https://rules.example.test/latest","name":"新条款"},{"url":"http://127.0.0.1/private","name":"内部内容"}]}}}""")
            } else {
                assertEquals("/latest", request.url.encodedPath)
                assertEquals(null, request.headers["Authorization"])
                respond("<main>最新条款的校验编号是 QZ-47。</main>", headers = headersOf("Content-Type", "text/html; charset=utf-8"))
            }
        }
        HttpClient(engine) { followRedirects = false }.use { client ->
            val session = WebResearchSession(WebResearchOptions("查证条款", "fixture-key"), emptyList(), WebPageReader(client), client)
            var details = ChatResponseDetails()
            val record: (com.xhyyxl.paperbutterfly.domain.ChatActivity) -> Unit = { details = details.recordResearchActivity(it) }
            val denied = session.execute("web_fetch", """{"url":"http://127.0.0.1/private"}""", record)
            assertTrue("请使用本轮" in denied)
            val search = session.execute("web_search", """{"query":"最新条款"}""", record)
            assertTrue("新条款" in search)
            assertFalse("127.0.0.1" in search)
            session.execute("web_fetch", """{"url":"https://rules.example.test/latest"}""", record)
            val found = session.execute("find_in_page", """{"url":"https://rules.example.test/latest","pattern":"校验编号"}""", record)
            assertTrue("QZ-47" in found)
            assertEquals(listOf("/v1/web-search", "/latest"), paths)
            assertEquals(listOf(ActivityKind.SEARCH, ActivityKind.FETCH_PAGE, ActivityKind.FIND_IN_PAGE), details.visibleActivities.map { it.kind })
            assertEquals("新条款", details.sources.single().title)
        }
    }

    @Test
    fun testFetchAvailableModelsSuccess() = runBlocking {
        val mockResponse = """
            {
                "data": [
                    { "id": "gpt-4o" },
                    { "id": "gpt-3.5-turbo" },
                    { "id": "claude-3-opus" }
                ]
            }
        """.trimIndent()

        val engine = MockEngine { request ->
            assertEquals("/v1/models", request.url.encodedPath)
            assertEquals("GET", request.method.value)
            assertEquals("Bearer test-api-key", request.headers["Authorization"])
            respond(
                content = mockResponse,
                status = HttpStatusCode.OK,
                headers = headersOf("Content-Type", "application/json")
            )
        }

        val client = HttpClient(engine) {
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    coerceInputValues = true
                })
            }
        }

        val provider = OpenAICompatibleProvider(client)
        val models = provider.fetchAvailableModels("https://api.openai.com/v1", "test-api-key")

        // 验证去重、去空并升序排序 (claude-3-opus -> gpt-3.5-turbo -> gpt-4o)
        assertEquals(3, models.size)
        assertEquals("claude-3-opus", models[0].id)
        assertEquals("gpt-3.5-turbo", models[1].id)
        assertEquals("gpt-4o", models[2].id)
    }

    @Test
    fun readsModelContextMetadataAndExcludesArkMedia() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("/api/v3/models", request.url.encodedPath)
            respond(
                """{"data":[
                   {"id":"seed","name":"Doubao","context_window":1048576,"api_supported":{"chat/completions":true}},
                   {"id":"image","api_supported":{"images/generations":true}},
                   {"id":"compatible","context_window":"unknown","context_length":131072},
                   {"id":"unknown","max_output_tokens":4096}
                ]}"""
            )
        }
        HttpClient(engine).use { client ->
            val models = OpenAICompatibleProvider(client)
                .fetchAvailableModels("https://ark.cn-beijing.volces.com/api/v3", "test")
            assertEquals(listOf("compatible", "seed", "unknown"), models.map { it.id })
            assertEquals("Doubao", models[1].displayName)
            assertEquals(listOf(131_072, 1_048_576, null), models.map { it.contextWindowTokens })
        }
    }

    @Test
    fun configuredContextTrimsHistoryInTheOutgoingRequest() = runBlocking {
        val engine = MockEngine { request ->
            val bytes = (request.body as OutgoingContent.ByteArrayContent).bytes()
            val payload = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            val texts = payload.getValue("messages").jsonArray.map {
                it.jsonObject.getValue("content").jsonPrimitive.content
            }
            assertEquals(listOf("current question"), texts)
            respond(
                content = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n",
                headers = headersOf("Content-Type", "text/event-stream")
            )
        }
        HttpClient(engine).use { client ->
            val request = chatRequest(listOf(
                MessageEntityStub(role = "user", text = "earlier ".repeat(600)),
                MessageEntityStub(role = "assistant", text = "old reply"),
                MessageEntityStub(role = "user", text = "current question")
            ))
            val configured = request.copy(model = checkNotNull(request.model).copy(contextWindowTokens = 1_024))
            assertEquals("ok", agent(client).respond(configured))
        }
    }

    @Test
    fun testFetchAvailableModelsFailure() = runBlocking {
        val engine = MockEngine { request ->
            respond(
                content = "Internal Server Error",
                status = HttpStatusCode.InternalServerError
            )
        }

        val client = HttpClient(engine)

        val provider = OpenAICompatibleProvider(client)
        try {
            provider.fetchAvailableModels("https://api.openai.com/v1", "test-api-key")
            fail("Expected exception was not thrown")
        } catch (e: Exception) {
            assertTrue(e.message?.contains("连接失败") == true)
        }
    }

    @Test
    fun sendsExplicitStreamAndKeepsNewestCompleteTurnWithoutAssistantPlaceholders() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("/v1/chat/completions", request.url.encodedPath)
            val requestBody = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(requestBody).jsonObject
            assertTrue(payload.getValue("stream").jsonPrimitive.boolean)
            assertFalse(payload.containsKey("tools"))
            assertFalse(payload.containsKey("thinking"))
            val texts = payload.getValue("messages").jsonArray.map {
                it.jsonObject.getValue("content").jsonPrimitive.content
            }
            assertEquals(listOf("system", "recent question", "recent reply", "current question"), texts)
            assertFalse(requestBody.contains("failed partial"))
            respond(
                content = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n",
                headers = headersOf("Content-Type", "text/event-stream")
            )
        }
        HttpClient(engine).use { client ->
            val provider = agent(client)
            val events = mutableListOf<ChatResponseEvent>()
            val response = provider.respond(chatRequest(history = listOf(
                MessageEntityStub(role = "system", text = "system"),
                MessageEntityStub(role = "user", text = "x".repeat(50_000)),
                MessageEntityStub(role = "assistant", text = "old reply"),
                MessageEntityStub(role = "user", text = "recent question"),
                MessageEntityStub(role = "assistant", text = "recent reply"),
                MessageEntityStub(role = "user", text = "current question"),
                MessageEntityStub(role = "assistant", text = "failed partial", status = MessageEntity.STATUS_FAILED),
                MessageEntityStub(role = "assistant", text = "", status = MessageEntity.STATUS_STREAMING)
            )).copy(onEvent = events::add))
            assertEquals("ok", response)
            assertEquals(listOf(ChatResponseEvent.ContextTrimmed(2)), events.filterIsInstance<ChatResponseEvent.ContextTrimmed>())
        }
    }

    @Test
    fun fetchesPageBodyAndSendsItToCustomModelWithSearchDisabled() = runBlocking {
        val question = "读一下 [文档](https://pages.example.test/guide_(v2))，迁移宽限期是多少？还有 https://pages.example.test/missing。"
        val urls = WebPageReader.links(question)
        assertEquals(listOf("/guide_(v2)", "/missing"), urls.map { it.path })
        val readableText = "迁移宽限期是四十七天。"
        val filler = "<p>" + "这里是历史背景。".repeat(30) + "</p>"
        val earlierSections = filler.repeat(26)
        val laterSections = filler.repeat(18)
        val engine = MockEngine { request ->
            if (request.url.host == "pages.example.test") {
                assertEquals("GET", request.method.value)
                assertEquals(null, request.headers["Authorization"])
                when (request.url.encodedPath) {
                    "/guide_(v2)" -> respond("", HttpStatusCode.Found, headersOf("Location", "/article"))
                    "/missing" -> respond("missing", HttpStatusCode.NotFound)
                    "/article" -> respond(
                        """
                        <html><head><title>读取示例</title></head><body>
                        <nav>不属于正文</nav><main><h1>版本简介</h1>
                        $earlierSections<p>$readableText</p>$laterSections<p>章末结论。</p>
                        <p hidden>不可见</p><script>不可见脚本</script></main>
                        </body></html>
                        """.trimIndent(),
                        headers = headersOf("Content-Type", "text/html; charset=utf-8")
                    )
                    else -> error("Unexpected page path ${request.url.encodedPath}")
                }
            } else {
                assertEquals("example.test", request.url.host)
                val raw = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                val payload = Json.parseToJsonElement(raw).jsonObject
                assertFalse(payload.containsKey("tools"))
                val messages = payload.getValue("messages").jsonArray
                val instructions = messages.first().jsonObject.getValue("content").jsonPrimitive.content
                val text = messages.last().jsonObject.getValue("content").jsonPrimitive.content
                assertFalse("```widget" in instructions)
                assertTrue(question in text)
                assertTrue(readableText in text)
                assertTrue("章末结论。" in text)
                assertTrue("本轮从全文选入" in text)
                assertTrue("HTTP 404" in text)
                assertFalse("不属于正文" in text)
                assertFalse("不可见" in text)
                respond("data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n")
            }
        }
        HttpClient(engine) { followRedirects = false }.use { client ->
            val reader = WebPageReader(client)
            var details = ChatResponseDetails()
            val results = urls.map { url ->
                details = details.startPageFetch(url)
                assertEquals(url.toString(), details.runningWebActivity?.page?.url)
                reader.fetch(url, question, pageCount = urls.size).also { details = details.finishPageFetch(it) }
            }
            val events = mutableListOf<ChatResponseEvent>()
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = question))).copy(
                turnContext = ChatTurnContext(fetchedPages = results),
                onEvent = events::add
            )
            assertEquals("ok", agent(client).respond(request))
            assertTrue(events.none { it is ChatResponseEvent.ContextTrimmed })
            assertFalse(details.usedWebSearch)
            assertEquals(listOf(ActivityState.COMPLETED, ActivityState.FAILED), details.visibleActivities.map { it.state })
            assertEquals("https://pages.example.test/article", details.visibleActivities.first().page?.url)
            assertEquals("读取示例", details.visibleActivities.first().page?.title)
            assertTrue("本轮从全文选入" in details.visibleActivities.first().text)
            assertEquals(details, Json.decodeFromString(ChatResponseDetails.serializer(),
                Json.encodeToString(ChatResponseDetails.serializer(), details)))
        }
    }

    @Test
    fun nestedSearchKeepsEarlierPagesWhenStepNumbersRestart() = runBlocking {
        var index = 0
        val engine = MockEngine { request ->
            when (++index) {
                1 -> respond("""{"choices":[{"message":{"tool_calls":[{"id":"a","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"gold\"}"}},{"id":"b","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"rates\"}"}}]}}]}""")
                2, 3 -> {
                    val query = if (index == 2) "gold" else "rates"
                    val urls = (if (index == 2) 1..35 else 35..85).joinToString(",") { """{"url":"https://example.org/$it"}""" }
                    respond(buildString {
                        appendLine("""data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":0,"call":{"index":0,"action":{"type":"search","queries":["$query"]}}}}]}""")
                        appendLine("""data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":0,"call":{"index":0,"sources":[$urls]}}}]}""")
                        if (index == 2) for (page in 1..7) {
                            appendLine("""data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":1,"call":{"index":$page,"action":{"type":"open_page"},"page":{"url":"https://example.org/$page"}}}}]}""")
                        }
                        appendLine("""data: {"choices":[{"delta":{"server_tool_calls":[{"index":0,"calls":[{"index":0,"action":{"type":"search","queries":["$query"]},"sources":[$urls]}]}]}}]}""")
                    }, headers = headersOf("Content-Type", "text/event-stream"))
                }
                else -> {
                    val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    val messages = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray
                    assertEquals(listOf("a", "b"), messages.mapNotNull { it.jsonObject["tool_call_id"]?.jsonPrimitive?.content })
                    respond("""data: {"choices":[{"delta":{"content":"done"}}]}""")
                }
            }
        }
        val user = TurnEvent("user", "chat", 1, TurnEventKind.userMessage, TurnEventPayload.UserMessage(UserMessagePayload("gold")))
        val turn = TurnView(user)
        val counts = mutableListOf<Int>()
        var details = ChatResponseDetails()
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "gold")))
        val request = original.copy(provider = original.provider?.copy(baseUrl = "https://api.deepseek.com"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true, coordinateNativeSearch = true, onEvent = { event ->
                if (event is ChatResponseEvent.WebSearch) {
                    details = details.record(event, includeReasoning = false)
                    val search = turn.processRows(details).single() as TurnProcessRow.Search
                    if (counts.lastOrNull() != search.group.pages.size) counts.add(search.group.pages.size)
                }
            })
        HttpClient(engine).use { assertEquals("done", agent(it).respond(request)) }
        assertEquals(listOf(0, 35, 85), counts)
        assertEquals(listOf(listOf("gold"), listOf("rates")), details.visibleActivities.filter { it.kind == ActivityKind.SEARCH }.map { it.queries })
        assertEquals(9, details.visibleActivities.size)
    }

    @Test
    fun progressOnlyLoopStopsAndAnswersWithoutTools() = runBlocking {
        var count = 0
        val events = mutableListOf<ChatResponseEvent>()
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            if (++count >= 4) {
                assertFalse("tools" in Json.parseToJsonElement(body).jsonObject)
                respond("""data: {"choices":[{"delta":{"content":"done"}}]}""")
            } else {
                respond("""{"choices":[{"message":{"tool_calls":[{"id":"p","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"Check\"}"}}]}}]}""")
            }
        }
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "请核实")))
        val request = original.copy(provider = original.provider?.copy(baseUrl = "https://api.deepseek.com"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true, coordinateNativeSearch = true, onEvent = { events.add(it) })
        HttpClient(engine).use { assertEquals("done", agent(it).respond(request)) }
        assertEquals(1, events.count { it == ChatResponseEvent.ProgressReport("Check") })
        assertEquals(1, events.count { it == ChatResponseEvent.ToolLoopStopped })
        assertEquals(4, count)
    }

    @Test
    fun malformedDeepSeekCallsDoNotLeakIntoDraftsOrTheFinalRequest() = runBlocking {
        var count = 0
        val drafts = mutableListOf<String>()
        val engine = MockEngine { request ->
            when (++count) {
                1 -> respond("""{"choices":[{"message":{"reasoning_content":"private","tool_calls":[{"id":"p","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"Checking\"}"}},{"id":"s","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"price\"}"}}]}}]}""")
                2 -> respond("""{"choices":[{"message":{"content":"verified result","annotations":[{"type":"url_citation","url":"https://example.org/verified"}]}}]}""")
                3 -> respond("""
                    data: {"choices":[{"delta":{"content":"<"}}]}
                    data: {"choices":[{"delta":{"content":"｜｜DSML｜｜calls>"}}]}
                """.trimIndent())
                else -> {
                    val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    val payload = Json.parseToJsonElement(body).jsonObject
                    assertFalse("tools" in payload)
                    val sent = payload.getValue("messages").jsonArray
                    assertTrue(sent.all { "tool_calls" !in it.jsonObject && it.jsonObject["role"]?.jsonPrimitive?.content != "tool" })
                    assertTrue("verified result" in sent.toString())
                    listOf("Checking", "private", "DSML").forEach { assertFalse(it in sent.toString()) }
                    respond("""data: {"choices":[{"delta":{"content":"done"}}]}""")
                }
            }
        }
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "请核实")))
        val request = original.copy(provider = original.provider?.copy(baseUrl = "https://api.deepseek.com"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true, coordinateNativeSearch = true, onDraft = { drafts.add(it) })
        HttpClient(engine).use { assertEquals("done", agent(it).respond(request)) }
        assertFalse(drafts.any { "DSML" in it || it == "<" })
        assertEquals(4, count)
    }

    @Test
    fun mainChatCanReportBeforeNativeLookupWithoutCreationTools() = runBlocking {
        val events = mutableListOf<ChatResponseEvent>()
        val drafts = mutableListOf<String>()
        var count = 0
        val engine = MockEngine { request ->
            val payload = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            val tools = payload.getValue("tools").jsonArray
            when (++count) {
                1 -> {
                    assertTrue(payload.getValue("messages").jsonArray.first().toString().contains("需要多步查证"))
                    assertTrue(tools.last().toString().contains("向用户汇报计划"))
                    assertEquals(listOf("use_native_web_search", "report_progress"),
                        tools.map { it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content })
                    respond("""
                        data: {"choices":[{"delta":{"content":"draft"}}]}
                        data: {"choices":[{"message":{"tool_calls":[{"id":"s","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"price\"}"}},{"id":"r","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"Checking\"}"}},{"id":"s2","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"price\"}"}}]}}]}
                    """.trimIndent())
                }
                2 -> {
                    assertEquals("deepseek_web_search", tools.single().jsonObject.getValue("type").jsonPrimitive.content)
                    assertTrue(events.contains(ChatResponseEvent.ProgressReport("Checking")))
                    respond("""{"choices":[{"message":{"content":"verified","annotations":[{"type":"url_citation","url":"https://example.org/data"}]}}]}""")
                }
                else -> {
                    assertEquals(listOf("s", "r", "s2"), payload.getValue("messages").jsonArray.mapNotNull { it.jsonObject["tool_call_id"]?.jsonPrimitive?.content })
                    respond("""data: {"choices":[{"delta":{"content":"done"}}]}""")
                }
            }
        }
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "请核实")))
        val request = original.copy(
            provider = original.provider?.copy(baseUrl = "https://api.deepseek.com/v1"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true, coordinateNativeSearch = true,
            onEvent = { events.add(it) }, onDraft = { drafts.add(it) }
        )
        HttpClient(engine).use { assertEquals("done", agent(it).respond(request)) }
        assertEquals(listOf("draft", "", "done"), drafts)
        assertEquals(3, count)
    }

    @Test
    fun streamsDeepSeekReasoningSearchQueriesAndCitedSources() = runBlocking {
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            assertEquals("deepseek_web_search", payload.getValue("tools").jsonArray.single().jsonObject["type"]?.jsonPrimitive?.content)
            assertEquals("enabled", payload.getValue("thinking").jsonObject["type"]?.jsonPrimitive?.content)
            val messages = payload.getValue("messages").jsonArray
            val instructions = messages.first().jsonObject.getValue("content").jsonPrimitive.content
            assertTrue(instructions.contains("优先核对官方公告"))
            assertTrue(instructions.contains("搜索未执行、失败、无结果或证据不足"))
            assertEquals(
                "【设备时间】2026-11-30T00:05:00+08:00，时区 Asia/Shanghai\n\n请核实",
                messages.last().jsonObject.getValue("content").jsonPrimitive.content
            )
            respond(
                """
                data: {"choices":[{"delta":{"reasoning_content":"先核实。"}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":0,"call":{"id":"call-1","index":0,"type":"deepseek_web_search","action":{"type":"search","queries":["核实事实"]}}}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":0,"call":{"id":"call-1","index":0,"status":"completed","sources":[{"url":"https://example.org/fact","title":"可信来源"},{"url":"file:///private/secret"}]}}}]}
                data: {"choices":[{"delta":{"content":"核实后的回答。"}}]}
                data: {"choices":[{"delta":{"server_tool_calls":[{"calls":[{"type":"deepseek_web_search","action":{"type":"search","queries":["核实事实","第二个关键词"]}}]}],"annotations":[{"type":"url_citation","url":"https://example.org/fact"},{"type":"url_citation","url_citation":{"url":"https://example.org/second","title":"第二来源"}}]},"finish_reason":"stop"}]}
                data: [DONE]
                """.trimIndent(),
                headers = headersOf("Content-Type", "text/event-stream")
            )
        }
        val events = mutableListOf<ChatResponseEvent>()
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "请核实")))
        val request = original.copy(
            provider = original.provider?.copy(baseUrl = "https://api.deepseek.com/v1"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true,
            turnContext = ChatTurnContext(ZonedDateTime.parse("2026-11-30T00:05:00+08:00[Asia/Shanghai]")),
            onEvent = { events.add(it) }
        )
        HttpClient(engine).use { client ->
            assertEquals("核实后的回答。", agent(client).respond(request))
        }
        assertEquals(ChatResponseEvent.Reasoning("先核实。"), events.first())
        val updates = events.filterIsInstance<ChatResponseEvent.WebSearch>()
        assertEquals(listOf(SearchPhase.STARTED, SearchPhase.FINISHED, SearchPhase.SUMMARY), updates.map { it.phase })
        assertEquals(updates[0].id, updates[1].id)
        val details = updates.fold(ChatResponseDetails()) { state, update -> state.record(update) }
        assertEquals(listOf("核实事实", "第二个关键词"), details.queries)
        assertEquals(listOf("可信来源", "第二来源"), details.sources.map { it.title })
        assertTrue(details.sources.all { it.cited })
    }

    @Test
    fun roleOpeningStaysInSystemContextWithoutPrecedingTheFirstUser() = runBlocking {
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val messages = Json.parseToJsonElement(body).jsonObject.getValue("messages").jsonArray
            val system = messages.map { it.jsonObject }.filter { it["role"]?.jsonPrimitive?.content == "system" }
            assertTrue(system.any { it.getValue("content").jsonPrimitive.content.contains("你是馆长。") })
            assertTrue(system.any { it.getValue("content").jsonPrimitive.content.contains("借书吗？") })
            assertTrue(system.none { it.getValue("content").jsonPrimitive.content.contains("openui-lang") })
            val roles = messages.map { it.jsonObject.getValue("role").jsonPrimitive.content }
            assertEquals(listOf("user"), roles.filter { it != "system" })
            respond("""data: {"choices":[{"delta":{"content":"请进。"}}]}""")
        }
        val request = chatRequest(listOf(
            MessageEntityStub(role = "system", text = "你是馆长。\n\n【角色已经说过的开场白】\n借书吗？"),
            MessageEntityStub(role = "user", text = "你好")
        )).copy(turnContext = ChatTurnContext(), allowsGenerativeUI = false)
        HttpClient(engine).use { client ->
            assertEquals("请进。", agent(client).respond(request))
        }
    }

    @Test
    fun availableNativeSearchDoesNotCreateAnActivityForOrdinaryChat() = runBlocking {
        var calls = 0
        val engine = MockEngine { request ->
            calls++
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            assertEquals("deepseek_web_search", payload.getValue("tools").jsonArray.single().jsonObject["type"]?.jsonPrimitive?.content)
            respond("""data: {"choices":[{"delta":{"content":"你好。"}}]}""")
        }
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "你好")))
        val events = mutableListOf<ChatResponseEvent>()
        val request = original.copy(
            provider = original.provider?.copy(baseUrl = "https://api.deepseek.com/v1"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true,
            turnContext = ChatTurnContext(),
            onEvent = events::add
        )
        HttpClient(engine).use { client ->
            assertEquals("你好。", agent(client).respond(request))
        }
        assertEquals(1, calls)
        assertTrue(events.none { it is ChatResponseEvent.WebSearch || it is ChatResponseEvent.ResearchActivity })
    }

    @Test
    fun rejectedNativeSearchUsesAvailableFallbackQuietly() = runBlocking {
        for (usesBocha in listOf(false, true)) {
            var calls = 0
            val engine = MockEngine { request ->
                calls++
                val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                val payload = Json.parseToJsonElement(body).jsonObject
                if (calls == 1) {
                    assertEquals("deepseek_web_search", payload.getValue("tools").jsonArray.single().jsonObject["type"]?.jsonPrimitive?.content)
                    respond("""{"error":{"message":"deepseek_web_search is not available for this account"}}""", HttpStatusCode.BadRequest)
                } else {
                    assertFalse(payload.containsKey("thinking"))
                    if (usesBocha) {
                        val tool = payload.getValue("tools").jsonArray.first().jsonObject
                        assertEquals("web_search", tool.getValue("function").jsonObject["name"]?.jsonPrimitive?.content)
                    } else {
                        assertFalse(payload.containsKey("tools"))
                    }
                    respond("""data: {"choices":[{"delta":{"content":"你好。"}}]}""")
                }
            }
            val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "你好")))
            val events = mutableListOf<ChatResponseEvent>()
            val request = original.copy(
                provider = original.provider?.copy(baseUrl = "https://api.deepseek.com/v1"),
                model = original.model?.copy(modelIdentifier = "deepseek-flash"),
                webSearchEnabled = true,
                turnContext = ChatTurnContext(),
                webResearch = WebResearchOptions.automatic("你好", hasPages = false, bochaApiKey = "fixture-key".takeIf { usesBocha }),
                onEvent = events::add
            )
            HttpClient(engine).use { client ->
                assertEquals("你好。", agent(client).respond(request))
            }
            assertEquals(2, calls)
            assertTrue(events.none { it is ChatResponseEvent.WebSearch || it is ChatResponseEvent.ResearchActivity })
        }
    }

    @Test
    fun sendsDeviceTimeAndUncertaintyGuidanceWithoutEnablingSearch() = runBlocking {
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            assertFalse(payload.containsKey("tools"))
            val messages = payload.getValue("messages").jsonArray.map { it.jsonObject }
            assertEquals(listOf("system", "system", "user", "assistant", "user"),
                messages.map { it.getValue("role").jsonPrimitive.content })
            val texts = messages.map { it.getValue("content").jsonPrimitive.content }
            assertFalse(texts.first().contains("联网搜索可用"))
            assertTrue(texts.first().contains("明确说明目前无法核实"))
            assertEquals("用户设置的系统提示", texts[1])
            assertEquals("上轮提问", texts[2])
            assertEquals("【设备时间】2026-11-29T11:05:00-05:00，时区 America/New_York\n\n这个模型已经发布了吗？", texts.last())
            respond("""{"choices":[{"message":{"content":"目前无法核实。"}}]}""")
        }
        val request = chatRequest(listOf(
            MessageEntityStub(role = "system", text = "用户设置的系统提示"),
            MessageEntityStub(role = "user", text = "上轮提问"),
            MessageEntityStub(role = "assistant", text = "上轮回答"),
            MessageEntityStub(role = "user", text = "这个模型已经发布了吗？")
        )).copy(turnContext = ChatTurnContext(ZonedDateTime.parse("2026-11-29T11:05:00-05:00[America/New_York]")))
        HttpClient(engine).use { client ->
            assertEquals("目前无法核实。", OpenAICompatibleProvider(client).respondDirectly(request))
        }
    }

    @Test
    fun savesActualWebActionsInOrderAlongsideSeparateThinkingSteps() = runBlocking {
        val engine = MockEngine {
            respond(
                """
                data: {"choices":[{"delta":{"reasoning_content":"先查官方。"}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"step_reasoning_done","step":0}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":0,"call":{"index":0,"action":{"type":"search","queries":["发布公告"]}}}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":0,"call":{"index":0,"status":"completed","sources":[{"url":"https://example.org/news","title":"公告"}]}}}]}
                data: {"choices":[{"delta":{"reasoning_content":"验证日期。"}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"step_reasoning_done","step":1}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":1,"call":{"index":0,"action":{"type":"open_page","url":"https://example.org/news"}}}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":1,"call":{"index":1,"action":{"type":"find_in_page","url":"https://example.org/news","pattern":"发布日期"}}}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":1,"call":{"index":1,"status":"failed","error":{"code":"unavailable"},"page":{"url":"https://example.org/news"}}}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":1,"call":{"index":0,"status":"completed","page":{"url":"https://example.org/news","title":"公告"}}}}]}
                data: {"choices":[{"delta":{"reasoning_content":"整理答案。"}}]}
                data: {"choices":[{"delta":{"content":"本轮答案。"}}]}
                data: {"choices":[{"delta":{"server_tool_calls":[{"index":1,"reasoning_content":"验证日期。","calls":[{"index":0,"status":"completed","action":{"type":"open_page","url":"https://example.org/news"}},{"index":1,"status":"failed","action":{"type":"find_in_page","url":"https://example.org/news","pattern":"发布日期"}}]}]},"finish_reason":"stop"}]}
                data: [DONE]
                """.trimIndent(),
                headers = headersOf("Content-Type", "text/event-stream")
            )
        }
        var details = ChatResponseDetails()
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "请核实")))
        val request = original.copy(onEvent = { event ->
            details = when (event) {
                is ChatResponseEvent.Status -> details
                is ChatResponseEvent.ResearchActivity -> details.recordResearchActivity(event.activity)
                is ChatResponseEvent.ContextTrimmed -> details.recordContextTrim(event.omittedMessages)
                ChatResponseEvent.ToolLoopStopped -> details
                is ChatResponseEvent.Reasoning -> details.appendReasoning(event.text)
                is ChatResponseEvent.ReasoningStepCompleted -> details.completeReasoning(event.step)
                is ChatResponseEvent.WebSearch -> details.record(event)
                ChatResponseEvent.Answer -> details.completeReasoning()
                is ChatResponseEvent.ProgressReport, is ChatResponseEvent.CharacterPreview -> details
            }
            if (event is ChatResponseEvent.WebSearch && event.phase == SearchPhase.FINISHED && event.id == "1:1") {
                assertEquals(ActivityKind.READ_PAGE, details.runningWebActivity?.kind)
            }
        })
        HttpClient(engine).use { client ->
            assertEquals("本轮答案。", agent(client).respond(request))
        }
        details = details.finishActivities(ActivityState.COMPLETED)
        assertEquals(
            listOf(ActivityKind.THINKING, ActivityKind.SEARCH, ActivityKind.THINKING,
                ActivityKind.READ_PAGE, ActivityKind.FIND_IN_PAGE, ActivityKind.THINKING),
            details.activities.map { it.kind }
        )
        assertEquals(listOf(ActivityKind.SEARCH, ActivityKind.READ_PAGE, ActivityKind.FIND_IN_PAGE),
            details.visibleActivities.map { it.kind })
        val failed = details.activities[4]
        assertEquals(ActivityState.FAILED, failed.state)
        assertEquals("发布日期", failed.text)
        assertEquals("unavailable", failed.errorCode)
        assertEquals(details, Json.decodeFromString<ChatResponseDetails>(Json.encodeToString(ChatResponseDetails.serializer(), details)))

        val legacy = Json.decodeFromString<ChatResponseDetails>(
            """{"reasoning":"旧的思考","usedWebSearch":true,"queries":["旧查询"]}"""
        )
        assertEquals("旧的思考", legacy.reasoning)
        assertEquals(listOf("旧查询"), legacy.queries)
        assertTrue(legacy.activities.isEmpty())
    }

    @Test
    fun rejectsOverBudgetSerializedJsonBeforeSendingAndExplainsUpstream413() = runBlocking {
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("gateway error", HttpStatusCode.PayloadTooLarge)
        }
        HttpClient(engine).use { client ->
            val provider = OpenAICompatibleProvider(client, imageForRequest = { ByteArray(629_142) })
            val attachments = Json.encodeToString(
                ListSerializer(PersistedMessageImageAttachment.serializer()),
                List(10) { PersistedMessageImageAttachment(fileURL = "/fixture/$it.jpg") }
            )
            val oversized = chatRequest(
                history = listOf(MessageEntityStub(role = "user", text = "images", imageAttachmentsJson = attachments)),
                capabilities = ModelProfileEntity.CAPABILITY_VISION
            )
            val local = runCatching { provider.respondDirectly(oversized) }.exceptionOrNull()
            assertTrue(local?.message?.contains("8 MiB") == true)
            assertEquals(0, requests)

            val remote = runCatching {
                provider.respondDirectly(chatRequest(history = listOf(MessageEntityStub(role = "user", text = "hi"))))
            }.exceptionOrNull()
            assertTrue(remote?.message?.contains("HTTP 413") == true)
            assertTrue(remote?.message?.contains("代理") == true)
            assertEquals(1, requests)
        }
    }

    @Test
    fun creationToolRunsWhenModelCallsItAndReturnsAnObservation() = runBlocking {
        // allowExecution 现在永远为 true，模型决定是否调用工具
        var executions = 0
        var requests = 0
        val creation = ChatCreationTools(imageConfigured = true, videoConfigured = false,
            allowExecution = true) { tool, prompt ->
            executions++
            assertEquals(ChatCreationTools.Tool.GENERATE_IMAGE, tool)
            assertEquals("Foggy harbor", prompt)
            ChatCreationTools.Result.Generated
        }
        val engine = MockEngine { request ->
            requests++
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            val names = payload.getValue("tools").jsonArray.map {
                it.jsonObject.getValue("function").jsonObject.getValue("name").jsonPrimitive.content
            }.filterNot { it == "report_progress" }
            assertEquals(listOf("generate_image"), names)
            if (requests == 1) {
                respond("""
                    data: {"choices":[{"message":{"tool_calls":[{"id":"create-1","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"Foggy harbor\"}"}}]}}]}
                    data: [DONE]
                """.trimIndent())
            } else {
                val toolMessage = payload.getValue("messages").jsonArray.last().jsonObject
                assertEquals("tool", toolMessage.getValue("role").jsonPrimitive.content)
                assertEquals("create-1", toolMessage.getValue("tool_call_id").jsonPrimitive.content)
                val output = Json.parseToJsonElement(toolMessage.getValue("content").jsonPrimitive.content).jsonObject
                assertEquals("generated", output.getValue("status").jsonPrimitive.content)
                respond("""data: {"choices":[{"delta":{"content":"工具结果已处理。"}}]}""")
            }
        }
        HttpClient(engine).use { client ->
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "港口是什么样？"),
                MessageEntityStub(role = "assistant", text = "要我把刚才描述的港口画一张图吗？"),
                MessageEntityStub(role = "user", text = "好，就按这个来")))
                .copy(creationTools = creation)
            assertEquals("工具结果已处理。", agent(client).respond(request))
        }
        assertEquals(2, requests)
        assertEquals(1, executions)
    }

    @Test
    fun mediaCanRetryThenStopsRepeatingTheSameToolArguments() = runBlocking {
        var requests = 0
        val prompts = mutableListOf<String>()
        val events = mutableListOf<ChatResponseEvent>()
        val tools = ChatCreationTools(imageConfigured = true, videoConfigured = false, allowExecution = true) { _, prompt ->
            prompts.add(prompt)
            if (prompt == "第一版") ChatCreationTools.Result.Message("参考图未准备好") else ChatCreationTools.Result.Generated
        }
        val engine = MockEngine { request ->
            val count = ++requests
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            val messages = payload.getValue("messages").jsonArray.map { it.jsonObject }
            val observations = messages.filter { it.getValue("role").jsonPrimitive.content == "tool" }
            assertEquals((1 until count).map { "create-$it" }, observations.map { it.getValue("tool_call_id").jsonPrimitive.content })
            if (count == 2) assertTrue("参考图未准备好" in observations.last().getValue("content").jsonPrimitive.content)
            if (count == 5) {
                assertEquals("user", messages.last().getValue("role").jsonPrimitive.content)
                assertTrue("重复工具调用" in messages.last().getValue("content").jsonPrimitive.content)
            }
            if (count == 7) {
                assertFalse(payload.containsKey("tools"))
                assertTrue("本批次未执行" in observations.last().getValue("content").jsonPrimitive.content)
                respond("""data: {"choices":[{"delta":{"content":"已根据结果收尾。"}}]}""")
            } else {
                assertTrue(payload.containsKey("tools"))
                val arguments = when {
                    count == 1 -> """{"prompt":"第一版"}"""
                    count % 2 == 0 -> """{"prompt":"修订版","variant":"b"}"""
                    else -> """{ "variant": "b", "prompt": "修订版" }"""
                }
                val call = buildJsonObject {
                    put("id", "create-$count")
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", "generate_image")
                        put("arguments", arguments)
                    })
                }
                val responseBody = buildJsonObject {
                    put("choices", buildJsonArray {
                        add(buildJsonObject {
                            put("message", buildJsonObject { put("tool_calls", buildJsonArray { add(call) }) })
                        })
                    })
                }
                respond("data: $responseBody\n\ndata: [DONE]\n")
            }
        }
        HttpClient(engine).use { client ->
            val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "画一张插图")))
                .copy(creationTools = tools, onEvent = events::add)
            assertEquals("已根据结果收尾。", agent(client).respond(request))
        }
        assertEquals(1, events.count { it == ChatResponseEvent.ToolLoopStopped })
        assertEquals(listOf("第一版", "修订版"), prompts)
        assertEquals(7, requests)
    }

    @Test
    fun nativeSearchReturnsEvidenceBeforeExecutingCreation() = runBlocking {
        val prompts = mutableListOf<String>()
        var requests = 0
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val payload = Json.parseToJsonElement(body).jsonObject
            val messages = payload.getValue("messages").jsonArray.map { it.jsonObject }
            val tools = payload.getValue("tools").jsonArray.map { it.jsonObject }
            when (++requests) {
                1 -> {
                    assertEquals(listOf("generate_image", "use_native_web_search"),
                        tools.map { it.getValue("function").jsonObject.getValue("name").jsonPrimitive.content }
                            .filterNot { it == "report_progress" })  // report_progress 始终加入，过滤后对比
                    respond("""data: {"choices":[{"message":{"tool_calls":[{"id":"s","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"Official colors\"}"}},{"id":"premature","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"unknown palette\"}"}}]}}]}""")
                }
                2 -> {
                    assertEquals("deepseek_web_search", tools.single().getValue("type").jsonPrimitive.content)
                    assertEquals("Official colors", messages.last().getValue("content").jsonPrimitive.content)
                    respond("""{"choices":[{"message":{"content":"Cobalt blue","annotations":[{"type":"url_citation","url":"https://brand.example.test/colors"}]}}]}""")
                }
                3 -> {
                    val results = messages.filter { it["role"]?.jsonPrimitive?.content == "tool" }
                    assertEquals(listOf("s", "premature"), results.map { it.getValue("tool_call_id").jsonPrimitive.content })
                    val evidence = Json.parseToJsonElement(results.first().getValue("content").jsonPrimitive.content).jsonObject
                    assertEquals("Cobalt blue", evidence.getValue("summary").jsonPrimitive.content)
                    assertEquals("https://brand.example.test/colors", evidence.getValue("sources").jsonArray.single().jsonPrimitive.content)
                    assertTrue(prompts.isEmpty())
                    respond("""data: {"choices":[{"message":{"tool_calls":[{"id":"create","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"Cobalt blue poster\"}"}}]}}]}""")
                }
                else -> {
                    assertEquals("create", messages.last().getValue("tool_call_id").jsonPrimitive.content)
                    respond("""data: {"choices":[{"delta":{"content":"已完成。"}}]}""")
                }
            }
        }
        val original = chatRequest(listOf(MessageEntityStub(role = "user", text = "请查证后画张海报")))
        val events = mutableListOf<ChatResponseEvent>()
        val request = original.copy(
            provider = original.provider?.copy(baseUrl = "https://api.deepseek.com/v1"),
            model = original.model?.copy(modelIdentifier = "deepseek-flash"),
            webSearchEnabled = true,
            onEvent = events::add,
            creationTools = ChatCreationTools(imageConfigured = true, videoConfigured = false, allowExecution = true) { _, prompt ->
                prompts.add(prompt)
                ChatCreationTools.Result.Generated
            }
        )
        HttpClient(engine).use { client ->
            assertEquals("已完成。", agent(client).respond(request))
        }
        assertEquals(listOf("Cobalt blue poster"), prompts)
        assertEquals(4, requests)
        assertTrue(events.filterIsInstance<ChatResponseEvent.WebSearch>().any { it.sources.isNotEmpty() })
    }

    @Test fun nonDeepSeekNativeSearchFailsBeforeSendingToolSamplingRequest() = runBlocking {
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("""{"choices":[{"message":{"content":"unexpected"},"finish_reason":"stop"}]}""")
        }
        val request = chatRequest(listOf(MessageEntityStub(role = "user", text = "查一下今天天气"))).copy(
            webSearchEnabled = true,
            coordinateNativeSearch = true
        )
        HttpClient(engine).use { client ->
            try {
                agent(client).respond(request)
                fail("Expected IllegalArgumentException")
            } catch (_: IllegalArgumentException) {
            }
        }
        assertEquals(0, requests)
    }

    private fun chatRequest(
        history: List<MessageEntityStub>,
        capabilities: Int = ModelProfileEntity.CAPABILITY_TEXT_ONLY
    ) = ChatRequest(
        provider = ProviderProfileEntity(
            id = "fixture", name = "Fixture", providerType = "openai_compatible",
            baseUrl = "https://example.test/v1"
        ),
        model = ModelProfileEntity(
            providerId = "fixture", displayName = "Fixture", modelIdentifier = "fixture", capabilities = capabilities
        ),
        apiKey = null,
        history = history
    )

    private fun assertTrue(value: Boolean) {
        org.junit.Assert.assertTrue(value)
    }
}
