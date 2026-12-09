import XCTest

@MainActor
final class AppLanguageUITests: XCTestCase {
    func testSettingsSwitchLanguageAndPersistItAcrossLaunches() {
        let app = XCUIApplication()
        app.launch()
        let settings = app.tabBars.buttons["设置"].exists ? app.tabBars.buttons["设置"] : app.tabBars.buttons["Settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 8))
        settings.tap()
        let picker = app.descendants(matching: .any)["settings.language"].firstMatch
        XCTAssertTrue(picker.waitForExistence(timeout: 5))
        picker.tap()
        app.buttons["English"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["Providers & Models"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.tabBars.buttons["Chats"].exists)
        XCTAssertTrue(app.tabBars.buttons["Characters"].exists)
        app.buttons["Add Provider"].firstMatch.tap()
        XCTAssertTrue(app.textFields["Provider Name"].waitForExistence(timeout: 5))
        app.buttons["Cancel"].firstMatch.tap()

        app.terminate()
        app.launch()
        XCTAssertTrue(app.tabBars.buttons["Settings"].waitForExistence(timeout: 8))
        app.tabBars.buttons["Settings"].tap()
        XCTAssertTrue(app.staticTexts["Providers & Models"].waitForExistence(timeout: 5))

        picker.tap()
        app.buttons["简体中文"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["服务商与模型"].waitForExistence(timeout: 5))
    }
}
