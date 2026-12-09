import Foundation

public enum AppLanguage: String, CaseIterable, Identifiable, Sendable {
    case chinese = "zh-Hans"
    case english = "en"

    public static let preferenceKey = "application.language"
    public var id: String { rawValue }
    public var locale: Locale { Locale(identifier: rawValue) }
    public var displayName: String {
        switch self {
        case .chinese: "简体中文"
        case .english: "English"
        }
    }

    public static var selected: AppLanguage {
        UserDefaults.standard.string(forKey: preferenceKey).flatMap(AppLanguage.init(rawValue:)) ?? .chinese
    }
}

public enum AppLocalization {
    @TaskLocal public static var turnLanguage: AppLanguage?

    public static var language: AppLanguage { turnLanguage ?? .selected }

    private struct Catalog: Decodable {
        let strings: [String: String]
        let prompts: [String: String]
    }

    private static let catalog: Catalog = {
        guard let url = Bundle.module.url(forResource: "app-localization", withExtension: "json"),
              let bytes = try? Data(contentsOf: url),
              let catalog = try? JSONDecoder().decode(Catalog.self, from: bytes) else {
            preconditionFailure("Missing application localization catalog")
        }
        return catalog
    }()

    public static func text(_ chinese: String, _ english: String? = nil, language: AppLanguage? = nil) -> String {
        guard (language ?? self.language) == .english else { return chinese }
        return english ?? catalog.strings[chinese] ?? chinese
    }

    public static func prompt(_ key: String, chinese: @autoclosure () -> String) -> String {
        guard language == .english else { return chinese() }
        guard let translation = catalog.prompts[key] else {
            assertionFailure("Missing English system prompt: \(key)")
            return chinese()
        }
        return translation
    }
}
