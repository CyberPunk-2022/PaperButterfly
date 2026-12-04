package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ChatDashboard
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDashboardTest {
    private val payload = """
    {"version":2,"type":"dashboard","title":"API 运营看板","sections":[
      {"type":"metrics","title":"使用概况","items":[{"label":"总调用量","value":"260","detail":"两天合计"},{"label":"成功率","value":"99.9%"}]},
      {"type":"trend","title":"调用量走势","unit":"次","labels":["周一","周二"],"series":[{"name":"模型 A","values":[120,140]}]},
      {"type":"tabs","title":"交互工具","tabs":[{"label":"预算","sections":[{"type":"calculator","title":"成本估算","inputs":[{"id":"count","label":"调用次数","value":10,"min":1},{"id":"rate","label":"单次费用","value":2,"min":1,"max":5,"step":1}],"outputs":[{"label":"总费用","unit":"元","expr":{"op":"mul","args":["rate","count"]}}]}]},{"label":"参数","sections":[{"type":"form","title":"生成参数","fields":[{"id":"prompt","label":"提示词","kind":"text","value":"","required":true},{"id":"count","label":"生成数量","kind":"number","value":"4"},{"id":"size","label":"规格","kind":"select","value":"2k","options":[{"label":"标准 2K","value":"2k"},{"label":"超清 4K","value":"4k"}]},{"id":"enhance","label":"增强效果","kind":"toggle","value":"false"}]}]}]}
    ]}
    """.trimIndent()

    @Test
    fun rendersCompositeSectionsAndEvaluatesSliderInTabs() {
        val widget = ChatWidget.decode(payload) as ChatDashboard
        val metrics = widget.sections[0] as ChatDashboard.Metrics
        val trend = widget.sections[1] as ChatDashboard.Trend
        val tabs = widget.sections[2] as ChatDashboard.Tabs
        val calculator = (tabs.tabs[0].sections[0] as ChatDashboard.Section.Card).widget as ChatWidget.Calculator
        assertEquals("99.9%", metrics.items[1].value)
        assertEquals(120.0, trend.bounds.start, 0.0)
        assertEquals(140.0, trend.bounds.endInclusive, 0.0)
        val slider = calculator.inputs[1]
        assertEquals(4, slider.sliderSteps)
        assertEquals(1.0, slider.sliderPosition(slider.value))
        val rate = slider.sliderValue(3.0)!!
        assertEquals(40.0, calculator.outputs[0].expression.evaluate(mapOf("count" to 10.0, "rate" to rate)))

        val markdown = "正文\n```widget\n$payload\n```"
        assertEquals(MarkdownBlock.Widget(widget), MarkdownBlockParser.parse(markdown, widgetsEnabled = true)[1])
        val copied = ChatWidget.replacingFences(markdown)
        assertTrue("周二 · 模型 A 140 次" in copied)
        assertTrue("总费用 20 元" in copied)
    }

    @Test
    fun exportsTypedValuesAndRejectsIncompleteOrInvalidFormData() {
        val widget = ChatWidget.decode(payload) as ChatDashboard
        val form = (widget.sections[2] as ChatDashboard.Tabs).tabs[1].sections[0] as ChatDashboard.Form
        assertNull(form.configurationJson(form.initialValues))
        assertNull(form.configurationJson(mapOf("prompt" to "Example", "size" to "8k")))
        assertNull(form.configurationJson(mapOf("prompt" to "Example", "count" to "NaN")))
        val output = form.configurationJson(mapOf("prompt" to "Example", "enhance" to "true"))!!
        val obj = Json.parseToJsonElement(output).jsonObject
        assertEquals(4, obj.getValue("count").jsonPrimitive.int)
        assertTrue(obj.getValue("enhance").jsonPrimitive.boolean)
        assertEquals("2k", obj.getValue("size").jsonPrimitive.content)
    }

    @Test
    fun rejectsInvalidSections() {
        assertNull(ChatWidget.decode(payload.replace("[120,140]", "[120]")))
        assertNull(ChatWidget.decode(payload.replace("\"step\":1", "\"step\":0.3")))
        assertNull(ChatWidget.decode(payload.replace("\"type\":\"form\"", "\"type\":\"tabs\"")))
        assertNull(ChatWidget.decode(payload.replace("\"label\":\"参数\"", "\"label\":\"预算\"")))
    }
}
