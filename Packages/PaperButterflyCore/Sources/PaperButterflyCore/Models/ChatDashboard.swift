import Foundation

public struct ChatDashboard: Decodable, Hashable, Sendable {
    public let title: String
    public let note: String?
    public let sections: [Section]

    var isValid: Bool {
        ChatWidget.label(title) && (note.map { ChatWidget.label($0, max: 180) } ?? true) &&
            (1...6).contains(sections.count) && sections.allSatisfy(\.isValid) &&
            sections.reduce(0) { $0 + $1.sectionCount } <= 24
    }

    var plainText: String {
        ([title] + sections.map(\.plainText) + [note].compactMap { $0 }).joined(separator: "\n\n")
    }

    public indirect enum Section: Decodable, Hashable, Sendable {
        case comparison(ChatWidget.Comparison)
        case calculator(ChatWidget.Calculator)
        case metrics(Metrics)
        case trend(Trend)
        case form(Form)
        case flowchart(ChatFlowchart)
        case tabs(Tabs)

        private enum CodingKeys: String, CodingKey { case type }
        private enum Kind: String, Decodable { case comparison_chart, calculator, metrics, trend, form, flowchart, tabs }

        public init(from decoder: Decoder) throws {
            let container = try decoder.container(keyedBy: CodingKeys.self)
            switch try container.decode(Kind.self, forKey: .type) {
            case .comparison_chart: self = .comparison(try ChatWidget.Comparison(from: decoder))
            case .calculator: self = .calculator(try ChatWidget.Calculator(from: decoder))
            case .metrics: self = .metrics(try Metrics(from: decoder))
            case .trend: self = .trend(try Trend(from: decoder))
            case .form: self = .form(try Form(from: decoder))
            case .flowchart: self = .flowchart(try ChatFlowchart(from: decoder))
            case .tabs:
                guard decoder.codingPath.count == 2 else {
                    throw DecodingError.dataCorruptedError(forKey: .type, in: container, debugDescription: "Tabs must be a top-level section.")
                }
                self = .tabs(try Tabs(from: decoder))
            }
        }

        fileprivate var isValid: Bool {
            switch self {
            case let .comparison(value): value.isValid
            case let .calculator(value): value.isValid
            case let .metrics(value): value.isValid
            case let .trend(value): value.isValid
            case let .form(value): value.isValid
            case let .flowchart(value): value.isValid
            case let .tabs(value): value.isValid
            }
        }

        fileprivate var sectionCount: Int {
            guard case let .tabs(group) = self else { return 1 }
            return 1 + group.tabs.reduce(0) { $0 + $1.sections.count }
        }

        fileprivate var plainText: String {
            switch self {
            case let .comparison(value): ChatWidget.comparison(value).plainText
            case let .calculator(value): ChatWidget.calculator(value).plainText
            case let .metrics(value):
                ([value.title] + value.items.map { item in
                    [item.label, item.value, item.detail].compactMap { $0 }.joined(separator: " · ")
                }).joined(separator: "\n")
            case let .trend(value):
                ([value.title] + value.labels.enumerated().map { index, label in
                    let points = value.series.map { "\($0.name) \(ChatWidget.formatted($0.values[index], unit: value.unit))" }
                    return ([label] + points).joined(separator: " · ")
                }).joined(separator: "\n")
            case let .flowchart(value): value.plainText
            case let .form(value):
                ([value.title] + value.fields.map { field in
                    let option = field.options?.first { $0.value == field.value }?.label
                    return "\(field.label) · \(option ?? field.value)"
                }).joined(separator: "\n")
            case let .tabs(value):
                ([value.title] + value.tabs.map { pane in
                    ([pane.label] + pane.sections.map(\.plainText)).joined(separator: "\n")
                }).joined(separator: "\n\n")
            }
        }
    }

    public struct Metrics: Decodable, Hashable, Sendable {
        public struct Item: Decodable, Hashable, Sendable {
            public let label: String
            public let value: String
            public let detail: String?
        }

        public let title: String
        public let items: [Item]

        fileprivate var isValid: Bool {
            ChatWidget.label(title) && (1...6).contains(items.count) && items.allSatisfy { item in
                ChatWidget.label(item.label) && ChatWidget.label(item.value, max: 32) &&
                    (item.detail.map { ChatWidget.label($0, max: 80) } ?? true)
            }
        }
    }

