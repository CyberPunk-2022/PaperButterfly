package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWidgetTest {
    private val comparison = """
        {"version":1,"type":"comparison_chart","title":"费用对比","unit":"元","series":["甲","乙"],"groups":[{"label":"100 件","values":[44,23]}]}
    """.trimIndent()

    private val calculator = """
        {"version":1,"type":"calculator","title":"费用估算","inputs":[{"id":"count","label":"数量","value":10,"min":1,"max":100},{"id":"rate","label":"规格","value":2,"options":[{"label":"标准","value":2},{"label":"加急","value":3}]}],"outputs":[{"label":"总价","expr":{"op":"add","args":[5,{"op":"mul","args":["count","rate"]}]}},{"label":"除零","expr":{"op":"div","args":[1,0]}}]}
    """.trimIndent()

    @Test
    fun evaluatesEditedNumericAndChoiceInputs() {
        val widget = ChatWidget.decode(calculator) as ChatWidget.Calculator
        assertEquals(25.0, widget.outputs[0].expression.evaluate(mapOf("count" to 10.0, "rate" to 2.0)))
        assertEquals(65.0, widget.outputs[0].expression.evaluate(mapOf("count" to 20.0, "rate" to 3.0)))
        assertFalse(widget.inputs[0].accepts(101.0))
        assertNull(widget.outputs[1].expression.evaluate(emptyMap()))
    }

    @Test
    fun rejectsInvalidModelData() {
        assertNull(ChatWidget.decode(calculator.replace("\"mul\"", "\"eval\"")))
        assertNull(ChatWidget.decode(calculator.replace("\"count\",\"rate\"", "\"missing\",\"rate\"")))
        assertNull(ChatWidget.decode(comparison.replace("[44,23]", "[44]")))
        assertNull(ChatWidget.decode(comparison.replace("[44,23]", "[-44,23]")))
        assertNull(ChatWidget.decode("字".repeat(4_001) + comparison))
    }

    @Test
    fun assistantCardFencesHideEveryStreamingPrefix() {
        for ((opener, body) in listOf(ChatWidget.FENCE to comparison, ChatWidget.OPENUI_FENCE to "root = Col([])")) {
            val source = "前文\n$opener\n$body\n```"
            val before = MarkdownBlock.Paragraph("前文")
            for (end in "前文\n".length until source.length) {
                val prefix = source.take(end)
                assertEquals(prefix, listOf(before), MarkdownBlockParser.parse(prefix, widgetsEnabled = true, isStreaming = true))
                assertEquals(prefix, "前文", ChatWidget.replacingFences(prefix, isStreaming = true).trim())
            }
            val card = if (opener == ChatWidget.FENCE) MarkdownBlock.Widget(ChatWidget.decode(comparison)!!) else MarkdownBlock.UnavailableWidget
            val completed = listOf(before, card, MarkdownBlock.Paragraph("尾段"))
            assertEquals(if (opener == ChatWidget.OPENUI_FENCE) listOf(before) else completed,
                MarkdownBlockParser.parse(source + "\n尾段", widgetsEnabled = true, isStreaming = true))
            assertEquals(completed, MarkdownBlockParser.parse(source + "\n尾段", widgetsEnabled = true))
            assertEquals(MarkdownBlock.CodeBlock(body), MarkdownBlockParser.parse(source).last())
            assertEquals(listOf(MarkdownBlock.UnavailableWidget), MarkdownBlockParser.parse("$opener\n$body", widgetsEnabled = true))
            for (outer in listOf("````", "~~~")) {
                val example = "${outer}markdown\n$source\n$outer"
                assertEquals(listOf(MarkdownBlock.CodeBlock(source)), MarkdownBlockParser.parse(example, widgetsEnabled = true))
                assertEquals(example, ChatWidget.replacingFences(example))
            }
        }
    }

    @Test
    fun widgetAppearsAfterItsFenceClosesAndPreservesSurroundingText() {
        val partial = "```widget\n$comparison"
        assertTrue(MarkdownBlockParser.parse(partial, widgetsEnabled = true, isStreaming = true).isEmpty())
        assertEquals(
            listOf(MarkdownBlock.UnavailableWidget),
            MarkdownBlockParser.parse(partial, widgetsEnabled = true)
        )
        val markdown = "正文\n$partial\n```\n尾段"
        assertEquals(
            listOf(MarkdownBlock.Paragraph("正文"), MarkdownBlock.Widget(ChatWidget.decode(comparison)!!), MarkdownBlock.Paragraph("尾段")),
            MarkdownBlockParser.parse(markdown, widgetsEnabled = true)
        )
        assertTrue(MarkdownBlockParser.parse(markdown)[1] is MarkdownBlock.CodeBlock)
        assertEquals("正文\n费用对比\n100 件 · 甲 44 元 · 乙 23 元\n尾段", ChatWidget.replacingFences(markdown))
    }
}
