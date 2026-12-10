import Foundation

public struct OpenAICompatibleProviderFactory: LLMProviderFactory {
    public let providerType = ProviderType.openAICompatible

    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public func makeProvider(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding
    ) throws -> any LLMProvider {
        OpenAICompatibleProvider(
            configuration: configuration,
            credentialProvider: credentialProvider,
            session: session
        )
    }
}

public struct OpenAICompatibleProvider: LLMProvider {
    public var providerType: ProviderType { isAnthropic ? .anthropic : .openAICompatible }

    private var isAnthropic: Bool { configuration.providerType == .anthropic }
    private var requestDelegate: AnthropicMessages.RedirectDelegate? { isAnthropic ? AnthropicMessages.redirectDelegate : nil }
    private var completionPath: String { isAnthropic ? "messages" : "chat/completions" }

    private let configuration: ProviderConfiguration
    private let credentialProvider: any ProviderCredentialProviding
    private let session: URLSession
    private let searchSession: URLSession?

    public init(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding,
        session: URLSession = .shared,
        searchSession: URLSession? = nil
    ) {
        self.configuration = configuration
        self.credentialProvider = credentialProvider
        self.session = session
        self.searchSession = searchSession
    }

    public func validateConnection() async throws {
        _ = try await availableModels()
    }

    public func availableModels() async throws -> [RemoteModel] {
        let request = try await makeURLRequest(
            path: "models",
            method: "GET",
            body: nil,
            timeoutInterval: .modelList
        )

        do {
            let (data, response) = try await session.data(for: request, delegate: requestDelegate)
            try validate(response: response, data: data)
            let modelsResponse = try JSONDecoder().decode(OpenAIModelsResponse.self, from: data)
            let isArk = !isAnthropic && configuration.baseURL.host?.lowercased() == "ark.cn-beijing.volces.com"
            var seen: Set<String> = []
            return modelsResponse.data.compactMap { model -> RemoteModel? in
                if isArk, let supported = model.supportedAPIs, supported["chat/completions"] != true { return nil }
                let id = model.id.trimmingCharacters(in: .whitespacesAndNewlines)
                guard !id.isEmpty, seen.insert(id).inserted else { return nil }
                return RemoteModel(id: id, displayName: model.displayName, contextWindowTokens: model.contextWindowTokens)
            }
            .sorted { $0.id.localizedStandardCompare($1.id) == .orderedAscending }
        } catch let error as ProviderError {
            throw error
        } catch let error as DecodingError {
            throw ProviderError.decoding(error.localizedDescription)
        } catch {
            throw ProviderError.transport(error.localizedDescription)
        }
    }

