import Combine
import Foundation
import PaperButterflyCore

@MainActor
final class AppContainer: ObservableObject {
    let providerRegistry: ProviderRegistry
    let credentialStore: KeychainCredentialStore
    let turnExecutor: any TurnExecutor
    let toolSession: URLSession?
    var activeCharacterTurns: Set<UUID> = []
    // A new view can open while the previous controller is still awaiting a tool.
    var activeChatTurns: Set<UUID> = []

    init(
        providerRegistry: ProviderRegistry? = nil,
        credentialStore: KeychainCredentialStore = KeychainCredentialStore(),
        turnExecutor: any TurnExecutor = DirectTurnExecutor(),
        toolSession: URLSession? = nil
    ) {
        self.credentialStore = credentialStore
        self.turnExecutor = turnExecutor
        self.toolSession = toolSession
        self.providerRegistry = providerRegistry
            ?? ProviderRegistry(factories: [OpenAICompatibleProviderFactory(), AnthropicProviderFactory()])
    }

    func makeProvider(
        configuration: ProviderConfiguration
    ) async throws -> any LLMProvider {
        try await providerRegistry.makeProvider(
            configuration: configuration,
            credentialProvider: credentialStore
        )
    }
}

enum MediaPreferences {
    private struct Credential: Codable {
        let endpoint: URL
        let key: String
    }

    static func settings(for kind: CreatedMedia.Kind) -> MediaModelSettings {
        let defaults = UserDefaults.standard
        let prefix = "creation.\(kind.rawValue)"
        return MediaModelSettings(
            baseURL: defaults.string(forKey: "\(prefix).baseURL") ?? MediaModelSettings.arkBaseURL,
            model: defaults.string(forKey: "\(prefix).model") ?? ""
        )
    }

    static func save(_ settings: MediaModelSettings, for kind: CreatedMedia.Kind) {
        let prefix = "creation.\(kind.rawValue)"
        UserDefaults.standard.set(settings.baseURL, forKey: "\(prefix).baseURL")
        UserDefaults.standard.set(settings.model, forKey: "\(prefix).model")
    }

    static func credentialID(for kind: CreatedMedia.Kind) -> UUID {
        kind == .image ? MediaModelSettings.imageCredentialID : MediaModelSettings.videoCredentialID
    }

    static func credential(_ key: String, endpoint: URL) throws -> String {
        String(decoding: try JSONEncoder().encode(Credential(endpoint: endpoint, key: key)), as: UTF8.self)
    }

    static func key(from stored: String?, for settings: MediaModelSettings) -> String? {
        guard let stored, let credential = try? JSONDecoder().decode(Credential.self, from: Data(stored.utf8)),
              credential.endpoint == settings.endpoint else { return nil }
        return credential.key
    }

    static func credentialChange(for kind: CreatedMedia.Kind, settings updated: MediaModelSettings,
                                 apiKey: String?) throws -> KeychainCredentialStore.Change? {
        guard let endpoint = updated.endpoint else { throw APIConfigTransfer.Failure("Base URL 必须是有效的 HTTPS 地址。") }
        let id = credentialID(for: kind)
        if let key = apiKey?.trimmingCharacters(in: .whitespacesAndNewlines) {
            return .init(id: id, apiKey: key.isEmpty ? nil : try credential(key, endpoint: endpoint))
        }
        if settings(for: kind).endpoint != endpoint {
            return .init(id: id, apiKey: nil)
        }
        return nil
    }

    static var imageFormat: MediaModelSettings.ImageFormat {
        get { UserDefaults.standard.string(forKey: "creation.image.format").flatMap(MediaModelSettings.ImageFormat.init) ?? .ark }
        set { UserDefaults.standard.set(newValue.rawValue, forKey: "creation.image.format") }
    }
}
