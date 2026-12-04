import XCTest
import PaperButterflyCore

final class ChatFlowchartTests: XCTestCase {
    private let payload = #"""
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
    """#

    func testLaysOutBranchesAndRoutesRetryOutsideNodes() throws {
        guard case let .dashboard(dashboard)? = ChatWidget.decode(payload),
              case let .flowchart(flowchart) = dashboard.sections.first else {
            return XCTFail("Expected a flowchart.")
        }
        let layout = flowchart.makeLayout()
        let positions = Dictionary(uniqueKeysWithValues: layout.nodes.map { ($0.id, $0) })
        let start = try XCTUnwrap(positions["submit"])
        let decision = try XCTUnwrap(positions["check"])
        let complete = try XCTUnwrap(positions["complete"])
        let revise = try XCTUnwrap(positions["revise"])
        XCTAssertLessThan(start.center.y, decision.center.y)
        XCTAssertLessThan(decision.center.y, complete.center.y)
        XCTAssertEqual(complete.center.y, revise.center.y)
        XCTAssertLessThan(complete.center.x, revise.center.x)
        let retry = try XCTUnwrap(layout.edges.first { $0.isFeedback })
        XCTAssertEqual(retry.edge.from, "revise")
        XCTAssertEqual(retry.points.last?.y, start.top.y)
        XCTAssertGreaterThan(retry.points[2].x, revise.center.x + ChatFlowchart.Layout.nodeWidth / 2)
        XCTAssertEqual(flowchart.nextSteps(from: "check"), ["通过 → 办理完成", "退回 → 补充材料"])
        XCTAssertTrue(ChatWidget.replacingFences(in: "```widget\n\(payload)\n```").contains("重新提交 → 提交申请"))
    }

    func testRejectsMissingNodesAndDuplicateConnections() {
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: #""to":"check""#, with: #""to":"missing""#)))
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: #""id":"revise""#, with: #""id":"submit""#)))
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(
            of: #"{"from":"check","to":"revise","label":"退回"}"#,
            with: #"{"from":"check","to":"complete","label":"退回"}"#
        )))
    }
}
