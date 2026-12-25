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

    public init(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding,
        session: URLSession = .shared
    ) {
        self.configuration = configuration
        self.credentialProvider = credentialProvider
        self.session = session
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

    public func sample(_ step: ModelStep, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply {
        try Task.checkCancellation()
        let request = step.request
        if request.webSearchEnabled || step.tools.contains(where: { $0.function?.name == "use_native_web_search" }),
           isAnthropic || !DeepSeekWebSearch.isAvailable(baseURL: configuration.baseURL, model: request.model.modelIdentifier) {
            throw ProviderError.unsupportedContent(AppLocalization.text("联网搜索需要直连 DeepSeek Flash。"))
        }
        let budget = OpenAIRequestBudget(configuration: configuration, request: request)
        let reasoning = step.tools.isEmpty
            ? ReasoningOptions.resolve(request, baseURL: configuration.baseURL, isAnthropic: isAnthropic)
            : ReasoningOptions()
        let (body, omitted) = try budget.encode(request, toolMessages: step.transcript.map(OpenAIMessage.init),
                                               researchTools: step.tools, streaming: step.streaming,
                                               searchEvidence: step.evidence, reasoning: reasoning, instructions: step.instructions)
        if omitted > step.previousTrim { emit(.contextTrimmed(omittedMessages: omitted)) }
        let outgoing = try await makeURLRequest(path: completionPath, method: "POST", body: body,
                                                timeoutInterval: step.hasRemoteTools || step.lookup ? .webResearch : .chatGeneration)
        var draft = ToolCallDraft()
        var usedWebTools = false
        var withheld = ""
        do {
            let bytes = try await openStream(outgoing, bodySize: body.count)
            try await consumePayloads(bytes) { payload in
                try Task.checkCancellation()
                if step.tools.isEmpty {
                    let event = try consumeJSONPayload(payload) { update in
                        if case .textDelta(let delta) = update { draft.content += delta }
                        if case .reasoningDelta(let delta) = update { draft.reasoning += delta }
                        emit(update)
                    }
                    draft.finishReason = event.finishReason ?? draft.finishReason
                    draft.usage = event.usage ?? draft.usage
                    usedWebTools = usedWebTools || event.didUseWebTools
                    return
                }
                let hadTools = !draft.calls.isEmpty
                let hadText = !draft.content.isEmpty
                let delta = try draft.append(payload)
                if !hadTools, !draft.calls.isEmpty, hadText {
                    emit(.discardDraft)
                }
                if !delta.reasoning.isEmpty {
                    emit(.reasoningDelta(delta.reasoning))
                }
                if draft.calls.isEmpty, !delta.text.isEmpty {
                    if budget.isDeepSeek && (delta.text.contains("<") || !withheld.isEmpty) {
                        withheld += delta.text
                        if !withheld.contains("<｜") && !withheld.hasSuffix("<") {
                            emit(.textDelta(withheld))
                            withheld = ""
                        }
                    } else {
                        emit(.textDelta(delta.text))
                    }
                }
            }
        } catch let ProviderError.server(status, message)
            where draft.content.isEmpty && draft.calls.isEmpty && !usedWebTools {
            if !step.tools.isEmpty {
                if step.streaming && rejectsResearchParameter(status, message, terms: ["stream", "流式"]) {
                    throw ModelRejection.streaming
                }
                if step.transcript.isEmpty && rejectsResearchTools(status, message) { throw ModelRejection.tools }
            } else if request.webSearchEnabled && rejectsNativeSearch(status, message) {
                throw ModelRejection.nativeSearch
            } else if reasoning.isRejected(status: status, detail: message) {
                throw ModelRejection.reasoning
            }
            throw ProviderError.server(statusCode: status, message: message)
        }
        try Task.checkCancellation()
        let calls = draft.calls.keys.sorted().compactMap { draft.calls[$0] }
        guard calls.count <= 8, Set(calls.map(\.id)).count == calls.count,
              calls.allSatisfy({ $0.type == "function" && !$0.id.isEmpty && $0.id.utf8.count <= 128 &&
                  $0.function.arguments.utf8.count <= CharacterDraft.argumentLimit($0.function.name) && $0.function.name.utf8.count <= 64 }) else {
            throw ProviderError.decoding(AppLocalization.text("模型返回了无效的工具请求。"))
        }
        if step.tools.isEmpty && !step.lookup && draft.content.isEmpty { throw ProviderError.emptyResponse }
        let malformed = calls.isEmpty && (withheld.contains("<｜｜DSML｜｜") || withheld.contains("<｜DSML｜"))
        if malformed { emit(.discardDraft) }
        else if calls.isEmpty && !withheld.isEmpty { emit(.textDelta(withheld)) }
        return ModelReply(text: draft.content, calls: calls.map {
            AgentToolCall(id: $0.id, name: $0.function.name, arguments: $0.function.arguments)
        }, reasoning: draft.reasoning, finishReason: draft.finishReason, usage: draft.usage,
        omitted: max(omitted, step.previousTrim), malformedToolMarkup: malformed)
    }

    private func rejectsNativeSearch(_ status: Int, _ detail: String?) -> Bool {
        guard [200, 400, 403, 404, 422, 501].contains(status), let message = detail?.lowercased() else { return false }
        let isSearchError = ["deepseek_web_search", "web_search", "web search", "联网搜索", "server tool"].contains { message.contains($0) }
        let unavailable = ["unsupported", "not support", "not available", "not enabled", "not allowed", "unknown",
                           "unavailable", "permission", "access", "forbidden", "不支持", "不可用", "未开放", "权限", "未开通"].contains { message.contains($0) }
        return isSearchError && unavailable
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
