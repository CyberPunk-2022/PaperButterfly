import Foundation

public struct GenerativeReply: Codable, Equatable, Sendable {
    public static let currentSchemaVersion = 1

    public let contentSchemaVersion: Int
    public let blocks: [GenerativeReplyBlock]

    public init(blocks: [GenerativeReplyBlock]) {
        contentSchemaVersion = Self.currentSchemaVersion
        self.blocks = blocks
    }

    public var textSnapshot: String {
        if blocks.count == 1 { return blocks[0].fallbackText }
        return blocks.map(\.fallbackText)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: "\n\n")
    }
}

public struct GenerativeReplyBlock: Codable, Equatable, Sendable {
    public let kind: String
    public let payload: Payload?
    public let fallbackText: String

    public struct Payload: Codable, Equatable, Sendable {
        public let markdown: String?
        public let surface: Surface?
    }

    public struct Surface: Codable, Equatable, Sendable {
        public let surfaceId: String
        public let anchorMessageId: UUID
        public let sourceMessageId: UUID
        public let revision: Int
        public let catalogVersion: Int
        public let program: String

        public init(surfaceId: String, messageID: UUID, catalogVersion: Int, program: String) {
            self.surfaceId = surfaceId
            self.anchorMessageId = messageID
            self.sourceMessageId = messageID
            self.revision = 1
            self.catalogVersion = catalogVersion
            self.program = program
        }
    }

    public static func markdown(_ text: String) -> Self {
        .init(kind: "markdown", payload: .init(markdown: text, surface: nil), fallbackText: text)
    }

    public static func surface(_ surface: Surface, fallbackText: String) -> Self {
        .init(kind: "openui", payload: .init(markdown: nil, surface: surface), fallbackText: fallbackText)
    }

    public static func fallback(_ text: String) -> Self {
        .init(kind: "openui", payload: nil, fallbackText: text)
    }

    private init(kind: String, payload: Payload?, fallbackText: String) {
        self.kind = kind
        self.payload = payload
        self.fallbackText = fallbackText
    }

    public init(from decoder: Decoder) throws {
        let fields = try decoder.container(keyedBy: CodingKeys.self)
        kind = try fields.decode(String.self, forKey: .kind)
        fallbackText = try fields.decode(String.self, forKey: .fallbackText)
        payload = try? fields.decode(Payload.self, forKey: .payload)
    }
}

public struct GenerativeReplyStream: Sendable {
    public enum Part: Equatable, Sendable {
        case markdown(String)
        case openUI(program: String, closed: Bool)
    }

    public static let maximumProgramBytes = 8_192
    private static let maxCards = 8
    private static let marker = ChatWidget.openUIFence

    public let attemptID = UUID()
    private var parts: [Part] = []
    private var markdown = ""
    private var pendingLine: [UInt8] = []
    private var program = ""
    private var programBytes = 0
    private var cardCount = 0
    private var fence: Fence?

    private enum Fence: Sendable {
        case code(Character, Int)
        case openUI
    }

    public init() {}

    public mutating func append(_ delta: String) {
        for byte in delta.utf8 {
            pendingLine.append(byte)
            if byte == 0x0A {
                consume(String(decoding: pendingLine, as: UTF8.self))
                pendingLine.removeAll(keepingCapacity: true)
            }
        }
    }

    public func snapshot(final: Bool) -> [Part] {
        var copy = self
        let tail = String(decoding: pendingLine, as: UTF8.self)
        let marker = tail.trimmingCharacters(in: .whitespacesAndNewlines)
        let closesCard: Bool
        if case .openUI = fence { closesCard = marker == "```" } else { closesCard = false }
        if !tail.isEmpty && (final || closesCard) {
            copy.consume(tail)
        } else if fence == nil, !tail.isEmpty, !Self.marker.hasPrefix(marker) {
            copy.markdown += tail
        } else if case .code = fence, !final {
            copy.markdown += tail
        }
        if case .openUI = copy.fence {
            copy.parts.append(.openUI(program: copy.program, closed: false))
        }
        copy.flushMarkdown()
        return copy.parts
    }

    private mutating func consume(_ line: String) {
        let marker = line.trimmingCharacters(in: .whitespacesAndNewlines)
        switch fence {
        case .openUI:
            if marker == "```" {
                parts.append(.openUI(program: program, closed: true))
                fence = nil
                program = ""
                programBytes = 0
            } else {
                programBytes += line.utf8.count
                if programBytes <= Self.maximumProgramBytes, cardCount <= Self.maxCards {
                    program += line
                } else {
                    program = ""
                }
            }
        case let .code(symbol, count):
            markdown += line
            if marker.count >= count, marker.allSatisfy({ $0 == symbol }) {
                fence = nil
            }
        case nil:
            if marker == Self.marker {
                flushMarkdown()
                cardCount += 1
                fence = .openUI
            } else {
                markdown += line
                if let symbol = marker.first, symbol == "`" || symbol == "~" {
                    let count = marker.prefix(while: { $0 == symbol }).count
                    if count >= 3 { fence = .code(symbol, count) }
                }
            }
        }
    }

    private mutating func flushMarkdown() {
        if !markdown.isEmpty {
            parts.append(.markdown(markdown))
            markdown = ""
        }
    }
}
