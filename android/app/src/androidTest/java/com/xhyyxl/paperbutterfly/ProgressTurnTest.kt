package com.xhyyxl.paperbutterfly

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.xhyyxl.paperbutterfly.localization.appText
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.*
import com.xhyyxl.paperbutterfly.data.repository.*
import com.xhyyxl.paperbutterfly.domain.*
import com.xhyyxl.paperbutterfly.ui.chat.*
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ProgressTurnTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun searchProcessStartsCollapsed() = checkSearchHistory(extraPages = 0)
    @Test fun longSearchKeepsHeaderVisible() = checkSearchHistory(extraPages = 24)

    private fun checkSearchHistory(extraPages: Int) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as PaperButterflyApplication
        val name = "search-process-${UUID.randomUUID()}.db"
        val db = AppDatabase.open(app, name)
        val repo = ConversationRepository(db)
        val events = db.eventRepository()
        val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "offline")
        val chat = ConversationEntity(title = "周末书展", modelProfileId = model.id)
        fun capture(state: String) {
            ui.waitForIdle()
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            app.cacheDir.resolve("search-$state.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        try {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
                repo.insertConversation(chat)
                events.append(chat.id, TurnEventKind.userMessage, Json.encodeToString(UserMessagePayload("帮我查一下周末书展的活动安排。")))
                events.append(chat.id, TurnEventKind.agentMessage, Json.encodeToString(AgentMessagePayload("周六上午有新书分享会，周日下午有读者见面会。")))
                if (extraPages == 0) {
                    events.append(chat.id, TurnEventKind.agentMessage, Json.encodeToString(AgentMessagePayload("我先核对主办方的日程和场馆公告。", TurnMessagePhase.commentary)))
                }
                events.append(chat.id, TurnEventKind.webSearch, Json.encodeToString(ChatActivity("search", ActivityKind.SEARCH, ActivityState.COMPLETED,
                    queries = listOf("书展 活动日程"), results = listOf(ChatWebSource("https://example.org/fair#events", "书展日程"),
                        ChatWebSource("https://example.org/meet", "读者见面会")))))
                events.append(chat.id, TurnEventKind.webSearch, Json.encodeToString(ChatActivity("more", ActivityKind.SEARCH, ActivityState.COMPLETED,
                    queries = listOf("书展 场馆公告"), results = listOf(ChatWebSource("https://example.org/venue", "场馆公告")) +
                        (1..extraPages).map { ChatWebSource("https://example.org/result/$it", "活动介绍 $it") })))
                events.append(chat.id, TurnEventKind.pageFetch, Json.encodeToString(ChatActivity("read", ActivityKind.FETCH_PAGE, ActivityState.COMPLETED,
                    page = ChatWebSource("https://example.org/fair", "周末书展活动日程"))))
            }
            val factory = viewModelFactory {
                initializer {
                    ChatViewModel(app, chat.id, repo, events, ModelRepository(db.modelProfileDao()),
                        ProviderRepository(db.providerProfileDao()), ApiKeyStore(null), app.modelProvider,
                        directExecutor = { _, _ -> error("History should not send a request") })
                }
            }
            val vm = ui.runOnUiThread { ViewModelProvider(ui.activity, factory)["chat_" + chat.id, ChatViewModel::class.java] }
            ui.setContent { MaterialTheme { ChatScreen(chat.id, onBack = {}) } }
            ui.waitUntil(8000) { vm.uiState.value.model != null && vm.turns.value?.isNotEmpty() == true }
            val count = 3 + extraPages
            val button = ui.onNodeWithText(appText("找到 $count 篇网页", "Found $count pages"))
            val query = ui.onNodeWithText("书展 活动日程")
            button.assertIsDisplayed()
            if (extraPages == 0) ui.onNodeWithText("我先核对", substring = true).assertIsDisplayed()
            query.assertDoesNotExist()
            ui.onNodeWithText(appText("搜索详情")).assertDoesNotExist()
            if (extraPages == 0) capture("collapsed")
            button.performClick()
            query.assertIsDisplayed()
            ui.onNodeWithText("书展 场馆公告").assertIsDisplayed()
            ui.onNodeWithText("1. 周末书展活动日程").assertIsDisplayed()
            if (extraPages == 0) capture("expanded")
            button.assertIsDisplayed()
            button.performClick()
            query.assertDoesNotExist()
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            db.close()
            app.deleteDatabase(name)
        }
    }

    private fun withDirectChat(
        responder: ChatResponder,
        check: (ChatViewModel, TurnEventRepository, ConversationEntity, PaperButterflyApplication, String) -> Unit
    ) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PaperButterflyApplication
        val name = "progress-${UUID.randomUUID()}.db"
        val db = AppDatabase.open(app, name)
        val repo = ConversationRepository(db)
        val events = db.eventRepository()
        val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "offline")
        val chat = ConversationEntity(title = "Test", modelProfileId = model.id)
        val keys = ApiKeyStore(null)
        try {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
                repo.insertConversation(chat)
            }
            val factory = viewModelFactory {
                initializer {
                    ChatViewModel(app, chat.id, repo, events, ModelRepository(db.modelProfileDao()),
                        ProviderRepository(db.providerProfileDao()), keys, app.modelProvider,
                        directExecutor = { state, progress ->
                            DirectTurnExecutor(app, chat.id, events, keys, responder, app.imageUnderstandingPipeline, state, progress)
                        })
                }
            }
            val vm = ui.runOnUiThread { ViewModelProvider(ui.activity, factory)["chat_" + chat.id, ChatViewModel::class.java] }
            ui.setContent { MaterialTheme { ChatScreen(chat.id, onBack = {}) } }
            ui.waitUntil(8000) { vm.uiState.value.model != null && vm.turns.value != null }
            check(vm, events, chat, app, name)
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            db.close()
            app.deleteDatabase(name)
        }
    }

    @Test fun searchCountSurvivesNextLookupAndStopping() {
        val urls = (1..85).map { ChatWebSource("https://example.org/$it", "资料 $it") }
        val start = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val responder = ChatResponder { request ->
            request.onEvent(ChatResponseEvent.ProgressReport("核对金价和利率。"))
            val first = ChatActivity("a:web:0:0", ActivityKind.SEARCH, ActivityState.COMPLETED,
                queries = listOf("gold"), results = urls.take(7))
            request.onEvent(ChatResponseEvent.ResearchActivity(first))
            request.onEvent(ChatResponseEvent.WebSearch(SearchPhase.SUMMARY, queries = first.queries, sources = urls.take(35)))
            start.await()
            val next = ChatActivity("b:web:0:0", ActivityKind.SEARCH, ActivityState.RUNNING, queries = listOf("rates"))
            request.onEvent(ChatResponseEvent.WebSearch(SearchPhase.STARTED, "b:0:0", next.queries, activities = listOf(next)))
            finish.await()
            val done = next.copy(state = ActivityState.COMPLETED, results = urls.drop(34))
            request.onEvent(ChatResponseEvent.WebSearch(SearchPhase.FINISHED, "b:0:0", done.queries, done.results, listOf(done)))
            request.onEvent(ChatResponseEvent.ResearchActivity(ChatActivity("c:web:0:0", ActivityKind.SEARCH, ActivityState.RUNNING)))
            awaitCancellation()
        }
        withDirectChat(responder) { vm, _, chat, app, name ->
            fun header(count: Int) = ui.onNodeWithText(appText("找到 $count 篇网页", "Found $count pages"))
            ui.runOnUiThread { vm.updateDraft("调研黄金走势"); vm.send() }
            ui.waitUntil(8000) { vm.turns.value?.lastOrNull()?.activityEvents?.size == 1 }
            header(35).assertIsDisplayed().performClick()
            start.complete(Unit)
            ui.waitUntil(8000) { vm.turns.value?.lastOrNull()?.activityEvents?.size == 2 }
            header(35).assertIsDisplayed()
            ui.onNodeWithText("rates").assertIsDisplayed()
            finish.complete(Unit)
            ui.waitUntil(8000) { vm.turns.value?.lastOrNull()?.activityEvents?.size == 3 }
            header(85).assertIsDisplayed()
            ui.onNodeWithText("1. 资料 1").assertIsDisplayed()
            header(85).performClick()
            ui.runOnUiThread { vm.stop() }
            ui.waitUntil(8000) { !vm.isSending.value }
            header(85).assertIsDisplayed()
            val reopened = AppDatabase.open(app, name)
            try {
                val turn = runBlocking { groupIntoTurns(reopened.eventRepository().events(chat.id).compactMap()).single() }
                val group = (turn.processRows(rebuildChatResponseDetails(turn.agentEvents)).last() as TurnProcessRow.Search).group
                assertEquals(urls, group.pages)
            } finally { reopened.close() }
        }
    }

    @Test fun orderedProgress() {
        val requests = mutableListOf<ChatRequest>()
        var followUpBody = ""
        val responder = ChatResponder { request ->
            requests.add(request)
            fun report(text: String) = request.onEvent(ChatResponseEvent.ProgressReport(text))
            val search = ChatActivity("a", ActivityKind.SEARCH, ActivityState.RUNNING, queries = listOf("price"))
            when (requests.size) {
                1 -> {
                    request.onDraft?.invoke("DRAFTONLY")
                    request.onDraft?.invoke("")
                    report("PLANONLY")
                    report(" PLANONLY ")
                    request.onEvent(ChatResponseEvent.ResearchActivity(search))
                    report("CHECKDATES")
                    awaitCancellation()
                }
                2 -> {
                    report("RETRYPLAN")
                    request.onEvent(ChatResponseEvent.ResearchActivity(search))
                    error("Service unavailable")
                }
                3 -> "LATERANSWER"
                4 -> {
                    report("RETRYPLAN")
                    report("NEWOBSERVATION")
                    request.onEvent(ChatResponseEvent.ResearchActivity(search.copy(state = ActivityState.COMPLETED)))
                    "RECOVERED"
                }
                else -> HttpClient(MockEngine { outgoing ->
                    followUpBody = (outgoing.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                    respond("""data: {"choices":[{"delta":{"content":"FOLLOWUP"}}]}""")
                }).use { AgentLoop(ModelClient(OpenAICompatibleProvider(it)::sample)).respond(request) }
            }
        }
        withDirectChat(responder) { vm, events, chat, app, name ->
            fun send(text: String) = ui.runOnUiThread { vm.updateDraft(text); vm.send() }
            fun read() = runBlocking { groupIntoTurns(events.events(chat.id).compactMap()) }
            send("QUESTION")
            ui.waitUntil(8000) { vm.turns.value?.lastOrNull()?.processEvents?.size == 3 }
            ui.onNodeWithText("PLANONLY").assertIsDisplayed()
            ui.onNodeWithText("CHECKDATES").assertIsDisplayed()
            ui.onNodeWithText("price").assertDoesNotExist()
            ui.onNodeWithText(appText("正在搜索网页…")).performClick()
            ui.onNodeWithText("price").assertIsDisplayed()
            val during = read().single()
            assertEquals(listOf(TurnEventKind.agentMessage, TurnEventKind.webSearch, TurnEventKind.agentMessage),
                during.processEvents.map { it.kind })
            assertEquals("", during.finalAnswer?.toMessageEntity()?.text)
            assertTrue(vm.isSending.value)
            ui.runOnUiThread { vm.stop() }
            ui.waitUntil(8000) { !vm.isSending.value }
            ui.onNodeWithText(appText("搜索已停止")).assertIsDisplayed()
            ui.onNodeWithText("price").assertIsDisplayed()
            requests.first().onEvent(ChatResponseEvent.ProgressReport("LATE"))
            val stopped = read().single()
            assertEquals(TurnMessageStatus.cancelled, stopped.status)
            assertEquals(2, stopped.progressMessages.size)
            assertEquals(ActivityState.STOPPED, stopped.activityEvents.single().activity?.state)
            send("FAILME")
            ui.waitUntil(8000) { !vm.isSending.value }
            val failure = read().last()
            assertEquals(TurnMessageStatus.interrupted, failure.status)
            assertEquals(ActivityState.FAILED, failure.activityEvents.single().activity?.state)
            val anchor = checkNotNull(failure.finalAnswer).id
            ui.runOnUiThread { vm.dismissError() }
            send("LATER")
            ui.waitUntil(8000) { !vm.isSending.value }
            val before = read()
            val ref = runBlocking { checkNotNull(events.event(anchor)) }
            ui.runOnUiThread {
                vm.retryInterrupted(ref, before)
                vm.retryInterrupted(ref, before)
            }
            ui.waitUntil(8000) { !vm.isSending.value }
            val after = read()
            assertEquals(4, requests.size)
            assertEquals("FAILME", requests.last().history.last().text)
            assertEquals(anchor, after[1].finalAnswer?.id)
            assertEquals("RECOVERED", after[1].finalAnswer?.toMessageEntity()?.text)
            assertEquals(2, after[1].progressMessages.size)
            assertEquals(ActivityState.COMPLETED, after[1].activityEvents.single().activity?.state)
            assertEquals("LATERANSWER", after.last().finalAnswer?.toMessageEntity()?.text)
            assertTrue(after.last().processEvents.isEmpty())
            send("NEXT")
            ui.waitUntil(8000) { !vm.isSending.value }
            val history = requests.last().history.map { it.text }
            assertTrue(history.any { "RECOVERED" in it })
            assertFalse(history.any { "PLANONLY" in it || "RETRYPLAN" in it || "DRAFTONLY" in it || "NEWOBSERVATION" in it })
            assertTrue(followUpBody.contains("RECOVERED") && followUpBody.contains("LATERANSWER"))
            for (reserved in listOf("PLANONLY", "RETRYPLAN", "NEWOBSERVATION", "DRAFTONLY")) {
                assertFalse(followUpBody.contains(reserved))
            }
            val last = read().last()
            assertEquals("FOLLOWUP", last.finalAnswer?.toMessageEntity()?.text)
            val final = runBlocking { checkNotNull(events.event(checkNotNull(last.finalAnswer).id)) }
            runBlocking {
                val payload = AgentMessagePayload("", status = TurnMessageStatus.pending)
                events.append(final.copy(payloadJson = kotlinx.serialization.json.Json.encodeToString(AgentMessagePayload.serializer(), payload)))
            }
            val interrupted = read()
            ui.runOnUiThread { vm.classifyInterruptedTurns(interrupted) }
            ui.waitUntil(8000) { vm.turns.value?.lastOrNull()?.status == TurnMessageStatus.interrupted }
            val opened = AppDatabase.open(app, name)
            try {
                val repoAfter = ConversationRepository(opened)
                runBlocking {
                    val restored = groupIntoTurns(opened.eventRepository().events(chat.id).compactMap())
                    assertEquals(4, restored.size)
                    assertEquals(TurnMessageStatus.interrupted, restored.last().status)
                    assertEquals(2, restored[1].progressMessages.size)
                    assertTrue(repoAfter.searchMessages("RETRYPLAN", chat.id, false).first().isEmpty())
                    assertEquals(1, repoAfter.searchMessages("RECOVERED", chat.id, false).first().size)
                }
            } finally { opened.close() }
        }
    }
}
