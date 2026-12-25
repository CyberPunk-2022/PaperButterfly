import Combine
import Foundation
import SwiftData
import UIKit
import PaperButterflyCore

@MainActor
final class ChatSessionController: ObservableObject {
    @Published var draft = ""
    @Published var imageAttachments: [DraftImageAttachment] = []
    @Published private(set) var isSending = false
    @Published var statusText: String?
    @Published var presentedError: String?
    @Published var liveResponseDetails: ChatResponseDetails? {
        didSet {
            guard let answer = liveAgentEventRef, let details = liveResponseDetails else { return }
            let previous = oldValue?.visibleActivities ?? []
            let activities = details.visibleActivities
            guard previous != activities || oldValue?.executionRecord != details.executionRecord else { return }
            do {
                for activity in activities where !previous.contains(activity) {
                    try eventStore.write(activityKind(for: activity.kind), payload: activity, for: answer) {
                        $0.decode(ChatActivity.self)?.id == activity.id
                    }
                }
                if let record = details.executionRecord, record != oldValue?.executionRecord {
                    try eventStore.write(.executionRecord, payload: record, for: answer) { _ in true }
                }
                persistChanges()
            } catch { presentedError = error.localizedDescription }
        }
    }
    @Published private(set) var liveGenerativeReply: GenerativeReply?
    /// 当前流式助手事件的 conversationID（供 UI 识别 live turn）
    private(set) var liveAgentConversationID: UUID?
    /// 本轮流式助手事件的 agentEventRef（writing back final text / status）
    private(set) var liveAgentEventRef: TurnEventEntity?
    private(set) var lastSentAgentEventID: UUID?
    private(set) var newCardIDs: Set<String> = []

    private let conversation: ConversationEntity
    var allowsGenerativeUI: Bool { conversation.allowsGenerativeUI }
    var conversationID: UUID { conversation.id }
    /// 角色扮演对话，不走 Agent 工具和搜索，保持简单问答
    var isCharacterConversation: Bool { conversation.characterID != nil }
    private var model: ModelProfileEntity
    private var provider: ProviderProfileEntity
    private let availableModels: [ModelProfileEntity]
    let availableProviders: [ProviderProfileEntity]
    let container: AppContainer
    private let modelContext: ModelContext
    let eventStore: TurnEventStore
    let webPageReader = WebPageReader()
    private var activeTurn: TurnHandle?
    private var generativeReplyAssembler: GenerativeUIReplyAssembler?
    private var generationBackgroundTaskID = UIBackgroundTaskIdentifier.invalid
    /// 当前流式 turn 的累积文字（assistant 回复）
    @Published private(set) var liveText = ""

    init(
        conversation: ConversationEntity,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        availableModels: [ModelProfileEntity],
        availableProviders: [ProviderProfileEntity],
        container: AppContainer,
        modelContext: ModelContext
    ) {
        self.conversation = conversation
        self.model = model
        self.provider = provider
        self.availableModels = availableModels
        self.availableProviders = availableProviders
        self.container = container
        self.modelContext = modelContext
        self.eventStore = TurnEventStore(context: modelContext)
    }

    // MARK: - 发送消息

    func send(turns: [TurnView], cardMessage: String? = nil) {
        let pendingAttachments = cardMessage == nil ? imageAttachments : []
        let normalizedDraft = (cardMessage ?? draft).trimmingCharacters(in: .whitespacesAndNewlines)
        guard (!normalizedDraft.isEmpty || !pendingAttachments.isEmpty), !isSending else { return }
        guard reserveTurn() else { return }

        let selectedModel = model
        let selectedProvider = provider
        let shouldGenerateInitialTitle = conversation.characterID == nil && conversation.title == "新对话"
            && turns.isEmpty && !normalizedDraft.isEmpty
        let userEventID = UUID()
        isSending = true
        statusText = "正在准备请求…"

        // 持久化用户附件文件
        let persistedAttachments: [PersistedMessageImageAttachment]
        do {
            persistedAttachments = try ImageAttachmentStore.persist(
                pendingAttachments,
                conversationID: conversation.id,
                messageID: userEventID
            )
        } catch {
            ImageAttachmentStore.removeMessageFiles(conversationID: conversation.id, messageID: userEventID)
            failBeforeStarting(error: error)
            return
        }

        // 写入 userMessage 事件
        let userPayload = UserMessagePayload(
            text: normalizedDraft,
            clientRequestId: userEventID.uuidString,
            executionMode: container.turnExecutor.mode.rawValue
        )
        let isNewConversation = conversation.modelContext == nil
        if isNewConversation { modelContext.insert(conversation) }

        let userEvent: TurnEventEntity
        let agentEventRef: TurnEventEntity
        do {
            userEvent = try eventStore.append(.userMessage, payload: userPayload, to: conversation.id)
            userEvent.id = userEventID

            // 写入用户附件事件
            for attachment in persistedAttachments {
                let attachPayload = UserAttachmentPayload(id: attachment.id, fileURL: attachment.fileURL,
                                                          mimeType: attachment.mimeType)
                try eventStore.append(.userAttachment, payload: attachPayload, to: conversation.id)
            }

            // 创建助手回复占位事件（status = pending）
            let agentPayload = AgentMessagePayload(
                text: "", phase: .finalAnswer, status: .pending,
                modelIdentifier: selectedModel.modelIdentifier
            )
            agentEventRef = try eventStore.append(.agentMessage, payload: agentPayload, to: conversation.id)
            conversation.updatedAt = Date()
            try modelContext.save()
        } catch {
            if isNewConversation { modelContext.delete(conversation) }
            ImageAttachmentStore.removeMessageFiles(conversationID: conversation.id, messageID: userEventID)
            failBeforeStarting(error: error)
            return
        }

        if cardMessage == nil {
            draft = ""
            self.imageAttachments = []
        }

        // 重建用户消息 TurnEvent
        guard let userTurnEvent = userEvent.toTurnEvent() else {
            failBeforeStarting(error: CocoaError(.fileReadUnknown))
            return
        }
        let attachmentEvents = (try? eventStore.events(.userAttachment, in: conversation.id))?.filter { $0.seq > userEvent.seq }.compactMap { $0.toTurnEvent() } ?? []

        let turn = PersistedChatTurn(
            user: userTurnEvent,
            attachments: attachmentEvents,
            agentEventRef: agentEventRef,
            history: turns,
            model: selectedModel,
            provider: selectedProvider,
            shouldGenerateInitialTitle: shouldGenerateInitialTitle,
            draftTransportData: Dictionary(uniqueKeysWithValues: pendingAttachments.compactMap { a in
                a.transportData.map { (a.id, $0) }
            })
        )

        newCardIDs.removeAll()
        lastSentAgentEventID = agentEventRef.id
        liveAgentEventRef = agentEventRef
        liveAgentConversationID = conversation.id
        liveResponseDetails = ChatResponseDetails()
        liveText = ""
        observe(container.turnExecutor.start(turn, in: self), agentEventRef: agentEventRef)
    }

    // MARK: - 中断恢复

    func retryInterrupted(agentEventRef: TurnEventEntity, in turns: [TurnView]) {
        guard !isSending else { return }
        guard case .agentMessage(let p) = agentEventRef.toTurnEvent()?.payload,
              p.status == .interrupted else { return }
        guard let selectedModel = availableModels.first(where: { $0.id == conversation.modelProfileID }),
              let selectedProvider = availableProviders.first(where: { $0.id == selectedModel.providerID }),
              let index = turns.firstIndex(where: { $0.finalAnswer?.id == agentEventRef.id }) else { return }
        let turnView = turns[index]
        if turnView.videoTask != nil {
            resumeVideo(agentEventRef: agentEventRef, in: turns)
            return
        }
        guard reserveTurn() else { return }

        // 重置助手事件状态
        let newPayload = AgentMessagePayload(
            text: "", phase: .finalAnswer, status: .streaming, modelIdentifier: p.modelIdentifier
        )
        if let data = try? JSONEncoder().encode(newPayload),
           let json = String(data: data, encoding: .utf8) {
            agentEventRef.payloadJSON = json
        }
        try? modelContext.save()

        let attachmentEvents = turnView.attachments
        let turn = PersistedChatTurn(
            user: turnView.userEvent,
            attachments: attachmentEvents,
            agentEventRef: agentEventRef,
            history: Array(turns.prefix(index)),
            model: selectedModel,
            provider: selectedProvider,
            shouldGenerateInitialTitle: false,
            draftTransportData: [:]
        )
        isSending = true
        newCardIDs.removeAll()
        lastSentAgentEventID = agentEventRef.id
        liveAgentEventRef = agentEventRef
        liveAgentConversationID = conversation.id
        liveResponseDetails = ChatResponseDetails.rebuild(from: turnView.agentEvents)
        liveText = ""
        observe(container.turnExecutor.start(turn, in: self), agentEventRef: agentEventRef)
    }

