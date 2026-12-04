import XCTest
import PaperButterflyCore

final class ChatWidgetTests: XCTestCase {
    private let comparison = """
    {"version":1,"type":"comparison_chart","title":"费用对比","unit":"元","series":["甲","乙"],"groups":[{"label":"100 件","values":[44,23]}]}
    """

    private let calculator = """
    {"version":1,"type":"calculator","title":"费用估算","inputs":[{"id":"count","label":"数量","value":10,"min":1,"max":100},{"id":"rate","label":"规格","value":2,"options":[{"label":"标准","value":2},{"label":"加急","value":3}]}],"outputs":[{"label":"总价","expr":{"op":"add","args":[5,{"op":"mul","args":["count","rate"]}]}},{"label":"除零","expr":{"op":"div","args":[1,0]}}]}
    """

    func testCalculatesFromEditedInputsAndHandlesDivisionByZero() throws {
        guard case let .calculator(widget)? = ChatWidget.decode(calculator) else {
            return XCTFail("Expected a calculator.")
        }
        XCTAssertEqual(widget.outputs[0].expr.evaluate(using: widget.initialValues), 25)
        XCTAssertEqual(widget.outputs[0].expr.evaluate(using: ["count": 20, "rate": 3]), 65)
        XCTAssertFalse(widget.inputs[0].accepts(101))
        XCTAssertNil(widget.outputs[1].expr.evaluate(using: widget.initialValues))
    }

    func testRejectsInvalidModelData() {
        XCTAssertNil(ChatWidget.decode(calculator.replacingOccurrences(of: "\"mul\"", with: "\"eval\"")))
        XCTAssertNil(ChatWidget.decode(calculator.replacingOccurrences(of: "\"count\",\"rate\"", with: "\"missing\",\"rate\"")))
        XCTAssertNil(ChatWidget.decode(comparison.replacingOccurrences(of: "[44,23]", with: "[44]")))
        XCTAssertNil(ChatWidget.decode(comparison.replacingOccurrences(of: "[44,23]", with: "[-44,23]")))
        XCTAssertNil(ChatWidget.decode(String(repeating: "字", count: 4_001) + comparison))
    }

    func testCopiedMessageUsesReadableWidgetSnapshotAndKeepsMarkdown() {
        let markdown = "正文\n```widget\n\(comparison)\n```\n```swift\nlet n = 1\n```\n尾段"
        XCTAssertEqual(
            ChatWidget.replacingFences(in: markdown),
            "正文\n费用对比\n100 件 · 甲 44 元 · 乙 23 元\n```swift\nlet n = 1\n```\n尾段"
        )
        XCTAssertEqual(ChatWidget.replacingFences(in: "```widget\n{"), ChatWidget.unavailableText)
    }
}
