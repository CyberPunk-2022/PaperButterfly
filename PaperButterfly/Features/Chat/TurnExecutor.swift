import Foundation
import PaperButterflyCore

@MainActor
struct PersistedChatTurn {
    let user: MessageEntity
    let assistant: MessageEntity
    let history: [MessageEntity]
    let model: ModelProfileEntity
    let provider: ProviderProfileEntity
    let shouldGenerateInitialTitle: Bool
    let draftTransportData: [UUID: Data]
}

@MainActor
struct TurnHandle {
    let completion: Task<Void, Error>
    let cancel: () -> Void
}

@MainActor
protocol TurnExecutor {
    var mode: TurnExecutionMode { get }
    func start(_ turn: PersistedChatTurn, in session: ChatSessionController) -> TurnHandle
}

@MainActor
struct DirectTurnExecutor: TurnExecutor {
    let mode = TurnExecutionMode.direct

    func start(_ turn: PersistedChatTurn, in session: ChatSessionController) -> TurnHandle {
        Self.localTask {
            let question = turn.user.text
            let route = ChatTurnPlanner.plan(question, attachments: turn.user.imageAttachments.map(\.id)) {
                session.latestImageReferences(in: turn.history)
            }
            let preparation: ChatTurnPlanner.Reply?
            let fallbackCreation: ChatCreationPlan?
            switch route {
            case .mediaAvailability(let kind):
                await session.runCapabilityReply(kind, turn: turn)
                return
            case .reply(let reply):
                preparation = reply
                fallbackCreation = nil
            case .creation(let plan):
                preparation = nil
                fallbackCreation = plan
            }

            let webTurn = ChatWebTurn(question: question) {
                turn.history.reversed().lazy.filter { $0.role == .assistant && $0.status == .completed }
                    .compactMap(\.responseDetails).first { !$0.referenceSources.isEmpty }
            }
            let links = webTurn.pageLinks(explicit: preparation?.pageLinks ?? [])
            try await runChatReply(turn, in: session, preparation: preparation, fallbackCreation: fallbackCreation,
                                   webTurn: webTurn, links: links)
        }
    }

    private func runChatReply(
        _ turn: PersistedChatTurn,
        in session: ChatSessionController,
        preparation: ChatTurnPlanner.Reply?,
        fallbackCreation: ChatCreationPlan?,
        webTurn: ChatWebTurn,
        links: [URL]
    ) async throws {
        let normalizedDraft = turn.user.text
        let history = turn.history
        let userMessage = turn.user
        let assistantMessage = turn.assistant
        let selectedModel = turn.model
        let selectedProvider = turn.provider
        session.beginBackgroundExecution(for: assistantMessage)
        defer { session.endBackgroundExecution() }

        // 初始化执行记录，写入 liveResponseDetails，phase = .contextAssembly
        session.liveResponseDetails?.executionRecord = TurnExecutionRecord(phase: .contextAssembly)

        let requestMessages = session.makeRequestMessages(
            history: history,
            currentUserMessage: userMessage
        )
        let sourceMessages = history + [userMessage]
        let visionModel = session.configuredVisionModel(for: selectedModel)
        let visionProvider = visionModel.flatMap { model in
            session.availableProviders.first { $0.id == model.providerID }
        }
        let key = webTurn.allowsSearch ? try? await session.container.credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID) : nil
        let imageLookup = webTurn.allowsSearch ? preparation?.imageLookup : nil
        let inspectionQuestion = preparation?.inspectImages == true ? normalizedDraft : nil
        let mayLoadPortrait = preparation != nil && session.allowsGenerativeUI
            && UserDefaults.standard.bool(forKey: GenerativeUIPreferences.enabled)
            && webTurn.allowsNetwork && preparation?.imageLookup == nil && preparation?.referencedImages == nil
            && preparation?.displayImages.isEmpty == true && userMessage.imageAttachments.isEmpty
            && ChatWebImage.allowsAutomaticPortrait(in: normalizedDraft)
        var imageSearch: ImageDisplaySearchResult?
        if let imageLookup, imageLookup.imagesOnly, links.isEmpty {
            let initial = try await session.searchDisplayImages(imageLookup, key: key, history: history,
                                                               inspectionQuestion: inspectionQuestion)
            if !initial.images.isEmpty {
                if !initial.handledVisualAnalysis, initial.images.contains(where: { $0.caption == nil }),
                   let imageModel = selectedModel.capabilities.contains(.vision) ? selectedModel : visionModel,
                   imageModel.capabilities.contains(.vision),
                   let imageProvider = imageModel.id == selectedModel.id ? selectedProvider : visionProvider {
                    let described = try await session.describeWebImages(
                        initial.images, question: normalizedDraft, model: imageModel, provider: imageProvider, limit: 2)
                    let comparison = session.liveResponseDetails?.displayImagesSideBySide == true
                    session.liveResponseDetails?.setDisplayImages(described, comparison: comparison)
                }
                session.completeImageSearchReply(turn, text: imageLookup.reply(images: initial.images, notice: nil))
                return
            }
            if VerifiedPortraits.forImageQuery(imageLookup.query) != nil, let notice = initial.notice {
                session.completeImageSearchReply(turn, text: notice)
                return
            }
            imageSearch = initial
        }

