import Foundation
import SwiftData
import XCTest
@testable import PaperButterfly

final class LegacyStoreMigrationTests: XCTestCase {
    @MainActor
    func testOpensStoreFromBeforeTurnExecutorsWithoutChangingLegacyHistory() throws {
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

        let messages = try context.fetch(FetchDescriptor<MessageEntity>())
        XCTAssertEqual(messages.count, 2)
        let user = try XCTUnwrap(messages.first { $0.role == .user })
        let assistant = try XCTUnwrap(messages.first { $0.role == .assistant })
        XCTAssertEqual(assistant.parentMessageID, user.id)
        XCTAssertEqual(assistant.conversationID, conversation.id)
        XCTAssertEqual(user.conversationID, conversation.id)
        XCTAssertEqual(user.text, "legacy question")
        XCTAssertEqual(assistant.text, "legacy gallery")
        XCTAssertEqual(user.imageAttachments.count, 1)
        let attachment = try XCTUnwrap(user.imageAttachments.first)
        XCTAssertEqual(attachment.fileURL.lastPathComponent, attachment.id.uuidString + ".png")
        XCTAssertEqual(assistant.responseDetails?.displayImages.count, 6)
        XCTAssertEqual(assistant.responseDetails?.videoTask?.id, "retained-provider-job")
        XCTAssertNil(assistant.clientRequestID)
        XCTAssertNil(assistant.executionModeRawValue)
        XCTAssertEqual(assistant.executionMode, .direct)
    }
}
