import XCTest

final class ConversationSearchUITests: XCTestCase {
    @MainActor
    func testUserMessageLongPressExposesCopyAndTextSelection() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-reply-layout", "-application.language", "zh-Hans"]
        app.launch()
        let conversation = find("回复排版", in: app)
        XCTAssertTrue(conversation.waitForExistence(timeout: 8))
        conversation.tap()
        let message = find("中午好", in: app)
        XCTAssertTrue(message.waitForExistence(timeout: 5))
        XCTAssertFalse(app.buttons["选择文字"].exists)
        message.press(forDuration: 0.8)
        let select = app.buttons["选择文字"]
        XCTAssertTrue(select.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["复制"].exists)
        XCTAssertTrue(app.buttons["回溯到这里"].exists)
        select.tap()
        XCTAssertTrue(app.textViews.firstMatch.waitForExistence(timeout: 5))
        XCTAssertEqual(app.textViews.firstMatch.value as? String, "中午好")
        app.buttons["完成"].tap()
        let options = app.buttons["附件和工具"]
        XCTAssertTrue(options.isHittable)
        options.tap()
        XCTAssertTrue(app.buttons["拍照上传"].exists)
        XCTAssertTrue(app.buttons["从相册选择图片"].exists)
        app.buttons["工具"].tap()
        XCTAssertTrue(app.staticTexts["网页读取"].waitForExistence(timeout: 5))
    }

    @MainActor
    func testSearchProcessStartsCollapsed() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-process", "-application.language", "zh-Hans"]
        app.launch()
        let conversation = find("周末书展", in: app)
        XCTAssertTrue(conversation.waitForExistence(timeout: 8))
        conversation.tap()
        let button = app.buttons["找到 3 篇网页"]
        XCTAssertTrue(button.waitForExistence(timeout: 5))
        XCTAssertTrue(find("我先核对", in: app).exists)
        let query = find("书展 活动日程", in: app)
        XCTAssertFalse(query.exists)
        XCTAssertFalse(app.buttons["搜索详情"].exists)
        addScreenshot(app, "Search collapsed")
        button.tap()
        XCTAssertTrue(query.waitForExistence(timeout: 3))
        XCTAssertTrue(find("书展 场馆公告", in: app).exists)
        XCTAssertTrue(app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "1. 周末书展活动日程")).firstMatch.exists)
        addScreenshot(app, "Search expanded")
        button.tap()
        XCTAssertFalse(query.exists)
    }

    @MainActor
    func testLongSearchKeepsHeaderVisible() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-search-process", "-conversation-search-long",
                               "-application.language", "en"]
        app.launch()
        let conversation = find("周末书展", in: app)
        XCTAssertTrue(conversation.waitForExistence(timeout: 8))
        conversation.tap()
        let button = app.buttons["Found 27 pages"]
        XCTAssertTrue(button.waitForExistence(timeout: 5))
        XCTAssertFalse(find("书展 活动日程", in: app).exists)
        button.tap()
        XCTAssertTrue(find("书展 活动日程", in: app).waitForExistence(timeout: 3))
        XCTAssertTrue(button.isHittable)
        button.tap()
        XCTAssertFalse(find("书展 活动日程", in: app).exists)
    }

    @MainActor
    func testCardCitationAppearsBeforeReplyAndSearchCandidatesStayFolded() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-reply-layout", "-conversation-key-source",
                               "-application.language", "zh-Hans", "-generativeUIEnabled", "YES"]
        app.launch()
        let conversation = find("回复排版", in: app)
        XCTAssertTrue(conversation.waitForExistence(timeout: 8))
        conversation.tap()
        let source = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "官方日程表")).firstMatch
        XCTAssertTrue(source.waitForExistence(timeout: 5))
        XCTAssertLessThan(source.frame.minY, find("可以从这两件事开始。", in: app).frame.minY)
        XCTAssertFalse(find("搜索候选", in: app).exists)
        app.buttons["搜索详情"].tap()
        XCTAssertTrue(find("1. 搜索候选", in: app).waitForExistence(timeout: 5))
    }

    @MainActor
    func testPlainReplyAlignsWithCardReplyInChatHistory() {
        let app = XCUIApplication()
        app.launchArguments = ["-conversation-search-fixture", "-conversation-reply-layout", "-generativeUIEnabled", "YES"]
        app.launch()

        let conversation = find("回复排版", in: app)
        XCTAssertTrue(conversation.waitForExistence(timeout: 5))
        conversation.tap()
        let plainReply = find("欢迎回来。今天想聊些什么？", in: app)
        let cardLead = find("可以从这两件事开始。", in: app)
        XCTAssertTrue(find("今日安排", in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(plainReply.isHittable)
        XCTAssertTrue(cardLead.isHittable)
        XCTAssertEqual(plainReply.frame.minX, cardLead.frame.minX, accuracy: 1)
        XCTAssertGreaterThan(find("中午好", in: app).frame.minX, plainReply.frame.minX)
        addScreenshot(app, "Plain and card replies")
    }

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
        XCTAssertTrue(app.buttons["附件和工具"].waitForExistence(timeout: 5))
        XCTAssertTrue(oldest.isHittable)
        XCTAssertFalse(header.exists)
        app.navigationBars.buttons["BackButton"].tap()
        XCTAssertTrue(header.waitForExistence(timeout: 5))
        app.buttons["chat.search.matches.back"].tap()
        XCTAssertTrue(single.waitForExistence(timeout: 5))
        XCTAssertEqual(app.textFields["chat.search"].value as? String, "Weekly")

        single.tap()
        XCTAssertTrue(app.buttons["附件和工具"].waitForExistence(timeout: 5))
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
        XCTAssertTrue(app.buttons["附件和工具"].waitForExistence(timeout: 5))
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
