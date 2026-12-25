import AVKit
import PhotosUI
import SwiftUI
import SwiftData
import UIKit
import PaperButterflyCore

struct ConversationView: View {
    @Environment(\.openChatSettings) private var openChatSettings
    @Environment(\.scenePhase) private var scenePhase
    let conversation: ConversationEntity
    let character: CharacterProfileEntity?
    let availableModels: [ModelProfileEntity]
    let availableProviders: [ProviderProfileEntity]
    let onCharacterDeleted: (() -> Void)?
    let scrollToMessageID: UUID?

    @Query private var events: [TurnEventEntity]
    @StateObject private var controller: ChatSessionController
    @State private var isShowingCamera = false
    @State private var rewindCandidate: TurnView?
    @State private var isPresentingTitleEditor = false
    @State private var isPresentingCharacterEditor = false
    @State private var replyToRewrite: TurnEventEntity?
    @State private var toolAvailability: (search: Bool, image: Bool, video: Bool)?
    @State private var showingTools = false
    @AppStorage(GenerativeUIPreferences.enabled) private var generativeUIEnabled = false
    @FocusState private var isDraftFocused: Bool

    /// 从事件流重建的 TurnView 列表（供渲染）
    private var turns: [TurnView] {
        groupIntoTurns(events.compactMap { $0.toTurnEvent() })
    }

    init(
        conversation: ConversationEntity,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        availableModels: [ModelProfileEntity],
        availableProviders: [ProviderProfileEntity],
        container: AppContainer,
        modelContext: ModelContext,
        character: CharacterProfileEntity? = nil,
        scrollToMessageID: UUID? = nil,
        onCharacterDeleted: (() -> Void)? = nil
    ) {
        self.conversation = conversation
        self.character = character
        self.onCharacterDeleted = onCharacterDeleted
        self.scrollToMessageID = scrollToMessageID
        self.availableModels = availableModels
        self.availableProviders = availableProviders
        let conversationID = conversation.id
        _events = Query(
            filter: #Predicate { $0.conversationID == conversationID },
            sort: [SortDescriptor(\TurnEventEntity.seq)]
        )
        _controller = StateObject(
            wrappedValue: ChatSessionController(
                conversation: conversation,
                model: model,
                provider: provider,
                availableModels: availableModels,
                availableProviders: availableProviders,
                container: container,
                modelContext: modelContext
            )
        )
    }

