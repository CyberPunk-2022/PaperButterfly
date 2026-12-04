package com.xhyyxl.paperbutterfly.domain

import java.util.Locale

internal data class WebPageExcerpt(val text: String, val selection: WebPageFetchResult.Selection?) {
    companion object {
        private const val sectionBytes = 1_000
        private const val turnTextBytes = 12_000
        private val terms = Regex("""\p{sc=Han}+|[a-z][a-z0-9_-]*|[0-9]+""")
        private val stopWords = setOf(
            "the", "and", "this", "that", "from", "with", "about", "what", "which", "when", "where", "please",
            "read", "summarize", "summary", "page", "article", "section", "explain",
            "全文", "全篇", "整篇", "网页", "文章", "这篇", "这个", "总结", "概括", "一下", "阅读", "链接", "什么", "哪些"
        )

        fun make(text: String, question: String, pageCount: Int): WebPageExcerpt {
            val byteLimit = turnTextBytes / pageCount.coerceIn(1, 3)
            val bytes = text.encodeToByteArray()
            if (bytes.size <= byteLimit) return WebPageExcerpt(text, null)
            val sections = split(bytes)
            val keywords = questionTerms(question)
            val ranked = sections.mapIndexedNotNull { index, section ->
                val normalized = section.lowercase(Locale.ROOT)
                val score = keywords.count { it in normalized }
                if (score > 0) IndexedValue(index, score) else null
            }.sortedWith(compareByDescending<IndexedValue<Int>> { it.value }.thenBy { it.index })

            // Reserve space for locations across the whole page, including its conclusion.
            // The remaining slots go to passages that match the current question.
            val slots = minOf(sections.size, byteLimit / (sectionBytes + 64))
            val coverage = maxOf(2, slots - minOf(ranked.size, slots * 2 / 3))
            val selected = (0 until coverage).mapTo(mutableSetOf()) { it * (sections.size - 1) / (coverage - 1) }
            for (match in ranked) {
                if (selected.size >= slots) break
                selected.add(match.index)
            }
            val excerpts = selected.sorted().joinToString("\n\n") { "[正文第 ${it + 1} 段]\n${sections[it]}" }
            return WebPageExcerpt(excerpts, WebPageFetchResult.Selection(selected.size, sections.size))
        }

        private fun split(bytes: ByteArray): List<String> = buildList {
            var start = 0
            while (start < bytes.size) {
                var end = minOf(start + sectionBytes, bytes.size)
                if (end < bytes.size) {
                    while (bytes[end].toInt() and 0xc0 == 0x80) end--
                    val tail = end - 1 downTo start + sectionBytes / 2
                    val boundary = tail.firstOrNull { bytes[it] == 10.toByte() }
                        ?: tail.firstOrNull { bytes[it] == 32.toByte() }
                    if (boundary != null) end = boundary + 1
                }
                val section = bytes.decodeToString(start, end).trim()
                if (section.isNotEmpty()) add(section)
                start = end
            }
        }

        private fun questionTerms(question: String): Set<String> = terms.findAll(question.lowercase(Locale.ROOT))
            .flatMap { match ->
                val word = match.value
                if (word.first().code < 128) sequenceOf(word).filter { it.length in 2..48 }
                else word.windowedSequence(2)
            }
            .filterNot { it in stopWords }
            .distinct()
            .take(40)
            .toSet()
    }
}
