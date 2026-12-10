import Foundation
import PaperButterflyCore

/// 一轮对话按意图分派的执行单元。`DirectTurnExecutor` 只负责路由，
/// 各意图的业务逻辑由对应的 Task 承担。
@MainActor
protocol TurnTask {
    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws
}

/// 能力询问：用户问“你能生图吗”这类问题，直接返回配置状态，
/// 不经过模型。
@MainActor
struct CapabilityQueryTask: TurnTask {
    let mediaKind: CreatedMedia.Kind

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        await session.runCapabilityReply(mediaKind, turn: turn)
    }
}

/// 创作执行：planner 识别出的创作计划（生图、视频）。创作步骤
/// 优先交给模型在 react loop 里通过工具派发，模型未派发的部分
/// 由流水线末尾兜底补齐，因此内部复用 ReplyTask 的共享流水线。
@MainActor
struct CreationTask: TurnTask {
    let plan: ChatCreationPlan

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        var task = ReplyTask(preparation: nil, fallbackCreation: plan)
        try await task.execute(turn, in: session)
    }
}
