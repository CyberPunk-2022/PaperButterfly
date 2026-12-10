import Foundation
import SwiftData
import PaperButterflyCore

/// CharacterProfileEntity 与事件流交互的方法，
/// 分离到单独文件避免 PersistenceModels.swift 中 @Model 宏扩展的编译顺序问题。
extension CharacterProfileEntity {
    /// 写入角色开场白事件
    @MainActor
    static func writeOpening(_ greeting: String, conversationID: UUID, context: ModelContext) throws {
        let store = TurnEventStore(context: context)
        let payload = AgentMessagePayload(text: greeting, phase: .finalAnswer, status: .completed)
        _ = try store.append(.agentMessage, payload: payload, to: conversationID)
    }

    /// 更新角色开场白事件文字
    @MainActor
    static func updateOpening(_ greeting: String, conversationID: UUID, context: ModelContext) throws {
        let store = TurnEventStore(context: context)
        guard let openingEntity = try store.events(.agentMessage, in: conversationID).first,
              case .agentMessage(let p) = openingEntity.toTurnEvent()?.payload else { return }
        let updated = AgentMessagePayload(text: greeting, phase: .finalAnswer, status: .completed,
                                          modelIdentifier: p.modelIdentifier)
        guard let data = try? JSONEncoder().encode(updated),
              let json = String(data: data, encoding: .utf8) else { return }
        openingEntity.payloadJSON = json
    }
}
