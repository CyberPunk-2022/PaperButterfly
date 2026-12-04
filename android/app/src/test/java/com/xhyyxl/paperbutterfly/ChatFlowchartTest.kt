package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ChatDashboard
import com.xhyyxl.paperbutterfly.domain.ChatFlowchart
import com.xhyyxl.paperbutterfly.domain.ChatWidget
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlock
import com.xhyyxl.paperbutterfly.ui.chat.markdown.MarkdownBlockParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFlowchartTest {
    private val payload = """
    {"version":2,"type":"dashboard","title":"申请审核流程","sections":[
      {"type":"flowchart","title":"申请审核流程","nodes":[
        {"id":"check","kind":"decision","label":"审核通过？","detail":"审核人检查材料和申请条件。"},
        {"id":"complete","kind":"end","label":"办理完成"},
        {"id":"submit","kind":"start","label":"提交申请"},
        {"id":"revise","kind":"step","label":"补充材料","detail":"按退回意见补齐材料再提交。"}
      ],"edges":[
        {"from":"submit","to":"check"},
        {"from":"check","to":"complete","label":"通过"},
        {"from":"check","to":"revise","label":"退回"},
        {"from":"revise","to":"submit","label":"重新提交"}
      ]}
    ]}
    """.trimIndent()

    @Test
    fun laysOutBranchesAndRoutesRetryOutsideNodes() {
        val dashboard = ChatWidget.decode(payload) as ChatDashboard
        val flowchart = dashboard.sections.single() as ChatFlowchart
        val layout = flowchart.makeLayout()
        val positions = layout.nodes.associateBy { it.node.id }
        val start = positions.getValue("submit")
        val decision = positions.getValue("check")
        val complete = positions.getValue("complete")
        val revise = positions.getValue("revise")
        assertTrue(start.center.y < decision.center.y)
        assertTrue(decision.center.y < complete.center.y)
        assertEquals(complete.center.y, revise.center.y, 0.0)
        assertTrue(complete.center.x < revise.center.x)
        val retry = layout.edges.single { it.isFeedback }
        assertEquals("revise", retry.edge.from)
        assertEquals(start.top, retry.points.last())
        assertTrue(retry.points[2].x > revise.center.x + ChatFlowchart.Layout.NODE_WIDTH / 2)
        assertEquals(listOf("通过 → 办理完成", "退回 → 补充材料"), flowchart.nextSteps("check"))
        val markdown = "```widget\n$payload\n```"
        assertEquals(MarkdownBlock.Widget(dashboard), MarkdownBlockParser.parse(markdown, widgetsEnabled = true).single())
        assertTrue("重新提交 → 提交申请" in ChatWidget.replacingFences(markdown))
    }

    @Test
    fun rejectsMissingNodesAndDuplicateConnections() {
        assertNull(ChatWidget.decode(payload.replace("\"to\":\"check\"", "\"to\":\"missing\"")))
        assertNull(ChatWidget.decode(payload.replace("\"id\":\"revise\"", "\"id\":\"submit\"")))
        assertNull(ChatWidget.decode(payload.replace(
            """{"from":"check","to":"revise","label":"退回"}""",
            """{"from":"check","to":"complete","label":"退回"}"""
        )))
    }
}
