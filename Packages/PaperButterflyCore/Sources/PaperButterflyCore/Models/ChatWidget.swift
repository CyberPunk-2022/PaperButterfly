import Foundation

public enum ChatWidget: Hashable, Sendable {
    case comparison(Comparison)
    case calculator(Calculator)
    case dashboard(ChatDashboard)
    case imageCards(ChatImageCards)
    case profile(Profile)

    public static let fence = "```widget"
    public static let openUIFence = "```openui-lang"
    public static let unavailableText = "暂时无法显示这张卡片。"

    public static func isCardFencePrefix(_ line: String) -> Bool {
        !line.isEmpty && (fence.hasPrefix(line) || openUIFence.hasPrefix(line))
    }

    public static func markdownFence(_ line: String) -> String? {
        guard let symbol = line.first, symbol == "`" || symbol == "~" else { return nil }
        let run = line.prefix { $0 == symbol }
        return run.count >= 3 ? String(run) : nil
    }

    public static func closesMarkdownFence(_ line: String, opening: String) -> Bool {
        line.hasPrefix(opening) && line.allSatisfy { $0 == opening.first }
    }

    private static let limit = 1_000_000_000_000.0

    public struct Comparison: Decodable, Hashable, Sendable {
        public struct Group: Decodable, Hashable, Sendable {
            public let label: String
            public let values: [Double]
        }

        public let title: String
        public let note: String?
        public let unit: String?
        public let series: [String]
        public let groups: [Group]

        var isValid: Bool {
            ChatWidget.label(title) && (note.map { ChatWidget.label($0, max: 180) } ?? true) &&
                (unit?.count ?? 0) <= 12 && (1...4).contains(series.count) && series.allSatisfy { ChatWidget.label($0) } &&
                (1...8).contains(groups.count) && groups.allSatisfy { group in
                    ChatWidget.label(group.label) && group.values.count == series.count &&
                        group.values.allSatisfy { (0...ChatWidget.limit).contains($0) }
                }
        }
    }

    public struct Calculator: Decodable, Hashable, Sendable {
        public struct Input: Decodable, Hashable, Sendable, Identifiable {
            public struct Option: Decodable, Hashable, Sendable {
                public let label: String
                public let value: Double
            }

            public let id: String
            public let label: String
            public let value: Double
            public let min: Double?
            public let max: Double?
            public let options: [Option]?
            public let step: Double?

            public var sliderSteps: Int? {
                guard let step, let min, let max, step > 0, max > min else { return nil }
                let steps = (max - min) / step
                let rounded = steps.rounded()
                guard (1...1000).contains(rounded), abs(steps - rounded) < 0.000001 else { return nil }
                return Int(rounded)
            }

            public func sliderPosition(for number: Double) -> Double? {
                guard let min, let step, let steps = sliderSteps else { return nil }
                return ((number - min) / step).rounded().clamped(to: 0...Double(steps))
            }

            public func sliderValue(at position: Double) -> Double? {
                guard let min, let max, let step, let steps = sliderSteps, position.isFinite else { return nil }
                let tick = position.rounded().clamped(to: 0...Double(steps))
                return tick == Double(steps) ? max : min + tick * step
            }

            public func accepts(_ number: Double) -> Bool {
                guard ChatWidget.number(number) else { return false }
                if let options { return options.contains { $0.value == number } }
                return number >= (min ?? -ChatWidget.limit) && number <= (max ?? ChatWidget.limit)
            }

            fileprivate var isValid: Bool {
                guard id.range(of: #"^[a-zA-Z][a-zA-Z0-9_]{0,23}$"#, options: .regularExpression) != nil,
                      ChatWidget.label(label), accepts(value) else { return false }
                if let options {
                    return min == nil && max == nil && step == nil && (1...8).contains(options.count) &&
                        Set(options.map(\.value)).count == options.count && options.allSatisfy {
                            ChatWidget.label($0.label) && ChatWidget.number($0.value)
                        }
                }
                guard (min.map(ChatWidget.number) ?? true) && (max.map(ChatWidget.number) ?? true) else { return false }
                if let step, let min {
                    guard sliderSteps != nil else { return false }
                    let position = (value - min) / step
                    return abs(position - position.rounded()) < 0.000001
                }
                return step == nil
            }
        }

