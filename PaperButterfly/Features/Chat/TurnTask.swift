import Foundation
import PaperButterflyCore

/// 一轮对话按意图分派的执行单元。`DirectTurnExecutor` 只负责路由，
/// 各意图的业务逻辑由对应的 Task 承担。
@MainActor
protocol TurnTask {
    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws
}

/// 能力询问：用户问”你能生图吗”这类问题，直接返回配置状态，不经过模型。
@MainActor
struct CapabilityQueryTask: TurnTask {
    let mediaKind: CreatedMedia.Kind

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        await session.runCapabilityReply(mediaKind, turn: turn)
    }
}

/// 兼容保留：原先 planner 识别的创作路径。
/// 意图路由改为模型驱动后，ChatTurnPlanner.plan 不再返回 .creation，
/// 此类型不再被 DirectTurnExecutor 使用，仅作历史保留。
@MainActor
struct CreationTask: TurnTask {
    let plan: ChatCreationPlan

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        // 直接走 ReplyTask，工具调用由模型决定
        try await ReplyTask(preparation: nil).execute(turn, in: session)
    }
}
