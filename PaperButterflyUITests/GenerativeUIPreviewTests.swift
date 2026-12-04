import XCTest

final class GenerativeUIPreviewTests: XCTestCase {
    @MainActor
    func testGenerativeUISettingDoesNotRestoreRetiredBudgetPreview() throws {
        let app = XCUIApplication()
        app.launch()

        let settings = app.tabBars.buttons["设置"]
        let conversations = app.tabBars.buttons["对话"]
        let toggle = app.switches["settings.generative-ui"]
        let preview = app.buttons["chat.generative-ui-preview"]

        settings.tap()
        try setPreviewEnabled(false, toggle: toggle, in: app)
        XCTAssertFalse(app.switches["在对话中生成预算卡"].exists)
        conversations.tap()
        XCTAssertFalse(preview.exists)

        settings.tap()
        try setPreviewEnabled(true, toggle: toggle, in: app)
        conversations.tap()
        XCTAssertFalse(preview.exists)
        settings.tap()
        try setPreviewEnabled(false, toggle: toggle, in: app)
        conversations.tap()
        XCTAssertFalse(preview.exists)
    }

    @MainActor
    private func setPreviewEnabled(_ enabled: Bool, toggle: XCUIElement, in app: XCUIApplication) throws {
        for _ in 0..<4 where !toggle.isHittable {
            app.swipeUp()
        }
        try XCTUnwrap(toggle.isHittable ? toggle : nil)
        let switchControl = toggle.switches.firstMatch
        let target = switchControl.exists ? switchControl : toggle
        let expectedValue = enabled ? "1" : "0"
        if target.value as? String != expectedValue {
            target.coordinate(withNormalizedOffset: CGVector(dx: 0.9, dy: 0.5)).tap()
        }
        try XCTUnwrap(target.value as? String == expectedValue ? target : nil, target.debugDescription)
    }
}
