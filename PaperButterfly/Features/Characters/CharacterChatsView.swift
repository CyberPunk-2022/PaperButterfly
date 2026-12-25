import ImageIO
import PaperButterflyCore
import PhotosUI
import SwiftData
import SwiftUI
import UIKit

struct CharacterChatsView: View {
    @Environment(\.modelContext) private var context
    @EnvironmentObject private var container: AppContainer
    @Query(sort: \CharacterProfileEntity.createdAt, order: .reverse) private var characters: [CharacterProfileEntity]
    @Query(filter: #Predicate<ConversationEntity> { $0.characterID != nil },
           sort: \ConversationEntity.updatedAt, order: .reverse)
    private var conversations: [ConversationEntity]
    @Query(sort: \ModelProfileEntity.updatedAt, order: .reverse) private var models: [ModelProfileEntity]
    @Query(sort: \ProviderProfileEntity.updatedAt, order: .reverse) private var providers: [ProviderProfileEntity]

    @State private var showsEditor = false
    @State private var editingCharacter: CharacterProfileEntity?
    @State private var navigationPath: [CharacterChatDestination] = []
    @State private var search = ConversationSearchState()
    @FocusState private var searchFocused: Bool
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack(path: $navigationPath) {
            ConversationSearchList(search: search, focused: $searchFocused) {
                if search.query.isEmpty {
                    ForEach(orderedCharacters) { character in
                        characterRow(character, result: nil)
                    }
                } else if !search.hasError, let results = search.results {
                    ForEach(results) { result in
                        if let character = characters.first(where: { $0.id == result.id }) {
                            characterRow(character, result: result)
                        }
                    }
                }
            } feedback: {
                if search.query.isEmpty {
                    if characters.isEmpty {
                        ContentUnavailableView(
                            "还没有角色", systemImage: "person.crop.circle",
                            description: Text("点击右上角创建角色，设定故事从哪里开始。")
                        )
                    }
                } else if search.hasError {
                    ContentUnavailableView("搜索失败，请重试", systemImage: "exclamationmark.triangle")
                } else if search.results == nil {
                    ProgressView()
                } else if search.results?.isEmpty == true {
                    ContentUnavailableView("没有找到相关角色", systemImage: "magnifyingglass")
                }
            }
            .listStyle(.plain)
            .task(id: searchRevision) {
                await search.refresh(searchRevision.query, context: context, characters: true)
            }
            .navigationTitle("角色")
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button("新增角色", systemImage: "plus") { showsEditor = true }
                }
            }
            .sheet(isPresented: $showsEditor) {
                CharacterEditorView(models: models, providers: providers)
            }
            .sheet(item: $editingCharacter) { character in
                CharacterEditorView(character: character, conversation: try? character.savedConversation(in: context),
                                    models: models, providers: providers)
            }
            .navigationDestination(for: CharacterChatDestination.self) { destination in
                switch destination {
                case let .matches(target):
                    let character = characters.first { $0.id == target.targetID }
                    ConversationSearchMatchesView(destination: target, search: search, characters: true,
                                                  avatar: character?.avatar, onCancel: {
                        search.text = ""
                        navigationPath.removeAll()
                    }, onOpen: { conversationID, messageID in
                        guard let character else { return }
                        open(character, conversationID: conversationID, messageID: messageID)
                    })
                case let .chat(conversation, messageID):
                    conversationDestination(conversation, messageID: messageID)
                        .toolbar(.visible, for: .navigationBar)
                }
            }
            .alert("无法打开角色对话", isPresented: Binding(get: { errorMessage != nil }, set: {
                if !$0 { errorMessage = nil }
            })) {
                Button("好", role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
    }

    @ViewBuilder
    private func conversationDestination(_ conversation: ConversationEntity, messageID: UUID?) -> some View {
        if let character = characters.first(where: { $0.id == conversation.characterID }),
           let model = models.first(where: { $0.id == conversation.modelProfileID }),
           let provider = providers.first(where: { $0.id == model.providerID }) {
            ConversationView(
                conversation: conversation, model: model, provider: provider,
                availableModels: models, availableProviders: providers,
                container: container, modelContext: context, character: character,
                scrollToMessageID: messageID,
                onCharacterDeleted: { navigationPath.removeAll() }
            )
        } else {
            ContentUnavailableView("无法打开角色对话", systemImage: "exclamationmark.triangle",
                                   description: Text("请在设置中配置可用的聊天模型。"))
        }
    }

    private var searchRevision: ConversationSearchRevision {
        ConversationSearchRevision(query: search.query, rows: search.query.isEmpty ? [] :
            characters.map { "\($0.id) \($0.name)" } + conversations.map {
                "\($0.id) \($0.updatedAt.timeIntervalSinceReferenceDate)"
            }
        )
    }

    private func characterRow(_ character: CharacterProfileEntity, result: ConversationSearchResult?) -> some View {
        Button {
            searchFocused = false
            if let result, result.matchCount > 1 {
                navigationPath.append(.matches(ConversationSearchMatchesDestination(targetID: character.id,
                    title: result.title, query: ConversationSearchMatcher.normalized(search.text))))
            } else {
                open(character, conversationID: result?.conversationID, messageID: result?.messageID)
            }
        } label: {
            if let result {
                HStack(spacing: 12) {
                    CharacterAvatar(name: character.name, data: character.avatar, size: 48)
                    ConversationSearchRow(result: result)
                }
                .contentShape(Rectangle())
            } else {
                CharacterChatRow(character: character)
            }
        }
        .buttonStyle(.plain)
        .contextMenu {
            Button("编辑角色", systemImage: "pencil") { editingCharacter = character }
        }
    }

    private var orderedCharacters: [CharacterProfileEntity] {
        let activity = Dictionary(conversations.compactMap { conversation in
            conversation.characterID.map { ($0, conversation.updatedAt) }
        }, uniquingKeysWith: max)
        return characters.sorted { (activity[$0.id] ?? $0.createdAt) > (activity[$1.id] ?? $1.createdAt) }
    }

    private func open(_ character: CharacterProfileEntity, conversationID: UUID?, messageID: UUID?) {
        let available = models.filter { model in
            providers.contains { $0.id == model.providerID }
        }
        guard let defaultModel = available.first(where: \.isDefault) ?? available.first else {
            errorMessage = "请在设置中配置可用的聊天模型。"
            return
        }
        do {
            let binding = try character.modelProfileID ?? character.savedConversation(in: context)?.modelProfileID
            let model: ModelProfileEntity
            if let binding {
                guard let boundModel = available.first(where: { $0.id == binding }) else {
                    editingCharacter = character
                    return
                }
                model = boundModel
            } else {
                model = defaultModel
            }
            let matched = conversationID.flatMap { conversationID in
                conversations.first { $0.id == conversationID && $0.characterID == character.id }
            }
            let conversation: ConversationEntity
            if let matched {
                try character.prepareOpening(for: matched, in: context)
                if context.hasChanges { try context.save() }
                conversation = matched
            } else {
                conversation = try character.openConversation(modelID: model.id, in: context)
            }
            navigationPath.append(.chat(conversation, messageID: messageID))
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private enum CharacterChatDestination: Hashable {
    case chat(ConversationEntity, messageID: UUID?)
    case matches(ConversationSearchMatchesDestination)
}

private struct CharacterChatRow: View {
    let character: CharacterProfileEntity
    @Query private var latestEvents: [TurnEventEntity]

    init(character: CharacterProfileEntity) {
        self.character = character
        let conversationID = character.id
        let userKind = TurnEventKind.userMessage.rawValue
        let agentKind = TurnEventKind.agentMessage.rawValue
        var descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { event in
                event.conversationID == conversationID &&
                    (event.kindRawValue == userKind || event.kindRawValue == agentKind)
            },
            sortBy: [SortDescriptor(\.seq, order: .reverse)]
        )
        descriptor.fetchLimit = 3
        _latestEvents = Query(descriptor)
    }

    private var preview: String {
        for event in latestEvents {
            if case .userMessage(let p) = event.toTurnEvent()?.payload {
                let text = p.text.trimmingCharacters(in: .whitespacesAndNewlines)
                if !text.isEmpty { return text }
            }
            if case .agentMessage(let p) = event.toTurnEvent()?.payload, p.isFinalAnswer {
                let text = p.text.trimmingCharacters(in: .whitespacesAndNewlines)
                if !text.isEmpty { return text }
            }
        }
        return character.greeting
    }

    var body: some View {
        HStack(spacing: 12) {
            CharacterAvatar(name: character.name, data: character.avatar, size: 48)
            VStack(alignment: .leading, spacing: 4) {
                Text(character.name)
                    .font(.headline)
                Text(preview)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
                .accessibilityHidden(true)
        }
        .padding(.vertical, 5)
        .contentShape(Rectangle())
    }
}

struct CharacterEditorView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var context
    @EnvironmentObject private var container: AppContainer
    let character: CharacterProfileEntity?
    let draft: CharacterDraft?
    let confirmDraft: ((CharacterProfileEntity) throws -> Void)?
    let conversation: ConversationEntity?
    let models: [ModelProfileEntity]
    let providers: [ProviderProfileEntity]
    var onSaved: ((ModelProfileEntity, ProviderProfileEntity) -> Void)?
    var onDeleted: (() -> Void)?
    @State private var name: String
    @State private var setting: String
    @State private var greeting: String
    @State private var scene: String
    @State private var behaviorGuidelines: String
    @State private var storyOutline: String
    @State private var avatar: Data?
    @State private var background: Data?
    @State private var modelID: UUID?
    @State private var visionModelID: UUID?
    @State private var avatarPicker: PhotosPickerItem?
    @State private var backgroundPicker: PhotosPickerItem?
    @State private var cropSource: CropSource?
    @State private var errorMessage: String?
    @State private var showsDeleteConfirmation = false

    init(character: CharacterProfileEntity? = nil, conversation: ConversationEntity? = nil,
         models: [ModelProfileEntity], providers: [ProviderProfileEntity],
         draft: CharacterDraft? = nil, confirmDraft: ((CharacterProfileEntity) throws -> Void)? = nil,
         onSaved: ((ModelProfileEntity, ProviderProfileEntity) -> Void)? = nil,
         onDeleted: (() -> Void)? = nil) {
        self.character = character
        self.draft = draft
        self.confirmDraft = confirmDraft
        self.conversation = conversation
        let availableModels = models.filter { model in providers.contains { $0.id == model.providerID } }
        self.models = availableModels
        self.providers = providers
        self.onSaved = onSaved
        self.onDeleted = onDeleted
        _name = State(initialValue: character?.name ?? draft?.name ?? "")
        _setting = State(initialValue: character?.setting ?? draft?.setting ?? "")
        _greeting = State(initialValue: character?.greeting ?? draft?.greeting ?? "")
        _scene = State(initialValue: character?.scene ?? draft?.scene ?? "")
        _behaviorGuidelines = State(initialValue: character?.behaviorGuidelines ?? draft?.behaviorGuidelines ?? "")
        _storyOutline = State(initialValue: character?.storyOutline ?? draft?.storyOutline ?? "")
        _avatar = State(initialValue: character?.avatar)
        _background = State(initialValue: character?.background)
        let boundModel = character?.modelProfileID ?? conversation?.modelProfileID
        _modelID = State(initialValue: boundModel ?? availableModels.first(where: \.isDefault)?.id ?? availableModels.first?.id)
        _visionModelID = State(initialValue: character?.modelProfileID == nil
                               ? conversation?.visionModelProfileID : character?.visionModelProfileID)
    }

    var body: some View {
        NavigationStack {
            Form {
                if draft != nil { photoSection }
                Section("角色") {
                    TextField("角色名", text: $name)
                        .accessibilityIdentifier("character.editor.name")
                    CharacterTextEditor("角色设定", text: $setting, height: 114, identifier: "character.editor.setting")
                }
                Section("开场") {
                    CharacterTextEditor("角色开场白", text: $greeting, height: 68, identifier: "character.editor.greeting")
                    CharacterTextEditor("故事背景（选填）", text: $scene, height: 68, identifier: "character.editor.scene")
                }
                Section {
                    CharacterTextEditor("AI 行为准则（选填）", text: $behaviorGuidelines, height: 92,
                                        identifier: "character.editor.behaviorGuidelines")
                    CharacterTextEditor("故事发展大纲（选填）", text: $storyOutline, height: 114,
                                        identifier: "character.editor.storyOutline")
                }
                Section {
                    Picker("对话模型", selection: $modelID) {
                        if let modelID, !models.contains(where: { $0.id == modelID }) {
                            Text("原绑定的模型不可用").tag(Optional(modelID))
                        } else if modelID == nil {
                            Text("尚未配置").tag(nil as UUID?)
                        }
                        ForEach(models) { model in
                            Text(modelLabel(model)).tag(Optional(model.id))
                        }
                    }
                    .disabled(models.isEmpty)
                    .accessibilityIdentifier("character.editor.model")

                    let visionModels = models.filter { $0.capabilities.contains(.vision) }
                    if selectedModel?.capabilities.contains(.vision) != true, !visionModels.isEmpty {
                        Picker("视觉辅助模型", selection: $visionModelID) {
                            Text("自动选择").tag(nil as UUID?)
                            if let visionModelID, !visionModels.contains(where: { $0.id == visionModelID }) {
                                Text("原绑定的模型不可用").tag(Optional(visionModelID))
                            }
                            ForEach(visionModels) { model in
                                Text(modelLabel(model)).tag(Optional(model.id))
                            }
                        }
                    }
                } header: {
                    Text("模型")
                } footer: {
                    if models.isEmpty { Text("在设置中添加模型后，就可以继续角色对话。") }
                }
                if draft == nil { photoSection }
                if character != nil {
                    Section {
                        Button("删除角色", role: .destructive) { showsDeleteConfirmation = true }
                    }
                }
            }
            .navigationTitle(AppLocalization.text(draft != nil ? "角色预览" : (character == nil ? "新增角色" : "编辑角色")))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(AppLocalization.text(draft == nil ? "保存" : "创建角色"), action: save)
                        .disabled(clean(name).isEmpty || clean(setting).isEmpty || clean(greeting).isEmpty ||
                                  (!models.isEmpty && selectedModel == nil) ||
                                  avatarPicker != nil || backgroundPicker != nil)
                }
            }
            .sheet(item: $cropSource) { source in
                CharacterAvatarCropView(image: source.image) { avatar = $0 }
            }
            .task(id: avatarPicker) {
                guard let item = avatarPicker else { return }
                defer { if avatarPicker == item { avatarPicker = nil } }
                do {
                    let image = try await loadPhoto(item)
                    if !Task.isCancelled { cropSource = CropSource(image: image) }
                } catch {
                    if !Task.isCancelled { errorMessage = error.localizedDescription }
                }
            }
            .task(id: backgroundPicker) {
                guard let item = backgroundPicker else { return }
                defer { if backgroundPicker == item { backgroundPicker = nil } }
                do {
                    let image = try await loadPhoto(item)
                    if !Task.isCancelled { background = image.jpegData(compressionQuality: 0.84) }
                } catch {
                    if !Task.isCancelled { errorMessage = error.localizedDescription }
                }
            }
            .confirmationDialog("删除角色", isPresented: $showsDeleteConfirmation, titleVisibility: .visible) {
                Button("删除角色和聊天记录", role: .destructive, action: deleteCharacter)
                Button("取消", role: .cancel) {}
            } message: {
                Text("会同时删除这个角色的本地聊天记录和附件。")
            }
            .alert("操作失败", isPresented: Binding(get: { errorMessage != nil }, set: {
                if !$0 { errorMessage = nil }
            })) {
                Button("好", role: .cancel) {}
            } message: {
                Text(errorMessage ?? "")
            }
        }
    }

    private var photoSection: some View {
        Section(AppLocalization.text(draft == nil ? "照片" : "照片（选填）")) {
            PhotosPicker(selection: $avatarPicker, matching: .images) {
                Label {
                    Text(avatar == nil ? "上传头像" : "更换头像")
                } icon: {
                    CharacterAvatar(name: name, data: avatar, size: 34)
                }
            }
            PhotosPicker(selection: $backgroundPicker, matching: .images) {
                Label(background == nil ? "上传聊天背景" : "更换聊天背景", systemImage: "photo")
            }
            if avatar != nil {
                Button("移除头像", role: .destructive) { avatar = nil }
            }
            if let background, let image = UIImage(data: background) {
                Image(uiImage: image)
                    .resizable()
                    .scaledToFill()
                    .frame(height: 108)
                    .frame(maxWidth: .infinity)
                    .clipped()
                    .accessibilityLabel("聊天背景预览")
                Button("移除背景", role: .destructive) { self.background = nil }
            }
        }
    }

    private func clean(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private func save() {
        let guidelines = clean(behaviorGuidelines)
        let outline = clean(storyOutline)
        let profile = character ?? CharacterProfileEntity(
            name: clean(name), setting: clean(setting), greeting: clean(greeting), scene: clean(scene),
            avatar: avatar, background: background
        )
        do {
            profile.name = clean(name)
            profile.setting = clean(setting)
            profile.greeting = clean(greeting)
            profile.scene = clean(scene)
            profile.behaviorGuidelines = guidelines.isEmpty ? nil : guidelines
            profile.storyOutline = outline.isEmpty ? nil : outline
            profile.avatar = avatar
            profile.background = background
            profile.modelProfileID = modelID
            profile.visionModelProfileID = visionModelID
            if let confirmDraft {
                try confirmDraft(profile)
            } else {
                if character == nil { context.insert(profile) }
                if let conversation { try profile.updateConversation(conversation, in: context) }
                try context.save()
            }
            if let model = selectedModel, let provider = providers.first(where: { $0.id == model.providerID }) {
                onSaved?(model, provider)
            }
            dismiss()
        } catch {
            context.rollback()
            errorMessage = error.localizedDescription
        }
    }

    private func deleteCharacter() {
        guard let character else { return }
        guard !container.activeCharacterTurns.contains(character.id) else {
            errorMessage = "请先停止这个角色的回复，再删除角色。"
            return
        }
        do {
            try character.deleteWithChat(in: context)
            dismiss()
            onDeleted?()
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private var selectedModel: ModelProfileEntity? { models.first { $0.id == modelID } }

    private func modelLabel(_ model: ModelProfileEntity) -> String {
        let providerName = providers.first { $0.id == model.providerID }?.name
        return [providerName, model.displayName].compactMap { $0 }.joined(separator: " · ")
    }

    private func loadPhoto(_ item: PhotosPickerItem) async throws -> UIImage {
        guard let data = try await item.loadTransferable(type: Data.self),
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 1_600
              ] as CFDictionary) else {
            throw CocoaError(.fileReadCorruptFile, userInfo: [NSLocalizedDescriptionKey: "无法读取所选照片。"])
        }
        return UIImage(cgImage: thumbnail)
    }

    private struct CropSource: Identifiable {
        let id = UUID()
        let image: UIImage
    }
}

private struct CharacterTextEditor: View {
    let label: String
    let identifier: String
    @Binding var text: String
    @ScaledMetric private var height: CGFloat

    init(_ label: String, text: Binding<String>, height: CGFloat, identifier: String) {
        self.label = label
        self.identifier = identifier
        _text = text
        _height = ScaledMetric(wrappedValue: height, relativeTo: .body)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(AppLocalization.text(label))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .accessibilityHidden(true)
            TextEditor(text: $text)
                .font(.body)
                .scrollContentBackground(.hidden)
                .frame(height: height)
                .accessibilityLabel(AppLocalization.text(label))
                .accessibilityIdentifier(identifier)
        }
    }
}

