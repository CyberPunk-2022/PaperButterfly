package com.xhyyxl.paperbutterfly

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import com.xhyyxl.paperbutterfly.ui.chat.markdown.buildMarkdownAnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownBlockParserTest {

    @Test
    fun `heading levels are detected`() {
        val blocks = MarkdownBlockParser.parse("# 一级\n## 二级\n### 三级")
        assertEquals(
            listOf(
                MarkdownBlock.Heading(1, "一级"),
                MarkdownBlock.Heading(2, "二级"),
                MarkdownBlock.Heading(3, "三级")
            ),
            blocks
        )
    }

    @Test
    fun `paragraphs merge consecutive lines`() {
        val blocks = MarkdownBlockParser.parse("第一行\n第二行\n\n第三段")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("第一行\n第二行"),
                MarkdownBlock.Paragraph("第三段")
            ),
            blocks
        )
    }

    @Test
    fun `divider variants are detected without producing paragraphs`() {
        val blocks = MarkdownBlockParser.parse("上文\n\n---\n\n中段\n***\n下段\n___\n尾")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("上文"),
                MarkdownBlock.Divider,
                MarkdownBlock.Paragraph("中段"),
                MarkdownBlock.Divider,
                MarkdownBlock.Paragraph("下段"),
                MarkdownBlock.Divider,
                MarkdownBlock.Paragraph("尾")
            ),
            blocks
        )
    }

    @Test
    fun `short dashes and list items are not dividers`() {
        val blocks = MarkdownBlockParser.parse("--\n- 列表项")
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("--"),
                MarkdownBlock.ListBlock(false, listOf("列表项"))
            ),
            blocks
        )
    }

    @Test
    fun `unordered and ordered lists`() {
        val blocks = MarkdownBlockParser.parse("- 甲\n- 乙\n1. 一\n2. 二")
        assertEquals(
            listOf(
                MarkdownBlock.ListBlock(false, listOf("甲", "乙")),
                MarkdownBlock.ListBlock(true, listOf("一", "二"))
            ),
            blocks
        )
    }

    @Test
    fun `code fence keeps content verbatim`() {
        val source = "```kotlin\nval a = \"**不是粗体**\"\n```\n结束"
        val blocks = MarkdownBlockParser.parse(source)
        assertEquals(
            listOf(
                MarkdownBlock.CodeBlock("val a = \"**不是粗体**\""),
                MarkdownBlock.Paragraph("结束")
            ),
            blocks
        )
    }

    @Test
    fun `quote block strips marker`() {
        val blocks = MarkdownBlockParser.parse("> 引用内容")
        assertEquals(listOf(MarkdownBlock.Quote("引用内容")), blocks)
    }

    @Test
    fun `table with header separator`() {
        val blocks = MarkdownBlockParser.parse("| 名称 | 值 |\n| --- | --- |\n| a | 1 |\n| b | 2 |")
        assertEquals(
            listOf(
                MarkdownBlock.Table(
                    headers = listOf("名称", "值"),
                    rows = listOf(listOf("a", "1"), listOf("b", "2"))
                )
            ),
            blocks
        )
    }

    @Test
    fun `inline bold italic code and strikethrough`() {
        val annotated = buildMarkdownAnnotatedString(
            "普通 **粗体** *斜体* `代码` ~~删除~~",
            Color.Black
        )
        assertEquals("普通 粗体 斜体 代码 删除", annotated.text)

        val boldRange = annotated.spanStyles.any { range ->
            range.item.fontWeight == FontWeight.Bold &&
                annotated.text.substring(range.start, range.end) == "粗体"
        }
        assertTrue("应存在粗体 span", boldRange)
        assertEquals(4, annotated.spanStyles.size)
    }

    @Test
    fun `unclosed markers fall back to literal text`() {
        val annotated = buildMarkdownAnnotatedString("2 * 3 * 4 和 **未闭合", Color.Black)
        assertEquals("2 * 3 * 4 和 **未闭合", annotated.text)
        assertTrue(annotated.spanStyles.isEmpty())
    }
}
