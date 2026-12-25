package com.xhyyxl.paperbutterfly

import androidx.activity.ComponentActivity
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextReplacement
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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CharacterDraftTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun reviewAndEdit() = checkDraft(true)
    @Test fun cancelAndCreateDirectly() = checkDraft(false)

    private fun checkDraft(review: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as PaperButterflyApplication
        val name = "draft-${UUID.randomUUID()}.db"
        val db = AppDatabase.open(app, name)
        val repo = ConversationRepository(db)
        val events = db.eventRepository()
        val provider = ProviderProfileEntity(name = "Test", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Test", modelIdentifier = "offline")
        val chat = ConversationEntity(title = "深夜书店", modelProfileId = model.id)
        fun capture(state: String) {
            ui.waitForIdle()
            // Accessibility nodes can update a frame before the system screenshot.
            instrumentation.uiAutomation.waitForIdle(350, 5000)
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            app.cacheDir.resolve("android-$state.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
        try {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
                repo.insertConversation(chat)
            }
            val question = "帮我新建一个角色，叫林晚，是深夜书店的店主。"
            val draft = CharacterDraft("林晚", "你在旧城区经营一家只在夜里开门的书店。你说话温和，习惯用一本书回应陌生人的心事。",
                "雨还没停。进来坐会儿吧，窗边那盏灯是给你留的。", "深秋的雨夜，旧城区的书店。",
                "不替读者决定行动。", "一起寻找旧书里的手写信。")
            if (!review) runBlocking {
                events.append(chat.id, TurnEventKind.userMessage, Json.encodeToString(UserMessagePayload(question)))
                events.append(chat.id, TurnEventKind.agentMessage, Json.encodeToString(
                    AgentMessagePayload(draft.summary, characterDraft = draft)))
            }
            val keys = ApiKeyStore(null)
            val responder = AgentLoop(ModelClient { step ->
                check(review && step.tools.any { it.function?.name == CharacterDraft.TOOL })
                ModelReply("", calls = listOf(AgentToolCall("draft", CharacterDraft.TOOL, Json.encodeToString(draft))))
            })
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
            ui.setContent {
                PaperButterflyTheme {
                    Box(Modifier.navigationBarsPadding()) { ChatScreen(chat.id, onBack = {}) }
                }
            }
            ui.waitUntil(8000) { vm.uiState.value.model != null && vm.turns.value != null }
            if (review) ui.runOnUiThread { vm.updateDraft(question); vm.send() }
            ui.waitUntil(8000) { ui.onAllNodesWithText(appText("预览编辑")).fetchSemanticsNodes().isNotEmpty() }
            fun history() = runBlocking {
                groupIntoTurns(events.events(chat.id).compactMap()).last().historyMessages().last().text
            }
            assertTrue(history().contains(draft.setting))
            val preview = ui.onNodeWithText(appText("预览编辑"))
            preview.assertIsDisplayed()
            if (review) capture("draft")
            preview.performClick()
            ui.onNodeWithText(appText("上传头像")).assertIsDisplayed()
            ui.onNodeWithText(appText("上传聊天背景")).assertIsDisplayed()
            if (review) capture("edit")
            ui.onNodeWithContentDescription(appText("角色设定")).performTextReplacement("edited setting")
            assertTrue(runBlocking { db.conversationDao().getCharactersFlow().first().isEmpty() })
            if (review) {
                ui.onNodeWithText(appText("创建角色")).performClick()
            } else {
                ui.onNodeWithText(appText("取消")).performClick()
                ui.onNodeWithText(appText("直接创建")).performClick()
            }
            ui.waitUntil(6000) {
                ui.onAllNodesWithText(appText("已创建，可在「角色」中查看")).fetchSemanticsNodes().isNotEmpty()
            }
            preview.assertDoesNotExist()
            assertFalse(history().contains(draft.setting))
            assertFalse(history().contains("edited setting"))
            runBlocking {
                val saved = db.conversationDao().getCharactersFlow().first().single()
                assertEquals("林晚", saved.name)
                assertEquals(review, saved.setting == "edited setting")
                assertEquals("不替读者决定行动。", saved.behaviorGuidelines)
                assertEquals("一起寻找旧书里的手写信。", saved.storyOutline)
                assertNull(saved.avatar)
                assertNull(saved.background)
                assertEquals(model.id, saved.modelProfileId)
                val answer = events.eventsByKind(chat.id, TurnEventKind.agentMessage).last()
                assertEquals(saved.id, Json.decodeFromString<AgentMessagePayload>(answer.payloadJson).createdCharacterId)
                val second = saved.copy(id = UUID.randomUUID().toString())
                assertTrue(runCatching { repo.confirmCharacterDraft(chat.id, answer.id, second) }.isFailure)
                assertNull(db.conversationDao().getCharacter(second.id))
            }
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            db.close()
            app.deleteDatabase(name)
        }
    }
}