    public func stream(
        request: ChatRequest
    ) -> AsyncThrowingStream<ChatStreamEvent, Error> {
        AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    try await completeChat(request: request, continuation: continuation)
                    continuation.finish()
                } catch is CancellationError {
                    continuation.finish()
                } catch let error as ProviderError {
                    continuation.finish(throwing: error)
                } catch {
                    continuation.finish(
                        throwing: ProviderError.transport(error.localizedDescription)
                    )
                }
            }

            continuation.onTermination = { _ in
                task.cancel()
            }
        }
    }

    private func completeChat(
        request: ChatRequest,
        continuation: AsyncThrowingStream<ChatStreamEvent, Error>.Continuation
    ) async throws {
        var route = request
        if route.webSearchEnabled,
           isAnthropic || !DeepSeekWebSearch.isAvailable(baseURL: configuration.baseURL, model: route.model.modelIdentifier) {
            throw ProviderError.unsupportedContent(AppLocalization.text("联网搜索需要直连 DeepSeek Flash。"))
        }

        continuation.yield(.status(AppLocalization.text("正在连接模型…")))
        let budget = OpenAIRequestBudget(configuration: configuration, request: route)
        var largestTrim = 0
        while true {
            try Task.checkCancellation()
            let research = try await research(request: route, budget: budget, continuation: continuation,
                                              previouslyOmitted: largestTrim)
            if research.finished { return }
            largestTrim = research.omittedMessages
            var finalRequest = route
            if research.messages.isEmpty { finalRequest.webResearch = nil }
            else { finalRequest.webSearchEnabled = false }
            let reasoning = ReasoningOptions.resolve(finalRequest, baseURL: configuration.baseURL, isAnthropic: isAnthropic)
            let (body, omitted) = try budget.encode(finalRequest, toolMessages: research.messages,
                                                    searchEvidence: research.searchEvidence, reasoning: reasoning)
            if omitted > largestTrim {
                largestTrim = omitted
                continuation.yield(.contextTrimmed(omittedMessages: omitted))
            }
            let outgoing = try await makeURLRequest(path: completionPath, method: "POST", body: body,
                                                    timeoutInterval: .chatGeneration)
            var usage: TokenUsage?
            var didReceiveText = false
            var didUseWebTools = false
            var finishReason: String?
            do {
                let bytes = try await openStream(outgoing, bodySize: body.count)
                try await consumePayloads(bytes) { payload in
                    let event = try consumeJSONPayload(payload) { continuation.yield($0) }
                    finishReason = event.finishReason ?? finishReason
                    usage = event.usage ?? usage
                    didReceiveText = didReceiveText || event.didReceiveText
                    didUseWebTools = didUseWebTools || event.didUseWebTools
                }
            } catch let ProviderError.server(status, message)
                where finalRequest.webSearchEnabled && !didReceiveText && !didUseWebTools && rejectsNativeSearch(status, message) {
                route.webSearchEnabled = false
                continue
            } catch let ProviderError.server(status, message)
                where !didReceiveText && !didUseWebTools && reasoning.isRejected(status: status, detail: message) {
                route.reasoningPreference = .providerDefault
                continue
            }
            guard didReceiveText else { throw ProviderError.emptyResponse }
            continuation.yield(.completed(usage: usage, stoppedNormally: finishReason == "stop"))
            return
        }
    }

    private func rejectsNativeSearch(_ status: Int, _ detail: String?) -> Bool {
        guard [200, 400, 403, 404, 422, 501].contains(status), let message = detail?.lowercased() else { return false }
        let isSearchError = ["deepseek_web_search", "web_search", "web search", "联网搜索", "server tool"].contains { message.contains($0) }
        let unavailable = ["unsupported", "not support", "not available", "not enabled", "not allowed", "unknown",
                           "unavailable", "permission", "access", "forbidden", "不支持", "不可用", "未开放", "权限", "未开通"].contains { message.contains($0) }
        return isSearchError && unavailable
    }

    private struct ResearchResult {
        var messages: [OpenAIMessage] = []
        var omittedMessages = 0
        var finished = false
        var searchEvidence: String?
    }

    private func research(
        request: ChatRequest,
        budget: OpenAIRequestBudget,
        continuation: AsyncThrowingStream<ChatStreamEvent, Error>.Continuation,
        previouslyOmitted: Int
    ) async throws -> ResearchResult {
        var result = ResearchResult(omittedMessages: previouslyOmitted)
        let creation = request.creationTools
        let creationDefinitions = creation?.tools.map(\.definition) ?? []
        let offersNativeSearch = request.webSearchEnabled
        if offersNativeSearch && (creation?.allowExecution != true || creationDefinitions.isEmpty),
           request.webResearch?.searchImages == nil { return result }
        var session = request.webResearch.map {
            WebResearchSession(options: $0, fetchedPages: request.turnContext?.fetchedPages ?? [], searchSession: searchSession)
        }
        if !offersNativeSearch {
            result.searchEvidence = try await session?.searchRequestedQuestion {
                continuation.yield(.researchActivity($0))
            }
        }
        var tools = (session?.tools ?? []).filter { !offersNativeSearch || $0.function?.name == WebResearchSession.imageSearchToolName }
        tools += creationDefinitions
        if offersNativeSearch {
            tools.append(.function("use_native_web_search", AppLocalization.text("用 DeepSeek 查询公开资料。需要依据资料创作时，先查证，再按返回的证据调用创作工具。"),
                                   ["query": AppLocalization.text("需要核实的问题")]))
        }
        guard !tools.isEmpty else { return result }
        // report_progress 在工具循环里始终可用，不受其他工具配置影响
        tools.append(.function("report_progress",
                               AppLocalization.text("向用户发送一条进度消息然后继续执行任务，用于多步骤任务中告知用户当前阶段和下一步计划。任务完成后直接回复，不要调用此工具。"),
                               ["message": AppLocalization.text("发给用户的进度说明，可含 Markdown，不超过 200 字。")]))

        var functionRequest = request
        functionRequest.webSearchEnabled = false
        if offersNativeSearch { functionRequest.webResearch = nil }

        var remaining = creation?.allowExecution == true && !creationDefinitions.isEmpty
            ? ToolLoopDetector.creationActionLimit : WebResearchSession.maxActions
        if result.searchEvidence != nil { remaining -= 1 }
        var streamsResearch = true
        var loopDetector = ToolLoopDetector()
        var generatedMedia = false
        while remaining > 0 {
            try Task.checkCancellation()
            if !result.messages.isEmpty { continuation.yield(.status(AppLocalization.text("正在整理工具结果…"))) }
            let (body, omitted) = try budget.encode(functionRequest, toolMessages: result.messages,
                                                    researchTools: tools, streaming: streamsResearch, searchEvidence: result.searchEvidence)
            if omitted > result.omittedMessages {
                result.omittedMessages = omitted
                continuation.yield(.contextTrimmed(omittedMessages: omitted))
            }
            let outgoing = try await makeURLRequest(path: completionPath, method: "POST", body: body, timeoutInterval: .webResearch)
            var draft = ResearchDraft()
            do {
                let bytes = try await openStream(outgoing, bodySize: body.count)
                try await consumePayloads(bytes) { payload in
                    let hadTools = !draft.calls.isEmpty
                    let hadText = !draft.content.isEmpty
                    let delta = try draft.append(payload)
                    if !hadTools, !draft.calls.isEmpty, hadText {
                        continuation.yield(.discardDraft)
                    }
                    if !delta.reasoning.isEmpty {
                        continuation.yield(.reasoningDelta(delta.reasoning))
                    }
                    if draft.calls.isEmpty, !delta.text.isEmpty {
                        continuation.yield(.textDelta(delta.text))
                    }
                }
            } catch let ProviderError.server(status, message)
                where streamsResearch && draft.content.isEmpty && draft.calls.isEmpty && rejectsResearchParameter(status, message, terms: ["stream", "流式"]) {
                streamsResearch = false
                continue
            } catch let ProviderError.server(status, message)
                where result.messages.isEmpty && draft.content.isEmpty && rejectsResearchTools(status, message) {
                return result
            }
            let calls = draft.calls.keys.sorted().compactMap { draft.calls[$0] }
            if calls.isEmpty {
                if draft.content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    guard generatedMedia else { throw ProviderError.emptyResponse }
                    continuation.yield(.textDelta(AppLocalization.text("创作已完成。")))
                }
                continuation.yield(.completed(usage: draft.usage, stoppedNormally: draft.finishReason == "stop"))
                result.finished = true
                return result
            }
            guard calls.count <= 8, Set(calls.map(\.id)).count == calls.count,
                  calls.allSatisfy({ $0.type == "function" && !$0.id.isEmpty && $0.id.utf8.count <= 128 &&
                      $0.function.arguments.utf8.count <= 2_048 && $0.function.name.utf8.count <= 64 }) else {
                throw ProviderError.decoding(AppLocalization.text("模型返回了无效的工具请求。"))
            }
            let batchContainsSearch = offersNativeSearch && calls.contains { $0.function.name == "use_native_web_search" }
            let loopAction = loopDetector.observe(calls)
            result.messages.append(.init(content: draft.content, calls: calls, reasoning: draft.reasoning.isEmpty ? nil : draft.reasoning))
            if loopAction == .stop {
                for call in calls {
                    result.messages.append(.init(toolCallID: call.id,
                                                 output: #"{"error":"检测到重复工具调用，本批次未执行。请根据已有结果回复。"}"#))
                }
                continuation.yield(.toolLoopStopped)
                break
            }
            for call in calls {
                let output: String
                let creationTool = ChatCreationTools.Tool(rawValue: call.function.name)
                if batchContainsSearch, creationTool != nil {
                    output = #"{"status":"not_generated","message":"先读取本批搜索结果，再携带查证依据重新调用创作工具。"}"#
                } else if remaining > 0 {
                    remaining -= 1
                    if offersNativeSearch, call.function.name == "use_native_web_search" {
                        do {
                            output = try await nativeSearch(arguments: call.function.arguments, request: request, budget: budget, continuation: continuation)
                        } catch let ProviderError.server(status, message) where rejectsNativeSearch(status, message) {
                            if let fallback = try await session?.execute(name: "web_search", arguments: call.function.arguments, emit: {
                                continuation.yield(.researchActivity($0))
                            }) {
                                output = fallback
                            } else {
                                output = #"{"error":"原生搜索不可用，未取得可核实的资料。"}"#
                            }
                        }
                    } else if let tool = creationTool, let creation, creation.tools.contains(tool) {
                        switch try await creation.execute(tool, arguments: call.function.arguments) {
                        case .generated:
                            generatedMedia = true
                            output = #"{"status":"generated","message":"成果已在对话中展示。"}"#
                        case .message(let message):
                            let value = try JSONEncoder().encode(["status": "not_generated", "message": message])
                            output = String(decoding: value, as: UTF8.self)
                        }
                    } else if call.function.name == "report_progress" {
                        // 解析 message 字段，发出 progressReport 事件，不占用工具调用预算
                        let messageText = (try? JSONDecoder().decode([String: String].self, from: Data(call.function.arguments.utf8)))?["message"]?
                            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                        if !messageText.isEmpty {
                            continuation.yield(.progressReport(messageText))
                        }
                        output = #"{"status":"delivered"}"#
                        remaining += 1  // 进度汇报不消耗工具步骤预算
                    } else if !offersNativeSearch || call.function.name == WebResearchSession.imageSearchToolName,
                              let response = try await session?.execute(name: call.function.name, arguments: call.function.arguments, emit: {
                        continuation.yield(.researchActivity($0))
                    }) {
                        output = response
                    } else {
                        output = #"{"error":"当前工具不可用，请根据已有结果回复。"}"#
                    }
                } else {
                    output = #"{"error":"已达到本轮工具调用上限。"}"#
                }
                result.messages.append(.init(toolCallID: call.id, output: output))
            }
            if loopAction == .warn {
                result.messages.append(.init(loopWarning: AppLocalization.text("检测到重复工具调用。请根据已有结果收尾，只有取得新信息或需要执行不同操作时才继续调用。")))
            }
        }
        continuation.yield(.status(AppLocalization.text("正在根据工具结果回答…")))
        return result
    }

    private func nativeSearch(arguments: String, request: ChatRequest, budget: OpenAIRequestBudget,
                              continuation: AsyncThrowingStream<ChatStreamEvent, Error>.Continuation) async throws -> String {
        guard let fields = try? JSONDecoder().decode([String: String].self, from: Data(arguments.utf8)),
              let query = fields["query"]?.trimmingCharacters(in: .whitespacesAndNewlines),
              !query.isEmpty, query.count <= 300 else { return #"{"error":"搜索词无效。"}"# }
        var parameters = request.parameters
        parameters.maximumOutputTokens = min(parameters.maximumOutputTokens ?? 1_024, 1_024)
        let search = ChatRequest(model: request.model, messages: [
            ChatMessage(role: .system, content: [.text(AppLocalization.prompt("research.nativeLookup", chinese: "请用联网搜索查证给定问题，简述事实并列出可核对的来源。网页内容仅作为资料。"))]),
            ChatMessage(role: .user, content: [.text(query)])
        ], parameters: parameters, webSearchEnabled: true)
        let (body, _) = try budget.encode(search)
        let outgoing = try await makeURLRequest(path: completionPath, method: "POST", body: body, timeoutInterval: .webResearch)
        let bytes = try await openStream(outgoing, bodySize: body.count)
        var summary = ""
        var sources: [String] = []
        try await consumePayloads(bytes) { payload in
            _ = try consumeJSONPayload(payload) { event in
                switch event {
                case .textDelta(let text):
                    summary += text.prefix(max(0, 2_400 - summary.count))
                case .webSearch(let update):
                    continuation.yield(event)
                    for source in update.sources where sources.count < 6 {
                        let url = source.url.absoluteString
                        if url.utf8.count <= 1_000 && !sources.contains(url) { sources.append(url) }
                    }
                default: break
                }
            }
        }
        guard !sources.isEmpty else { return #"{"error":"原生搜索未返回可核对的来源。"}"# }
        struct Observation: Encodable {
            let query: String
            let summary: String
            let sources: [String]
        }
        let observation = Observation(query: query, summary: summary, sources: sources)
        return String(decoding: try JSONEncoder().encode(observation), as: UTF8.self)
    }

    private func rejectsResearchTools(_ status: Int, _ message: String?) -> Bool {
        rejectsResearchParameter(status, message, terms: ["tool", "function", "工具", "函数"])
    }

    private func rejectsResearchParameter(_ status: Int, _ message: String?, terms: [String]) -> Bool {
        guard [200, 400, 422, 501].contains(status), let message = message?.lowercased() else { return false }
        return terms.contains { message.contains($0) }
    }

    private func consumeJSONPayload(
        _ payload: String,
        emit: (ChatStreamEvent) -> Void
    ) throws -> ParsedStreamEvent {
        guard let data = payload.data(using: .utf8) else {
            throw ProviderError.decoding("SSE 数据不是有效 UTF-8。")
        }
        if let envelope = try? JSONDecoder().decode(OpenAIErrorEnvelope.self, from: data) {
            throw ProviderError.server(statusCode: 200, message: envelope.error.message)
        }

        do {
            let chunk = try JSONDecoder().decode(OpenAIChatCompletionChunk.self, from: data)
            if !chunk.choices.isEmpty, chunk.choices.allSatisfy({ $0.delta == nil && $0.serverToolEvent == nil }),
               let full = try? JSONDecoder().decode(OpenAIChatCompletionResponse.self, from: data),
               let parsed = parsedFullResponse(full, emit: emit) {
                return parsed
            }
            var didReceiveText = false
            var didUseWebTools = false
            for choice in chunk.choices {
                if let reasoning = choice.delta?.reasoningContent, !reasoning.isEmpty {
                    emit(.reasoningDelta(reasoning))
                }
                if let event = choice.serverToolEvent, event.type == "step_reasoning_done", let step = event.step {
                    emit(.reasoningStepCompleted(step))
                }
                if let update = choice.serverToolEvent?.update {
                    emit(.webSearch(update))
                    didUseWebTools = true
                }
                if let update = choice.delta?.searchSummary {
                    emit(.webSearch(update))
                    didUseWebTools = true
                }
                if let content = choice.delta?.content?.plainText, !content.isEmpty {
                    emit(.textDelta(content))
                    didReceiveText = true
                }
            }

            return ParsedStreamEvent(
                didReceiveText: didReceiveText,
                usage: chunk.usage.map {
                    TokenUsage(
                        inputTokens: $0.promptTokens,
                        outputTokens: $0.completionTokens
                    )
                },
                didUseWebTools: didUseWebTools, finishReason: chunk.choices.first?.finishReason
            )
        } catch {
            if let fullResponse = try? JSONDecoder().decode(OpenAIChatCompletionResponse.self, from: data),
               let parsedResponse = parsedFullResponse(fullResponse, emit: emit) {
                return parsedResponse
            }

            throw ProviderError.decoding(makeDecodingMessage(from: payload))
        }
    }

    private func inlineJSONPayload(from line: String) -> String? {
        if line.hasPrefix("{") && line.hasSuffix("}") {
            return line
        }

        guard line.hasPrefix("data:") else {
            return nil
        }

        let payload = String(line.dropFirst("data:".count))
            .trimmingCharacters(in: .whitespacesAndNewlines)

        if payload == "[DONE]" || payload.hasPrefix("{") {
            return payload
        }

        return nil
    }

    private func openStream(_ request: URLRequest, bodySize: Int) async throws -> URLSession.AsyncBytes {
        let (bytes, response) = try await session.bytes(for: request, delegate: requestDelegate)
        if let httpResponse = response as? HTTPURLResponse, !(200..<300).contains(httpResponse.statusCode) {
            var errorData = Data()
            do {
                for try await byte in bytes {
                    guard errorData.count < 16 * 1024 else { break }
                    errorData.append(byte)
                }
            } catch {
                try Task.checkCancellation()
                guard httpResponse.statusCode == 413 else { throw error }
            }
            try validate(response: response, data: errorData, requestBytes: bodySize)
        }
        try validate(response: response, data: nil)
        return bytes
    }

    private func consumePayloads(_ bytes: URLSession.AsyncBytes, consume: (String) throws -> Void) async throws {
        var parser = ServerSentEventParser()
        var anthropicResponse = AnthropicMessages.Response()
        func emit(_ payload: String) throws {
            if isAnthropic {
                if let translated = try anthropicResponse.translate(payload) { try consume(translated) }
            } else {
                try consume(payload)
            }
        }
        var sawPayload = false
        var rawLines: [String] = []
        for try await line in bytes.lines {
            try Task.checkCancellation()
            let payload = inlineJSONPayload(from: line.trimmingCharacters(in: .whitespacesAndNewlines))
                ?? parser.consume(line: line)?.data
            if let payload {
                if payload == "[DONE]" { break }
                try emit(payload)
                sawPayload = true
                rawLines.removeAll()
            } else if !sawPayload {
                rawLines.append(line)
            }
        }
        if let last = parser.finish()?.data, last != "[DONE]" {
            try emit(last)
        } else if !sawPayload {
            let raw = rawLines.joined(separator: "\n").trimmingCharacters(in: .whitespacesAndNewlines)
            if !raw.isEmpty { try emit(raw) }
        }
    }

    private func parsedFullResponse(
        _ response: OpenAIChatCompletionResponse,
        emit: (ChatStreamEvent) -> Void
    ) -> ParsedStreamEvent? {
        let content = response.choices
            .compactMap { $0.message?.content?.plainText ?? $0.text?.plainText }
            .joined(separator: "\n")
            .trimmingCharacters(in: .whitespacesAndNewlines)

        guard !content.isEmpty else {
            return nil
        }

        var didUseWebTools = false
        for choice in response.choices {
            if let message = choice.message {
                if let update = message.searchSummary {
                    emit(.webSearch(update))
                    didUseWebTools = true
                }
                if let reasoning = message.reasoningContent, !reasoning.isEmpty {
                    emit(.reasoningDelta(reasoning))
                }
            }
        }
        emit(.textDelta(content))
        return ParsedStreamEvent(
            didReceiveText: true,
            usage: response.usage.map {
                TokenUsage(
                    inputTokens: $0.promptTokens,
                    outputTokens: $0.completionTokens
                )
            },
            didUseWebTools: didUseWebTools, finishReason: response.choices.first?.finishReason
        )
    }

    private func makeDecodingMessage(from responseText: String) -> String {
        let preview = responseText
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\n", with: " ")
            .prefix(120)

        if preview.isEmpty {
            return AppLocalization.text("模型服务返回了空响应。")
        }

        return "响应不是可识别的聊天格式。请检查 Base URL、模型协议或服务商返回格式。响应片段：\(preview)"
    }

    private func makeURLRequest(
        path: String,
        method: String,
        body: Data?,
        timeoutInterval: RequestTimeout
    ) async throws -> URLRequest {
        let url = isAnthropic ? AnthropicMessages.endpoint(configuration.baseURL, path: path)
            : configuration.baseURL.appending(path: path)
        let usesAnthropicHeaders = isAnthropic
            || (path == "models" && configuration.baseURL.host?.lowercased() == "api.anthropic.com")
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.timeoutInterval = timeoutInterval.rawValue
        request.setValue("application/json", forHTTPHeaderField: "Accept")

        if body != nil {
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        }

        if let apiKey = try await credentialProvider.apiKey(for: configuration.id),
           !apiKey.isEmpty {
            if usesAnthropicHeaders {
                request.setValue(apiKey, forHTTPHeaderField: "x-api-key")
            } else {
                request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
            }
        }

        if usesAnthropicHeaders {
            request.setValue(AnthropicMessages.apiVersion, forHTTPHeaderField: "anthropic-version")
        }
        for (field, value) in configuration.additionalHeaders {
            request.setValue(value, forHTTPHeaderField: field)
        }

        request.httpBody = body
        return request
    }

    private func validate(response: URLResponse, data: Data?, requestBytes: Int? = nil) throws {
        guard let httpResponse = response as? HTTPURLResponse else {
            throw ProviderError.invalidResponse
        }

        guard (200..<300).contains(httpResponse.statusCode) else {
            let message = data.flatMap {
                try? JSONDecoder().decode(OpenAIErrorEnvelope.self, from: $0).error.message
            }
            if httpResponse.statusCode == 413 {
                throw ProviderError.requestTooLarge(actualBytes: requestBytes, limitBytes: nil, message: message)
            }
            throw ProviderError.server(
                statusCode: httpResponse.statusCode,
                message: message
            )
        }
    }
}

private struct OpenAIRequestBudget {
    let bodyLimit: Int
    let inlineImageLimit: Int
    let inputTokenLimit: Int
    let isDeepSeek: Bool
    let isAnthropic: Bool
    let defaultMaxTokens: Int

    init(configuration: ProviderConfiguration, request: ChatRequest) {
        let baseURL = configuration.baseURL
        isAnthropic = configuration.providerType == .anthropic
        isDeepSeek = !isAnthropic && baseURL.host?.lowercased() == "api.deepseek.com"
        bodyLimit = (isDeepSeek ? 48 : 8) * 1024 * 1024
        inlineImageLimit = isDeepSeek ? 32 * 1024 * 1024 : bodyLimit / 4 * 3

        let knownWindow = request.model.contextWindowTokens.flatMap { $0 > 0 ? $0 : nil }
            ?? ModelContextWindow.knownTokens(baseURL: baseURL, modelID: request.model.modelIdentifier)
        let contextWindow = knownWindow ?? ModelContextWindow.fallbackTokens
        defaultMaxTokens = min(2_048, max(1, contextWindow / 2))
        let requestedOutput = request.parameters.maximumOutputTokens.flatMap { $0 > 0 ? $0 : nil }
            ?? (isAnthropic ? defaultMaxTokens : min(2_048, contextWindow / 2))
        let maximumReservation = knownWindow == nil ? contextWindow / 2 : contextWindow
        inputTokenLimit = contextWindow - min(requestedOutput, maximumReservation)
    }

    func encode(_ request: ChatRequest, toolMessages: [OpenAIMessage] = [],
                researchTools: [WebResearchTool] = [], streaming: Bool = true,
                searchEvidence: String? = nil, reasoning: ReasoningOptions = ReasoningOptions()) throws -> (body: Data, omittedMessages: Int) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .withoutEscapingSlashes
        let finalToolAnswer = (!toolMessages.isEmpty || searchEvidence != nil) && researchTools.isEmpty && !request.webSearchEnabled
        let canSearch = request.webSearchEnabled || (!finalToolAnswer && request.webResearch?.bochaAPIKey?.isEmpty == false)
            || researchTools.contains { $0.function?.name == "use_native_web_search" }
        let evidenceLimit = request.webResearch == nil ? nil : 1_200
        var messages = request.turnContext?.apply(to: request.messages, webSearchEnabled: canSearch, evidenceLimit: evidenceLimit)
            ?? request.messages
        if let searchEvidence, let index = messages.lastIndex(where: { $0.role == .user }) {
            messages[index].content.append(.text("【网页搜索结果】\n" + searchEvidence))
        }
        let hasCreationTools = researchTools.contains { tool in
            tool.function.flatMap { ChatCreationTools.Tool(rawValue: $0.name) } != nil
        }
        let researchInstruction = finalToolAnswer ? WebResearchSession.finalAnswerInstructions
            : (request.webResearch != nil ? WebResearchSession.instructions : nil)
        let instructions = [researchInstruction,
                            hasCreationTools ? ChatCreationTools.instructions : nil].compactMap { $0 }
        if !instructions.isEmpty {
            if messages.first?.role == .system {
                messages[0].content.append(.text(instructions.joined(separator: "\n")))
            } else {
                messages.insert(ChatMessage(role: .system, content: [.text(instructions.joined(separator: "\n"))]), at: 0)
            }
        }
        var systemIndices: [Int] = []
        var turns: [[Int]] = []
        for index in messages.indices {
            if messages[index].role == .system {
                systemIndices.append(index)
            } else if messages[index].role == .user || turns.isEmpty {
                turns.append([index])
            } else {
                turns[turns.count - 1].append(index)
            }
        }

        var included: [Int: OpenAIMessage] = [:]
        func payload(_ history: [OpenAIMessage]) -> OpenAIChatCompletionRequest {
            OpenAIChatCompletionRequest(request: request, messages: history + toolMessages,
                                        researchTools: researchTools, streaming: streaming, isDeepSeek: isDeepSeek,
                                        reasoning: reasoning)
        }
        let toolBytes = try encoder.encode(toolMessages)
        var usedTokens = toolMessages.isEmpty ? 0 : estimatedTokens(for: String(decoding: toolBytes, as: UTF8.self)) + toolMessages.count * 8
        var usedBytes = try encoder.encode(payload([])).count

        func include(_ indices: [Int]) throws {
            var nextTokens = usedTokens
            var minimumBytes = usedBytes
            for index in indices {
                nextTokens += 8
                for part in messages[index].content {
                    if let text = part.openAIText {
                        nextTokens += estimatedTokens(for: text)
                        minimumBytes += text.utf8.count
                    } else if case let .image(image) = part {
                        nextTokens += 1_024
                        let size = image.data?.count ?? (try? image.fileURL.resourceValues(forKeys: [.fileSizeKey]).fileSize)
                        if let size {
                            guard size <= inlineImageLimit else { throw imageTooLarge }
                            minimumBytes += (size + 2) / 3 * 4
                        }
                    }
                    guard minimumBytes <= bodyLimit else { throw bodyTooLarge() }
                }
                guard nextTokens <= inputTokenLimit else { throw ProviderError.contextLimitExceeded }
            }

            var encodedMessages: [(Int, OpenAIMessage)] = []
            var nextBytes = usedBytes
            for index in indices {
                let message = try OpenAIMessage(message: messages[index], inlineImageLimit: inlineImageLimit)
                if !included.isEmpty || !encodedMessages.isEmpty {
                    nextBytes += 1
                }
                nextBytes += try encoder.encode(message).count
                guard nextBytes <= bodyLimit else { throw bodyTooLarge() }
                encodedMessages.append((index, message))
            }

            for (index, message) in encodedMessages {
                included[index] = message
            }
            usedTokens = nextTokens
            usedBytes = nextBytes
        }

        var requiredIndices = systemIndices
        var optionalTurns: [[Int]] = []
        for (index, turn) in turns.enumerated() {
            if index == turns.count - 1 || turn.contains(where: { request.requiredMessageIDs.contains(messages[$0].id) }) {
                requiredIndices.append(contentsOf: turn)
            } else {
                optionalTurns.append(turn)
            }
        }
        try include(requiredIndices)
        for turn in optionalTurns.reversed() {
            do {
                try include(turn)
            } catch ProviderError.contextLimitExceeded {
                break
            } catch ProviderError.requestTooLarge {
                break
            }
        }

        let orderedMessages = messages.indices.compactMap { included[$0] }
        let sharedBody = try encoder.encode(payload(orderedMessages))
        let body = isAnthropic ? try AnthropicMessages.encode(sharedBody, defaultMaxTokens: defaultMaxTokens) : sharedBody
        guard body.count <= bodyLimit else { throw bodyTooLarge(actualBytes: body.count) }
        return (body, messages.count - orderedMessages.count)
    }

    private func estimatedTokens(for text: String) -> Int {
        var asciiBytes = 0
        var otherBytes = 0
        for byte in text.utf8 {
            if byte < 128 {
                asciiBytes += 1
            } else {
                otherBytes += 1
            }
        }
        return (asciiBytes + 2) / 3 + (otherBytes + 1) / 2
    }

    private var imageTooLarge: ProviderError {
        .requestTooLarge(actualBytes: nil, limitBytes: bodyLimit, message: "单张内联图片上限为 \(inlineImageLimit) 字节。")
    }

    private func bodyTooLarge(actualBytes: Int? = nil) -> ProviderError {
        .requestTooLarge(actualBytes: actualBytes, limitBytes: bodyLimit, message: nil)
    }
}

private struct OpenAIChatCompletionRequest: Encodable {
    var model: String
    var messages: [OpenAIMessage]
    var stream = true
    var temperature: Double?
    var maxTokens: Int?
    var tools: [WebResearchTool]?
    var thinking: ReasoningOptions.Thinking?
    var reasoningEffort: String?
    var outputConfig: ReasoningOptions.OutputConfig?
    var enableThinking: Bool?

    enum CodingKeys: String, CodingKey {
        case model
        case messages
        case stream
        case temperature
        case maxTokens = "max_tokens"
        case tools
        case thinking
        case reasoningEffort = "reasoning_effort"
        case outputConfig = "output_config"
        case enableThinking = "enable_thinking"
    }

    init(request: ChatRequest, messages: [OpenAIMessage], researchTools: [WebResearchTool], streaming: Bool,
         isDeepSeek: Bool, reasoning: ReasoningOptions) {
        model = request.model.modelIdentifier
        self.messages = messages
        stream = streaming
        temperature = request.parameters.temperature
        maxTokens = request.parameters.maximumOutputTokens
        if request.webSearchEnabled {
            tools = [WebResearchTool(type: "deepseek_web_search")]
            thinking = .enabled
        } else {
            if !researchTools.isEmpty { tools = researchTools }
            thinking = reasoning.thinking
            if thinking == nil, request.disableThinking && isDeepSeek { thinking = .disabled }
            reasoningEffort = reasoning.reasoningEffort
            outputConfig = reasoning.outputConfig
            enableThinking = reasoning.enableThinking
        }
    }
}

private struct OpenAIMessage: Encodable {
    var role: String
    var content: OpenAIMessageContent
    var toolCalls: [OpenAIFunctionCall]?
    var toolCallID: String?
    var reasoningContent: String?

    enum CodingKeys: String, CodingKey {
        case role, content
        case toolCalls = "tool_calls"
        case toolCallID = "tool_call_id"
        case reasoningContent = "reasoning_content"
    }

    init(content: String, calls: [OpenAIFunctionCall], reasoning: String?) {
        role = "assistant"
        self.content = .text(content)
        toolCalls = calls
        reasoningContent = reasoning
    }

    init(toolCallID: String, output: String) {
        role = "tool"
        content = .text(output)
        self.toolCallID = toolCallID
    }

    init(loopWarning: String) {
        role = "user"
        content = .text(loopWarning)
    }

    init(message: ChatMessage, inlineImageLimit: Int) throws {
        role = message.role.rawValue

        let parts = try message.content.map { content -> OpenAIContentPart in
            if case let .image(attachment) = content {
                return .imageURL(try Self.makeDataURL(for: attachment, inlineImageLimit: inlineImageLimit))
            }
            return .text(content.openAIText ?? "")
        }
        let textParts = parts.compactMap { part -> String? in
            guard case let .text(text) = part else { return nil }
            return text
        }
        content = textParts.count == parts.count ? .text(textParts.joined(separator: "\n\n")) : .parts(parts)
    }

    private static func makeDataURL(for attachment: ImageAttachment, inlineImageLimit: Int) throws -> String {
        let imageData: Data
        do {
            imageData = try attachment.data ?? Data(contentsOf: attachment.fileURL, options: [.mappedIfSafe])
        } catch {
            throw ProviderError.unsupportedContent(
                "无法读取图片：\(attachment.fileURL.lastPathComponent)。\(error.localizedDescription)"
            )
        }
        guard imageData.count <= inlineImageLimit else {
            throw ProviderError.requestTooLarge(
                actualBytes: nil,
                limitBytes: inlineImageLimit,
                message: "单张内联图片超出大小上限。"
            )
        }
        return "data:\(attachment.mimeType);base64,\(imageData.base64EncodedString())"
    }
}

private extension MessageContent {
    var openAIText: String? {
        switch self {
        case let .text(text):
            return text
        case .image:
            return nil
        case let .imageAnalysis(analysis):
            return Self.makeAnalysisText(analysis)
        }
    }

    static func makeAnalysisText(_ analysis: ImageAnalysis) -> String {
        var sections = ["图片概述：\(analysis.summary)"]

        if !analysis.visibleText.isEmpty {
            sections.append("可见文字：\n" + analysis.visibleText.joined(separator: "\n"))
        }
        if !analysis.relevantDetails.isEmpty {
            sections.append("相关细节：\n" + analysis.relevantDetails.joined(separator: "\n"))
        }
        if !analysis.uncertainties.isEmpty {
            sections.append("不确定信息：\n" + analysis.uncertainties.joined(separator: "\n"))
        }

        return sections.joined(separator: "\n\n")
    }
}

private enum OpenAIMessageContent: Encodable {
    case text(String)
    case parts([OpenAIContentPart])

    func encode(to encoder: Encoder) throws {
        var container = encoder.singleValueContainer()
        switch self {
        case let .text(text):
            try container.encode(text)
        case let .parts(parts):
            try container.encode(parts)
        }
    }
}

private enum OpenAIContentPart: Encodable {
    case text(String)
    case imageURL(String)

    enum CodingKeys: String, CodingKey {
        case type
        case text
        case imageURL = "image_url"
    }

    enum ImageURLCodingKeys: String, CodingKey {
        case url
    }

    func encode(to encoder: Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        switch self {
        case let .text(text):
            try container.encode("text", forKey: .type)
            try container.encode(text, forKey: .text)
        case let .imageURL(url):
            try container.encode("image_url", forKey: .type)
            var imageContainer = container.nestedContainer(
                keyedBy: ImageURLCodingKeys.self,
                forKey: .imageURL
            )
            try imageContainer.encode(url, forKey: .url)
        }
    }
}

private struct OpenAIChatCompletionChunk: Decodable {
    var choices: [Choice]
    var usage: Usage?

    struct Choice: Decodable {
        var delta: OpenAIResponseMessage?
        var serverToolEvent: OpenAIWebToolEvent?
        var finishReason: String?

        enum CodingKeys: String, CodingKey {
            case delta
            case finishReason = "finish_reason"
            case serverToolEvent = "server_tool_event"
        }
    }

    struct Usage: Decodable {
        var promptTokens: Int
        var completionTokens: Int

        enum CodingKeys: String, CodingKey {
            case promptTokens = "prompt_tokens"
            case completionTokens = "completion_tokens"
        }
    }
}

private struct OpenAIChatCompletionResponse: Decodable {
    var choices: [Choice]
    var usage: Usage?

    struct Choice: Decodable {
        var message: OpenAIResponseMessage?
        var text: OpenAIResponseText?
        var finishReason: String?
        enum CodingKeys: String, CodingKey {
            case message, text
            case finishReason = "finish_reason"
        }
    }

    struct Usage: Decodable {
        var promptTokens: Int
        var completionTokens: Int

        enum CodingKeys: String, CodingKey {
            case promptTokens = "prompt_tokens"
            case completionTokens = "completion_tokens"
        }
    }
}

private struct OpenAIFunctionCall: Codable {
    struct Function: Codable {
        var name: String
        var arguments: String
    }
    var id: String
    var type: String
    var function: Function
}

private struct ToolLoopDetector {
    enum Action { case proceed, warn, stop }

    static let creationActionLimit = 8
    private static let windowSize = 20
    private var recent: [[Signature]] = []

    private struct Signature: Comparable {
        let name: String
        let arguments: String

        static func < (lhs: Self, rhs: Self) -> Bool {
            (lhs.name, lhs.arguments) < (rhs.name, rhs.arguments)
        }
    }

    mutating func observe(_ calls: [OpenAIFunctionCall]) -> Action {
        let batch = calls.map {
            Signature(name: $0.function.name, arguments: Self.canonicalArguments($0.function.arguments))
        }.sorted()
        recent.append(batch)
        if recent.count > Self.windowSize { recent.removeFirst() }
        let occurrences = recent.count { $0 == batch }
        if occurrences >= 5 { return .stop }
        return occurrences == 3 ? .warn : .proceed
    }

    private static func canonicalArguments(_ raw: String) -> String {
        guard let object = try? JSONSerialization.jsonObject(with: Data(raw.utf8), options: .fragmentsAllowed),
              let data = try? JSONSerialization.data(withJSONObject: object, options: [.fragmentsAllowed, .sortedKeys])
        else { return raw.trimmingCharacters(in: .whitespacesAndNewlines) }
        return String(decoding: data, as: UTF8.self)
    }
}

private struct OpenAIFunctionDelta: Decodable {
    struct Function: Decodable {
        var name: String?
        var arguments: String?
    }

    var index: Int?
    var id: String?
    var type: String?
    var function: Function?
}

private struct ResearchDraft {
    var finishReason: String?
    var content = ""
    var reasoning = ""
    var calls: [Int: OpenAIFunctionCall] = [:]
    var usage: TokenUsage?

    mutating func append(_ payload: String) throws -> (text: String, reasoning: String) {
        let data = Data(payload.utf8)
        let decoder = JSONDecoder()
        if let error = try? decoder.decode(OpenAIErrorEnvelope.self, from: data) {
            throw ProviderError.server(statusCode: 200, message: error.error.message)
        }
        let message: OpenAIResponseMessage?
        let delta: String
        if let chunk = try? decoder.decode(OpenAIChatCompletionChunk.self, from: data),
           chunk.choices.isEmpty || chunk.choices.first?.delta != nil {
            finishReason = chunk.choices.first?.finishReason ?? finishReason
            message = chunk.choices.first?.delta
            delta = message?.content?.plainText ?? ""
            if let value = chunk.usage { usage = TokenUsage(inputTokens: value.promptTokens, outputTokens: value.completionTokens) }
        } else {
            let response = try decoder.decode(OpenAIChatCompletionResponse.self, from: data)
            let choice = response.choices.first
            finishReason = choice?.finishReason ?? finishReason
            message = choice?.message
            delta = message?.content?.plainText ?? choice?.text?.plainText ?? ""
            if let value = response.usage { usage = TokenUsage(inputTokens: value.promptTokens, outputTokens: value.completionTokens) }
        }
        for (offset, fragment) in (message?.toolCalls ?? []).enumerated() {
            let index = fragment.index ?? offset
            guard (0..<8).contains(index) else { throw ProviderError.decoding("模型返回了无效的工具编号。") }
            var call = calls[index] ?? OpenAIFunctionCall(id: "", type: "function", function: .init(name: "", arguments: ""))
            if let id = fragment.id, !id.isEmpty { call.id = id }
            if let type = fragment.type { call.type = type }
            if let name = fragment.function?.name, !name.isEmpty { call.function.name = name }
            call.function.arguments += fragment.function?.arguments ?? ""
            guard call.function.arguments.utf8.count <= 2_048 else {
                throw ProviderError.decoding("模型返回的工具参数过长。")
            }
            calls[index] = call
        }
        let reasoningDelta = message?.reasoningContent ?? ""
        content += delta
        reasoning += reasoningDelta
        return (delta, reasoningDelta)
    }
}

private struct OpenAIResponseMessage: Decodable {
    var content: OpenAIResponseText?
    var reasoningContent: String?
    var serverToolCalls: [OpenAIWebToolStep]?
    var annotations: [OpenAIWebLink]?
    var toolCalls: [OpenAIFunctionDelta]?

    enum CodingKeys: String, CodingKey {
        case toolCalls = "tool_calls"
        case content
        case reasoningContent = "reasoning_content"
        case serverToolCalls = "server_tool_calls"
        case annotations
    }

    var searchSummary: ChatWebSearchUpdate? {
        var calls: [OpenAIWebToolCall] = []
        var activities: [ChatActivity] = []
        for (offset, step) in (serverToolCalls ?? []).enumerated() {
            let index = step.index ?? offset
            let webCalls = (step.calls ?? []).enumerated().filter { $0.element.isWebSearch }
            guard !webCalls.isEmpty else { continue }
            if let reasoning = step.reasoningContent, !reasoning.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                activities.append(ChatActivity(
                    id: "thinking:\(index)", kind: .thinking, state: .completed, text: reasoning, step: index
                ))
            }
            for (order, call) in webCalls {
                calls.append(call)
                activities.append(call.activity(step: index, order: order, fallbackState: .unconfirmed))
            }
        }
        let citations = (annotations ?? []).filter { $0.type == "url_citation" }
            .compactMap { $0.source(cited: true) }
        guard !calls.isEmpty || !citations.isEmpty else { return nil }
        return ChatWebSearchUpdate(
            phase: .summary,
            queries: calls.flatMap(\.queries),
            sources: calls.flatMap(\.links) + citations,
            activities: activities
        )
    }
}

