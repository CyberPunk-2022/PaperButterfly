import SwiftUI
import WebKit
import XCTest

@testable import PaperButterfly

@MainActor
final class OpenUISurfaceInteractionTests: XCTestCase {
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
