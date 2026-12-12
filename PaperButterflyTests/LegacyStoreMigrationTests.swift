import Foundation
import PaperButterflyCore
import SwiftData
import XCTest
@testable import PaperButterfly

final class LegacyStoreMigrationTests: XCTestCase {
    @MainActor
    func testOpensLegacyStoreWithEmptyHistoryAndPersistsNewEvents() throws {
        // Captured with the original iOS 26.5 simulator app and synthetic records.
        let fixture = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "pre-executor-store", withExtension: "zlib"))
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let store = directory.appendingPathComponent("legacy.store")
        let compressed = try NSData(contentsOf: fixture, options: [])
        try compressed.decompressed(using: .zlib).write(to: store, options: .atomic)

        let container = try PersistenceController.makeModelContainer(at: store)
        let context = container.mainContext
        let conversations = try context.fetch(FetchDescriptor<ConversationEntity>())
        XCTAssertEqual(conversations.map(\.title), ["migration-seed"])
        let conversation = try XCTUnwrap(conversations.first)
        let models = try context.fetch(FetchDescriptor<ModelProfileEntity>())
        XCTAssertEqual(models.map(\.id), [conversation.modelProfileID])
        let model = try XCTUnwrap(models.first)
        XCTAssertNil(model.contextWindowTokens)
        model.contextWindowTokens = 131_072
        try context.save()
        let reread = try ModelContext(PersistenceController.makeModelContainer(at: store))
            .fetch(FetchDescriptor<ModelProfileEntity>())
        XCTAssertEqual(reread.first?.contextWindowTokens, 131_072)
        let providers = try context.fetch(FetchDescriptor<ProviderProfileEntity>())
        XCTAssertEqual(providers.map(\.id), models.map(\.providerID))

        let events = TurnEventStore(context: context)
        XCTAssertTrue(try events.events(for: conversation.id).isEmpty)
        let question = UserMessagePayload(text: "new question", clientRequestId: UUID().uuidString)
        let answer = AgentMessagePayload(text: "new answer")
        let user = try events.append(.userMessage, payload: question, to: conversation.id)
        let assistant = try events.append(.agentMessage, payload: answer, to: conversation.id)
        try context.save()

        let reopened = try PersistenceController.makeModelContainer(at: store)
        let history = try TurnEventStore(context: reopened.mainContext).turnViews(for: conversation.id)
        XCTAssertEqual(history.count, 1)
        let turn = try XCTUnwrap(history.first)
        XCTAssertEqual(turn.userEvent.id, user.id)
        XCTAssertEqual(turn.userEvent.payload, .userMessage(question))
        XCTAssertEqual(turn.finalAnswer?.id, assistant.id)
        XCTAssertEqual(turn.finalAnswer?.payload, .agentMessage(answer))
    }
}
