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
    @Published var liveResponseDetails: ChatResponseDetails?
    @Published private(set) var liveGenerativeReply: GenerativeReply?
    private(set) var liveResponseMessageID: UUID?
    private(set) var lastSentAssistantID: UUID?
    private(set) var newCardIDs: Set<String> = []

    private let conversation: ConversationEntity
    var allowsGenerativeUI: Bool { conversation.allowsGenerativeUI }
    private var model: ModelProfileEntity
    private var provider: ProviderProfileEntity
    private let availableModels: [ModelProfileEntity]
    let availableProviders: [ProviderProfileEntity]
    let container: AppContainer
    private let modelContext: ModelContext
    let webPageReader = WebPageReader()
    private var activeTurn: TurnHandle?
    private var generativeReplyAssembler: GenerativeUIReplyAssembler?
    private var generationBackgroundTaskID = UIBackgroundTaskIdentifier.invalid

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
    }

    func send(history: [MessageEntity], cardMessage: String? = nil) {
        let pendingAttachments = cardMessage == nil ? imageAttachments : []
        let normalizedDraft = (cardMessage ?? draft).trimmingCharacters(in: .whitespacesAndNewlines)
        guard (!normalizedDraft.isEmpty || !pendingAttachments.isEmpty), !isSending else {
            return
        }
        guard reserveCharacterTurn() else { return }

        let selectedModel = model
        let selectedProvider = provider
        let shouldGenerateInitialTitle = conversation.characterID == nil && conversation.title == "新对话"
            && history.isEmpty
            && !normalizedDraft.isEmpty
        let userMessageID = UUID()
        isSending = true
        statusText = "正在准备请求…"

        let persistedAttachments: [PersistedMessageImageAttachment]
        do {
            persistedAttachments = try ImageAttachmentStore.persist(
                pendingAttachments,
                conversationID: conversation.id,
                messageID: userMessageID
            )
        } catch {
            ImageAttachmentStore.removeMessageFiles(conversationID: conversation.id, messageID: userMessageID)
            failBeforeStarting(error: error)
            return
        }

        let userMessage = MessageEntity(
            id: userMessageID,
            conversationID: conversation.id,
            role: .user,
            text: normalizedDraft
        )
        userMessage.imageAttachments = persistedAttachments
        // One assistant placeholder represents one send, including any transport retries.
        let requestID = UUID()
        let assistantMessage = MessageEntity(
            id: requestID,
            conversationID: conversation.id,
            parentMessageID: userMessage.id,
            role: .assistant,
            text: "",
            status: .pending,
            modelIdentifier: selectedModel.modelIdentifier,
            clientRequestID: requestID,
            executionMode: container.turnExecutor.mode
        )

        let isNewConversation = conversation.modelContext == nil
        if isNewConversation { modelContext.insert(conversation) }
        modelContext.insert(userMessage)
        modelContext.insert(assistantMessage)
        let previousUpdate = conversation.updatedAt
        conversation.updatedAt = Date()

        do {
            try modelContext.save()
        } catch {
            modelContext.delete(assistantMessage)
            modelContext.delete(userMessage)
            conversation.updatedAt = previousUpdate
            if isNewConversation { modelContext.delete(conversation) }
            ImageAttachmentStore.removeMessageFiles(conversationID: conversation.id, messageID: userMessageID)
            failBeforeStarting(error: error)
            return
        }

        if cardMessage == nil {
            draft = ""
            imageAttachments = []
        }
        let turn = PersistedChatTurn(
            user: userMessage,
            assistant: assistantMessage,
            history: history,
            model: selectedModel,
            provider: selectedProvider,
            shouldGenerateInitialTitle: shouldGenerateInitialTitle,
            draftTransportData: Dictionary(uniqueKeysWithValues: pendingAttachments.compactMap { attachment in
                attachment.transportData.map { (attachment.id, $0) }
            })
        )
        newCardIDs.removeAll()
        lastSentAssistantID = assistantMessage.id
        liveResponseMessageID = assistantMessage.id
        liveResponseDetails = ChatResponseDetails()
        observe(container.turnExecutor.start(turn, in: self), for: assistantMessage)
    }

    /// 恢复一条被中断的助手消息。重新执行该 turn，从 executionRecord 中读取已完成的阶段，
    /// 跳过已完成的创作步骤，不完整的阶段从头重新执行。
    func retryInterrupted(_ assistant: MessageEntity, in messages: [MessageEntity]) {
        guard !isSending, assistant.status == .interrupted, assistant.executionMode == .direct else { return }
        guard reserveCharacterTurn() else { return }

        // 找到对应的用户消息
        guard let userMessage = messages.last(where: { $0.role == .user && $0.createdAt <= assistant.createdAt }) else { return }
        let history = messages.filter { $0.id != userMessage.id && $0.id != assistant.id && $0.createdAt < assistant.createdAt }

        guard let selectedModel = availableModels.first(where: { $0.id == conversation.modelProfileID }),
              let selectedProvider = availableProviders.first(where: { $0.id == selectedModel.providerID }) else { return }

        assistant.status = .streaming
        assistant.errorMessage = nil
        // 保留已有 responseDetails（包含已完成的素材），重置 executionRecord.phase
        var details = assistant.responseDetails ?? ChatResponseDetails()
        details.executionRecord = details.executionRecord.map { r in
            TurnExecutionRecord(phase: .contextAssembly, steps: r.steps, interrupted: false, ledger: r.ledger)
        } ?? TurnExecutionRecord(phase: .contextAssembly)
        assistant.responseDetails = details

        let turn = PersistedChatTurn(
            user: userMessage,
            assistant: assistant,
            history: history,
            model: selectedModel,
            provider: selectedProvider,
            shouldGenerateInitialTitle: false,
            draftTransportData: [:]
        )
        isSending = true
        newCardIDs.removeAll()
        lastSentAssistantID = assistant.id
        liveResponseMessageID = assistant.id
        liveResponseDetails = details
        observe(container.turnExecutor.start(turn, in: self), for: assistant)
    }

    func runCapabilityReply(_ kind: CreatedMedia.Kind, turn: PersistedChatTurn) async {
        if turn.shouldGenerateInitialTitle { conversation.title = String(turn.user.text.prefix(20)) }
        await runMediaTurn(turn.assistant, status: "正在检查创作配置…") { [self] in
            turn.assistant.text = await mediaAvailability().reply(for: kind)
        }
    }

    func completeImageSearchReply(_ turn: PersistedChatTurn, text: String) {
        if turn.shouldGenerateInitialTitle { conversation.title = String(turn.user.text.prefix(20)) }
        generativeReplyAssembler = nil
        liveGenerativeReply = nil
        turn.assistant.generativeReply = nil
        turn.assistant.text = text
    }

    private func observe(_ handle: TurnHandle, for assistant: MessageEntity) {
        activeTurn = handle
        Task {
            do {
                try await handle.completion.value
                if assistant.status == .pending || assistant.status == .streaming {
                    assistant.status = handle.completion.isCancelled ? .cancelled : .completed
                }
            } catch {
                if assistant.status != .failed {
                    if error is CancellationError || handle.completion.isCancelled {
                        assistant.status = .cancelled
                    } else {
                        assistant.status = .failed
                        assistant.errorMessage = error.localizedDescription
                        presentedError = error.localizedDescription
                        liveResponseDetails?.failActiveCreation(error.localizedDescription)
                    }
                }
            }
            if assistant.status == .completed {
                commitGenerativeReply(to: assistant)
            } else {
                if let assembler = generativeReplyAssembler {
                    assistant.text = assembler.reply(messageID: assistant.id, final: true).textSnapshot
                }
                assistant.generativeReply = nil
            }
            saveResponseDetails(to: assistant)
            persistChanges()
            liveResponseDetails = nil
            liveGenerativeReply = nil
            generativeReplyAssembler = nil
            liveResponseMessageID = nil
            statusText = nil
            isSending = false
            activeTurn = nil
            releaseCharacterTurn()
        }
    }

    func stop() {
        activeTurn?.cancel()
    }

    func resumeVideo(_ assistant: MessageEntity) {
        guard !isSending, assistant.executionMode == .direct, let job = assistant.responseDetails?.videoTask else { return }
        guard assistant.status == .streaming || assistant.status == .interrupted else { return }
        guard reserveCharacterTurn() else { return }
        isSending = true
        let handle = DirectTurnExecutor.localTask { [self] in
            await runMediaTurn(assistant) { [self] in
                guard let video = try await mediaClient(for: .video) else {
                    throw MediaGenerationClient.Failure("请先在设置中配置视频模型，再查询结果。")
                }
                try await waitForVideo(job, client: video, assistant: assistant)
                assistant.text = AppLocalization.text("视频已生成。")
            }
        }
        observe(handle, for: assistant)
    }

    /// 扫描当前对话里所有未完成的视频任务，自动开始查询。
    /// App 进前台或对话打开时调用，不需要用户手动点击"查询视频结果"。
    func resumePendingVideoTasks(in messages: [MessageEntity]) {
        guard !isSending else { return }
        guard let pending = messages.first(where: {
            $0.role == .assistant &&
            ($0.status == .streaming || $0.status == .interrupted) &&
            $0.responseDetails?.videoTask != nil &&
            $0.executionMode == .direct
        }) else { return }
        resumeVideo(pending)
    }

    /// App 启动或对话打开时调用：把进程被杀时遗留的 .streaming 消息修正为正确状态。
    /// - `.finished` phase → 修正为 .completed（流程已完成但状态未写）
    /// - 其他 phase 或无 record → 修正为 .interrupted（让用户可以手动重试）
    func classifyInterruptedMessages(in messages: [MessageEntity]) {
        guard !isSending else { return }
        for message in messages where message.role == .assistant && message.status == .streaming {
            if let record = message.responseDetails?.executionRecord, record.phase == .finished {
                message.status = .completed
            } else {
                message.status = .interrupted
            }
        }
        persistChanges()
    }

    private func runMediaTurn(_ assistant: MessageEntity, status: String = "正在准备创作…",
                              run: @MainActor () async throws -> Void) async {
        isSending = true
        statusText = status
        assistant.status = .streaming
        assistant.errorMessage = nil
        liveResponseMessageID = assistant.id
        liveResponseDetails = assistant.responseDetails ?? ChatResponseDetails()
        beginBackgroundExecution(for: assistant)
        defer { endBackgroundExecution() }
        do {
            try Task.checkCancellation()
            try await run()
            try Task.checkCancellation()
            assistant.status = .completed
        } catch {
            if assistant.status != .failed {
                assistant.status = Task.isCancelled || error is CancellationError ? .cancelled : .failed
                if assistant.status == .failed {
                    assistant.errorMessage = error.localizedDescription
                    liveResponseDetails?.failActiveCreation(error.localizedDescription)
                    if assistant.text.isEmpty { assistant.text = "创作未完成。" }
                }
            }
        }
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

    func executeCreation(_ plan: ChatCreationPlan, messages: [MessageEntity], assistant: MessageEntity,
                                 preparedPrompt: String? = nil) async throws -> String {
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
        } else if let resolved = try await creationPrompt(plan, earlierMessages: messages.filter { $0.id != assistant.parentMessageID }) {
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
                if case let .input(input) = references { supplied = try imageInputs(input, messages: messages, allowsNetwork: ChatWebTurn.allowsNetwork(plan.request)) }
                else { supplied = [] }
                let storedKey = try? await container.credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID)
                let key = storedKey?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                let planner = ImageReferencePlanner(model: runCreativeAgent, search: { query in
                    try await ChatImageSearch.lookup(query: query, bochaAPIKey: key, session: self.container.toolSession)
                }, sample: { try await GalleryImageLoader.sample(for: $0, logReference: true, transport: self.container.toolSession) }, emit: { [self] activity in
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
                    try await saveCreatedResult(media, assistant: assistant)
                case .bytes(let bytes):
                    media = CreatedMedia(kind: .image, remoteURL: nil)
                    try await saveCreatedResult(media, bytes: bytes, assistant: assistant)
                }
                output = media
            case .textToVideo, .imageToVideo:
                if liveResponseDetails?.videoTask != nil {
                    return "已有视频任务待查询，请先查询原任务的结果。"
                }
                guard let video else { throw MediaGenerationClient.Failure("视频模型尚未配置。") }
                var references: [MediaGenerationClient.VideoReference] = []
                if case .imageToVideo(let input) = step {
                    let urls: [String]
                    if case .previousStep = input, let output {
                        guard let url = ImageAttachmentStore.availableMediaURL(output, conversationID: conversation.id, messageID: assistant.id) else {
                            throw MediaGenerationClient.Failure("无法读取上一步生成的参考图。")
                        }
                        if url.isFileURL {
                            urls = [try encodedImage(id: output.id, file: url)]
                        } else {
                            guard ChatWebTurn.allowsNetwork(plan.request) else { throw MediaGenerationClient.Failure("本轮已关闭联网，无法读取远程参考图。") }
                            urls = [url.absoluteString]
                        }
                    } else {
                        urls = try imageInputs(input, messages: messages, allowsNetwork: ChatWebTurn.allowsNetwork(plan.request))
                    }
                    references = urls.map(MediaGenerationClient.VideoReference.image)
                }
                for url in WebPageReader.links(in: plan.request, limit: 12) {
                    guard ChatWebTurn.allowsNetwork(plan.request), let safe = ChatWebImage.secureURL(url.absoluteString) else { continue }
                    switch safe.pathExtension.lowercased() {
                    case "mp4", "mov": references.append(.video(safe.absoluteString))
                    case "mp3", "wav", "m4a": references.append(.audio(safe.absoluteString))
                    default: break
                    }
                }
                statusText = "视频 Agent 正在准备镜头…"
                let job = try await VideoCreationAgent(model: runCreativeAgent)
                    .submit(request: plan.request, brief: prompt, references: references, client: video) {
                        statusText = "视频 Agent 正在提交任务…"
                        liveResponseDetails?.startCreation(.video, detail: "提交任务")
                    }
                liveResponseDetails?.videoTask = job
                assistant.responseDetails = liveResponseDetails
                try modelContext.save()
                try await waitForVideo(job, client: video, assistant: assistant)
            }
        }
        let completion = video == nil ? "图片已生成。" : image == nil ? "视频已生成。" : "图片和视频已生成。"
        return AppLocalization.text(completion)
    }

    private func creationPrompt(_ plan: ChatCreationPlan, earlierMessages: [MessageEntity]) async throws -> String? {
        let request = plan.request.replacingOccurrences(of: #"https?://[^\s，。；]+"#, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard plan.usesConversationContext else { return request }
        let earlier = earlierMessages.filter {
            $0.status == .completed && ($0.role == .assistant || $0.role == .user) && !$0.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }.suffix(8).map { "\(AppLocalization.text($0.role == .user ? "用户" : "助手")) \($0.text.prefix(1_200))" }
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

    private func waitForVideo(_ job: SubmittedVideoTask, client: MediaGenerationClient, assistant: MessageEntity) async throws {
        for attempt in 0..<120 {
            if attempt > 0 { try await Task.sleep(for: .seconds(4)) }
            try Task.checkCancellation()
            switch try await client.videoState(job) {
            case .queued:
                statusText = "视频正在排队…"
                liveResponseDetails?.recordCreation(.video, state: .running, detail: "排队中")
            case .running:
                statusText = "正在生成视频…"
                liveResponseDetails?.recordCreation(.video, state: .running, detail: "生成中")
            case .succeeded(let url):
                try await saveCreatedResult(CreatedMedia(kind: .video, remoteURL: url), assistant: assistant)
                return
            case .failed(let message):
                liveResponseDetails?.videoTask = nil
                liveResponseDetails?.recordCreation(.video, state: .failed, error: message)
                throw MediaGenerationClient.Failure(message)
            }
        }
        throw MediaGenerationClient.Failure("视频仍在服务端生成，可以稍后查询结果。")
    }

    private func saveCreatedResult(_ media: CreatedMedia, bytes: Data? = nil, assistant: MessageEntity) async throws {
        do {
            try await ImageAttachmentStore.saveCreatedMedia(media, bytes: bytes, conversationID: conversation.id, messageID: assistant.id)
        } catch {
            try Task.checkCancellation()
            if media.remoteURL == nil { throw error }
        }
        liveResponseDetails?.appendMedia(media)
        if media.kind == .video { liveResponseDetails?.videoTask = nil }
        liveResponseDetails?.recordCreation(media.kind, state: .completed)
        assistant.responseDetails = liveResponseDetails
        try modelContext.save()
    }

    func searchDisplayImages(_ lookup: ChatWebImage.Lookup, key: String?, history: [MessageEntity],
                             inspectionQuestion: String?) async throws -> ImageDisplaySearchResult {
        if lookup.refersToPreviousSearch,
           let message = history.last(where: { $0.role == .assistant && $0.status == .completed }),
           let candidates = message.responseDetails?.displayImages, !candidates.isEmpty {
            let images = try await GalleryImageLoader.displayable(displayedGalleryImages(markdown: message.text, images: candidates, allowsCardMarkup: allowsGenerativeUI),
                                                                   count: lookup.count, transport: container.toolSession)
            try Task.checkCancellation()
            if !images.isEmpty {
                liveResponseDetails?.setDisplayImages(images, comparison: message.responseDetails?.displayImagesSideBySide == true)
                return .init(images: images, handledVisualAnalysis: inspectionQuestion == nil)
            }
        }
        if let image = VerifiedPortraits.forImageQuery(lookup.query) {
            return try await loadVerifiedPortrait(image, query: lookup.query)
        }
        guard let key = key?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty else {
            return .init(notice: "图片搜索需要在设置中配置博查 Key。")
        }
        try Task.checkCancellation()
        let query: String?
        do {
            query = try await lookup.resolvedQuery(recentMessages: {
                history.reversed().lazy.filter { $0.status == .completed && !$0.text.isEmpty }
                    .prefix(6).reversed().map(\.text)
            }, selectSubject: { instructions, input in
                try await requestText(instructions: instructions, input: input, maximumOutputTokens: 512)
            })
        } catch ProviderError.emptyResponse {
            query = nil
        }
        guard let query else {
            return .init(notice: "你想看谁或哪个地方的图片？可以直接告诉我名称。")
        }
        return try await searchDisplayImages(query: query, key: key, count: lookup.count,
                                             inspectionQuestion: inspectionQuestion)
    }

    func searchDisplayImages(query: String, key: String, count: Int,
                             inspectionQuestion: String? = nil,
                             profile: ChatWidget.Profile? = nil) async throws -> ImageDisplaySearchResult {
        if let image = VerifiedPortraits.forImageQuery(query) {
            return try await loadVerifiedPortrait(image, query: query, profile: profile)
        }
        try Task.checkCancellation()
        statusText = "正在搜索图片…"
        let id = "image-search:\(UUID())"
        liveResponseDetails?.startImageSearch(query, id: id)
        do {
            let candidates = try await ChatImageSearch.lookup(query: query, bochaAPIKey: key, session: container.toolSession)
            let matched = profile.map { profile in candidates.filter(profile.identifiesPortrait) } ?? candidates
            statusText = "正在检查图片能否加载…"
            let usesSearchSelection = profile == nil && !query.isEmpty
            let images: [ChatWebImage]
            let didLoadImage: Bool
            if usesSearchSelection {
                (images, didLoadImage) = try await selectSearchImages(
                    matched, count: count, query: query, inspectionQuestion: inspectionQuestion
                )
            } else {
                images = try await checkedDisplayImages(matched, count: count, profile: profile)
                didLoadImage = !images.isEmpty
            }
            try Task.checkCancellation()
            let error: String?
            if !images.isEmpty { error = nil }
            else if candidates.isEmpty { error = "没有搜到图片候选。" }
            else if matched.isEmpty { error = "搜到了候选，但图片名称无法确认是这位人物。" }
            else if !didLoadImage { error = "相关候选图片暂时无法加载。" }
            else { error = "视觉校验未找到与搜索词相关的图片。" }
            liveResponseDetails?.finishImageSearch(images, error: error, id: id)
            return .init(images: images, query: query, candidateCount: candidates.count, notice: error,
                         handledVisualAnalysis: usesSearchSelection)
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
        if !explicit.isEmpty {
            liveResponseDetails?.setDisplayImages(explicit)
            return
        }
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
            if !images.isEmpty {
                liveResponseDetails?.setDisplayImages(images)
                return
            }
        }
        if let key, !key.isEmpty {
            let sources = try await findPortraitSourcePages(profile, key: key)
            let urls = Array(sources.compactMap { source -> URL? in
                guard seen.insert(source.url).inserted else { return nil }
                return source.url
            }.prefix(4))
            let reader = webPageReader
            let pages = try await withThrowingTaskGroup(of: (Int, WebPageFetchResult).self) { group in
                for (index, url) in urls.enumerated() {
                    group.addTask { (index, try await reader.fetch(url, sameHostRedirectsOnly: true)) }
                }
                var pages: [(Int, WebPageFetchResult)] = []
                for try await page in group { pages.append(page) }
                return pages.sorted { $0.0 < $1.0 }.map(\.1)
            }
            let portraits = try await checkedDisplayImages(pages.flatMap(profile.portraits(in:)), count: 2, profile: profile)
            if !portraits.isEmpty {
                liveResponseDetails?.setDisplayImages(portraits)
                return
            }
            let query = profile.portraitQuery ?? "\(profile.title) 人物图片"
            _ = try await searchDisplayImages(query: query, key: key, count: 2, profile: profile)
        }
    }

    private func findPortraitSourcePages(_ profile: ChatWidget.Profile, key: String) async throws -> [ChatWebSource] {
        statusText = "正在查找人物配图来源…"
        var activity = ChatActivity.search(id: "portrait-sources:\(UUID())", query: profile.portraitSourceQuery)
        liveResponseDetails?.recordResearchActivity(activity)
        do {
            let sources = try await ChatImageSearch.profileSources(profile, bochaAPIKey: key, session: container.toolSession)
            try Task.checkCancellation()
            activity.state = .completed
            activity.results = sources
            liveResponseDetails?.recordResearchActivity(activity)
            return sources
        } catch {
            try Task.checkCancellation()
            activity.state = .failed
            activity.errorCode = "未能查找人物配图来源。"
            liveResponseDetails?.recordResearchActivity(activity)
            return []
        }
    }

    private func checkedDisplayImages(_ images: [ChatWebImage], count: Int,
                                      profile: ChatWidget.Profile?) async throws -> [ChatWebImage] {
        var seen = Set<URL>()
        let unique = images.filter { seen.insert($0.url).inserted }
        let displayable = try await GalleryImageLoader.displayable(unique, count: count, transport: container.toolSession)
        try Task.checkCancellation()
        return displayable.map { image in
            var image = image
            image.portraitFor = profile?.title ?? image.portraitFor
            return image
        }
    }

    private func selectSearchImages(_ candidates: [ChatWebImage], count: Int, query: String,
                                    inspectionQuestion: String?) async throws -> ([ChatWebImage], Bool) {
        let activeModel = model
        let visionModel = configuredVisionModel(for: activeModel) ?? (activeModel.capabilities.contains(.vision) ? activeModel : nil)
        let visionProvider = visionModel.flatMap { visionModel in
            visionModel.id == activeModel.id ? provider : availableProviders.first { $0.id == visionModel.providerID }
        }
        let tool = ImageAnalysisTool(container: container)
        let prompt = ChatWebImage.searchVerificationPrompt(query: query, question: inspectionQuestion)
        let maximumOutputTokens = inspectionQuestion == nil ? 160 : 384
        var seen = Set<URL>()
        let unique = candidates.filter { seen.insert($0.url).inserted }
        var selected: [ChatWebImage] = []
        var unverified: [ChatWebImage] = []
        var didLoadImage = false
        for var image in unique.prefix(ChatWebImage.limit) {
            try Task.checkCancellation()
            guard let bytes = try await GalleryImageLoader.previewBytes(for: image, using: container.toolSession) else { continue }
            didLoadImage = true
            if let visionModel, visionModel.capabilities.contains(.vision), let visionProvider {
                statusText = "正在核对图片内容…"
                let attachment = ImageAttachment(mimeType: "image/jpeg", fileURL: image.url, data: bytes)
                do {
                    let analysis = try await tool.analyze(
                        attachment: attachment, prompt: prompt, model: visionModel, provider: visionProvider,
                        maximumOutputTokens: maximumOutputTokens, systemInstruction: ImageAnalysisTool.searchVerificationSystemInstruction,
                        requiresStructuredResponse: true, disableThinking: true
                    )
                    try Task.checkCancellation()
                    if analysis.relevant == false { continue }
                    if analysis.relevant == nil {
                        unverified.append(image)
                        continue
                    }
                    let summary = analysis.summary.split(whereSeparator: \.isWhitespace).joined(separator: " ")
                    if !summary.isEmpty { image.observation = String(summary.prefix(140)) }
                } catch {
                    try Task.checkCancellation()
                    if error is CancellationError { throw error }
                    unverified.append(image)
                    continue
                }
            }
            selected.append(image)
            if selected.count == count { break }
        }
        return (selected + unverified.prefix(count - selected.count), didLoadImage)
    }

    private func runCreativeAgent(instructions: String, input: String) async throws -> String {
        try await requestText(instructions: instructions, input: input, maximumOutputTokens: 2_048)
    }

    private func requestText(instructions: String, input: String, maximumOutputTokens: Int) async throws -> String {
        let provider = try await container.makeProvider(configuration: provider.domainConfiguration())
        var configuration = model.domainConfiguration()
        configuration.defaultParameters.maximumOutputTokens = maximumOutputTokens
        let request = ChatRequest(model: configuration, messages: [
            ChatMessage(role: .system, content: [.text(instructions)]),
            ChatMessage(role: .user, content: [.text(input)])
        ])
        var output = ""
        for try await event in provider.stream(request: request) {
            try Task.checkCancellation()
            if case let .textDelta(delta) = event { output += delta }
            if output.utf8.count > 12_000 { throw MediaGenerationClient.Failure("模型的响应超出长度限制。") }
        }
        return output
    }

    private func imageInputs(_ input: ChatCreationPlan.ImageInput, messages: [MessageEntity], allowsNetwork: Bool) throws -> [String] {
        guard case .assets(let references) = input else { throw MediaGenerationClient.Failure("缺少可用的参考图。") }
        guard references.count <= 4 else { throw MediaGenerationClient.Failure("最多支持 4 张参考图，请指定需要使用的图片序号。") }
        return try references.map { reference in
            switch reference {
            case .web(let url):
                guard allowsNetwork else { throw MediaGenerationClient.Failure("本轮已关闭联网，请上传参考图后重试。") }
                return url.absoluteString
            case .attachment(let id):
                for message in messages.reversed() {
                    if let attached = message.imageAttachments.first(where: { $0.id == id }) {
                        return try encodedImage(id: id, file: attached.resolvedFileURL)
                    }
                    if let media = message.responseDetails?.media.first(where: { $0.id == id && $0.kind == .image }),
                       let url = ImageAttachmentStore.availableMediaURL(media, conversationID: conversation.id, messageID: message.id) {
                        if url.isFileURL { return try encodedImage(id: id, file: url) }
                        guard allowsNetwork else { throw MediaGenerationClient.Failure("本轮已关闭联网，无法读取远程参考图。") }
                        return url.absoluteString
                    }
                }
                throw MediaGenerationClient.Failure("找不到参考图，请重新上传或贴上图片链接。")
            }
        }
    }

    private func encodedImage(id: UUID, file: URL) throws -> String {
        let input = ImageAttachment(id: id, mimeType: "image/jpeg", fileURL: file)
        let transport = try ImageAttachmentStore.transportAttachment(for: input, preparedData: nil)
        guard let data = transport.data else { throw MediaGenerationClient.Failure("无法读取参考图。") }
        return "data:image/jpeg;base64,\(data.base64EncodedString())"
    }

    func latestImageReferences(in history: [MessageEntity]) -> [ChatImageReference] {
        for message in history.reversed() {
            let details = message.responseDetails
            let created = (details?.media ?? []).filter { $0.kind == .image }.map { ChatImageReference.attachment($0.id) }
            guard message.status == .completed else {
                if !created.isEmpty { return created }
                continue
            }
            let attachments = message.imageAttachments.map { ChatImageReference.attachment($0.id) }
            let local = attachments + created
            let candidates = details?.displayImages ?? []
            if let manifest = details?.galleryManifest,
               let restored = manifest.resolve(messageId: message.id.uuidString.lowercased(),
                                               available: local + webReferences(candidates)) {
                return restored
            }
            // Legacy replies carry the images and final Markdown, but no frozen gallery.
            let rendered = displayedGalleryImages(markdown: message.text, images: candidates, allowsCardMarkup: allowsGenerativeUI)
            let references = local + webReferences(rendered)
            if !references.isEmpty { return references }
        }
        return []
    }

    private func webReferences(_ images: [ChatWebImage]) -> [ChatImageReference] {
        images.compactMap { ChatWebImage.secureURL($0.url.absoluteString).map(ChatImageReference.web) }
    }

    func beginBackgroundExecution(for assistantMessage: MessageEntity) {
        generationBackgroundTaskID = UIApplication.shared.beginBackgroundTask(withName: "Finish chat reply") { [weak self] in
            guard let self else { return }
            defer { self.endBackgroundExecution() }
            guard self.liveResponseMessageID == assistantMessage.id,
                  assistantMessage.status == .pending || assistantMessage.status == .streaming,
                  UIApplication.shared.applicationState != .active else {
                return
            }

            assistantMessage.status = .failed
            if self.liveResponseDetails?.videoTask != nil {
                assistantMessage.errorMessage = "iOS 后台等待已暂停，可以回到对话查询视频结果。"
            } else {
                assistantMessage.errorMessage = assistantMessage.text.isEmpty
                    ? "iOS 后台执行时间已用完，本轮回复中断。"
                    : "iOS 后台执行时间已用完，已保留部分回复。"
            }
            self.statusText = nil
            self.saveResponseDetails(to: assistantMessage)
            self.persistChanges()
            self.activeTurn?.cancel()
        }
    }

    func endBackgroundExecution() {
        let id = generationBackgroundTaskID
        guard id != .invalid else { return }
        generationBackgroundTaskID = .invalid
        UIApplication.shared.endBackgroundTask(id)
    }

    private func saveResponseDetails(to assistantMessage: MessageEntity) {
        let outcome: ChatActivity.State
        switch assistantMessage.status {
        case .cancelled: outcome = .stopped
        case .failed: outcome = .failed
        default: outcome = .completed
        }
        liveResponseDetails?.finishActivities(as: outcome)
        if var details = liveResponseDetails, details.hasSavedDetails {
            if assistantMessage.status == .completed {
                let attachments = assistantMessage.imageAttachments.map { ChatImageReference.attachment($0.id) }
                let created = details.media.filter { $0.kind == .image }.map { ChatImageReference.attachment($0.id) }
                let images = displayedGalleryImages(markdown: assistantMessage.text, images: details.displayImages, allowsCardMarkup: allowsGenerativeUI)
                details.galleryManifest = GalleryManifest.capture(
                    messageId: assistantMessage.id.uuidString.lowercased(),
                    displayed: attachments + created + webReferences(images), previous: details.galleryManifest
                )
                liveResponseDetails = details
            }
            assistantMessage.responseDetails = details
        }
    }

    func appendImageAttachment(_ attachment: DraftImageAttachment) {
        imageAttachments.append(attachment)
    }

    func removeImageAttachment(id: UUID) {
        imageAttachments.removeAll { $0.id == id }
    }

    func selectModel(_ model: ModelProfileEntity, provider: ProviderProfileEntity) {
        guard !isSending else {
            presentedError = "正在生成中，无法切换模型。"
            return
        }

        useSavedModel(model, provider: provider)
        conversation.modelProfileID = model.id
        conversation.updatedAt = Date()
        persistChanges()
    }

    func useSavedModel(_ model: ModelProfileEntity, provider: ProviderProfileEntity) {
        self.model = model
        self.provider = provider
    }

    func selectVisionModel(_ model: ModelProfileEntity?) {
        guard !isSending else {
            presentedError = "正在生成中，无法切换视觉辅助模型。"
            return
        }

        conversation.visionModelProfileID = model?.id
        conversation.updatedAt = Date()
        persistChanges()
    }

    func rewind(to targetMessage: MessageEntity, in messages: [MessageEntity]) {
        guard !isSending else {
            presentedError = "正在生成中，请先停止再回溯。"
            return
        }

        guard let targetIndex = messages.firstIndex(where: { $0.id == targetMessage.id }) else {
            presentedError = "找不到要回溯的消息。"
            return
        }

        let rewindPlan = makeRewindPlan(
            targetMessage: targetMessage,
            targetIndex: targetIndex,
            messages: messages
        )
        guard let deleteStartIndex = rewindPlan.deleteStartIndex else {
            presentedError = "已经在这条消息的位置，无需回溯。"
            return
        }

        if let messageToRestore = rewindPlan.messageToRestore {
            draft = messageToRestore.text
            imageAttachments = makeDraftAttachments(from: messageToRestore)
        }

        let messagesToDelete = Array(messages[deleteStartIndex...])
        messagesToDelete.forEach { message in
            deleteImageFiles(for: message)
            modelContext.delete(message)
        }

        conversation.updatedAt = Date()
        statusText = nil
        presentedError = nil

        do {
            try modelContext.save()
        } catch {
            presentedError = "回溯失败：\(error.localizedDescription)"
        }
    }

    func rewriteCharacterReply(_ message: MessageEntity, text: String) throws {
        guard let characterID = conversation.characterID, message.conversationID == conversation.id,
              !isSending, !container.activeCharacterTurns.contains(characterID), !message.isDeleted,
              message.canRewriteCharacterReply, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            throw CocoaError(.fileWriteUnknown, userInfo: [NSLocalizedDescriptionKey: "这条回复当前无法改写。"])
        }

        message.text = text
        conversation.updatedAt = Date()
        do {
            try modelContext.save()
        } catch {
            modelContext.rollback()
            throw error
        }
    }

    private func makeRewindPlan(
        targetMessage: MessageEntity,
        targetIndex: Int,
        messages: [MessageEntity]
    ) -> RewindPlan {
        if targetMessage.role == .user {
            return RewindPlan(
                deleteStartIndex: targetIndex,
                messageToRestore: targetMessage
            )
        }

        if targetMessage.role == .assistant,
           [.failed, .cancelled, .pending].contains(targetMessage.status) {
            return RewindPlan(deleteStartIndex: targetIndex, messageToRestore: nil)
        }

        let nextIndex = messages.index(after: targetIndex)
        guard nextIndex < messages.endIndex else {
            return RewindPlan(deleteStartIndex: nil, messageToRestore: nil)
        }

        let nextMessage = messages[nextIndex]
        if nextMessage.role == .user {
            return RewindPlan(
                deleteStartIndex: nextIndex,
                messageToRestore: nextMessage
            )
        }

        return RewindPlan(deleteStartIndex: nextIndex, messageToRestore: nil)
    }

    private func makeDraftAttachments(
        from message: MessageEntity
    ) -> [DraftImageAttachment] {
        message.imageAttachments.compactMap { attachment in
            let fileURL = attachment.resolvedFileURL
            guard let data = try? Data(contentsOf: fileURL),
                  let image = UIImage(data: data) else {
                return nil
            }

            return DraftImageAttachment(
                id: attachment.id,
                image: image,
                mimeType: attachment.mimeType,
                data: data
            )
        }
    }

    func handle(
        event: ChatStreamEvent,
        assistantMessage: MessageEntity
    ) {
        switch event {
        case let .status(status):
            statusText = status
            return
        case let .contextTrimmed(omittedMessages):
            liveResponseDetails?.recordContextTrim(omittedMessages: omittedMessages)
            return
        case .toolLoopStopped:
            return
        case .reasoningDelta:
            if statusText != "正在思考…", liveResponseDetails?.runningWebActivity == nil {
                statusText = "正在思考…"
            }
            return
        case .reasoningStepCompleted:
            return
        case let .researchActivity(activity):
            liveResponseDetails?.recordResearchActivity(activity)
            statusText = activity.state == .running ? "正在\(activity.title)…" : "正在整理资料…"
            return
        case .discardDraft:
            newCardIDs.removeAll()
            generativeReplyAssembler?.discardDraft()
            liveGenerativeReply = nil
            assistantMessage.text = ""
            assistantMessage.status = .pending
            statusText = "正在查证…"
        case let .webSearch(update):
            liveResponseDetails?.record(update, includeReasoning: false)
            if update.phase != .summary {
                if let activity = liveResponseDetails?.runningWebActivity {
                    statusText = "正在\(activity.title)…"
                } else {
                    statusText = "正在整理资料…"
                }
            }
            return
        case let .textDelta(delta):
            statusText = "正在回答…"
            assistantMessage.status = .streaming
            if let assembler = generativeReplyAssembler {
                assembler.append(delta)
                let reply = assembler.reply(messageID: assistantMessage.id, final: false)
                recordNewCards(in: reply)
                liveGenerativeReply = reply.blocks.contains { $0.kind != "markdown" } ? reply : nil
                assistantMessage.text = reply.textSnapshot
            } else {
                assistantMessage.text += delta
            }
        case let .completed(_, stoppedNormally):
            commitGenerativeReply(to: assistantMessage, recoverFence: stoppedNormally)
            assistantMessage.status = .completed
            statusText = nil
            saveResponseDetails(to: assistantMessage)
        case let .progressReport(text):
            // 模型调用 report_progress 工具——写入独立的进度消息，不打断当前 turn
            let report = MessageEntity(
                conversationID: conversation.id,
                role: .assistant,
                text: text,
                status: .completed,
                executionMode: .progressReport
            )
            modelContext.insert(report)
            persistChanges()
            return
        }

        persistChanges()
    }

    func cardInstructionsForReply(
        questions: [String] = [], network: Bool = true, searchImages: Bool = true
    ) -> String? {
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
        try await generativeReplyAssembler.repair(using: provider, model: model, prompt: prompt)
    }

    private func commitGenerativeReply(to message: MessageEntity, recoverFence: Bool = false) {
        guard let assembler = generativeReplyAssembler else { return }
        let reply = assembler.reply(messageID: message.id, final: true, recoverFence: recoverFence)
        recordNewCards(in: reply)
        message.text = reply.textSnapshot
        message.generativeReply = reply.blocks.contains { $0.kind != "markdown" } ? reply : nil
        liveGenerativeReply = nil
        generativeReplyAssembler = nil
    }

    private func conversationPrompt() -> String? {
        let stored = conversation.systemPrompt
        guard AppLocalization.language == .english, let id = conversation.characterID,
              let profile = try? modelContext.fetch(FetchDescriptor<CharacterProfileEntity>(
                  predicate: #Predicate { $0.id == id }
              )).first,
              profile.systemPrompt == stored else { return stored }
        return profile.systemPrompt(language: .english)
    }

    func makeRequestMessages(
        history: [MessageEntity],
        currentUserMessage: MessageEntity
    ) -> [ChatMessage] {
        var requestMessages: [ChatMessage] = []
        // The saved greeting predates the first user message. Carry it as context for providers that require user-first history.
        let opening = history.first.flatMap { message -> MessageEntity? in
            guard conversation.characterID != nil, message.role == .assistant,
                  message.status == .completed, message.clientRequestID == nil else { return nil }
            return message
        }
        let setting = conversationPrompt()
        let roleVoice = conversation.characterID == nil ? nil :
            AppLocalization.prompt("character.voice", chinese: "你就是你扮演的角色。括号内的动作、神态和心理描写使用第一人称或省略主语，避免第三人称指代，例如用「他」「她」或角色名指代自己。")
        let systemPrompt = [setting, roleVoice, opening.map {
            AppLocalization.text("【角色已经说过的开场白】\n", "[Opening line already spoken by the character]\n") + $0.text
        }]
            .compactMap { $0 }
            .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            .joined(separator: "\n\n")

        if !systemPrompt.isEmpty {
            requestMessages.append(
                ChatMessage(role: .system, content: [.text(systemPrompt)])
            )
        }

        requestMessages.append(
            contentsOf: history
                .filter { $0.id != opening?.id && $0.status != .failed && $0.status != .cancelled
                          && $0.executionMode != .progressReport }  // 进度消息不加入模型上下文
                .compactMap { message in
                    let content = makeMessageContent(for: message)
                    guard !content.isEmpty else {
                        return nil
                    }
                    return ChatMessage(
                        id: message.id,
                        role: message.role,
                        content: content,
                        createdAt: message.createdAt
                    )
                }
        )
        requestMessages.append(
            ChatMessage(
                id: currentUserMessage.id,
                role: .user,
                content: makeMessageContent(for: currentUserMessage),
                createdAt: currentUserMessage.createdAt
            )
        )

        return requestMessages
    }

    private func makeMessageContent(
        for message: MessageEntity
    ) -> [MessageContent] {
        var content: [MessageContent] = []
        let snapshot: String
        if conversation.allowsGenerativeUI, message.role == .assistant {
            snapshot = ChatWidget.replacingFences(
                in: message.generativeReply?.textSnapshot ?? message.text, openUISummary: GenerativeUICatalog.readableSummary
            )
        } else {
            snapshot = message.text
        }
        let text = snapshot.trimmingCharacters(in: .whitespacesAndNewlines)

        if !text.isEmpty {
            content.append(.text(text))
        }

        let persistedImageContent = message.imageAttachments.map { attachment -> MessageContent in
            .image(
                ImageAttachment(
                    id: attachment.id,
                    mimeType: attachment.mimeType,
                    fileURL: attachment.resolvedFileURL
                )
            )
        }

        content.append(contentsOf: persistedImageContent)

        return content
    }

    /// Enrich this request only. A visual follow-up must not replace the original numbered gallery.
    func referencedImageEvidence(_ references: [ChatImageReference], positions: [Int], history: [MessageEntity], question: String,
                                         model: ModelProfileEntity?, provider: ProviderProfileEntity?,
                                         allowsNetwork: Bool) async throws -> String? {
        guard !references.isEmpty else { return "【会话图片】无法确定所指图片，请用户确认图片序号。不要猜测其内容。" }
        var evidence: [[String: String]] = []
        let group = latestImageReferences(in: history)
        for (offset, reference) in references.enumerated() {
            var file: URL?
            var image: ChatWebImage?
            var entry: [String: String] = [:]
            switch reference {
            case .web(let url):
                image = history.reversed().lazy.compactMap {
                    $0.responseDetails?.displayImages.first { $0.url == url }
                }.first
                guard let image else { continue } // Direct links use this turn's image evidence.
                entry["source"] = (image.sourceURL ?? url).absoluteString
                entry["title"] = image.title
                entry["observation"] = image.caption
            case .attachment(let id):
                guard let message = history.last(where: { $0.responseDetails?.media.contains { $0.id == id && $0.kind == .image } == true }),
                      let media = message.responseDetails?.media.first(where: { $0.id == id }) else { continue } // Uploads use ImageUnderstandingPipeline.
                entry["origin"] = "generated_image"
                if let url = ImageAttachmentStore.availableMediaURL(media, conversationID: conversation.id, messageID: message.id) {
                    if url.isFileURL { file = url } else { image = ChatWebImage(url: url.absoluteString) }
                }
            }
            let position = positions.indices.contains(offset) ? positions[offset] : group.firstIndex(of: reference).map { $0 + 1 }
            if let position { entry["displayPosition"] = String(position) }
            if let model, let provider, model.capabilities.contains(.vision) {
                do {
                    let attachment: ImageAttachment?
                    if let file {
                        attachment = try ImageAttachmentStore.transportAttachment(for: ImageAttachment(mimeType: "image/png", fileURL: file), preparedData: nil)
                    } else if allowsNetwork, let image, let bytes = try await GalleryImageLoader.sample(for: image) {
                        attachment = ImageAttachment(mimeType: "image/jpeg", fileURL: image.url, data: bytes)
                    } else { attachment = nil }
                    if let attachment {
                        statusText = "正在查看你指定的图片…"
                        let prompt = ChatWebImage.observationPrompt(for: (position ?? 1) - 1, question: question)
                        let analysis = try await ImageAnalysisTool(container: container).analyze(attachment: attachment,
                            prompt: prompt, model: model, provider: provider, maximumOutputTokens: 384)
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

    func describeWebImages(_ images: [ChatWebImage], question: String,
                                   model: ModelProfileEntity, provider: ProviderProfileEntity, limit: Int = ChatWebImage.limit) async throws -> [ChatWebImage] {
        let tool = ImageAnalysisTool(container: container)
        var result = images
        let count = min(limit, images.count)
        let status = "正在生成图片说明…"
        statusText = status
        liveResponseDetails?.startImageActivity(status)
        for index in 0..<count {
            do {
                guard let bytes = try await GalleryImageLoader.sample(for: images[index]) else { continue }
                let attachment = ImageAttachment(mimeType: "image/jpeg", fileURL: images[index].url, data: bytes)
                let prompt = ChatWebImage.observationPrompt(for: index, question: question)
                let analysis = try await tool.analyze(attachment: attachment, prompt: prompt, model: model,
                                                      provider: provider, maximumOutputTokens: 384,
                                                      requiresStructuredResponse: true)
                let caption = analysis.summary.split(whereSeparator: \.isWhitespace).joined(separator: " ")
                if !caption.isEmpty, !caption.hasPrefix("视觉模型未返回可用描述") {
                    result[index].observation = String(caption.prefix(140))
                }
            } catch {
                try Task.checkCancellation()
            }
        }
        liveResponseDetails?.completeImageActivity(errorMessage: result.contains(where: { $0.observation != nil })
                                                   ? nil : "未获得可用的图片说明。")
        return result
    }

    func configuredVisionModel(
        for selectedModel: ModelProfileEntity
    ) -> ModelProfileEntity? {
        guard !selectedModel.capabilities.contains(.vision) else {
            return nil
        }

        if let configuredID = conversation.visionModelProfileID {
            return availableModels.first { $0.id == configuredID }
        }

        return availableModels.first { $0.capabilities.contains(.vision) }
    }

    func generateInitialTitle(
        from firstQuestion: String,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity
    ) async {
        guard conversation.title == "新对话" else {
            return
        }

        do {
            let llmProvider = try await container.makeProvider(
                configuration: provider.domainConfiguration()
            )
            let request = ChatRequest(
                model: model.domainConfiguration(),
                messages: [
                    ChatMessage(
                        role: .system,
                        content: [.text(TitleTextNormalizer.systemInstruction)]
                    ),
                    ChatMessage(role: .user, content: [.text(firstQuestion)])
                ]
            )

            var generatedTitle = ""
            for try await event in llmProvider.stream(request: request) {
                if case let .textDelta(delta) = event {
                    generatedTitle += delta
                }
            }

            let title = normalizedGeneratedTitle(generatedTitle)
            guard conversation.title == "新对话" else {
                return
            }
            // 模型输出不可用（如整段能力声明）时，回退到首问前缀，与其他直接处理路径一致。
            let resolvedTitle = title.isEmpty
                ? String(firstQuestion.prefix(20))
                : title
            if resolvedTitle.isEmpty { return }

            conversation.title = resolvedTitle
            conversation.updatedAt = Date()
            persistChanges()
        } catch {
            return
        }
    }

    private func normalizedGeneratedTitle(_ value: String) -> String {
        TitleTextNormalizer.normalize(value)
    }

    private func failBeforeStarting(error: Error) {
        releaseCharacterTurn()
        isSending = false
        statusText = nil
        presentedError = error.localizedDescription
    }

    private func reserveCharacterTurn() -> Bool {
        guard let characterID = conversation.characterID else { return true }
        guard container.activeCharacterTurns.insert(characterID).inserted else {
            presentedError = "这个角色正在生成回复，请稍后再试。"
            return false
        }
        return true
    }

    private func releaseCharacterTurn() {
        if let characterID = conversation.characterID {
            container.activeCharacterTurns.remove(characterID)
        }
    }

    func persistChanges() {
        guard conversation.modelContext != nil else { return }
        do {
            try modelContext.save()
        } catch {
            presentedError = "保存对话失败：\(error.localizedDescription)"
        }
    }

    private func deleteImageFiles(for message: MessageEntity) {
        message.imageAttachments.forEach { attachment in
            try? FileManager.default.removeItem(at: attachment.resolvedFileURL)
        }
        for result in message.responseDetails?.media ?? [] {
            if let file = ImageAttachmentStore.createdFile(result, conversationID: conversation.id, messageID: message.id) {
                try? FileManager.default.removeItem(at: file)
            }
        }
    }
}

private struct RewindPlan {
    var deleteStartIndex: Int?
    var messageToRestore: MessageEntity?
}
