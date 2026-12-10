import Foundation

/// 一轮对话执行进度的持久化记录。进程被杀后，客户端凭这份记录判断
/// 中断位置，跳过已完成的步骤。与 Android 端的 `TurnExecutionRecord`
/// 字段和枚举值对齐，两端共享测试样例。
public struct TurnExecutionRecord: Codable, Sendable, Equatable {
    public enum Phase: String, Codable, Sendable, Equatable {
        case prefetch
        case contextAssembly
        case modelRequest
        case creation
        case finished
    }

    public var phase: Phase
    public var steps: [StepRecord]
    public var interrupted: Bool
    public var ledger: [ToolDispatchEntry]

    public init(
        phase: Phase = .contextAssembly,
        steps: [StepRecord] = [],
        interrupted: Bool = false,
        ledger: [ToolDispatchEntry] = []
    ) {
        self.phase = phase
        self.steps = steps
        self.interrupted = interrupted
        self.ledger = ledger
    }

    /// 恢复时使用：记录显示创作阶段中断时，返回尚未完成或已失败的账本条目。
    public var unfinishedLedgerEntries: [ToolDispatchEntry] {
        ledger.filter { $0.status != .completed }
    }

    public mutating func begin(_ kind: StepRecord.Kind, summary: String? = nil) {
        steps.append(StepRecord(kind: kind, status: .running, summary: summary))
    }

    public mutating func finish(_ kind: StepRecord.Kind, failed: Bool = false) {
        if let index = steps.lastIndex(where: { $0.kind == kind && $0.status == .running }) {
            steps[index].status = failed ? .failed : .completed
        }
    }
}

public struct StepRecord: Codable, Sendable, Equatable, Identifiable {
    public enum Kind: String, Codable, Sendable, Equatable {
        case imageSearch
        case imageUnderstanding
        case pageFetch
        case modelRequest
        case imageCreation
        case videoCreation
    }

    public enum Status: String, Codable, Sendable, Equatable {
        case pending
        case running
        case completed
        case failed
    }

    public var id: UUID
    public var kind: Kind
    public var status: Status
    public var summary: String?

    public init(id: UUID = UUID(), kind: Kind, status: Status, summary: String? = nil) {
        self.id = id
        self.kind = kind
        self.status = status
        self.summary = summary
    }
}

/// 统一工具账本条目。planner 兜底与模型主动调用都写同一账本，
/// 替代此前 `dispatched` 集合与 `toolLoopStopped` 布尔值的配合判断。
public struct ToolDispatchEntry: Codable, Sendable, Equatable, Identifiable {
    public enum Trigger: String, Codable, Sendable, Equatable {
        case plannerFallback
        case modelRequested
    }

    public enum Status: String, Codable, Sendable, Equatable {
        case pending
        case running
        case completed
        case failed
    }

    public var id: UUID
    public var kind: CreatedMedia.Kind
    public var trigger: Trigger
    public var status: Status

    public init(id: UUID = UUID(), kind: CreatedMedia.Kind, trigger: Trigger, status: Status = .pending) {
        self.id = id
        self.kind = kind
        self.trigger = trigger
        self.status = status
    }
}

public struct ToolDispatchLedger: Sendable, Equatable {
    public var entries: [ToolDispatchEntry]

    public init(entries: [ToolDispatchEntry] = []) {
        self.entries = entries
    }

    /// 从持久化记录重建账本。
    public init(record: TurnExecutionRecord) {
        self.entries = record.ledger
    }

    public var modelInitiatedAny: Bool {
        entries.contains { $0.trigger == .modelRequested }
    }

    public func completedKinds() -> Set<CreatedMedia.Kind> {
        Set(entries.filter { $0.status == .completed }.map(\.kind))
    }

    public mutating func record(_ kind: CreatedMedia.Kind, trigger: ToolDispatchEntry.Trigger) -> ToolDispatchEntry {
        let entry = ToolDispatchEntry(kind: kind, trigger: trigger, status: .running)
        entries.append(entry)
        return entry
    }

    public mutating func complete(_ kind: CreatedMedia.Kind) {
        if let index = entries.lastIndex(where: { $0.kind == kind && $0.status == .running }) {
            entries[index].status = .completed
        }
    }

    public mutating func fail(_ kind: CreatedMedia.Kind) {
        if let index = entries.lastIndex(where: { $0.kind == kind && $0.status == .running }) {
            entries[index].status = .failed
        }
    }

    /// 替代 `toolLoopStopped` + `dispatched` 的联合判断：本轮某个媒体类型
    /// 是否已由模型主动派发（无论成败）。
    public func modelDispatched(_ kind: CreatedMedia.Kind) -> Bool {
        entries.contains { $0.kind == kind && $0.trigger == .modelRequested }
    }

    public func snapshot() -> [ToolDispatchEntry] { entries }
}
