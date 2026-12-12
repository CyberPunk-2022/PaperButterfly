import CryptoKit
import Foundation

/// Stored separately from the visible transcript, scoped to a single assistant answer.
public struct AgentSnapshot: Codable, Sendable {
    let version: Int
    let scope: String
    let state: AgentState
    let web: WebResearchSession.Snapshot?
    let toolNames: Set<String>
    public let pages: [WebPageFetchResult]
    public let images: [ChatWebImage]
    public let imageSearch: ImageDisplaySearchResult?
    public var imageQueries: Set<String> { web?.imageQueries ?? [] }
    public var foundImages: ImageDisplaySearchResult? { web?.imageResult }
}

extension WebPageFetchResult {
    // Keep the selected evidence. Large full-text caches can be fetched again on demand.
    var checkpointPage: Self {
        guard let documentText, documentText.utf8.count > 32_768 else { return self }
        var page = self
        page.documentText = nil
        return page
    }
}

public struct AgentCheckpoint: Sendable {
    private let scope: String
    public let restored: AgentSnapshot?
    let mediaCount: Int
    public var imageSearch: ImageDisplaySearchResult?
    private let save: @MainActor @Sendable (AgentSnapshot) throws -> Void

    public init(answerID: UUID, model: ModelConfiguration, provider: ProviderConfiguration,
                saved: String?, mediaCount: Int,
                save: @escaping @MainActor @Sendable (AgentSnapshot) throws -> Void) throws {
        let fields = [answerID.uuidString, model.id.uuidString, model.modelIdentifier,
                      provider.id.uuidString, provider.providerType.rawValue, provider.baseURL.absoluteString]
        scope = Data(SHA256.hash(data: try JSONEncoder().encode(fields))).base64EncodedString()
        self.save = save
        self.mediaCount = mediaCount
        if let saved {
            guard let snapshot = try? JSONDecoder().decode(AgentSnapshot.self, from: Data(saved.utf8)),
                  snapshot.version == 1, snapshot.scope == scope, snapshot.state.isValid else {
                throw Self.invalid
            }
            restored = snapshot
        } else { restored = nil }
    }

    static var invalid: ProviderError {
        .unsupportedContent(AppLocalization.text("无法恢复这次任务。请检查原模型和服务配置，或重新发起任务。"))
    }

    func commit(_ state: AgentState, registry: ToolRegistry) async throws {
        try Task.checkCancellation()
        let context = registry.request.turnContext
        let pages = context?.fetchedPages.map(\.checkpointPage) ?? []
        try await save(AgentSnapshot(version: 1, scope: scope, state: state, web: registry.session?.snapshot(excluding: pages),
                                     toolNames: registry.toolNames, pages: pages,
                                     images: context?.displayImages ?? [], imageSearch: imageSearch))
        try Task.checkCancellation()
    }
}

extension AgentState {
    var isValid: Bool {
        guard (0...ToolLoopDetector.creationActionLimit).contains(remaining),
              creationMediaCount >= 0, omitted >= 0, (0...3).contains(progress.onlyRounds),
              (phase == .dispatch) == !pending.isEmpty, pending.count <= 8,
              creationInFlight == nil || creationInFlight == pending.first?.id else { return false }
        var expected: [AgentToolCall] = []
        for message in messages {
            switch message {
            case .assistant(_, let calls, _):
                guard expected.isEmpty, !calls.isEmpty, calls.count <= 8,
                      Set(calls.map(\.id)).count == calls.count else { return false }
                expected = calls
            case .result(let id, _):
                guard expected.first?.id == id else { return false }
                expected.removeFirst()
            case .notice: guard expected.isEmpty else { return false }
            }
        }
        return expected == pending
    }

    /// An accepted video is polled separately. Never replay a submission whose outcome is unknown.
    mutating func reconcileCreation(mediaCount: Int) throws -> String? {
        guard let id = creationInFlight else { return nil }
        guard let call = pending.first, call.id == id, ChatCreationTools.Tool(rawValue: call.name) != nil else {
            throw AgentCheckpoint.invalid
        }
        guard mediaCount > creationMediaCount else {
            return AppLocalization.text("上次创作请求的提交结果未知。为避免重复扣费，未再次提交，请先在服务商处核对。")
        }
        successfulCreations.insert(call.name + ToolLoopDetector.canonicalArguments(call.arguments))
        creationInFlight = nil
        record(#"{"status":"generated","message":"成果已在对话中展示。"}"#)
        return nil
    }
}