    // MARK: - 能力询问

    func runCapabilityReply(_ kind: CreatedMedia.Kind, turn: PersistedChatTurn) async {
        if turn.shouldGenerateInitialTitle {
            if case .userMessage(let p) = turn.user.payload {
                conversation.title = String(p.text.prefix(20))
            }
        }
        await runMediaTurn(agentEventRef: turn.agentEventRef, status: "正在检查创作配置…") { [self] in
            let text = await mediaAvailability().reply(for: kind)
            updateAgentEventText(turn.agentEventRef, text: text)
        }
    }

    // MARK: - 视频自动轮询

    func resumePendingVideoTasks(in turns: [TurnView]) {
        guard !isSending, !container.activeChatTurns.contains(conversation.id) else { return }
        guard let turnView = turns.first(where: { $0.videoTask != nil && [.pending, .streaming, .interrupted].contains($0.status) }),
              let status = (turnView.finalAnswer?.payload).flatMap({ if case .agentMessage(let p) = $0 { return p.status } else { return nil } }),
              (status == .pending || status == .streaming || status == .interrupted) else { return }
        guard let agentEventRef = turnView.finalAnswer
                .flatMap({ entity -> TurnEventEntity? in
                    guard let events = try? eventStore.events(for: conversation.id),
                          let match = events.first(where: { $0.id == entity.id }) else { return nil }
                    return match
                }) else { return }
        resumeVideo(agentEventRef: agentEventRef, in: turns)
    }

    func resumeVideo(agentEventRef: TurnEventEntity, in turns: [TurnView]) {
        guard !isSending else { return }
        guard let turnView = turns.first(where: { $0.finalAnswer?.id == agentEventRef.id }),
              let task = turnView.videoTask else { return }
        guard reserveTurn() else { return }
        isSending = true
        let handle = DirectTurnExecutor.localTask { [self] in
            liveAgentEventRef = agentEventRef
            liveAgentConversationID = conversation.id
            liveResponseDetails = ChatResponseDetails.rebuild(from: turnView.agentEvents)
            await runMediaTurn(agentEventRef: agentEventRef, status: "正在查询视频…") { [self] in
                guard let video = try await mediaClient(for: .video) else {
                    throw MediaGenerationClient.Failure("请先在设置中配置视频模型，再查询结果。")
                }
                try await waitForVideo(task, client: video, agentEventRef: agentEventRef)
                updateAgentEventText(agentEventRef, text: AppLocalization.text("视频已生成。"))
            }
        }
        observeMedia(handle, agentEventRef: agentEventRef)
    }

    func classifyInterruptedTurns(in turns: [TurnView]) {
        guard !isSending, !container.activeChatTurns.contains(conversation.id) else { return }
        let unfinished = turns.filter { $0.status == .pending || $0.status == .streaming }
        guard !unfinished.isEmpty else { return }
        do {
            let rows = try eventStore.events(for: conversation.id)
            let byID = Dictionary(uniqueKeysWithValues: rows.map { ($0.id, $0) })
            for turn in unfinished {
                guard let id = turn.finalAnswer?.id, let entity = byID[id],
                      let payload = entity.decode(AgentMessagePayload.self),
                      payload.isFinalAnswer, payload.status == turn.status else { continue }
                let complete = turn.executionRecord?.phase == .finished &&
                    !payload.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                updateAgentEventStatus(entity, status: complete ? .completed : .interrupted)
                for item in turn.processEvents {
                    guard var activity = item.visibleActivity, activity.state == .running,
                          let row = byID[item.id] else { continue }
                    activity.state = complete ? .completed : .stopped
                    row.payloadJSON = String(decoding: try JSONEncoder().encode(activity), as: UTF8.self)
                }
            }
        } catch { presentedError = error.localizedDescription }
        persistChanges()
    }

    // MARK: - observe

    private func observe(_ handle: TurnHandle, agentEventRef: TurnEventEntity) {
        container.activeChatTurns.insert(conversation.id)
        activeTurn = handle
        Task {
            do {
                try await handle.completion.value
                if handle.completion.isCancelled {
                    updateAgentEventStatus(agentEventRef, status: .cancelled)
                } else if let payload = agentEventRef.decode(AgentMessagePayload.self),
                          payload.status == .pending || payload.status == .streaming {
                    updateAgentEventStatus(agentEventRef, status: .completed)
                }
            } catch {
                let isCancelled = error is CancellationError || handle.completion.isCancelled
                let status: TurnMessageStatus = isCancelled ? .cancelled : .interrupted
                updateAgentEventStatus(agentEventRef, status: status,
                                       errorMessage: isCancelled ? nil : error.localizedDescription)
                if !isCancelled { presentedError = error.localizedDescription }
                liveResponseDetails?.failActiveCreation(error.localizedDescription)
            }
            finalizeAgentTurn(agentEventRef: agentEventRef)
            liveResponseDetails = nil
            liveGenerativeReply = nil
            generativeReplyAssembler = nil
            liveAgentEventRef = nil
            liveAgentConversationID = nil
            liveText = ""
            statusText = nil
            isSending = false
            activeTurn = nil
            container.activeChatTurns.remove(conversation.id)
            releaseTurn()
        }
    }

    private func observeMedia(_ handle: TurnHandle, agentEventRef: TurnEventEntity) {
        observe(handle, agentEventRef: agentEventRef)
    }

    func stop() { activeTurn?.cancel() }

    // MARK: - 助手事件写入

    /// 在 stream 循环里处理每个事件，把活动/图片/媒体写入事件流
    func handle(event: ChatStreamEvent, agentEventRef: TurnEventEntity) {
        guard !Task.isCancelled, liveAgentEventRef?.id == agentEventRef.id,
              activeTurn?.completion.isCancelled != true else { return }
        switch event {
        case let .status(status):
            statusText = status

        case let .contextTrimmed(omitted):
            liveResponseDetails?.recordContextTrim(omittedMessages: omitted)

        case .toolLoopStopped:
            break

        case .reasoningDelta(let text):
            if statusText != "正在思考…", liveResponseDetails?.runningWebActivity == nil {
                statusText = "正在思考…"
            }
            liveResponseDetails?.appendReasoning(text)

        case .reasoningStepCompleted(let step):
            liveResponseDetails?.completeReasoning(step: step)

        case let .researchActivity(activity):
            liveResponseDetails?.recordResearchActivity(activity)
            statusText = activity.state == .running ? AppLocalization.text("正在\(activity.title)…", AppLocalization.text(activity.title) + "…") : "正在整理资料…"

        case .discardDraft:
            newCardIDs.removeAll()
            generativeReplyAssembler?.discardDraft()
            liveGenerativeReply = nil
            liveText = ""
            updateAgentEventText(agentEventRef, text: "", status: .pending)
            statusText = "正在查证…"

        case let .webSearch(update):
            liveResponseDetails?.record(update, includeReasoning: false)
            if update.phase != .summary {
                statusText = liveResponseDetails?.runningWebActivity.map { AppLocalization.text("正在\($0.title)…", AppLocalization.text($0.title) + "…") } ?? "正在整理资料…"
            }

        case let .textDelta(delta):
            statusText = "正在回答…"
            updateAgentEventText(agentEventRef, status: .streaming)
            if let assembler = generativeReplyAssembler {
                assembler.append(delta)
                let reply = assembler.reply(messageID: agentEventRef.id, final: false)
                recordNewCards(in: reply)
                liveGenerativeReply = reply.blocks.contains { $0.kind != "markdown" } ? reply : nil
                liveText = reply.textSnapshot
            } else {
                liveText += delta
            }
            updateAgentEventText(agentEventRef, text: liveText, status: .streaming)

        case let .completed(_, stoppedNormally):
            commitGenerativeReply(to: agentEventRef, recoverFence: stoppedNormally)
            clearAgentCheckpoint(for: agentEventRef)
            updateAgentEventText(agentEventRef, text: liveText, status: .completed)
            statusText = nil
            persistChanges()

        case let .characterDraft(draft):
            guard !isCharacterConversation, var payload = agentEventRef.decode(AgentMessagePayload.self) else { return }
            payload.characterDraft = draft
            if let data = try? JSONEncoder().encode(payload) {
                agentEventRef.payloadJSON = String(decoding: data, as: UTF8.self)
            }

        case let .progressReport(value):
            let text = value.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !isCharacterConversation, !text.isEmpty, text.unicodeScalars.count <= 200 else { return }
            do {
                let rows = try eventStore.rows(for: agentEventRef)
                guard !rows.contains(where: {
                    guard case .agentMessage(let p) = $0.decodedPayload() else { return false }
                    return p.isProgressMessage && p.text == text
                }) else { return }
                let payload = AgentMessagePayload(text: text, phase: .commentary, status: .completed)
                try eventStore.write(.agentMessage, payload: payload, for: agentEventRef)
                persistChanges()
            } catch { presentedError = error.localizedDescription }
        }
    }

