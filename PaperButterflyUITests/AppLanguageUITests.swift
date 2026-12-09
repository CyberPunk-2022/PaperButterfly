import XCTest

@MainActor
final class AppLanguageUITests: XCTestCase {
    func testSettingsSwitchLanguageAndPersistItAcrossLaunches() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-language-fixture"]
        app.launch()
        let settings = app.tabBars.buttons["设置"].exists ? app.tabBars.buttons["设置"] : app.tabBars.buttons["Settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 8))
        let isChinese = settings.label == "设置"
        if isChinese {
            XCTAssertTrue(app.staticTexts["1 小时前"].waitForExistence(timeout: 6))
            XCTAssertTrue(app.staticTexts["1 天前"].exists)
        }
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
        app.tabBars.buttons["Chats"].tap()
        XCTAssertTrue(app.staticTexts["PaperButterfly"].waitForExistence(timeout: 6))
        XCTAssertTrue(app.staticTexts["1 hour ago"].exists)
        XCTAssertTrue(app.staticTexts["1 day ago"].exists)
        XCTAssertFalse(app.staticTexts["1 小时前"].exists)

        app.terminate()
        app.launch()
        XCTAssertTrue(app.tabBars.buttons["Settings"].waitForExistence(timeout: 8))
        app.tabBars.buttons["Settings"].tap()
        XCTAssertTrue(app.staticTexts["Providers & Models"].waitForExistence(timeout: 5))

        picker.tap()
        app.buttons["简体中文"].firstMatch.tap()
        XCTAssertTrue(app.staticTexts["服务商与模型"].waitForExistence(timeout: 5))
    }

    func testFirstModelSetupOpensFromChats() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-empty-store", "-application.language", "en"]
        app.launch()
        let configure = app.buttons["Set Up a Chat Model"]
        XCTAssertTrue(configure.waitForExistence(timeout: 8))
        configure.tap()
        XCTAssertTrue(app.textFields["Provider Name"].waitForExistence(timeout: 5))
        app.buttons["Cancel"].tap()
        XCTAssertTrue(configure.isHittable)
    }

    func testSavedGalleryUsesTheCurrentAppLanguage() {
        let app = XCUIApplication()
        for (language, title, otherTitle) in [("en", "Images", "图片"), ("zh-Hans", "图片", "Images")] {
            app.launchArguments = ["-conversation-search-fixture", "-conversation-gallery-language",
                                   "-application.language", language]
            app.launch()
            let chat = app.staticTexts["Gallery Language Fixture"]
            XCTAssertTrue(chat.waitForExistence(timeout: 8))
            chat.tap()
            XCTAssertTrue(app.staticTexts[title].waitForExistence(timeout: 8))
            XCTAssertFalse(app.staticTexts[otherTitle].exists)
            app.terminate()
        }
    }
}
