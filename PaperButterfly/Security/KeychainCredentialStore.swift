import Foundation
import Security
import PaperButterflyCore

actor KeychainCredentialStore: ProviderCredentialProviding {
    struct Change: Sendable {
        let id: UUID
        let apiKey: String?
    }

    private let service: String

    init(service: String = "com.xhyyxl.paperbutterfly.provider-credentials") {
        self.service = service
    }

    func apiKey(for providerID: UUID) async throws -> String? {
        try readAPIKey(for: providerID)
    }

    func applyChanges(_ changes: [Change]) throws -> [Change] {
        var previous: [Change] = []
        do {
            for change in changes {
                let oldValue = try readAPIKey(for: change.id)
                try write(change)
                previous.append(Change(id: change.id, apiKey: oldValue))
            }
        } catch {
            var recoveryError: Error?
            for original in previous.reversed() {
                do { try write(original) } catch { recoveryError = error }
            }
            if let recoveryError { throw recoveryError }
            throw error
        }
        return Array(previous.reversed())
    }

    private func write(_ change: Change) throws {
        if let key = change.apiKey {
            try save(apiKey: key, for: change.id)
        } else {
            try deleteAPIKey(for: change.id)
        }
    }

    private func readAPIKey(for providerID: UUID) throws -> String? {
        var query = baseQuery(for: providerID)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne

        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)

        switch status {
        case errSecSuccess:
            guard let data = result as? Data,
                  let apiKey = String(data: data, encoding: .utf8) else {
                throw KeychainError.invalidData
            }
            return apiKey
        case errSecItemNotFound:
            return nil
        default:
            throw KeychainError.unhandledStatus(status)
        }
    }

    func save(apiKey: String, for providerID: UUID) throws {
        let normalizedKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let data = normalizedKey.data(using: .utf8) else {
            throw KeychainError.invalidData
        }

        let query = baseQuery(for: providerID)
        let attributes = [kSecValueData as String: data]
        let updateStatus = SecItemUpdate(
            query as CFDictionary,
            attributes as CFDictionary
        )

        if updateStatus == errSecItemNotFound {
            var newItem = query
            newItem[kSecValueData as String] = data
            newItem[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly

            let addStatus = SecItemAdd(newItem as CFDictionary, nil)
            guard addStatus == errSecSuccess else {
                throw KeychainError.unhandledStatus(addStatus)
            }
        } else if updateStatus != errSecSuccess {
            throw KeychainError.unhandledStatus(updateStatus)
        }
    }

    func deleteAPIKey(for providerID: UUID) throws {
        let status = SecItemDelete(baseQuery(for: providerID) as CFDictionary)
        guard status == errSecSuccess || status == errSecItemNotFound else {
            throw KeychainError.unhandledStatus(status)
        }
    }

    private func baseQuery(for providerID: UUID) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: providerID.uuidString
        ]
    }
}

enum KeychainError: LocalizedError {
    case invalidData
    case unhandledStatus(OSStatus)

    var errorDescription: String? {
        switch self {
        case .invalidData:
            "API Key 数据无效。"
        case let .unhandledStatus(status):
            "Keychain 操作失败（\(status)）。"
        }
    }
}
