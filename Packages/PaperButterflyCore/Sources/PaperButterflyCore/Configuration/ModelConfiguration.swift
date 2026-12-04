import Foundation

public struct ModelConfiguration: Hashable, Codable, Sendable, Identifiable {
    public let id: UUID
    public var providerConfigurationID: UUID
    public var displayName: String
    public var modelIdentifier: String
    public var capabilities: ModelCapabilities
    public var contextWindowTokens: Int?
    public var defaultParameters: GenerationParameters

    public init(
        id: UUID = UUID(),
        providerConfigurationID: UUID,
        displayName: String,
        modelIdentifier: String,
        capabilities: ModelCapabilities = .textOnly,
        contextWindowTokens: Int? = nil,
        defaultParameters: GenerationParameters = .init()
    ) {
        self.id = id
        self.providerConfigurationID = providerConfigurationID
        self.displayName = displayName
        self.modelIdentifier = modelIdentifier
        self.capabilities = capabilities
        self.contextWindowTokens = contextWindowTokens
        self.defaultParameters = defaultParameters
    }
}

public struct ModelCapabilities: OptionSet, Hashable, Codable, Sendable {
    public let rawValue: Int

    public init(rawValue: Int) {
        self.rawValue = rawValue
    }

    public static let vision = Self(rawValue: 1 << 0)
    public static let tools = Self(rawValue: 1 << 1)
    public static let streaming = Self(rawValue: 1 << 2)

    public static let textOnly: Self = [.streaming]
    public static let multimodal: Self = [.vision, .streaming]
}

public struct GenerationParameters: Hashable, Codable, Sendable {
    public var temperature: Double?
    public var maximumOutputTokens: Int?

    public init(
        temperature: Double? = nil,
        maximumOutputTokens: Int? = nil
    ) {
        self.temperature = temperature
        self.maximumOutputTokens = maximumOutputTokens
    }
}
