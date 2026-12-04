import Foundation

public struct ChatFlowchart: Decodable, Hashable, Sendable {
    public struct Node: Decodable, Hashable, Sendable, Identifiable {
        public enum Kind: String, Decodable, Hashable, Sendable {
            case start, step, decision, end

            public var label: String {
                switch self {
                case .start: "开始"
                case .step: "步骤"
                case .decision: "判断"
                case .end: "结束"
                }
            }
        }

        public let id: String
        public let label: String
        public let kind: Kind
        public let detail: String?
    }

    public struct Edge: Decodable, Hashable, Sendable {
        public let from: String
        public let to: String
        public let label: String?
    }

    public let title: String
    public let nodes: [Node]
    public let edges: [Edge]

    var isValid: Bool {
        let ids = Set(nodes.map(\.id))
        guard ChatWidget.label(title), (1...16).contains(nodes.count), edges.count <= 24, ids.count == nodes.count,
              nodes.allSatisfy({ node in
                  ChatWidget.label(node.id, max: 24) && ChatWidget.label(node.label, max: 24) &&
                      (node.detail.map { ChatWidget.label($0, max: 180) } ?? true)
              }) else { return false }
        var pairs = Set<[String]>()
        return edges.allSatisfy {
            ids.contains($0.from) && ids.contains($0.to) &&
                ($0.label.map { ChatWidget.label($0, max: 16) } ?? true) &&
                pairs.insert([$0.from, $0.to]).inserted
        }
    }

    public func nextSteps(from id: String) -> [String] {
        edges.filter { $0.from == id }.compactMap { edge in
            guard let target = nodes.first(where: { $0.id == edge.to }) else { return nil }
            return [edge.label, target.label].compactMap { $0 }.joined(separator: " → ")
        }
    }

    var plainText: String {
        let steps = nodes.flatMap { node in
            let heading = [node.label, node.detail].compactMap { $0 }.joined(separator: " · ")
            return [heading] + nextSteps(from: node.id).map { "  → " + $0 }
        }
        return ([title] + steps).joined(separator: "\n")
    }

    public struct Layout: Sendable {
        public struct PositionedNode: Sendable, Identifiable {
            public let node: Node
            public let center: CGPoint
            public var id: String { node.id }
            public var top: CGPoint { CGPoint(x: center.x, y: center.y - Layout.nodeHeight / 2) }
            public var bottom: CGPoint { CGPoint(x: center.x, y: center.y + Layout.nodeHeight / 2) }
        }

        public struct RoutedEdge: Sendable {
            public let edge: Edge
            public let points: [CGPoint]
            public let labelCenter: CGPoint
            public let isFeedback: Bool
        }

        public static let nodeWidth = 160.0
        public static let nodeHeight = 74.0
        public let size: CGSize
        public let nodes: [PositionedNode]
        public let edges: [RoutedEdge]
    }

    public func makeLayout() -> Layout {
        guard !nodes.isEmpty else { return Layout(size: CGSize(width: 0, height: 0), nodes: [], edges: []) }
        let outgoing = Dictionary(grouping: edges.indices, by: { edges[$0].from })
        let incoming = Dictionary(grouping: edges.indices, by: { edges[$0].to })

        // Ignore back edges for ranking, then route them along the outside of the chart.
        var visited = Set<String>()
        var path = Set<String>()
        var feedback = Set<Int>()
        var finishingOrder: [String] = []
        func visit(_ id: String) {
            guard visited.insert(id).inserted else { return }
            path.insert(id)
            for index in outgoing[id, default: []] {
                let target = edges[index].to
                if path.contains(target) {
                    feedback.insert(index)
                } else {
                    visit(target)
                }
            }
            path.remove(id)
            finishingOrder.append(id)
        }
        for node in nodes where node.kind == .start { visit(node.id) }
        for node in nodes where incoming[node.id] == nil { visit(node.id) }
        for node in nodes { visit(node.id) }

        var ranks: [String: Int] = [:]
        for id in finishingOrder.reversed() {
            for index in outgoing[id, default: []] where !feedback.contains(index) {
                let target = edges[index].to
                ranks[target] = max(ranks[target, default: 0], ranks[id, default: 0] + 1)
            }
        }
        let rows = Dictionary(grouping: nodes, by: { ranks[$0.id, default: 0] })
        let columnCount = rows.values.map(\.count).max() ?? 1
        let rowCount = (rows.keys.max() ?? 0) + 1
        let horizontalGap = 32.0
        let verticalGap = 66.0
        let padding = 14.0
        let laneSpacing = 16.0
        let outsideEdges = edges.indices.filter {
            ranks[edges[$0].to, default: 0] != ranks[edges[$0].from, default: 0] + 1
        }
        let lanes = Dictionary(uniqueKeysWithValues: outsideEdges.enumerated().map { ($0.element, $0.offset) })
        let rowWidth = Double(columnCount) * Layout.nodeWidth + Double(columnCount - 1) * horizontalGap
        let chartHeight = Double(rowCount) * Layout.nodeHeight + Double(rowCount - 1) * verticalGap
        let extraWidth = Double(outsideEdges.count) * laneSpacing
        let topMargin = outsideEdges.isEmpty ? padding : 38
        let bottomMargin = outsideEdges.isEmpty ? padding : 44
        let size = CGSize(width: rowWidth + 2 * padding + extraWidth, height: chartHeight + topMargin + bottomMargin)

        var positioned: [Layout.PositionedNode] = []
        for rank in 0..<rowCount {
            let row = rows[rank, default: []]
            let inset = Double(columnCount - row.count) * (Layout.nodeWidth + horizontalGap) / 2
            for (column, node) in row.enumerated() {
                let x = padding + inset + Layout.nodeWidth / 2 + Double(column) * (Layout.nodeWidth + horizontalGap)
                let y = topMargin + Layout.nodeHeight / 2 + Double(rank) * (Layout.nodeHeight + verticalGap)
                positioned.append(Layout.PositionedNode(node: node, center: CGPoint(x: x, y: y)))
            }
        }
        let byId = Dictionary(uniqueKeysWithValues: positioned.map { ($0.id, $0) })
        let routes = edges.enumerated().compactMap { index, edge -> Layout.RoutedEdge? in
            guard let source = byId[edge.from], let target = byId[edge.to] else { return nil }
            let start = source.bottom
            let end = target.top
            let points: [CGPoint]
            let labelCenter: CGPoint
            if let lane = lanes[index] {
                let laneX = padding + rowWidth + laneSpacing * (Double(lane) + 0.5)
                let exitY = start.y + 32
                let entryY = end.y - 22
                points = [start, CGPoint(x: start.x, y: exitY), CGPoint(x: laneX, y: exitY),
                          CGPoint(x: laneX, y: entryY), CGPoint(x: end.x, y: entryY), end]
                labelCenter = CGPoint(x: (start.x + laneX) / 2, y: exitY)
            } else {
                let siblings = outgoing[source.id, default: []]
                let offset = siblings.count > 1 ? Double(siblings.firstIndex(of: index) ?? 0) * 4 : 0
                let bendY = (start.y + end.y) / 2 - 8 + min(offset, 16)
                points = [start, CGPoint(x: start.x, y: bendY), CGPoint(x: end.x, y: bendY), end]
                labelCenter = CGPoint(x: (start.x + end.x) / 2, y: bendY)
            }
            return Layout.RoutedEdge(edge: edge, points: points, labelCenter: labelCenter, isFeedback: feedback.contains(index))
        }
        return Layout(size: size, nodes: positioned, edges: routes)
    }
}