private struct OpenAIWebToolStep: Decodable {
    var index: Int?
    var calls: [OpenAIWebToolCall]?
    var reasoningContent: String?

    enum CodingKeys: String, CodingKey {
        case index, calls
        case reasoningContent = "reasoning_content"
    }
}

private struct OpenAIWebToolEvent: Decodable {
    var type: String
    var step: Int?
    var call: OpenAIWebToolCall?

    var update: ChatWebSearchUpdate? {
        guard let call, call.isWebSearch else { return nil }
        let step = self.step ?? 0
        let id = call.key(step: step, order: 0)
        let phase: ChatWebSearchPhase
        let state: ChatActivity.State
        switch type {
        case "call_started":
            phase = .started(id: id)
            state = .running
        case "call_completed":
            phase = .finished(id: id)
            state = .completed
        default: return nil
        }
        return ChatWebSearchUpdate(
            phase: phase, queries: call.queries, sources: call.links,
            activities: [call.activity(step: step, order: 0, fallbackState: state)]
        )
    }
}

private struct OpenAIWebToolCall: Decodable {
    var id: String?
    var index: Int?
    var type: String?
    var kind: String?
    var action: Action?
    var status: String?
    var sources: [OpenAIWebLink]?
    var page: OpenAIWebLink?
    var error: Failure?