    private func activityKind(for kind: ChatActivity.Kind) -> TurnEventKind {
        switch kind {
        case .thinking: return .agentThinking
        case .search, .readPage, .web, .findInPage, .research: return .webSearch
        case .fetchPage: return .pageFetch
        case .imageSearch: return .imageSearch
        case .image: return .imageAnalysis
        case .contextTrim: return .contextTrim
        case .createImage, .createVideo: return .imageAnalysis
        }
    }

    func agentCheckpoint(for answer: TurnEventEntity, model: PaperButterflyCore.ModelConfiguration,
                         provider: ProviderConfiguration) throws -> AgentCheckpoint {
        let saved = try eventStore.rows(for: answer).first { $0.kind == .agentCheckpoint }
        return try AgentCheckpoint(answerID: answer.id, model: model, provider: provider,
                                   saved: saved?.payloadJSON, mediaCount: liveResponseDetails?.media.count ?? 0) {
            [weak self, weak answer] snapshot in
            guard let self, let answer, self.liveAgentEventRef?.id == answer.id,
                  answer.modelContext != nil, !Task.isCancelled else { throw CancellationError() }
            try self.eventStore.write(.agentCheckpoint, payload: snapshot, for: answer) { _ in true }
            try self.modelContext.save()
        }
    }

    private func clearAgentCheckpoint(for answer: TurnEventEntity) {
        do {
            try eventStore.rows(for: answer).filter { $0.kind == .agentCheckpoint }.forEach(modelContext.delete)
        } catch { presentedError = error.localizedDescription }
    }

    // MARK: - 助手事件状态更新

    func updateAgentEventText(_ entity: TurnEventEntity, text: String? = nil,
                                      status: TurnMessageStatus? = nil) {
        guard var payload: AgentMessagePayload = entity.decode(AgentMessagePayload.self) else { return }
        if let text { payload.text = text }
        if let status { payload.status = status }
        guard let data = try? JSONEncoder().encode(payload),
              let json = String(data: data, encoding: .utf8) else { return }
        entity.payloadJSON = json
    }

    func updateAgentEventStatus(_ entity: TurnEventEntity, status: TurnMessageStatus,
                                        errorMessage: String? = nil) {
        guard var payload: AgentMessagePayload = entity.decode(AgentMessagePayload.self) else { return }
        // Background expiration cancels the worker after persisting an interruption.
        if status == .cancelled && payload.status == .interrupted { return }
        if status == .completed || status == .cancelled || status == .failed {
            clearAgentCheckpoint(for: entity)
        }
        payload.status = status
        payload.errorMessage = errorMessage
        guard let data = try? JSONEncoder().encode(payload),
              let json = String(data: data, encoding: .utf8) else { return }
        entity.payloadJSON = json
    }

    // MARK: - Turn 结束时持久化

    /// turn 结束时把 liveResponseDetails 里的内容拆写成事件行
    private func finalizeAgentTurn(agentEventRef: TurnEventEntity) {
        guard var details = liveResponseDetails, details.hasSavedDetails else {
            persistChanges()
            return
        }
        let outcome: ChatActivity.State
        if case .agentMessage(let p) = agentEventRef.toTurnEvent()?.payload {
            switch p.status {
            case .cancelled: outcome = .stopped
            case .failed, .interrupted: outcome = .failed
            default: outcome = .completed
            }
        } else { outcome = .completed }
        details.finishActivities(as: outcome)
        if let references = details.referenceSnapshot, var answer = agentEventRef.decode(AgentMessagePayload.self) {
            answer.references = references
            do {
                agentEventRef.payloadJSON = String(decoding: try JSONEncoder().encode(answer), as: UTF8.self)
            } catch { presentedError = error.localizedDescription }
        }

        // galleryManifest
        if outcome == .completed, let turnEvents = try? eventStore.events(for: conversation.id) {
            let agentEvents = turnEvents.compactMap { $0.toTurnEvent() }
            let turnView = groupIntoTurns(agentEvents).first { $0.finalAnswer?.id == agentEventRef.id }
            let attachments = turnView?.attachments.compactMap { event -> ChatImageReference? in
                guard case .userAttachment(let p) = event.payload else { return nil }
                return .attachment(p.id)
            } ?? []
            let created = details.media.filter { $0.kind == .image }.map { ChatImageReference.attachment($0.id) }
            let webImages = displayedGalleryImages(markdown: liveText, images: details.displayImages, allowsCardMarkup: allowsGenerativeUI)
            let webRefs = webImages.compactMap { ChatWebImage.secureURL($0.url.absoluteString).map(ChatImageReference.web) }
            let manifest = GalleryManifest.capture(
                messageId: agentEventRef.id.uuidString.lowercased(),
                displayed: attachments + created + webRefs,
                previous: details.galleryManifest
            )
            if let manifest {
                try? eventStore.write(.galleryManifest, payload: manifest, for: agentEventRef) { _ in true }
                details.galleryManifest = manifest
            }
        }

        // webImages → 写入事件（只写尚未写入的）
        for image in details.displayImages {
            try? eventStore.write(.webImage, payload: image, for: agentEventRef) { $0.decode(ChatWebImage.self)?.url == image.url }
        }

        // createdMedia 和 videoTask 在 saveCreatedResult / waitForVideo 里实时写入
        // executionRecord 随 liveResponseDetails 在本轮内原位更新
        liveResponseDetails = details
        persistChanges()
    }

    // MARK: - 创作执行

    func executeCreation(_ plan: ChatCreationPlan, turns: [TurnView], agentEventRef: TurnEventEntity,
                         preparedPrompt: String? = nil) async throws -> String {
        let allMessages = turns.flatMap { turnView -> [ChatMessage] in
            makeRequestMessages(for: turnView, currentUserMessage: nil)
        }
        return try await executeCreationInternal(plan, messages: allMessages,
                                                  agentEventRef: agentEventRef, preparedPrompt: preparedPrompt)
    }