        public struct Output: Decodable, Hashable, Sendable {
            public let label: String
            public let unit: String?
            public let expr: Expression
        }

        public let title: String
        public let note: String?
        public let inputs: [Input]
        public let outputs: [Output]

        public var initialValues: [String: Double] {
            Dictionary(uniqueKeysWithValues: inputs.map { ($0.id, $0.value) })
        }

        var isValid: Bool {
            let ids = Set(inputs.map(\.id))
            return ChatWidget.label(title) && (note.map { ChatWidget.label($0, max: 180) } ?? true) &&
                (1...6).contains(inputs.count) && ids.count == inputs.count && inputs.allSatisfy(\.isValid) &&
                (1...6).contains(outputs.count) && outputs.allSatisfy {
                    ChatWidget.label($0.label) && ($0.unit?.count ?? 0) <= 12 && $0.expr.references.isSubset(of: ids)
                }
        }
    }

    public indirect enum Expression: Decodable, Hashable, Sendable {
        public enum Operation: String, Decodable, Hashable, Sendable { case add, sub, mul, div }
        case number(Double)
        case input(String)
        case operation(Operation, Expression, Expression)

        private struct Binary: Decodable {
            let op: Operation
            let args: [Expression]
        }

        public init(from decoder: Decoder) throws {
            let container = try decoder.singleValueContainer()
            guard decoder.codingPath.reversed().prefix(while: { $0.stringValue != "expr" }).count <= 12 else {
                throw DecodingError.dataCorruptedError(in: container, debugDescription: "Expression is too deep.")
            }
            if let value = try? container.decode(Double.self), ChatWidget.number(value) {
                self = .number(value)
            } else if let id = try? container.decode(String.self), id.count <= 24 {
                self = .input(id)
            } else {
                let binary = try container.decode(Binary.self)
                guard binary.args.count == 2 else {
                    throw DecodingError.dataCorruptedError(in: container, debugDescription: "Expected two operands.")
                }
                self = .operation(binary.op, binary.args[0], binary.args[1])
            }
        }

        fileprivate var references: Set<String> {
            switch self {
            case .number: []
            case let .input(id): [id]
            case let .operation(_, left, right): left.references.union(right.references)
            }
        }

        public func evaluate(using inputs: [String: Double]) -> Double? {
            switch self {
            case let .number(value): return value
            case let .input(id): return inputs[id]
            case let .operation(op, left, right):
                guard let a = left.evaluate(using: inputs), let b = right.evaluate(using: inputs) else { return nil }
                let result: Double
                switch op {
                case .add: result = a + b
                case .sub: result = a - b
                case .mul: result = a * b
                case .div:
                    guard b != 0 else { return nil }
                    result = a / b
                }
                return ChatWidget.number(result) ? result : nil
            }
        }
    }

    private struct Header: Decodable { let version: Int; let type: String }

    public struct Profile: Decodable, Hashable, Sendable {
        public struct Row: Decodable, Hashable, Sendable {
            public let label: String
            public let value: String
        }

        public struct Portrait: Decodable, Hashable, Sendable {
            public let query: String
            public let aliases: [String]?
        }

        public let title: String
        public let summary: String
        public let rows: [Row]
        public let portrait: Portrait?

        var isValid: Bool {
            ChatWidget.label(title, max: 64) && ChatWidget.label(summary, max: 220)
                && (1...8).contains(rows.count)
                && rows.allSatisfy { ChatWidget.label($0.label, max: 22) && ChatWidget.label($0.value, max: 120) }
                && Set(rows.map { $0.label.trimmingCharacters(in: .whitespaces).lowercased() }).count == rows.count
        }

