import XCTest

final class ConversationSearchUITests: XCTestCase {
    @MainActor
    func testSearchBarScrollsWithConversationAndRoleLists() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-scroll"]
        app.launch()

        for tab in ["对话", "角色"] {
            if tab == "角色" { app.tabBars.buttons[tab].tap() }
            let field = app.textFields["chat.search"]
            let list = app.collectionViews["chat.search.list"]
            let fieldVisible = { field.exists && field.isHittable }
            XCTAssertTrue(field.waitForExistence(timeout: 5))
            XCTAssertTrue(list.exists)
            XCTAssertTrue(field.isHittable)
            addScreenshot(app, "\(tab)搜索框在列表顶部")

            list.swipeUp(velocity: .fast)
            XCTAssertFalse(fieldVisible())
            addScreenshot(app, "\(tab)滚动后搜索框离屏")
            for _ in 0..<4 where !fieldVisible() { list.swipeDown(velocity: .fast) }
            XCTAssertTrue(field.isHittable)

            search("Browse", in: app)
            field.typeText("\n")
            let lastResult = find(tab == "对话" ? "Browse Chat 24" : "Browse Role 24", in: app)
            XCTAssertTrue(lastResult.waitForExistence(timeout: 5))
            list.swipeUp(velocity: .fast)
            XCTAssertFalse(fieldVisible())
            for _ in 0..<4 where !fieldVisible() { list.swipeDown(velocity: .fast) }
            XCTAssertTrue(field.isHittable)
            XCTAssertEqual(field.value as? String, "Browse")
            app.buttons["清除搜索"].tap()
        }
    }

    @MainActor
    func testOpensIndividualMatchesAndReturnsToTheOriginalSearch() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-multiple-matches"]
        app.launch()
        search("Weekly", in: app)

        let multiple = find("发布计划", in: app)
        let single = find("个人备忘", in: app)
        XCTAssertTrue(multiple.waitForExistence(timeout: 8))
        XCTAssertTrue(single.waitForExistence(timeout: 5))
        XCTAssertLessThan(multiple.frame.minY, single.frame.minY)
        XCTAssertTrue(find("周五 Weekly 确认发布安排", in: app).isHittable)
        XCTAssertTrue(find("下次 Weekly 带上笔记", in: app).isHittable)
        XCTAssertTrue(find("共 3 条相关聊天记录", in: app).isHittable)
        XCTAssertEqual(app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", "条相关聊天记录")).count, 1)
        XCTAssertFalse(find("较早的 Weekly 议题", in: app).exists)
        addScreenshot(app, "Search grouped and single matches")

        multiple.tap()
        let latest = find("周五 Weekly 确认发布安排", in: app)
        let middle = find("较早的 Weekly 议题", in: app)
        let oldest = find("最早的 Weekly 记录，Weekly 出现两次", in: app)
        let header = find("相关聊天记录", in: app)
        let scope = app.descendants(matching: .any)["chat.search.matches.scope"]
        let conversation = app.buttons["chat.search.matches.conversation"]
        XCTAssertTrue(header.waitForExistence(timeout: 5))
        XCTAssertTrue(oldest.waitForExistence(timeout: 5))
        XCTAssertTrue(scope.isHittable)
        XCTAssertTrue(scope.label.contains("发布计划"))
        XCTAssertTrue(scope.label.contains("Weekly"))
        XCTAssertTrue(conversation.isHittable)
        XCTAssertTrue(app.buttons["取消"].isHittable)
        XCTAssertLessThan(scope.frame.midY, conversation.frame.midY)
        XCTAssertLessThan(conversation.frame.midY, header.frame.midY)
        XCTAssertLessThan(header.frame.midY, latest.frame.midY)
        XCTAssertTrue(latest.isHittable)
        XCTAssertTrue(middle.isHittable)
        XCTAssertLessThan(latest.frame.minY, middle.frame.minY)
        XCTAssertLessThan(middle.frame.minY, oldest.frame.minY)
        XCTAssertFalse(find("下次 Weekly 带上笔记", in: app).exists)
        addScreenshot(app, "Search matches in a conversation")

        oldest.tap()
        XCTAssertTrue(app.buttons["拍照上传"].waitForExistence(timeout: 5))
        XCTAssertTrue(oldest.isHittable)
        XCTAssertFalse(header.exists)
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(header.waitForExistence(timeout: 5))
        app.buttons["chat.search.matches.back"].tap()
        XCTAssertTrue(single.waitForExistence(timeout: 5))
        XCTAssertEqual(app.textFields["chat.search"].value as? String, "Weekly")

        single.tap()
        XCTAssertTrue(app.buttons["拍照上传"].waitForExistence(timeout: 5))
        XCTAssertTrue(find("下次 Weekly 带上笔记", in: app).isHittable)
        XCTAssertFalse(header.exists)
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(multiple.waitForExistence(timeout: 5))
        multiple.tap()
        XCTAssertTrue(header.waitForExistence(timeout: 5))
        app.buttons["取消"].tap()
        XCTAssertTrue(app.textFields["chat.search"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.textFields["chat.search"].value as? String, "搜索")
    }

    @MainActor
    func testOpensAMatchInTheRolesOlderConversation() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-multiple-matches"]
        app.launch()
        app.tabBars.buttons["角色"].tap()
        search("Weekly", in: app)
        let count = find("共 2 条相关聊天记录", in: app)
        XCTAssertTrue(count.waitForExistence(timeout: 8))
        count.tap()

        let older = find("在上一次 Weekly 决定了标题", in: app)
        XCTAssertTrue(older.waitForExistence(timeout: 5))
        XCTAssertTrue(find("对一下今天的 Weekly", in: app).isHittable)
        XCTAssertFalse(find("Weekly 开场白不参与搜索", in: app).exists)
        XCTAssertFalse(find("周五 Weekly 确认发布安排", in: app).exists)
        addScreenshot(app, "Search matches in role history")
        older.tap()
        XCTAssertTrue(app.buttons["拍照上传"].waitForExistence(timeout: 5))
        XCTAssertTrue(older.isHittable)
        XCTAssertFalse(find("对一下今天的 Weekly", in: app).exists)
    }

    @MainActor
    func testOpenHistoricalSearchResultsFromBothTabs() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture"]
        app.launch()

        let search = app.textFields["chat.search"]
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("lyonoption")
        let cardResult = find("Card Search Fixture", in: app)
        XCTAssertTrue(cardResult.waitForExistence(timeout: 8))
        addScreenshot(app, "Search card option")
        cardResult.tap()
        XCTAssertTrue(find("CARDBODY", in: app).waitForExistence(timeout: 8))
        XCTAssertTrue(find("CARDBODY", in: app).isHittable)

        app.tabBars.buttons["角色"].tap()
        let roleSearch = app.textFields["chat.search"]
        XCTAssertTrue(roleSearch.waitForExistence(timeout: 5))
        XCTAssertEqual(roleSearch.value as? String, "搜索")
        roleSearch.tap()
        roleSearch.typeText("ROLEBODY")
        let roleResult = find("Role Search Fixture", in: app)
        XCTAssertTrue(roleResult.waitForExistence(timeout: 8))
        addScreenshot(app, "Search role history")
        roleResult.tap()
        XCTAssertTrue(find("ROLEBODY", in: app).waitForExistence(timeout: 8))
        XCTAssertTrue(find("ROLEBODY", in: app).isHittable)
    }

    @MainActor
    func testDeletingAFilteredRowKeepsTheFirstUnfilteredConversation() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture"]
        app.launch()

        let search = app.textFields["chat.search"]
        XCTAssertTrue(search.waitForExistence(timeout: 5))
        search.tap()
        search.typeText("lyonoption")
        let result = find("Card Search Fixture", in: app)
        XCTAssertTrue(result.waitForExistence(timeout: 8))
        result.swipeLeft(velocity: .slow)
        let delete = app.buttons["删除"]
        if delete.exists { delete.tap() }
        XCTAssertTrue(find("没有找到相关对话", in: app).waitForExistence(timeout: 8))
        app.buttons["清除搜索"].tap()
        XCTAssertTrue(find("Unrelated Search Fixture", in: app).waitForExistence(timeout: 5))
        XCTAssertFalse(result.exists)
    }

    @MainActor
    func testSearchTargetDeletedBeforeOpeningShowsEmptyChat() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-empty-target"]
        app.launch()
        search("lyonoption", in: app)
        let result = find("Card Search Fixture", in: app)
        XCTAssertTrue(result.waitForExistence(timeout: 8))
        result.tap()
        XCTAssertTrue(find("开始对话", in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(app.textViews.firstMatch.exists || app.textFields["发消息…"].exists)
        addScreenshot(app, "Search target deleted before opening")
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(find("没有找到相关对话", in: app).waitForExistence(timeout: 8))
    }

    @MainActor
    func testDeletedSearchTargetWithRemainingMessagesFallsBackToLatest() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-remove-only-target"]
        app.launch()
        search("lyonoption", in: app)
        let result = find("Card Search Fixture", in: app)
        XCTAssertTrue(result.waitForExistence(timeout: 8))
        result.tap()
        let latest = find("Later message 30", in: app)
        XCTAssertTrue(latest.waitForExistence(timeout: 5))
        XCTAssertTrue(latest.isHittable)
        XCTAssertFalse(find("CARDBODY", in: app).exists)
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(find("没有找到相关对话", in: app).waitForExistence(timeout: 8))
    }

    @MainActor
    func testReturningBeforePositioningKeepsTheNextResultIndependent() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-delay-conversation-search-position"]
        app.launch()
        search("lyonoption", in: app)
        let result = find("Card Search Fixture", in: app)
        XCTAssertTrue(result.waitForExistence(timeout: 8))
        result.tap()
        let back = app.navigationBars.buttons["BackButton"]
        XCTAssertTrue(back.waitForExistence(timeout: 3))
        XCTAssertFalse(find("CARDBODY", in: app).isHittable)
        back.tap()
        XCTAssertTrue(result.waitForExistence(timeout: 5))

        app.tabBars.buttons["角色"].tap()
        search("ROLEBODY", in: app)
        let role = find("Role Search Fixture", in: app)
        XCTAssertTrue(role.waitForExistence(timeout: 8))
        role.tap()
        XCTAssertTrue(find("ROLEBODY", in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(find("ROLEBODY", in: app).isHittable)
        XCTAssertFalse(find("CARDBODY", in: app).exists)
        addScreenshot(app, "Next search result after cancelling previous position")
    }

    @MainActor
    func testColdHTMLSearchUsesRenderedTextAndExcludesScriptAndHiddenText() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-html"]
        app.launch()
        search("DYNAMICWEBRESULT", in: app)
        let result = find("Dynamic Web Card Fixture", in: app)
        XCTAssertTrue(result.waitForExistence(timeout: 10))
        XCTAssertTrue(find("DYNAMICWEBRESULT", in: app).exists)
        addScreenshot(app, "Cold history search for dynamic web text")
        for excluded in ["SOURCECODEONLY", "HIDDENSTYLEONLY"] {
            app.buttons["清除搜索"].tap()
            search(excluded, in: app)
            XCTAssertTrue(find("没有找到相关对话", in: app).waitForExistence(timeout: 8), excluded)
        }
        app.buttons["清除搜索"].tap()
        search("DYNAMICWEBRESULT", in: app)
        XCTAssertTrue(result.waitForExistence(timeout: 8))
        result.tap()
        XCTAssertTrue(find("WEBANCHOR", in: app).waitForExistence(timeout: 5))
    }

    @MainActor
    private func search(_ text: String, in app: XCUIApplication) {
        let field = app.textFields["chat.search"]
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText(text)
    }

    @MainActor
    private func find(_ text: String, in app: XCUIApplication) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    @MainActor
    private func addScreenshot(_ app: XCUIApplication, _ name: String) {
        let screenshot = XCTAttachment(screenshot: app.screenshot())
        screenshot.name = name
        screenshot.lifetime = .keepAlways
        add(screenshot)
    }
}
