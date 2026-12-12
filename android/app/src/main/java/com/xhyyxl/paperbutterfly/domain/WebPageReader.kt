package com.xhyyxl.paperbutterfly.domain

import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.charset
import io.ktor.utils.io.core.readBytes
import io.ktor.utils.io.readRemaining
import java.io.IOException
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerialName
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

internal object PageUriSerializer : kotlinx.serialization.KSerializer<URI> {
    override val descriptor = kotlinx.serialization.descriptors.PrimitiveSerialDescriptor(
        "PageUri", kotlinx.serialization.descriptors.PrimitiveKind.STRING)
    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: URI) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): URI = URI(decoder.decodeString())
}

@Serializable
data class WebPageFetchResult(
    @Serializable(with = PageUriSerializer::class) val requestedUrl: URI,
    @Serializable(with = PageUriSerializer::class) val url: URI,
    val title: String? = null,
    val outcome: Outcome,
    internal val documentText: String? = null,
    internal val sameHostRedirectsOnly: Boolean = false,
    val images: List<ChatWebImage> = emptyList(),
    val leadImageUrl: String? = null
) {
    @Serializable data class Selection(val included: Int, val total: Int) {
        internal val note: String get() = "本轮从全文选入 $included / $total 段。"
    }

    @Serializable sealed interface Outcome {
        @Serializable data class Read(val text: String, val selection: Selection?) : Outcome
        @Serializable data class Failed(val reason: String) : Outcome
    }

    @Serializable
    internal data class Evidence(
        @SerialName("requested_url") val requestedUrl: String? = null,
        val url: String,
        val status: String,
        val title: String? = null,
        val text: String? = null,
        val error: String? = null
    )

    internal fun modelEvidence(textLimit: Int? = null): Evidence {
        val original = requestedUrl.takeUnless { it == url }?.toString()
        return when (val result = outcome) {
            is Outcome.Read -> {
                val excerpt = textLimit?.let { WebResearchSession.bounded(result.text, it) } ?: result.text
                val status = if (excerpt == result.text) result.selection?.note ?: "已提供全文" else "已提供部分正文，可在页内继续查找。"
                Evidence(original, url.toString(), status, title, excerpt)
            }
            is Outcome.Failed -> Evidence(original, url.toString(), "读取失败", error = result.reason)
        }
    }
}

internal class WebPageReader(private val client: HttpClient = webClient) {
    suspend fun fetch(requestedUrl: URI, question: String = "", pageCount: Int = 1, sameHostRedirectsOnly: Boolean = false): WebPageFetchResult = withContext(Dispatchers.IO) {
        var url = requestedUrl
        fun failed(reason: String) = WebPageFetchResult(requestedUrl, url, outcome = WebPageFetchResult.Outcome.Failed(reason), sameHostRedirectsOnly = sameHostRedirectsOnly)
        try {
            withTimeoutOrNull(12_000) {
                for (attempt in 0..5) {
                    if (!isWebUrl(url)) throw ReadError("链接格式不受支持。")
                    val (redirect, page) = client.prepareGet(url.toASCIIString()) {
                        accept(ContentType.Text.Html)
                        accept(ContentType.parse("application/xhtml+xml"))
                        accept(ContentType.Text.Plain)
                    }.execute { response ->
                        val code = response.status.value
                        if (code in redirectCodes) {
                            val location = response.headers[HttpHeaders.Location]
                                ?: throw ReadError("网页未提供重定向地址。")
                            val target = runCatching { url.resolve(location) }.getOrNull()
                            if (target == null || !isWebUrl(target)) throw ReadError("网页重定向地址不受支持。")
                            if (sameHostRedirectsOnly && !target.host.equals(requestedUrl.host, ignoreCase = true)) {
                                throw ReadError("搜索结果跳转到了其他网站。")
                            }
                            return@execute target to null
                        }
                        if (code !in 200..299) throw ReadError("网页返回 HTTP $code。")
                        val contentType = response.headers[HttpHeaders.ContentType]?.let { ContentType.parse(it) }
                        val mimeType = contentType?.withoutParameters()?.toString()?.lowercase()
                        if (mimeType != null && mimeType !in textTypes) throw ReadError("网页返回的内容类型不受支持。")
                        val declaredLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                        if (declaredLength != null && declaredLength > maxBodyBytes) throw ReadError("网页超过 1 MB，无法读取。")
                        val data = response.bodyAsChannel().readRemaining(maxBodyBytes + 1L).readBytes()
                        if (data.size > maxBodyBytes) throw ReadError("网页超过 1 MB，无法读取。")
                        val charset = runCatching { contentType?.charset() }.getOrNull()
                        val (title, text, images, leadImageUrl) = if (mimeType == "text/plain") {
                            ParsedPage(null, String(data, charset ?: Charsets.UTF_8).trim(), emptyList())
                        } else {
                            val document = data.inputStream().use { Jsoup.parse(it, charset?.name(), url.toASCIIString()) }
                            document.select("script, style, nav, header, footer, aside, form, noscript, template, svg, iframe, [hidden]").remove()
                            val content = sequenceOf(document.selectFirst("main"), document.selectFirst("article"), document.body())
                                .filterNotNull().map { it to extractText(it) }.firstOrNull { it.second.isNotEmpty() }
                            val images = content?.let { extractImages(it.first, url) }.orEmpty()
                            val declared = document.select("head meta[property=og:image]")
                                .mapNotNull { runCatching { url.resolve(it.attr("content").trim()) }.getOrNull() }
                                .mapNotNull { ChatWebImage.secureUrl(it.toASCIIString()) }
                            val leadImage = declared.firstNotNullOfOrNull { target ->
                                images.firstOrNull { candidate ->
                                    val source = ChatWebImage.secureUrl(candidate.url)
                                    source?.host.equals(target.host, ignoreCase = true) &&
                                        source?.path?.substringBefore('!') == target.path?.substringBefore('!')
                                }
                            }?.url
                            ParsedPage(document.title().takeIf { it.isNotBlank() }?.utf8Prefix(320),
                                content?.second.orEmpty(), images, leadImage)
                        }
                        if (text.isEmpty()) throw ReadError("未提取到可读的网页正文。")
                        val prompt = linkPattern.replace(question, " ")
                        val excerpt = WebPageExcerpt.make(text, prompt, pageCount)
                        val outcome = WebPageFetchResult.Outcome.Read(excerpt.text, excerpt.selection)
                        null to WebPageFetchResult(requestedUrl, url, title, outcome, documentText = text,
                            sameHostRedirectsOnly = sameHostRedirectsOnly, images = images, leadImageUrl = leadImageUrl)
                    }
                    if (page != null) return@withTimeoutOrNull page
                    if (attempt == 5) throw ReadError("网页重定向次数过多。")
                    url = checkNotNull(redirect)
                }
                error("重定向次数检查失效")
            } ?: failed("读取网页超时。")
        } catch (error: ReadError) {
            failed(error.message.orEmpty())
        } catch (error: IOException) {
            failed("无法连接网页。")
        } catch (error: IllegalArgumentException) {
            failed("网页返回了无法识别的响应。")
        }
    }