        try Task.checkCancellation()
        let imagePipeline = ImageUnderstandingPipeline(container: session.container)
        let prepared = try await imagePipeline.prepareMessages(
            requestMessages,
            sourceMessages: sourceMessages,
            draftTransportData: turn.draftTransportData,
            mainModel: selectedModel,
            mainProvider: selectedProvider,
            visionModel: visionModel,
            visionProvider: visionProvider,
            userQuestion: normalizedDraft,
            selectedAttachmentIDs: fallbackCreation != nil ? [] : preparation?.referencedImages.map {
                Set($0.compactMap { if case .attachment(let id) = $0 { id } else { nil } })
            },
            onStatus: { [weak session] status in
                guard !Task.isCancelled else { return }
                session?.statusText = status
                session?.liveResponseDetails?.startImageActivity(status)
            }
        )
        try Task.checkCancellation()
        session.liveResponseDetails?.completeImageActivity()
        var fetchedPages: [WebPageFetchResult] = []
        var displayImages = webTurn.allowsNetwork ? preparation?.displayImages ?? [] : []
        session.liveResponseDetails?.setDisplayImages(displayImages)
        for url in links {
            session.statusText = "正在读取网页…"
            session.liveResponseDetails?.startPageFetch(url)
            let result = try await session.webPageReader.fetch(
                url, question: normalizedDraft, pageCount: links.count,
                sameHostRedirectsOnly: webTurn.isHistorical(url)
            )
            try Task.checkCancellation()
            session.liveResponseDetails?.finishPageFetch(result)
            fetchedPages.append(result)
        }
        session.persistChanges()
        let requestingStatus = AppLocalization.text("正在请求 {model}…")
            .replacingOccurrences(of: "{model}", with: selectedModel.displayName)
        session.statusText = requestingStatus

        // 上下文组装完成，进入模型请求阶段，立即持久化供中断恢复使用
        session.liveResponseDetails?.executionRecord?.phase = .modelRequest
        session.persistChanges()