    var body: some View {
        let title = character == nil && conversation.title == "新对话"
            ? AppLocalization.text("新对话") : conversation.title
        MessageList(
            turns: turns,
            scrollToMessageID: scrollToMessageID,
            conversationTitle: title,
            liveAgentEventID: controller.liveAgentEventRef?.id,
            lastSentAgentEventID: controller.lastSentAgentEventID,
            liveText: controller.liveText,
            liveResponseDetails: controller.liveResponseDetails,
            liveGenerativeReply: controller.liveGenerativeReply,
            newCardIDs: controller.newCardIDs,
            generativeUIEnabled: conversation.allowsGenerativeUI && generativeUIEnabled,
            allowsCardMarkup: conversation.allowsGenerativeUI,
            character: character,
            liveStatus: controller.statusText,
            isSending: controller.isSending,
            onRewind: { rewindCandidate = $0 },
            onRewrite: { replyToRewrite = $0 },
            onResumeVideo: { agentEventRef in
                dismissDraftKeyboard()
                controller.resumeVideo(agentEventRef: agentEventRef, in: turns)
            },
            onRetryInterrupted: { agentEventRef in
                dismissDraftKeyboard()
                controller.retryInterrupted(agentEventRef: agentEventRef, in: turns)
            },
            onBackgroundTap: { isDraftFocused = false },
            onCardSend: { cardMessage in
                dismissDraftKeyboard()
                controller.send(turns: turns, cardMessage: cardMessage)
            }
        ) { isPresenting, showCompleteReply in
            if let statusText = controller.statusText,
               !turns.contains(where: { $0.agentEvents.contains { $0.id == controller.liveAgentEventRef?.id } }) {
                HStack(spacing: 8) {
                    ProgressView()
                        .controlSize(.small)
                    Text(AppLocalization.text(statusText))
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    Spacer()
                }
                .padding(.horizontal)
                .padding(.vertical, 6)
            }

            ComposerView(
                draft: $controller.draft,
                isDraftFocused: $isDraftFocused,
                imageAttachments: controller.imageAttachments,
                isBusy: controller.isSending || isPresenting,
                stopLabel: controller.isSending ? "停止生成" : "显示完整回复",
                onShowCapabilities: { showingTools = true },
                onSend: {
                    dismissDraftKeyboard()
                    controller.send(turns: turns)
                },
                onStop: controller.isSending ? controller.stop : showCompleteReply,
                onOpenCamera: openCamera,
                onAppendImage: controller.appendImageAttachment,
                onImageImportError: { controller.presentedError = $0.localizedDescription },
                onRemoveImage: controller.removeImageAttachment
            )
        }
        .sheet(isPresented: $isShowingCamera) {
            CameraPicker { image in
                do {
                    controller.appendImageAttachment(try ImageAttachmentStore.makeDraftAttachment(from: image))
                } catch {
                    controller.presentedError = error.localizedDescription
                }
                isShowingCamera = false
            } onCancel: {
                isShowingCamera = false
            }
            .ignoresSafeArea()
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        // 对话打开时自动恢复未完成的视频查询任务
        .onAppear {
            controller.classifyInterruptedTurns(in: turns)
            controller.resumePendingVideoTasks(in: turns)
        }
        // App 回到前台时重新触发（视频可能已在后台生成完成）
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { controller.resumePendingVideoTasks(in: turns) }
        }
        .toolbar {
            if character == nil {
                ToolbarItem(placement: .topBarLeading) {
                    Button("修改标题", systemImage: "pencil") {
                        isPresentingTitleEditor = true
                    }
                }
            }
            ToolbarItem(placement: .primaryAction) {
                if character != nil {
                    Button("编辑角色", systemImage: "slider.horizontal.3") {
                        isPresentingCharacterEditor = true
                    }
                    .disabled(controller.isSending)
                } else {
                    modelSelectionMenu
                }
            }
        }
        .sheet(isPresented: $isPresentingCharacterEditor) {
            CharacterEditorView(character: character, conversation: conversation, models: availableModels,
                                providers: availableProviders, onSaved: controller.useSavedModel,
                                onDeleted: onCharacterDeleted)
        }
        .sheet(item: $replyToRewrite) { agentEventRef in
            if case .agentMessage(let p) = agentEventRef.toTurnEvent()?.payload {
                CharacterReplyEditor(text: p.text) { text in
                    try controller.rewriteCharacterReply(agentEventRef: agentEventRef, text: text)
                }
            }
        }
        .sheet(isPresented: $isPresentingTitleEditor) {
            ConversationTitleEditor(conversation: conversation)
        }
        .sheet(isPresented: $showingTools, onDismiss: { toolAvailability = nil }) {
            NavigationStack {
                List {
                    if let toolAvailability {
                        LabeledContent(AppLocalization.text("网页读取", "Read Pages"),
                                       value: AppLocalization.text("发送链接即可", "Send a link"))
                        if toolAvailability.search {
                            toolAvailable("联网搜索", "Web Search")
                        } else {
                            Button {
                                showingTools = false
                                openChatSettings()
                            } label: { toolNeedsSetup("联网搜索", "Web Search") }
                        }
                        if toolAvailability.image {
                            toolAvailable("生图", "Image Generation")
                        } else {
                            NavigationLink { MediaModelEditor(kind: .image) }
                                label: { toolNeedsSetup("生图", "Image Generation") }
                        }
                        if toolAvailability.video {
                            toolAvailable("视频", "Video Generation")
                        } else {
                            NavigationLink { MediaModelEditor(kind: .video) }
                                label: { toolNeedsSetup("视频", "Video Generation") }
                        }
                    } else {
                        ProgressView()
                    }
                }
                .task {
                    let availability = await controller.toolAvailability()
                    if !Task.isCancelled { toolAvailability = availability }
                }
                .navigationTitle(AppLocalization.text("工具", "Tools"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("完成") { showingTools = false } } }
            }
            .presentationDetents([.medium, .large])
        }
        .confirmationDialog(
            "回溯对话",
            isPresented: Binding(
                get: { rewindCandidate != nil },
                set: { if !$0 { rewindCandidate = nil } }
            ),
            presenting: rewindCandidate
        ) { turnView in
            Button("回溯到这里", role: .destructive) {
                controller.rewind(to: turnView, in: turns)
                rewindCandidate = nil
            }
            Button("取消", role: .cancel) {
                rewindCandidate = nil
            }
        } message: { turnView in
            Text(rewindDescription(for: turnView))
        }
        .alert(
            "生成失败",
            isPresented: Binding(
                get: { controller.presentedError != nil },
                set: { if !$0 { controller.presentedError = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(controller.presentedError ?? "未知错误")
        }
    }

    private func openCamera() {
        guard UIImagePickerController.isSourceTypeAvailable(.camera) else {
            controller.presentedError = "当前设备不可用相机。"
            return
        }

        isShowingCamera = true
    }

    private var modelSelectionMenu: some View {
        Menu {
            Section("对话模型") {
                ForEach(availableModels) { model in
                    Button {
                        guard let provider = availableProviders.first(where: { $0.id == model.providerID }) else {
                            controller.presentedError = "找不到 \(model.displayName) 对应的服务商配置。"
                            return
                        }
                        controller.selectModel(model, provider: provider)
                    } label: {
                        Label(
                            "\(providerName(for: model)) · \(model.displayName)",
                            systemImage: conversation.modelProfileID == model.id
                                ? "checkmark.circle.fill"
                                : "circle"
                        )
                    }
                }
            }

            if !currentModelSupportsVision, !visionModels.isEmpty {
                Section("视觉辅助模型") {
                    Button {
                        controller.selectVisionModel(nil)
                    } label: {
                        Label(
                            "自动选择",
                            systemImage: conversation.visionModelProfileID == nil
                                ? "checkmark.circle.fill"
                                : "circle"
                        )
                    }

                    ForEach(visionModels) { model in
                        Button {
                            controller.selectVisionModel(model)
                        } label: {
                            Label(
                                "\(providerName(for: model)) · \(model.displayName)",
                                systemImage: conversation.visionModelProfileID == model.id
                                    ? "checkmark.circle.fill"
                                    : "circle"
                            )
                        }
                    }
                }
            }
        } label: {
            Image(systemName: "slider.horizontal.3")
        }
        .accessibilityLabel("选择对话模型和视觉辅助模型")
    }

    private var visionModels: [ModelProfileEntity] {
        availableModels.filter { $0.capabilities.contains(.vision) }
    }

    private func dismissDraftKeyboard() {
        guard isDraftFocused else { return }
        isDraftFocused = false
        // Resign before the input is disabled so re-enabling it cannot restore the keyboard.
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }

    private func toolAvailable(_ title: String, _ english: String) -> some View {
        LabeledContent(AppLocalization.text(title, english), value: AppLocalization.text("可用", "Available"))
    }

    private func toolNeedsSetup(_ title: String, _ english: String) -> some View {
        LabeledContent(AppLocalization.text(title, english), value: AppLocalization.text("去配置", "Set Up"))
    }

    private var currentModelSupportsVision: Bool {
        availableModels
            .first(where: { $0.id == conversation.modelProfileID })?
            .capabilities
            .contains(.vision) ?? false
    }

    private func providerName(for model: ModelProfileEntity) -> String {
        availableProviders.first(where: { $0.id == model.providerID })?.name ?? "未知服务商"
    }

    private func rewindDescription(for turnView: TurnView) -> String {
        if turnView.isOpening {
            return AppLocalization.text("将保留开场白，删除之后的所有消息，并将第一条用户消息的文字和图片放回输入框。")
        }
        return AppLocalization.text("将删除这条用户消息及其后的内容，并将文字和图片放回输入框。")
    }
}

private struct ChatMessageScrollView<Content: View>: View {
    var onBackgroundTap: () -> Void = {}
    @ViewBuilder var content: Content

    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                LazyVStack(spacing: 12) {
                    content
                }
                .padding()
                .coordinateSpace(name: OpenUICard.transcriptCoordinateSpace)
                .background {
                    Color.clear
                        .contentShape(Rectangle())
                        .onTapGesture(perform: onBackgroundTap)
                        .accessibilityHidden(true)
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .frame(width: geometry.size.width, height: geometry.size.height)
            .accessibilityIdentifier("chat.transcript")
        }
        .clipped()
    }
}

private struct MessageList<Footer: View>: View {
    let turns: [TurnView]
    let scrollToMessageID: UUID?
    let conversationTitle: String
    let liveAgentEventID: UUID?
    let lastSentAgentEventID: UUID?
    let liveText: String?
    let liveResponseDetails: ChatResponseDetails?
    let liveGenerativeReply: GenerativeReply?
    let newCardIDs: Set<String>
    let generativeUIEnabled: Bool
    let allowsCardMarkup: Bool
    let character: CharacterProfileEntity?
    let liveStatus: String?
    let isSending: Bool
    let onRewind: (TurnView) -> Void
    let onRewrite: (TurnEventEntity) -> Void
    let onResumeVideo: (TurnEventEntity) -> Void
    let onRetryInterrupted: (TurnEventEntity) -> Void
    let onBackgroundTap: () -> Void
    let onCardSend: (String) -> Void
    @ViewBuilder let footer: (Bool, @escaping () -> Void) -> Footer

    @State private var followsLatest = true
    @State private var consumedSearchPosition = false

    /// 所有事件的扁平列表（供 scroll position 使用）
    private var allEvents: [TurnEvent] {
        turns.flatMap { [$0.userEvent] + $0.attachments + $0.agentEvents }
    }

    private var pendingSearchPosition: UUID? {
        consumedSearchPosition ? nil : scrollToMessageID
    }

    private var shouldFollowLatest: Bool {
        followsLatest && pendingSearchPosition == nil
    }

    private struct SearchPosition: Equatable {
        let id: UUID?
        let layoutReady: Bool
        let targetExists: Bool
        let latestEventID: UUID?
    }

    private var searchPosition: SearchPosition {
        let id = pendingSearchPosition
        return SearchPosition(id: id, layoutReady: viewport.height > 0,
                              targetExists: id.map { id in allEvents.contains { $0.id == id } } ?? false,
                              latestEventID: id == nil ? nil : turns.last?.finalAnswer?.id)
    }
    @State private var userScrolling = false
    @State private var presentedCards: Set<String> = []
    @State private var bufferedText: BufferedCardText?
    @State private var revealedSources = 0
    @State private var settledSourceMessageID: UUID?
    @State private var skippedPresentationID: UUID?
    @State private var entranceStageBounds: CGRect?
    @State private var entranceScrollTarget: CGFloat?
    @State private var viewport: CGRect = .zero
    @State private var scrollableHeight: CGFloat = 0
    @State private var entranceScroll = ScrollPosition()
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private struct BufferedCardText {
        let cardID: String
        var source: ProseSource
        var visible = 0
    }

    private struct ProseSource: Equatable {
        let text: String
        let waiting: Bool
    }

    private struct SourcePlayback: Equatable {
        let messageID: UUID
        let count: Int
    }

    var body: some View {
        VStack(spacing: 0) {
            transcript
                .background {
                    if let character { CharacterChatBackdrop(data: character.background) }
                }
                .environment(\.openUISend, !allowsCardMarkup || isSending || isPresenting ? nil : onCardSend)
            footer(isPresenting, showCompleteReply)
        }
    }

    private var transcript: some View {
        ScrollViewReader { proxy in
            ChatMessageScrollView(onBackgroundTap: onBackgroundTap) {
                ForEach(turns, id: \.userEvent.id) { turnView in
                    turnBubble(for: turnView)
                }
            }
            .scrollPosition($entranceScroll)
            .task(id: entranceScrollTarget) {
                guard let target = entranceScrollTarget else { return }
                await Task.yield()
                guard !Task.isCancelled, pendingCardID != nil, shouldFollowLatest, !userScrolling else { return }
                withAnimation(.easeOut(duration: 0.14)) {
                    entranceScroll.scrollTo(y: target)
                }
            }
            .onScrollGeometryChange(for: CGRect.self) { Self.contentViewport($0) } action: { _, rect in
                viewport = rect
            }
            .onChange(of: currentProseSource) { _, source in
                if let source { bufferedText?.source = source }
                else { bufferedText = nil }
            }
            .task(id: activeProsePlayback) {
                guard let id = activeProsePlayback else { return }
                while let buffer = bufferedText, buffer.cardID == id, !Task.isCancelled {
                    if buffer.visible >= buffer.source.text.count {
                        if !buffer.source.waiting { bufferedText = nil }
                        break
                    }
                    try? await Task.sleep(for: .milliseconds(ReplyTextPacing.interval))
                    guard !Task.isCancelled, let latest = bufferedText, latest.cardID == id else { break }
                    bufferedText?.visible = ReplyTextPacing.end(in: Array(latest.source.text),
                                                              after: latest.visible, target: latest.visible + 12)
                }
            }
            .task(id: sourcePlayback) {
                guard let playback = sourcePlayback, settledSourceMessageID != playback.messageID else { return }
                while revealedSources < playback.count {
                    try? await Task.sleep(for: .milliseconds(175))
                    guard !Task.isCancelled else { return }
                    revealedSources += 1
                }
                try? await Task.sleep(for: .milliseconds(MessageWebSources.animationMillis + 24))
                guard !Task.isCancelled else { return }
                settledSourceMessageID = playback.messageID
            }
            .onScrollPhaseChange { _, phase, context in
                let wasScrolling = userScrolling
                userScrolling = phase == .tracking || phase == .interacting || phase == .decelerating
                if userScrolling {
                    followsLatest = false
                } else if wasScrolling {
                    let geometry = context.geometry
                    followsLatest = geometry.contentSize.height - Self.contentViewport(geometry).maxY <= 64
                }
            }
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                max(0, geometry.contentSize.height - geometry.containerSize.height)
            } action: { _, height in
                scrollableHeight = height
                if pendingCardID == nil {
                    if shouldFollowLatest && !userScrolling { scrollToLatest(proxy: proxy) }
                } else {
                    queueEntranceScroll()
                }
            }
            .onChange(of: liveAgentEventID) { _, id in
                if id != nil && pendingSearchPosition == nil {
                    followsLatest = true
                }
            }
            .onChange(of: lastSentAgentEventID) {
                presentedCards.removeAll()
                bufferedText = nil
                revealedSources = 0
            }
            .onChange(of: pendingCardID) {
                entranceStageBounds = nil
                entranceScrollTarget = nil
            }
            .onChange(of: turns.last?.userEvent.id) {
                bufferedText = nil
                let noPending: Bool = pendingCardID == nil
                let shouldScroll: Bool = noPending && shouldFollowLatest && !userScrolling
                if shouldScroll { scrollToLatest(proxy: proxy) }
            }
            .task(id: pendingCardID) {
                guard let id = pendingCardID else { return }
                await Task.yield()
                if !Task.isCancelled && scrollableHeight > 1 && shouldFollowLatest && !userScrolling {
                    proxy.scrollTo(id, anchor: .top)
                }
            }
            .task(id: searchPosition) { [position = searchPosition] in
                await handleSearchPosition(position, proxy: proxy)
            }
            .onAppear {
                guard scrollToMessageID == nil else { return }
                Task { @MainActor in
                    await Task.yield()
                    await Task.yield()
                    scrollToLatest(proxy: proxy)
                }
            }
            .overlay(alignment: .top) {
                overlayEmptyState
            }
        }
    }

    private func handleSearchPosition(_ position: SearchPosition, proxy: ScrollViewProxy) async {
        guard let id = position.id else { return }
        #if DEBUG
        if position.targetExists && position.layoutReady {
            await ConversationSearchFixtures.waitBeforePositioning(conversationTitle)
        }
        #endif
        guard !Task.isCancelled else { return }
        if !position.targetExists {
            guard position.latestEventID == nil || position.layoutReady else { return }
            followsLatest = true
            consumedSearchPosition = true
            if let latest = position.latestEventID { proxy.scrollTo(latest, anchor: .bottom) }
        } else if position.layoutReady {
            followsLatest = false
            consumedSearchPosition = true
            proxy.scrollTo(id, anchor: .center)
        }
    }

    @ViewBuilder private func turnBubble(for turnView: TurnView) -> some View {
        let isLast = turns.last?.userEvent.id == turnView.userEvent.id
        TurnBubbleGroup(
            turnView: turnView,
            allowsCardMarkup: allowsCardMarkup,
            character: character,
            liveAgentEventID: liveAgentEventID,
            liveText: turnView.finalAnswer?.id == liveAgentEventID ? liveText : nil,
            liveResponseDetails: liveResponseDetails,
            liveGenerativeReply: liveGenerativeReply,
            generativeUIEnabled: generativeUIEnabled,
            batchLiveProse: generativeUIEnabled && isLast && !presentationSkipped && !reduceMotion,
            pendingCardID: isLast ? pendingCardID : nil,
            isRevealingText: isLast && bufferedText != nil,
            visibleSourceCount: sourceEntranceCountForTurn(turnView),
            onCardStage: { _, bounds in entranceStageBounds = bounds; queueEntranceScroll() },
            onCardPresented: cardPresented,
            onSearchExpand: { followsLatest = false },
            liveStatus: turnView.finalAnswer?.id == liveAgentEventID ? liveStatus : nil,
            canRewind: !isSending && !isPresenting && (!turnView.isOpening || !isLast),
            onRewind: onRewind, onRewrite: onRewrite,
            onResumeVideo: onResumeVideo, onRetryInterrupted: onRetryInterrupted
        )
        .id(turnView.userEvent.id)
    }

    private var overlayEmptyState: some View {
        Group {
            if turns.isEmpty && character == nil {
                ContentUnavailableView("开始对话", systemImage: "bubble.left.and.bubble.right",
                                       description: Text("在下方输入消息。"))
                    .padding(.top, 80).contentShape(Rectangle()).onTapGesture(perform: onBackgroundTap)
            }
        }
    }

    private static func contentViewport(_ geometry: ScrollGeometry) -> CGRect {
        // ScrollGeometry.visibleRect also covers the scroll view's content insets.
        let offset = geometry.contentOffset
        return CGRect(
            origin: CGPoint(x: offset.x + geometry.contentInsets.leading, y: offset.y + geometry.contentInsets.top),
            size: geometry.containerSize
        )
    }

    private var pendingCardID: String? {
        guard !presentationSkipped, bufferedText == nil else { return nil }
        guard let lastTurn = turns.last, let finalAnswer = lastTurn.finalAnswer else { return nil }
        return generativeReplyForEvent(finalAnswer)?.blocks.lazy.compactMap { $0.payload?.surface }
            .first {
                $0.catalogVersion == GenerativeUICatalog.version &&
                newCardIDs.contains($0.surfaceId) && !presentedCards.contains($0.surfaceId)
            }?.surfaceId
    }

    private func sourceEntranceCountForTurn(_ turnView: TurnView) -> Int? {
        guard !reduceMotion, turns.last?.userEvent.id == turnView.userEvent.id else { return nil }
        guard let finalAnswer = turnView.finalAnswer,
              finalAnswer.id != skippedPresentationID,
              finalAnswer.id == lastSentAgentEventID else { return nil }
        guard case .agentMessage(let p) = finalAnswer.payload, p.status == .completed else { return nil }
        return revealedSources
    }

    private var sourcePlayback: SourcePlayback? {
        guard liveAgentEventID == nil, bufferedText == nil, pendingCardID == nil,
              let lastTurn = turns.last, let finalAnswer = lastTurn.finalAnswer,
              sourceEntranceCountForTurn(lastTurn) != nil else { return nil }
        let details = liveResponseDetails ?? ChatResponseDetails.rebuild(from: lastTurn.agentEvents)
        let count = min(MessageWebSources.previewLimit, citedTurnSources(lastTurn, details: details).count)
        return count > 0 ? SourcePlayback(messageID: finalAnswer.id, count: count) : nil
    }

    private var presentationSkipped: Bool {
        lastSentAgentEventID != nil && skippedPresentationID == lastSentAgentEventID
    }

    private var isPresenting: Bool {
        guard !presentationSkipped else { return false }
        if pendingCardID != nil || bufferedText != nil { return true }
        if let playback = sourcePlayback { return settledSourceMessageID != playback.messageID }
        guard let lastTurn = turns.last, let finalAnswer = lastTurn.finalAnswer,
              finalAnswer.id == lastSentAgentEventID else { return false }
        if case .agentMessage(let p) = finalAnswer.payload {
            return p.status == .pending || p.status == .streaming
        }
        return false
    }

    private func showCompleteReply() {
        skippedPresentationID = lastSentAgentEventID
        bufferedText = nil
    }

    private func queueEntranceScroll() {
        guard shouldFollowLatest, !userScrolling, scrollableHeight > 1, viewport.height > 0,
              let bounds = entranceStageBounds else { return }
        let target = min(bounds.maxY, bounds.minY + viewport.height * 0.56)
        let offset = min(scrollableHeight, target + 24 - viewport.height)
        guard offset > viewport.minY + 1, abs(offset - (entranceScrollTarget ?? viewport.minY)) > 1 else { return }
        entranceScrollTarget = offset
    }

    private func cardPresented(_ id: String) {
        guard !presentationSkipped, presentedCards.insert(id).inserted,
              let source = proseSource(after: id) else { return }
        if !reduceMotion && (!source.text.isEmpty || source.waiting) {
            bufferedText = BufferedCardText(cardID: id, source: source)
        }
    }

    private var currentProseSource: ProseSource? {
        bufferedText.flatMap { proseSource(after: $0.cardID) }
    }

    private func proseSource(after id: String) -> ProseSource? {
        guard let lastTurn = turns.last, let finalAnswer = lastTurn.finalAnswer,
              let tail = generativeReplyForEvent(finalAnswer)?.markdownAfterCard(id) else { return nil }
        let isStreaming: Bool
        if case .agentMessage(let p) = finalAnswer.payload { isStreaming = p.status == .streaming } else { isStreaming = false }
        return ProseSource(text: tail.text, waiting: isStreaming && !tail.hasFollowingBlock)
    }

    private var activeProsePlayback: String? {
        guard let buffer = bufferedText,
              !buffer.source.waiting || buffer.visible < buffer.source.text.count else { return nil }
        return buffer.cardID
    }

    private func generativeReplyForEvent(_ event: TurnEvent) -> GenerativeReply? {
        guard generativeUIEnabled else { return nil }
        guard case .agentMessage(let p) = event.payload, p.isFinalAnswer else { return nil }
        if p.status == .streaming { return liveGenerativeReply }
        // 从 turns 的 agentEvents 里找 generativeReply 事件
        if let turnView = turns.first(where: { $0.agentEvents.contains { $0.id == event.id } }) {
            for ev in turnView.agentEvents.reversed() {
                if case .generativeReply(let reply) = ev.payload { return reply }
            }
        }
        return nil
    }

    private func scrollToLatest(proxy: ScrollViewProxy) {
        if scrollableHeight > 1, let lastID = turns.last?.userEvent.id {
            proxy.scrollTo(lastID, anchor: .bottom)
        }
    }
}

private struct CreatedMediaView: View {
    let kind: CreatedMedia.Kind
    let url: URL
    @State private var playing = false

