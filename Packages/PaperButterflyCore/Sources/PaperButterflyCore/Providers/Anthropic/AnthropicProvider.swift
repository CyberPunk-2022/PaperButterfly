import Foundation

/// Anthropic Claude format.
///
/// Chat runs through Anthropic's OpenAI-compatible endpoint, while model discovery uses
/// the native Models API. `OpenAICompatibleProvider` switches the `/models` request to
/// `x-api-key` + `anthropic-version` when the configured format is `.anthropic`, so the
/// same implementation backs both protocols while keeping the declared format explicit.
public struct AnthropicProviderFactory: LLMProviderFactory {
    public let providerType = ProviderType.anthropic

    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public func makeProvider(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding
    ) throws -> any LLMProvider {
        OpenAICompatibleProvider(
            configuration: configuration,
            credentialProvider: credentialProvider,
            session: session
        )
    }
}
