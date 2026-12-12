import Foundation
import PaperButterflyCore

/// 一轮对话按意图分派的执行单元。
@MainActor
protocol TurnTask {
    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws
}

/// 能力询问：直接返回配置状态，不经过模型。
@MainActor
struct CapabilityQueryTask: TurnTask {
    let mediaKind: CreatedMedia.Kind

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        await session.runCapabilityReply(mediaKind, turn: turn)
    }
}

/// 创作任务：委托 ReplyTask，工具调用由模型决定。
@MainActor
struct CreationTask: TurnTask {
    let plan: ChatCreationPlan

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        try await ReplyTask(preparation: nil).execute(turn, in: session)
    }
}
