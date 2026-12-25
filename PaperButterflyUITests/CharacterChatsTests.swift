import XCTest

final class CharacterChatsTests: XCTestCase {
    @MainActor
    func testDraftReviewAndDirectCreate() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-character-draft-fixture", "-application.language", "zh-Hans"]
        func capture(_ name: String) {
            let image = XCTAttachment(screenshot: app.screenshot())
            image.name = name
            image.lifetime = .keepAlways
            add(image)
        }
        for review in [true, false] {
            app.launch()
            let chat = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "深夜书店")).firstMatch
            XCTAssertTrue(chat.waitForExistence(timeout: 5))
            chat.tap()
            let preview = app.buttons["character.draft.preview"]
            XCTAssertTrue(preview.waitForExistence(timeout: 5))
            if review {
                capture("ios-draft")
                preview.tap()
                let name = app.textFields["character.editor.name"]
                XCTAssertTrue(name.waitForExistence(timeout: 4))
                XCTAssertEqual(name.value as? String, "林晚")
                capture("ios-edit")
                let setting = app.textViews["character.editor.setting"]
                XCTAssertTrue((setting.value as? String)?.contains("旧城区") == true)
                setting.tap()
                setting.typeText("A")
                app.buttons["创建角色"].firstMatch.tap()
            } else {
                preview.tap()
                app.buttons["取消"].firstMatch.tap()
                app.buttons["character.draft.create"].tap()
            }
            let receipt = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "已创建，可在")).firstMatch
            XCTAssertTrue(receipt.waitForExistence(timeout: 5))
            XCTAssertFalse(preview.exists)
            app.tabBars.buttons["角色"].tap()
            let role = app.staticTexts["林晚"].firstMatch
            XCTAssertTrue(role.waitForExistence(timeout: 5))
            role.tap()
            app.buttons["编辑角色"].tap()
            let savedSetting = app.textViews["character.editor.setting"]
            XCTAssertTrue(savedSetting.waitForExistence(timeout: 4))
            XCTAssertEqual((savedSetting.value as? String)?.contains("A"), review)
            app.terminate()
        }
    }

    @MainActor
    func testPhotoBackgroundBubbles() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-character-backdrop-fixture", "-application.language", "zh-Hans"]
        app.launch()
        app.tabBars.buttons["角色"].tap()
        app.staticTexts["图书管理员"].firstMatch.tap()
        for text in ["欢迎回来。上次借的那本书看完了吗？", "看完了，还有类似的书吗？", "有。我给你留了两本，放在窗边的书架上。"] {
            XCTAssertTrue(app.staticTexts[text].waitForExistence(timeout: 5))
        }
        let shot = XCTAttachment(screenshot: app.screenshot())
        shot.name = "Character background"
        shot.lifetime = .keepAlways
        add(shot)
    }

    @MainActor
    func testExistingChatRestoresMissingOpeningBeforeSavedMessages() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-character-opening-repair-fixture", "-application.language", "zh-Hans"]
        app.launch()
        app.tabBars.buttons["角色"].tap()

        let role = app.staticTexts["Role Search Fixture"]
        XCTAssertTrue(role.waitForExistence(timeout: 5))
        for attempt in 0..<2 {
            role.tap()
            let greeting = app.staticTexts["GREETINGONLY"]
            let question = app.staticTexts["ROLEBODY"]
            let reply = app.staticTexts["SAVEDREPLY"]
            XCTAssertTrue(reply.waitForExistence(timeout: 5))
            XCTAssertTrue(greeting.isHittable)
            XCTAssertTrue(question.isHittable)
            XCTAssertLessThan(greeting.frame.minY, question.frame.minY)
            XCTAssertLessThan(question.frame.minY, reply.frame.minY)
            XCTAssertEqual(app.staticTexts.matching(identifier: "GREETINGONLY").count, 1)
            if attempt == 0 { app.navigationBars.buttons.element(boundBy: 0).tap() }
        }
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = "Reopened character chat with restored opening"
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }

    @MainActor
    func testEditAndRewindOpeningInExistingChat() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-character-opening-repair-fixture", "-application.language", "zh-Hans"]
        app.launch()
        app.tabBars.buttons["角色"].tap()
        let role = app.staticTexts["Role Search Fixture"].firstMatch
        role.tap()
        XCTAssertTrue(app.staticTexts["SAVEDREPLY"].waitForExistence(timeout: 5))
        app.buttons["编辑角色"].tap()
        enter("UPDATED", in: "character.editor.greeting", app: app)
        app.buttons["保存"].tap()
        let greeting = app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "UPDATED")).firstMatch
        XCTAssertTrue(app.staticTexts["SAVEDREPLY"].waitForExistence(timeout: 5))
        XCTAssertTrue(greeting.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["GREETINGONLY"].exists)
        XCTAssertTrue(app.staticTexts["ROLEBODY"].isHittable)
        let rewind = app.buttons.matching(identifier: "回溯到这条消息").firstMatch
        rewind.tap()
        let confirm = app.buttons["回溯到这里"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 3))
        confirm.tap()
        XCTAssertTrue(app.staticTexts["SAVEDREPLY"].waitForNonExistence(timeout: 5))
        XCTAssertTrue(greeting.isHittable)
        XCTAssertFalse(rewind.exists)
        let draft = app.descendants(matching: .any).matching(NSPredicate(format: "value == %@", "ROLEBODY")).firstMatch
        XCTAssertTrue(draft.waitForExistence(timeout: 3))
        XCTAssertFalse(app.alerts.firstMatch.exists)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        role.tap()
        XCTAssertTrue(greeting.waitForExistence(timeout: 5))
        XCTAssertFalse(app.staticTexts["SAVEDREPLY"].exists)
        XCTAssertFalse(rewind.exists)
    }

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
