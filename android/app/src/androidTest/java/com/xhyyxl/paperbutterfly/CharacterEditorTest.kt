package com.xhyyxl.paperbutterfly

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.xhyyxl.paperbutterfly.data.database.AppDatabase
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.ConversationRepository
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import com.xhyyxl.paperbutterfly.ui.characters.CharacterEditor
import com.xhyyxl.paperbutterfly.ui.characters.AvatarCropDialog
import com.xhyyxl.paperbutterfly.ui.chat.ChatScreen
import com.xhyyxl.paperbutterfly.ui.chat.ChatViewModel
import com.xhyyxl.paperbutterfly.ui.chat.MessageImageGrid
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CharacterEditorTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun characterReplyMenuRewritesAndEditorDeletesTheChat() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val repository = ConversationRepository(db)
        val messages = MessageRepository(db.messageDao())
        val role = CharacterProfileEntity(name = "馆长", setting = "守夜", greeting = "欢迎。", scene = "")
        val provider = ProviderProfileEntity(name = "测试", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "测试", modelIdentifier = "fixture")
        val open = mutableStateOf(true)
        try {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
                repository.insertCharacter(role)
                repository.openCharacterConversation(role.id, model.id, setOf(model.id))
                val question = MessageEntity(conversationId = role.id, role = "user", text = "晚上好。")
                repository.insertTurn(question, MessageEntity(
                    conversationId = role.id, parentMessageId = question.id, role = "assistant", text = "旧回复。",
                    clientRequestId = UUID.randomUUID().toString(), executionMode = "direct"
                ))
            }
            val factory = viewModelFactory {
                initializer {
                    ChatViewModel(context, role.id, repository, messages,
                        ModelRepository(db.modelProfileDao()), ProviderRepository(db.providerProfileDao()),
                        ApiKeyStore(null), (context.applicationContext as PaperButterflyApplication).titleProvider,
                        directExecutor = { _, _ -> error("editing does not start a model turn") })
                }
            }
            ui.runOnUiThread {
                ViewModelProvider(ui.activity, factory)["chat_${role.id}", ChatViewModel::class.java]
            }
            ui.setContent {
                MaterialTheme {
                    if (open.value) ChatScreen(role.id, onBack = { open.value = false }, isCharacterRoute = true)
                    else Text("已返回角色列表")
                }
            }
            ui.waitUntil(5_000) { ui.onAllNodes(hasText("旧回复。")).fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("旧回复。").performTouchInput { longClick() }
            ui.onNodeWithText("改写").performClick()
            ui.onNodeWithContentDescription("回复正文").performTextReplacement("改写后的回复。")
            ui.onNodeWithText("保存").performClick()
            ui.waitUntil(5_000) { ui.onAllNodes(hasText("改写后的回复。")).fetchSemanticsNodes().isNotEmpty() }

            ui.onNodeWithContentDescription("编辑角色").performClick()
            ui.onNodeWithText("删除角色").performScrollTo().performClick()
            ui.onNodeWithText("删除角色和聊天记录").performClick()
            ui.waitUntil(5_000) { !open.value }
            ui.onNodeWithText("已返回角色列表").assertIsDisplayed()
            runBlocking { assertNull(repository.getConversationById(role.id)) }
        } finally {
            db.close()
        }
    }

    @Test fun singlePhotoGridKeepsThumbnailWidth() {
        var width = 0
        ui.setContent {
            MessageImageGrid(
                listOf(PersistedMessageImageAttachment(fileURL = "fixture.jpg")),
                Modifier.onSizeChanged { width = it.width }
            )
        }
        ui.runOnIdle {
            val density = ui.activity.resources.displayMetrics.density
            assertEquals(88f, width / density, 1f)
        }
    }

    @Test fun avatarCropSheetShowsPreviewAndSavesSquareImage() {
        val source = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
        var cropped: ByteArray? = null
        ui.setContent {
            MaterialTheme {
                AvatarCropDialog(source, onDismiss = {}, onSave = { cropped = it })
            }
        }
        ui.onNodeWithContentDescription("圆形头像裁剪区域").assertIsDisplayed()
        ui.onNodeWithContentDescription("缩放头像").assertIsDisplayed()
        ui.onNodeWithText("使用头像").performClick()
        ui.runOnIdle {
            val bytes = checkNotNull(cropped)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            assertEquals(512, bounds.outWidth)
            assertEquals(512, bounds.outHeight)
        }
    }

    @Test fun longSettingStaysEditableWhenOpeningLineReceivesFocus() {
        var saved: CharacterProfileEntity? = null
        val provider = ProviderProfileEntity(name = "测试", providerType = "openai_compatible", baseUrl = "https://example.invalid")
        val defaultModel = ModelProfileEntity(
            providerId = provider.id, displayName = "默认模型", modelIdentifier = "default", isDefault = true
        )
        val otherModel = ModelProfileEntity(providerId = provider.id, displayName = "备选模型", modelIdentifier = "other")
        ui.setContent {
            MaterialTheme {
                CharacterEditor(
                    models = listOf(defaultModel, otherModel), providers = listOf(provider),
                    onDismiss = {}, onSave = { saved = it }
                )
            }
        }
        val text = (1..24).joinToString("\n") { "第 $it 段。夜幕降临后，图书馆才会开门。" }
        ui.onNodeWithText("角色").assertIsDisplayed()
        ui.onNodeWithText("开场").assertIsDisplayed()
        ui.onNodeWithContentDescription("角色名").performTextReplacement("夜班馆长")
        val setting = ui.onNodeWithContentDescription("角色设定")
        setting.performClick()
        setting.performTextReplacement(text)
        val opening = ui.onNodeWithContentDescription("角色开场白")
        opening.performScrollTo().performClick()
        opening.performTextReplacement("欢迎进来。")
        setting.assertTextContains(text)
        opening.assertTextContains("欢迎进来。")
        val guidelines = ui.onNodeWithContentDescription("AI 行为准则（选填）")
        guidelines.performScrollTo().performTextReplacement("  保持第一人称。  ")
        val outline = ui.onNodeWithContentDescription("故事发展大纲（选填）")
        outline.performScrollTo().performTextReplacement("  先寻找地图。  ")
        ui.onNodeWithText("对话模型").performScrollTo().performClick()
        ui.onNodeWithText("测试 · 备选模型").performClick()
        ui.onNodeWithText("测试 · 备选模型").assertIsDisplayed()
        ui.onNodeWithText("保存").performClick()

        ui.runOnIdle {
            assertEquals(text, saved?.setting)
            assertEquals("欢迎进来。", saved?.greeting)
            assertEquals("保持第一人称。", saved?.behaviorGuidelines)
            assertEquals("先寻找地图。", saved?.storyOutline)
            assertEquals(otherModel.id, saved?.modelProfileId)
        }
    }
}