    public struct Trend: Decodable, Hashable, Sendable {
        public struct Series: Decodable, Hashable, Sendable {
            public let name: String
            public let values: [Double]
        }

        public let title: String
        public let unit: String?
        public let labels: [String]
        public let series: [Series]

        fileprivate var isValid: Bool {
            ChatWidget.label(title) && (unit?.count ?? 0) <= 12 &&
                (2...24).contains(labels.count) && labels.allSatisfy { ChatWidget.label($0, max: 24) } &&
                (1...4).contains(series.count) && series.allSatisfy {
                    ChatWidget.label($0.name) && $0.values.count == labels.count && $0.values.allSatisfy(ChatWidget.number)
                }
        }

        public var bounds: ClosedRange<Double> {
            let values = series.flatMap(\.values)
            let lower = values.min() ?? 0
            let upper = values.max() ?? 0
            if lower == upper {
                let padding = max(1, abs(lower) * 0.1)
                return (lower - padding)...(upper + padding)
            }
            return lower...upper
        }
    }

    public struct Tabs: Decodable, Hashable, Sendable {
        public struct Pane: Decodable, Hashable, Sendable {
            public let label: String
            public let sections: [Section]
        }

        public let title: String
        public let tabs: [Pane]

        fileprivate var isValid: Bool {
            ChatWidget.label(title) && (2...4).contains(tabs.count) &&
                Set(tabs.map(\.label)).count == tabs.count && tabs.allSatisfy {
                    ChatWidget.label($0.label, max: 24) && (1...4).contains($0.sections.count) &&
                        $0.sections.allSatisfy(\.isValid)
                }
        }
    }

    public struct Form: Decodable, Hashable, Sendable {
        public struct Field: Decodable, Hashable, Sendable, Identifiable {
            public enum Kind: String, Decodable, Hashable, Sendable { case text, number, select, toggle }

            public struct Option: Decodable, Hashable, Sendable {
                public let label: String
                public let value: String
            }

            public let id: String
            public let label: String
            public let kind: Kind
            public let value: String
            public let required: Bool?
            public let options: [Option]?

            fileprivate var isValid: Bool {
                guard id.range(of: #"^[a-zA-Z][a-zA-Z0-9_]{0,23}$"#, options: .regularExpression) != nil,
                      ChatWidget.label(label) else { return false }
                if kind == .select {
                    guard let options, (1...8).contains(options.count),
                          Set(options.map(\.value)).count == options.count,
                          options.allSatisfy({ ChatWidget.label($0.label) && ChatWidget.label($0.value) })
                    else { return false }
                } else if options != nil {
                    return false
                }
                return value.isEmpty && (kind == .text || kind == .number) || exportValue(value) != nil
            }

            private static let decimal = #"^[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?$"#

            fileprivate func exportValue(_ raw: String) -> (any Sendable)? {
                guard raw.utf8.count <= 1200, raw.count <= 400 else { return nil }
                switch kind {
                case .text: return required == true && raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : raw
                case .number:
                    if raw.isEmpty { return required == true ? nil : NSNull() }
                    guard raw.range(of: Self.decimal, options: .regularExpression) != nil,
                          let number = Double(raw), ChatWidget.number(number) else { return nil }
                    return number
                case .select: return options?.contains { $0.value == raw } == true ? raw : nil
                case .toggle:
                    guard raw == "true" || raw == "false" else { return nil }
                    return raw == "true"
                }
            }
        }

        public let title: String
        public let fields: [Field]

        public var initialValues: [String: String] {
            Dictionary(uniqueKeysWithValues: fields.map { ($0.id, $0.value) })
        }

        fileprivate var isValid: Bool {
            ChatWidget.label(title) && (1...6).contains(fields.count) &&
                Set(fields.map(\.id)).count == fields.count && fields.allSatisfy(\.isValid)
        }

        public func configurationJSON(using values: [String: String]) -> String? {
            var object: [String: Any] = [:]
            for field in fields {
                guard let value = field.exportValue(values[field.id] ?? field.value) else { return nil }
                object[field.id] = value
            }
            guard let data = try? JSONSerialization.data(withJSONObject: object, options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
            else { return nil }
            return String(decoding: data, as: UTF8.self)
        }
    }

}
