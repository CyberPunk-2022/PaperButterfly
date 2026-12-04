public actor ProviderRegistry {
    private var factories: [ProviderType: any LLMProviderFactory] = [:]

    public init(factories: [any LLMProviderFactory] = []) {
        for factory in factories {
            self.factories[factory.providerType] = factory
        }
    }

    public func register(_ factory: any LLMProviderFactory) {
        factories[factory.providerType] = factory
    }

    public func makeProvider(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding
    ) throws -> any LLMProvider {
        guard let factory = factories[configuration.providerType] else {
            throw ProviderError.unsupportedProvider(configuration.providerType)
        }

        return try factory.makeProvider(
            configuration: configuration,
            credentialProvider: credentialProvider
        )
    }
}
