package com.xhyyxl.paperbutterfly

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.ui.chat.markdown.ChatImageGallery
import com.xhyyxl.paperbutterfly.ui.navigation.AppNavHost
import com.xhyyxl.paperbutterfly.ui.settings.ApiConfigTransfer
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel
import org.junit.Rule
import org.junit.Test

class AppScreenParityTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun sharedSettingsOpenMediaPagesAndPreviewConfigurationFromClipboard() {
        val application: Application = ui.activity.application
        val updates = UpdateViewModel(application)
        ui.setContent { PaperButterflyTheme { AppNavHost(updates) } }
        ui.onNodeWithText("设置").performClick()
        ui.onNodeWithText("配置生图模型").performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("接口格式").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回设置").performClick()
        ui.onNodeWithText("配置视频模型").performScrollTo().assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        ui.onNodeWithText("火山方舟兼容").assertIsDisplayed()
        ui.onNodeWithContentDescription("返回设置").performClick()

        val clipboard = ui.activity.getSystemService(ClipboardManager::class.java)
        val previous = ui.runOnIdle { clipboard.primaryClip }
        val payload = ApiConfigTransfer.Payload(
            format = ApiConfigTransfer.FORMAT,
            version = ApiConfigTransfer.CHAT_ONLY_VERSION,
            providers = listOf(
                ApiConfigTransfer.ProviderPayload(
                    name = "对齐验收服务商",
                    baseUrl = "https://example.invalid/v1",
                    models = listOf(ApiConfigTransfer.ModelPayload("ui-parity-fixture", "仅用于预览"))
                )
            )
        )
        try {
            ui.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("配置预览", ApiConfigTransfer.serialize(payload))) }
            ui.onNodeWithContentDescription("更多操作").performClick()
            ui.onNodeWithText("从剪贴板导入配置").performClick()
            ui.onNodeWithText("导入 API 配置").assertIsDisplayed()
            ui.onNodeWithText("新增 对齐验收服务商").assertIsDisplayed()
            ui.onNodeWithText("ui-parity-fixture").assertIsDisplayed()
            ui.onNodeWithText("确认导入").assertIsDisplayed()
            ui.onNodeWithText("取消").performClick()
            ui.onNodeWithText("导入 API 配置").assertDoesNotExist()
        } finally {
            ui.runOnIdle {
                if (previous != null) clipboard.setPrimaryClip(previous)
                else if (android.os.Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip()
                else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        }
    }

    @Test fun galleryCanOpenAndCloseTheLargePreviewWithoutASeparateActivity() {
        ui.setContent {
            PaperButterflyTheme { ChatImageGallery(listOf(ChatWebImage(url = "", title = "图库预览样例"))) }
        }
        ui.onNodeWithContentDescription("打开大图预览").performClick()
        ui.onNodeWithText("关闭").assertIsDisplayed().performClick()
        ui.onNodeWithText("关闭").assertDoesNotExist()
        ui.onNodeWithContentDescription("打开大图预览").assertIsDisplayed()
    }
}
