import SwiftUI
import SwiftData

@main
struct PaperButterflyApp: App {
    @StateObject private var container = AppContainer()
    private let modelContainer: ModelContainer

    init() {
        GenerativeUIPreferences.migrate()
        do {
            #if DEBUG
            if ProcessInfo.processInfo.arguments.contains("-conversation-search-fixture") {
                let file = FileManager.default.temporaryDirectory.appendingPathComponent("chat-search-\(UUID()).store")
                modelContainer = try PersistenceController.makeModelContainer(at: file)
                try ConversationSearchFixtures.seed(modelContainer,
                    includeHTML: ProcessInfo.processInfo.arguments.contains("-conversation-search-html"))
            } else {
                modelContainer = try PersistenceController.makeModelContainer()
            }
            #else
            modelContainer = try PersistenceController.makeModelContainer()
            #endif
        } catch {
            fatalError("无法创建本地数据库：\(error.localizedDescription)")
        }
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(container)
        }
        .modelContainer(modelContainer)
    }
}
