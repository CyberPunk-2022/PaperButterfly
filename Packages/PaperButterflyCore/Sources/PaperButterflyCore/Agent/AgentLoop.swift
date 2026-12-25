import Foundation

/// Drives a turn one model invocation or one tool receipt at a time.
public struct AgentLoop: Sendable {
    let client: any ModelClient
    let searchSession: URLSession?

    public init(client: any ModelClient, searchSession: URLSession? = nil) {
        self.client = client
        self.searchSession = searchSession
    }

    func run(_ request: ChatRequest, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply {
        emit(.status(AppLocalization.text("正在连接模型…")))
        let checkpoint = request.agentCheckpoint
        let saved = checkpoint?.restored
        var registry = ToolRegistry(client: client, request: request, searchSession: searchSession)
        if saved?.state.nativeDisabled == true { registry.disableNativeSearch() }
        var reasoning = request.reasoningPreference
        var state = saved?.state ?? AgentState(remaining: registry.actionLimit)
        if let saved {
            guard saved.toolNames == registry.toolNames, state.remaining <= registry.actionLimit,
                  (saved.web != nil) == (registry.session != nil) else { throw AgentCheckpoint.invalid }
            if let snapshot = saved.web { registry.session?.restore(snapshot) }
            if let warning = try state.reconcileCreation(mediaCount: checkpoint?.mediaCount ?? 0) {
                emit(.textDelta(warning))
                return ModelReply(text: warning, finishReason: "stop")
            }
        } else if !request.webSearchEnabled {
            state.evidence = try await registry.session?.searchRequestedQuestion { emit(.researchActivity($0)) }
            if state.evidence != nil { state.remaining -= 1 }
        }

        // Rebase after reconciling a receipt saved just before process termination.
        state.creationMediaCount = checkpoint?.mediaCount ?? 0
        let hasPreparedInput = request.turnContext?.fetchedPages.isEmpty == false ||
            request.turnContext?.displayImages.isEmpty == false || checkpoint?.imageSearch != nil
        while true {
            try Task.checkCancellation()
            let route = registry.request
            if state.nativeDisabled || hasPreparedInput || !state.messages.isEmpty || state.evidence != nil {
                try await checkpoint?.commit(state, registry: registry)
            }
            switch state.phase {
            case .sampling:
                let tools = registry.definitions
                guard !tools.isEmpty else { state.phase = .finalAnswer; continue }
                if !state.messages.isEmpty { emit(.status(AppLocalization.text("正在整理工具结果…"))) }
                var functionRequest = route
                functionRequest.webSearchEnabled = false
                if route.webSearchEnabled { functionRequest.webResearch = nil }
                let step = ModelStep(request: functionRequest, transcript: state.messages, tools: tools,
                                     streaming: state.streaming, evidence: state.evidence, previousTrim: state.omitted)
                var reply: ModelReply
                do {
                    reply = try await client.sample(step, emit: emit)
                } catch ModelRejection.streaming where state.streaming {
                    state.streaming = false
                    continue
                } catch ModelRejection.tools where state.messages.isEmpty {
                    state.phase = .finalAnswer
                    continue
                }
                state.omitted = reply.omitted
                if reply.malformedToolMarkup { state.phase = .finalAnswer; continue }
                if reply.calls.isEmpty {
                    if reply.text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        guard !state.successfulCreations.isEmpty else { throw ProviderError.emptyResponse }
                        reply.text = AppLocalization.text("创作已完成。")
                        emit(.textDelta(reply.text))
                    }
                    return reply
                }
                // A preview is a terminal text-only action. Never dispatch sibling media calls.
                if let draft = reply.calls.first(where: { $0.name == CharacterDraft.toolName }),
                   registry.toolNames.contains(CharacterDraft.toolName) {
                    reply.calls = [draft]
                }
                try state.accept(reply, native: route.webSearchEnabled, emit: emit)
            case .dispatch:
                guard let call = state.pending.first else { throw ProviderError.emptyResponse }
                do {
                    let output = try await registry.execute(call, state: &state, emit: emit)
                    if let draft = registry.characterDraft {
                        try Task.checkCancellation()
                        emit(.characterDraft(draft))
                        emit(.textDelta(draft.summary))
                        return ModelReply(text: draft.summary, finishReason: "stop")
                    }
                    state.record(output)
                } catch ModelRejection.nativeSearch where route.webSearchEnabled && call.name == "use_native_web_search" {
                    // Keep this call pending. Save the new tool set before dispatching its fallback.
                    state.nativeDisabled = true
                    registry.disableNativeSearch()
                }
            case .finalAnswer:
                var final = route
                final.reasoningPreference = reasoning
                if state.messages.isEmpty { final.webResearch = nil }
                else {
                    emit(.status(AppLocalization.text("正在根据工具结果回答…")))
                    final.webSearchEnabled = false
                }
                let step = ModelStep(request: final, transcript: state.messages, evidence: state.evidence,
                                     previousTrim: state.omitted)
                do {
                    return try await client.sample(step, emit: emit)
                } catch ModelRejection.nativeSearch where final.webSearchEnabled {
                    state.nativeDisabled = true
                    registry.disableNativeSearch()
                    state.evidence = try await registry.session?.searchRequestedQuestion { emit(.researchActivity($0)) }
                    if state.evidence != nil { state.remaining -= 1 }
                    state.phase = .sampling
                } catch ModelRejection.reasoning where reasoning == .lowestSupported {
                    // Retry this sample only. Never repeat tools on a parameter rejection.
                    reasoning = .providerDefault
                }
            }
        }
    }
}
