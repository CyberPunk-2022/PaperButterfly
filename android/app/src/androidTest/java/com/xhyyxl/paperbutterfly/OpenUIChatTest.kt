package com.xhyyxl.paperbutterfly

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.AgentLoop
import com.xhyyxl.paperbutterfly.domain.ModelClient
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatRequest
import com.xhyyxl.paperbutterfly.domain.ChatTurnContext
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ChatWebSource
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.OpenAICompatibleProvider
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.openui.OpenUICard
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.chat.ChatScreen
import com.xhyyxl.paperbutterfly.ui.chat.ChatUiState
import com.xhyyxl.paperbutterfly.ui.chat.toMessageEntity
import com.xhyyxl.paperbutterfly.ui.chat.ChatViewModel
import com.xhyyxl.paperbutterfly.ui.chat.DirectTurnExecutor
import com.xhyyxl.paperbutterfly.ui.chat.TurnExecutor
import com.xhyyxl.paperbutterfly.ui.chat.TurnProgress
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownMessageText
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class OpenUIChatTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun inlineGalleryAndExpandedPreviewFollowTheAppLanguage() {
        val previous = AppLocalization.selection.value
        val image = ChatWebImage(url = "https://example.invalid/gallery.png")
        try {
            ui.setContent {
                key(AppLocalization.selection.collectAsState().value) {
                    MarkdownMessageText(markdown = "Fixture", images = listOf(image))
                }
            }
            ui.runOnIdle { AppLocalization.select(AppLanguage.ENGLISH) }
            ui.onNodeWithText("Images").assertIsDisplayed()
            ui.onNodeWithText("图片").assertDoesNotExist()
            ui.onNodeWithContentDescription("View Full Image").performClick()
            ui.onNodeWithText("Close").assertIsDisplayed().performClick()

            ui.runOnIdle { AppLocalization.select(AppLanguage.CHINESE) }
            ui.onNodeWithText("图片").assertIsDisplayed()
            ui.onNodeWithText("Images").assertDoesNotExist()
        } finally {
            ui.runOnIdle { AppLocalization.select(previous) }
        }
    }

    @Test
    fun plainReplyAlignsWithCardReplyInChatHistory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val preferences = OpenUIRuntime.preferences(context)
        val previous = preferences.all["enabled"] as? Boolean
        preferences.edit().putBoolean("enabled", true).commit()
        val conversationId = "reply-layout"
        val provider = ProviderProfileEntity(name = "本地测试", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "固定回复", modelIdentifier = "fixture")
        val conversations = ConversationRepository(database)
        val messages = database.eventRepository()
        val plain = "欢迎回来。今天想聊些什么？"
        val cardLead = "可以从这两件事开始。"
        val card = """root = Card([Text("今日安排"), Text("上午整理笔记，下午准备汇报。")])"""
        try {
            runBlocking {
                database.providerProfileDao().insertProvider(provider)
                database.modelProfileDao().insertModel(model)
                conversations.insertConversation(ConversationEntity(conversationId, "回复排版", model.id))
                val turns = listOf(
                    MessageEntity.ROLE_USER to "中午好",
                    MessageEntity.ROLE_ASSISTANT to plain,
                    MessageEntity.ROLE_USER to "帮我整理今天的安排",
                    MessageEntity.ROLE_ASSISTANT to "$cardLead\n${ChatWidget.OPENUI_FENCE}\n$card\n```",
                )
                turns.forEachIndexed { index, (role, text) ->
                    messages.insertMessage(MessageEntity(conversationId = conversationId, role = role,
                        text = text, createdAt = index.toLong()))
                }
            }
            val factory = viewModelFactory {
                initializer {
                    val application = context.applicationContext as PaperButterflyApplication
                    val keyStore = ApiKeyStore(null)
                    ChatViewModel(context, conversationId, conversations, messages,
                        ModelRepository(database.modelProfileDao()), ProviderRepository(database.providerProfileDao()),
                        keyStore, application.modelProvider,
                        directExecutor = { state, progress ->
                            DirectTurnExecutor(context, conversationId, messages, keyStore, AgentLoop(ModelClient(application.modelProvider::sample)),
                                application.imageUnderstandingPipeline, state, progress)
                        })
                }
            }
            ui.runOnUiThread { ViewModelProvider(ui.activity, factory)["chat_$conversationId", ChatViewModel::class.java] }
            ui.setContent { ChatScreen(conversationId, onBack = {}) }
            ui.waitUntil(5_000) { ui.onAllNodes(hasText("今日安排")).fetchSemanticsNodes().isNotEmpty() }
            fun left(text: String) = ui.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left
            assertEquals(left(cardLead), left(plain), 1f)
            assertTrue(left("中午好") > left(plain))
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { directory ->
                val output = File(directory, "plain-and-card-replies.png")
                output.parentFile?.mkdirs()
                output.outputStream().use { stream ->
                    ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
            }
            ui.onNodeWithText("中午好").performTouchInput { longClick() }
            ui.onNodeWithText("复制").assertIsDisplayed()
            ui.onNodeWithText("回溯到这里").assertIsDisplayed()
            ui.onNodeWithText("选择文字").performClick()
            ui.onNodeWithText("完成").assertIsDisplayed().performClick()
            ui.onNodeWithContentDescription("附件和工具").assertIsDisplayed().performClick()
            ui.onNodeWithText("拍照上传").assertIsDisplayed()
            ui.onNodeWithText("从相册选择图片").assertIsDisplayed()
            ui.onNodeWithText("工具").performClick()
            ui.onNodeWithText("网页读取").assertIsDisplayed()
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            database.close()
            val edit = preferences.edit()
            if (previous == null) edit.remove("enabled") else edit.putBoolean("enabled", previous)
            edit.commit()
        }
    }

    @Test
    fun chartsRevealOneDetailRowAtATimeAndHistoryAppearsImmediately() {
        val coffee = """Chart("bar", [{label:"拿铁",value:120},{label:"美式",value:86},{label:"冷萃",value:72},{label:"手冲",value:40}], "label", ["value"], "number", false, 76)"""
        val gold = """Chart("line", [{label:"6月",value:4228},{label:"7月",value:4073},{label:"8月",value:4411},{label:"9月",value:4319},{label:"10月",value:4105},{label:"11月",value:3821}], "label", ["value"], "number", false, 76)"""
        val program = "root = Col([$coffee,$gold])"
        val details = listOf("120", "86", "72", "40", "4,228", "4,073", "4,411", "4,319", "4,105", "3,821")
        val firstVisible = mutableMapOf<String, Int>()
        val history = mutableStateOf(false)
        var presented = false
        fun detail(value: String) = hasText(value) and hasAnyAncestor(hasTestTag("openui.chart.detail"))
        ui.mainClock.autoAdvance = false
        try {
            ui.setContent {
                key(history.value) {
                    OpenUICard(program, interactive = true, animateEntrance = !history.value,
                        onPresented = { presented = true })
                }
            }
            repeat(150) { frame ->
                ui.mainClock.advanceTimeByFrame()
                details.filterNot(firstVisible::containsKey).forEach { value ->
                    if (ui.onAllNodes(detail(value)).fetchSemanticsNodes().isNotEmpty()) firstVisible[value] = frame
                }
            }
            val frames = details.map { requireNotNull(firstVisible[it]) { "Missing detail row $it" } }
            assertTrue("Each chart value needs its own ordered entrance: $frames", frames.zipWithNext().all { (a, b) -> a < b })
            InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { directory ->
                val output = File(directory, "openui-chart-detail-rows.png")
                output.parentFile?.mkdirs()
                output.outputStream().use { stream ->
                    ui.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, stream)
                }
            }
            ui.runOnIdle { assertTrue(presented); history.value = true }
            ui.mainClock.advanceTimeByFrame()
            details.forEach { value -> assertTrue(ui.onAllNodes(detail(value)).fetchSemanticsNodes().isNotEmpty()) }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test
    fun cardRepairKeepsTheTailBehindTheCardAndWritesTheReplacementToRoom() = runBlocking {
        val broken = """root = Col([Text("票价 ¥120", colour:"muted")])"""
        val corrected = """root = Col([Text("票价 ¥120", color:"muted")])"""
        val raw = "🦋 前文\n```openui-lang\n$broken\n```\n尾段"
        val requests = AtomicInteger()
        val repairStarted = CompletableDeferred<Unit>()
        val releaseRepair = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            val body = JSONObject((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
            val output = when (requests.incrementAndGet()) {
                1 -> raw
                2 -> {
                    assertEquals("deepseek-flash", body.getString("model"))
                    assertTrue(!body.has("max_tokens"))
                    assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
                    assertTrue(body.isNull("tools"))
                    val messages = body.getJSONArray("messages")
                    assertEquals(2, messages.length())
                    assertTrue(messages.getJSONObject(0).getString("content").contains("Text(text:"))
                    val data = JSONObject(messages.getJSONObject(1).getString("content"))
                    assertEquals(broken + "\n", data.getString("program"))
                    assertEquals("invalid-arguments", data.getJSONArray("issues").getJSONObject(0).getString("code"))
                    repairStarted.complete(Unit)
                    releaseRepair.await()
                    corrected
                }
                else -> error("Unexpected extra repair request")
            }
            val chunk = JSONObject().put("choices", JSONArray().put(JSONObject()
                .put("delta", JSONObject().put("content", output)).put("finish_reason", "stop")))
            respond("data: $chunk\n\ndata: [DONE]\n\n", headers = headersOf("Content-Type", "text/event-stream"))
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = OpenUIRuntime.preferences(context)
        val previous = preferences.all["enabled"] as? Boolean
        preferences.edit().putBoolean("enabled", true).commit()
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val client = HttpClient(engine)
        try {
            val repository = database.eventRepository()
            val keys = ApiKeyStore(null)
            val provider = ProviderProfileEntity(name = "测试", providerType = "openai_compatible", baseUrl = "https://api.deepseek.com/v1")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "固定回复", modelIdentifier = "deepseek-flash")
            val conversation = ConversationEntity("card-repair", "测试", model.id)
            val user = MessageEntity(conversationId = conversation.id, role = MessageEntity.ROLE_USER, text = "用卡片显示票价")
            val assistant = MessageEntity(conversationId = conversation.id, role = MessageEntity.ROLE_ASSISTANT, text = "",
                status = MessageEntity.STATUS_STREAMING, executionMode = DirectTurnExecutor.MODE, clientRequestId = "repair-test")
            repository.insertMessage(user)
            repository.insertMessage(assistant)
            val progress = TurnProgress()
            val executor = DirectTurnExecutor(context, conversation.id, repository, keys,
                AgentLoop(ModelClient(OpenAICompatibleProvider(client)::sample)), ImageUnderstandingPipeline(client, repository, keys),
                ChatUiState(conversation = conversation, model = model, provider = provider), progress)
            val turn = async { executor.execute(checkNotNull(repository.event(user.id)), checkNotNull(repository.event(assistant.id))) }
            try {
                withTimeout(4_000) { repairStarted.await() }
                val live = requireNotNull(repository.savedMessage(assistant.id))
                assertEquals(MessageEntity.STATUS_STREAMING, live.status)
                assertEquals("正在回答…", progress.status.value)
                assertEquals(listOf(MarkdownBlock.Paragraph("🦋 前文")), MarkdownBlockParser.parse(live.text, true, true))
            } finally {
                releaseRepair.complete(Unit)
            }
            turn.await()
            val saved = requireNotNull(repository.savedMessage(assistant.id))
            val blocks = MarkdownBlockParser.parse(saved.text, true)
            assertEquals(MessageEntity.STATUS_COMPLETED, saved.status)
            assertEquals(corrected, (blocks[1] as MarkdownBlock.OpenUI).program)
            assertEquals(MarkdownBlock.Paragraph("尾段"), blocks[2])
            assertEquals(2, requests.get())
        } finally {
            client.close()
            database.close()
            val edit = preferences.edit()
            if (previous == null) edit.remove("enabled") else edit.putBoolean("enabled", previous)
            edit.commit()
        }
    }

    @Test
    fun cardRepairRetriesARejectedReasoningParameterWithoutChangingTheFirstRequest() = runBlocking {
        val broken = """root = Col([Text("票价 ¥120", colour:"muted")])"""
        val corrected = """root = Col([Text("票价 ¥120", color:"muted")])"""
        val raw = "前文\n```openui-lang\n$broken\n```\n尾段"
        val requests = AtomicInteger()
        val engine = MockEngine { request ->
            val body = JSONObject((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
            val output = when (requests.incrementAndGet()) {
                1 -> {
                    assertTrue(!body.has("reasoning_effort"))
                    raw
                }
                2 -> {
                    assertEquals("none", body.getString("reasoning_effort"))
                    return@MockEngine respond("""{"error":{"message":"Unknown parameter: reasoning_effort"}}""", HttpStatusCode.BadRequest)
                }
                3 -> {
                    assertTrue(!body.has("reasoning_effort"))
                    corrected
                }
                else -> error("Unexpected extra repair request")
            }
            val chunk = JSONObject().put("choices", JSONArray().put(JSONObject()
                .put("delta", JSONObject().put("content", output)).put("finish_reason", "stop")))
            respond("data: $chunk\n\ndata: [DONE]\n\n", headers = headersOf("Content-Type", "text/event-stream"))
        }
        HttpClient(engine).use { client ->
            val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://api.openai.com/v1")
            val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "gpt-5.5")
            val result = AgentLoop(ModelClient(OpenAICompatibleProvider(client)::sample)).respond(ChatRequest(
                provider, model, null, listOf(MessageEntityStub(role = "user", text = "用卡片显示票价")),
                turnContext = ChatTurnContext(cardPrompt = OpenUIRuntime.prompt),
            ))
            assertTrue(result.contains(corrected))
            assertEquals(3, requests.get())
        }
    }

    @Test
    fun narrowCardsWrapWarningsAndAlignTableRows() {
        val note = "以下数据来自网络流传的辽宁高中榜单及自媒体统计，多个来源的统计口径存在差异。"
        val header = "数据（2025 年民间统计口径）"
        val cell = "约 47 人（不同来源的统计口径存在差异）"
        val program = """root = Card([Title("升学出口"), Text("$note", "xs", "warning", "normal", false, false, false, 1), Table(["指标", "$header"], [["清北录取", "$cell"], ["C9 高校录取", "112 人"]])])"""
        val wide = """root = Card([Table(["甲", "乙", "丙", "丁"], [["一", "二", "三", "第四列结果"]])])"""
        ui.setContent {
            Column(Modifier.width(260.dp)) {
                com.xhyyxl.paperbutterfly.openui.OpenUICard(program, interactive = false)
                com.xhyyxl.paperbutterfly.openui.OpenUICard(wide, interactive = false)
            }
        }

        for (text in listOf(note, header, cell)) {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(text).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertTrue("Expected $text to wrap and fit", layout.lineCount > 1 && !layout.hasVisualOverflow)
        }
        val first = ui.onNodeWithText("C9 高校录取").fetchSemanticsNode().boundsInRoot
        val second = ui.onNodeWithText("112 人").fetchSemanticsNode().boundsInRoot
        assertEquals(first.top, second.top, 1f)
        val range = SemanticsProperties.HorizontalScrollAxisRange
        ui.onNode(SemanticsMatcher("wide table can scroll horizontally") {
            range in it.config && it.config[range].maxValue() > 0f
        }).performSemanticsAction(SemanticsActions.ScrollBy) { it(1000f, 0f) }
        ui.onNodeWithText("第四列结果").assertIsDisplayed()
    }

    @Test
    fun decoratedCardGrowsThroughIntermediateHeights() {
        val entries = (1..6).joinToString(",") { index ->
            """Text("第${index}项 ${"内容按顺序呈现。".repeat(4)}","lg")"""
        }
        val heights = mutableListOf<Int>()
        ui.mainClock.autoAdvance = false
        try {
            ui.setContent {
                Box(Modifier.onSizeChanged { heights += it.height }) {
                    com.xhyyxl.paperbutterfly.openui.OpenUICard(
                        "root = Card([$entries])", interactive = false, animateEntrance = true,
                    )
                }
            }
            ui.mainClock.advanceTimeBy(1450)
            ui.onNodeWithText("第6项", substring = true).assertIsDisplayed()
            ui.runOnIdle {
                val expanded = heights.filter { it > 0 }
                assertTrue("Card should start shorter and grow: $expanded", expanded.first() < expanded.last() / 2)
                assertTrue("Growth should have intermediate frames: $expanded", expanded.distinct().size > 6)
                assertTrue("Height should increase: $expanded", expanded.zipWithNext().all { (a, b) -> a <= b })
            }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test
    fun revealingTheCompletedReplyShowsTheRestOfItsCardImmediately() {
        val staged = mutableStateOf(true)
        val program = """root = Card([Title("开头"), Badge("第二项"), Badge("最后一项")])"""
        ui.mainClock.autoAdvance = false
        try {
            ui.setContent {
                com.xhyyxl.paperbutterfly.openui.OpenUICard(
                    program, interactive = false, animateEntrance = staged.value,
                )
            }
            ui.mainClock.advanceTimeBy(125)
            val finalBadge = ui.onNodeWithText("最后一项")
            finalBadge.assertDoesNotExist()
            ui.runOnIdle { staged.value = false }
            ui.mainClock.advanceTimeByFrame()
            finalBadge.assertIsDisplayed()
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test
    fun aCardFormatsBoldTextInBothKindsOfListEntry() {
        val program = """
            root = List(["**12/10 美联储决议**：关注点阵图。", ListItem("下一步", "**11 月 CPI** 发布后对照。")], "number")
        """.trimIndent()
        ui.setContent { com.xhyyxl.paperbutterfly.openui.OpenUICard(program, interactive = true) }

        for ((text, emphasis) in listOf(
            "12/10 美联储决议：关注点阵图。" to "12/10 美联储决议",
            "11 月 CPI 发布后对照。" to "11 月 CPI",
        )) {
            val displayed = ui.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
                .fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].first()
            assertTrue(displayed.spanStyles.any {
                it.item.fontWeight == androidx.compose.ui.text.font.FontWeight.Bold &&
                    displayed.text.substring(it.start, it.end) == emphasis
            })
        }
    }

    @Test
    fun trailingTextWaitsForTheOpenUICardToFinish() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = OpenUIRuntime.preferences(context)
        val previous = preferences.all["enabled"] as? Boolean
        preferences.edit().putBoolean("enabled", true).commit()
        try {
            val program = """root = Col([Title("标题"), Text("摘要"), Badge("指标"), Text("解读")])"""
            val markdown = "前文\n\n" + ChatWidget.OPENUI_FENCE + "\n" + program + "\n" + "```\n\n最后返回的正文"
            val blocks = MarkdownBlockParser.parse(markdown, true, true)
            val index = blocks.indexOfFirst { it is MarkdownBlock.OpenUI }
            assertTrue(index > 0)
            val pending = androidx.compose.runtime.mutableStateOf<Pair<Int, String>?>(index to program)
            ui.mainClock.autoAdvance = false
            ui.setContent {
                MarkdownMessageText(
                    markdown = markdown, widgetsEnabled = true, isStreaming = true,
                    preparedBlocks = blocks, pendingCard = pending.value,
                    onCardPresented = { pending.value = null },
                )
            }
            ui.onNodeWithText("前文").assertIsDisplayed()
            ui.onNodeWithText("最后返回的正文").assertDoesNotExist()
            ui.mainClock.advanceTimeBy(260)
            ui.onNodeWithText("最后返回的正文").assertDoesNotExist()
            ui.mainClock.advanceTimeBy(1000)
            ui.onNodeWithText("最后返回的正文").assertIsDisplayed()
        } finally {
            ui.mainClock.autoAdvance = true
            val edit = preferences.edit()
            if (previous == null) edit.remove("enabled") else edit.putBoolean("enabled", previous)
            edit.commit()
        }
    }

    @Test
    fun theChatViewportFollowsCardsProseAndThenSourcesInOrder() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val preferences = OpenUIRuntime.preferences(context)
        val previous = preferences.all["enabled"] as? Boolean
        preferences.edit().putBoolean("enabled", true).commit()
        val conversationId = "card-playback"
        val sections = 1..14
        val first = sections.joinToString(",", prefix = "root = Col([", postfix = "], 5)") { step ->
            val paragraph = "第${step}项 " + "跟随逐批显示的卡片。".repeat(11)
            """Card([Text("$paragraph","lg")])"""
        }
        val middle = "铅笔继续写完卡间正文，随后显示下一张卡片。"
        val tail = "风筝写完了这段正文，然后显示回复引用的来源。"
        val fixture = "前文\n\n${ChatWidget.OPENUI_FENCE}\n$first\n```\n\n$middle\n\n" +
            "${ChatWidget.OPENUI_FENCE}\nroot = Text(\"第二张卡片\")\n```\n\n$tail"
        val sources = listOf(2, 1, 3, 4).map { index ->
            ChatWebSource("https://example.invalid/$index", "网页编号 $index", cited = index != 4)
        }
        val details = ChatResponseDetails(usedWebSearch = true, sources = sources)
        val stopPrompt = "测试停止回复"
        val release = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Nothing>()
        val provider = ProviderProfileEntity(name = "本地测试", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "固定回复", modelIdentifier = "fixture")
        val conversations = ConversationRepository(database)
        val messages = database.eventRepository()
        try {
            runBlocking {
                database.providerProfileDao().insertProvider(provider)
                database.modelProfileDao().insertModel(model)
                conversations.insertConversation(ConversationEntity(conversationId, "测试对话", model.id))
            }
            val executor = object : TurnExecutor {
                override val mode = "direct"
                override suspend fun execute(userMessage: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity,
                                             assistantMessage: com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity) {
                    if (messages.savedMessage(userMessage.id)?.text == stopPrompt) stopped.await()
                    release.await()
                    messages.updateFixture(checkNotNull(messages.savedMessage(assistantMessage.id)).copy(
                        text = fixture,
                        status = MessageEntity.STATUS_COMPLETED,
                        responseDetailsJson = Json.encodeToString(ChatResponseDetails.serializer(), details),
                    ))
                }
                override fun cancel() {
                    release.cancel()
                    stopped.cancel()
                }
            }
            val factory = viewModelFactory {
                initializer {
                    ChatViewModel(context, conversationId, conversations, messages,
                        ModelRepository(database.modelProfileDao()), ProviderRepository(database.providerProfileDao()),
                        ApiKeyStore(null), (context.applicationContext as PaperButterflyApplication).modelProvider,
                        directExecutor = { _, _ -> error("unexpected direct executor") },
                        selectExecutor = { _, _ -> executor })
                }
            }
            val viewModel = ui.runOnUiThread {
                ViewModelProvider(ui.activity, factory)["chat_$conversationId", ChatViewModel::class.java]
            }
            ui.setContent { ChatScreen(conversationId, onBack = {}) }
            ui.waitUntil(5_000) { viewModel.uiState.value.model?.id == model.id }
            val draft = ui.onNode(hasSetTextAction())
            draft.performClick().assertIsFocused().performTextReplacement("走正式聊天入口")
            ui.onNodeWithContentDescription("发送").performClick()
            ui.mainClock.autoAdvance = false
            release.complete(Unit)
            ui.waitUntil(5_000) { viewModel.turns.value?.lastOrNull()?.finalAnswer?.toMessageEntity()?.text == fixture && !viewModel.isSending.value }
            val scroll = ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            val sendButton = ui.onNodeWithContentDescription("发送")
            val finishPreview = ui.onNodeWithContentDescription("显示完整回复")
            val middlePrefixes = linkedSetOf<String>()
            val tailPrefixes = linkedSetOf<String>()
            val sourceStages = linkedSetOf<List<String>>()
            val previewOrder = listOf("网页编号 2", "网页编号 1", "网页编号 3")
            val cardPositions = linkedSetOf<Float>()
            val sectionFrames = mutableMapOf<Int, Int>()
            repeat(330) { frame ->
                ui.mainClock.advanceTimeByFrame()
                if (sectionFrames.size < sections.count()) {
                    val visibleSections = ui.onAllNodes(hasText("项 跟随", substring = true)).fetchSemanticsNodes()
                    visibleSections.flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }
                        .mapNotNull { it.text.substringAfter("第").substringBefore("项").toIntOrNull() }
                        .forEach { sectionFrames.putIfAbsent(it, frame) }
                }
                for ((sample, seen) in listOf(middle to middlePrefixes, tail to tailPrefixes)) {
                    val nodes = ui.onAllNodes(hasText(sample.take(1), substring = true)).fetchSemanticsNodes()
                    nodes.flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }
                        .map { it.text }.filter { sample.startsWith(it) }.forEach { seen += it }
                }
                if (middlePrefixes.isNotEmpty() && middle !in middlePrefixes) {
                    ui.onNodeWithText("第二张卡片").assertDoesNotExist()
                }
                if (sectionFrames.isNotEmpty() && middlePrefixes.isEmpty()) {
                    cardPositions += scroll.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                }
                val shownSources = ui.onAllNodes(hasText("网页编号", substring = true)).fetchSemanticsNodes()
                    .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }
                    .map { it.text }.filter { it.startsWith("网页编号") }
                if (previewOrder !in sourceStages) {
                    sendButton.assertDoesNotExist()
                    finishPreview.assertExists()
                }
                if (shownSources.isNotEmpty()) {
                    assertTrue(tail in tailPrefixes)
                    sourceStages += shownSources
                }
            }
            val orderedFrames = sections.map { sectionFrames.getValue(it) }
            assertTrue("Each section needs its own entrance: $orderedFrames", orderedFrames.zipWithNext().all { (a, b) -> a < b })
            for ((text, prefixes) in listOf(middle to middlePrefixes, tail to tailPrefixes)) {
                assertEquals(text, prefixes.last())
                assertTrue(prefixes.size in 2..5)
                assertTrue(prefixes.first().length > 1)
                assertTrue(prefixes.zipWithNext().all { (first, next) -> next.startsWith(first) })
            }
            assertTrue("Card stages should move the viewport: $cardPositions", cardPositions.size >= 3)
            assertEquals(previewOrder.indices.map { previewOrder.take(it + 1) }, sourceStages.toList())
            sendButton.assertExists()
            finishPreview.assertDoesNotExist()
            val source = ui.onNodeWithText("网页编号 3").assertIsDisplayed().fetchSemanticsNode()
            val viewport = scroll.fetchSemanticsNode().boundsInRoot
            val composer = ui.onNodeWithContentDescription("附件和工具").fetchSemanticsNode().boundsInRoot
            assertTrue(source.boundsInRoot.bottom <= viewport.bottom)
            assertTrue(viewport.bottom < composer.top)
            ui.onNodeWithText("网页编号 4").assertDoesNotExist()
            ui.mainClock.autoAdvance = true
            draft.assertIsNotFocused()
            ui.onNodeWithText("搜索详情").performClick()
            ui.onNodeWithText("4. 网页编号 4").assertExists()
            draft.performClick().assertIsFocused().performTextReplacement(stopPrompt)
            sendButton.performClick()
            ui.onNodeWithContentDescription("停止生成").performClick()
            ui.waitUntil(5_000) {
                viewModel.turns.value?.lastOrNull()?.finalAnswer?.toMessageEntity()?.status == MessageEntity.STATUS_CANCELLED && !viewModel.isSending.value
            }
            sendButton.assertExists()
            draft.assertIsNotFocused()
            draft.performClick().assertIsFocused()
        } finally {
            ui.mainClock.autoAdvance = true
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            database.close()
            val edit = preferences.edit()
            if (previous == null) edit.remove("enabled") else edit.putBoolean("enabled", previous)
            edit.commit()
        }
    }

    @Test
    fun titlesAndDataAppearInCompleteGroups() {
        val prose = "情况说明先读结论，稍后展示详细数据。"
        val program = """root = Col([Card([Badge("前置组件")]), Title("升学表现"), Text("$prose"), Table(["口径", "结果"], [["首行", "710分"], ["次行", "测试"]]), List([ListItem("条目标题","条目详情")]), Chart("bar", [{name:"拿铁", cups:120},{name:"美式",cups:86}], "name", ["cups"], presentation: "ranking"), Badge("后续组件")])"""
        val groups = listOf(listOf("升学表现"), listOf(prose), listOf("口径", "结果"),
            listOf("首行", "710分"), listOf("次行", "测试"), listOf("条目标题"), listOf("条目详情"),
            listOf("拿铁", "120"), listOf("美式", "86"))
        val expected = groups.flatten()
        val prefixes = expected.associateWith { linkedSetOf<String>() }
        val firstFrame = mutableMapOf<String, Int>()
        var presented = false
        ui.mainClock.autoAdvance = false
        try {
            ui.setContent {
                com.xhyyxl.paperbutterfly.openui.OpenUICard(
                    program, interactive = false, animateEntrance = true,
                    onPresented = { presented = true },
                )
            }
            repeat(140) { frame ->
                ui.mainClock.advanceTimeByFrame()
                for (label in expected) {
                    val texts = ui.onAllNodes(hasText(label.take(1), substring = true)).fetchSemanticsNodes()
                        .flatMap { it.config.getOrElse(SemanticsProperties.Text) { emptyList() } }
                        .map { it.text }
                        .filter { label.startsWith(it) }
                    if (texts.isNotEmpty()) {
                        prefixes.getValue(label).addAll(texts)
                        if (label in texts) firstFrame.putIfAbsent(label, frame)
                    }
                }
            }
            for (label in expected) {
                if (label == prose) {
                    val seen = prefixes.getValue(label)
                    assertEquals(prose, seen.last())
                    assertTrue(seen.size > 1 && seen.first().length > 1)
                } else assertEquals(listOf(label), prefixes.getValue(label).toList())
            }
            val frames = groups.map { group -> group.map(firstFrame::getValue).distinct().single() }
            assertTrue(frames.zipWithNext().all { (first, next) -> first < next })
            ui.onNodeWithText("后续组件").assertIsDisplayed()
            ui.runOnIdle { assertTrue(presented) }
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    @Test
    fun closedMessageRecomputesLocallyAndResets() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preferences = OpenUIRuntime.preferences(context)
        val previous = preferences.all["enabled"] as? Boolean
        preferences.edit().putBoolean("enabled", true).commit()
        try {
            val program =
                "root = Col([Slider(\$n, 1, 10, 1), Text(\"数量 \" + \$n), Button(\"重置\", @Reset(\$n))])\n\$n = 3"
            ui.setContent {
                MarkdownMessageText("```openui-lang\n$program\n```", widgetsEnabled = true)
            }
            ui.onNodeWithText("数量 3").assertIsDisplayed()
            ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                .performSemanticsAction(SemanticsActions.SetProgress) { it(.8f) }
            ui.onNodeWithText("数量 8").assertIsDisplayed()
            ui.onNodeWithText("重置").performClick()
            ui.onNodeWithText("数量 3").assertIsDisplayed()
        } finally {
            val editor = preferences.edit()
            if (previous == null) editor.remove("enabled")
            else editor.putBoolean("enabled", previous)
            editor.commit()
        }
    }

    @Test
    fun eachCatalogEntryMatchesTheBundledChatRuntime() {
        val cases =
            InstrumentationRegistry.getInstrumentation()
                .context
                .assets
                .open("native-chat-cases.json")
                .bufferedReader()
                .use { JSONArray(it.readText()) }
        val signatures = listOf("普通聊天","国际象棋","皇室战争","中国象棋").flatMap { OpenUIRuntime.promptFor(listOf(it)).lines() }
        for (i in 0 until cases.length()) {
            val row = cases.getJSONObject(i)
            val name = row.getString("name")
            val advertised = signatures.any { it.startsWith("$name(") }
            val block =
                MarkdownBlockParser.parse(
                        "```openui-lang\n" + row.getString("program") + "\n```",
                        true,
                    )
                    .single()
            assertEquals(name, advertised, block is MarkdownBlock.OpenUI)
            if (!advertised) assertEquals(name, MarkdownBlock.UnavailableWidget, block)
            if (advertised) {
                val program = row.getString("program")
                val lines = program.lines().toMutableList()
                check(lines[0].endsWith(")"))
                lines[0] = lines[0].dropLast(1) + ",)"
                val repaired = checkNotNull(OpenUIRuntime.result(lines.joinToString("\n")))
                assertEquals(
                    name,
                    OpenUIRuntime.result(program)?.getJSONObject("tree").toString(),
                    repaired.getJSONObject("tree").toString(),
                )
                assertTrue(
                    name,
                    repaired.getJSONArray("repairs").toString().contains("trailing-comma"),
                )
            }
        }
    }

    @Test
    fun onlyACompleteProgramCanAcquireTheMissingFence() {
        val input =
            InstrumentationRegistry.getInstrumentation()
                .context
                .assets
                .open("syntax-recovery.json")
                .bufferedReader()
                .use { JSONArray(it.readText()) }
        for (i in 0 until input.length()) {
            val sample = input.getJSONObject(i)
            val source = "说明\n```openui-lang\n" + sample.getString("body")
            val name = sample.getString("name")
            assertTrue(
                name,
                MarkdownBlockParser.parse(source, true, true).none { it is MarkdownBlock.OpenUI },
            )
            assertTrue(
                name,
                MarkdownBlockParser.parse(source, true, false).none { it is MarkdownBlock.OpenUI },
            )
            val final = OpenUIRuntime.closeCompletedFence(source)
            if (sample.isNull("summary")) assertEquals(name, source, final)
            else {
                assertEquals(name, source + "\n```", final)
                assertTrue(
                    name,
                    MarkdownBlockParser.parse(final, true, false).last() is MarkdownBlock.OpenUI,
                )
                assertTrue(
                    name,
                    ChatWidget.replacingFences(final, openUISummary = OpenUIRuntime::summary)
                        .endsWith(sample.getString("summary")),
                )
            }
        }
    }

    private fun variants(): List<JSONObject> {
        val source =
            InstrumentationRegistry.getInstrumentation()
                .context
                .assets
                .open("native-chat-variants.json")
                .bufferedReader()
                .use { JSONArray(it.readText()) }
        return (0 until source.length()).map(source::getJSONObject)
    }

    @Test
    fun advertisedVariantsReachTheChatParser() {
        variants().forEach { sample ->
            val block =
                MarkdownBlockParser.parse(
                        "```openui-lang\n" + sample.getString("program") + "\n```",
                        true,
                    )
                    .single()
            assertTrue(sample.getString("name"), block is MarkdownBlock.OpenUI)
        }
    }

    @Test
    fun formValidatesBeforeDispatchAndPreservesTheNumericType() {
        val program =
            variants().first { it.getString("name") == "NumericForm" }.getString("program")
        val sent = mutableListOf<String>()
        ui.setContent {
            com.xhyyxl.paperbutterfly.openui.OpenUICard(
                program,
                interactive = true,
                onSend = { sent.add(it) },
            )
        }
        ui.onNode(hasSetTextAction()).performTextReplacement("")
        ui.onNodeWithText("提交人数").performClick()
        ui.onNodeWithText("人数：此项为必填").assertExists()
        ui.runOnIdle { assertTrue(sent.isEmpty()) }
        ui.onNode(hasSetTextAction()).performTextReplacement("5")
        ui.onNodeWithText("提交人数").performClick()
        ui.runOnIdle { assertEquals(listOf("提交人数\n{\"count\":5}"), sent) }
        ui.onNodeWithText("恢复").performClick()
        ui.onNodeWithText("人数：2").assertExists()
    }

    @Test
    fun localSetAndClipboardActionsRunOnlyOnTap() {
        val program = variants().first { it.getString("name") == "Actions" }.getString("program")
        val manager = ui.activity.getSystemService(android.content.ClipboardManager::class.java)
        ui.setContent { com.xhyyxl.paperbutterfly.openui.OpenUICard(program, interactive = true) }
        ui.onNodeWithText("份数 1").assertExists()
        ui.onNodeWithText("加一").performClick()
        ui.onNodeWithText("份数 2").assertExists()
        ui.onNodeWithText("复制行程").performClick()
        ui.runOnIdle { assertEquals("北京行程", manager.primaryClip?.getItemAt(0)?.text?.toString()) }
    }

    @Test
    fun bothRetiredFormatsHaveReadableHistory() {
        val fixture =
            InstrumentationRegistry.getInstrumentation()
                .context
                .assets
                .open("budget-history-v1.json")
                .bufferedReader()
                .use { JSONObject(it.readText()) }
        val blocks = fixture.getJSONObject("generativeReply").getJSONArray("blocks")
        val card =
            (0 until blocks.length()).map(blocks::getJSONObject).first {
                it.getString("kind") == "openui"
            }
        val program = card.getJSONObject("payload").getJSONObject("surface").getString("program")
        val widget =
            """{"version":1,"type":"comparison_chart","title":"费用对比","unit":"元","series":["甲","乙"],"groups":[{"label":"100 件","values":[44,23]}]}"""
        val budget = "```openui-lang\n$program\n```"
        val oldWidget = "```widget\n$widget\n```"
        assertEquals(
            card.getString("fallbackText"),
            ChatWidget.replacingFences(budget, openUISummary = OpenUIRuntime::summary),
        )
        val history = ChatWidget.replacingFences(oldWidget)
        assertTrue(history.contains("甲 44 元") && history.contains("乙 23 元"))
    }
}
