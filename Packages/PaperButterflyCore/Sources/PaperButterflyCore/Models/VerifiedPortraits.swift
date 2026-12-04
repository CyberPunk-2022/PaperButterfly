import Foundation

public enum VerifiedPortraits {
    private struct Entry: Decodable, Sendable {
        let name: String
        let aliases: [String]
        let imageURL: String
        let sourceURL: String
        let sourceTitle: String

        var names: [String] { ([name] + aliases).map(VerifiedPortraits.normalize) }
        var image: ChatWebImage? {
            var image = ChatWebImage(url: imageURL, sourceURL: sourceURL, title: name)
            image?.sourcePageTitle = sourceTitle
            image?.portraitFor = name
            return image
        }
    }

    private static let entries: [Entry] = {
        guard let url = Bundle.module.url(forResource: "verified-portraits", withExtension: "json"),
              let data = try? Data(contentsOf: url) else { return [] }
        return (try? JSONDecoder().decode([Entry].self, from: data)) ?? []
    }()

    public static func forImageQuery(_ query: String) -> ChatWebImage? {
        let subject = normalize(query).replacingOccurrences(
            of: #"\s*(?:的)?(?:官方角色图|角色图|图片|照片|图|剧照)$"#, with: "", options: .regularExpression)
        return entries.first { $0.names.contains(subject) }?.image
    }

    public static func forIntroduction(_ question: String) -> ChatWebImage? {
        let title = normalize(question)
        return entries.first { entry in
            entry.names.contains { name in
                ["\(name)是谁", "谁是\(name)", "介绍一下\(name)", "介绍\(name)", "请介绍一下\(name)"].contains(title)
            }
        }?.image
    }

    private static func normalize(_ text: String) -> String {
        text.precomposedStringWithCompatibilityMapping.lowercased()
            .trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: "？?。！!")))
            .replacingOccurrences(of: #"\s+"#, with: " ", options: .regularExpression)
    }
}
