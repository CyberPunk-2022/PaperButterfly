import SwiftUI
import SwiftData
import PaperButterflyCore

@main
struct PaperButterflyApp: App {
    @StateObject private var container = AppContainer()
    @AppStorage(AppLanguage.preferenceKey) private var language = AppLanguage.chinese
    @State private var modelContainer: ModelContainer?

    init() {
        GenerativeUIPreferences.migrate()
    }

    private func openStore() async throws -> ModelContainer {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("-conversation-search-fixture") {
            let file = FileManager.default.temporaryDirectory.appendingPathComponent("chat-search-\(UUID()).store")
            let store = try PersistenceController.makeModelContainer(at: file)
            try ConversationSearchFixtures.seed(store,
                includeHTML: ProcessInfo.processInfo.arguments.contains("-conversation-search-html"))
            return store
        }
        #endif
        return try await Task.detached(priority: .userInitiated) {
            try PersistenceController.makeModelContainer()
        }.value
    }

    var body: some Scene {
        WindowGroup {
            Group {
                if let modelContainer {
                    RootView().modelContainer(modelContainer)
                } else {
                    ZStack {
                        Color("LaunchBackground").ignoresSafeArea()
                        Image("LaunchButterfly")
                            .resizable().scaledToFit().frame(width: 128, height: 128)
                            .offset(y: -30)
                            .accessibilityHidden(true)
                        Text(language == .english ? "PaperButterfly" : "纸蝴蝶")
                            .font(.title.weight(.semibold))
                            .foregroundStyle(Color("LaunchWordmark"))
                            .offset(y: 44)
                    }
                    .task {
                        do { modelContainer = try await openStore() }
                        catch { fatalError("无法创建本地数据库：\(error.localizedDescription)") }
                    }
                }
            }
            .environmentObject(container)
            .environment(\.locale, language.locale)
        }
    }
}
