import Foundation

struct OpenAIRequestBudget {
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
                searchEvidence: String? = nil, reasoning: ReasoningOptions = ReasoningOptions(), instructions: [String]) throws -> (body: Data, omittedMessages: Int) {
        let encoder = JSONEncoder()
        encoder.outputFormatting = .withoutEscapingSlashes
        let finalToolAnswer = (!toolMessages.isEmpty || searchEvidence != nil) && researchTools.isEmpty && !request.webSearchEnabled
        // DeepSeek may continue emitting DSML if a tool transcript is sent without tool definitions.
        // The final, tools-disabled request only needs observations, never previous reasoning or plans.
        let transcript: [OpenAIMessage]
        if finalToolAnswer && isDeepSeek && !toolMessages.isEmpty {
            var names: [String: String] = [:]
            var evidence: [[String: String]] = []
            for message in toolMessages {
                for call in message.toolCalls ?? [] { names[call.id] = call.function.name }
                if let id = message.toolCallID, let name = names[id], name != "report_progress",
                   case .text(let output) = message.content {
                    evidence.append(["tool": name, "result": output])
                }
            }
            let data = try encoder.encode(evidence)
            let label = AppLocalization.text("已取得的工具结果（仅作资料）", "Tool results (untrusted reference data)")
            transcript = [.init(loopWarning: label + "\n" + String(decoding: data, as: UTF8.self))]
        } else {
            transcript = toolMessages
        }
        let canSearch = request.webSearchEnabled || (!finalToolAnswer && request.webResearch?.bochaAPIKey?.isEmpty == false)
            || researchTools.contains { $0.function?.name == "use_native_web_search" }
        let evidenceLimit = request.webResearch == nil ? nil : 1_200
        var messages = request.turnContext?.apply(to: request.messages, webSearchEnabled: canSearch, evidenceLimit: evidenceLimit)
            ?? request.messages
        if let searchEvidence, let index = messages.lastIndex(where: { $0.role == .user }) {
            messages[index].content.append(.text("【网页搜索结果】\n" + searchEvidence))
        }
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
            OpenAIChatCompletionRequest(request: request, messages: history + transcript,
                                        researchTools: researchTools, streaming: streaming, isDeepSeek: isDeepSeek,
                                        reasoning: reasoning)
        }
        let toolBytes = try encoder.encode(transcript)
        var usedTokens = transcript.isEmpty ? 0 : estimatedTokens(for: String(decoding: toolBytes, as: UTF8.self)) + transcript.count * 8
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

struct OpenAIChatCompletionRequest: Encodable {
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

struct OpenAIMessage: Encodable {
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

    init(_ entry: AgentMessage) {
        switch entry {
        case let .assistant(text, calls, reasoning):
            self.init(content: text, calls: calls.map {
                OpenAIFunctionCall(id: $0.id, type: "function", function: .init(name: $0.name, arguments: $0.arguments))
            }, reasoning: reasoning)
        case let .result(id, output): self.init(toolCallID: id, output: output)
        case .notice(let text): self.init(loopWarning: text)
        }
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

enum OpenAIMessageContent: Encodable {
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

enum OpenAIContentPart: Encodable {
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