        public var portraitQuery: String? {
            guard let portrait, ChatWidget.label(portrait.query, max: 140), !portrait.query.contains("://"),
                  (portrait.aliases?.count ?? 0) <= 3,
                  portrait.aliases?.allSatisfy({ ChatWidget.label($0, max: 64) }) ?? true else { return nil }
            let query = Self.words(portrait.query)
            guard names.contains(where: { name in
                query.indices.contains { query.dropFirst($0).starts(with: name) }
            }) else { return nil }
            return portrait.query
        }

        public var portraitSourceQuery: String { "\(title) 百科" }

        public func namesSubject(in text: String) -> Bool {
            let words = Self.words(text)
            return names.contains { name in
                words.indices.contains { words.dropFirst($0).starts(with: name) }
            }
        }

        public func isSubjectPageTitle(_ text: String) -> Bool {
            let subject = text.components(separatedBy: " - ").first?
                .components(separatedBy: " | ").first ?? text
            return names.contains(Self.words(subject))
        }

        public func identifiesPortrait(_ image: ChatWebImage) -> Bool {
            let descriptors = [image.title, image.url.deletingPathExtension().lastPathComponent].compactMap { $0 }
            return descriptors.contains { descriptor in
                let words = Self.words(descriptor)
                return names.contains { name in
                    words.starts(with: name) && words.dropFirst(name.count).allSatisfy {
                        $0.allSatisfy(\.isNumber) || Self.portraitSuffixes.contains($0)
                    }
                }
            }
        }

        public func portraits(in page: WebPageFetchResult) -> [ChatWebImage] {
            let lead = String((page.documentText ?? "").prefix(1_200))
            let names = names
            let namesSubject = namesSubject(in: lead)
            let nameParts = Set(names.filter { $0.count > 1 }.flatMap { $0 }.filter {
                $0.count >= 5 && $0.allSatisfy { $0.isASCII && $0.isLetter }
            })
            return page.images.filter { image in
                if identifiesPortrait(image) { return true }
                if image.title == nil, namesSubject, image.url == page.leadImageURL,
                   let title = page.title, isSubjectPageTitle(title) { return true }
                guard image.title == nil, namesSubject,
                      let part = Self.words(image.url.deletingPathExtension().lastPathComponent).first,
                      nameParts.contains(part) else { return false }
                return Self.words(image.url.deletingPathExtension().lastPathComponent).dropFirst().allSatisfy {
                    $0.allSatisfy(\.isNumber) || Self.portraitSuffixes.contains($0)
                }
            }
        }

        private var names: [[String]] {
            ([title] + Array((portrait?.aliases ?? []).prefix(3))).map(Self.words)
                .filter { !$0.isEmpty && $0.joined().count >= 3 }
        }

        private static func words(_ text: String) -> [String] {
            text.folding(options: .diacriticInsensitive, locale: Locale(identifier: "en_US_POSIX"))
                .lowercased().components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }
        }

        private static let portraitSuffixes: Set<String> = [
            "full", "large", "small", "thumb", "thumbnail", "image", "photo", "portrait", "official", "screenshot",
            "jpg", "jpeg", "png", "webp", "头像", "剧照", "立绘", "角色图", "画像"
        ]

    }

    public static func decode(_ text: String) -> Self? {
        guard text.utf8.count <= 12_000 else { return nil }
        let data = Data(text.utf8)
        let decoder = JSONDecoder()
        guard let header = try? decoder.decode(Header.self, from: data) else { return nil }
        if header.version == 2 && header.type == "image_cards" {
            guard let cards = try? decoder.decode(ChatImageCards.self, from: data), cards.isValid else { return nil }
            return .imageCards(cards)
        }
        if header.version == 2 && header.type == "dashboard" {
            guard let dashboard = try? decoder.decode(ChatDashboard.self, from: data), dashboard.isValid else { return nil }
            return .dashboard(dashboard)
        }
        if header.version == 2 && header.type == "profile" {
            guard let profile = try? decoder.decode(Profile.self, from: data), profile.isValid else { return nil }
            return .profile(profile)
        }
        guard header.version == 1 else { return nil }
        switch header.type {
        case "comparison_chart":
            guard let chart = try? decoder.decode(Comparison.self, from: data), chart.isValid else { return nil }
            return .comparison(chart)
        case "calculator":
            guard let calculator = try? decoder.decode(Calculator.self, from: data), calculator.isValid else { return nil }
            return .calculator(calculator)
        default:
            return nil
        }
    }

