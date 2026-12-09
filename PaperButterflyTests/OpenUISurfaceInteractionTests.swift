import SwiftUI
import WebKit
import XCTest

@testable import PaperButterfly

@MainActor
final class OpenUISurfaceInteractionTests: XCTestCase {
  func testChartPlotsAndEachDetailRowHaveTheirOwnRenderedStage() async throws {
    try XCTSkipIf(UIAccessibility.isReduceMotionEnabled)
    let program = #"""
      root = Col([Chart("bar", [{label:"拿铁",value:120},{label:"美式",value:86},{label:"冷萃",value:72},{label:"手冲",value:40}], "label", ["value"], "number", false, 76), Chart("line", [{label:"6月",value:4228},{label:"7月",value:4073},{label:"8月",value:4411},{label:"9月",value:4319},{label:"10月",value:4105},{label:"11月",value:3821}], "label", ["value"], "number", false, 76)])
      """#
    let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let previous = scene.windows.first { $0.isKeyWindow }
    let window = UIWindow(windowScene: scene)
    defer {
      window.isHidden = true
      previous?.makeKeyAndVisible()
    }

    var stages: [Int] = []
    var regions: [Int: CGRect] = [:]
    var presented = false
    window.rootViewController = UIHostingController(rootView: ScrollView {
      OpenUICard(program: program, fallback: "无效", animateEntrance: true,
                 onStage: { stage, bounds in
                   stages.append(stage)
                   regions[stage] = bounds
                   // Simulate the first frame arriving late under layout load.
                   if stage == 0 { Thread.sleep(forTimeInterval: 0.15) }
                 }, onPresented: { presented = true })
        .padding()
        .coordinateSpace(name: OpenUICard.transcriptCoordinateSpace)
    })
    window.makeKeyAndVisible()
    for _ in 0..<80 where !presented { try await Task.sleep(for: .milliseconds(50)) }
    XCTAssertTrue(presented)
    XCTAssertEqual(stages, Array(0...11))
    let bounds = try (0...11).map { try XCTUnwrap(regions[$0], "Missing region for stage \($0)") }
    XCTAssertTrue(zip(bounds, bounds.dropFirst()).allSatisfy { $0.maxY <= $1.minY })
    XCTAssertGreaterThan(bounds[0].height, bounds[1].height)
    XCTAssertGreaterThan(bounds[5].height, bounds[6].height)

    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
      window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
    }
    let attachment = XCTAttachment(image: image)
    attachment.name = "Bar and line charts after individual row reveals"
    attachment.lifetime = .keepAlways
    add(attachment)
  }

  func testNarrowCardsGrowToFitWarningsAndTableCells() async throws {
    let note = "以下数据来自网络流传的辽宁高中榜单及自媒体统计，多个来源的统计口径存在差异。"
    func height(_ content: String, width: CGFloat = 260) -> CGFloat {
      let view = OpenUICard(program: "root = Card([\(content)])", fallback: "无效").frame(width: width)
      return UIHostingController(rootView: view).sizeThatFits(in: CGSize(width: width, height: 600)).height
    }

    let warning = #"Text("\#(note)", "xs", "warning", "normal", false, false, false, 1)"#
    XCTAssertGreaterThan(height(warning), height(#"Text("说明", "xs", "warning")"#) + 10)
    XCTAssertGreaterThan(height(#"Caption("\#(note)", "warning")"#), height(#"Caption("说明", "warning")"#) + 10)

    let table = #"Table(["指标", "数据（2025 年民间统计口径）"], [["清北录取", "约 47 人（不同来源的统计口径存在差异）"], ["C9 高校录取", "112 人"]])"#
    let wideTable = #"Table(["甲", "乙", "丙", "丁"], [["一", "二", "三", "四"]])"#
    let scene = try XCTUnwrap(
      UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let previous = scene.windows.first { $0.isKeyWindow }
    let window = UIWindow(windowScene: scene)
    defer {
      window.isHidden = true
      previous?.makeKeyAndVisible()
    }
    window.rootViewController = UIHostingController(rootView: VStack {
      OpenUICard(program: #"root = Card([Title("升学出口"), \#(warning), \#(table)])"#, fallback: "无效")
      OpenUICard(program: "root = Card([\(wideTable)])", fallback: "无效")
    }.frame(width: 260))
    window.makeKeyAndVisible()
    try await Task.sleep(for: .milliseconds(250))

    func tables(in view: UIView) -> [UIScrollView] {
      if let scroll = view as? UIScrollView { return [scroll] }
      return view.subviews.flatMap { tables(in: $0) }
    }
    let scrolls = tables(in: window)
    XCTAssertEqual(scrolls.count, 2)
    let narrow = try XCTUnwrap(scrolls.first)
    let wide = try XCTUnwrap(scrolls.last)
    XCTAssertEqual(narrow.contentSize.width, narrow.bounds.width, accuracy: 2)
    XCTAssertGreaterThan(narrow.contentSize.height, 85)
    XCTAssertGreaterThan(wide.contentSize.width, wide.bounds.width + 50)

    let image = UIGraphicsImageRenderer(bounds: window.bounds).image { _ in
      window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
    }
    let attachment = XCTAttachment(image: image)
    attachment.name = "Narrow OpenUI card with wrapping"
    attachment.lifetime = .keepAlways
    add(attachment)
    wide.setContentOffset(CGPoint(x: wide.contentSize.width - wide.bounds.width, y: 0), animated: false)
    XCTAssertGreaterThan(wide.contentOffset.x, 50)
  }

  struct Probe: Decodable { let name, program, ready, action, after: String }
  func testPackagedViewsWriteBackAndRespond() async throws {
    let url = try XCTUnwrap(
      Bundle(for: Self.self).url(forResource: "surface-interactions", withExtension: "json"))
    let probes = try JSONDecoder().decode([Probe].self, from: Data(contentsOf: url))
    let scene = try XCTUnwrap(
      UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
    let previous = scene.windows.first { $0.isKeyWindow }
    let window = UIWindow(windowScene: scene)
    defer {
      window.isHidden = true
      previous?.makeKeyAndVisible()
    }
    func find(_ view: UIView) -> WKWebView? {
      if let web = view as? WKWebView { return web }
      for child in view.subviews { if let web = find(child) { return web } }
      return nil
    }
    func wait(_ condition: String) async -> Bool {
      let until = ContinuousClock.now.advanced(by: .seconds(10))
      repeat {
        if let web = find(window), (try? await web.evaluateJavaScript(condition) as? Bool) == true {
          return true
        }
        try? await Task.sleep(for: .milliseconds(100))
      } while ContinuousClock.now < until
      return false
    }
    for probe in probes {
      window.rootViewController = UIHostingController(
        rootView: ScrollView { OpenUICard(program: probe.program, fallback: "无效").padding() })
      window.makeKeyAndVisible()
      let ready = await wait(probe.ready)
      guard ready, let web = find(window) else {
        XCTFail(probe.name + " 未出现")
        continue
      }
      _ = try await web.evaluateJavaScript("(function(){" + probe.action + ";return true;})()")
      let changed = await wait(probe.after)
      XCTAssertTrue(changed, probe.name)
    }
  }
}
