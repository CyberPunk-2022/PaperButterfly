package com.xhyyxl.paperbutterfly.ui.chat.markdown

import com.xhyyxl.paperbutterfly.domain.ChatImageCards
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.ChatWidget

/**
 * Markdown 块类型，移植自 iOS MarkdownBlock（额外补充 Divider 分隔线块，
 * 用于以紧凑间距渲染 `---` / `***` / `___`，而不是输出大段空白）。
 */
sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class ListBlock(val isOrdered: Boolean, val items: List<String>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class CodeBlock(val code: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Widget(val spec: ChatWidget) : MarkdownBlock
    data class OpenUI(val program: String, val nextLine: Int) : MarkdownBlock
    data object UnavailableWidget : MarkdownBlock
    data object Divider : MarkdownBlock
}

/**
 * 块级解析器：逐行扫描，与 iOS MarkdownBlockParser 逻辑一致。
 */
object MarkdownBlockParser {

    fun parse(markdown: String, widgetsEnabled: Boolean = false, isStreaming: Boolean = false, validateCards: Boolean = true): List<MarkdownBlock> {
        val lines = markdown.split("\n")
        val pendingIndex = if (widgetsEnabled && isStreaming && ChatWidget.isCardFencePrefix(lines.last().trim())) lines.lastIndex else -1
        val blocks = mutableListOf<MarkdownBlock>()
        var index = 0
        var sawWidget = false

        while (index < lines.size && index != pendingIndex) {
            val line = lines[index]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                index++
                continue
            }

            // 代码块
            val opening = ChatWidget.markdownFence(trimmed)
            if (opening != null) {
                index++
                val isCard = widgetsEnabled && (trimmed == ChatWidget.FENCE || trimmed == ChatWidget.OPENUI_FENCE)
                val codeLines = mutableListOf<String>()
                while (index < lines.size) {
                    val marker = lines[index].trim()
                    val closesFence = if (isCard) marker == "```" else ChatWidget.closesMarkdownFence(marker, opening)
                    if (closesFence) break
                    codeLines.add(lines[index])
                    index++
                }
                val closed = index < lines.size
                if (closed) index++
                val body = codeLines.joinToString("\n")
                if (isCard) {
                    sawWidget = true
                    val widget = if (closed && trimmed == ChatWidget.FENCE) ChatWidget.decode(body) else null
                    if (widget != null) {
                        blocks.add(MarkdownBlock.Widget(widget))
                    } else if (closed && trimmed == ChatWidget.OPENUI_FENCE &&
                        (!validateCards || com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.result(body) != null)) {
                        blocks.add(MarkdownBlock.OpenUI(body, nextLine = index))
                    } else if (closed && trimmed == ChatWidget.OPENUI_FENCE) {
                        if (isStreaming) break
                        val legacy = com.xhyyxl.paperbutterfly.openui.OpenUIRuntime.summary(body)
                        blocks.add(if (legacy == null) MarkdownBlock.UnavailableWidget else MarkdownBlock.Paragraph(legacy))
                    } else if (closed || !isStreaming) {
                        blocks.add(MarkdownBlock.UnavailableWidget)
                    }
                } else {
                    blocks.add(MarkdownBlock.CodeBlock(body))
                }
                continue
            }

            // 标题
            val heading = headingIn(trimmed)
            if (heading != null) {
                blocks.add(MarkdownBlock.Heading(heading.first, heading.second))
                index++
                continue
            }

            // 分隔线（---、***、___，不少于 3 个）
            if (isDivider(trimmed)) {
                blocks.add(MarkdownBlock.Divider)
                index++
                continue
            }

            // 表格：当前行含 | 且下一行是分隔行
            if (index + 1 < lines.size && isTableSeparator(lines[index + 1])) {
                val headers = tableCells(line)
                index += 2
                val rows = mutableListOf<List<String>>()
                while (index < lines.size &&
                    lines[index].contains("|") &&
                    lines[index].trim().isNotEmpty()
                ) {
                    rows.add(tableCells(lines[index]))
                    index++
                }
                blocks.add(MarkdownBlock.Table(headers, rows))
                continue
            }

            // 引用
            if (trimmed.startsWith(">")) {
                val quoteText = trimmed.drop(1).trim()
                if (quoteText.isNotEmpty()) {
                    blocks.add(MarkdownBlock.Quote(quoteText))
                }
                index++
                continue
            }

            // 列表
            val firstItem = listItemIn(trimmed)
            if (firstItem != null) {
                val isOrdered = firstItem.isOrdered
                val items = mutableListOf(firstItem.text)
                index++
                while (index < lines.size) {
                    val item = listItemIn(lines[index].trim())
                    if (item == null || item.isOrdered != isOrdered) break
                    items.add(item.text)
                    index++
                }
                blocks.add(MarkdownBlock.ListBlock(isOrdered, items))
                continue
            }

            // 段落：聚合到下一个块起点
            val paragraphLines = mutableListOf(trimmed)
            index++
            while (index < lines.size && index != pendingIndex && !isBlockStart(lines, index)) {
                val nextLine = lines[index].trim()
                if (nextLine.isEmpty()) break
                paragraphLines.add(nextLine)
                index++
            }
            blocks.add(MarkdownBlock.Paragraph(paragraphLines.joinToString("\n")))
        }

        return if (sawWidget || pendingIndex >= 0) blocks else blocks.ifEmpty { listOf(MarkdownBlock.Paragraph(markdown)) }
    }

    internal data class CardProse(val text: String, val waiting: Boolean)

    internal fun proseAfterCard(markdown: String, card: MarkdownBlock.OpenUI, isStreaming: Boolean): CardProse {
        val lines = markdown.split("\n")
        var ordinaryFence: String? = null
        for (index in card.nextLine until lines.size) {
            val line = lines[index].trim()
            val fence = ordinaryFence
            if (fence != null) {
                if (ChatWidget.closesMarkdownFence(line, fence)) ordinaryFence = null
            } else {
                val pendingCardFence = isStreaming && index == lines.lastIndex && ChatWidget.isCardFencePrefix(line)
                val nextCard = line == ChatWidget.OPENUI_FENCE || line == ChatWidget.FENCE
                if (nextCard || pendingCardFence) {
                    return CardProse(lines.subList(card.nextLine, index).joinToString("\n").trim(), !nextCard)
                }
                ordinaryFence = ChatWidget.markdownFence(line)
            }
        }
        return CardProse(lines.drop(card.nextLine).joinToString("\n").trim(), isStreaming)
    }

    internal fun headingIn(line: String): Pair<Int, String>? {
        val level = line.takeWhile { it == '#' }.length
        if (level !in 1..6) return null
        val text = line.drop(level).trim()
        return if (text.isEmpty()) null else level to text
    }

    internal fun isDivider(line: String): Boolean {
        if (line.length < 3) return false
        val compact = line.replace(" ", "")
        if (compact.length < 3) return false
        val first = compact.first()
        if (first != '-' && first != '*' && first != '_') return false
        return compact.all { it == first }
    }

    internal data class ListItem(val isOrdered: Boolean, val text: String)

    internal fun listItemIn(line: String): ListItem? {
        if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")) {
            return ListItem(false, line.drop(2))
        }
        val periodIndex = line.indexOf('.')
        if (periodIndex <= 0) return null
        if (!line.substring(0, periodIndex).all { it.isDigit() }) return null
        if (periodIndex + 1 >= line.length || line[periodIndex + 1] != ' ') return null
        return ListItem(true, line.substring(periodIndex + 2))
    }

    internal fun isTableSeparator(line: String): Boolean {
        val cells = tableCells(line)
        return cells.isNotEmpty() && cells.all { cell ->
            val chars = cell.filter { !it.isWhitespace() }
            chars.contains('-') && chars.all { it == '-' || it == ':' }
        }
    }

    internal fun tableCells(line: String): List<String> {
        var content = line.trim()
        if (content.startsWith("|")) content = content.drop(1)
        if (content.endsWith("|")) content = content.dropLast(1)
        return content.split("|").map { it.trim() }
    }

    private fun isBlockStart(lines: List<String>, index: Int): Boolean {
        val line = lines[index].trim()
        if (line.isEmpty()) return true
        if (ChatWidget.markdownFence(line) != null || headingIn(line) != null || isDivider(line) ||
            line.startsWith(">") || listItemIn(line) != null
        ) {
            return true
        }
        return index + 1 < lines.size && isTableSeparator(lines[index + 1])
    }
}


