import Foundation

public protocol LLMProvider: Sendable {
    var providerType: ProviderType { get }

    func validateConnection() async throws
    func availableModels() async throws -> [RemoteModel]
    func stream(request: ChatRequest) -> AsyncThrowingStream<ChatStreamEvent, Error>
}

public struct RemoteModel: Hashable, Codable, Sendable, Identifiable {
    public var id: String
    public var displayName: String

    public var contextWindowTokens: Int?

    public init(id: String, displayName: String? = nil, contextWindowTokens: Int? = nil) {
        self.id = id
        self.displayName = displayName ?? id
        self.contextWindowTokens = contextWindowTokens
    }
}

public protocol ProviderCredentialProviding: Sendable {
    func apiKey(for providerID: UUID) async throws -> String?
}

public protocol LLMProviderFactory: Sendable {
    var providerType: ProviderType { get }

    func makeProvider(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding
    ) throws -> any LLMProvider
}
