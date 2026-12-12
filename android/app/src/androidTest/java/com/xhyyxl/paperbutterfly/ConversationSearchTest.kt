package com.xhyyxl.paperbutterfly

import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavController
import androidx.navigation.compose.rememberNavController
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.onRoot
import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import com.xhyyxl.paperbutterfly.data.entity.CharacterProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ConversationEntity
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.ui.chat.LocalBeforeSearchPosition
import com.xhyyxl.paperbutterfly.ui.navigation.AppNavHost
import com.xhyyxl.paperbutterfly.ui.navigation.Routes
import com.xhyyxl.paperbutterfly.ui.theme.PaperButterflyTheme
import com.xhyyxl.paperbutterfly.updates.UpdateViewModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ConversationSearchTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun searchBarScrollsWithTheConversationAndRoleLists() = withSearchFixtures { fixtures ->
        fixtures.addScrollRows()
        val nav = launchHost(fixtures.app)

        for ((tab, kind) in listOf("对话" to "chat", "角色" to "role")) {
            if (tab == "角色") {
                ui.onNodeWithText(tab).performClick()
                waitForDestination(nav, Routes.CHARACTERS)
            }
            val list = ui.onNodeWithTag("chat.search.list")
            val field = ui.onNodeWithTag("chat.search").assertIsDisplayed()
            screenshot("android-search-scroll-$kind-top")

            list.performTouchInput { swipeUp() }
            field.assertIsNotDisplayed()
            screenshot("android-search-scroll-$kind-hidden")
            list.performScrollToIndex(0)
            field.assertIsDisplayed()

            search("Browse")
            field.performImeAction()
            waitFor(if (tab == "对话") "Browse Chat 24" else "Browse Role 24")
            list.performTouchInput { swipeUp() }
            field.assertIsNotDisplayed()
            list.performScrollToIndex(0)
            field.assertIsDisplayed().assert(hasText("Browse"))
            ui.onNodeWithContentDescription("清除搜索").performClick()
        }
    }

    @Test fun searchFindsHistoricalCardTextAndOpensItsMessageFromTheTabs() {
        val app = ui.activity.application as PaperButterflyApplication
        val db = app.database
        val repository = app.conversationRepository
        val suffix = UUID.randomUUID().toString().take(8)
        val provider = ProviderProfileEntity(name = "Search fixture $suffix", providerType = "openai-compatible", baseUrl = "https://example.invalid/v1")
        val model = ModelProfileEntity(providerId = provider.id, displayName = "Search fixture", modelIdentifier = "offline-fixture")
        val chat = ConversationEntity(title = "Card $suffix", modelProfileId = model.id)
        val role = CharacterProfileEntity(name = "Role $suffix", setting = "", scene = "", greeting = "GREETING$suffix", modelProfileId = model.id)
        val roleChat = ConversationEntity(id = role.id, title = role.name, modelProfileId = model.id, characterId = role.id)
        val marker = "CARDBODY$suffix"
        val roleMarker = "ROLEBODY$suffix"
        val option = "OPTION$suffix"
        val program = "root = Col([Chart(\"bar\", [{name:\"甲店\", 总价:44}], \"name\", [\"总价\"]), Select(\$city, [\"Paris\", \"$option\"], \"City\")])\n\$city = \"Paris\""
        val card = MessageEntity(conversationId = chat.id, role = "assistant", createdAt = 1,
            text = "$marker\n${ChatWidget.OPENUI_FENCE}\n$program\n```\néclair")
        try {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
                repository.insertConversation(chat)
                repository.insertCharacter(role)
                repository.insertConversation(roleChat)
                db.eventRepository().insertMessage(card)
                db.eventRepository().insertMessage(MessageEntity(conversationId = roleChat.id, role = "assistant", createdAt = 1, text = role.greeting))
                db.eventRepository().insertMessage(MessageEntity(conversationId = roleChat.id, role = "user", createdAt = 2, text = roleMarker))
                for (index in 3..30) {
                    for (id in listOf(chat.id, roleChat.id)) {
                        db.eventRepository().insertMessage(MessageEntity(conversationId = id, role = "user", createdAt = index.toLong(), text = "Later message $index"))
                    }
                }
                assertEquals(card.id, repository.searchConversations("甲店 · 总价 44", false).first().first { it.targetId == chat.id }.messageId)
                assertEquals(card.id, repository.searchConversations(option.lowercase(), false).first().single { it.targetId == chat.id }.messageId)
                assertFalse(repository.searchConversations("root = Col", false).first().any { it.targetId == chat.id })
                assertFalse(repository.searchConversations("ÉCLAIR", false).first().any { it.targetId == chat.id })
                assertTrue(repository.searchConversations("GREETING$suffix", true).first().isEmpty())
                assertEquals(role.id, repository.searchConversations(roleMarker, true).first().single().targetId)
            }

            val updates = UpdateViewModel(app)
            lateinit var nav: NavHostController
            ui.setContent {
                PaperButterflyTheme {
                    val controller = rememberNavController()
                    SideEffect { nav = controller }
                    AppNavHost(updates, controller)
                }
            }
            search(option)
            waitFor(chat.title)
            screenshot("android-card-search")
            ui.onNodeWithText(chat.title).performClick()
            waitForDestination(nav, Routes.CHAT)
            waitFor(marker)
            ui.onNodeWithText(marker, substring = true).assertIsDisplayed()
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithTag("chat.search").assertIsDisplayed()

            ui.onNodeWithText("角色").performClick()
            waitForDestination(nav, Routes.CHARACTERS)
            search(roleMarker)
            waitFor(role.name)
            screenshot("android-role-search")
            ui.onNodeWithText(role.name).performClick()
            waitForDestination(nav, Routes.CHARACTER_CHAT)
            waitFor(roleMarker)
            ui.onNodeWithText(roleMarker, substring = true).assertIsDisplayed()
            ui.onNodeWithContentDescription("返回").performClick()
            ui.onNodeWithTag("chat.search").assertIsDisplayed()
            waitForDestination(nav, Routes.CHARACTERS)
            waitFor(role.name)
            ui.onNodeWithText("对话").performClick()
            waitForDestination(nav, Routes.CONVERSATIONS)
            ui.onNodeWithText(chat.title).assertIsDisplayed()
        } catch (failure: Throwable) {
            android.util.Log.e("ConversationSearchTest", "Search UI verification failed", failure)
            throw failure
        } finally {
            runBlocking {
                repository.deleteConversationById(chat.id)
                repository.deleteCharacter(role.id, app)
                db.modelProfileDao().deleteModel(model)
                db.providerProfileDao().deleteProvider(provider)
            }
        }
    }

    @Test fun opensIndividualMatchesAndReturnsToTheOriginalSearch() = withSearchFixtures { fixtures ->
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        val oldest = "最早的 Weekly 记录，Weekly 出现两次"
        val middle = "较早的 Weekly 议题"
        val latest = "周五 Weekly 确认发布安排"
        val (multiple, oldestMessage) = fixtures.chat("发布计划", oldest, anchorTime = now - 4 * day)
        val (single, singleMessage) = fixtures.chat("个人备忘", "下次 Weekly 带上笔记", anchorTime = now - 2 * day)
        runBlocking {
            val messages = fixtures.db.eventRepository()
            messages.insertMessage(MessageEntity(conversationId = multiple.id, role = "assistant",
                createdAt = now - 3 * day,
                text = "较早的会议卡片\n${ChatWidget.OPENUI_FENCE}\nroot = Col([Text(\"$middle\")])\n```"))
            messages.insertMessage(MessageEntity(conversationId = multiple.id, role = "user",
                createdAt = now - day, text = latest))
            for (index in 1..30) {
                messages.insertMessage(MessageEntity(conversationId = multiple.id, role = "user",
                    createdAt = now + index, text = "After the search results $index"))
            }
        }

        val nav = launchHost(fixtures.app)
        search("Weekly")
        waitFor("共 3 条相关聊天记录")

        val multipleRow = ui.onNodeWithText(multiple.title).assertIsDisplayed()
        val singleRow = ui.onNodeWithText(single.title).assertIsDisplayed()
        assertTrue(multipleRow.fetchSemanticsNode().boundsInRoot.top < singleRow.fetchSemanticsNode().boundsInRoot.top)
        ui.onNodeWithText(latest).assertIsDisplayed()
        ui.onNodeWithText("下次 Weekly 带上笔记").assertIsDisplayed()
        ui.onNodeWithText("共 3 条相关聊天记录").assertIsDisplayed()
        ui.onAllNodes(hasText("条相关聊天记录", substring = true)).assertCountEquals(1)
        ui.onNodeWithText(middle, substring = true).assertDoesNotExist()
        screenshot("android-search-grouped-matches")

        multipleRow.performClick()
        waitForDestination(nav, Routes.CONVERSATION_MATCHES)
        waitFor(oldest)
        val header = ui.onNodeWithText("相关聊天记录").assertIsDisplayed()
        val scopeTag = "chat.search.matches.scope"
        val scope = ui.onNodeWithTag(scopeTag).assertIsDisplayed()
        ui.onNode(hasText("Weekly") and hasAnyAncestor(hasTestTag(scopeTag))).assertIsDisplayed()
        ui.onNode(hasText("发布计划") and hasAnyAncestor(hasTestTag(scopeTag))).assertIsDisplayed()
        val conversation = ui.onNodeWithTag("chat.search.matches.conversation").assertIsDisplayed()
        val newestMatch = ui.onNodeWithText(latest).assertIsDisplayed()
        val cardMatch = ui.onNodeWithText(middle, substring = true).assertIsDisplayed()
        val oldestMatch = ui.onNodeWithText(oldest).assertIsDisplayed()
        assertTrue(scope.fetchSemanticsNode().boundsInRoot.top < conversation.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(conversation.fetchSemanticsNode().boundsInRoot.top < header.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(header.fetchSemanticsNode().boundsInRoot.top < newestMatch.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(newestMatch.fetchSemanticsNode().boundsInRoot.top < cardMatch.fetchSemanticsNode().boundsInRoot.top)
        assertTrue(cardMatch.fetchSemanticsNode().boundsInRoot.top < oldestMatch.fetchSemanticsNode().boundsInRoot.top)
        ui.onNodeWithText(singleMessage.text).assertDoesNotExist()
        screenshot("android-search-conversation-matches")

        oldestMatch.performClick()
        waitForDestination(nav, Routes.CHAT)
        ui.runOnIdle {
            assertEquals(oldestMessage.id, nav.currentBackStackEntry?.arguments?.getString(Routes.ARG_INITIAL_MESSAGE_ID))
        }
        waitFor(oldest)
        ui.onNodeWithText(oldest).assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CONVERSATION_MATCHES)
        waitFor(oldest)
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CONVERSATIONS)
        waitFor("共 3 条相关聊天记录")
        ui.onNodeWithTag("chat.search").assert(hasText("Weekly"))

        singleRow.performClick()
        waitForDestination(nav, Routes.CHAT)
        waitFor(singleMessage.text)
        ui.onNodeWithText(singleMessage.text).assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CONVERSATIONS)
        waitFor("共 3 条相关聊天记录")
        multipleRow.performClick()
        waitForDestination(nav, Routes.CONVERSATION_MATCHES)
        ui.onNodeWithText("取消").performClick()
        waitForDestination(nav, Routes.CONVERSATIONS)
        ui.onNodeWithTag("chat.search").assert(hasText("搜索"))
    }

    @Test fun opensAMatchInTheRolesOlderConversation() = withSearchFixtures { fixtures ->
        val role = fixtures.character("Role Search Fixture")
        val newer = "对一下今天的 Weekly"
        val older = "在上一次 Weekly 决定了标题"
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        val (current) = fixtures.chat(role.name, newer, anchorTime = now - day, characterId = role.id)
        val opening = "Weekly 开场白不参与搜索"
        val (historical) = fixtures.chat(role.name, "Earlier role history", characterId = role.id, opening = opening)
        val olderMessage = MessageEntity(conversationId = historical.id, role = "assistant", createdAt = now - 5 * day, text = older)
        runBlocking {
            fixtures.db.eventRepository().insertMessage(olderMessage)
        }
        fixtures.chat("发布计划", "周五 Weekly 确认发布安排")

        val nav = launchHost(fixtures.app)
        ui.onNodeWithText("角色").performClick()
        waitForDestination(nav, Routes.CHARACTERS)
        search("Weekly")
        waitFor("共 2 条相关聊天记录")
        ui.onNodeWithText(role.name).performClick()
        waitForDestination(nav, Routes.CHARACTER_MATCHES)
        waitFor(older)
        ui.onNodeWithText(newer).assertIsDisplayed()
        ui.onNodeWithText(opening).assertDoesNotExist()
        ui.onNodeWithText("周五 Weekly 确认发布安排").assertDoesNotExist()
        screenshot("android-search-role-matches")

        ui.onNodeWithText(older).performClick()
        waitForDestination(nav, Routes.CHARACTER_CHAT)
        ui.runOnIdle {
            val arguments = nav.currentBackStackEntry?.arguments
            assertEquals(historical.id, arguments?.getString(Routes.ARG_CONVERSATION_ID))
            assertEquals(olderMessage.id, arguments?.getString(Routes.ARG_INITIAL_MESSAGE_ID))
        }
        waitFor(older)
        ui.onNodeWithText(older).assertIsDisplayed()
        ui.onNodeWithText(newer).assertDoesNotExist()
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CHARACTER_MATCHES)
        waitFor(newer)
        ui.onNodeWithTag("chat.search.matches.conversation").performClick()
        waitForDestination(nav, Routes.CHARACTER_CHAT)
        ui.runOnIdle {
            val arguments = nav.currentBackStackEntry?.arguments
            assertEquals(current.id, arguments?.getString(Routes.ARG_CONVERSATION_ID))
            assertNull(arguments?.getString(Routes.ARG_INITIAL_MESSAGE_ID))
        }
    }

    @Test fun deletedSearchTargetFallsBackWithOrWithoutRemainingMessages() = withSearchFixtures { fixtures ->
        val first = fixtures.chat("Empty Search Fixture", "F16EMPTYTARGET")
        val second = fixtures.chat("Missing Target Search Fixture", "F16MISSINGTARGET")
        val nav = launchHost(fixtures.app)
        ui.runOnIdle {
            nav.addOnDestinationChangedListener(NavController.OnDestinationChangedListener { _, _, arguments ->
                when (arguments?.getString(Routes.ARG_INITIAL_MESSAGE_ID)) {
                    first.second.id -> runBlocking { fixtures.db.eventRepository().deleteAll(first.first.id) }
                    second.second.id -> runBlocking { fixtures.db.eventRepository().deleteById(second.second.id) }
                }
            })
        }
        search("F16EMPTYTARGET")
        waitFor(first.first.title)
        ui.onNodeWithText(first.first.title).performClick()
        waitForDestination(nav, Routes.CHAT)
        ui.onNodeWithText("开始对话").assertIsDisplayed()
        screenshot("android-search-empty")
        ui.onNodeWithContentDescription("返回").performClick()
        waitFor("没有找到相关对话")

        search("F16MISSINGTARGET")
        waitFor(second.first.title)
        ui.onNodeWithText(second.first.title).performClick()
        waitForDestination(nav, Routes.CHAT)
        waitFor("Later message 30")
        ui.onNodeWithText("Later message 30").assertIsDisplayed()
        ui.onNodeWithText("F16MISSINGTARGET").assertDoesNotExist()
        ui.onNodeWithContentDescription("返回").performClick()
        waitFor("没有找到相关对话")
    }

    @Test fun returningWhilePositioningCancelsTheOldTarget() = withSearchFixtures { fixtures ->
        val first = fixtures.chat("Early Exit Search Fixture", "F16EARLYANCHOR")
        val second = fixtures.chat("Next Search Fixture", "F16NEXTANCHOR")
        val waiting = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val nav = launchHost(fixtures.app) { message ->
            if (message == first.second.id) {
                waiting.set(true)
                try {
                    awaitCancellation()
                } finally {
                    cancelled.set(true)
                }
            }
        }
        search("F16EARLYANCHOR")
        waitFor(first.first.title)
        ui.onNodeWithText(first.first.title).performClick()
        ui.waitUntil(8_000) { waiting.get() }
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CONVERSATIONS)
        ui.waitUntil(8_000) { cancelled.get() }

        search("F16NEXTANCHOR")
        waitFor(second.first.title)
        ui.onNodeWithText(second.first.title).performClick()
        waitForDestination(nav, Routes.CHAT)
        waitFor("F16NEXTANCHOR")
        ui.onNodeWithText("F16NEXTANCHOR").assertIsDisplayed()
        ui.onNodeWithText("F16EARLYANCHOR").assertDoesNotExist()
        screenshot("android-search-after-cancellation")
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CONVERSATIONS)
    }

    @Test fun coldHtmlSearchFindsDynamicTextButIgnoresSourceAndHiddenText() = withSearchFixtures { fixtures ->
        val html = """
            <style>.concealed { display: none }</style>
            <p class="concealed">F16HIDDENSTYLEONLY</p><p id="output">F16STATICMARKUP</p>
            <script>
            setTimeout(() => {
                const marker = "F16SOURCECODEONLY";
                document.getElementById("output").textContent = "F16DYNAMIC" + "WEBRESULT";
            }, 60);
            </script>
        """.trimIndent()
        val program = """root = Col([HtmlView(${JSONObject.quote(html)}, 180, "Web attachment")])"""
        val sample = fixtures.chat("Dynamic Web Card Fixture", "WEBANCHOR", program)
        val nav = launchHost(fixtures.app)
        search("F16DYNAMICWEBRESULT")
        waitFor(sample.first.title)
        ui.onNode(hasText("F16DYNAMICWEBRESULT", substring = true) and !hasSetTextAction()).assertIsDisplayed()
        screenshot("android-search-dynamic-html")
        for (excluded in listOf("F16SOURCECODEONLY", "F16HIDDENSTYLEONLY")) {
            search(excluded)
            waitFor("没有找到相关对话")
        }
        search("F16DYNAMICWEBRESULT")
        waitFor(sample.first.title)
        ui.onNodeWithText(sample.first.title).performClick()
        waitForDestination(nav, Routes.CHAT)
        waitFor("WEBANCHOR")
        ui.onNodeWithText("WEBANCHOR", substring = true).assertIsDisplayed()
        ui.onNodeWithContentDescription("返回").performClick()
        waitForDestination(nav, Routes.CONVERSATIONS)
    }

    private class SearchFixtures(val app: PaperButterflyApplication) {
        val db = app.database
        private val provider = ProviderProfileEntity(name = "Search edge fixture", providerType = "openai-compatible",
            baseUrl = "https://example.invalid/v1")
        private val model = ModelProfileEntity(providerId = provider.id, displayName = "Search fixture",
            modelIdentifier = "offline-fixture")
        private val chats = mutableListOf<String>()
        private val characters = mutableListOf<String>()

        init {
            runBlocking {
                db.providerProfileDao().insertProvider(provider)
                db.modelProfileDao().insertModel(model)
            }
        }

        fun addScrollRows() = runBlocking {
            val now = System.currentTimeMillis()
            for (index in 1..24) {
                val time = now + index * 1_000L
                val chat = ConversationEntity(title = "Browse Chat $index", modelProfileId = model.id, updatedAt = time)
                app.conversationRepository.insertConversation(chat)
                chats += chat.id
                val role = CharacterProfileEntity(name = "Browse Role $index", setting = "", scene = "", greeting = "",
                    createdAt = time, modelProfileId = model.id)
                app.conversationRepository.insertCharacter(role)
                characters += role.id
            }
        }

        fun character(name: String): CharacterProfileEntity {
            val role = CharacterProfileEntity(name = name, setting = "", scene = "", greeting = "", modelProfileId = model.id)
            runBlocking { app.conversationRepository.insertCharacter(role) }
            characters += role.id
            return role
        }

        fun chat(title: String, anchor: String, program: String? = null, anchorTime: Long = 1,
                 characterId: String? = null, opening: String? = null): Pair<ConversationEntity, MessageEntity> {
            val chat = ConversationEntity(title = title, modelProfileId = model.id, characterId = characterId)
            val body = if (program == null) anchor else listOf(anchor, ChatWidget.OPENUI_FENCE, program, "```").joinToString("\n")
            val message = MessageEntity(conversationId = chat.id, role = if (program == null) "user" else "assistant",
                createdAt = anchorTime, text = body)
            chats += chat.id
            runBlocking {
                app.conversationRepository.insertConversation(chat)
                if (opening != null) db.eventRepository().insertMessage(MessageEntity(conversationId = chat.id,
                    role = "assistant", createdAt = 0, text = opening))
                db.eventRepository().insertMessage(message)
                if (program == null && title != "Empty Search Fixture") {
                    for (index in 2..30) db.eventRepository().insertMessage(
                        MessageEntity(conversationId = chat.id, role = "user", createdAt = index.toLong(), text = "Later message $index")
                    )
                }
            }
            return chat to message
        }

        fun close() {
            runBlocking {
                chats.forEach { app.conversationRepository.deleteConversationById(it) }
                characters.forEach { app.conversationRepository.deleteCharacter(it, app) }
                db.modelProfileDao().deleteModel(model)
                db.providerProfileDao().deleteProvider(provider)
            }
        }
    }

    private fun withSearchFixtures(test: (SearchFixtures) -> Unit) {
        val fixtures = SearchFixtures(ui.activity.application as PaperButterflyApplication)
        try { test(fixtures) } finally { fixtures.close() }
    }

    private fun launchHost(app: PaperButterflyApplication, beforePosition: suspend (String) -> Unit = {}): NavHostController {
        val updates = UpdateViewModel(app)
        lateinit var nav: NavHostController
        ui.setContent {
            PaperButterflyTheme {
                val controller = rememberNavController()
                SideEffect { nav = controller }
                CompositionLocalProvider(LocalBeforeSearchPosition provides beforePosition) {
                    AppNavHost(updates, controller)
                }
            }
        }
        ui.waitForIdle()
        waitForDestination(nav, Routes.CONVERSATIONS)
        return nav
    }

    private fun waitForDestination(nav: NavHostController, route: String) {
        ui.mainClock.advanceTimeBy(400)
        var current = ""
        try {
            ui.waitUntil(8_000) {
                ui.runOnIdle {
                    val entry = nav.currentBackStackEntry
                    current = "${entry?.destination?.route} ${entry?.lifecycle?.currentState}"
                    entry?.destination?.route == route && entry.lifecycle.currentState == Lifecycle.State.RESUMED
                }
            }
        } catch (failure: Throwable) {
            throw AssertionError("Expected ${route} to be displayed, actual destination: ${current}", failure)
        }
    }

    private fun screenshot(name: String) {
        val directory = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        File(directory).mkdirs()
        val bitmap = ui.onRoot().captureToImage().asAndroidBitmap()
        File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun search(text: String) {
        ui.onNodeWithTag("chat.search").performClick().performTextReplacement(text)
    }

    private fun waitFor(text: String) {
        ui.waitUntil(8_000) { ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }
}
