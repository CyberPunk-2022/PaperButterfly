import CryptoKit
import Foundation

/// The position the user saw, scoped to the originating message and its gallery revision.
public struct SelectedRef: Codable, Equatable, Sendable {
    public let messageId: String
    public let revision: Int
    public let position: Int
    public let assetId: String
}

public struct GalleryManifest: Codable, Equatable, Sendable {
    public let messageId: String
    public let revision: Int
    public let orderedAssetIds: [String]

    /// Called with the actual UI order, including repeated placements in different cards.
    public static func capture(messageId: String, displayed: [ChatImageReference], previous: Self? = nil) -> Self? {
        let messageId = Self.canonicalMessageId(messageId)
        guard !messageId.isEmpty, !displayed.isEmpty else { return nil }
        let ids = displayed.map { $0.assetId(in: messageId) }
        if let previous, previous.messageId == messageId, previous.revision > 0 {
            if previous.orderedAssetIds == ids { return previous }
            guard previous.revision < Int32.max else { return nil }
            return Self(messageId: messageId, revision: previous.revision + 1, orderedAssetIds: ids)
        }
        return Self(messageId: messageId, revision: 1, orderedAssetIds: ids)
    }

    public func selection(at position: Int) -> SelectedRef? {
        guard !messageId.isEmpty, revision > 0, let id = Self.item(at: position, in: orderedAssetIds), !id.isEmpty else {
            return nil
        }
        return SelectedRef(messageId: messageId, revision: revision, position: position, assetId: id)
    }

    public func matches(_ selected: SelectedRef) -> Bool {
        selection(at: selected.position) == selected
    }

    /// Recover direct-mode inputs from message metadata without treating the source provider's order as UI order.
    public func resolve(messageId: String, available: [ChatImageReference]) -> [ChatImageReference]? {
        let messageId = Self.canonicalMessageId(messageId)
        guard self.messageId == messageId, !messageId.isEmpty, revision > 0, !orderedAssetIds.isEmpty else { return nil }
        var byId: [String: ChatImageReference] = [:]
        for reference in available { byId[reference.assetId(in: messageId)] = reference }
        guard Set(orderedAssetIds) == Set(byId.keys) else { return nil }
        return orderedAssetIds.compactMap { byId[$0] }
    }

    private static func canonicalMessageId(_ id: String) -> String {
        UUID(uuidString: id)?.uuidString.lowercased() ?? id
    }

    static func item<T>(at position: Int, in items: [T]) -> T? {
        guard position > 0, position <= items.count else { return nil }
        return items[position - 1]
    }
}

private extension ChatImageReference {
    func assetId(in messageId: String) -> String {
        switch self {
        case .attachment(let id):
            return id.uuidString.lowercased()
        case .web(let url):
            let identity = Data((messageId + "\n" + url.absoluteString).utf8)
            return "web-" + SHA256.hash(data: identity).map { String(format: "%02x", $0) }.joined()
        }
    }
}