        let providerConfiguration = try selectedProvider.domainConfiguration()
        let llmProvider = try await session.container.makeProvider(
            configuration: providerConfiguration
        )
        try Task.checkCancellation()
        if let imageLookup {
            let initial: ImageDisplaySearchResult
            if let imageSearch { initial = imageSearch }
            else {
                initial = try await session.searchDisplayImages(imageLookup, key: key, history: history,
                                                                inspectionQuestion: inspectionQuestion)
            }
            imageSearch = initial
            displayImages = initial.images
        }
        if !displayImages.isEmpty, imageSearch?.handledVisualAnalysis != true, let inspectionQuestion,
           let imageModel = selectedModel.capabilities.contains(.vision) ? selectedModel : visionModel,
           imageModel.capabilities.contains(.vision),
           let imageProvider = selectedModel.capabilities.contains(.vision) ? selectedProvider : visionProvider {
            displayImages = try await session.describeWebImages(
                displayImages, question: inspectionQuestion, model: imageModel, provider: imageProvider
            )
        }
        session.liveResponseDetails?.setDisplayImages(displayImages, comparison: preparation?.compareImages == true)
        try Task.checkCancellation()
        session.statusText = requestingStatus
        let searchAgain: (@MainActor @Sendable (String) async throws -> ImageDisplaySearchResult)?
        if let imageLookup, let imageSearch, let initialQuery = imageSearch.query, imageSearch.images.isEmpty,
           let key = key?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty {
            var attempted = Set([Self.searchKey(initialQuery)])
            var found: ImageDisplaySearchResult?
            searchAgain = { query in
                if let found { return found }
                guard attempted.insert(Self.searchKey(query)).inserted else {
                    return .init(query: query, notice: "这个搜索词本轮已试过，请改用同一主体的其他名称或解释已有结果。")
                }
                let result = try await session.searchDisplayImages(query: query, key: key, count: imageLookup.count,
                                                                   inspectionQuestion: inspectionQuestion)
                if !result.images.isEmpty { found = result }
                return result
            }
        } else { searchAgain = nil }
        let research = WebResearchOptions.automatic(question: normalizedDraft, hasPages: !fetchedPages.isEmpty, bochaAPIKey: key,
                                                    searchFirst: webTurn.requestsWebSearch && links.isEmpty && imageLookup == nil,
                                                    searchImages: searchAgain)
        let usesWebSearch = webTurn.allowsSearch && DeepSeekWebSearch.isAvailable(baseURL: providerConfiguration.baseURL, model: selectedModel.modelIdentifier)
        let media = await session.mediaAvailability()
        try Task.checkCancellation()
        let previousReply = history.last(where: { $0.role == .assistant && $0.status == .completed })?.text
        var dispatched: Set<CreatedMedia.Kind> = []
        let creationTools = ChatCreationTools(imageConfigured: media.imageConfigured, videoConfigured: media.videoConfigured,
                                              allowExecution: fallbackCreation != nil || ChatTurnPlanner.allowsModelCreation(normalizedDraft, previousReply: previousReply)) { tool, prompt in
            let plan: ChatCreationPlan
            if let fallbackCreation {
                guard let step = fallbackCreation.steps.first(where: { $0.mediaKind == tool.kind }) else {
                    return .message("这项创作不在用户本轮要求中。")
                }
                let generatedImage = session.liveResponseDetails?.media.last(where: { $0.kind == .image })
                    .map { ChatImageReference.attachment($0.id) }
                let resolved = step.usingPreviousImage(generatedImage)
                guard resolved != .imageToVideo(input: .previousStep) else {
                    return .message("需要先完成用户要求的生图。")
                }
                plan = ChatCreationPlan(request: normalizedDraft, steps: [resolved])
            } else {
                plan = ChatTurnPlanner.planTool(tool, request: normalizedDraft, attachments: userMessage.imageAttachments.map(\.id)) {
                    session.latestImageReferences(in: history + [assistantMessage])
                }
            }
            dispatched.insert(tool.kind)
            let countBefore = session.liveResponseDetails?.media.count ?? 0
            do {
                let message = try await session.executeCreation(
                    plan, messages: sourceMessages + [assistantMessage], assistant: assistantMessage, preparedPrompt: prompt
                )
                return (session.liveResponseDetails?.media.count ?? 0) > countBefore ? .generated : .message(message)
            } catch {
                try Task.checkCancellation()
                if error is CancellationError { throw error }
                session.liveResponseDetails?.failActiveCreation(error.localizedDescription)
                return .message(error.localizedDescription)
            }
        }
        var messages = prepared.messages
        var cardPrompt: String?
        if fallbackCreation == nil,
           let prompt = session.cardInstructionsForReply(
               questions: [userMessage.text] + history.reversed().filter { $0.role == .user }.prefix(2).map(\.text),
               network: webTurn.allowsNetwork,
               searchImages: key?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
           ) {
            cardPrompt = prompt
            if messages.first?.role == .system {
                messages[0].content.append(.text(prompt))
            } else {
                messages.insert(ChatMessage(role: .system, content: [.text(prompt)]), at: 0)
            }
        }
        if let preparation, let references = preparation.referencedImages, preparation.referencesHistory || references.isEmpty,
           let index = messages.lastIndex(where: { $0.role == .user }),
           let evidence = try await session.referencedImageEvidence(references, positions: preparation.referencedPositions, history: history, question: normalizedDraft,
               model: selectedModel.capabilities.contains(.vision) ? selectedModel : visionModel,
               provider: selectedModel.capabilities.contains(.vision) ? selectedProvider : visionProvider,
               allowsNetwork: webTurn.allowsNetwork) {
            messages[index].content.append(.text(evidence))
        }
        let request = ChatRequest(
            model: selectedModel.domainConfiguration(),
            messages: messages,
            requiredMessageIDs: prepared.requiredMessageIDs,
            webSearchEnabled: usesWebSearch,
            turnContext: ChatTurnContext(fetchedPages: fetchedPages, displayImages: displayImages,
                                         imageOrigin: imageLookup != nil ? .webSearch : .userLink,
                                         imageSearchNotice: imageSearch?.notice == nil ? nil : imageSearch?.modelEvidence,
                                         mediaAvailability: media, sourceNotice: webTurn.sourceNotice),
            webResearch: research,
            creationTools: creationTools
        )

