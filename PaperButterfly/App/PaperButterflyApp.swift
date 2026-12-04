import SwiftUI
import SwiftData

@main
struct PaperButterflyApp: App {
    @StateObject private var container = AppContainer()
    private let modelContainer: ModelContainer

    init() {
        GenerativeUIPreferences.migrate()
        do {
            modelContainer = try PersistenceController.makeModelContainer()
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
