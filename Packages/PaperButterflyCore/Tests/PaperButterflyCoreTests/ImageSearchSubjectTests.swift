import XCTest
@testable import PaperButterflyCore

final class ImageSearchSubjectTests: XCTestCase {
    @MainActor
    func testAskingToDisplayImagesSupportsNamedAndPreviousSubjects() async throws {
        let named = ChatWebImage.lookup(in: "把铃屋什造的图片展示出来")
        XCTAssertEqual(named?.query, "铃屋什造的图片")
        XCTAssertEqual(named?.imagesOnly, true)

        for text in ["把刚才搜到的图展示出来", "展示你找到的图片"] {
            let lookup = try XCTUnwrap(ChatWebImage.lookup(in: text))
            XCTAssertTrue(lookup.imagesOnly)
            let result = try await lookup.resolvedQuery(recentMessages: { ["铃屋什造是谁"] }) { _, _ in "铃屋什造" }
            XCTAssertEqual(result, "铃屋什造 图片")
            let noHistory = try await lookup.resolvedQuery(recentMessages: { [] }) { _, _ in
                XCTFail("Missing history should not call the model")
                return ""
            }
            XCTAssertNil(noHistory)
        }
        XCTAssertNil(ChatWebImage.lookup(in: "不要把刚才搜到的图片展示出来"))
    }

    @MainActor
    func testOnlyExplicitReferencesUseHistory() async throws {
        let specific = try XCTUnwrap(ChatWebImage.lookup(in: "帮我找两张滕王阁的照片"))
        let unchanged = try await specific.resolvedQuery(recentMessages: { XCTFail("Named search read history"); return [] }) { _, _ in
            XCTFail("Named search called the model")
            return ""
        }
        XCTAssertEqual(unchanged, "滕王阁的照片")

        let lookup = try XCTUnwrap(ChatWebImage.lookup(in: "帮我找两张它的夜景照片"))
        let history = ["介绍一下滕王阁", "滕王阁位于南昌。"]
        let query = try await lookup.resolvedQuery(recentMessages: { history }) { _, input in
            XCTAssertTrue(input.contains("介绍一下滕王阁"))
            return "滕王阁"
        }
        XCTAssertEqual(query, "滕王阁的夜景照片")
        XCTAssertEqual(lookup.count, 2)
        for invalid in ["岳阳楼", "NONE", "它"] {
            let unresolved = try await lookup.resolvedQuery(recentMessages: { history }) { _, _ in invalid }
            XCTAssertNil(unresolved)
        }
    }
}