struct CharacterAvatar: View {
    let name: String
    let data: Data?
    let size: CGFloat
    @State private var photo: UIImage?

    var body: some View {
        Group {
            if let photo {
                Image(uiImage: photo).resizable().scaledToFill()
            } else {
                Circle().fill(Color.accentColor.opacity(0.14))
                    .overlay {
                        Text(name.first.map(String.init) ?? "＋")
                            .font(.system(size: size * 0.45, weight: .semibold))
                            .foregroundStyle(Color.accentColor)
                    }
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
        .accessibilityHidden(true)
        .task(id: data) { photo = data.flatMap { UIImage(data: $0) } }
    }
}

struct CharacterChatBackdrop: View {
    let data: Data?
    @State private var photo: UIImage?

    var body: some View {
        GeometryReader { geometry in
            if let photo {
                Image(uiImage: photo)
                    .resizable()
                    .scaledToFill()
                    .frame(width: geometry.size.width, height: geometry.size.height)
                    .clipped()
            }
        }
        .accessibilityHidden(true)
        .allowsHitTesting(false)
        .task(id: data) { photo = data.flatMap { UIImage(data: $0) } }
    }
}

private struct CharacterAvatarCropView: View {
    let image: UIImage
    let onSave: (Data) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var zoom: CGFloat = 1
    @State private var offset: CGSize = .zero
    @GestureState private var drag: CGSize = .zero
    @GestureState private var magnification: CGFloat = 1

    var body: some View {
        NavigationStack {
            GeometryReader { geometry in
                let side = max(1, min(320, geometry.size.width - 40, geometry.size.height - 120))
                let currentZoom = min(5, max(1, zoom * magnification))
                let size = imageSize(side: side, zoom: currentZoom)
                let position = bounded(
                    CGSize(width: offset.width + drag.width, height: offset.height + drag.height),
                    size: size, side: side
                )
                VStack(spacing: 20) {
                    Image(uiImage: image)
                        .resizable()
                        .frame(width: size.width, height: size.height)
                        .offset(position)
                        .frame(width: side, height: side)
                        .clipShape(Circle())
                        .overlay(Circle().strokeBorder(.primary.opacity(0.22)))
                        .gesture(DragGesture().updating($drag) { value, state, _ in state = value.translation }
                            .onEnded { value in
                                offset = bounded(CGSize(width: offset.width + value.translation.width,
                                                        height: offset.height + value.translation.height),
                                                 size: size, side: side)
                            })
                        .simultaneousGesture(MagnifyGesture().updating($magnification) { value, state, _ in
                            state = value.magnification
                        }.onEnded { value in
                            zoom = min(5, max(1, zoom * value.magnification))
                            offset = bounded(offset, size: imageSize(side: side, zoom: zoom), side: side)
                        })
                    Slider(value: $zoom, in: 1...5)
                        .accessibilityLabel("缩放头像")
                        .onChange(of: zoom) { _, value in
                            offset = bounded(offset, size: imageSize(side: side, zoom: value), side: side)
                        }
                        .frame(width: side)
                    Text("拖动并缩放照片，圆内内容会显示为头像。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("使用头像") {
                            let ratio = 512 / side
                            let format = UIGraphicsImageRendererFormat()
                            format.scale = 1
                            format.opaque = true
                            let data = UIGraphicsImageRenderer(size: CGSize(width: 512, height: 512), format: format)
                                .jpegData(withCompressionQuality: 0.88) { context in
                                    UIColor.white.setFill()
                                    context.fill(CGRect(x: 0, y: 0, width: 512, height: 512))
                                    image.draw(in: CGRect(
                                        x: (side / 2 + position.width - size.width / 2) * ratio,
                                        y: (side / 2 + position.height - size.height / 2) * ratio,
                                        width: size.width * ratio, height: size.height * ratio
                                    ))
                                }
                            onSave(data)
                            dismiss()
                        }
                    }
                }
            }
            .navigationTitle("裁剪头像")
            .navigationBarTitleDisplayMode(.inline)
        }
    }

    private func imageSize(side: CGFloat, zoom: CGFloat) -> CGSize {
        let scale = max(side / image.size.width, side / image.size.height) * zoom
        return CGSize(width: image.size.width * scale, height: image.size.height * scale)
    }

    private func bounded(_ offset: CGSize, size: CGSize, side: CGFloat) -> CGSize {
        let x = max(0, (size.width - side) / 2)
        let y = max(0, (size.height - side) / 2)
        return CGSize(width: min(x, max(-x, offset.width)), height: min(y, max(-y, offset.height)))
    }
}