        let imagesOnly = imageLookup?.imagesOnly == true && links.isEmpty
        var toolLoopStopped = false
        do {
            for try await event in llmProvider.stream(request: request) {
                try Task.checkCancellation()
                if imagesOnly, session.liveResponseDetails?.displayImages.isEmpty == false { break }
                if event == .toolLoopStopped { toolLoopStopped = true }
                if case .completed(_, stoppedNormally: true) = event, let cardPrompt {
                    try await session.repairGenerativeReply(using: llmProvider, model: request.model, prompt: cardPrompt)
                }
                try Task.checkCancellation()
                session.handle(event: event, assistantMessage: assistantMessage)
            }
        } catch {
            try Task.checkCancellation()
            guard imagesOnly, session.liveResponseDetails?.displayImages.isEmpty == false else { throw error }
        }
        try Task.checkCancellation()
        if imagesOnly, let imageLookup, let images = session.liveResponseDetails?.displayImages, !images.isEmpty {
            session.completeImageSearchReply(turn, text: imageLookup.reply(images: images, notice: nil))
            return
        }

        if let fallbackCreation, !toolLoopStopped {
            let generatedImage = session.liveResponseDetails?.media.last(where: { $0.kind == .image })
                .map { ChatImageReference.attachment($0.id) }
            let remaining = fallbackCreation.steps.filter { !dispatched.contains($0.mediaKind) }
            if !remaining.isEmpty, dispatched.isEmpty || generatedImage != nil {
                // 进入创作兜底阶段，持久化供中断恢复使用
                session.liveResponseDetails?.executionRecord?.phase = .creation
                session.persistChanges()

                let pending = ChatCreationPlan(request: fallbackCreation.request,
                                               steps: remaining.map { $0.usingPreviousImage(generatedImage) },
                                               usesConversationContext: fallbackCreation.usesConversationContext)
                assistantMessage.text = try await session.executeCreation(
                    pending, messages: sourceMessages + [assistantMessage], assistant: assistantMessage
                )
            }
        }

        if assistantMessage.status != .failed {
            if mayLoadPortrait {
                let profile = GenerativeUICatalog.portraitSubject(assistantMessage.generativeReply ?? session.liveGenerativeReply)
                if let image = VerifiedPortraits.forIntroduction(normalizedDraft) {
                    let matchingProfile = profile.flatMap {
                        VerifiedPortraits.forImageQuery($0.title)?.url == image.url ? $0 : nil
                    }
                    _ = try await session.loadVerifiedPortrait(image, query: normalizedDraft, profile: matchingProfile)
                } else if let profile, normalizedDraft.localizedCaseInsensitiveContains(profile.title) {
                    try await session.loadProfilePortraits(profile, fetchedPages: fetchedPages, key: webTurn.allowsSearch ? key : nil)
                }
            }
            // 正常完成，标记 finished
            session.liveResponseDetails?.executionRecord?.phase = .finished
            assistantMessage.status = .completed
            session.statusText = nil
            session.persistChanges()

            if turn.shouldGenerateInitialTitle {
                Task { [weak session] in
                    await session?.generateInitialTitle(
                        from: normalizedDraft,
                        model: selectedModel,
                        provider: selectedProvider
                    )
                }
            }
        }
    }

    static func localTask(_ operation: @escaping @MainActor () async throws -> Void) -> TurnHandle {
        let language = AppLanguage.selected
        let task = Task { try await AppLocalization.$turnLanguage.withValue(language, operation: operation) }
        return TurnHandle(completion: task, cancel: { task.cancel() })
    }

    private static func searchKey(_ text: String) -> String {
        text.split(whereSeparator: \.isWhitespace).joined(separator: " ").lowercased()
    }
}
