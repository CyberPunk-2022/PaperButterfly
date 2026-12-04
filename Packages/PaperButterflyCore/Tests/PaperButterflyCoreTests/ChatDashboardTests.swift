import XCTest
import PaperButterflyCore

final class ChatDashboardTests: XCTestCase {
    private let payload = #"""
    {"version":2,"type":"dashboard","title":"API 运营看板","sections":[
      {"type":"metrics","title":"使用概况","items":[{"label":"总调用量","value":"260","detail":"两天合计"},{"label":"成功率","value":"99.9%"}]},
      {"type":"trend","title":"调用量走势","unit":"次","labels":["周一","周二"],"series":[{"name":"模型 A","values":[120,140]}]},
      {"type":"tabs","title":"交互工具","tabs":[{"label":"预算","sections":[{"type":"calculator","title":"成本估算","inputs":[{"id":"count","label":"调用次数","value":10,"min":1},{"id":"rate","label":"单次费用","value":2,"min":1,"max":5,"step":1}],"outputs":[{"label":"总费用","unit":"元","expr":{"op":"mul","args":["rate","count"]}}]}]},{"label":"参数","sections":[{"type":"form","title":"生成参数","fields":[{"id":"prompt","label":"提示词","kind":"text","value":"","required":true},{"id":"count","label":"生成数量","kind":"number","value":"4"},{"id":"size","label":"规格","kind":"select","value":"2k","options":[{"label":"标准 2K","value":"2k"},{"label":"超清 4K","value":"4k"}]},{"id":"enhance","label":"增强效果","kind":"toggle","value":"false"}]}]}]}
    ]}
    """#

    func testCompositeSectionsAndSliderInsideTabs() throws {
        guard case let .dashboard(dashboard)? = ChatWidget.decode(payload),
              case let .metrics(metrics) = dashboard.sections[0],
              case let .trend(trend) = dashboard.sections[1],
              case let .tabs(tabs) = dashboard.sections[2],
              case let .calculator(calculator) = tabs.tabs[0].sections[0] else {
            return XCTFail("Expected a dashboard with metrics, a trend and a tabbed calculator.")
        }
        XCTAssertEqual(metrics.items[1].value, "99.9%")
        XCTAssertEqual(trend.bounds, 120...140)
        let slider = calculator.inputs[1]
        XCTAssertEqual(slider.sliderSteps, 4)
        XCTAssertEqual(slider.sliderPosition(for: slider.value), 1)
        let rate = try XCTUnwrap(slider.sliderValue(at: 3))
        XCTAssertEqual(calculator.outputs[0].expr.evaluate(using: ["count": 10, "rate": rate]), 40)
        let copied = ChatWidget.replacingFences(in: "正文\n```widget\n\(payload)\n```")
        XCTAssertTrue(copied.contains("周二 · 模型 A 140 次"))
        XCTAssertTrue(copied.contains("总费用 20 元"))
    }

    func testFormExportsTypedValuesAndRejectsIncompleteOrInvalidInput() throws {
        guard case let .dashboard(dashboard)? = ChatWidget.decode(payload),
              case let .tabs(tabs) = dashboard.sections[2],
              case let .form(form) = tabs.tabs[1].sections[0] else {
            return XCTFail("Expected a form.")
        }
        XCTAssertNil(form.configurationJSON(using: form.initialValues))
        XCTAssertNil(form.configurationJSON(using: ["prompt": "Example", "size": "8k"]))
        XCTAssertNil(form.configurationJSON(using: ["prompt": "Example", "count": "NaN"]))
        let output = try XCTUnwrap(form.configurationJSON(using: ["prompt": "Example", "enhance": "true"]))
        let object = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(output.utf8)) as? [String: Any])
        XCTAssertEqual(object["count"] as? Int, 4)
        XCTAssertEqual(object["enhance"] as? Bool, true)
        XCTAssertEqual(object["size"] as? String, "2k")
    }

    func testInvalidSectionsAreRejected() {
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: "[120,140]", with: "[120]")))
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: #""step":1"#, with: #""step":0.3"#)))
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: #""type":"form""#, with: #""type":"tabs""#)))
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: #""label":"参数""#, with: #""label":"预算""#)))
    }
}
