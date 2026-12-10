import Foundation
import SwiftData

enum PersistenceController {
    static func makeModelContainer(at url: URL? = nil) throws -> ModelContainer {
        let schema = Schema([
            ProviderProfileEntity.self,
            ModelProfileEntity.self,
            ConversationEntity.self,
            TurnEventEntity.self,       // MessageEntity → TurnEventEntity
            CharacterProfileEntity.self
        ])

        if let url {
            return try ModelContainer(for: schema, configurations: [ModelConfiguration(schema: schema, url: url)])
        }
        return try ModelContainer(for: schema)
    }
}