    private class ReadError(message: String) : IOException(message)
    private data class ParsedPage(val title: String?, val text: String, val images: List<ChatWebImage>, val leadImageUrl: String? = null)

    private fun extractImages(root: Element, source: URI): List<ChatWebImage> =
        root.select("img").asSequence()
            .filter { image -> listOf("width", "height").mapNotNull { image.attr(it).toIntOrNull() }.all { it >= 80 } }
            .mapNotNull { image ->
                val caption = sequenceOf(image.attr("alt"), image.attr("title"),
                    image.closest("figure")?.selectFirst("figcaption")?.text().orEmpty())
                    .firstOrNull { it.isNotBlank() }?.trim()?.utf8Prefix(128)
                sequenceOf(image.attr("data-src"), image.attr("src")).filter { it.isNotBlank() }
                    .mapNotNull { runCatching { source.resolve(it.trim()) }.getOrNull() }
                    .filter { it.path?.endsWith(".svg", ignoreCase = true) != true }
                    .mapNotNull { ChatWebImage.from(it.toASCIIString(), source = source.toASCIIString(), title = caption) }
                    .firstOrNull()
            }
            .distinctBy { it.url }.take(12).toList()

    companion object {
        private const val maxBodyBytes = 1_048_576
        private val repeatedWhitespace = Regex(" +")
        private val linkPattern = Regex("""https?://[^\s<>"`\[\]，。！？；、（）【】《》“”‘’]+""", RegexOption.IGNORE_CASE)
        private val redirectCodes = setOf(301, 302, 303, 307, 308)
        private val textTypes = setOf("text/html", "application/xhtml+xml", "text/plain")
        private val webClient by lazy {
            HttpClient(Android) {
                followRedirects = false
                expectSuccess = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 8_000
                    socketTimeoutMillis = 8_000
                }
            }
        }

        fun links(message: String, limit: Int = 3): List<URI> = linkPattern.findAll(message)
            .mapNotNull { match ->
                var link = match.value
                var surplusParentheses = link.count { it == ')' } - link.count { it == '(' }
                while (link.isNotEmpty()) {
                    val last = link.last()
                    if (last in ".,;!?") {
                        link = link.dropLast(1)
                    } else if (last == ')' && surplusParentheses > 0) {
                        link = link.dropLast(1)
                        surplusParentheses--
                    } else break
                }
                runCatching { URI(link.substringBefore('#')) }.getOrNull()?.takeIf(::isWebUrl)
            }.distinct().take(limit).toList()

        private fun isWebUrl(url: URI): Boolean =
            (url.scheme.equals("https", true) || url.scheme.equals("http", true)) &&
                !url.host.isNullOrEmpty() && url.rawUserInfo == null && url.toASCIIString().length <= 2_048

        private fun extractText(root: Element): String {
            val text = StringBuilder()
            NodeTraversor.traverse(object : NodeVisitor {
                override fun head(node: Node, depth: Int) {
                    when (node) {
                        is TextNode -> text.append(node.text())
                        is Element -> if (node.tag().isBlock || node.normalName() == "br") text.append('\n')
                    }
                }

                override fun tail(node: Node, depth: Int) {
                    if (node is Element && node.tag().isBlock) text.append('\n')
                }
            }, root)
            return text.lineSequence().map { repeatedWhitespace.replace(it.trim(), " ") }
                .filter { it.isNotEmpty() }.joinToString("\n")
        }

        private fun String.utf8Prefix(limit: Int): String {
            val bytes = toByteArray(Charsets.UTF_8)
            if (bytes.size <= limit) return this
            var end = limit
            while ((bytes[end].toInt() and 0xc0) == 0x80) end--
            return String(bytes, 0, end, Charsets.UTF_8)
        }
    }
}
