import Foundation

/// The help skill exposes a topic index. The character skill describes a typed draft tool.
public struct BundledSkill: Sendable {
    static let toolName = "read_skill"
    private static let name = "paperbutterfly-docs"
    private let summary: String
    private let guidance: String
    let topics: [String: String]

    private static let guides = load(name)
    private static let creators = load("character-creator")

    private static func load(_ name: String) -> [AppLanguage: Self] {
        Dictionary(uniqueKeysWithValues: AppLanguage.allCases.compactMap { language -> (AppLanguage, Self)? in
            guard let url = Bundle.module.url(forResource: "SKILL", withExtension: "md",
                                              subdirectory: "Skills/\(language.rawValue)/\(name)"),
                  let text = try? String(contentsOf: url, encoding: .utf8),
                  let guide = Self(markdown: text, name: name) else { return nil }
            return (language, guide)
        })
    }

    public static var characterCreator: Self? { creators[AppLocalization.language] }

    var characterDefinition: WebResearchTool? {
        guard Set(topics.keys) == CharacterDraft.fields else { return nil }
        return .function(CharacterDraft.toolName, summary + " " + guidance, topics, required: CharacterDraft.required)
    }

    public static var paperButterflyDocs: Self? { guides[AppLocalization.language] }

    // The only supported format is our single-line front matter and level-two topic headings.
    init?(markdown: String, name: String = "paperbutterfly-docs") {
        let prefix = "---\nname: \(name)\ndescription: "
        let text = markdown.replacingOccurrences(of: "\r\n", with: "\n")
        guard text.hasPrefix(prefix) else { return nil }
        let parts = String(text.dropFirst(prefix.count)).components(separatedBy: "\n---\n")
        guard parts.count == 2, !parts[0].isEmpty else { return nil }
        summary = parts[0]
        let sections = parts[1].components(separatedBy: "\n## ")
        guidance = sections[0].trimmingCharacters(in: .whitespacesAndNewlines)
        var topics = [String: String]()
        for section in sections.dropFirst() {
            let pair = section.split(separator: "\n", maxSplits: 1, omittingEmptySubsequences: false)
            guard pair.count == 2 else { return nil }
            let id = String(pair[0])
            let body = pair[1].trimmingCharacters(in: .whitespacesAndNewlines)
            guard !id.isEmpty, !body.isEmpty, topics[id] == nil else { return nil }
            topics[id] = body
        }
        guard !topics.isEmpty, !guidance.isEmpty else { return nil }
        self.topics = topics
    }

    var definition: WebResearchTool {
        .function(Self.toolName, summary, ["name": Self.name, "topic": topics.keys.sorted().joined(separator: ", ")])
    }

    func read(arguments: String) -> String {
        guard let fields = try? JSONDecoder().decode([String: String].self, from: Data(arguments.utf8)),
              fields.count == 2, fields["name"] == Self.name, let topic = fields["topic"],
              let body = topics[topic] else { return #"{"error":"invalid_skill_or_topic"}"# }
        return "PaperButterfly (iOS) · \(topic)\n\(guidance)\n\n\(body)"
    }
}
