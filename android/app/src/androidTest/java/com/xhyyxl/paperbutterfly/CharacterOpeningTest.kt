package com.xhyyxl.paperbutterfly

import androidx.activity.ComponentActivity
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.xhyyxl.paperbutterfly.localization.appText
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.TurnEventEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.data.repository.TurnEventRepository
import com.xhyyxl.paperbutterfly.domain.AgentMessagePayload
import com.xhyyxl.paperbutterfly.domain.TurnEventKind
import com.xhyyxl.paperbutterfly.domain.UserAttachmentPayload
import com.xhyyxl.paperbutterfly.domain.UserMessagePayload
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.chat.ChatScreen
import com.xhyyxl.paperbutterfly.ui.chat.ChatViewModel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CharacterOpeningTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun opensExistingCharacterHistoryWithOneSavedOpening() = checkOpening(withPhoto = false)
    @Test fun photoBackgroundBubbles() = checkOpening(withPhoto = true)

    private fun stripedBackdrop(): ByteArray {
        val bitmap = android.graphics.Bitmap.createBitmap(400, 800, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        val paint = android.graphics.Paint()
        repeat(8) { column ->
            paint.color = if (column % 2 == 0) 0xff141414.toInt() else 0xfff0f0f0.toInt()
            canvas.drawRect(column * 50f, 0f, (column + 1) * 50f, 800f, paint)
        }
        return java.io.ByteArrayOutputStream().use {
            bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            bitmap.recycle()
            it.toByteArray()
        }
    }

    private fun checkOpening(withPhoto: Boolean) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PaperButterflyApplication
        val name = "character-opening-${UUID.randomUUID()}.db"
        val db = AppDatabase.open(app, name)
        val repository = ConversationRepository(db)
        val events = TurnEventRepository(db.turnEventDao())
        val character = CharacterProfileEntity(name = "图书管理员", setting = "守夜", greeting = "欢迎回来。上次借的那本书看完了吗？",
            scene = "", background = if (withPhoto) stripedBackdrop() else null)
        val questionText = "看完了，还有类似的书吗？"
        val replyText = "有。我给你留了两本，放在窗边的书架上。"
        val provider = ProviderProfileEntity(name = "Fixture", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Fixture", modelIdentifier = "offline")
        // Search can open an older conversation whose ID differs from the character's ID.
        val chat = ConversationEntity(title = character.name, modelProfileId = model.id, characterId = character.id)
        val question = TurnEventEntity(
            conversationId = chat.id, seq = 1, kindRawValue = TurnEventKind.userMessage.name,
            payloadJson = Json.encodeToString(UserMessagePayload(text = questionText))
        )
        val file = app.cacheDir.resolve("$name.png")
        val image = if (withPhoto) null else stripedBackdrop()
        val attachment = image?.let {
            file.writeBytes(it)
            TurnEventEntity(
                conversationId = chat.id, seq = 2, kindRawValue = TurnEventKind.userAttachment.name,
                payloadJson = Json.encodeToString(UserAttachmentPayload(UUID.randomUUID().toString(), file.path, "image/png"))
            )
        }
        val reply = TurnEventEntity(
            conversationId = chat.id, seq = if (attachment == null) 2 else 3, kindRawValue = TurnEventKind.agentMessage.name,
            payloadJson = Json.encodeToString(AgentMessagePayload(text = replyText))
        )
        try {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
                repository.insertCharacter(character)
                repository.insertConversation(chat)
                events.append(question)
                if (attachment != null) events.append(attachment)
                events.append(reply)
            }
            val factory = viewModelFactory {
                initializer {
                    ChatViewModel(app, chat.id, repository, events,
                        ModelRepository(db.modelProfileDao()), ProviderRepository(db.providerProfileDao()),
                        ApiKeyStore(null), app.modelProvider,
                        directExecutor = { _, _ -> error("Opening a saved conversation should not call a model") })
                }
            }
            val vm = ui.runOnUiThread {
                ViewModelProvider(ui.activity, factory)["chat_${chat.id}", ChatViewModel::class.java]
            }
            ui.setContent {
                PaperButterflyTheme { ChatScreen(chat.id, onBack = {}, isCharacterRoute = true) }
            }
            ui.waitUntil(5_000) { ui.onAllNodes(hasText(character.greeting)).fetchSemanticsNodes().size == 1 }
            val greeting = ui.onNodeWithText(character.greeting).assertIsDisplayed()
            val user = ui.onNodeWithText(questionText).assertIsDisplayed()
            val assistant = ui.onNodeWithText(replyText).assertIsDisplayed()
            assertTrue(greeting.fetchSemanticsNode().boundsInRoot.top < user.fetchSemanticsNode().boundsInRoot.top)
            assertTrue(user.fetchSemanticsNode().boundsInRoot.top < assistant.fetchSemanticsNode().boundsInRoot.top)
            if (withPhoto) {
                ui.waitForIdle()
                val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                app.cacheDir.resolve("role-bubbles.png").outputStream().use {
                    shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                shot.recycle()
            }
            val original = runBlocking { db.turnEventDao().events(chat.id).first() }
            val updatedGreeting = "欢迎回来，今天想看什么书？"
            ui.onNodeWithContentDescription(appText("编辑角色")).performClick()
            ui.onNodeWithContentDescription(appText("角色开场白")).performTextReplacement(updatedGreeting)
            ui.onNodeWithText(appText("保存")).performClick()
            ui.waitUntil(5_000) {
                vm.uiState.value.character?.greeting == updatedGreeting &&
                    ui.onAllNodes(hasText(character.greeting)).fetchSemanticsNodes().isEmpty()
            }
            ui.onNodeWithText(updatedGreeting).assertIsDisplayed()
            ui.onNodeWithText(replyText).assertIsDisplayed()
            runBlocking {
                val reopened = AppDatabase.open(app, name)
                try {
                    val saved = reopened.turnEventDao().events(chat.id)
                    assertEquals(0L, saved.first().seq)
                    assertEquals(original.id, saved.first().id)
                    assertEquals(original.createdAt, saved.first().createdAt)
                    assertEquals(updatedGreeting, Json.decodeFromString<AgentMessagePayload>(saved.first().payloadJson).text)
                    assertEquals(listOfNotNull(question, attachment, reply), saved.drop(1))
                    val reopenedRepository = ConversationRepository(reopened)
                    assertTrue(reopenedRepository.searchMessages(updatedGreeting, character.id, characters = true).first().isEmpty())
                    assertEquals(reply.id, reopenedRepository.searchMessages(replyText, character.id, characters = true).first().single().id)
                } finally {
                    reopened.close()
                }
            }
            runBlocking {
                // A stale selection must roll back the deletion of the first, still valid event.
                val before = db.turnEventDao().events(chat.id)
                assertTrue(runCatching { repository.rewind(chat.id, listOf(question.id, "missing")) }.isFailure)
                assertEquals(before, db.turnEventDao().events(chat.id))
            }
            if (image != null) {
                file.delete()
                ui.runOnIdle {
                    val current = checkNotNull(vm.turns.value)
                    vm.rewindToTurn(current.first(), current)
                }
                ui.waitUntil(5_000) { vm.errorMessage.value != null }
                assertEquals(appText("无法读取原消息中的图片，已保留聊天记录。"), vm.errorMessage.value)
                runBlocking { assertEquals(4, db.turnEventDao().events(chat.id).size) }
                file.writeBytes(image)
                ui.runOnIdle { vm.dismissError() }
            }
            val rewind = ui.onAllNodesWithContentDescription(appText("回溯到这条消息"))
            rewind[0].performClick()
            ui.onNodeWithText(appText("回溯到这里")).performClick()
            ui.waitUntil(5_000) { vm.turns.value?.size == 1 && vm.draft.value == questionText }
            ui.onNodeWithText(updatedGreeting).assertIsDisplayed()
            ui.onNodeWithText(questionText).assertIsDisplayed()
            ui.onNodeWithText(replyText).assertDoesNotExist()
            assertTrue(rewind.fetchSemanticsNodes().isEmpty())
            if (image != null) {
                assertTrue(image.contentEquals(vm.imageAttachments.value.single().data))
                ui.waitUntil(3_000) { !file.exists() }
            }
            runBlocking {
                vm.viewModelScope.coroutineContext.job.cancelAndJoin()
                val saved = db.turnEventDao().events(chat.id).single()
                assertEquals(original.id, saved.id)
                assertEquals(updatedGreeting, Json.decodeFromString<AgentMessagePayload>(saved.payloadJson).text)
                db.conversationDao().updateCharacter(character.copy(greeting = "Changed profile greeting"))
                repository.prepareCharacterOpening(chat.id)
                val repaired = db.turnEventDao().events(chat.id).single()
                assertEquals(original.id, repaired.id)
                assertEquals("Changed profile greeting", Json.decodeFromString<AgentMessagePayload>(repaired.payloadJson).text)
            }
        } finally {
            ui.runOnUiThread { ui.activity.viewModelStore.clear() }
            db.close()
            file.delete()
            app.deleteDatabase(name)
        }
    }
}
