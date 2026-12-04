import Foundation
import SwiftData
import PaperButterflyCore

@MainActor
struct SettingsConfigStore {
    let modelContext: ModelContext
    let credentialStore: KeychainCredentialStore

    func exportConfig() async throws -> String {
        let storedProviders = try modelContext.fetch(FetchDescriptor<ProviderProfileEntity>(sortBy: [SortDescriptor(\.updatedAt, order: .reverse)]))
        let storedModels = try modelContext.fetch(FetchDescriptor<ModelProfileEntity>(sortBy: [SortDescriptor(\.updatedAt, order: .reverse)]))
        let modelsByProvider = Dictionary(grouping: storedModels, by: \.providerID)
        var providers: [APIConfigTransfer.Provider] = []
        for provider in storedProviders {
            let models = modelsByProvider[provider.id, default: []].map { model in
                APIConfigTransfer.Model(modelIdentifier: model.modelIdentifier, displayName: model.displayName,
                                        capabilities: model.capabilities, isDefault: model.isDefault,
                                        temperature: model.temperature, maximumOutputTokens: model.maximumOutputTokens,
                                        contextWindowTokens: model.contextWindowTokens)
            }
            let apiKey = try await credentialStore.apiKey(for: provider.id) ?? ""
            providers.append(APIConfigTransfer.Provider(name: provider.name, type: provider.providerType,
                                                         baseUrl: provider.baseURLString, apiKey: apiKey, models: models))
        }
        let image = try await exportMedia(.image)
        let video = try await exportMedia(.video)
        let media = APIConfigTransfer.MediaModels(image: image, video: video)
        let bocha = try await credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID)
            .map(APIConfigTransfer.Bocha.init(apiKey:))
            .flatMap { $0.apiKey.isEmpty ? nil : $0 }
        return try APIConfigTransfer(providers: providers, mediaModels: media, bocha: bocha).clipboardText()
    }

    func importConfig(_ payload: APIConfigTransfer) async throws {
        let storedProviders = try modelContext.fetch(FetchDescriptor<ProviderProfileEntity>(sortBy: [SortDescriptor(\.updatedAt, order: .reverse)]))
        var providersByName = Dictionary(storedProviders.map { ($0.name, $0) }, uniquingKeysWith: { first, _ in first })
        var providerUpdates: [ProviderUpdate] = []
        var keyChanges: [KeychainCredentialStore.Change] = []
        if let bocha = payload.bocha {
            keyChanges.append(.init(id: WebResearchOptions.bochaCredentialID, apiKey: bocha.apiKey))
        }

        for entry in payload.providers {
            let name = entry.name.trimmingCharacters(in: .whitespacesAndNewlines)
            let baseURL = entry.baseUrl.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let type = entry.type else { throw APIConfigTransfer.Failure("服务商「\(name)」的类型不受支持。") }
            let existing = providersByName[name]
            let provider = existing ?? ProviderProfileEntity(name: name, providerType: type, baseURLString: baseURL)
            providersByName[name] = provider
            providerUpdates.append(ProviderUpdate(provider: provider, type: type, baseURL: baseURL,
                                                  existing: existing != nil, models: entry.models))
            let key = entry.apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
            keyChanges.append(.init(id: provider.id, apiKey: key.isEmpty ? nil : key))
        }

        let media = payload.mediaModels.entries
        for (kind, entry) in media {
            if let change = try MediaPreferences.credentialChange(for: kind, settings: entry.settings, apiKey: entry.apiKey) {
                keyChanges.append(change)
            }
        }

        let restore = try await credentialStore.applyChanges(keyChanges)
        do {
            try saveProviderUpdates(providerUpdates)
        } catch {
            modelContext.rollback()
            do {
                _ = try await credentialStore.applyChanges(restore)
            } catch {
                throw APIConfigTransfer.Failure("服务商配置保存失败，恢复 API Key 时也遇到错误。\(error.localizedDescription)")
            }
            throw error
        }
        for (kind, entry) in media {
            MediaPreferences.save(entry.settings, for: kind)
            if kind == .image, let format = entry.imageFormat { MediaPreferences.imageFormat = format }
        }
    }

    private func exportMedia(_ kind: CreatedMedia.Kind) async throws -> APIConfigTransfer.MediaModel? {
        let settings = MediaPreferences.settings(for: kind)
        guard !settings.model.isEmpty else { return nil }
        let stored = try await credentialStore.apiKey(for: MediaPreferences.credentialID(for: kind))
        return APIConfigTransfer.MediaModel(baseUrl: settings.baseURL, modelIdentifier: settings.model,
                                            apiKey: MediaPreferences.key(from: stored, for: settings) ?? "",
                                            imageFormat: kind == .image ? MediaPreferences.imageFormat : .ark)
    }

    private struct ProviderUpdate {
        let provider: ProviderProfileEntity
        let type: ProviderType
        let baseURL: String
        let existing: Bool
        let models: [APIConfigTransfer.Model]
    }

    private func saveProviderUpdates(_ updates: [ProviderUpdate]) throws {
        guard !updates.isEmpty else { return }
        let storedModels = try modelContext.fetch(FetchDescriptor<ModelProfileEntity>(sortBy: [SortDescriptor(\.updatedAt, order: .reverse)]))
        var modelsByProvider = Dictionary(grouping: storedModels, by: \.providerID)
        var defaultModelID: UUID?
        let now = Date()

        for update in updates {
            let provider = update.provider
            provider.providerTypeRawValue = update.type.rawValue
            provider.baseURLString = update.baseURL
            provider.updatedAt = now
            if !update.existing { modelContext.insert(provider) }

            var providerModels = modelsByProvider[provider.id, default: []]
            for entry in update.models {
                let identifier = entry.modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
                let name = entry.displayName.trimmingCharacters(in: .whitespacesAndNewlines)
                let displayName = name.isEmpty ? identifier : name
                let model: ModelProfileEntity
                if let existing = providerModels.first(where: { $0.modelIdentifier == identifier }) {
                    model = existing
                    model.displayName = displayName
                    model.capabilityRawValue = entry.modelCapabilities.rawValue
                    if let temperature = entry.temperature { model.temperature = temperature }
                    if let maximumOutputTokens = entry.maximumOutputTokens { model.maximumOutputTokens = maximumOutputTokens }
                    if let window = entry.contextWindowTokens { model.contextWindowTokens = window }
                    model.updatedAt = now
                } else {
                    model = ModelProfileEntity(providerID: provider.id, displayName: displayName, modelIdentifier: identifier,
                                               capabilities: entry.modelCapabilities, temperature: entry.temperature,
                                               maximumOutputTokens: entry.maximumOutputTokens, contextWindowTokens: entry.contextWindowTokens)
                    modelContext.insert(model)
                    providerModels.append(model)
                }
                if entry.isDefault { defaultModelID = model.id }
            }
            modelsByProvider[provider.id] = providerModels
        }

        if let defaultModelID {
            for models in modelsByProvider.values {
                for model in models { model.isDefault = model.id == defaultModelID }
            }
        }
        try modelContext.save()
    }
}
