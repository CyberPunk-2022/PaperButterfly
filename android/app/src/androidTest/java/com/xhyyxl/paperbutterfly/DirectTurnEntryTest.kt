package com.xhyyxl.paperbutterfly

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.AgentLoop
import com.xhyyxl.paperbutterfly.domain.ModelClient
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatResponder
import com.xhyyxl.paperbutterfly.domain.ActivityKind
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatCreationTools
import com.xhyyxl.paperbutterfly.domain.ChatResponseEvent
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import com.xhyyxl.paperbutterfly.domain.MediaPreferences
import com.xhyyxl.paperbutterfly.domain.asChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ImageAnalysisTool
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.characters.encodeCharacterPhoto
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import com.xhyyxl.paperbutterfly.ui.chat.ChatViewModel
import com.xhyyxl.paperbutterfly.ui.chat.DirectTurnExecutor
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import com.xhyyxl.paperbutterfly.ui.chat.compactMap
import com.xhyyxl.paperbutterfly.domain.groupIntoTurns
import com.xhyyxl.paperbutterfly.domain.TurnMessageStatus
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DirectTurnEntryTest {
    @Test fun agentLoopResumesFromRoomAfterDisconnect() = verifyRecovery()
    @Test fun agentLoopSurvivesScreenDisposal() = verifyRecovery(dispose = true)
    @Test fun explicitStopRemovesCheckpoint() = verifyRecovery(stop = true)

    private fun verifyRecovery(dispose: Boolean = false, stop: Boolean = false) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "loop-${UUID.randomUUID()}"
        val receipts = mutableListOf<List<String>>()
        val reachedFinalRequest = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val messages = JSONObject(body).getJSONArray("messages")
            receipts.add((0 until messages.length()).mapNotNull {
                messages.getJSONObject(it).optString("tool_call_id").takeIf(String::isNotEmpty)
            })
            if (receipts.size == 3 && (dispose || stop)) {
                reachedFinalRequest.complete(Unit)
                awaitCancellation()
            }
            val result = when (receipts.size) {
                1 -> """{"choices":[{"message":{"tool_calls":[{"id":"progress","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"核对预报\"}"}},{"id":"lookup","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"weather\"}"}}]},"finish_reason":"tool_calls"}]}"""
                2 -> """{"choices":[{"message":{"content":"weather verified","server_tool_calls":[{"index":0,"calls":[{"index":0,"action":{"type":"search","queries":["weather"]},"sources":[{"url":"https://example.org/weather","title":"Forecast"}]}]}]},"finish_reason":"stop"}]}"""
                3 -> """{"error":{"message":"interrupted"}}"""
                else -> """{"choices":[{"message":{"content":"已恢复。"},"finish_reason":"stop"}]}"""
            }
            respond(result, status = if (receipts.size == 3) HttpStatusCode.ServiceUnavailable else HttpStatusCode.OK,
                headers = headersOf("Content-Type", "application/json"))
        })
        val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://api.deepseek.com")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "deepseek-flash")
        val keys = object : ApiKeyStore(null) {
            override fun getApiKey(providerId: String) = "fixture-secret"
        }
        fun viewModel(db: AppDatabase): ChatViewModel {
            val messages = db.eventRepository()
            return ChatViewModel(context, id, ConversationRepository(db), messages,
                ModelRepository(db.modelProfileDao()), ProviderRepository(db.providerProfileDao()), keys,
                OpenAICompatibleProvider(client), directExecutor = { state, progress ->
                    DirectTurnExecutor(context, id, messages, keys, AgentLoop(ModelClient(OpenAICompatibleProvider(client)::sample)),
                        ImageUnderstandingPipeline(client, messages, keys), state, progress)
                })
        }
        var db = AppDatabase.open(context, "$id.db")
        try {
            db.providerProfileDao().insertProvider(provider)
            db.modelProfileDao().insertModel(model)
            ConversationRepository(db).insertConversation(ConversationEntity(id, "测试", model.id))
            withTimeout(20_000) {
                val first = viewModel(db)
                first.uiState.first { it.model?.id == model.id }
                withContext(Dispatchers.Main) {
                    first.updateDraft("联网查一下杭州天气")
                    first.send()
                }
                if (dispose || stop) reachedFinalRequest.await()
                if (stop) withContext(Dispatchers.Main) { first.stop() }
                if (!dispose) first.isSending.first { !it }
                first.viewModelScope.coroutineContext.job.cancelAndJoin()
                db.close()

                db = AppDatabase.open(context, "$id.db")
                val events = db.eventRepository()
                val rows = events.events(id)
                val turns = groupIntoTurns(rows.compactMap())
                if (stop) {
                    assertEquals(TurnMessageStatus.cancelled, turns.last().status)
                    assertTrue(rows.none { it.kindRawValue == TurnEventKind.agentCheckpoint.name })
                    return@withTimeout
                }
                assertEquals(TurnMessageStatus.interrupted, turns.last().status)
                val saved = rows.single { it.kindRawValue == TurnEventKind.agentCheckpoint.name }
                assertFalse(saved.payloadJson.contains("fixture-secret"))
                val anchor = rows.single { it.id == turns.last().finalAnswer?.id }
                val retry = viewModel(db)
                retry.uiState.first { it.model?.id == model.id }
                withContext(Dispatchers.Main) { retry.retryInterrupted(anchor, turns) }
                retry.isSending.first { !it }
                retry.viewModelScope.coroutineContext.job.cancelAndJoin()
                val current = events.events(id)
                val completed = groupIntoTurns(current.compactMap()).last()
                assertEquals(TurnMessageStatus.completed, completed.status)
                assertEquals(anchor.id, completed.finalAnswer?.id)
                assertEquals("已恢复。", events.getMessagesByConversation(id).last().text)
                assertEquals(1, completed.progressMessages.size)
                assertFalse(current.any { it.kindRawValue == TurnEventKind.agentCheckpoint.name })
                val ids = listOf("progress", "lookup")
                assertEquals(listOf(emptyList(), emptyList(), ids, ids), receipts)
            }
        } finally {
            db.close()
            context.deleteDatabase("$id.db")
            client.close()
        }
    }

    @Test fun characterOpeningPersistsAndSendOmitsOpenUIInBothGlobalStates() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "character-turn-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(key: String, mode: Int) = base.getSharedPreferences("$name-$key", mode)
        }
        val databaseName = "$name.db"
        val db = AppDatabase.open(context, databaseName)
        val client = HttpClient(Android)
        val preferences = OpenUIRuntime.preferences(context)
        val repository = ConversationRepository(db)
        val messages = db.eventRepository()
        val provider = ProviderProfileEntity(name = "test", providerType = "openai_compatible", baseUrl = "https://example.org")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "test", modelIdentifier = "test")
        val newModel = ModelProfileEntity(providerId = provider.id, displayName = "Updated", modelIdentifier = "updated")
        val photo = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888).let {
            it.eraseColor(Color.BLUE)
            encodeCharacterPhoto(it).also { _ -> it.recycle() }
        }
        val character = CharacterProfileEntity(name = "新对话", setting = "只在午夜开放的图书馆",
            greeting = "你来还哪一本书？", scene = "门上的银铃响了。", avatar = photo, background = photo)
        val sent = mutableListOf<ChatRequest>()
        val returnedCard = "```openui-lang\nroot = Text(\"不应成为卡片\")\n```"
        val keys = ApiKeyStore(null)
        val vm = ChatViewModel(context, character.id, repository, messages,
            ModelRepository(db.modelProfileDao()), ProviderRepository(db.providerProfileDao()),
            keys, OpenAICompatibleProvider(client), directExecutor = { state, progress ->
                DirectTurnExecutor(context, character.id, messages, keys, ChatResponder { request ->
                    sent.add(request)
                    returnedCard
                }, ImageUnderstandingPipeline(client, messages, keys), state, progress)
            })
        try {
            db.providerProfileDao().insertProvider(provider)
            db.modelProfileDao().insertModel(model)
            db.modelProfileDao().insertModel(newModel)
            repository.insertCharacter(character)
            assertEquals(character.id, repository.openCharacterConversation(character.id, model.id, setOf(model.id)))
            val opening = messages.getMessagesByConversation(character.id).single()
            assertEquals(character.greeting, opening.text)
            messages.updateFixture(opening.copy(text = character.legacyOpeningMessage))
            assertEquals(character.id, repository.openCharacterConversation(character.id, newModel.id, setOf(model.id, newModel.id)))
            assertTrue(repository.getRegularConversationsFlow().first().isEmpty())
            assertEquals(character.greeting, messages.getMessagesByConversation(character.id).single().text)
            withTimeout(10_000) {
                vm.uiState.first { it.character?.id == character.id && it.model?.id == model.id }
                for (enabled in listOf(false, true)) {
                    preferences.edit().putBoolean("enabled", enabled).commit()
                    assertEquals(enabled, OpenUIRuntime.enabled(context))
                    withContext(Dispatchers.Main) {
                        vm.updateDraft("我来借书。")
                        vm.send()
                    }
                    vm.isSending.first { !it }
                    val request = sent.last()
                    assertFalse(request.allowsGenerativeUI)
                    assertNull(request.appGuide)
                    assertNull(request.characterCreator)
                    assertNull(request.turnContext?.cardPrompt)
                    val system = request.history.first().text
                    assertTrue(system.contains(character.systemPrompt))
                    assertTrue(system.contains(character.scene))
                    assertTrue(system.contains(character.greeting))
                    assertFalse(system.contains("AI 行为准则"))
                    assertFalse(system.contains("故事发展大纲"))
                    assertTrue(system.contains("括号内的动作、神态和心理描写使用第一人称"))
                    assertEquals(MessageEntity.ROLE_SYSTEM, request.history.first().role)
                    assertEquals(MessageEntity.ROLE_USER, request.history[1].role)
                    val assistantHistory = request.history.filter { it.role == MessageEntity.ROLE_ASSISTANT }
                    assertTrue(assistantHistory.none { it.text == character.greeting })
                    val saved = messages.getMessagesByConversation(character.id).last()
                    assertEquals(returnedCard, saved.text)
                    assertTrue(MarkdownBlockParser.parse(saved.text, widgetsEnabled = request.allowsGenerativeUI)
                        .none { it is MarkdownBlock.OpenUI || it is MarkdownBlock.Widget })
                }
                val edited = character.copy(
                    name = "新馆长", setting = "每天黎明开放。", scene = "雨已经停了。",
                    greeting = "早上好。", modelProfileId = newModel.id, background = null,
                    behaviorGuidelines = "不代替访客说话。\n保持简短。", storyOutline = "等访客决定后再开启档案室。"
                )
                withContext(Dispatchers.Main) {
                    vm.saveCharacter(edited)
                    vm.updateDraft("我来借书。")
                    vm.send()
                }
                vm.isSending.first { !it }
                val request = sent.last()
                assertEquals(newModel.id, request.model?.id)
                assertTrue(request.history.first().text.contains(edited.scene))
                assertTrue(request.history.first().text.contains(edited.setting))
                assertTrue(request.history.first().text.contains(edited.greeting))
                assertFalse(request.history.first().text.contains(character.greeting))
                assertTrue(request.history.first().text.contains("AI 行为准则\n不代替访客说话。\n保持简短。"))
                assertTrue(request.history.first().text.contains("等访客决定后再开启档案室。"))
                assertFalse(request.history.first().text.contains(character.scene))
                assertNull(request.turnContext?.cardPrompt)
            }
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            db.close()
        }

        val reopened = AppDatabase.open(context, databaseName)
        try {
            val saved = checkNotNull(reopened.conversationDao().getCharacter(character.id))
            assertArrayEquals(photo, saved.avatar)
            assertNull(saved.background)
            assertEquals("早上好。", saved.greeting)
            assertEquals(newModel.id, saved.modelProfileId)
            assertEquals("不代替访客说话。\n保持简短。", saved.behaviorGuidelines)
            assertEquals("等访客决定后再开启档案室。", saved.storyOutline)
            assertEquals("新馆长", reopened.conversationDao().getConversationById(character.id)?.title)
            val history = reopened.eventRepository().getMessagesByConversation(character.id)
            assertEquals(7, history.size)
            assertEquals(saved.greeting, history.first().text)
        } finally {
            reopened.close()
            base.deleteDatabase(databaseName)
        }
    }

    @Test fun referenceSearchRunsOnlyWhenTheModelUsesTheCreationTool() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "creation-timeline-${UUID.randomUUID()}"
        val context = object : ContextWrapper(base) {
            override fun getSharedPreferences(key: String, mode: Int) = base.getSharedPreferences("$name-$key", mode)
        }
        val db = AppDatabase.open(context, "$name.db")
        val client = HttpClient(Android)
        val provider = ProviderProfileEntity(name = "test", providerType = "openai_compatible", baseUrl = "https://example.org")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "test", modelIdentifier = "test")
        val messages = db.eventRepository()
        val conversations = ConversationRepository(db)
        val prefs = MediaPreferences(context)
        val settings = MediaModelSettings("https://images.example.org", "fixture")
        prefs.save(CreatedMedia.Kind.IMAGE, settings, MediaModelSettings.ImageFormat.ARK)
        val keyStore = object : ApiKeyStore(null) {
            override fun getApiKey(providerId: String) = if (providerId == MediaModelSettings.IMAGE_CREDENTIAL_ID)
                prefs.credential("fixture", settings.baseUrl) else "fixture"
        }
        var useTool = true
        var stopToolLoop = false
        var expectedImageSearchNotice: String? = null
        var imageCandidates = emptyList<ChatWebImage>()
        val liveSearches = mutableListOf<List<Pair<ActivityKind, ActivityState>>>()
        val helpQuestion = "为什么我在纸蝴蝶里能查网页，却搜不到图片？"
        val responder = ChatResponder { request ->
            val tools = request.creationTools
            val expectedNotice = expectedImageSearchNotice
            if (request.history.last().text == helpQuestion) {
                assertNotNull(request.appGuide)
                assertNotNull(request.characterCreator)
                assertNotNull(request.webResearch?.searchImages)
                assertNull(request.turnContext?.imageSearchNotice)
                "help"
            } else if (expectedNotice != null) {
                assertTrue(request.turnContext?.imageSearchNotice?.contains(expectedNotice) == true)
                assertNotNull(request.webResearch?.searchImages)
                "这次没搜到可展示的角色图。"
            } else if (tools == null) {
                check(request.history.first().text.contains("参考图规划器"))
                """{"prompt":"角色肖像","subjects":[{"name":"铃屋什造","aliases":[],"query":"铃屋什造 角色造型"}]}"""
            } else if (useTool) {
                val result = tools.execute(ChatCreationTools.Tool.GENERATE_IMAGE, """{"prompt":"角色肖像"}""")
                (result as ChatCreationTools.Result.Message).message
            } else {
                if (stopToolLoop) request.onEvent(ChatResponseEvent.ToolLoopStopped)
                "准备创作。"
            }
        }
        val vm = ChatViewModel(context, name, conversations, messages,
            ModelRepository(db.modelProfileDao()), ProviderRepository(db.providerProfileDao()),
            keyStore, OpenAICompatibleProvider(client), directExecutor = { state, progress ->
                DirectTurnExecutor(context, name, messages, keyStore, responder, ImageUnderstandingPipeline(client, messages, keyStore),
                    state, progress, searchImages = { _, _ ->
                        val live = checkNotNull(progress.response.value).details.activities
                        liveSearches.add(live.map { it.kind to it.state })
                        imageCandidates
                    })
            })
        try {
            db.providerProfileDao().insertProvider(provider)
            db.modelProfileDao().insertModel(model)
            conversations.insertConversation(ConversationEntity(name, "新对话", model.id))
            withTimeout(15_000) {
                vm.uiState.first { it.model?.id == model.id }
                for (tool in listOf(true, false)) {
                    useTool = tool
                    liveSearches.clear()
                    withContext(Dispatchers.Main) {
                        vm.updateDraft("能给我画一张铃屋什造吗")
                        vm.send()
                    }
                    vm.isSending.first { !it }
                    val saved = messages.getMessagesByConversation(name).last()
                    assertEquals(MessageEntity.STATUS_COMPLETED, saved.status)
                    if (!tool) {
                        assertTrue(liveSearches.isEmpty())
                        assertEquals("准备创作。", saved.text)
                        assertTrue(saved.responseDetailsJson.asChatResponseDetails()?.activities.isNullOrEmpty())
                        continue
                    }
                    assertEquals(List(2) { listOf(ActivityKind.IMAGE_SEARCH to ActivityState.RUNNING) }, liveSearches)
                    val details = checkNotNull(saved.responseDetailsJson.asChatResponseDetails())
                    val activity = details.activities.single()
                    assertEquals(ActivityKind.IMAGE_SEARCH, activity.kind)
                    assertEquals(ActivityState.FAILED, activity.state)
                    assertEquals("参考图搜索没有返回图片。", activity.errorCode)
                    assertEquals(activity.errorCode, saved.text)
                }
                stopToolLoop = true
                liveSearches.clear()
                withContext(Dispatchers.Main) {
                    vm.updateDraft("能给我画一张铃屋什造吗")
                    vm.send()
                }
                vm.isSending.first { !it }
                val saved = messages.getMessagesByConversation(name).last()
                assertEquals(MessageEntity.STATUS_COMPLETED, saved.status)
                assertEquals("准备创作。", saved.text)
                assertTrue(liveSearches.isEmpty())

                withContext(Dispatchers.Main) {
                    vm.updateDraft(helpQuestion)
                    vm.send()
                }
                vm.isSending.first { !it }
                assertEquals("help", messages.getMessagesByConversation(name).last().text)
                assertTrue(liveSearches.isEmpty())

                val searchCases = listOf(
                    "没有搜到图片候选。" to emptyList(),
                    "相关候选图片暂时无法加载。" to listOf(ChatWebImage(url = "http://images.example.test/unavailable.png"))
                )
                for ((notice, candidates) in searchCases) {
                    expectedImageSearchNotice = notice
                    imageCandidates = candidates
                    withContext(Dispatchers.Main) {
                        vm.updateDraft("你能找个雾原真的图给我看吗")
                        vm.send()
                    }
                    vm.isSending.first { !it }
                    val imageReply = messages.getMessagesByConversation(name).last()
                    assertEquals("这次没搜到可展示的角色图。", imageReply.text)
                    val activity = checkNotNull(imageReply.responseDetailsJson.asChatResponseDetails()).activities.single()
                    assertEquals(listOf("雾原真的图"), activity.queries)
                    assertEquals(ActivityState.FAILED, activity.state)
                    assertEquals(notice, activity.errorCode)
                }
            }
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            db.close()
            base.deleteDatabase("$name.db")
            base.deleteSharedPreferences("$name-creation_models")
        }
    }

    @Test fun imageSearchChecksOnlyNeededCandidatesAndReusesCaptions() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = "vision-search-${UUID.randomUUID()}"
        val database = AppDatabase.open(context, "$id.db")
        val messages = database.eventRepository()
        val conversations = ConversationRepository(database)
        val provider = ProviderProfileEntity(name = "Vision", providerType = "openai_compatible", baseUrl = "https://api.deepseek.com")
        val model = ModelProfileEntity(
            providerId = provider.id, displayName = "Vision", modelIdentifier = "vision",
            capabilities = ModelProfileEntity.CAPABILITY_TEXT_ONLY or ModelProfileEntity.CAPABILITY_VISION
        )
        val keyStore = object : ApiKeyStore(null) {
            override fun getApiKey(providerId: String) = "fixture"
        }
        val caption = "蓝色人物插画。"
        val match = """{"summary":"$caption","relevant":true}"""
        val reject = """{"summary":"山路。","relevant":false}"""
        val unknown = """{"summary":"只能看到远处轮廓。","relevant":null}"""
        val truncated = "{\"summary\":\"模型输出截断"
        data class SearchCase(
            val responses: List<String?>,
            val downloads: List<Int>,
            val vision: List<Int>,
            val selected: List<Int>,
            val captions: List<String?>,
            val inspect: Boolean = false
        )
        val cases = listOf(
            SearchCase(listOf(match, match), listOf(0), listOf(0), listOf(0), listOf(caption)),
            SearchCase(listOf(reject, match, match), listOf(0, 1), listOf(0, 1), listOf(1), listOf(caption)),
            SearchCase(listOf(null, match, match), listOf(0, 1), listOf(1), listOf(1), listOf(caption)),
            SearchCase(listOf(unknown, match, match), listOf(0, 1), listOf(0, 1), listOf(1), listOf(caption)),
            SearchCase(listOf(truncated, reject), listOf(0, 1), listOf(0, 1), listOf(0), listOf(null)),
            SearchCase(listOf(match, match, match), listOf(0, 1), listOf(0, 1), listOf(0, 1), listOf(caption, caption), inspect = true)
        )
        val inspectionQuestion = "找两张雾原真的照片，并比较它们的色彩"
        val downloads = mutableListOf<Int>()
        val visionRequests = mutableListOf<Int>()
        val visionPrompts = mutableListOf<String>()
        val mainPrompts = mutableListOf<String>()
        var responses = emptyList<String?>()
        val engine = MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val isVerification = body.contains("你是图片相关性校验工具")
            val content = if (isVerification) {
                assertTrue(body.contains("无法判断时为 null"))
                assertEquals("disabled", JSONObject(body).getJSONObject("thinking").getString("type"))
                val candidate = downloads.last()
                visionRequests.add(candidate)
                visionPrompts.add(body)
                checkNotNull(responses[candidate])
            } else {
                mainPrompts.add(body)
                "两张图片的色彩接近。"
            }
            val stream = JSONObject(body).optBoolean("stream")
            val choice = JSONObject().put(if (stream) "delta" else "message", JSONObject().put("content", content))
            val payload = JSONObject().put("choices", JSONArray().put(choice)).toString()
            val contentType = if (stream) "text/event-stream" else "application/json"
            respond(if (stream) "data: $payload\n\ndata: [DONE]\n" else payload,
                headers = headersOf("Content-Type", contentType))
        }
        val client = HttpClient(engine)
        val vm = ChatViewModel(context, id, conversations, messages,
            ModelRepository(database.modelProfileDao()), ProviderRepository(database.providerProfileDao()),
            keyStore, OpenAICompatibleProvider(client), directExecutor = { state, progress ->
                DirectTurnExecutor(
                    context, id, messages, keyStore, AgentLoop(ModelClient(OpenAICompatibleProvider(client)::sample)),
                    ImageUnderstandingPipeline(client, messages, keyStore, ImageAnalysisTool(client, File::readBytes)),
                    state, progress,
                    searchImages = { _, _ -> responses.indices.map { ChatWebImage(url = "https://images.example.test/$it") } },
                    loadSearchPreview = { image ->
                        val candidate = image.url.substringAfterLast('/').toInt()
                        downloads.add(candidate)
                        responses[candidate]?.let { ByteArray(100) }
                    }
                )
            })
        try {
            database.providerProfileDao().insertProvider(provider)
            database.modelProfileDao().insertModel(model)
            conversations.insertConversation(ConversationEntity(id, "搜索测试", model.id))
            withTimeout(20_000) {
                vm.uiState.first { it.model?.id == model.id }
                for ((index, scenario) in cases.withIndex()) {
                    responses = scenario.responses
                    downloads.clear()
                    visionRequests.clear()
                    visionPrompts.clear()
                    mainPrompts.clear()
                    withContext(Dispatchers.Main) {
                        vm.updateDraft(if (scenario.inspect) inspectionQuestion else "找一张雾原真的照片")
                        vm.send()
                    }
                    vm.isSending.first { !it }
                    val reply = messages.getMessagesByConversation(id).last()
                    val details = checkNotNull(reply.responseDetailsJson.asChatResponseDetails())
                    assertEquals("Scenario $index", scenario.downloads, downloads)
                    assertEquals("Scenario $index", scenario.vision, visionRequests)
                    assertEquals("Scenario $index", scenario.selected, details.webImages.map { it.url.substringAfterLast('/').toInt() })
                    assertEquals(scenario.captions, details.webImages.map { it.caption })
                    assertEquals(if (scenario.inspect) scenario.vision.size else 0, visionPrompts.count { it.contains(inspectionQuestion) })
                    assertEquals(1, mainPrompts.size)
                    if (scenario.inspect) {
                        assertTrue(mainPrompts.single().contains(caption))
                        assertTrue(details.imageComparison)
                    }
                }
            }
        } finally {
            vm.viewModelScope.cancel()
            client.close()
            database.close()
            context.deleteDatabase("$id.db")
        }
    }

    @Test fun normalSendRoutesAfterCommitAndStopCancelsTheBoundRequest() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "direct-entry-${UUID.randomUUID()}.db"
        val db = AppDatabase.open(context, name)
        val client = HttpClient(Android)
        val conversationId = UUID.randomUUID().toString()
        val enteredModel = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val provider = ProviderProfileEntity(name = "test", providerType = "openai_compatible", baseUrl = "https://example.org")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "test", modelIdentifier = "test")
        val messages = db.eventRepository()
        val conversations = ConversationRepository(db)
        val keyStore = ApiKeyStore(null)
        val responder = ChatResponder {
            val assistant = messages.getMessagesByConversation(conversationId).last()
            assertEquals(MessageEntity.STATUS_PENDING, assistant.status)
            assertEquals("direct", assistant.executionMode)
            calls.add(checkNotNull(assistant.clientRequestId))
            enteredModel.complete(Unit)
            awaitCancellation()
        }
        var viewModel: ChatViewModel? = null
        try {
            db.providerProfileDao().insertProvider(provider)
            db.modelProfileDao().insertModel(model)
            conversations.insertConversation(ConversationEntity(conversationId, "新对话", model.id))
            val vm = ChatViewModel(
                context, conversationId, conversations, messages,
                ModelRepository(db.modelProfileDao()), ProviderRepository(db.providerProfileDao()),
                keyStore, OpenAICompatibleProvider(client),
                directExecutor = { state, progress ->
                    DirectTurnExecutor(context, conversationId, messages, keyStore, responder,
                        ImageUnderstandingPipeline(client, messages, keyStore), state, progress)
                }
            )
            viewModel = vm
            withTimeout(10_000) {
                vm.uiState.first { it.model?.id == model.id }
                withContext(Dispatchers.Main) {
                    vm.updateDraft("那你能直接生成图片吗？")
                    vm.send()
                }
                vm.isSending.first { !it }
                val first = messages.getMessagesByConversation(conversationId).last()
                assertEquals(MessageEntity.STATUS_COMPLETED, first.status)
                assertTrue(first.text.contains("生图配置"))
                assertEquals("direct", first.executionMode)
                assertNotNull(first.clientRequestId)
                assertTrue(calls.isEmpty())

                withContext(Dispatchers.Main) {
                    vm.updateDraft("你好")
                    vm.send()
                }
                enteredModel.await()
                withContext(Dispatchers.Main) { vm.stop() }
                vm.isSending.first { !it }
                val history = messages.getMessagesByConversation(conversationId)
                assertEquals(4, history.size)
                val cancelled = history.last()
                assertEquals(MessageEntity.STATUS_CANCELLED, cancelled.status)
                assertEquals(listOf(cancelled.clientRequestId), calls)
                assertNotEquals(first.clientRequestId, cancelled.clientRequestId)

                val locked = CompletableDeferred<Unit>()
                val unlock = CompletableDeferred<Unit>()
                val lockJob = launch {
                    db.withTransaction {
                        locked.complete(Unit)
                        unlock.await()
                    }
                }
                locked.await()
                try {
                    withContext(Dispatchers.Main) {
                        vm.updateDraft("取消等待写入的请求")
                        vm.send()
                        vm.stop()
                    }
                } finally {
                    unlock.complete(Unit)
                }
                lockJob.join()
                vm.isSending.first { !it }
                val afterStop = messages.getMessagesByConversation(conversationId)
                assertEquals(6, afterStop.size)
                assertEquals(MessageEntity.STATUS_CANCELLED, afterStop.last().status)
                assertEquals(1, calls.size)
            }
        } finally {
            viewModel?.viewModelScope?.cancel()
            client.close()
            db.close()
            context.deleteDatabase(name)
        }
    }
}
