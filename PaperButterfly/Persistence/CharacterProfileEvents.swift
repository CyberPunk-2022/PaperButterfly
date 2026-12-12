import Foundation
import SwiftData
import PaperButterflyCore

extension CharacterProfileEntity {
    @MainActor
    func prepareOpening(for conversation: ConversationEntity, in context: ModelContext) throws {
        let conversationID = conversation.id
        let userKind = TurnEventKind.userMessage.rawValue
        var firstUser = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { $0.conversationID == conversationID && $0.kindRawValue == userKind },
            sortBy: [SortDescriptor(\.seq)]
        )
        firstUser.fetchLimit = 1
        let openingBoundary = try context.fetch(firstUser).first?.seq ?? Int64.max
        let agentKind = TurnEventKind.agentMessage.rawValue
        let candidates = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate {
                $0.conversationID == conversationID && $0.kindRawValue == agentKind && $0.seq < openingBoundary
            },
            sortBy: [SortDescriptor(\.seq)]
        )
        let opening = try context.fetch(candidates).first { event in
            guard let payload = event.decode(AgentMessagePayload.self) else { return false }
            return payload.isFinalAnswer && payload.status == .completed
        }
        if let opening {
            if var payload = opening.decode(AgentMessagePayload.self), payload.text != greeting {
                payload.text = greeting
                opening.payloadJSON = String(decoding: try JSONEncoder().encode(payload), as: UTF8.self)
            }
        } else {
            let payload = AgentMessagePayload(text: greeting, phase: .finalAnswer, status: .completed)
            // Regular events start at 1. Insert before the first user message without renumbering history.
            guard let event = TurnEventEntity.make(conversationID: conversationID, seq: 0,
                                                   kind: .agentMessage, payload: payload) else {
                throw TurnEventStoreError.encodingFailed
            }
            event.createdAt = conversation.createdAt
            context.insert(event)
        }
    }
}