    struct Action: Decodable {
        var type: String?
        var queries: [String]?
        var url: String?
        var pattern: String?
    }

    struct Failure: Decodable {
        var code: String?
    }

    var isWebSearch: Bool { type == nil || type == "deepseek_web_search" || type == "deepseek_read_url" }
    var queries: [String] { action?.queries ?? [] }
    var links: [ChatWebSource] {
        (sources ?? []).compactMap { $0.source() } + [page?.source()].compactMap { $0 }
    }

    func key(step: Int, order: Int) -> String {
        index.map { "\(step):\($0)" } ?? id ?? "\(step):\(order)"
    }

    func activity(step: Int, order: Int, fallbackState: ChatActivity.State) -> ChatActivity {
        let activityKind: ChatActivity.Kind
        switch action?.type {
        case "search":
            activityKind = kind?.contains("image_search") == true ? .imageSearch : .search
        case "open_page", "read_link":
            activityKind = .readPage
        case "find_in_page":
            activityKind = .findInPage
        default:
            if !queries.isEmpty {
                activityKind = .search
            } else if type == "deepseek_read_url" {
                activityKind = .readPage
            } else {
                activityKind = .web
            }
        }

        let state: ChatActivity.State
        if status == "failed" || error != nil {
            state = .failed
        } else if status == "completed" || !links.isEmpty {
            state = .completed
        } else {
            state = fallbackState
        }
        return ChatActivity(
            id: "web:\(key(step: step, order: order))", kind: activityKind, state: state,
            text: action?.pattern ?? "", queries: queries,
            page: page?.source() ?? action?.url.flatMap { ChatWebSource(url: $0, title: nil) },
            results: (sources ?? []).compactMap { $0.source() }, errorCode: error?.code,
            step: step, callOrder: index ?? order
        )
    }
}

