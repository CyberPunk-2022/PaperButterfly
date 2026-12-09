import PaperButterflyCore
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

    @State private var navigationPath: [ChatSearchDestination] = []
    @State private var search = ConversationSearchState()
    @FocusState private var searchFocused: Bool
    @State private var draftConversation: ConversationEntity?
    @State private var errorMessage: String?
    @State private var conversationToRename: ConversationEntity?

    var body: some View {
        NavigationStack(path: $navigationPath) {
            ConversationSearchList(search: search, focused: $searchFocused, grouped: true) {
                if search.query.isEmpty {
                    ForEach(conversations) { conversation in
                        conversationLink(conversation, result: nil)
                    }
                } else if !search.hasError, let results = search.results {
                    ForEach(results) { result in
                        if let conversation = conversations.first(where: { $0.id == result.id }) {
                            conversationLink(conversation, result: result)
                        }
                    }
                }
            } feedback: {
                if search.query.isEmpty {
                    if conversations.isEmpty && models.isEmpty {
                        ContentUnavailableView(
                            "尚未配置模型", systemImage: "server.rack",
                            description: Text("请先在设置中添加服务商和模型。")
                        )
                    } else if conversations.isEmpty {
                        ContentUnavailableView(
                            "还没有对话", systemImage: "message",
                            description: Text("点击右上角按钮开始新对话。")
                        )
                    }
                } else if search.hasError {
                    ContentUnavailableView("搜索失败，请重试", systemImage: "exclamationmark.triangle")
                } else if search.results == nil {
                    ProgressView()
                } else if search.results?.isEmpty == true {
                    ContentUnavailableView("没有找到相关对话", systemImage: "magnifyingglass")
                }
            }
            .task(id: searchRevision) {
                await search.refresh(searchRevision.query, context: modelContext, characters: false)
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
            .navigationDestination(for: ChatSearchDestination.self) { destination in
                switch destination {
                case let .matches(target):
                    ConversationSearchMatchesView(destination: target, search: search, onCancel: {
                        search.text = ""
                        navigationPath.removeAll()
                    }, onOpen: { conversationID, messageID in
                        navigationPath.append(.chat(conversationID: conversationID, messageID: messageID))
                    })
                case let .chat(conversationID, messageID):
                    conversationDestination(conversationID, messageID: messageID)
                        .toolbar(.visible, for: .navigationBar)
                }
            }

            .onChange(of: navigationPath) { _, path in
                searchFocused = false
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
        navigationPath.append(.chat(conversationID: conversation.id))
    }

    @ViewBuilder
    private func conversationDestination(_ conversationID: UUID, messageID: UUID?) -> some View {
        if let configuration = configuration(for: conversationID) {
            ConversationView(
                conversation: configuration.conversation,
                model: configuration.model,
                provider: configuration.provider,
                availableModels: models,
                availableProviders: providers,
                container: container,
                modelContext: modelContext,
                scrollToMessageID: messageID
            )
        } else {
            ContentUnavailableView(
                "无法打开对话",
                systemImage: "exclamationmark.triangle",
                description: Text("对话使用的模型配置已经不存在。")
            )
        }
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

    private var searchRevision: ConversationSearchRevision {
        ConversationSearchRevision(query: search.query, rows: search.query.isEmpty ? [] : conversations.map {
            "\($0.id) \($0.updatedAt.timeIntervalSinceReferenceDate) \($0.title)"
        })
    }

    private func conversationLink(_ conversation: ConversationEntity, result: ConversationSearchResult?) -> some View {
        let destination: ChatSearchDestination
        if let result, result.matchCount > 1 {
            destination = .matches(ConversationSearchMatchesDestination(targetID: conversation.id, title: result.title,
                query: ConversationSearchMatcher.normalized(search.text)))
        } else {
            destination = .chat(conversationID: conversation.id, messageID: result?.messageID)
        }
        return NavigationLink(value: destination) {
            if let result { ConversationSearchRow(result: result) }
            else { ConversationRow(conversation: conversation) }
        }
        .contextMenu {
            Button("修改标题", systemImage: "pencil") { conversationToRename = conversation }
        }
        .swipeActions(edge: .leading, allowsFullSwipe: false) {
            Button("改名", systemImage: "pencil") { conversationToRename = conversation }
                .tint(.accentColor)
        }
        .swipeActions(edge: .trailing) {
            Button("删除", systemImage: "trash", role: .destructive) { deleteConversation(conversation) }
        }
    }

    private func deleteConversation(_ conversation: ConversationEntity) {
        let conversationID = conversation.id
        do {
            let descriptor = FetchDescriptor<MessageEntity>(
                predicate: #Predicate { $0.conversationID == conversationID }
            )
            try modelContext.fetch(descriptor).forEach(modelContext.delete)
            modelContext.delete(conversation)
            try modelContext.save()
            ImageAttachmentStore.removeConversationFiles(conversationID)
        } catch {
            modelContext.rollback()
            errorMessage = error.localizedDescription
        }
    }
}

private enum ChatSearchDestination: Hashable {
    case chat(conversationID: UUID, messageID: UUID? = nil)
    case matches(ConversationSearchMatchesDestination)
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
            Text(conversation.title == "新对话" ? AppLocalization.text("新对话") : conversation.title)
                .font(.headline)
                .lineLimit(1)
            Text(ConversationRelativeTimeFormatter.string(from: conversation.updatedAt))
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
    }
}

enum ConversationRelativeTimeFormatter {
    static func string(from date: Date, now: Date = Date()) -> String {
        let interval = max(0, now.timeIntervalSince(date))
        if AppLocalization.language == .english, (60..<604_800).contains(interval) {
            let formatter = RelativeDateTimeFormatter()
            formatter.locale = AppLanguage.english.locale
            formatter.unitsStyle = .full
            var elapsed = DateComponents()
            switch interval {
            case ..<3_600: elapsed.minute = -Int(interval / 60)
            case ..<86_400: elapsed.hour = -Int(interval / 3_600)
            default: elapsed.day = -Int(interval / 86_400)
            }
            return formatter.localizedString(from: elapsed)
        }

        switch interval {
        case ..<60:
            return AppLocalization.text("刚刚")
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
                    .locale(AppLocalization.language.locale)
            )
        }
    }
}
