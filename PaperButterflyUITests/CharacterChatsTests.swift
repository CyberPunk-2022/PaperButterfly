import XCTest

final class CharacterChatsTests: XCTestCase {
    @MainActor
    func testCreateAndFindRoleAfterRelaunch() {
        let app = XCUIApplication()
        app.launch()

        app.tabBars.buttons["角色"].tap()
        app.buttons["新增角色"].tap()

        let name = "Librarian " + UUID().uuidString.prefix(6)
        enter(name, in: "character.editor.name", app: app)
        enter("An explorer who keeps the night library open.", in: "character.editor.setting", app: app)
        enter("Welcome to the library.", in: "character.editor.greeting", app: app)
        enter("The silver bell rings.", in: "character.editor.scene", app: app)
        enter("Let the visitor choose.", in: "character.editor.behaviorGuidelines", app: app)
        enter("Find the map after midnight.", in: "character.editor.storyOutline", app: app)
        app.buttons["保存"].tap()
        XCTAssertTrue(app.staticTexts[name].waitForExistence(timeout: 5))

        app.terminate()
        app.launch()
        app.tabBars.buttons["角色"].tap()
        XCTAssertTrue(app.staticTexts[name].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Welcome to the library."].exists)
        app.staticTexts[name].press(forDuration: 1)
        app.buttons["编辑角色"].tap()
        let guidelines = reveal("character.editor.behaviorGuidelines", app: app)
        XCTAssertEqual(guidelines.value as? String, "Let the visitor choose.")
        let outline = reveal("character.editor.storyOutline", app: app)
        XCTAssertEqual(outline.value as? String, "Find the map after midnight.")
        app.buttons["取消"].tap()
        app.tabBars.buttons["对话"].tap()
        XCTAssertFalse(app.staticTexts[name].exists)
    }

    @MainActor
    func testLongCharacterSettingSurvivesSwitchingToOpeningLine() {
        let app = XCUIApplication()
        app.launch()
        app.tabBars.buttons["角色"].tap()
        app.buttons["新增角色"].tap()

        let text = (1...24).map { "Paragraph \($0). The library opens after sunset." }.joined(separator: "\n")
        let setting = app.descendants(matching: .any).matching(identifier: "character.editor.setting").firstMatch
        let greeting = app.descendants(matching: .any).matching(identifier: "character.editor.greeting").firstMatch
        setting.tap()
        setting.typeText(text)
        XCTAssertEqual(setting.value as? String, text)
        let editingHeight = setting.frame.height
        if !greeting.isHittable { app.swipeUp() }
        greeting.tap()
        greeting.typeText("Welcome to the library.")

        XCTAssertEqual(greeting.value as? String, "Welcome to the library.")
        XCTAssertEqual(setting.value as? String, text)
        XCTAssertEqual(setting.frame.height, editingHeight, accuracy: 2)

        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Long character setting after changing focus"
        screenshot.lifetime = .keepAlways
        add(screenshot)
        app.buttons["取消"].tap()
    }

    @MainActor
    private func enter(_ value: String, in identifier: String, app: XCUIApplication) {
        let field = reveal(identifier, app: app)
        field.tap()
        field.typeText(value)
    }

    @MainActor
    private func reveal(_ identifier: String, app: XCUIApplication) -> XCUIElement {
        let field = app.descendants(matching: .any).matching(identifier: identifier).firstMatch
        let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: app.keyboards.firstMatch.exists ? 0.55 : 0.72))
        let end = app.coordinate(withNormalizedOffset: CGVector(dx: 0.96, dy: 0.29))
        for _ in 0..<4 where !field.isHittable { start.press(forDuration: 0.05, thenDragTo: end) }
        XCTAssertTrue(field.isHittable)
        return field
    }
}
