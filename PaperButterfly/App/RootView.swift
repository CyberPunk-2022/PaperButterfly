import SwiftUI

struct RootView: View {
    @State private var selectedTab = Tab.chats
    private enum Tab { case chats, characters, settings }

    var body: some View {
        TabView(selection: $selectedTab) {
            ChatView()
                .tag(Tab.chats)
                .tabItem {
                    Label("对话", systemImage: "message")
                }

            CharacterChatsView()
                .tag(Tab.characters)
                .tabItem {
                    Label("角色", systemImage: "person.crop.circle")
                }

            SettingsView()
                .tag(Tab.settings)
                .tabItem {
                    Label("设置", systemImage: "gearshape")
                }
        }
        .environment(\.openChatSettings, { selectedTab = .settings })
    }
}

extension EnvironmentValues {
    @Entry var openChatSettings: () -> Void = {}
}
