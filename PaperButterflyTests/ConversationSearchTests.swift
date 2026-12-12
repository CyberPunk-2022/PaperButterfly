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
            let chat = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<ConversationEntity>()).first { $0.characterID == nil })
            let rows = TurnEventStore(context: store.mainContext)
            try rows.append(.userMessage, payload: UserMessagePayload(text: "检查进度"), to: chat.id)
            try rows.append(.agentMessage, payload: AgentMessagePayload(text: "ANSWERONLY"), to: chat.id)
            try rows.append(.agentMessage, payload: AgentMessagePayload(text: "PLANONLY", phase: .commentary), to: chat.id)
            try store.mainContext.save()
        }
        let store = try PersistenceController.makeModelContainer(at: file)
        let searcher = await Task.detached { ConversationSearcher(modelContainer: store) }.value
        let plan = try await searcher.search("PLANONLY", characters: false)
        let answer = try await searcher.search("ANSWERONLY", characters: false)
        XCTAssertTrue(plan.isEmpty)
        XCTAssertEqual(answer.count, 1)
        let chart = try await searcher.search("甲店 · 总价 44", characters: false)
        XCTAssertEqual(chart.map(\.title), ["Card Search Fixture"])
        XCTAssertEqual(chart.first?.snippet?.match, "甲店 · 总价 44")
        let option = try await searcher.search("lyonoption", characters: false)
        XCTAssertEqual(option.first?.messageID, chart.first?.messageID)
        XCTAssertEqual(option.first?.matchCount, 1)
        let context = store.mainContext
        let card = try XCTUnwrap(context.fetch(FetchDescriptor<TurnEventEntity>()).first { $0.id == chart.first?.messageID })
        var payload = try XCTUnwrap(card.decode(AgentMessagePayload.self))
        var stream = GenerativeReplyStream()
        stream.append(payload.text)
        let programs = stream.snapshot(final: true).compactMap { part -> String? in
            if case let .openUI(program, closed) = part, closed { return program }
            return nil
        }
        let surface = GenerativeReplyBlock.Surface(surfaceId: "history-search", messageID: card.id,
                                                   catalogVersion: GenerativeUICatalog.version,
                                                   program: try XCTUnwrap(programs.first))
        let reply = GenerativeReply(blocks: [
            .markdown("CARDBODY"), .surface(surface, fallbackText: "甲店 · 总价 44"), .markdown("éclair")
        ])
        payload.text = reply.textSnapshot
        card.payloadJSON = String(decoding: try JSONEncoder().encode(payload), as: UTF8.self)
        // The fixture also has a later user message. Insert the card directly after its answer.
        let events = TurnEventStore(context: context)
        for event in try events.events(for: card.conversationID) where event.seq > card.seq {
            event.seq += 1
        }
        let cardEvent = try XCTUnwrap(TurnEventEntity.make(
            conversationID: card.conversationID, seq: card.seq + 1, kind: .generativeReply, payload: reply
        ))
        context.insert(cardEvent)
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