internal fun galleryOrder(blocks: List<MarkdownBlock>, images: List<ChatWebImage>): Pair<List<ChatWebImage>, List<ChatWebImage>> {
    val cards = blocks.filterIsInstance<MarkdownBlock.Widget>().mapNotNull { it.spec as? ChatImageCards }
    val portraits = profilePortraits(blocks, images)
    val (remaining, inline) = ChatImageCards.galleryOrder(images - portraits.toSet(), cards)
    return remaining to inline + portraits
}

internal fun profileCard(markdown: String): ChatWidget.Profile? =
    singleProfile(MarkdownBlockParser.parse(markdown, widgetsEnabled = true))

internal fun profilePortraits(blocks: List<MarkdownBlock>, images: List<ChatWebImage>): List<ChatWebImage> {
    val profile = singleProfile(blocks) ?: return emptyList()
    return images.filter { it.portraitFor == profile.title }
}

private fun singleProfile(blocks: List<MarkdownBlock>): ChatWidget.Profile? =
    blocks.filterIsInstance<MarkdownBlock.Widget>().mapNotNull { it.spec as? ChatWidget.Profile }.singleOrNull()

internal fun displayedGalleryImages(
    markdown: String,
    images: List<ChatWebImage>,
    allowsCardMarkup: Boolean = true
): List<ChatWebImage> {
    if (images.isEmpty() || !allowsCardMarkup) return images
    val (remaining, inline) = galleryOrder(MarkdownBlockParser.parse(markdown, widgetsEnabled = true), images)
    return remaining + inline
}
