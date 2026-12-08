import SwiftUI
import SwiftData

struct ChatView: View {
    @Environment(\.modelContext) private var modelContext
    @EnvironmentObject private var container: AppContainer
    @Query(filter: #Predicate<ConversationEntity> { $0.characterID == nil },
           sort: \ConversationEntity.updatedAt, order: .reverse)
    private var conversations: [ConversationEntity]
    @Query(sort: \ModelProfileEntity.updatedAt, order: .reverse)
    private var models: [ModelProfileEntity]
    @Query(sort: \ProviderProfileEntity.updatedAt, order: .reverse)
    private var providers: [ProviderProfileEntity]

    @State private var navigationPath: [UUID] = []
    @State private var draftConversation: ConversationEntity?
    @State private var errorMessage: String?
    @State private var conversationToRename: ConversationEntity?

    var body: some View {
        NavigationStack(path: $navigationPath) {
            Group {
                if models.isEmpty {
                    ContentUnavailableView(
                        "尚未配置模型",
                        systemImage: "server.rack",
                        description: Text("请先在设置中添加服务商和模型。")
                    )
                } else if conversations.isEmpty {
                    ContentUnavailableView(
                        "还没有对话",
                        systemImage: "message",
                        description: Text("点击右上角按钮开始新对话。")
                    )
                } else {
                    List {
                        ForEach(conversations) { conversation in
                            NavigationLink(value: conversation.id) {
                                ConversationRow(conversation: conversation)
                            }
                            .contextMenu {
                                Button("修改标题", systemImage: "pencil") {
                                    conversationToRename = conversation
                                }
                            }
                            .swipeActions(edge: .leading, allowsFullSwipe: false) {
                                Button("改名", systemImage: "pencil") {
                                    conversationToRename = conversation
                                }
                                .tint(.accentColor)
                            }
                        }
                        .onDelete(perform: deleteConversations)
                    }
                }
            }
            .navigationTitle("纸蝴蝶")
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button("新对话", systemImage: "square.and.pencil") {
                        createConversation()
                    }
                    .disabled(defaultModel == nil)
                }
            }
            .navigationDestination(for: UUID.self) { conversationID in
                if let configuration = configuration(for: conversationID) {
                    ConversationView(
                        conversation: configuration.conversation,
                        model: configuration.model,
                        provider: configuration.provider,
                        availableModels: models,
                        availableProviders: providers,
                        container: container,
                        modelContext: modelContext
                    )
                } else {
                    ContentUnavailableView(
                        "无法打开对话",
                        systemImage: "exclamationmark.triangle",
                        description: Text("对话使用的模型配置已经不存在。")
                    )
                }
            }

            .onChange(of: navigationPath) { _, path in
                if path.isEmpty { draftConversation = nil }
            }
            .sheet(item: $conversationToRename) { conversation in
                ConversationTitleEditor(conversation: conversation)
            }
            .alert(
                "操作失败",
                isPresented: Binding(
                    get: { errorMessage != nil },
                    set: { if !$0 { errorMessage = nil } }
                )
            ) {
                Button("好", role: .cancel) {}
            } message: {
                Text(errorMessage ?? "未知错误")
            }
        }
    }

    private var defaultModel: ModelProfileEntity? {
        models.first(where: \.isDefault) ?? models.first
    }

    private func createConversation() {
        guard let model = defaultModel else {
            return
        }

        let conversation = ConversationEntity(
            title: "新对话",
            modelProfileID: model.id
        )
        draftConversation = conversation
        navigationPath.append(conversation.id)
    }

    private func configuration(for conversationID: UUID) -> ConversationConfiguration? {
        let draft = draftConversation.flatMap { $0.id == conversationID ? $0 : nil }
        guard let conversation = draft ?? conversations.first(where: { $0.id == conversationID }),
              let model = models.first(where: { $0.id == conversation.modelProfileID }),
              let provider = providers.first(where: { $0.id == model.providerID }) else {
            return nil
        }

        return ConversationConfiguration(
            conversation: conversation,
            model: model,
            provider: provider
        )
    }

    private func deleteConversations(at offsets: IndexSet) {
        let removed = offsets.map { conversations[$0] }
        let ids = removed.map(\.id)
        do {
            for conversation in removed {
                let conversationID = conversation.id
                let descriptor = FetchDescriptor<MessageEntity>(
                    predicate: #Predicate { $0.conversationID == conversationID }
                )
                try modelContext.fetch(descriptor).forEach(modelContext.delete)
                modelContext.delete(conversation)
            }
            try modelContext.save()
            ids.forEach(ImageAttachmentStore.removeConversationFiles)
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private struct ConversationConfiguration {
    let conversation: ConversationEntity
    let model: ModelProfileEntity
    let provider: ProviderProfileEntity
}

private struct ConversationRow: View {
    let conversation: ConversationEntity

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(conversation.title)
                .font(.headline)
                .lineLimit(1)
            Text(ConversationRelativeTimeFormatter.string(from: conversation.updatedAt))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
    }
}

private enum ConversationRelativeTimeFormatter {
    static func string(from date: Date, now: Date = Date()) -> String {
        let interval = max(0, now.timeIntervalSince(date))

        switch interval {
        case ..<60:
            return "刚刚"
        case ..<3_600:
            return "\(Int(interval / 60)) 分钟前"
        case ..<86_400:
            return "\(Int(interval / 3_600)) 小时前"
        case ..<604_800:
            return "\(Int(interval / 86_400)) 天前"
        default:
            return date.formatted(
                .dateTime
                    .year()
                    .month(.twoDigits)
                    .day(.twoDigits)
            )
        }
    }
}