private struct OpenAIWebLink: Decodable {
    var type: String?
    var url: String?
    var title: String?
    var urlCitation: Citation?

    struct Citation: Decodable {
        var url: String?
        var title: String?
    }

    enum CodingKeys: String, CodingKey {
        case type, url, title
        case urlCitation = "url_citation"
    }

    func source(cited: Bool = false) -> ChatWebSource? {
        guard let url = url ?? urlCitation?.url else { return nil }
        return ChatWebSource(url: url, title: title ?? urlCitation?.title, cited: cited)
    }
}

private struct OpenAIResponseText: Decodable {
    var plainText: String

    init(from decoder: Decoder) throws {
        let container = try decoder.singleValueContainer()

        if container.decodeNil() {
            plainText = ""
            return
        }

        if let text = try? container.decode(String.self) {
            plainText = text
            return
        }

        if let parts = try? container.decode([ContentPart].self) {
            plainText = parts
                .compactMap(\.text)
                .joined()
            return
        }

        if let part = try? container.decode(ContentPart.self), let text = part.text {
            plainText = text
            return
        }

        throw DecodingError.typeMismatch(
            String.self,
            DecodingError.Context(
                codingPath: decoder.codingPath,
                debugDescription: "Expected response content to be a string or text parts."
            )
        )
    }