    var body: some View {
        if kind == .image {
            GeneratedImageView(url: url)
        } else {
            Button("播放视频", systemImage: "play.circle.fill") { playing = true }
                .buttonStyle(.bordered)
                .sheet(isPresented: $playing) { CreatedVideoPlayer(url: url) }
            ShareLink(item: url) { Label("分享", systemImage: "square.and.arrow.up").font(.caption) }
        }
    }
}

private struct CreatedVideoPlayer: View {
    @Environment(\.dismiss) private var dismiss
    @State private var player: AVPlayer

    init(url: URL) {
        _player = State(initialValue: AVPlayer(url: url))
    }

    var body: some View {
        NavigationStack {
            VideoPlayer(player: player)
                .navigationTitle("生成的视频")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar { Button("完成") { dismiss() } }
        }
        .onAppear { player.play() }
        .onDisappear { player.pause() }
    }
}

/// 渲染一个完整 turn（用户消息 + 所有助手事件）
private struct TurnBubbleGroup: View {
    @Environment(\.modelContext) private var modelContext
    let turnView: TurnView
    let allowsCardMarkup: Bool
    let character: CharacterProfileEntity?
    let liveAgentEventID: UUID?
    let liveText: String?
    let liveResponseDetails: ChatResponseDetails?
    let liveGenerativeReply: GenerativeReply?
    let generativeUIEnabled: Bool
    let batchLiveProse: Bool
    let pendingCardID: String?
    let isRevealingText: Bool
    let visibleSourceCount: Int?
    let onCardStage: (Int, CGRect?) -> Void
    let onCardPresented: (String) -> Void
    let onSearchExpand: () -> Void
    let liveStatus: String?
    let canRewind: Bool
    let onRewind: (TurnView) -> Void
    let onRewrite: (TurnEventEntity) -> Void
    let onResumeVideo: (TurnEventEntity) -> Void
    let onRetryInterrupted: (TurnEventEntity) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            // 用户气泡（开场白占位符 seq=-1 / text 为空时不渲染）
            if !turnView.isOpening {
                userBubble
            }
            let answer = turnView.finalAnswer
            let details = answer?.id == liveAgentEventID && liveAgentEventID != nil
                ? liveResponseDetails : ChatResponseDetails.rebuild(from: turnView.agentEvents)
            let rows = turnView.processRows(details: details)
            ForEach(rows) { row in
                switch row {
                case .commentary(_, let text):
                    progressMessageBubble(text)
                case .search(let group):
                    SearchProcessDisclosure(group: group, active: group.isRunning || (row.id == rows.last?.id && liveStatus != nil),
                                            onExpand: onSearchExpand)
                        .padding(.horizontal, 16)
                case .activity(let activity):
                    MessageActivityRow(activity: activity)
                        .font(.footnote)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 4)
                }
            }
            if let answer {
                agentBubble(for: answer, details: details, rows: rows)
            }
        }
        .padding(.vertical, 4)
    }

    private var userBubble: some View {
        let userPayload: UserMessagePayload?
        if case .userMessage(let p) = turnView.userEvent.payload { userPayload = p } else { userPayload = nil }
        let userText = userPayload?.text ?? ""
        return HStack(alignment: .top, spacing: 8) {
            Spacer(minLength: 48)
            VStack(alignment: .leading, spacing: 6) {
                if !turnView.attachments.isEmpty {
                    MessageImageGrid(attachments: turnView.attachments.compactMap { event -> PersistedMessageImageAttachment? in
                        guard case .userAttachment(let p) = event.payload else { return nil }
                        return PersistedMessageImageAttachment(id: p.id, fileURL: p.fileURL, mimeType: p.mimeType)
                    })
                }
                if !userText.isEmpty {
                    Text(userText)
                        .textSelection(.enabled)
                }
            }
            .padding(12)
            .background {
                let shape = RoundedRectangle(cornerRadius: 16)
                if character?.background != nil {
                    shape.fill(Color(uiColor: .systemBackground))
                }
                shape.fill(Color.accentColor.opacity(0.16))
            }
            .contextMenu {
                if !userText.isEmpty {
                    Button {
                        UIPasteboard.general.string = userText
                    } label: {
                        Label("复制", systemImage: "doc.on.doc")
                    }
                }
                Button {
                    onRewind(turnView)
                } label: {
                    Label("回溯到这里", systemImage: "arrow.uturn.backward")
                }
                .disabled(!canRewind)
            }
        }
        .padding(.horizontal, 12)
    }

    private func progressMessageBubble(_ text: String) -> some View {
        HStack {
            if let character {
                CharacterAvatar(name: character.name, data: character.avatar, size: 24).padding(.top, 2)
            }
            Text(verbatim: text)
                .textSelection(.enabled)
                .font(.subheadline)
                .foregroundStyle(.secondary)
            Spacer()
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
    }

    private func agentBubble(for event: TurnEvent, details: ChatResponseDetails?, rows: [TurnProcessRow]) -> some View {
        guard case .agentMessage(let p) = event.payload else {
            return AnyView(EmptyView())
        }
        let isLive = event.id == liveAgentEventID
        // live 时用 @Published liveText（每个 token 刷新），避免 SwiftData @Query 合批延迟
        let displayText = isLive ? (liveText ?? p.text) : p.text
        let generativeReply: GenerativeReply? = {
            if isLive { return liveGenerativeReply }
            for ev in turnView.agentEvents.reversed() {
                if case .generativeReply(let r) = ev.payload { return r }
            }
            return nil
        }()
        let isConversationReply = character == nil
        let showSources = pendingCardID == nil && !isRevealingText && liveStatus == nil
        let citedSources: [ChatWebSource] = showSources && p.status == .completed
            ? details.map { citedTurnSources(turnView, details: $0) } ?? [] : []

        return AnyView(HStack(alignment: .top, spacing: 8) {
            if let character {
                CharacterAvatar(name: character.name, data: character.avatar, size: 36).padding(.top, 4)
            }
            VStack(alignment: .leading, spacing: 6) {
                // 进度卡
                if rows.isEmpty, let record = details?.executionRecord, record.steps.count >= 2 {
                    TurnProgressCard(record: record, liveStatus: liveStatus)
                }
                // 活动时间线
                if let details {
                    if rows.isEmpty {
                        MessageActivityTimeline(details: details, liveStatus: liveStatus,
                                                showLivePreview: p.text.isEmpty && liveStatus != nil)
                    } else if let liveStatus, isLive, displayText.isEmpty, !rows.hasSearchStatus {
                        HStack {
                            ProgressView().controlSize(.small)
                            Text(AppLocalization.text(liveStatus)).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    ForEach(details.media) { result in
                        if let url = ImageAttachmentStore.availableMediaURL(result, conversationID: turnView.userEvent.conversationId, messageID: event.id) {
                            CreatedMediaView(kind: result.kind, url: url)
                        }
                    }
                    if details.videoTask != nil, canRewind, let entities = findAgentEventEntity(event.id) {
                        Button("查询视频结果", systemImage: "arrow.clockwise") { onResumeVideo(entities) }
                            .font(.subheadline)
                    }
                }
                // 展示图片
                let webImages = turnView.webImageEvents.compactMap { ev -> ChatWebImage? in
                    guard case .webImage(let img) = ev.payload else { return nil }; return img
                }
                if displayText.isEmpty && !webImages.isEmpty {
                    ChatImageGallery(images: webImages, comparison: false)
                }
                // 来源
                if let lead = citedSources.first, visibleSourceCount != 0 {
                    VStack(alignment: .leading, spacing: 3) {
                        Label(AppLocalization.text("关键来源", "Key Source"), systemImage: "link")
                            .font(.caption.weight(.semibold)).foregroundStyle(.secondary)
                        MessageWebSourceLink(source: lead)
                    }
                }
                // 正文
                if displayText.isEmpty && p.status == .pending && details == nil && !rows.hasSearchStatus {
                    ProgressView().controlSize(.small)
                } else if displayText.isEmpty && p.status == .failed {
                    Text("请求未完成").fontWeight(.semibold)
                } else if !displayText.isEmpty {
                    MarkdownMessageText(
                        markdown: displayText,
                        widgetsEnabled: allowsCardMarkup,
                        isStreaming: isRevealingText || p.status == .pending || p.status == .streaming,
                        generativeReply: generativeReply,
                        images: webImages, comparesImages: false,
                        pendingCardID: pendingCardID,
                        onCardStage: onCardStage, onCardPresented: onCardPresented
                    )
                }
                if isConversationReply, p.status == .completed, let draft = p.characterDraft,
                   let answer = findAgentEventEntity(event.id) {
                    CharacterDraftWidget(draft: draft, answer: answer, created: p.createdCharacterID != nil)
                }
                // 来源详情
                if showSources, let details, !citedSources.isEmpty || (details.usedWebSearch && !rows.includesSourceIndex) {
                    MessageWebSources(details: details, isComplete: p.status == .completed,
                                      citedSources: citedSources, visibleCount: visibleSourceCount)
                }
                // 状态行
                switch p.status {
                case .failed:
                    Label(shortenedError(p.errorMessage), systemImage: "exclamationmark.triangle")
                        .font(.caption).foregroundStyle(.red)
                case .interrupted:
                    if details?.videoTask == nil, let entity = findAgentEventEntity(event.id) {
                        Button { onRetryInterrupted(entity) } label: {
                            Label(AppLocalization.text("任务中断，点击继续"), systemImage: "arrow.clockwise").font(.caption)
                        }.foregroundStyle(.orange).disabled(!canRewind)
                    }
                case .cancelled:
                    Text(AppLocalization.text("已停止")).font(.caption).foregroundStyle(.secondary)
                default:
                    EmptyView()
                }
                // 操作按钮
                if pendingCardID == nil && !isRevealingText && (!displayText.isEmpty || canRewind) {
                    HStack(spacing: 8) {
                        Button {
                            UIPasteboard.general.string = p.text.trimmingCharacters(in: .whitespacesAndNewlines)
                        } label: {
                            Label("复制", systemImage: "doc.on.doc").labelStyle(.iconOnly).font(.caption)
                                .foregroundStyle(.secondary).frame(width: 24, height: 24).contentShape(Rectangle())
                        }.buttonStyle(.plain).accessibilityLabel("复制消息")
                        if !turnView.isOpening || canRewind {
                            Button { onRewind(turnView) } label: {
                                Label("回溯", systemImage: "arrow.uturn.backward").labelStyle(.iconOnly).font(.caption)
                                    .foregroundStyle(.secondary).frame(width: 24, height: 24).contentShape(Rectangle())
                            }.buttonStyle(.plain).disabled(!canRewind).accessibilityLabel("回溯到这条消息")
                        }
                    }
                }
            }
            .padding(isConversationReply ? 4 : 12)
            .frame(maxWidth: isConversationReply ? .infinity : nil, alignment: .leading)
            .background {
                if !isConversationReply {
                    let fill = character?.background != nil
                        ? Color(uiColor: .secondarySystemBackground) : Color.secondary.opacity(0.12)
                    RoundedRectangle(cornerRadius: 16).fill(fill)
                }
            }
            .contextMenu {
                if character != nil, !turnView.isOpening, canRewind {
                    if let entity = findAgentEventEntity(event.id) {
                        Button("改写", systemImage: "pencil") { onRewrite(entity) }
                    }
                }
            }
            if !isConversationReply {
                Spacer(minLength: character == nil ? 48 : 12)
            }
        }.padding(.horizontal, 12))
    }

    private func findAgentEventEntity(_ id: UUID) -> TurnEventEntity? {
        var descriptor = FetchDescriptor<TurnEventEntity>(predicate: #Predicate { $0.id == id })
        descriptor.fetchLimit = 1
        return try? modelContext.fetch(descriptor).first
    }

    private func shortenedError(_ message: String?) -> String {
        guard let message, !message.isEmpty else { return "生成失败" }
        return message.count <= 90 ? message : String(message.prefix(90)) + "…"
    }
}

private struct MessageTextSelection: View {
    @Environment(\.dismiss) private var dismiss
    let text: String

    var body: some View {
        NavigationStack {
            SelectableMessageText(text: text)
                .padding(.horizontal)
                .navigationTitle(AppLocalization.text("选择文字", "Select Text"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("完成") { dismiss() }
                    }
                }
        }
    }
}

private struct SelectableMessageText: UIViewRepresentable {
    let text: String

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView()
        view.isEditable = false
        view.isSelectable = true
        view.adjustsFontForContentSizeCategory = true
        view.font = .preferredFont(forTextStyle: .body)
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ view: UITextView, context: Context) {
        if view.text != text { view.text = text }
    }
}

private struct CharacterReplyEditor: View {
    @Environment(\.dismiss) private var dismiss
    @State var text: String
    let onSave: (String) throws -> Void
    @State private var errorMessage: String?

    var body: some View {
        NavigationStack {
            TextEditor(text: $text)
                .accessibilityLabel("回复正文")
                .padding()
                .navigationTitle("改写回复")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("取消") { dismiss() }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("保存") {
                            do {
                                try onSave(text)
                                dismiss()
                            } catch {
                                errorMessage = error.localizedDescription
                            }
                        }
                        .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
                .alert("无法改写回复", isPresented: Binding(get: { errorMessage != nil }, set: {
                    if !$0 { errorMessage = nil }
                })) {
                    Button("好", role: .cancel) {}
                } message: {
                    Text(errorMessage ?? "")
                }
        }
    }
}

private struct MessageDisclosure<Content: View>: View {
    let title: String
    let subtitle: String?
    let icon: String?
    let accent: Color
    let isActive: Bool
    let openByDefault: Bool
    let compact: Bool
    let onExpand: () -> Void
    let content: () -> Content
    @State private var expansionOverride: Bool?
    private var isExpanded: Bool { expansionOverride ?? openByDefault }

    init(
        _ title: String,
        subtitle: String? = nil,
        icon: String? = nil,
        accent: Color = .primary,
        isActive: Bool = false,
        openByDefault: Bool = false,
        compact: Bool = false,
        onExpand: @escaping () -> Void = {},
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.title = title
        self.subtitle = subtitle
        self.icon = icon
        self.accent = accent
        self.isActive = isActive
        self.openByDefault = openByDefault
        self.compact = compact
        self.onExpand = onExpand
        self.content = content
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Button {
                if !isExpanded { onExpand() }
                expansionOverride = !isExpanded
            } label: {
                HStack(spacing: 8) {
                    if isActive {
                        ProgressView().controlSize(.small).accessibilityHidden(true)
                    } else if let icon {
                        Image(systemName: icon)
                            .foregroundStyle(accent)
                            .accessibilityHidden(true)
                    }
                    VStack(alignment: .leading, spacing: 3) {
                        Text(AppLocalization.text(title))
                            .foregroundStyle(accent)
                        if let subtitle, !subtitle.isEmpty {
                            Text(AppLocalization.text(subtitle))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .lineLimit(2)
                        }
                    }
                    if !compact { Spacer(minLength: 8) }
                    Image(systemName: isExpanded ? "chevron.down" : "chevron.right")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(compact ? accent : .primary)
                        .accessibilityHidden(true)
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .padding(.vertical, 2)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(AppLocalization.text(title)))
            .accessibilityValue(Text(AppLocalization.text(isExpanded ? "已展开" : "已收起")))
            .accessibilityHint(Text(AppLocalization.text(subtitle ?? "")))

            if isExpanded {
                content()
            }
        }
    }
}

private extension Array where Element == TurnProcessRow {
    var includesSourceIndex: Bool {
        contains { row in
            guard case .search(let group) = row else { return false }
            return group.includesSourceIndex
        }
    }

    var hasSearchStatus: Bool {
        if case .search = last { return true }
        return contains { row in
            guard case .search(let group) = row else { return false }
            return group.isRunning
        }
    }
}

private struct SearchProcessDisclosure: View {
    let group: SearchProcess
    let active: Bool
    let onExpand: () -> Void

    var body: some View {
        MessageDisclosure(group.title, icon: "magnifyingglass", accent: .secondary, isActive: active,
                          compact: true, onExpand: onExpand) {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(group.queries, id: \.self) { query in
                    Label { Text(verbatim: query).textSelection(.enabled) } icon: { Image(systemName: "magnifyingglass") }
                        .foregroundStyle(.secondary)
                }
                ForEach(group.activities) { activity in
                    if activity.kind == .findInPage || activity.kind == .imageSearch, !activity.text.isEmpty {
                        Text(AppLocalization.text(activity.text)).textSelection(.enabled)
                    }
                    if let error = activity.errorCode {
                        Text(AppLocalization.text(error)).foregroundStyle(.red)
                    } else if activity.state != .completed && activity.state != .running {
                        Text(AppLocalization.text(activity.displayState))
                    }
                    if activity.state != .completed, let page = activity.page {
                        MessageWebSourceLink(source: page)
                    }
                }
                ForEach(Array(group.pages.enumerated()), id: \.element.id) { index, source in
                    MessageWebSourceLink(source: source, number: group.includesSourceIndex ? index + 1 : nil)
                }
            }
            .padding(.leading, 22)
            .padding(.bottom, 10)
        }
        .font(.footnote)
    }
}

private struct MessageActivityTimeline: View {
    let details: ChatResponseDetails
    let liveStatus: String?
    let showLivePreview: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var revealedIDs: Set<String> = []

    private var staged: Bool { showLivePreview && !reduceMotion }

    var body: some View {
        let activities = details.visibleActivities
        let visible = showLivePreview ? Array(activities.filter { !staged || revealedIDs.contains($0.id) }.suffix(3)) : activities
        if !activities.isEmpty {
            MessageDisclosure(
                "执行过程",
                subtitle: liveStatus ?? details.activitySummary,
                icon: "list.bullet",
                accent: .secondary,
                isActive: liveStatus != nil,
                openByDefault: showLivePreview
            ) {
                VStack(alignment: .leading, spacing: 2) {
                    ForEach(visible) { activity in
                        MessageActivityRow(activity: activity)
                            .transition(.opacity.combined(with: .offset(y: 5)))
                    }
                }
                .padding(.leading, 12)
                .overlay(alignment: .leading) {
                    Rectangle()
                        .fill(Color.secondary.opacity(0.22))
                        .frame(width: 1)
                        .accessibilityHidden(true)
                }
            }
            .font(.footnote)
            .task(id: staged ? activities.map(\.id) : []) {
                guard staged else { return }
                for id in activities.map(\.id) where !revealedIDs.contains(id) {
                    try? await Task.sleep(for: .milliseconds(125))
                    guard !Task.isCancelled else { return }
                    withAnimation(.easeOut(duration: 0.18)) { _ = revealedIDs.insert(id) }
                }
            }
        } else if let liveStatus {
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text(AppLocalization.text(liveStatus)).font(.footnote).foregroundStyle(.secondary)
            }
            .frame(minHeight: 32)
        }
    }

}

