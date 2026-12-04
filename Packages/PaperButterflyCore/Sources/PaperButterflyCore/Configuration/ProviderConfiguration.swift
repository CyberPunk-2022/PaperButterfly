import Foundation

public struct ProviderConfiguration: Hashable, Codable, Sendable, Identifiable {
    public let id: UUID
    public var name: String
    public var providerType: ProviderType
    public var baseURL: URL
    public var additionalHeaders: [String: String]

    public init(
        id: UUID = UUID(),
        name: String,
        providerType: ProviderType,
        baseURL: URL,
        additionalHeaders: [String: String] = [:]
    ) {
        self.id = id
        self.name = name
        self.providerType = providerType
        self.baseURL = baseURL
        self.additionalHeaders = additionalHeaders
    }
}

public enum ProviderType: String, Codable, CaseIterable, Sendable {
    case openAICompatible
    case anthropic
    case gemini
}