    private func executeCreationInternal(_ plan: ChatCreationPlan, messages: [ChatMessage],
                                          agentEventRef: TurnEventEntity, preparedPrompt: String? = nil) async throws -> String {
        let required = Set(plan.steps.map(\.capability))
        let image = required.contains(.image) ? try await mediaClient(for: .image) : nil
        let video = required.contains(.textToVideo) || required.contains(.imageToVideo) ? try await mediaClient(for: .video) : nil
        var capabilities: Set<ChatCreationPlan.Capability> = []
        if image != nil { capabilities.insert(.image) }
        if video != nil { capabilities.formUnion([.textToVideo, .imageToVideo]) }
        if let notice = plan.preflightMessage(available: capabilities) {
            return required.isSubset(of: capabilities) ? notice : notice + " 可在设置的「创作模型」中配置。"
        }

        let prompt: String
        if let preparedPrompt {
            prompt = preparedPrompt
        } else if let resolved = try await creationPrompt(plan, messages: messages) {
            prompt = resolved
        } else {
            return "前文的画面设定还不够明确。你可以补一句想画的角色或场景，我就可以继续生成。"
        }
        var output: CreatedMedia?
        for step in plan.steps {
            try Task.checkCancellation()
            switch step {
            case .image(let references):
                guard let image else { throw MediaGenerationClient.Failure("生图模型尚未配置。") }
                let format = MediaPreferences.imageFormat
                let supplied: [String]
                if case let .input(input) = references {
                    supplied = try imageInputs(input, allowsNetwork: ChatWebTurn.allowsNetwork(plan.request))
                } else { supplied = [] }
                let storedKey = try? await container.credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID)
                let key = storedKey?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let planner = ImageReferencePlanner(model: runCreativeAgent, search: { query in
                    try await ChatImageSearch.lookup(query: query, bochaAPIKey: key, session: self.container.toolSession)
                }, sample: { try await GalleryImageLoader.sample(for: $0, logReference: true, transport: self.container.toolSession) },
                emit: { [self] activity in
                    if activity.state == .running { statusText = "正在为生图准备参考图…" }
                    liveResponseDetails?.recordResearchActivity(activity)
                })
                statusText = "正在规划生图任务…"
                let brief = plan.steps.count > 1 ? "先生成一张静态图，作为视频参考。\n\(prompt)" : prompt
                let task = try await planner.prepare(request: plan.request, brief: brief, references: references,
                                                      suppliedImages: supplied, format: format, canSearch: !key.isEmpty && ChatWebTurn(question: plan.request).allowsSearch)
                statusText = "生图 Agent 正在整理提示词…"
                let result = try await ImageCreationAgent(model: runCreativeAgent).run(task, format: format, client: image) {
                    statusText = "生图 Agent 正在生成图片…"
                    liveResponseDetails?.startCreation(.image)
                }
                let media: CreatedMedia
                switch result {
                case .link(let url):
                    media = CreatedMedia(kind: .image, remoteURL: url)
                    try await saveCreatedResult(media, agentEventRef: agentEventRef)
                case .bytes(let bytes):
                    media = CreatedMedia(kind: .image, remoteURL: nil)
                    try await saveCreatedResult(media, bytes: bytes, agentEventRef: agentEventRef)
                }
                output = media
            case .textToVideo, .imageToVideo:
                if liveResponseDetails?.videoTask != nil {
                    return "已有视频任务待查询，请先查询原任务的结果。"
                }
                guard let video else { throw MediaGenerationClient.Failure("视频模型尚未配置。") }
                var refs: [MediaGenerationClient.VideoReference] = []
                if case .imageToVideo(let input) = step {
                    let urls: [String]
                    if case .previousStep = input, let out = output {
                        guard let url = ImageAttachmentStore.availableMediaURL(out, conversationID: conversation.id, messageID: agentEventRef.id) else {
                            throw MediaGenerationClient.Failure("无法读取上一步生成的参考图。")
                        }
                        urls = [url.isFileURL ? (try encodedImage(id: out.id, file: url)) : url.absoluteString]
                    } else {
                        urls = try imageInputs(input, allowsNetwork: ChatWebTurn.allowsNetwork(plan.request))
                    }
                    refs = urls.map(MediaGenerationClient.VideoReference.image)
                }
                for url in WebPageReader.links(in: plan.request, limit: 12) {
                    guard ChatWebTurn.allowsNetwork(plan.request), let safe = ChatWebImage.secureURL(url.absoluteString) else { continue }
                    switch safe.pathExtension.lowercased() {
                    case "mp4", "mov": refs.append(.video(safe.absoluteString))
                    case "mp3", "wav", "m4a": refs.append(.audio(safe.absoluteString))
                    default: break
                    }
                }
                statusText = "视频 Agent 正在准备镜头…"
                let job = try await VideoCreationAgent(model: runCreativeAgent)
                    .submit(request: plan.request, brief: prompt, references: refs, client: video) {
                        statusText = "视频 Agent 正在提交任务…"
                        liveResponseDetails?.startCreation(.video, detail: "提交任务")
                    }
                liveResponseDetails?.videoTask = job
                try eventStore.write(.videoTask, payload: job, for: agentEventRef) { _ in true }
                try modelContext.save()
                try await waitForVideo(job, client: video, agentEventRef: agentEventRef)
            }
        }
        let completion = video == nil ? "图片已生成。" : image == nil ? "视频已生成。" : "图片和视频已生成。"
        return AppLocalization.text(completion)
    }

    // MARK: - 视频等待

    private func waitForVideo(_ job: SubmittedVideoTask, client: MediaGenerationClient, agentEventRef: TurnEventEntity) async throws {
        for attempt in 0..<120 {
            if attempt > 0 { try await Task.sleep(for: .seconds(10)) }
            try Task.checkCancellation()
            switch try await client.videoState(job) {
            case .queued:
                statusText = "视频正在排队…"
                liveResponseDetails?.recordCreation(.video, state: .running, detail: "排队中")
            case .running:
                statusText = "正在生成视频…"
                liveResponseDetails?.recordCreation(.video, state: .running, detail: "生成中")
            case .succeeded(let url):
                try await saveCreatedResult(CreatedMedia(kind: .video, remoteURL: url), agentEventRef: agentEventRef)
                return
            case .failed(let message):
                liveResponseDetails?.videoTask = nil
                try eventStore.rows(for: agentEventRef).filter { $0.kind == .videoTask }.forEach { modelContext.delete($0) }
                liveResponseDetails?.recordCreation(.video, state: .failed, error: message)
                throw MediaGenerationClient.Failure(message)
            }
        }
        throw MediaGenerationClient.Failure("视频仍在服务端生成，可以稍后查询结果。")
    }

    private func saveCreatedResult(_ media: CreatedMedia, bytes: Data? = nil, agentEventRef: TurnEventEntity) async throws {
        do {
            try await ImageAttachmentStore.saveCreatedMedia(media, bytes: bytes, conversationID: conversation.id, messageID: agentEventRef.id)
        } catch {
            try Task.checkCancellation()
            if media.remoteURL == nil { throw error }
        }
        liveResponseDetails?.appendMedia(media)
        if media.kind == .video {
            liveResponseDetails?.videoTask = nil
            try eventStore.rows(for: agentEventRef).filter { $0.kind == .videoTask }.forEach { modelContext.delete($0) }
        }
        liveResponseDetails?.recordCreation(media.kind, state: .completed)
        try eventStore.write(.createdMedia, payload: media, for: agentEventRef)
        try modelContext.save()
    }

    // MARK: - 媒体辅助

    private func runMediaTurn(agentEventRef: TurnEventEntity, status: String = "正在准备创作…",
                               run: @MainActor () async throws -> Void) async {
        statusText = status
        updateAgentEventStatus(agentEventRef, status: .streaming)
        beginBackgroundExecution(for: agentEventRef)
        defer { endBackgroundExecution() }
        do {
            try Task.checkCancellation()
            try await run()
            try Task.checkCancellation()
            updateAgentEventStatus(agentEventRef, status: .completed)
        } catch {
            let isCancelled = error is CancellationError
            updateAgentEventStatus(agentEventRef, status: isCancelled ? .cancelled : .failed,
                                   errorMessage: isCancelled ? nil : error.localizedDescription)
            if !isCancelled {
                liveResponseDetails?.failActiveCreation(error.localizedDescription)
                if liveText.isEmpty { updateAgentEventText(agentEventRef, text: "创作未完成。") }
            }
        }
        persistChanges()
    }

    private func mediaClient(for kind: CreatedMedia.Kind) async throws -> MediaGenerationClient? {
        let settings = MediaPreferences.settings(for: kind)
        guard !settings.model.isEmpty,
              let key = try MediaPreferences.key(from: await container.credentialStore.apiKey(for: MediaPreferences.credentialID(for: kind)), for: settings),
              !key.isEmpty else { return nil }
        return try MediaGenerationClient(settings: settings, apiKey: key, session: container.toolSession)
    }

    func mediaAvailability() async -> ChatMediaAvailability {
        let image = (try? await mediaClient(for: .image)) != nil
        let video = (try? await mediaClient(for: .video)) != nil
        return ChatMediaAvailability(imageConfigured: image, videoConfigured: video)
    }

    func toolAvailability() async -> (search: Bool, image: Bool, video: Bool) {
        let media = await mediaAvailability()
        let nativeSearch = URL(string: provider.baseURLString).map {
            DeepSeekWebSearch.isAvailable(baseURL: $0, model: model.modelIdentifier)
        } ?? false
        let bocha = try? await container.credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID)
        let search = nativeSearch || bocha?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
        return (search, media.imageConfigured, media.videoConfigured)
    }

    // MARK: - 上下文组装

    /// 从 TurnView 重建发给模型的 ChatMessage 列表
    func makeRequestMessages(for turnView: TurnView, currentUserMessage: TurnEvent?) -> [ChatMessage] {
        var requestMessages: [ChatMessage] = []

        // system prompt
        let setting = conversationPrompt()
        let roleVoice = conversation.characterID == nil ? nil :
            AppLocalization.prompt("character.voice", chinese: "你就是你扮演的角色。括号内的动作、神态和心理描写使用第一人称或省略主语，避免第三人称指代，例如用「他」「她」或角色名指代自己。")
        let systemPrompt = [setting, roleVoice].compactMap { $0 }
            .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            .joined(separator: "\n\n")
        if !systemPrompt.isEmpty {
            requestMessages.append(ChatMessage(role: .system, content: [.text(systemPrompt)]))
        }

        // 用户消息
        let userContent = makeUserContent(turnView.userEvent, attachments: turnView.attachments)
        if !userContent.isEmpty {
            requestMessages.append(ChatMessage(id: turnView.userEvent.id, role: .user,
                                               content: userContent, createdAt: turnView.userEvent.createdAt))
        }

        // 助手回复（排除进度消息）
        for event in turnView.agentEvents {
            guard case .agentMessage(let p) = event.payload, p.isFinalAnswer else { continue }
            guard p.status == .completed else { continue }
            let text = assistantText(for: p)
            if !text.isEmpty {
                requestMessages.append(ChatMessage(id: event.id, role: .assistant,
                                                   content: [.text(text)], createdAt: event.createdAt))
            }
        }

        return requestMessages
    }

    /// 组装历史上下文：多轮 turns + 当前用户消息
    func makeHistoryMessages(turns: [TurnView], currentUser: TurnEvent, currentAttachments: [TurnEvent]) -> [ChatMessage] {
        var messages: [ChatMessage] = []

        // system prompt
        let setting = conversationPrompt()
        let roleVoice = conversation.characterID == nil ? nil :
            AppLocalization.prompt("character.voice", chinese: "你就是你扮演的角色。括号内的动作、神态和心理描写使用第一人称或省略主语，避免第三人称指代，例如用「他」「她」或角色名指代自己。")

        // Real user events from older chats can also lack a client request ID.
        let opening: TurnView? = conversation.characterID != nil ? turns.first.flatMap { first in
            guard first.isOpening, case .agentMessage(let p) = first.finalAnswer?.payload,
                  p.status == .completed else { return nil }
            return first
        } : nil

        let systemParts = [setting, roleVoice, opening.flatMap { view in
            if case .agentMessage(let p) = view.finalAnswer?.payload {
                return AppLocalization.text("【角色已经说过的开场白】\n", "[Opening line already spoken by the character]\n") + p.text
            }
            return nil
        }].compactMap { $0 }.filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

        if !systemParts.isEmpty {
            messages.append(ChatMessage(role: .system, content: [.text(systemParts.joined(separator: "\n\n"))]))
        }

        // 历史轮次（跳过 opening turn）
        for turn in turns where turn.userEvent.id != opening?.userEvent.id {
            let userContent = makeUserContent(turn.userEvent, attachments: turn.attachments)
            if !userContent.isEmpty {
                messages.append(ChatMessage(id: turn.userEvent.id, role: .user,
                                            content: userContent, createdAt: turn.userEvent.createdAt))
            }
            for event in turn.agentEvents {
                guard case .agentMessage(let p) = event.payload, p.isFinalAnswer else { continue }
                guard p.status == .completed else { continue }
                var text = assistantText(for: p)
                if !isCharacterConversation, let draft = p.characterDraft, p.createdCharacterID == nil {
                    text += draft.historyText
                }
                if !text.isEmpty {
                    messages.append(ChatMessage(id: event.id, role: .assistant,
                                               content: [.text(text)], createdAt: event.createdAt))
                }
            }
        }

        // 当前用户消息
        let currentContent = makeUserContent(currentUser, attachments: currentAttachments)
        messages.append(ChatMessage(id: currentUser.id, role: .user,
                                    content: currentContent, createdAt: currentUser.createdAt))
        return messages
    }

    private func makeUserContent(_ userEvent: TurnEvent, attachments: [TurnEvent]) -> [MessageContent] {
        var content: [MessageContent] = []
        if case .userMessage(let p) = userEvent.payload, !p.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            content.append(.text(p.text.trimmingCharacters(in: .whitespacesAndNewlines)))
        }
        for event in attachments {
            guard case .userAttachment(let p) = event.payload else { continue }
            content.append(.image(ImageAttachment(id: p.id, mimeType: p.mimeType, fileURL: p.resolvedFileURL)))
        }
        return content
    }

    private func assistantText(for payload: AgentMessagePayload) -> String {
        guard allowsGenerativeUI else { return payload.text.trimmingCharacters(in: .whitespacesAndNewlines) }
        let snapshot = ChatWidget.replacingFences(in: payload.text, openUISummary: GenerativeUICatalog.readableSummary)
        return snapshot.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - 图片引用

    func latestImageReferences(in turns: [TurnView]) -> [ChatImageReference] {
        for turn in turns.reversed() {
            let created = turn.mediaEvents.compactMap { event -> ChatImageReference? in
                guard case .createdMedia(let m) = event.payload, m.kind == .image else { return nil }
                return .attachment(m.id)
            }
            guard turn.status == .completed else {
                if !created.isEmpty { return created }
                continue
            }
            let attachments = turn.attachments.compactMap { event -> ChatImageReference? in
                guard case .userAttachment(let p) = event.payload else { return nil }
                return .attachment(p.id)
            }
            let local = attachments + created
            let webImgs = turn.webImageEvents.compactMap { event -> ChatWebImage? in
                guard case .webImage(let img) = event.payload else { return nil }
                return img
            }
            if let manifest = turn.galleryManifest,
               let restored = manifest.resolve(messageId: turn.userEvent.id.uuidString.lowercased(),
                                               available: local + webReferences(webImgs)) {
                return restored
            }
            if case .agentMessage(let p) = turn.finalAnswer?.payload {
                let rendered = displayedGalleryImages(markdown: p.text, images: webImgs, allowsCardMarkup: allowsGenerativeUI)
                let references = local + webReferences(rendered)
                if !references.isEmpty { return references }
            }
        }
        return []
    }

    private func webReferences(_ images: [ChatWebImage]) -> [ChatImageReference] {
        images.compactMap { ChatWebImage.secureURL($0.url.absoluteString).map(ChatImageReference.web) }
    }

    // MARK: - 图片输入（创作用）

    func imageInputs(_ input: ChatCreationPlan.ImageInput, allowsNetwork: Bool) throws -> [String] {
        guard case .assets(let references) = input else { throw MediaGenerationClient.Failure("缺少可用的参考图。") }
        guard references.count <= 4 else { throw MediaGenerationClient.Failure("最多支持 4 张参考图，请指定需要使用的图片序号。") }
        // Include attachments from the current question as well as previously saved turns.
        let turns = references.contains { if case .attachment = $0 { return true }; return false }
            ? try eventStore.turnViews(for: conversation.id) : []
        return try references.map { reference in
            switch reference {
            case .web(let url):
                guard allowsNetwork else { throw MediaGenerationClient.Failure("本轮已关闭联网，请上传参考图后重试。") }
                return url.absoluteString
            case .attachment(let id):
                for turn in turns.reversed() {
                    for event in turn.attachments {
                        if case .userAttachment(let file) = event.payload, file.id == id {
                            return try encodedImage(id: id, file: file.resolvedFileURL)
                        }
                    }
                }
                guard let url = ImageAttachmentStore.generatedImageURL(id: id, in: turns) else {
                    throw MediaGenerationClient.Failure("找不到参考图，请重新上传或贴上图片链接。")
                }
                if url.isFileURL { return try encodedImage(id: id, file: url) }
                guard allowsNetwork else { throw MediaGenerationClient.Failure("本轮已关闭联网，无法读取远程参考图。") }
                return url.absoluteString
            }
        }
    }

    private func encodedImage(id: UUID, file: URL) throws -> String {
        let input = ImageAttachment(id: id, mimeType: "image/jpeg", fileURL: file)
        let transport = try ImageAttachmentStore.transportAttachment(for: input, preparedData: nil)
        guard let data = transport.data else { throw MediaGenerationClient.Failure("无法读取参考图。") }
        return "data:image/jpeg;base64,\(data.base64EncodedString())"
    }

    // MARK: - 创作 prompt 生成

    private func creationPrompt(_ plan: ChatCreationPlan, messages: [ChatMessage]) async throws -> String? {
        let request = plan.request.replacingOccurrences(of: #"https?://[^\s，。；]+"#, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard plan.usesConversationContext else { return request }
        let earlier = messages.filter {
            ($0.role == .user || $0.role == .assistant) && !$0.content.isEmpty
        }.suffix(8).compactMap { msg -> String? in
            let role = msg.role == .user ? AppLocalization.text("用户") : AppLocalization.text("助手")
            let text = msg.content.compactMap { if case .text(let t) = $0 { return t } else { return nil } }.first ?? ""
            return text.isEmpty ? nil : "\(role) \(text.prefix(1_200))"
        }
        let setting = conversationPrompt()?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !earlier.isEmpty || !setting.isEmpty else { return nil }
        statusText = "正在根据前文整理画面设定…"
        let settingLabel = AppLocalization.text("会话设定", "Conversation setting")
        let context = (setting.isEmpty ? [] : ["\(settingLabel) \(setting.prefix(1_200))"]) + earlier
        let contextLabel = AppLocalization.text("前文", "Earlier conversation")
        let requestLabel = AppLocalization.text("当前创作请求", "Current creation request")
        let llm = try await container.makeProvider(configuration: provider.domainConfiguration())
        var promptModel = model.domainConfiguration()
        promptModel.defaultParameters.maximumOutputTokens = 512
        let promptRequest = ChatRequest(model: promptModel, messages: [
            ChatMessage(role: .system, content: [.text(ChatCreationPlan.contextInstructions)]),
            ChatMessage(role: .user, content: [.text("\(contextLabel)\n\(context.joined(separator: "\n\n"))\n\n\(requestLabel)\n\(request)")])
        ])
        var description = ""
        for try await event in llm.stream(request: promptRequest) {
            try Task.checkCancellation()
            if case .textDelta(let text) = event { description += text }
            if description.count > 1_600 { return nil }
        }
        return plan.resolvedPrompt(description, request: request)
    }

    // MARK: - 搜图

    func searchDisplayImages(_ lookup: ChatWebImage.Lookup, key: String?, turns: [TurnView],
                             inspectionQuestion: String?) async throws -> ImageDisplaySearchResult {
        if lookup.refersToPreviousSearch,
           let lastTurn = turns.last(where: { $0.status == .completed }),
           !lastTurn.webImageEvents.isEmpty {
            let candidates = lastTurn.webImageEvents.compactMap { event -> ChatWebImage? in
                guard case .webImage(let img) = event.payload else { return nil }
                return img
            }
            if !candidates.isEmpty {
                let images = try await GalleryImageLoader.displayable(
                    displayedGalleryImages(markdown: lastTurn.finalAnswer.flatMap { if case .agentMessage(let p) = $0.payload { return p.text } else { return nil } } ?? "",
                                          images: candidates, allowsCardMarkup: allowsGenerativeUI),
                    count: lookup.count, transport: container.toolSession)
                try Task.checkCancellation()
                if !images.isEmpty {
                    liveResponseDetails?.setDisplayImages(images, comparison: false)
                    return .init(images: images, handledVisualAnalysis: inspectionQuestion == nil)
                }
            }
        }
        if let image = VerifiedPortraits.forImageQuery(lookup.query) {
            return try await loadVerifiedPortrait(image, query: lookup.query)
        }
        guard let key = key?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty else {
            return .init(notice: "图片搜索需要在设置中配置博查 Key。")
        }
        try Task.checkCancellation()
        let recentTexts = turns.reversed().prefix(6).compactMap { turn -> String? in
            guard turn.status == .completed, case .userMessage(let p) = turn.userEvent.payload else { return nil }
            return p.text.isEmpty ? nil : p.text
        }.reversed() as [String]
        let query: String?
        do {
            query = try await lookup.resolvedQuery(recentMessages: { recentTexts },
                                                   selectSubject: { instructions, input in
                try await requestText(instructions: instructions, input: input, maximumOutputTokens: 512)
            })
        } catch ProviderError.emptyResponse { query = nil }
        guard let query else { return .init(notice: "你想看谁或哪个地方的图片？可以直接告诉我名称。") }
        return try await searchDisplayImages(query: query, key: key, count: lookup.count, inspectionQuestion: inspectionQuestion)
    }

    func searchDisplayImages(query: String, key: String, count: Int,
                             inspectionQuestion: String? = nil, profile: ChatWidget.Profile? = nil) async throws -> ImageDisplaySearchResult {
        if let image = VerifiedPortraits.forImageQuery(query) {
            return try await loadVerifiedPortrait(image, query: query, profile: profile)
        }
        try Task.checkCancellation()
        statusText = "正在搜索图片…"
        let id = "image-search:\(UUID())"
        liveResponseDetails?.startImageSearch(query, id: id)
        do {
            let candidates = try await ChatImageSearch.lookup(query: query, bochaAPIKey: key, session: container.toolSession)
            let matched = profile.map { p in candidates.filter(p.identifiesPortrait) } ?? candidates
            statusText = "正在检查图片能否加载…"
            let usesSearchSelection = profile == nil && !query.isEmpty
            let images: [ChatWebImage]; let didLoadImage: Bool
            if usesSearchSelection {
                (images, didLoadImage) = try await selectSearchImages(matched, count: count, query: query, inspectionQuestion: inspectionQuestion)
            } else {
                images = try await checkedDisplayImages(matched, count: count, profile: profile)
                didLoadImage = !images.isEmpty
            }
            try Task.checkCancellation()
            let error: String? = !images.isEmpty ? nil : candidates.isEmpty ? "没有搜到图片候选。" :
                matched.isEmpty ? "搜到了候选，但图片名称无法确认是这位人物。" :
                !didLoadImage ? "相关候选图片暂时无法加载。" : "视觉校验未找到与搜索词相关的图片。"
            liveResponseDetails?.finishImageSearch(images, error: error, id: id)
            return .init(images: images, query: query, candidateCount: candidates.count, notice: error, handledVisualAnalysis: usesSearchSelection)
        } catch {
            try Task.checkCancellation()
            let message = "图片搜索失败，请稍后重试。"
            liveResponseDetails?.finishImageSearch([], error: message, id: id)
            return .init(query: query, notice: message)
        }
    }

    func loadVerifiedPortrait(_ image: ChatWebImage, query: String, profile: ChatWidget.Profile? = nil) async throws -> ImageDisplaySearchResult {
        try Task.checkCancellation()
        statusText = "正在加载官方角色图…"
        let id = "verified-portrait:\(UUID())"
        liveResponseDetails?.startImageSearch(query, id: id)
        let images = try await checkedDisplayImages([image], count: 1, profile: profile)
        let notice = images.isEmpty ? "官方角色图暂时无法加载。" : nil
        liveResponseDetails?.finishImageSearch(images, error: notice, id: id)
        return .init(images: images, query: query, candidateCount: 1, notice: notice)
    }

    func loadProfilePortraits(_ profile: ChatWidget.Profile, fetchedPages: [WebPageFetchResult], key: String?) async throws {
        try Task.checkCancellation()
        if let image = VerifiedPortraits.forImageQuery(profile.title) {
            _ = try await loadVerifiedPortrait(image, query: profile.title, profile: profile)
            return
        }
        let explicit = try await checkedDisplayImages(fetchedPages.flatMap(profile.portraits(in:)), count: 2, profile: profile)
        if !explicit.isEmpty { liveResponseDetails?.setDisplayImages(explicit); return }
        var seen = Set(fetchedPages.flatMap { [$0.requestedURL, $0.url] })
        let readURLs = liveResponseDetails?.activityTimeline.compactMap { activity -> URL? in
            guard activity.state == .completed, [.readPage, .fetchPage].contains(activity.kind),
                  let source = activity.page, let url = ChatWebImage.secureURL(source.url.absoluteString),
                  seen.insert(url).inserted else { return nil }
            return url
        } ?? []
        for url in readURLs.prefix(2) {
            statusText = "正在检查来源页配图…"
            let page = try await webPageReader.fetch(url, sameHostRedirectsOnly: true)
            let images = try await checkedDisplayImages(profile.portraits(in: page), count: 2, profile: profile)
            if !images.isEmpty { liveResponseDetails?.setDisplayImages(images); return }
        }
        if let key, !key.isEmpty {
            let sources = try await findPortraitSourcePages(profile, key: key)
            let urls = Array(sources.compactMap { source -> URL? in seen.insert(source.url).inserted ? source.url : nil }.prefix(4))
            let reader = webPageReader
            let pages = try await withThrowingTaskGroup(of: (Int, WebPageFetchResult).self) { group in
                for (index, url) in urls.enumerated() { group.addTask { (index, try await reader.fetch(url, sameHostRedirectsOnly: true)) } }
                var pages: [(Int, WebPageFetchResult)] = []
                for try await page in group { pages.append(page) }
                return pages.sorted { $0.0 < $1.0 }.map(\.1)
            }
            let portraits = try await checkedDisplayImages(pages.flatMap(profile.portraits(in:)), count: 2, profile: profile)
            if !portraits.isEmpty { liveResponseDetails?.setDisplayImages(portraits); return }
            _ = try await searchDisplayImages(query: profile.portraitQuery ?? "\(profile.title) 人物图片", key: key, count: 2, profile: profile)
        }
    }

    private func findPortraitSourcePages(_ profile: ChatWidget.Profile, key: String) async throws -> [ChatWebSource] {
        statusText = "正在查找人物配图来源…"
        var activity = ChatActivity.search(id: "portrait-sources:\(UUID())", query: profile.portraitSourceQuery)
        liveResponseDetails?.recordResearchActivity(activity)
        do {
            let sources = try await ChatImageSearch.profileSources(profile, bochaAPIKey: key, session: container.toolSession)
            try Task.checkCancellation()
            activity.state = .completed; activity.results = sources
            liveResponseDetails?.recordResearchActivity(activity)
            return sources
        } catch {
            try Task.checkCancellation()
            activity.state = .failed; activity.errorCode = "未能查找人物配图来源。"
            liveResponseDetails?.recordResearchActivity(activity)
            return []
        }
    }

    private func checkedDisplayImages(_ images: [ChatWebImage], count: Int, profile: ChatWidget.Profile?) async throws -> [ChatWebImage] {
        var seen = Set<URL>()
        let unique = images.filter { seen.insert($0.url).inserted }
        let displayable = try await GalleryImageLoader.displayable(unique, count: count, transport: container.toolSession)
        try Task.checkCancellation()
        return displayable.map { var img = $0; img.portraitFor = profile?.title ?? img.portraitFor; return img }
    }

    private func selectSearchImages(_ candidates: [ChatWebImage], count: Int, query: String, inspectionQuestion: String?) async throws -> ([ChatWebImage], Bool) {
        let activeModel = model
        let visionModel = configuredVisionModel(for: activeModel) ?? (activeModel.capabilities.contains(.vision) ? activeModel : nil)
        let visionProvider = visionModel.flatMap { vm in vm.id == activeModel.id ? provider : availableProviders.first { $0.id == vm.providerID } }
        let tool = ImageAnalysisTool(container: container)
        let prompt = ChatWebImage.searchVerificationPrompt(query: query, question: inspectionQuestion)
        let maximumOutputTokens = inspectionQuestion == nil ? 160 : 384
        var seen = Set<URL>(); let unique = candidates.filter { seen.insert($0.url).inserted }
        var selected: [ChatWebImage] = []; var unverified: [ChatWebImage] = []; var didLoadImage = false
        for var image in unique.prefix(ChatWebImage.limit) {
            try Task.checkCancellation()
            guard let bytes = try await GalleryImageLoader.previewBytes(for: image, using: container.toolSession) else { continue }
            didLoadImage = true
            if let visionModel, visionModel.capabilities.contains(.vision), let visionProvider {
                statusText = "正在核对图片内容…"
                let attachment = ImageAttachment(mimeType: "image/jpeg", fileURL: image.url, data: bytes)
                do {
                    let analysis = try await tool.analyze(attachment: attachment, prompt: prompt, model: visionModel, provider: visionProvider, maximumOutputTokens: maximumOutputTokens, systemInstruction: ImageAnalysisTool.searchVerificationSystemInstruction, requiresStructuredResponse: true, disableThinking: true)
                    try Task.checkCancellation()
                    if analysis.relevant == false { continue }
                    if analysis.relevant == nil { unverified.append(image); continue }
                    let summary = analysis.summary.split(whereSeparator: \.isWhitespace).joined(separator: " ")
                    if !summary.isEmpty { image.observation = String(summary.prefix(140)) }
                } catch { try Task.checkCancellation(); if error is CancellationError { throw error }; unverified.append(image); continue }
            }
            selected.append(image)
            if selected.count == count { break }
        }
        return (selected + unverified.prefix(count - selected.count), didLoadImage)
    }

    // MARK: - 图片理解 evidence

    func referencedImageEvidence(_ references: [ChatImageReference], positions: [Int], turns: [TurnView], question: String,
                                 model: ModelProfileEntity?, provider: ProviderProfileEntity?, allowsNetwork: Bool) async throws -> String? {
        guard !references.isEmpty else { return "【会话图片】无法确定所指图片，请用户确认图片序号。不要猜测其内容。" }
        var evidence: [[String: String]] = []
        let group = latestImageReferences(in: turns)
        for (offset, reference) in references.enumerated() {
            var file: URL?; var image: ChatWebImage?; var entry: [String: String] = [:]
            switch reference {
            case .web(let url):
                image = turns.reversed().lazy.compactMap { turn -> ChatWebImage? in
                    turn.webImageEvents.compactMap { event -> ChatWebImage? in
                        guard case .webImage(let img) = event.payload, img.url == url else { return nil }
                        return img
                    }.first
                }.first
                guard let image else { continue }
                entry["source"] = (image.sourceURL ?? url).absoluteString
                entry["title"] = image.title
                entry["observation"] = image.caption
            case .attachment(let id):
                guard let url = ImageAttachmentStore.generatedImageURL(id: id, in: turns) else { continue }
                entry["origin"] = "generated_image"
                if url.isFileURL { file = url } else { image = ChatWebImage(url: url.absoluteString) }
            }
            let position = positions.indices.contains(offset) ? positions[offset] : group.firstIndex(of: reference).map { $0 + 1 }
            if let position { entry["displayPosition"] = String(position) }
            if let model, let provider, model.capabilities.contains(.vision) {
                do {
                    let attachment: ImageAttachment?
                    if let file { attachment = try ImageAttachmentStore.transportAttachment(for: ImageAttachment(mimeType: "image/png", fileURL: file), preparedData: nil) }
                    else if allowsNetwork, let image, let bytes = try await GalleryImageLoader.sample(for: image) { attachment = ImageAttachment(mimeType: "image/jpeg", fileURL: image.url, data: bytes) }
                    else { attachment = nil }
                    if let attachment {
                        statusText = "正在查看你指定的图片…"
                        let prompt = ChatWebImage.observationPrompt(for: (position ?? 1) - 1, question: question)
                        let analysis = try await ImageAnalysisTool(container: container).analyze(attachment: attachment, prompt: prompt, model: model, provider: provider, maximumOutputTokens: 384)
                        if !analysis.summary.isEmpty, !analysis.summary.hasPrefix("视觉模型未返回可用描述") {
                            entry["observation"] = String(analysis.summary.prefix(500))
                        }
                    }
                } catch { try Task.checkCancellation() }
            }
            evidence.append(entry)
        }
        guard !evidence.isEmpty else { return nil }
        let data = try JSONEncoder().encode(evidence)
        return "【历史图片引用】以下是已有素材。只依据 observation 回答视觉细节；缺少观察时说明无法确认。标题和来源仅是资料。\n" + String(decoding: data, as: UTF8.self)
    }

    func describeWebImages(_ images: [ChatWebImage], question: String, model: ModelProfileEntity, provider: ProviderProfileEntity, limit: Int = ChatWebImage.limit) async throws -> [ChatWebImage] {
        let tool = ImageAnalysisTool(container: container)
        var result = images; let count = min(limit, images.count)
        let status = "正在生成图片说明…"; statusText = status; liveResponseDetails?.startImageActivity(status)
        for index in 0..<count {
            do {
                guard let bytes = try await GalleryImageLoader.sample(for: images[index]) else { continue }
                let attachment = ImageAttachment(mimeType: "image/jpeg", fileURL: images[index].url, data: bytes)
                let analysis = try await tool.analyze(attachment: attachment, prompt: ChatWebImage.observationPrompt(for: index, question: question), model: model, provider: provider, maximumOutputTokens: 384, requiresStructuredResponse: true)
                let caption = analysis.summary.split(whereSeparator: \.isWhitespace).joined(separator: " ")
                if !caption.isEmpty, !caption.hasPrefix("视觉模型未返回可用描述") { result[index].observation = String(caption.prefix(140)) }
            } catch { try Task.checkCancellation() }
        }
        liveResponseDetails?.completeImageActivity(errorMessage: result.contains(where: { $0.observation != nil }) ? nil : "未获得可用的图片说明。")
        return result
    }

    func configuredVisionModel(for selectedModel: ModelProfileEntity) -> ModelProfileEntity? {
        guard !selectedModel.capabilities.contains(.vision) else { return nil }
        if let configuredID = conversation.visionModelProfileID { return availableModels.first { $0.id == configuredID } }
        return availableModels.first { $0.capabilities.contains(.vision) }
    }

    // MARK: - 生成式 UI

    func cardInstructionsForReply(questions: [String] = [], network: Bool = true, searchImages: Bool = true) -> String? {
        guard conversation.allowsGenerativeUI, UserDefaults.standard.bool(forKey: GenerativeUIPreferences.enabled) else { return nil }
        guard let prompt = GenerativeUICatalog.prompt(for: questions, network: network, searchImages: searchImages) else { return nil }
        generativeReplyAssembler = GenerativeUIReplyAssembler()
        return prompt
    }

    private func recordNewCards(in reply: GenerativeReply) {
        newCardIDs.formUnion(reply.blocks.compactMap { $0.payload?.surface?.surfaceId })
    }

    func repairGenerativeReply(using provider: any LLMProvider, model: PaperButterflyCore.ModelConfiguration, prompt: String) async throws {
        guard let generativeReplyAssembler else { return }
        statusText = "正在回答…"
        do {
            try await generativeReplyAssembler.repair(using: provider, model: model, prompt: prompt)
        } catch {
            // The main stream already completed. Preserve its validated fallback and trailing text.
            if Task.isCancelled, let answer = liveAgentEventRef {
                commitGenerativeReply(to: answer)
                updateAgentEventText(answer, text: liveText)
            }
            throw error
        }
    }

    private func commitGenerativeReply(to agentEventRef: TurnEventEntity, recoverFence: Bool = false) {
        guard let assembler = generativeReplyAssembler else { return }
        let reply = assembler.reply(messageID: agentEventRef.id, final: true, recoverFence: recoverFence)
        recordNewCards(in: reply)
        liveText = reply.textSnapshot
        if reply.blocks.contains(where: { $0.kind != "markdown" }) {
            liveGenerativeReply = reply
            try? eventStore.write(.generativeReply, payload: reply, for: agentEventRef) { _ in true }
        }
        generativeReplyAssembler = nil
    }

    // MARK: - 标题生成

    func generateInitialTitle(from firstQuestion: String, model: ModelProfileEntity, provider: ProviderProfileEntity) async {
        guard conversation.title == "新对话" else { return }
        do {
            let llmProvider = try await container.makeProvider(configuration: provider.domainConfiguration())
            let request = ChatRequest(model: model.domainConfiguration(), messages: [
                ChatMessage(role: .system, content: [.text(TitleTextNormalizer.systemInstruction)]),
                ChatMessage(role: .user, content: [.text(firstQuestion)])
            ])
            var generatedTitle = ""
            for try await event in llmProvider.stream(request: request) {
                if case let .textDelta(delta) = event { generatedTitle += delta }
            }
            let title = TitleTextNormalizer.normalize(generatedTitle)
            guard conversation.title == "新对话" else { return }
            let resolvedTitle = title.isEmpty ? String(firstQuestion.prefix(20)) : title
            if resolvedTitle.isEmpty { return }
            conversation.title = resolvedTitle; conversation.updatedAt = Date(); persistChanges()
        } catch { return }
    }

    // MARK: - 回溯

    func rewind(to targetTurn: TurnView, in turns: [TurnView]) {
        guard !isSending else { presentedError = "正在生成中，请先停止再回溯。"; return }
        guard let anchor = turns.firstIndex(where: { $0.userEvent.id == targetTurn.userEvent.id }) else {
            presentedError = AppLocalization.text("找不到要回溯的消息。")
            return
        }
        // Opening placeholders have no draft or attachments. Keep the opening and rewind the first user turn.
        let targetIndex = turns[anchor].isOpening ? anchor + 1 : anchor
        guard turns.indices.contains(targetIndex) else { return }
        let restored = turns[targetIndex]
        guard case .userMessage(let message) = restored.userEvent.payload else { return }
        var images: [DraftImageAttachment] = []
        for event in restored.attachments {
            guard case .userAttachment(let p) = event.payload,
                  let data = try? Data(contentsOf: p.resolvedFileURL),
                  let image = UIImage(data: data) else {
                presentedError = AppLocalization.text("无法读取原消息中的图片，已保留聊天记录。")
                return
            }
            images.append(DraftImageAttachment(id: p.id, image: image, mimeType: p.mimeType, data: data))
        }
        let removedTurns = turns[targetIndex...]
        let removed = removedTurns.flatMap { [$0.userEvent] + $0.attachments + $0.agentEvents }
        let ids = Set(removed.map(\.id))
        do {
            let entities = try eventStore.events(for: conversation.id).filter { ids.contains($0.id) }
            guard entities.count == ids.count else {
                presentedError = AppLocalization.text("找不到要回溯的消息。")
                return
            }
            entities.forEach(modelContext.delete)
            conversation.updatedAt = Date()
            try modelContext.save()
        } catch {
            modelContext.rollback()
            presentedError = "回溯失败：\(error.localizedDescription)"
            return
        }

        draft = message.text
        imageAttachments = images
        statusText = nil
        presentedError = nil
        // Do not remove files until the history change is durable.
        for turn in removedTurns {
            for event in turn.attachments {
                if case .userAttachment(let p) = event.payload {
                    try? FileManager.default.removeItem(at: p.resolvedFileURL)
                }
            }
            if let answer = turn.finalAnswer {
                ImageAttachmentStore.removeMessageFiles(conversationID: conversation.id, messageID: answer.id)
            }
        }
    }

    // MARK: - 对话设置

    func appendImageAttachment(_ attachment: DraftImageAttachment) { imageAttachments.append(attachment) }
    func removeImageAttachment(id: UUID) { imageAttachments.removeAll { $0.id == id } }

    func selectModel(_ model: ModelProfileEntity, provider: ProviderProfileEntity) {
        guard !isSending else { presentedError = "正在生成中，无法切换模型。"; return }
        useSavedModel(model, provider: provider)
        conversation.modelProfileID = model.id; conversation.updatedAt = Date(); persistChanges()
    }

    func useSavedModel(_ model: ModelProfileEntity, provider: ProviderProfileEntity) {
        self.model = model; self.provider = provider
    }

    func selectVisionModel(_ model: ModelProfileEntity?) {
        guard !isSending else { presentedError = "正在生成中，无法切换视觉辅助模型。"; return }
        conversation.visionModelProfileID = model?.id; conversation.updatedAt = Date(); persistChanges()
    }

    func rewriteCharacterReply(agentEventRef: TurnEventEntity, text: String) throws {
        guard let characterID = conversation.characterID,
              !isSending, !container.activeCharacterTurns.contains(characterID),
              !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              agentEventRef.conversationID == conversation.id,
              case .agentMessage(let payload) = agentEventRef.decodedPayload(),
              payload.isFinalAnswer,
              let firstUser = try eventStore.events(.userMessage, in: conversation.id).first,
              firstUser.seq < agentEventRef.seq else {
            throw CocoaError(.fileWriteUnknown, userInfo: [NSLocalizedDescriptionKey: "这条回复当前无法改写。"])
        }
        updateAgentEventText(agentEventRef, text: text)
        conversation.updatedAt = Date()
        do { try modelContext.save() } catch { modelContext.rollback(); throw error }
    }

    // MARK: - 后台执行

    func beginBackgroundExecution(for agentEventRef: TurnEventEntity) {
        generationBackgroundTaskID = UIApplication.shared.beginBackgroundTask(withName: "Finish chat reply") { [weak self] in
            guard let self else { return }
            defer { self.endBackgroundExecution() }
            guard UIApplication.shared.applicationState != .active else { return }
            self.interruptForBackgroundExpiration(agentEventRef)
        }
    }

    func interruptForBackgroundExpiration(_ answer: TurnEventEntity) {
        guard liveAgentEventRef?.id == answer.id, activeTurn?.completion.isCancelled == false,
              let payload = answer.decode(AgentMessagePayload.self),
              payload.status == .pending || payload.status == .streaming else { return }
        updateAgentEventStatus(answer, status: .interrupted,
                               errorMessage: liveResponseDetails?.videoTask != nil
                                ? "iOS 后台等待已暂停，可以回到对话查询视频结果。"
                                : "iOS 后台执行时间已用完，本轮回复中断。")
        persistChanges()
        activeTurn?.cancel()
    }

    func endBackgroundExecution() {
        let id = generationBackgroundTaskID
        guard id != .invalid else { return }
        generationBackgroundTaskID = .invalid
        UIApplication.shared.endBackgroundTask(id)
    }

    // MARK: - 私有辅助

    private func runCreativeAgent(instructions: String, input: String) async throws -> String {
        try await requestText(instructions: instructions, input: input, maximumOutputTokens: 2_048)
    }

    private func requestText(instructions: String, input: String, maximumOutputTokens: Int) async throws -> String {
        let p = try await container.makeProvider(configuration: provider.domainConfiguration())
        var configuration = model.domainConfiguration()
        configuration.defaultParameters.maximumOutputTokens = maximumOutputTokens
        let request = ChatRequest(model: configuration, messages: [
            ChatMessage(role: .system, content: [.text(instructions)]),
            ChatMessage(role: .user, content: [.text(input)])
        ])
        var output = ""
        for try await event in p.stream(request: request) {
            try Task.checkCancellation()
            if case let .textDelta(delta) = event { output += delta }
            if output.utf8.count > 12_000 { throw MediaGenerationClient.Failure("模型的响应超出长度限制。") }
        }
        return output
    }

    private func conversationPrompt() -> String? {
        let stored = conversation.systemPrompt
        guard AppLocalization.language == .english, let id = conversation.characterID,
              let profile = try? modelContext.fetch(FetchDescriptor<CharacterProfileEntity>(predicate: #Predicate { $0.id == id })).first,
              profile.systemPrompt == stored else { return stored }
        return profile.systemPrompt(language: .english)
    }

    private func failBeforeStarting(error: Error) {
        releaseTurn(); isSending = false; statusText = nil; presentedError = error.localizedDescription
    }

    private func reserveTurn() -> Bool {
        guard !container.activeChatTurns.contains(conversation.id) else {
            presentedError = AppLocalization.text("当前对话正在生成回复，请稍后再试。", "A reply is in progress in this chat. Try again shortly.")
            return false
        }
        guard let characterID = conversation.characterID else { return true }
        guard container.activeCharacterTurns.insert(characterID).inserted else {
            presentedError = "这个角色正在生成回复，请稍后再试。"; return false
        }
        return true
    }

    private func releaseTurn() {
        if let characterID = conversation.characterID { container.activeCharacterTurns.remove(characterID) }
    }

    func persistChanges() {
        guard conversation.modelContext != nil else { return }
        do { try modelContext.save() } catch { presentedError = "保存对话失败：\(error.localizedDescription)" }
    }
}
