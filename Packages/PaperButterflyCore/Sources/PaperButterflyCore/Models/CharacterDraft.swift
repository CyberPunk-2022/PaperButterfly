import Foundation

/// The model can only propose text. Photos, bindings and confirmation belong to the client.
public struct CharacterDraft: Codable, Equatable, Sendable {
    public static let toolName = "create_character"
    static let fields: Set<String> = ["name", "setting", "greeting", "scene", "behaviorGuidelines", "storyOutline"]
    static let required = ["name", "setting", "greeting"]
    static func argumentLimit(_ tool: String) -> Int { tool == toolName ? 16_384 : 2_048 }

    public let name: String
    public let setting: String
    public let greeting: String
    public let scene: String
    public let behaviorGuidelines: String
    public let storyOutline: String

    public init?(arguments: String) {
        guard arguments.utf8.count <= Self.argumentLimit(Self.toolName),
              let raw = try? JSONDecoder().decode([String: String].self, from: Data(arguments.utf8)),
              Set(raw.keys).isSubset(of: Self.fields) else { return nil }
        let values = raw.mapValues { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
        guard let name = values["name"], !name.isEmpty, name.unicodeScalars.count <= 80,
              let setting = values["setting"], !setting.isEmpty,
              let greeting = values["greeting"], !greeting.isEmpty else { return nil }
        self.name = name
        self.setting = setting
        self.greeting = greeting
        scene = values["scene"] ?? ""
        behaviorGuidelines = values["behaviorGuidelines"] ?? ""
        storyOutline = values["storyOutline"] ?? ""
    }

    var summary: String {
        AppLocalization.text("已拟好角色草稿，可以预览并修改。", "Your character draft is ready to review and edit.")
    }

    public var historyText: String {
        guard let data = try? JSONEncoder().encode(self) else { return "" }
        return "\n[create_character draft]\n" + String(decoding: data, as: UTF8.self)
    }
}
