import Foundation
import PaperButterflyCore

/// 一次 turn 执行所需的完整上下文。
/// user / agentSlot / history 全部来自 TurnEventStore，不再持有 MessageEntity。
@MainActor
struct PersistedChatTurn {
    /// 用户消息事件（kind = userMessage）
    let user: TurnEvent
    /// 用户附件事件（kind = userAttachment）
    let attachments: [TurnEvent]
    /// 助手消息的 event entity（用于写回结果事件）
    let agentEventRef: TurnEventEntity
    /// 历史 turns（供上下文组装）
    let history: [TurnView]
    let model: ModelProfileEntity
    let provider: ProviderProfileEntity
    let shouldGenerateInitialTitle: Bool
    let draftTransportData: [UUID: Data]
}

@MainActor
struct TurnHandle {
    let completion: Task<Void, Error>
    let cancel: () -> Void
}

@MainActor
protocol TurnExecutor {
    var mode: TurnExecutionMode { get }
    func start(_ turn: PersistedChatTurn, in session: ChatSessionController) -> TurnHandle
}

/// 意图路由层。把用户消息交给 `ChatTurnPlanner` 识别路由，
/// 选择对应的 `TurnTask` 执行，自身不包含业务逻辑。
@MainActor
struct DirectTurnExecutor: TurnExecutor {
    let mode = TurnExecutionMode.direct

    func start(_ turn: PersistedChatTurn, in session: ChatSessionController) -> TurnHandle {
        Self.localTask {
            guard case .userMessage(let userPayload) = turn.user.payload else { return }
            let question = userPayload.text
            let attachmentIDs = turn.attachments.compactMap { event -> UUID? in
                guard case .userAttachment(let p) = event.payload else { return nil }
                return p.id
            }
            let route = ChatTurnPlanner.plan(question, attachments: attachmentIDs) {
                session.latestImageReferences(in: turn.history)
            }
            let task: any TurnTask
            switch route {
            case .mediaAvailability(let kind):
                task = CapabilityQueryTask(mediaKind: kind)
            case .reply(let reply):
                task = ReplyTask(preparation: reply)
            case .creation(let plan):
                task = CreationTask(plan: plan)
            }
            try await task.execute(turn, in: session)
        }
    }

    static func localTask(_ operation: @escaping @MainActor () async throws -> Void) -> TurnHandle {
        let language = AppLanguage.selected
        let task = Task { try await AppLocalization.$turnLanguage.withValue(language, operation: operation) }
        return TurnHandle(completion: task, cancel: { task.cancel() })
    }
}
