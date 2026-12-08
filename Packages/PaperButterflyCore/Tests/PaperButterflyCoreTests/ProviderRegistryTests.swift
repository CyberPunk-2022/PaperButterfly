import Foundation
import XCTest
@testable import PaperButterflyCore

final class ProviderRegistryTests: XCTestCase {
    func testResolvesRegisteredFactory() async throws {
        let registry = ProviderRegistry(factories: [StubProviderFactory()])
        let configuration = ProviderConfiguration(
            name: "Test",
            providerType: .openAICompatible,
            baseURL: try XCTUnwrap(URL(string: "https://example.com/v1"))
        )

        let provider = try await registry.makeProvider(
            configuration: configuration,
            credentialProvider: StubCredentialProvider()
        )

        XCTAssertEqual(provider.providerType, .openAICompatible)
    }

    func testRejectsUnregisteredFactory() async throws {
        let registry = ProviderRegistry()
        let configuration = ProviderConfiguration(
            name: "Test",
            providerType: .gemini,
            baseURL: try XCTUnwrap(URL(string: "https://example.com"))
        )

        do {
            _ = try await registry.makeProvider(
                configuration: configuration,
                credentialProvider: StubCredentialProvider()
            )
            XCTFail("Expected an unsupported provider error")
        } catch {
            XCTAssertEqual(error as? ProviderError, .unsupportedProvider(.gemini))
        }
    }

    func testResolvesAnthropicFormatToTheAnthropicAdapter() async throws {
        let registry = ProviderRegistry(factories: [AnthropicProviderFactory()])
        let configuration = ProviderConfiguration(
            name: "Anthropic",
            providerType: .anthropic,
            baseURL: try XCTUnwrap(URL(string: "https://api.anthropic.com/v1"))
        )

        let provider = try await registry.makeProvider(
            configuration: configuration,
            credentialProvider: StubCredentialProvider()
        )

        XCTAssertEqual(provider.providerType, .anthropic)
    }
}

private struct StubCredentialProvider: ProviderCredentialProviding {
    func apiKey(for providerID: UUID) async throws -> String? {
        "secret"
    }
}

private struct StubProviderFactory: LLMProviderFactory {
    let providerType = ProviderType.openAICompatible

    func makeProvider(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding
    ) throws -> any LLMProvider {
        StubProvider()
    }
}

private struct StubProvider: LLMProvider {
    let providerType = ProviderType.openAICompatible

    func validateConnection() async throws {}

    func availableModels() async throws -> [RemoteModel] {
        [RemoteModel(id: "test-model")]
    }

    func stream(request: ChatRequest) -> AsyncThrowingStream<ChatStreamEvent, Error> {
        AsyncThrowingStream { continuation in
            continuation.yield(.completed(usage: nil))
            continuation.finish()
        }
    }
}
