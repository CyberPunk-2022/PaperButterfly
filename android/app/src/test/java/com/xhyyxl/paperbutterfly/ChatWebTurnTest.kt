package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatTurnContext
import com.xhyyxl.paperbutterfly.domain.ChatWebSource
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ChatImageSearch
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.domain.ChatWebTurn
import com.xhyyxl.paperbutterfly.domain.citedSources
import com.xhyyxl.paperbutterfly.domain.referenceSources
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import com.xhyyxl.paperbutterfly.domain.WebPageFetchResult
import com.xhyyxl.paperbutterfly.domain.WebPageReader
import com.xhyyxl.paperbutterfly.domain.WebResearchOptions
import com.xhyyxl.paperbutterfly.domain.WebResearchSession
import java.net.URI
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWebTurnTest {
    private val first = URI("https://docs.example.org/first")
    private val second = URI("https://docs.example.org/second")
    private val previous = ChatResponseDetails(sources = listOf(ChatWebSource(second.toString(), "Found"), ChatWebSource(first.toString(), "Cited", true)))

    @Test
    fun replySourcesPromoteRecordedLinksWithoutReorderingHistoricalOrdinals() {
        assertEquals(listOf(first.toString()), previous.citedSources("[Unknown](https://example.org/unconfirmed)").map { it.url })
        assertEquals(listOf(first.toString(), second.toString()), previous.citedSources("[Table]($second#page=1)").map { it.url })
        assertEquals(listOf(first.toString(), second.toString()), previous.referenceSources.map { it.url })
    }

    @Test fun resolvesVisibleSecondSourceAndScopesPageToolsWithoutSearchKey() = runBlocking {
        val reloaded = Json.decodeFromString<ChatResponseDetails>(Json.encodeToString(previous))
        val question = "第二个来源的原文怎么说？"
        val turn = ChatWebTurn(question) { reloaded }
        assertEquals(listOf(second), turn.pageLinks(emptyList()))
        assertFalse(turn.allowsSearch)
        assertTrue(turn.isHistorical(second))
        val page = WebPageFetchResult(second, second, outcome = WebPageFetchResult.Outcome.Read("这里有原文", null), documentText = "这里有原文")
        val payload = ChatTurnContext(fetchedPages = listOf(page), sourceNotice = turn.sourceNotice).applyTo(
            listOf(MessageEntityStub(role = MessageEntity.ROLE_USER, text = question)), webSearchEnabled = false)
        assertTrue(payload.last().text.contains("上一组第 2 个来源"))
        assertTrue(payload.last().text.contains("这里有原文"))
        assertFalse(payload.last().text.contains(first.toString()))
        val options = requireNotNull(WebResearchOptions.automatic(question, hasPages = true, bochaApiKey = null))
        val session = WebResearchSession(options, listOf(page))
        assertFalse(session.tools.any { it.function?.name == "web_search" })
        val output = session.execute("find_in_page", """{"url":"https://docs.example.org/second","pattern":"原文"}""") {}
        assertTrue(output.contains("这里有原文"))
        val unselected = session.execute("web_fetch", """{"url":"https://docs.example.org/first"}""") {}
        assertTrue(unselected.contains("error"))
    }

    @Test fun readsLegacyDirectLinkAndClarifiesAmbiguousOrMissingSources() {
        val reply = ChatResponseDetails().startPageFetch(first).finishPageFetch(
            WebPageFetchResult(first, first, outcome = WebPageFetchResult.Outcome.Read("正文", null)))
        assertEquals(listOf(first), ChatWebTurn("上次的链接呢") { reply }.pageLinks(emptyList()))
        assertTrue(ChatWebTurn("上次的链接呢") { previous }.pageLinks(emptyList()).isEmpty())
        val missing = ChatWebTurn("第九个来源") { reply }
        assertTrue(missing.pageLinks(emptyList()).isEmpty())
        assertFalse(missing.allowsSearch)
        assertTrue(missing.sourceNotice?.contains("没有可用") == true)
    }

    @Test fun unrelatedPromptsAndNetworkOptOut() {
        for (question in listOf("2026 年有什么节日？", "把第二张照片做成视频", "第二个链接的域名是什么？https://a.example.org https://b.example.org")) {
            val turn = ChatWebTurn(question) { error("Unrelated history lookup") }
            assertTrue(turn.allowsSearch)
            assertNull(turn.sourceNotice)
        }
        for (question in listOf("不要打开这个链接，只告诉我域名", "不要打开上次第二个链接", "不要联网，请读历史回答", "Do not open this URL")) {
            val turn = ChatWebTurn(question) { previous }
            assertFalse(question, turn.allowsNetwork)
            assertFalse(question, turn.allowsSearch)
            assertTrue(question, turn.pageLinks(listOf(first)).isEmpty())
            assertFalse(question, turn.isHistorical(second))
        }
        for (question in listOf("请联网搜一下 Kafka 4.0", "帮我搜一下 Kafka 的发布公告", "Please search the web for Kafka")) {
            assertTrue(question, ChatWebTurn(question).requestsWebSearch)
        }
        for (question in listOf("不要在网上查 Kafka", "Please do not look up online", "不要联网，请联网搜 Kafka",
            "请检索上次的来源", "什么是联网搜索？")) {
            assertFalse(question, ChatWebTurn(question).requestsWebSearch)
        }

        val noSearch = ChatWebTurn("不用搜索，只读这个链接")
        assertFalse(noSearch.allowsSearch)
        assertEquals(listOf(first), noSearch.pageLinks(listOf(first)))
    }

    @Test fun profilesUseAttributableImagesFromThePageBody() = runBlocking {
        val url = URI("https://pages.example.test/characters/profile.html")
        val html = """
            <html><body><nav><img src="/nav.png" alt="鈴屋什造"></nav><main>
            <h1>鈴屋什造</h1><p>《东京喰种》中的人物。</p>
            <figure><img src="/asset.png"><figcaption>鈴屋什造</figcaption></figure>
            <img src="images/suzuya_02.png" width="400" height="550" alt="">
            <img src="/Izayoi.Sakuya.600.jpg" alt="Izayoi Sakuya">
            <img src="/tracker.png" alt="鈴屋什造" width="1" height="1">
            <img src="/icon.svg" alt="鈴屋什造"><img src="http://other.example.test/portrait.png" alt="鈴屋什造">
            </main></body></html>
        """.trimIndent()
        val engine = MockEngine {
            assertEquals(url.toASCIIString(), it.url.toString())
            respond(html, headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
        }
        val page = HttpClient(engine).use { WebPageReader(it).fetch(url) }
        assertEquals(listOf("/asset.png", "/characters/images/suzuya_02.png", "/Izayoi.Sakuya.600.jpg"),
            page.images.map { URI(it.url).path })
        assertTrue(page.images.all { it.sourceUrl == url.toASCIIString() })
        val payload = """{"version":2,"type":"profile","title":"铃屋什造","summary":"作品中的角色。","rows":[{"label":"作品","value":"东京喰种"}],"portrait":{"query":"Suzuya Juuzou Tokyo Ghoul","aliases":["鈴屋什造","Suzuya Juuzou"]}}"""
        val profile = ChatWidget.decode(payload) as ChatWidget.Profile
        assertEquals("Suzuya Juuzou Tokyo Ghoul", profile.portraitQuery)
        assertEquals(listOf("/asset.png", "/characters/images/suzuya_02.png"), profile.portraits(page).map { URI(it.url).path })
        assertEquals("鈴屋什造", profile.portraits(page).first().title)
        assertFalse(ChatWebImage.allowsAutomaticPortrait("介绍他，不要附上照片"))
        assertTrue(ChatWebImage.allowsAutomaticPortrait("不用搜索，请看这个网页"))
    }

    @Test fun profileFindsAnEncodedReferencePageWithoutPortraitMetadata() = runBlocking {
        val payload = """{"version":2,"type":"profile","title":"铃屋什造","summary":"作品中的角色。","rows":[{"label":"作品","value":"东京喰种"}]}"""
        val profile = ChatWidget.decode(payload) as ChatWidget.Profile
        val engine = MockEngine { request ->
            if (request.url.host == "api.bocha.cn") {
                respond("""{"code":200,"data":{"webPages":{"value":[{"url":"https://chars.example.test/%C1%E5%CE%DD%CA%B2%D4%EC","name":"铃屋什造"}]}}}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                respond("""
                    <html><head><title>铃屋什造 - 角色百科</title>
                    <meta property="og:image" content="https://img.example.test/picture.png"></head>
                    <body><main><h1>铃屋什造</h1><p>《东京喰种》中的角色。</p>
                    <img src="https://img.example.test/picture.png!/fw/280"><img src="/other.png"></main></body></html>
                """.trimIndent(), headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
            }
        }
        HttpClient(engine).use { client ->
            val source = ChatImageSearch.profileSources(profile, "fixture", transport = client).single()
            assertEquals("/铃屋什造", URI(source.url).path)
            val page = WebPageReader(client).fetch(URI(source.url))
            assertEquals(page.leadImageUrl, profile.portraits(page).single().url)
            assertNull(profile.portraitQuery)
        }
    }
}