private struct MessageActivityRow: View {
    let activity: ChatActivity

    var body: some View {
        let detail = [
            activity.kind == .contextTrim ? nil : AppLocalization.text(activity.displayState),
            activity.preview,
            activity.results.isEmpty ? nil : AppLocalization.text("\(activity.results.count) 条结果", "\(activity.results.count) results")
        ].compactMap { $0 }.joined(separator: " · ")
        if activity.hasDetails {
            MessageDisclosure(
                activity.title, subtitle: detail, icon: icon,
                accent: activity.state == .failed ? .red : .primary
            ) {
                VStack(alignment: .leading, spacing: 8) {
                    if !activity.text.isEmpty {
                        Text(verbatim: activity.text).textSelection(.enabled)
                    }
                    ForEach(Array(activity.queries.enumerated()), id: \.offset) { _, query in
                        Text(verbatim: query).textSelection(.enabled)
                    }
                    if let page = activity.page {
                        MessageWebSourceLink(source: page, showsFullURL: activity.kind == .fetchPage)
                    }
                    ForEach(Array(activity.results.enumerated()), id: \.offset) { _, source in
                        MessageWebSourceLink(source: source)
                    }
                    if let errorCode = activity.errorCode {
                        Text(errorCode).foregroundStyle(.red)
                    }
                }
                .font(.footnote)
                .foregroundStyle(.secondary)
                .padding(.leading, 20)
                .padding(.bottom, 4)
            }
        } else {
            Label {
                VStack(alignment: .leading, spacing: 3) {
                    Text(AppLocalization.text(activity.title))
                    Text(detail).font(.caption2).foregroundStyle(.secondary)
                }
            } icon: {
                Image(systemName: icon)
            }
            .foregroundStyle(activity.state == .failed ? Color.red : Color.primary)
            .frame(minHeight: 44, alignment: .leading)
        }
    }

