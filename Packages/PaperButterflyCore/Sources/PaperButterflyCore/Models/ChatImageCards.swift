import Foundation

public struct ChatImageCards: Decodable, Hashable, Sendable {
    public enum Layout: String, Decodable, Hashable, Sendable {
        case gallery, comparison
    }

    public struct Item: Decodable, Hashable, Sendable {
        public let image: Int
        public let title: String?
    }

    public let title: String?
    public let layout: Layout
    public let items: [Item]
    public let note: String?

    var isValid: Bool {
        (title.map { ChatWidget.label($0) } ?? true) &&
            (note.map { ChatWidget.label($0, max: 180) } ?? true) &&
            (layout == .comparison ? items.count == 2 : (1...ChatWebImage.limit).contains(items.count)) &&
            Set(items.map(\.image)).count == items.count &&
            items.allSatisfy { (1...ChatWebImage.limit).contains($0.image) &&
                ($0.title.map { ChatWidget.label($0, max: 36) } ?? true) }
    }

    /// References are one-based indices into this message's client-provided results.
    public func resolve(using images: [ChatWebImage]) -> [ChatWebImage]? {
        guard isValid, items.allSatisfy({ images.indices.contains($0.image - 1) }) else { return nil }
        return items.map { item in
            var image = images[item.image - 1]
            if let heading = item.title, image.observation != nil {
                image.title = heading
            }
            return image
        }
    }

    /// The UI shows unplaced images first, followed by valid cards in Markdown order.
    public static func galleryOrder(images: [ChatWebImage], cards: [ChatImageCards]) -> (remaining: [ChatWebImage], inline: [ChatWebImage]) {
        var placed: Set<Int> = []
        var inline: [ChatWebImage] = []
        for card in cards {
            guard let resolved = card.resolve(using: images) else { continue }
            placed.formUnion(card.items.map(\.image))
            inline += resolved
        }
        return (images.enumerated().filter { !placed.contains($0.offset + 1) }.map(\.element), inline)
    }

    var plainText: String {
        ([title].compactMap { $0 } + items.map { $0.title ?? "图片 \($0.image)" } + [note].compactMap { $0 })
            .joined(separator: "\n")
    }
}