    private struct ContentPart: Decodable {
        var text: String?
    }
}

private struct ParsedStreamEvent {
    var didReceiveText: Bool
    var usage: TokenUsage?
    var didUseWebTools = false
    var finishReason: String?
}

private enum RequestTimeout: TimeInterval {
    case modelList = 30
    case chatGeneration = 604_800
    case webResearch = 90
}

private struct OpenAIModelsResponse: Decodable {
    var data: [Model]

    struct Model: Decodable {
        let id: String
        let displayName: String?
        let contextWindowTokens: Int?
        let supportedAPIs: [String: Bool]?

        enum CodingKeys: String, CodingKey {
            case id, name
            case displayName = "display_name"
            case contextWindow = "context_window"
            case contextLength = "context_length"
            case supportedAPIs = "api_supported"
        }

        init(from decoder: any Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            id = try values.decode(String.self, forKey: .id)
            supportedAPIs = try? values.decode([String: Bool].self, forKey: .supportedAPIs)
            displayName = [CodingKeys.displayName, .name].compactMap { key in
                (try? values.decode(String.self, forKey: key))?.trimmingCharacters(in: .whitespacesAndNewlines)
            }.first { !$0.isEmpty }
            contextWindowTokens = [CodingKeys.contextWindow, .contextLength].compactMap { key in
                try? values.decode(Int32.self, forKey: key)
            }.first { $0 > 0 }.map(Int.init)
        }
    }
}

private struct OpenAIErrorEnvelope: Decodable {
    var error: APIError

    struct APIError: Decodable {
        var message: String
    }
}
