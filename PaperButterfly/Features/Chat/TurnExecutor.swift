import Foundation
import PaperButterflyCore

@MainActor
struct PersistedChatTurn {
    let user: MessageEntity
    let assistant: MessageEntity
    let history: [MessageEntity]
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
            let question = turn.user.text
            let route = ChatTurnPlanner.plan(question, attachments: turn.user.imageAttachments.map(\.id)) {
                session.latestImageReferences(in: turn.history)
            }
            let task: any TurnTask
            switch route {
            case .mediaAvailability(let kind):
                task = CapabilityQueryTask(mediaKind: kind)
            case .reply(let reply):
                // plan 现在只返回 .reply 或 .mediaAvailability，.creation 已废弃
                task = ReplyTask(preparation: reply)
            case .creation(let plan):
                // 兼容保留：此 case 已不会被触发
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
