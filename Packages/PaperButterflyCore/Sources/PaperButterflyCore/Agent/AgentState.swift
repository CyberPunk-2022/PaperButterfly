import Foundation

/// Value state for a single answer. No transport, credentials, closures or UI objects.
struct AgentState: Codable, Sendable {
    enum Phase: String, Codable, Sendable { case sampling, dispatch, finalAnswer }
    var phase = Phase.sampling
    var messages: [AgentMessage] = []
    var remaining: Int
    var omitted = 0
    var streaming = true
    var nativeDisabled = false
    var creationInFlight: String?
    var creationMediaCount = 0
    var evidence: String?
    var detector = ToolLoopDetector()
    var progress = ProgressReporter()
    var nativeResults: [String: String] = [:]
    var successfulCreations: Set<String> = []
    var pending: [AgentToolCall] = []
    var reports: [String: String] = [:]
    var deferCreation = false
    var warn = false

    mutating func accept(_ reply: ModelReply, native: Bool, emit: (ChatStreamEvent) -> Void) throws {
        let calls = reply.calls
        messages.append(.assistant(text: reply.text, calls: calls, reasoning: reply.reasoning.isEmpty ? nil : reply.reasoning))
        let actions = calls.filter { $0.name != "report_progress" }
        progress.onlyRounds = actions.isEmpty ? progress.onlyRounds + 1 : 0
        let decision = actions.isEmpty
            ? (progress.onlyRounds > 2 ? ToolLoopDetector.Action.stop : .proceed) : detector.observe(actions)
        if decision == .stop {
            for call in calls {
                messages.append(.result(id: call.id, output: #"{"error":"检测到重复工具调用，本批次未执行。请根据已有结果回复。"}"#))
            }
            emit(.toolLoopStopped)
            phase = .finalAnswer
            return
        }
        warn = decision == .warn
        deferCreation = native && calls.contains { $0.name == "use_native_web_search" }
        pending = calls
        reports = try progress.deliver(calls, emit: emit)
        phase = .dispatch
    }

    mutating func record(_ output: String) {
        messages.append(.result(id: pending.removeFirst().id, output: output))
        if pending.isEmpty {
            if warn {
                messages.append(.notice(AppLocalization.text("检测到重复工具调用。请根据已有结果收尾，只有取得新信息或需要执行不同操作时才继续调用。")))
            }
            reports = [:]
            phase = remaining > 0 ? .sampling : .finalAnswer
        }
    }
}

/// Publish reports first, while still returning tool receipts in the model's original order.
struct ProgressReporter: Codable, Sendable {
    var delivered = Set<String>()
    var onlyRounds = 0

    mutating func deliver(_ calls: [AgentToolCall], emit: (ChatStreamEvent) -> Void) throws -> [String: String] {
        var reports: [String: String] = [:]
        for call in calls where call.name == "report_progress" {
            try Task.checkCancellation()
            let fields = try? JSONDecoder().decode([String: String].self, from: Data(call.arguments.utf8))
            let text = fields?["message"]?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if text.isEmpty || text.unicodeScalars.count > 200 {
                reports[call.id] = #"{"error":"invalid_progress"}"#
            } else if !delivered.insert(text).inserted {
                reports[call.id] = #"{"status":"duplicate"}"#
            } else {
                emit(.progressReport(text))
                reports[call.id] = #"{"status":"delivered"}"#
            }
        }
        return reports
    }
}

struct ToolLoopDetector: Codable, Sendable {
    enum Action { case proceed, warn, stop }

    static let creationActionLimit = 8
    private static let windowSize = 20
    private var recent: [[Signature]] = []

    private struct Signature: Codable, Sendable, Comparable {
        let name: String
        let arguments: String

        static func < (lhs: Self, rhs: Self) -> Bool {
            (lhs.name, lhs.arguments) < (rhs.name, rhs.arguments)
        }
    }

    mutating func observe(_ calls: [AgentToolCall]) -> Action {
        let batch = calls.map {
            Signature(name: $0.name, arguments: Self.canonicalArguments($0.arguments))
        }.sorted()
        recent.append(batch)
        if recent.count > Self.windowSize { recent.removeFirst() }
        let occurrences = recent.count { $0 == batch }
        if occurrences >= 5 { return .stop }
        return occurrences == 3 ? .warn : .proceed
    }

    static func canonicalArguments(_ raw: String) -> String {
        guard let object = try? JSONSerialization.jsonObject(with: Data(raw.utf8), options: .fragmentsAllowed),
              let data = try? JSONSerialization.data(withJSONObject: object, options: [.fragmentsAllowed, .sortedKeys])
        else { return raw.trimmingCharacters(in: .whitespacesAndNewlines) }
        return String(decoding: data, as: UTF8.self)
    }
}
