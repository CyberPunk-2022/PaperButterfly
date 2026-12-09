package com.xhyyxl.paperbutterfly.domain

import java.net.URI

/** Matches the Sources panel. Older direct reads only have an activity entry. */
val ChatResponseDetails.referenceSources: List<ChatWebSource>
    get() = if (sources.isNotEmpty()) sources.filter { it.cited } + sources.filterNot { it.cited }
    else activities.filter { it.state == ActivityState.COMPLETED && it.kind in setOf(ActivityKind.FETCH_PAGE, ActivityKind.READ_PAGE) }
        .mapNotNull { it.page }.distinctBy { it.url }

/** Only promote provider citations or reply links corroborated by this turn's tools. */
fun ChatResponseDetails.citedSources(reply: String): List<ChatWebSource> {
    val readPages = activities.filter {
        it.state == ActivityState.COMPLETED && (it.kind == ActivityKind.FETCH_PAGE || it.kind == ActivityKind.READ_PAGE)
    }.mapNotNull { it.page }
    val recorded = (referenceSources + readPages).distinctBy { it.url.substringBefore('#') }
    val byUrl = recorded.associateBy { it.url.substringBefore('#') }
    val explicit = WebPageReader.links(reply, limit = 64).mapNotNull { byUrl[it.toString()] }
    return (recorded.filter { it.cited } + explicit).distinctBy { it.url.substringBefore('#') }
}

class ChatWebTurn(question: String, latestSources: () -> ChatResponseDetails? = { null }) {
    val allowsNetwork = allowsNetwork(question)
    val allowsSearch: Boolean
    val requestsWebSearch: Boolean
    val sourceNotice: String?
    private val previousLinks: List<URI>

    init {
        val ordinals = sourceReferences.findAll(question).mapNotNull { match ->
            match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.let(::sourceNumber)
        }.toList()
        // A numbered link pasted in this message takes precedence over older replies.
        val hasOrdinalReference = ordinals.isNotEmpty() && (previousMarker.containsMatchIn(question) || WebPageReader.links(question, 1).isEmpty())
        val refersToHistory = hasOrdinalReference || previousSource.containsMatchIn(question)
        allowsSearch = allowsNetwork && !refersToHistory && !noSearch.containsMatchIn(question)
        requestsWebSearch = allowsSearch && webSearchRequest.containsMatchIn(question)
        if (refersToHistory) {
            val sources = latestSources()?.referenceSources.orEmpty()
            val selected = if (ordinals.isEmpty() && sources.size == 1) listOf(1) else ordinals
            val links = mutableListOf<URI>()
            val notes = mutableListOf<String>()
            for (number in selected) {
                val url = sources.getOrNull(number - 1)?.url?.let(WebResearchSession::webUrl)
                if (url == null) notes += "上一组中没有可用的第 $number 个来源。"
                else if (url !in links) {
                    links += url
                    notes += "上一组第 $number 个来源：$url"
                }
            }
            if (selected.isEmpty()) {
                notes += if (sources.isEmpty()) "未找到可供引用的历史来源，请用户提供链接。"
                    else "上一组共有 ${sources.size} 个来源，请用户指定序号或链接。"
            }
            previousLinks = links
            sourceNotice = notes.joinToString("\n")
        } else {
            previousLinks = emptyList()
            sourceNotice = null
        }
    }

    fun pageLinks(explicit: List<URI>): List<URI> =
        if (allowsNetwork) (previousLinks + explicit).distinct().take(3) else emptyList()

    fun isHistorical(url: URI): Boolean = allowsNetwork && url in previousLinks

    companion object {
        fun allowsNetwork(question: String): Boolean = !noNetwork.containsMatchIn(question)

        private val sourceReferences = Regex("""第\s*([0-9]{1,3}|[一二两三四五六七八九十]{1,3})\s*(?:个|条|份|篇|项)?\s*(?:来源|链接|网页|文献|参考资料)|(?:来源|链接|网页|文献|参考资料)\s*[#＃]?\s*([0-9]{1,3})(?![0-9])|\b(first|second|third|[0-9]{1,3}(?:st|nd|rd|th))\s+(?:source|link|reference)\b""", RegexOption.IGNORE_CASE)
        private val previousMarker = Regex("""上次|上回|上轮|上一|刚才|之前|前面|方才|刚刚|那个|\b(?:last|previous|earlier|that)\b""", RegexOption.IGNORE_CASE)
        private val previousSource = Regex("""(?:上次|上回|上轮|前面|上一(?:轮|条|个)|刚才|之前|方才|刚刚|那个)(?:你|我)?(?:发给[我你]|给[我你]|提到|引用|找到|打开|读过|提供|给出|查到|发|给|看)?的?(?:那|这)?(?:个|条|篇)?(?:网页|链接|来源|文献)|\b(?:previous|last|earlier|that)\s+(?:source|link|webpage|reference)\b""", RegexOption.IGNORE_CASE)
        private val noNetwork = Regex("""(?:不要|不用|无需|不必|别|禁止|请勿|勿|不允许|不准|不)\s*(?:再|去|直接|主动|擅自)?\s*(?:联网|上网|使用网络|(?:打开|访问|抓取|读取|点开|浏览|点击)(?:[^，。；！?\n]{0,15}(?:链接|网页|网站|网址|URL)|\s*https?://))|(?:仅|只)(?:用|根据|基于)(?:现有|已有|本地|当前对话|对话中已有)(?:资料|材料|内容|信息|数据|记录)|\b(?:(?:do\s+not|don['’]t|never)\s+(?:go\s+online|use\s+(?:the\s+)?(?:web|internet)|(?:open|visit|fetch|browse|access|follow)\s+(?:https?://|(?:the|this|that|any|a|external|web|internet)\b))|(?:without|no)\s+(?:internet|network|web)\s+access|offline\s+only)\b""", RegexOption.IGNORE_CASE)
        private val noSearch = Regex("""(?:不要|不用|无需|不必|别|禁止|请勿|勿|不允许|不)\s*(?:再|去|重新)?\s*(?:(?:在网上|网上|上网|在线)\s*(?:搜|查|核实|检索)|搜(?:索|图|一下|一搜|下)|检索|找参考图|网搜)|\b(?:do\s+not|don['’]t|never)\s+(?:search\b|(?:look\s+up|check)\s+(?:online|(?:on\s+)?the\s+(?:web|internet))\b)""", RegexOption.IGNORE_CASE)
        private val units = mapOf('一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9)
        private val webSearchRequest = Regex("""(?:^|[，。！？,!?\n])\s*(?:(?:你能不能|你能|你可以|能不能|能否|可以|能|请|帮我|麻烦|先)\s*)*(?:(?:联网|上网|在网上|网上|在线)\s*(?:帮我\s*)?(?:搜|查|核实|检索)|搜(?:索|一下|一搜|下)|检索)|\b(?:search|look\s+up|check)\s+(?:online|(?:on\s+)?the\s+(?:web|internet))\b""", RegexOption.IGNORE_CASE)

        private fun sourceNumber(value: String): Int? {
            value.takeWhile { it in '0'..'9' }.toIntOrNull()?.let { return it }
            when (value.lowercase()) {
                "first" -> return 1
                "second" -> return 2
                "third" -> return 3
            }
            val tens = value.indexOf('十')
            return if (tens >= 0) (units[value.getOrNull(tens - 1)] ?: 1) * 10 + (units[value.getOrNull(tens + 1)] ?: 0)
            else units[value.firstOrNull()]
        }
    }
}
