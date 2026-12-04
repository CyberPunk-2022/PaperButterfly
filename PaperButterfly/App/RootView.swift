import SwiftUI

struct RootView: View {
    var body: some View {
        TabView {
            ChatView()
                .tabItem {
                    Label("对话", systemImage: "message")
                }

            CharacterChatsView()
                .tabItem {
                    Label("角色", systemImage: "person.crop.circle")
                }

            SettingsView()
                .tabItem {
                    Label("设置", systemImage: "gearshape")
                }
        }
    }
}
