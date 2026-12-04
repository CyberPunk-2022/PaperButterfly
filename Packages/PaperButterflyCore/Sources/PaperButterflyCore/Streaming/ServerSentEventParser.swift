import Foundation

public struct ServerSentEvent: Equatable, Sendable {
    public var event: String?
    public var data: String
    public var id: String?

    public init(event: String? = nil, data: String, id: String? = nil) {
        self.event = event
        self.data = data
        self.id = id
    }
}

public struct ServerSentEventParser: Sendable {
    private var event: String?
    private var dataLines: [String] = []
    private var id: String?

    public init() {}

    public mutating func consume(line: String) -> ServerSentEvent? {
        guard !line.isEmpty else {
            return dispatch()
        }

        guard !line.hasPrefix(":") else {
            return nil
        }

        let field: Substring
        let value: Substring

        if let separator = line.firstIndex(of: ":") {
            field = line[..<separator]
            let valueStart = line.index(after: separator)
            let rawValue = line[valueStart...]
            value = rawValue.first == " " ? rawValue.dropFirst() : rawValue
        } else {
            field = Substring(line)
            value = ""
        }

        switch field {
        case "event":
            event = String(value)
        case "data":
            dataLines.append(String(value))
        case "id":
            id = String(value)
        default:
            break
        }

        return nil
    }

    public mutating func finish() -> ServerSentEvent? {
        dispatch()
    }

    private mutating func dispatch() -> ServerSentEvent? {
        guard !dataLines.isEmpty else {
            event = nil
            id = nil
            return nil
        }

        let serverEvent = ServerSentEvent(
            event: event,
            data: dataLines.joined(separator: "\n"),
            id: id
        )

        event = nil
        dataLines.removeAll(keepingCapacity: true)
        id = nil
        return serverEvent
    }
}
