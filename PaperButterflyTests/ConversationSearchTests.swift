import PaperButterflyCore
import SwiftData
import XCTest
@testable import PaperButterfly

final class ConversationSearchTests: XCTestCase {
    @MainActor
    func testSearchStoredMessagesWithCardsAndScopeFilters() async throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let file = directory.appendingPathComponent("search.store")
        do {
            let store = try PersistenceController.makeModelContainer(at: file)
            try ConversationSearchFixtures.seed(store)
        }
        let store = try PersistenceController.makeModelContainer(at: file)
        let searcher = await Task.detached { ConversationSearcher(modelContainer: store) }.value
        let chart = try await searcher.search("甲店 · 总价 44", characters: false)
        XCTAssertEqual(chart.map(\.title), ["Card Search Fixture"])
        XCTAssertEqual(chart.first?.snippet?.match, "甲店 · 总价 44")
        let option = try await searcher.search("lyonoption", characters: false)
        XCTAssertEqual(option.first?.messageID, chart.first?.messageID)
        XCTAssertEqual(option.first?.matchCount, 1)
        let context = store.mainContext
        let card = try XCTUnwrap(context.fetch(FetchDescriptor<MessageEntity>()).first { $0.id == chart.first?.messageID })
        var stream = GenerativeReplyStream()
        stream.append(card.text)
        let programs = stream.snapshot(final: true).compactMap { part -> String? in
            if case let .openUI(program, closed) = part, closed { return program }
            return nil
        }
        let surface = GenerativeReplyBlock.Surface(surfaceId: "history-search", messageID: card.id,
                                                   catalogVersion: GenerativeUICatalog.version,
                                                   program: try XCTUnwrap(programs.first))
        card.generativeReply = GenerativeReply(blocks: [
            .markdown("CARDBODY"), .surface(surface, fallbackText: "甲店 · 总价 44"), .markdown("éclair")
        ])
        card.text = card.generativeReply?.textSnapshot ?? ""
        try context.save()

        let structured = try await searcher.search("lyonoption", characters: false)
        XCTAssertEqual(structured.first?.messageID, card.id)
        XCTAssertEqual(structured.first?.matchCount, 1)
        let source = try await searcher.search("root = Col", characters: false)
        XCTAssertTrue(source.isEmpty)
        let accented = try await searcher.search("ÉCLAIR", characters: false)
        XCTAssertTrue(accented.isEmpty)
        let role = try await searcher.search("ROLEBODY", characters: true)
        XCTAssertEqual(role.first?.title, "Role Search Fixture")
        let greeting = try await searcher.search("GREETINGONLY", characters: true)
        XCTAssertTrue(greeting.isEmpty)
        let roleScope = try await searcher.search("ROLEBODY", characters: false)
        XCTAssertTrue(roleScope.isEmpty)
    }

    func testLiteralMatcherRetainsUnicodeAndEmitsFullGraphemeHighlight() {
        XCTAssertTrue(ConversationSearchMatcher("aBc").matches("ABC"))
        XCTAssertFalse(ConversationSearchMatcher("STRASSE").matches("Straße"))
        XCTAssertFalse(ConversationSearchMatcher("é").matches("e\u{0301}"))
        XCTAssertTrue(ConversationSearchMatcher("%_").matches("100%_完成"))
        XCTAssertEqual(ConversationSearchMatcher("👩").snippet("你好👩‍💻！")?.match, "👩‍💻")
    }
}
