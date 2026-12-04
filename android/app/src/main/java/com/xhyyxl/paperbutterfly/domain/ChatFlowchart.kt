package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.domain.ChatWidget.Companion.validLabel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatFlowchart(
    val title: String,
    val nodes: List<Node>,
    val edges: List<Edge>
) : ChatDashboard.Section {
    @Serializable
    data class Node(val id: String, val label: String, val kind: Kind, val detail: String? = null) {
        @Serializable
        enum class Kind(val label: String) {
            @SerialName("start") START("开始"),
            @SerialName("step") STEP("步骤"),
            @SerialName("decision") DECISION("判断"),
            @SerialName("end") END("结束")
        }
    }

    @Serializable
    data class Edge(val from: String, val to: String, val label: String? = null)

    internal fun isValid(): Boolean {
        val ids = nodes.map { it.id }.toSet()
        if (!validLabel(title) || nodes.size !in 1..16 || edges.size > 24 || ids.size != nodes.size ||
            nodes.any { !validLabel(it.id, 24) || !validLabel(it.label, 24) || (it.detail != null && !validLabel(it.detail, 180)) }
        ) return false
        val pairs = mutableSetOf<Pair<String, String>>()
        return edges.all {
            it.from in ids && it.to in ids && (it.label == null || validLabel(it.label, 16)) && pairs.add(it.from to it.to)
        }
    }

    fun nextSteps(id: String): List<String> = edges.filter { it.from == id }.mapNotNull { edge ->
        nodes.firstOrNull { it.id == edge.to }?.let { listOfNotNull(edge.label, it.label).joinToString(" → ") }
    }

    override val plainText: String
        get() = (listOf(title) + nodes.flatMap { node ->
            listOf(listOfNotNull(node.label, node.detail).joinToString(" · ")) + nextSteps(node.id).map { "  → $it" }
        }).joinToString("\n")

    data class Point(val x: Double, val y: Double)

    data class Layout(
        val width: Double,
        val height: Double,
        val nodes: List<PositionedNode>,
        val edges: List<RoutedEdge>
    ) {
        data class PositionedNode(val node: Node, val center: Point) {
            val top: Point get() = center.copy(y = center.y - NODE_HEIGHT / 2)
            val bottom: Point get() = center.copy(y = center.y + NODE_HEIGHT / 2)
        }

        data class RoutedEdge(val edge: Edge, val points: List<Point>, val labelCenter: Point, val isFeedback: Boolean)

        companion object {
            const val NODE_WIDTH = 160.0
            const val NODE_HEIGHT = 74.0
        }
    }

    fun makeLayout(): Layout {
        if (nodes.isEmpty()) return Layout(0.0, 0.0, emptyList(), emptyList())
        val outgoing = edges.indices.groupBy { edges[it].from }
        val incoming = edges.indices.groupBy { edges[it].to }

        // Ignore back edges for ranking, then route them along the outside of the chart.
        val visited = mutableSetOf<String>()
        val path = mutableSetOf<String>()
        val feedback = mutableSetOf<Int>()
        val finishingOrder = mutableListOf<String>()
        fun visit(id: String) {
            if (!visited.add(id)) return
            path.add(id)
            for (index in outgoing[id].orEmpty()) {
                val target = edges[index].to
                if (target in path) feedback.add(index) else visit(target)
            }
            path.remove(id)
            finishingOrder.add(id)
        }
        nodes.filter { it.kind == Node.Kind.START }.forEach { visit(it.id) }
        nodes.filter { it.id !in incoming }.forEach { visit(it.id) }
        nodes.forEach { visit(it.id) }

        val ranks = mutableMapOf<String, Int>()
        for (id in finishingOrder.asReversed()) {
            for (index in outgoing[id].orEmpty()) {
                if (index in feedback) continue
                val target = edges[index].to
                ranks[target] = maxOf(ranks[target] ?: 0, (ranks[id] ?: 0) + 1)
            }
        }
        val rows = nodes.groupBy { ranks[it.id] ?: 0 }
        val columnCount = rows.values.maxOf { it.size }
        val rowCount = rows.keys.max() + 1
        val horizontalGap = 32.0
        val verticalGap = 66.0
        val padding = 14.0
        val laneSpacing = 16.0
        val outsideEdges = edges.indices.filter { (ranks[edges[it].to] ?: 0) != (ranks[edges[it].from] ?: 0) + 1 }
        val lanes = outsideEdges.withIndex().associate { it.value to it.index }
        val rowWidth = columnCount * Layout.NODE_WIDTH + (columnCount - 1) * horizontalGap
        val chartHeight = rowCount * Layout.NODE_HEIGHT + (rowCount - 1) * verticalGap
        val topMargin = if (outsideEdges.isEmpty()) padding else 38.0
        val bottomMargin = if (outsideEdges.isEmpty()) padding else 44.0
        val width = rowWidth + 2 * padding + outsideEdges.size * laneSpacing
        val height = chartHeight + topMargin + bottomMargin

        val positioned = (0 until rowCount).flatMap { rank ->
            val row = rows[rank].orEmpty()
            val inset = (columnCount - row.size) * (Layout.NODE_WIDTH + horizontalGap) / 2
            row.mapIndexed { column, node ->
                val x = padding + inset + Layout.NODE_WIDTH / 2 + column * (Layout.NODE_WIDTH + horizontalGap)
                val y = topMargin + Layout.NODE_HEIGHT / 2 + rank * (Layout.NODE_HEIGHT + verticalGap)
                Layout.PositionedNode(node, Point(x, y))
            }
        }
        val byId = positioned.associateBy { it.node.id }
        val routes = edges.mapIndexedNotNull { index, edge ->
            val source = byId[edge.from] ?: return@mapIndexedNotNull null
            val target = byId[edge.to] ?: return@mapIndexedNotNull null
            val start = source.bottom
            val end = target.top
            val lane = lanes[index]
            val points: List<Point>
            val labelCenter: Point
            if (lane != null) {
                val laneX = padding + rowWidth + laneSpacing * (lane + 0.5)
                val exitY = start.y + 32
                val entryY = end.y - 22
                points = listOf(start, Point(start.x, exitY), Point(laneX, exitY), Point(laneX, entryY), Point(end.x, entryY), end)
                labelCenter = Point((start.x + laneX) / 2, exitY)
            } else {
                val siblings = outgoing[source.node.id].orEmpty()
                val offset = if (siblings.size > 1) siblings.indexOf(index) * 4.0 else 0.0
                val bendY = (start.y + end.y) / 2 - 8 + minOf(offset, 16.0)
                points = listOf(start, Point(start.x, bendY), Point(end.x, bendY), end)
                labelCenter = Point((start.x + end.x) / 2, bendY)
            }
            Layout.RoutedEdge(edge, points, labelCenter, index in feedback)
        }
        return Layout(width, height, positioned, routes)
    }
}