    private var icon: String {
        switch activity.kind {
        case .thinking: "text.bubble"
        case .search: "magnifyingglass"
        case .imageSearch: "photo.on.rectangle"
        case .readPage, .fetchPage: "doc.text"
        case .contextTrim: "arrow.down.right.and.arrow.up.left"
        case .findInPage: "doc.text.magnifyingglass"
        case .web, .research: "globe"
        case .image, .createImage: "photo"
        case .createVideo: "film"
        }
    }
}

private func citedTurnSources(_ turnView: TurnView, details: ChatResponseDetails) -> [ChatWebSource] {
    let agentText = turnView.finalAnswer.flatMap { event -> String? in
        guard case .agentMessage(let p) = event.payload else { return nil }; return p.text
    } ?? ""
    let replyPrograms: [String] = {
        for event in turnView.agentEvents.reversed() {
            if case .generativeReply(let reply) = event.payload {
                return reply.blocks.compactMap { $0.payload?.surface?.program }
            }
        }
        return []
    }()
    return details.citedSources(in: ([agentText] + replyPrograms).joined(separator: "\n"))
}

private struct MessageWebSources: View {
    static let previewLimit = 3
    static let animationMillis = 390
    let details: ChatResponseDetails
    let isComplete: Bool
    let citedSources: [ChatWebSource]
    let visibleCount: Int?

