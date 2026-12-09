package com.xhyyxl.paperbutterfly

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.xhyyxl.paperbutterfly.localization.AppLanguage
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.domain.ChatTurnContext
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.TitleTextNormalizer
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test

class AppLanguageTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @After
    fun restoreLanguage() {
        ui.runOnIdle { AppLocalization.select(AppLanguage.CHINESE) }
    }

    @Test
    fun settingsSwitchLanguageAndPersistItAcrossRecreation() {
        ui.onNodeWithText("设置").performClick()
        ui.onNodeWithText("简体中文").performClick()
        ui.onNodeWithText("English").performClick()
        ui.onNodeWithText("Providers & Models").assertExists()
        ui.onNodeWithText("Chats").assertExists()
        ui.onNodeWithText("Characters").assertExists()
        ui.onNodeWithContentDescription("Add Provider").performClick()
        ui.onNodeWithText("Provider Name").assertExists()
        ui.onNodeWithText("Cancel").performClick()

        ui.onNodeWithText("Chats").performClick()
        ui.onNodeWithText("PaperButterfly").assertExists()
        ui.onNodeWithText("Set Up a Chat Model").performClick()
        ui.onNodeWithText("Provider Name").assertExists()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Set Up a Chat Model").assertExists()
        ui.onNodeWithText("Settings").performClick()

        ui.activityRule.scenario.recreate()
        ui.onNodeWithText("Providers & Models").assertExists()
        ui.onNodeWithText("English").performClick()
        ui.onNodeWithText("简体中文").performClick()
        ui.onNodeWithText("服务商与模型").assertExists()
    }

    @Test
    fun systemPromptsUseTheLanguageOfTheTurn() = runBlocking {
        for (language in AppLanguage.entries) {
            AppLocalization.inTurn(language) {
                val english = language == AppLanguage.ENGLISH
                val card = OpenUIRuntime.promptFor(listOf("Compare prices"), network = false)
                assertTrue(card.contains(if (english) "Generative UI is enabled" else "生成式界面已开启"))
                val messages = ChatTurnContext(cardPrompt = card).applyTo(
                    listOf(MessageEntityStub(role = "user", text = "Keep this exact message.")),
                    webSearchEnabled = false,
                )
                assertTrue(messages.first().text.contains(if (english) "The client supplies" else "由客户端提供"))
                assertTrue(messages.last().text.contains(if (english) "[Device time]" else "【设备时间】"))
                assertTrue(messages.last().text.contains("Keep this exact message."))
                assertTrue(TitleTextNormalizer.SYSTEM_INSTRUCTION.contains(if (english) "English chat title" else "中文对话标题"))
            }
        }
    }
}
