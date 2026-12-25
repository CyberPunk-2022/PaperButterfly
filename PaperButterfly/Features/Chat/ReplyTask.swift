import Foundation
import PaperButterflyCore

/// 完整执行流水线：联网搜索、图片理解、模型请求（含工具调用）。
/// 意图判断（搜图、生图、视频）全部由模型通过工具调用决定，
/// 不再由 preparation/fallbackCreation 预判路径。
@MainActor
struct ReplyTask: TurnTask {
    let preparation: ChatTurnPlanner.Reply?
    // fallbackCreation 已废弃，仅保留以兼容 CreationTask 的调用路径（传 nil）
    let fallbackCreation: ChatCreationPlan? = nil

    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        guard case .userMessage(let userPayload) = turn.user.payload else { return }
        let normalizedDraft = userPayload.text
        let historyTurns = turn.history
        let agentEventRef = turn.agentEventRef
        let selectedModel = turn.model
        let selectedProvider = turn.provider

        session.beginBackgroundExecution(for: agentEventRef)
        defer { session.endBackgroundExecution() }

        // 角色对话走简单问答，不走 Agent 引擎（不搜索、不调工具、无上下文管线）
        if session.isCharacterConversation {
            return try await executeCharacterReply(turn, in: session)
        }

        let providerConfiguration = try selectedProvider.domainConfiguration()
        var checkpoint = try session.agentCheckpoint(for: agentEventRef, model: selectedModel.domainConfiguration(),
                                                     provider: providerConfiguration)
        let saved = checkpoint.restored
        if saved == nil {
            session.liveResponseDetails?.executionRecord = TurnExecutionRecord(phase: .contextAssembly)
        }

        let webTurn = ChatWebTurn(question: normalizedDraft) {
            historyTurns.reversed().lazy
                .compactMap { turnView -> ChatResponseDetails? in
                    guard let fa = turnView.finalAnswer,
                          case .agentMessage(let p) = fa.payload,
                          p.status == .completed else { return nil }
                    return ChatResponseDetails.rebuild(from: turnView.agentEvents)
                }
                .first { !$0.referenceSources.isEmpty }
        }
        let links = webTurn.pageLinks(explicit: preparation?.pageLinks ?? [])

        // 组装发给模型的历史消息
        let requestMessages = session.makeHistoryMessages(
            turns: historyTurns, currentUser: turn.user, currentAttachments: turn.attachments)
        let visionModel = session.configuredVisionModel(for: selectedModel)
        let visionProvider = visionModel.flatMap { m in
            session.availableProviders.first { $0.id == m.providerID }
        }