    public static func formatted(_ number: Double, unit: String?) -> String {
        let text = number.formatted(.number.precision(.fractionLength(0...4)))
        guard let unit, !unit.isEmpty else { return text }
        return ["¥", "$", "€", "£"].contains(unit) ? unit + text : text + " " + unit
    }

    public var plainText: String {
        switch self {
        case let .comparison(chart):
            let groups = chart.groups.map { group in
                let values = zip(chart.series, group.values).map { "\($0) \(Self.formatted($1, unit: chart.unit))" }
                return group.label + " · " + values.joined(separator: " · ")
            }
            return ([chart.title] + groups + [chart.note].compactMap { $0 }).joined(separator: "\n")
        case let .calculator(calculator):
            let initialValues = calculator.initialValues
            let inputs = calculator.inputs.map { input in
                let value = input.options?.first { $0.value == input.value }?.label ?? Self.formatted(input.value, unit: nil)
                return "\(input.label) \(value)"
            }
            let outputs = calculator.outputs.map { output in
                let value = output.expr.evaluate(using: initialValues).map { Self.formatted($0, unit: output.unit) } ?? "—"
                return "\(output.label) \(value)"
            }
            return ([calculator.title] + inputs + outputs + [calculator.note].compactMap { $0 }).joined(separator: "\n")
        case let .dashboard(dashboard):
            return dashboard.plainText
        case let .imageCards(cards):
            return cards.plainText
        case let .profile(profile):
            return ([profile.title, profile.summary] + profile.rows.map { "\($0.label) \($0.value)" }).joined(separator: "\n")
        }
    }

    /// Preserve the original Markdown around widgets and copy a readable snapshot of their initial values.
    public static func replacingFences(in markdown: String, isStreaming: Bool = false, openUISummary: (String) -> String? = { _ in nil }) -> String {
        guard isStreaming || markdown.contains(fence) || markdown.contains(openUIFence) else { return markdown }
        var lines: [String] = []
        var outerFence: String?
        var cardFence: String?
        var body: [String] = []
        let source = markdown.components(separatedBy: "\n")
        for (index, line) in source.enumerated() {
            let marker = line.trimmingCharacters(in: .whitespacesAndNewlines)
            if let card = cardFence {
                if marker == "```" {
                    let program = body.joined(separator: "\n")
                    let summary = card == fence ? decode(program)?.plainText : openUISummary(program)
                    lines.append(summary ?? unavailableText)
                    cardFence = nil
                    body.removeAll(keepingCapacity: true)
                } else {
                    body.append(line)
                }
            } else if let opening = outerFence {
                lines.append(line)
                if closesMarkdownFence(marker, opening: opening) { outerFence = nil }
            } else if marker == fence || marker == openUIFence {
                cardFence = marker
            } else if !(isStreaming && index == source.count - 1 && isCardFencePrefix(marker)) {
                outerFence = markdownFence(marker)
                lines.append(line)
            }
        }
        if cardFence != nil && !isStreaming { lines.append(unavailableText) }
        return lines.joined(separator: "\n")
    }

    static func number(_ value: Double) -> Bool { (-limit...limit).contains(value) }

    static func label(_ value: String, max: Int = 64) -> Bool {
        !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && value.count <= max && !value.contains(where: \.isNewline)
    }


}

private extension Double {
    func clamped(to range: ClosedRange<Double>) -> Double {
        min(range.upperBound, max(range.lowerBound, self))
    }
}