    var body: some View {
        let sources = details.referenceSources
        let preview = citedSources.prefix(Self.previewLimit)
        let displayed = preview.prefix(visibleCount ?? preview.count).dropFirst()
        VStack(alignment: .leading, spacing: 8) {
            let title = sources.isEmpty
                ? (isComplete ? "搜索未返回可用来源" : "联网搜索")
                : AppLocalization.text("来源（\(sources.count)）", "Sources (\(sources.count))")
            Label(title, systemImage: "globe")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.secondary)
            ForEach(displayed) { source in
                MessageWebSourceLink(source: source)
                    .transition(.asymmetric(
                        insertion: .modifier(active: OpenUIPop(progress: 0), identity: OpenUIPop(progress: 1)),
                        removal: .identity
                    ))
            }
            if (visibleCount ?? preview.count) >= preview.count && (!details.searchQueries.isEmpty || !sources.isEmpty) {
                MessageDisclosure("搜索详情") {
                    VStack(alignment: .leading, spacing: 8) {
                        if !details.searchQueries.isEmpty {
                            Text("搜索关键词").foregroundStyle(.secondary)
                            ForEach(details.searchQueries, id: \.self) { query in
                                Text(verbatim: query)
                                    .textSelection(.enabled)
                            }
                        }
                        ForEach(Array(sources.enumerated()), id: \.element.id) { index, source in
                            MessageWebSourceLink(source: source, number: index + 1)
                        }
                    }
                    .padding(.top, 6)
                }
                .font(.caption)
            }
        }
        .animation(visibleCount == nil ? nil : .linear(duration: Double(Self.animationMillis) / 1000), value: visibleCount)
        .padding(.top, 6)
    }
}

private struct MessageWebSourceLink: View {
    let source: ChatWebSource
    var showsFullURL = false
    var number: Int? = nil

