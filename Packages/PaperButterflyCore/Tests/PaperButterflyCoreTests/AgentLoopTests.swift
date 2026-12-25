import Foundation
import XCTest
@testable import PaperButterflyCore

@MainActor
final class AgentLoopTests: XCTestCase {
    private enum Interrupted: Error { case disconnect }
    private struct Client: ModelClient {
        func sample(_ step: ModelStep, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply {
            if step.transcript.isEmpty {
                return ModelReply(calls: [
                    AgentToolCall(id: "one", name: "generate_image", arguments: #"{"prompt":"blue"}"#),
                    AgentToolCall(id: "two", name: "generate_image", arguments: #"{"prompt":"red"}"#)
                ])
            }
            let ids = step.transcript.compactMap { message -> String? in
                guard case .result(let id, let output) = message, output.contains("generated") else { return nil }
                return id
            }
            return ModelReply(text: ids.joined(separator: ","), finishReason: "stop")
        }
    }

    private let provider = ProviderConfiguration(name: "Test", providerType: .openAICompatible,
                                                 baseURL: URL(string: "https://example.test")!)
    private var model: ModelConfiguration {
        ModelConfiguration(id: provider.id, providerConfigurationID: provider.id,
                           displayName: "Test", modelIdentifier: "model")
    }
    private var firstIntent: String?
    private var saved: String?
    private var submitted: [String] = []

    func testGuideTopicsMatchAcrossLanguagesAndRejectUnknownInput() throws {
        let zh = try AppLocalization.$turnLanguage.withValue(.chinese) { try XCTUnwrap(BundledSkill.paperButterflyDocs) }
        let en = try AppLocalization.$turnLanguage.withValue(.english) { try XCTUnwrap(BundledSkill.paperButterflyDocs) }
        XCTAssertEqual(Set(zh.topics.keys), Set(en.topics.keys))
        XCTAssertTrue(zh.topics["image_search"]?.contains("保存博查 API Key") == true)
        XCTAssertTrue(en.topics["image_search"]?.contains("Save Bocha API Key") == true)
        for input in [#"{"name":"paperbutterfly-docs","topic":"../../key"}"#,
                      #"{"name":"other","topic":"cards"}"#,
                      #"{"name":"paperbutterfly-docs","topic":"cards","path":"x"}"#, "invalid"] {
            XCTAssertEqual(zh.read(arguments: input), #"{"error":"invalid_skill_or_topic"}"#)
        }
        let request = ChatRequest(model: model, messages: [])
        XCTAssertTrue(ToolRegistry(client: Client(), request: request, searchSession: nil).toolNames.isEmpty)
    }

    func testGuideCheckpointResumesPendingReadAndPreservesOldToolSet() async throws {
        func checkpoint() throws -> AgentCheckpoint {
            try AgentCheckpoint(answerID: provider.id, model: model, provider: provider,
                                saved: saved, mediaCount: 0) { snapshot in
                self.saved = String(decoding: try JSONEncoder().encode(snapshot), as: UTF8.self)
            }
        }
        let store = try checkpoint()
        var request = ChatRequest(model: model, messages: [])
        let original = ToolRegistry(client: Client(), request: request, searchSession: nil)
        try await store.commit(AgentState(remaining: 3), registry: original)
        request.appGuide = try XCTUnwrap(BundledSkill.paperButterflyDocs)
        request.characterCreator = try XCTUnwrap(BundledSkill.characterCreator)
        request.agentCheckpoint = try checkpoint()
        XCTAssertTrue(ToolRegistry(client: Client(), request: request, searchSession: nil).toolNames.isEmpty)

        request.agentCheckpoint = store
        let registry = ToolRegistry(client: Client(), request: request, searchSession: nil)
        var state = AgentState(remaining: 3)
        let call = AgentToolCall(id: "help", name: "read_skill",
                                 arguments: #"{"name":"paperbutterfly-docs","topic":"cards"}"#)
        try state.accept(ModelReply(calls: [call]), native: false) { _ in }
        try await store.commit(state, registry: registry)
        request.agentCheckpoint = try checkpoint()
        struct ResumedClient: ModelClient {
            func sample(_ step: ModelStep, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply {
                XCTAssertEqual(step.transcript.count, 2)
                return ModelReply(text: "done")
            }
        }
        _ = try await AgentLoop(client: ResumedClient()).run(request) { @Sendable _ in }
        let resumed = try XCTUnwrap(checkpoint().restored)
        XCTAssertEqual(resumed.state.remaining, 2)
        guard case .result("help", let output) = resumed.state.messages.last else { return XCTFail() }
        XCTAssertTrue(output.contains("PaperButterfly (iOS) · cards"))
    }

    private func run(media: Int, interruptBeforeSecond: Bool = false, failWrite: Bool = false) async throws -> String {
        let tools = ChatCreationTools(imageConfigured: true, videoConfigured: false, allowExecution: true) { _, prompt in
            self.submitted.append(prompt)
            if prompt == "red" { throw Interrupted.disconnect }
            return .generated
        }
        var request = ChatRequest(model: model, messages: [], creationTools: tools)
        request.agentCheckpoint = try AgentCheckpoint(answerID: provider.id, model: model, provider: provider,
            saved: saved, mediaCount: media) { snapshot in
            if failWrite && snapshot.state.creationInFlight != nil { throw Interrupted.disconnect }
            self.saved = String(decoding: try JSONEncoder().encode(snapshot), as: UTF8.self)
            if snapshot.state.creationInFlight == "one" { self.firstIntent = self.saved }
            if interruptBeforeSecond && snapshot.state.pending.count == 1 { throw Interrupted.disconnect }
        }
        return try await AgentLoop(client: Client()).run(request) { @Sendable _ in }.text
    }

    func testInterruptedBatchResumesRemainingCallsAndReconcilesSavedMedia() async throws {
        do { _ = try await run(media: 0, interruptBeforeSecond: true); XCTFail() } catch Interrupted.disconnect {}
        XCTAssertEqual(submitted, ["blue"])
        do { _ = try await run(media: 1); XCTFail() } catch Interrupted.disconnect {}
        XCTAssertEqual(submitted, ["blue", "red"])
        let intent = try JSONDecoder().decode(AgentSnapshot.self, from: Data(XCTUnwrap(saved).utf8))
        XCTAssertEqual(intent.state.creationMediaCount, 1)
        XCTAssertEqual(intent.state.remaining, 6)
        let result = try await run(media: 2)
        XCTAssertEqual(result, "one,two")
        XCTAssertEqual(submitted, ["blue", "red"])
    }

    func testUnknownSubmissionNeverReplaysAndInvalidCheckpointFailsClosed() async throws {
        do { _ = try await run(media: 0); XCTFail() } catch Interrupted.disconnect {}
        let warning = try await run(media: 1)
        XCTAssertFalse(warning.isEmpty)
        XCTAssertNotEqual(warning, "one,two")
        XCTAssertEqual(submitted, ["blue", "red"])
        XCTAssertThrowsError(try AgentCheckpoint(answerID: UUID(), model: model, provider: provider,
                                                 saved: saved, mediaCount: 1) { _ in })
        let damaged = try XCTUnwrap(saved).replacingOccurrences(of: #""remaining":6"#, with: #""remaining":999"#)
        XCTAssertThrowsError(try AgentCheckpoint(answerID: provider.id, model: model, provider: provider,
                                                 saved: damaged, mediaCount: 1) { _ in })
    }

    func testTwoInterruptionsBetweenMediaAndReceiptDoNotDoubleCount() async throws {
        do { _ = try await run(media: 0, interruptBeforeSecond: true); XCTFail() } catch Interrupted.disconnect {}
        saved = try XCTUnwrap(firstIntent)
        do { _ = try await run(media: 1); XCTFail() } catch Interrupted.disconnect {}
        let result = try await run(media: 2)
        XCTAssertEqual(result, "one,two")
        XCTAssertEqual(submitted, ["blue", "red"])
    }

    func testCheckpointKeepsPageEvidenceOnceAndOmitsLargeCacheAndKey() async throws {
        let url = URL(string: "https://example.test/news")!
        let page = WebPageFetchResult(requestedURL: url, url: url, title: "News",
            outcome: .read(text: "selected", selection: nil), documentText: String(repeating: "x", count: 80_000))
        let request = ChatRequest(model: model, messages: [], turnContext: ChatTurnContext(fetchedPages: [page]),
                                  webResearch: WebResearchOptions(question: "news", bochaAPIKey: "secret-key"))
        let store = try AgentCheckpoint(answerID: provider.id, model: model, provider: provider,
                                        saved: nil, mediaCount: 0) { value in
            self.saved = String(decoding: try JSONEncoder().encode(value), as: UTF8.self)
        }
        let registry = ToolRegistry(client: Client(), request: request, searchSession: nil)
        try await store.commit(AgentState(remaining: 3), registry: registry)
        let encoded = try XCTUnwrap(saved)
        XCTAssertFalse(encoded.contains("secret-key"))
        let restored = try AgentCheckpoint(answerID: provider.id, model: model, provider: provider,
                                           saved: encoded, mediaCount: 0) { _ in }.restored
        XCTAssertEqual(restored?.pages.first?.modelEvidence()["text"], "selected")
        XCTAssertNil(restored?.pages.first?.documentText)
        XCTAssertEqual(restored?.web?.pages.count, 0)
    }

    func testFailedWriteBlocksSubmission() async throws {
        do { _ = try await run(media: 0, failWrite: true); XCTFail() } catch Interrupted.disconnect {}
        XCTAssertTrue(submitted.isEmpty)
    }
}