        let key = webTurn.allowsSearch
            ? try? await session.container.credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID)
            : nil
        let imageLookup = webTurn.allowsSearch ? preparation?.imageLookup : nil
        let inspectionQuestion = preparation?.inspectImages == true ? normalizedDraft : nil

        let mayLoadPortrait = session.allowsGenerativeUI
            && UserDefaults.standard.bool(forKey: GenerativeUIPreferences.enabled)
            && webTurn.allowsNetwork
            && preparation?.referencedImages == nil
            && preparation?.displayImages.isEmpty == true
            && turn.attachments.isEmpty
            && ChatWebImage.allowsAutomaticPortrait(in: normalizedDraft)

        var imageSearch = saved?.imageSearch

        // ── 阶段 2: 上下文组装（图片理解 + 网页抓取）────────────────────
        try Task.checkCancellation()
        let imagePipeline = ImageUnderstandingPipeline(container: session.container)
        let hasAttachments = !turn.attachments.isEmpty
        let hasWebImages = !(preparation?.referencedImages ?? []).isEmpty
        if hasAttachments || hasWebImages {
            session.liveResponseDetails?.executionRecord?.begin(.imageUnderstanding)
        }
        // 把历史 turns 中的附件传给图片理解管线
        let sourceTurns = historyTurns + [TurnView(userEvent: turn.user, attachments: turn.attachments)]
        let prepared = try await imagePipeline.prepareMessages(
            requestMessages,
            sourceTurns: sourceTurns,
            draftTransportData: turn.draftTransportData,
            mainModel: selectedModel,
            mainProvider: selectedProvider,
            visionModel: visionModel,
            visionProvider: visionProvider,
            userQuestion: normalizedDraft,
            selectedAttachmentIDs: preparation?.referencedImages.map {
                Set($0.compactMap { if case .attachment(let id) = $0 { id } else { nil } })
            },
            eventStore: session.eventStore,
            conversationID: session.conversationID,
            onStatus: { [weak session] status in
                guard !Task.isCancelled else { return }
                session?.statusText = status
                session?.liveResponseDetails?.startImageActivity(status)
            }
        )
        try Task.checkCancellation()
        session.liveResponseDetails?.completeImageActivity()
        if hasAttachments || hasWebImages {
            session.liveResponseDetails?.executionRecord?.finish(.imageUnderstanding)
        }

        var fetchedPages = saved?.pages ?? []
        var displayImages = saved?.foundImages?.images ?? saved?.images ?? (webTurn.allowsNetwork ? preparation?.displayImages ?? [] : [])
        session.liveResponseDetails?.setDisplayImages(displayImages)
        for url in links where saved == nil {
            session.statusText = AppLocalization.text("正在读取网页…")
            session.liveResponseDetails?.startPageFetch(url)
            session.liveResponseDetails?.executionRecord?.begin(.pageFetch, summary: url.host)
            let result = try await session.webPageReader.fetch(
                url, question: normalizedDraft, pageCount: links.count,
                sameHostRedirectsOnly: webTurn.isHistorical(url))
            try Task.checkCancellation()
            session.liveResponseDetails?.finishPageFetch(result)
            session.liveResponseDetails?.executionRecord?.finish(.pageFetch)
            fetchedPages.append(result)
        }
        session.persistChanges()

        // ── 阶段 3: 模型请求 ──────────────────────────────────────────────
        let requestingStatus = AppLocalization.text("正在请求 {model}…")
            .replacingOccurrences(of: "{model}", with: selectedModel.displayName)
        session.statusText = requestingStatus
        session.liveResponseDetails?.executionRecord?.phase = .modelRequest
        session.liveResponseDetails?.executionRecord?.begin(.modelRequest)
        session.persistChanges()

        let llmProvider = try await session.container.makeProvider(configuration: providerConfiguration)
        try Task.checkCancellation()

        if saved == nil, let imageLookup, !imageLookup.deferToAgent {
            let initial = try await session.searchDisplayImages(
                imageLookup, key: key, turns: historyTurns, inspectionQuestion: inspectionQuestion)
            imageSearch = initial
            displayImages = initial.images
        }
        if saved == nil, !displayImages.isEmpty,
           imageSearch?.handledVisualAnalysis != true,
           let inspectionQuestion,
           let imageModel = selectedModel.capabilities.contains(.vision) ? selectedModel : visionModel,
           imageModel.capabilities.contains(.vision),
           let imageProvider = selectedModel.capabilities.contains(.vision) ? selectedProvider : visionProvider {
            displayImages = try await session.describeWebImages(
                displayImages, question: inspectionQuestion, model: imageModel, provider: imageProvider)
        }
        session.liveResponseDetails?.setDisplayImages(displayImages, comparison: preparation?.compareImages == true)
        try Task.checkCancellation()
        session.statusText = requestingStatus

        let searchImages: (@MainActor @Sendable (String) async throws -> ImageDisplaySearchResult)?
        let canRetry = imageSearch?.query != nil && imageSearch?.images.isEmpty == true
        if let imageLookup, (imageLookup.deferToAgent && imageSearch == nil) || canRetry,
           let key = key?.trimmingCharacters(in: .whitespacesAndNewlines), !key.isEmpty {
            var attempted = Set((saved?.imageQueries ?? []).map { Self.searchKey($0) })
            if let initialQuery = imageSearch?.query { attempted.insert(Self.searchKey(initialQuery)) }
            var found = saved?.foundImages
            searchImages = { query in
                if let found { return found }
                guard attempted.insert(Self.searchKey(query)).inserted else {
                    return .init(query: query, notice: "这个搜索词本轮已试过，请改用同一主体的其他名称或解释已有结果。")
                }
                let result = try await session.searchDisplayImages(
                    query: query, key: key, count: imageLookup.count, inspectionQuestion: inspectionQuestion)
                if !result.images.isEmpty { found = result }
                return result
            }
        } else { searchImages = nil }

        // 角色对话不走 Agent 工具（搜索、生图、生视频），保持简单问答
        let isCharacter = session.isCharacterConversation

        let research = isCharacter ? nil : WebResearchOptions.automatic(
            question: normalizedDraft,
            hasPages: !fetchedPages.isEmpty,
            bochaAPIKey: key,
            searchFirst: webTurn.requestsWebSearch && links.isEmpty && imageLookup == nil,
            searchImages: searchImages)
        let usesWebSearch = !isCharacter && webTurn.allowsSearch
            && DeepSeekWebSearch.isAvailable(baseURL: providerConfiguration.baseURL,
                                              model: selectedModel.modelIdentifier)
        let media = await session.mediaAvailability()
        try Task.checkCancellation()

        // A retry may have already saved an image or video before the model disconnected.
        let restoredKinds = Set(saved == nil ? session.liveResponseDetails?.media.map(\.kind) ?? [] : [])
        let creationTools = ChatCreationTools(
            imageConfigured: media.imageConfigured,
            videoConfigured: media.videoConfigured,
            allowExecution: !isCharacter
        ) { [weak session] tool, prompt in
            guard let session else { return .message("会话已结束。") }
            let attachmentIDs = turn.attachments.compactMap { event -> UUID? in
                guard case .userAttachment(let p) = event.payload else { return nil }
                return p.id
            }
            let plan = ChatTurnPlanner.planTool(tool, request: normalizedDraft,
                                                attachments: attachmentIDs) {
                session.latestImageReferences(in: historyTurns)
            }
            if restoredKinds.contains(tool.kind) { return .generated }
            let stepKind: StepRecord.Kind = tool.kind == .image ? .imageCreation : .videoCreation
            session.liveResponseDetails?.executionRecord?.begin(stepKind)
            let countBefore = session.liveResponseDetails?.media.count ?? 0
            do {
                let message = try await session.executeCreation(
                    plan, turns: historyTurns, agentEventRef: agentEventRef, preparedPrompt: prompt)
                let generated = (session.liveResponseDetails?.media.count ?? 0) > countBefore
                session.liveResponseDetails?.executionRecord?.finish(stepKind, failed: !generated)
                return generated ? .generated : .message(message)
            } catch {
                try Task.checkCancellation()
                if error is CancellationError { throw error }
                session.liveResponseDetails?.executionRecord?.finish(stepKind, failed: true)
                session.liveResponseDetails?.failActiveCreation(error.localizedDescription)
                return .message(error.localizedDescription)
            }
        }

        var messages = prepared.messages
        var cardPrompt: String?
        if let prompt = session.cardInstructionsForReply(
               questions: [normalizedDraft] + historyTurns.reversed().compactMap { turn -> String? in
                   guard case .userMessage(let p) = turn.userEvent.payload else { return nil }
                   return p.text
               }.prefix(2),
               network: webTurn.allowsNetwork,
               searchImages: key?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false) {
            cardPrompt = prompt
            if messages.first?.role == .system {
                messages[0].content.append(.text(prompt))
            } else {
                messages.insert(ChatMessage(role: .system, content: [.text(prompt)]), at: 0)
            }
        }

        // 图片引用证据
        if let preparation,
           let references = preparation.referencedImages,
           preparation.referencesHistory || references.isEmpty,
           let index = messages.lastIndex(where: { $0.role == .user }),
           let evidence = try await session.referencedImageEvidence(
               references, positions: preparation.referencedPositions, turns: historyTurns,
               question: normalizedDraft,
               model: selectedModel.capabilities.contains(.vision) ? selectedModel : visionModel,
               provider: selectedModel.capabilities.contains(.vision) ? selectedProvider : visionProvider,
               allowsNetwork: webTurn.allowsNetwork) {
            messages[index].content.append(.text(evidence))
        }

        var request = ChatRequest(
            model: selectedModel.domainConfiguration(),
            messages: messages,
            requiredMessageIDs: prepared.requiredMessageIDs,
            webSearchEnabled: usesWebSearch,
            coordinateNativeSearch: usesWebSearch,
            turnContext: ChatTurnContext(
                fetchedPages: fetchedPages, displayImages: displayImages,
                imageOrigin: imageLookup != nil ? .webSearch : .userLink,
                imageSearchNotice: imageSearch?.notice == nil ? nil : imageSearch?.modelEvidence,
                mediaAvailability: media, sourceNotice: webTurn.sourceNotice),
            webResearch: research,
            creationTools: creationTools)
        checkpoint.imageSearch = imageSearch
        request.agentCheckpoint = checkpoint
        request.appGuide = BundledSkill.paperButterflyDocs
        request.characterCreator = BundledSkill.characterCreator
        let agent = AgentLoop(client: llmProvider, searchSession: session.container.toolSession)

        do {
            for try await event in agent.stream(request: request) {
                try Task.checkCancellation()
                if case .completed(_, stoppedNormally: true) = event, let cardPrompt {
                    try await session.repairGenerativeReply(
                        using: llmProvider, model: request.model, prompt: cardPrompt)
                }
                try Task.checkCancellation()
                session.handle(event: event, agentEventRef: agentEventRef)
            }
        } catch {
            try Task.checkCancellation()
            throw error
        }
        session.liveResponseDetails?.executionRecord?.finish(.modelRequest)
        try Task.checkCancellation()

        // ── 完成 ──────────────────────────────────────────────────────────
        if case .agentMessage(let p) = agentEventRef.toTurnEvent()?.payload, p.status != .failed {
            if mayLoadPortrait, p.characterDraft == nil {
                let profile = GenerativeUICatalog.portraitSubject(
                    session.liveGenerativeReply ?? (try? JSONDecoder().decode(GenerativeReply.self, from: Data((agentEventRef.decode(AgentMessagePayload.self)?.text ?? "").utf8))))
                if let image = VerifiedPortraits.forIntroduction(normalizedDraft) {
                    let matchingProfile = profile.flatMap {
                        VerifiedPortraits.forImageQuery($0.title)?.url == image.url ? $0 : nil
                    }
                    _ = try await session.loadVerifiedPortrait(image, query: normalizedDraft, profile: matchingProfile)
                } else if let profile, normalizedDraft.localizedCaseInsensitiveContains(profile.title) {
                    try await session.loadProfilePortraits(profile, fetchedPages: fetchedPages, key: webTurn.allowsSearch ? key : nil)
                }
            }
            session.liveResponseDetails?.executionRecord?.phase = .finished
            session.updateAgentEventStatus(agentEventRef, status: .completed)
            session.statusText = nil
            session.persistChanges()

            if turn.shouldGenerateInitialTitle {
                Task { [weak session] in
                    await session?.generateInitialTitle(
                        from: normalizedDraft, model: selectedModel, provider: selectedProvider)
                }
            }
        }
    }

    private static func searchKey(_ text: String) -> String {
        text.split(whereSeparator: \.isWhitespace).joined(separator: " ").lowercased()
    }

    /// 角色对话极简路径：直接 chat completion，不走搜索/工具/图片理解流水线。
    private func executeCharacterReply(_ turn: PersistedChatTurn, in session: ChatSessionController) async throws {
        let agentEventRef = turn.agentEventRef
        let selectedModel = turn.model
        let selectedProvider = turn.provider

        let messages = session.makeHistoryMessages(
            turns: turn.history, currentUser: turn.user, currentAttachments: turn.attachments)

        let providerConfiguration = try selectedProvider.domainConfiguration()
        let llmProvider = try await session.container.makeProvider(configuration: providerConfiguration)
        try Task.checkCancellation()

        let request = ChatRequest(
            model: selectedModel.domainConfiguration(),
            messages: messages,
            webSearchEnabled: false
        )

        do {
            for try await event in llmProvider.stream(request: request) {
                try Task.checkCancellation()
                session.handle(event: event, agentEventRef: agentEventRef)
            }
        } catch {
            try Task.checkCancellation()
            session.updateAgentEventStatus(agentEventRef, status: .failed,
                                            errorMessage: error.localizedDescription)
            session.statusText = nil
            session.persistChanges()
            throw error
        }

        session.updateAgentEventStatus(agentEventRef, status: .completed)
        session.statusText = nil
        session.persistChanges()

        if turn.shouldGenerateInitialTitle {
            guard case .userMessage(let p) = turn.user.payload else { return }
            let userText = p.text
            Task { [weak session] in
                await session?.generateInitialTitle(from: userText, model: selectedModel, provider: selectedProvider)
            }
        }
    }
}