    var body: some View {
        Link(destination: source.url) {
            VStack(alignment: .leading, spacing: 2) {
                let title = source.title ?? source.url.host ?? source.url.absoluteString
                Text(verbatim: number.map { "\($0). \(title)" } ?? title)
                    .font(.footnote.weight(.medium))
                    .lineLimit(2)
                if let host = source.url.host {
                    Text(verbatim: showsFullURL ? source.url.absoluteString : (source.cited ? AppLocalization.text("已引用 · \(host)", "Cited · \(host)") : host))
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }
}

private func galleryOrder(blocks: [MarkdownBlock], images: [ChatWebImage]) -> (remaining: [ChatWebImage], inline: [ChatWebImage]) {
    let cards = blocks.compactMap { block -> ChatImageCards? in
        guard case let .widget(.imageCards(card)) = block else { return nil }
        return card
    }
    let profile = singleProfile(in: blocks)
    let portraits = images.filter { $0.portraitFor != nil && $0.portraitFor == profile?.title }
    let order = ChatImageCards.galleryOrder(images: images.filter { !portraits.contains($0) }, cards: cards)
    return (order.remaining, order.inline + portraits)
}

func profileCard(in markdown: String) -> ChatWidget.Profile? {
    singleProfile(in: MarkdownBlockParser.parse(markdown, widgetsEnabled: true, isStreaming: false))
}

private func singleProfile(in blocks: [MarkdownBlock]) -> ChatWidget.Profile? {
    let profiles = blocks.compactMap { block -> ChatWidget.Profile? in
        guard case let .widget(.profile(profile)) = block else { return nil }
        return profile
    }
    return profiles.count == 1 ? profiles.first : nil
}

func displayedGalleryImages(markdown: String, images: [ChatWebImage], allowsCardMarkup: Bool = true) -> [ChatWebImage] {
    guard !images.isEmpty, allowsCardMarkup else { return images }
    let blocks = MarkdownBlockParser.parse(markdown, widgetsEnabled: true, isStreaming: false)
    let order = galleryOrder(blocks: blocks, images: images)
    return order.remaining + order.inline
}

struct MarkdownMessageText: View {
    private let blocks: [MarkdownBlock]
    private let isStreaming: Bool
    private let remainingImages: [ChatWebImage]
    private let comparesImages: Bool
    private let pendingCardID: String?
    private let onCardStage: ((Int, CGRect?) -> Void)?
    private let onCardPresented: (String) -> Void

    init(markdown: String, widgetsEnabled: Bool, isStreaming: Bool, generativeReply: GenerativeReply?,
         images: [ChatWebImage], comparesImages: Bool,
         pendingCardID: String? = nil,
         onCardStage: ((Int, CGRect?) -> Void)? = nil,
         onCardPresented: @escaping (String) -> Void = { _ in }) {
        self.isStreaming = isStreaming
        self.comparesImages = comparesImages
        self.pendingCardID = pendingCardID
        self.onCardStage = onCardStage
        self.onCardPresented = onCardPresented
        let parsed = generativeReply?.blocks.flatMap { block -> [MarkdownBlock] in
            switch block.kind {
            case "markdown":
                return MarkdownBlockParser.parse(block.payload?.markdown ?? block.fallbackText,
                                                 widgetsEnabled: widgetsEnabled, isStreaming: isStreaming, openUISummary: GenerativeUICatalog.readableSummary)
            case "openui":
                if let surface = block.payload?.surface, surface.catalogVersion == GenerativeUICatalog.version { return [.generativeSurface(surface, block.fallbackText)] }
                return [.generativeFallback(block.fallbackText)]
            default:
                return [.generativeFallback(block.fallbackText)]
            }
        } ?? MarkdownBlockParser.parse(markdown, widgetsEnabled: widgetsEnabled, isStreaming: isStreaming, openUISummary: GenerativeUICatalog.readableSummary)
        blocks = Self.visibleBlocks(parsed, through: pendingCardID)
        let ordered = galleryOrder(blocks: blocks, images: images)
        remainingImages = ordered.remaining + ordered.inline
    }

    static func visibleBlocks(_ blocks: [MarkdownBlock], through pendingCardID: String?) -> [MarkdownBlock] {
        guard let pendingCardID, let index = blocks.firstIndex(where: {
            if case .generativeSurface(let surface, _) = $0 { return surface.surfaceId == pendingCardID }
            return false
        }) else { return blocks }
        return Array(blocks.prefix(through: index))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !remainingImages.isEmpty {
                ChatImageGallery(images: remainingImages, comparison: comparesImages && remainingImages.count == 2)
                    .id(remainingImages.map(\.url))
            }
            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in
                blockView(block)
            }
        }
    }

    @ViewBuilder
    private func blockView(_ block: MarkdownBlock) -> some View {
        switch block {
        case let .heading(level, text):
            MarkdownInlineText(text)
                .font(headingFont(for: level))
                .fontWeight(.bold)
        case let .paragraph(text):
            MarkdownInlineText(text)
        case let .list(isOrdered, items):
            VStack(alignment: .leading, spacing: 6) {
                ForEach(Array(items.enumerated()), id: \.offset) { index, item in
                    HStack(alignment: .firstTextBaseline, spacing: 8) {
                        Text(isOrdered ? "\(index + 1)." : "•")
                            .foregroundStyle(.secondary)
                        MarkdownInlineText(item)
                            .fixedSize(horizontal: false, vertical: true)
                            .layoutPriority(1)
                    }
                }
            }
        case let .quote(text):
            HStack(alignment: .top, spacing: 8) {
                Capsule()
                    .fill(Color.accentColor.opacity(0.7))
                    .frame(width: 3)
                MarkdownInlineText(text)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .layoutPriority(1)
            }
            .padding(.leading, 2)
        case let .code(code):
            ScrollView(.horizontal, showsIndicators: false) {
                Text(code)
                    .font(.system(.body, design: .monospaced))
                    .textSelection(.enabled)
                    .padding(10)
            }
            .background(Color.primary.opacity(0.08), in: RoundedRectangle(cornerRadius: 8))
        case let .table(headers, rows):
            MarkdownTable(headers: headers, rows: rows)
        case let .widget(widget):
            Text(widget.plainText)
        case .unavailableWidget:
            Text(ChatWidget.unavailableText).font(.footnote).foregroundStyle(.secondary)
        case let .generativeSurface(surface, fallbackText):
            OpenUICard(
                program: surface.program, fallback: fallbackText,
                animateEntrance: pendingCardID == surface.surfaceId,
                onStage: onCardStage,
                onPresented: { onCardPresented(surface.surfaceId) }
            )
                .disabled(isStreaming || pendingCardID == surface.surfaceId)
                .id(surface.surfaceId)
        case let .generativeFallback(fallbackText):
            if fallbackText == ChatWidget.unavailableText {
                Text(fallbackText).font(.footnote).foregroundStyle(.secondary)
            } else {
                Text(verbatim: fallbackText)
            }
        }
    }

    private func headingFont(for level: Int) -> Font {
        switch level {
        case 1:
            .title3
        case 2:
            .headline
        default:
            .subheadline
        }
    }
}

private struct MarkdownInlineText: View {
    let markdown: String

    init(_ markdown: String) {
        self.markdown = markdown
    }

    var body: some View {
        Text(attributedText)
            .textSelection(.enabled)
            .fixedSize(horizontal: false, vertical: true)
    }

    private var attributedText: AttributedString {
        do {
            return try AttributedString(
                markdown: markdown,
                options: AttributedString.MarkdownParsingOptions(
                    interpretedSyntax: .full,
                    failurePolicy: .returnPartiallyParsedIfPossible
                )
            )
        } catch {
            return AttributedString(markdown)
        }
    }
}

private struct MarkdownTable: View {
    let headers: [String]
    let rows: [[String]]

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            Grid(alignment: .leading, horizontalSpacing: 14, verticalSpacing: 8) {
                GridRow {
                    ForEach(headers.indices, id: \.self) { index in
                        MarkdownInlineText(headers[index])
                            .font(.subheadline.weight(.semibold))
                    }
                }
                Divider()
                    .gridCellColumns(max(headers.count, 1))
                ForEach(rows.indices, id: \.self) { rowIndex in
                    GridRow {
                        ForEach(headers.indices, id: \.self) { columnIndex in
                            MarkdownInlineText(cell(rowIndex, columnIndex))
                                .font(.subheadline)
                        }
                    }
                }
            }
            .padding(10)
        }
        .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 8))
    }

    private func cell(_ rowIndex: Int, _ columnIndex: Int) -> String {
        guard rows[rowIndex].indices.contains(columnIndex) else {
            return ""
        }
        return rows[rowIndex][columnIndex]
    }
}

enum MarkdownBlock {
    case heading(level: Int, text: String)
    case paragraph(String)
    case list(isOrdered: Bool, items: [String])
    case quote(String)
    case code(String)
    case table(headers: [String], rows: [[String]])
    case widget(ChatWidget)
    case unavailableWidget
    case generativeSurface(GenerativeReplyBlock.Surface, String)
    case generativeFallback(String)
}

enum MarkdownBlockParser {
    static func parse(_ markdown: String, widgetsEnabled: Bool, isStreaming: Bool, openUISummary: (String) -> String? = { _ in nil }) -> [MarkdownBlock] {
        let lines = markdown.components(separatedBy: .newlines)
        let pendingIndex = widgetsEnabled && isStreaming && ChatWidget.isCardFencePrefix(
            lines.last?.trimmingCharacters(in: .whitespaces) ?? ""
        ) ? lines.count - 1 : nil
        var blocks: [MarkdownBlock] = []
        var index = 0

        while index < lines.count, index != pendingIndex {
            let line = lines[index]
            let trimmed = line.trimmingCharacters(in: .whitespaces)
            guard !trimmed.isEmpty else {
                index += 1
                continue
            }

            if let opening = ChatWidget.markdownFence(trimmed) {
                let isCard = widgetsEnabled && (trimmed == ChatWidget.fence || trimmed == ChatWidget.openUIFence)
                index += 1
                var codeLines: [String] = []
                while index < lines.count {
                    let marker = lines[index].trimmingCharacters(in: .whitespaces)
                    if isCard ? marker == "```" : ChatWidget.closesMarkdownFence(marker, opening: opening) { break }
                    codeLines.append(lines[index])
                    index += 1
                }
                let closed = index < lines.count
                if closed { index += 1 }
                let code = codeLines.joined(separator: "\n")
                if isCard {
                    if closed, trimmed == ChatWidget.fence, let widget = ChatWidget.decode(code) {
                        blocks.append(.widget(widget))
                    } else if closed, trimmed == ChatWidget.openUIFence, let summary = openUISummary(code) {
                        blocks.append(.generativeFallback(summary))
                    } else if closed || !isStreaming {
                        blocks.append(.unavailableWidget)
                    }
                } else {
                    blocks.append(.code(code))
                }
                continue
            }

            if let heading = heading(in: trimmed) {
                blocks.append(.heading(level: heading.level, text: heading.text))
                index += 1
                continue
            }

            if index + 1 < lines.count,
               isTableSeparator(lines[index + 1]) {
                let headers = tableCells(line)
                index += 2
                var rows: [[String]] = []
                while index < lines.count,
                      lines[index].contains("|"),
                      !lines[index].trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    rows.append(tableCells(lines[index]))
                    index += 1
                }
                blocks.append(.table(headers: headers, rows: rows))
                continue
            }

            if trimmed.hasPrefix(">") {
                let quoteText = String(trimmed.dropFirst())
                    .trimmingCharacters(in: .whitespaces)
                if !quoteText.isEmpty {
                    blocks.append(.quote(quoteText))
                }
                index += 1
                continue
            }

            if let firstItem = listItem(in: trimmed) {
                let isOrdered = firstItem.isOrdered
                var items = [firstItem.text]
                index += 1
                while index < lines.count,
                      let item = listItem(in: lines[index].trimmingCharacters(in: .whitespaces)),
                      item.isOrdered == isOrdered {
                    items.append(item.text)
                    index += 1
                }
                blocks.append(.list(isOrdered: isOrdered, items: items))
                continue
            }

            var paragraphLines = [trimmed]
            index += 1
            while index < lines.count, index != pendingIndex,
                  !isBlockStart(lines, at: index) {
                let nextLine = lines[index].trimmingCharacters(in: .whitespaces)
                if nextLine.isEmpty { break }
                paragraphLines.append(nextLine)
                index += 1
            }
            blocks.append(.paragraph(paragraphLines.joined(separator: "\n")))
        }

        return blocks
    }

    private static func heading(in line: String) -> (level: Int, text: String)? {
        let level = line.prefix(while: { $0 == "#" }).count
        guard (1...6).contains(level) else { return nil }
        let text = line.dropFirst(level).trimmingCharacters(in: .whitespaces)
        return text.isEmpty ? nil : (level, text)
    }

    private static func listItem(in line: String) -> (isOrdered: Bool, text: String)? {
        if line.hasPrefix("- ") || line.hasPrefix("* ") || line.hasPrefix("+ ") {
            return (false, String(line.dropFirst(2)))
        }

        guard let periodIndex = line.firstIndex(of: "."),
              line[..<periodIndex].allSatisfy(\.isNumber),
              line.index(after: periodIndex) < line.endIndex,
              line[line.index(after: periodIndex)] == " " else {
            return nil
        }
        return (true, String(line[line.index(periodIndex, offsetBy: 2)...]))
    }

    private static func isTableSeparator(_ line: String) -> Bool {
        let cells = tableCells(line)
        return !cells.isEmpty && cells.allSatisfy { cell in
            let characters = cell.filter { !$0.isWhitespace }
            return characters.contains("-") && characters.allSatisfy { $0 == "-" || $0 == ":" }
        }
    }

    private static func tableCells(_ line: String) -> [String] {
        var content = line.trimmingCharacters(in: .whitespacesAndNewlines)
        if content.hasPrefix("|") { content.removeFirst() }
        if content.hasSuffix("|") { content.removeLast() }
        return content.split(separator: "|", omittingEmptySubsequences: false).map {
            $0.trimmingCharacters(in: .whitespaces)
        }
    }

    private static func isBlockStart(_ lines: [String], at index: Int) -> Bool {
        let line = lines[index].trimmingCharacters(in: .whitespaces)
        guard !line.isEmpty else { return true }
        if ChatWidget.markdownFence(line) != nil || heading(in: line) != nil || line.hasPrefix(">") || listItem(in: line) != nil {
            return true
        }
        return index + 1 < lines.count && isTableSeparator(lines[index + 1])
    }
}

private struct ComposerView: View {
    @Binding var draft: String
    var isDraftFocused: FocusState<Bool>.Binding
    let imageAttachments: [DraftImageAttachment]
    let isBusy: Bool
    let stopLabel: String
    let onShowCapabilities: () -> Void
    let onSend: () -> Void
    let onStop: () -> Void
    let onOpenCamera: () -> Void
    let onAppendImage: (DraftImageAttachment) -> Void
    let onImageImportError: (Error) -> Void
    let onRemoveImage: (UUID) -> Void

    @State private var selectedPhotoItems: [PhotosPickerItem] = []
    @State private var showingPhotoPicker = false

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if !imageAttachments.isEmpty {
                DraftImageStrip(
                    attachments: imageAttachments,
                    onRemove: onRemoveImage
                )
            }

            HStack(alignment: .bottom, spacing: 10) {
                Menu {
                    Button("拍照上传", systemImage: "camera", action: onOpenCamera)
                    Button("从相册选择图片", systemImage: "photo.on.rectangle") { showingPhotoPicker = true }
                    Button(AppLocalization.text("工具", "Tools"), systemImage: "sparkles", action: onShowCapabilities)
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundStyle(.primary)
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .disabled(isBusy)
                .accessibilityLabel(AppLocalization.text("附件和工具", "Attachments and Tools"))

                TextField("发消息…", text: $draft, axis: .vertical)
                    .font(.body)
                    .lineLimit(1...5)
                    .textFieldStyle(.plain)
                    .focused(isDraftFocused)
                    .disabled(isBusy)
                    .padding(.vertical, 7)

                sendOrStopButton
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 23, style: .continuous)
                .fill(Color(.systemBackground))
                .shadow(color: .black.opacity(0.10), radius: 18, x: 0, y: 6)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 23, style: .continuous)
                .stroke(Color(.separator).opacity(0.18), lineWidth: 1)
        )
        .padding(.horizontal, 12)
        .padding(.top, 8)
        .padding(.bottom, 8)
        .background(.ultraThinMaterial)
        .photosPicker(isPresented: $showingPhotoPicker, selection: $selectedPhotoItems,
                      maxSelectionCount: 8, matching: .images)
        .onChange(of: selectedPhotoItems) { _, items in loadSelectedPhotos(items) }
    }

    @ViewBuilder
    private var sendOrStopButton: some View {
        if isBusy {
            Button(action: onStop) {
                Image(systemName: "stop.fill")
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(Color.primary))
            }
            .buttonStyle(.plain)
            .accessibilityLabel(stopLabel)
        } else {
            Button(action: onSend) {
                Image(systemName: "arrow.up")
                    .font(.system(size: 17, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 34, height: 34)
                    .background(Circle().fill(canSend ? Color.primary : Color.secondary.opacity(0.35)))
            }
            .buttonStyle(.plain)
            .disabled(!canSend)
            .accessibilityLabel("发送")
        }
    }

    private var canSend: Bool {
        !draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            || !imageAttachments.isEmpty
    }

    private func loadSelectedPhotos(_ items: [PhotosPickerItem]) {
        guard !items.isEmpty else {
            return
        }

        Task {
            defer {
                selectedPhotoItems = []
            }

            for item in items {
                do {
                    guard let data = try await item.loadTransferable(type: Data.self) else {
                        throw ImageAttachmentError.invalidImage
                    }
                    onAppendImage(try ImageAttachmentStore.makeDraftAttachment(from: data))
                } catch {
                    onImageImportError(error)
                }
            }
        }
    }
}

private struct DraftImageStrip: View {
    let attachments: [DraftImageAttachment]
    let onRemove: (UUID) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(attachments) { attachment in
                    ZStack(alignment: .topTrailing) {
                        Image(uiImage: attachment.image)
                            .resizable()
                            .scaledToFill()
                            .frame(width: 62, height: 62)
                            .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                        Button {
                            onRemove(attachment.id)
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(.white)
                                .frame(width: 20, height: 20)
                                .background(Circle().fill(.black.opacity(0.65)))
                        }
                        .buttonStyle(.plain)
                        .offset(x: 6, y: -6)
                    }
                    .padding(.top, 6)
                    .padding(.trailing, 6)
                }
            }
        }
    }
}

struct MessageImageGrid: View {
    let attachments: [PersistedMessageImageAttachment]

    var body: some View {
        if let attachment = attachments.first, attachments.count == 1 {
            thumbnail(attachment)
        } else {
            LazyVGrid(
                columns: Array(repeating: GridItem(.fixed(88), spacing: 6), count: gridColumnCount),
                alignment: .leading,
                spacing: 6
            ) {
                ForEach(attachments, id: \.id) { attachment in
                    thumbnail(attachment)
                }
            }
        }
    }

    @ViewBuilder
    private func thumbnail(_ attachment: PersistedMessageImageAttachment) -> some View {
        if let image = UIImage(contentsOfFile: attachment.resolvedFileURL.path) {
            Image(uiImage: image)
                .resizable()
                .scaledToFill()
                .frame(width: 88, height: 88)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                .accessibilityLabel("消息图片")
        }
    }

    private var gridColumnCount: Int {
        min(max(attachments.count, 1), 3)
    }
}
