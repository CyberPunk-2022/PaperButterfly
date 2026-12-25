import Foundation

struct OpenAIChatCompletionChunk: Decodable {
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

struct OpenAIChatCompletionResponse: Decodable {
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

struct OpenAIFunctionCall: Codable {
    struct Function: Codable {
        var name: String
        var arguments: String
    }
    var id: String
    var type: String
    var function: Function
}

struct OpenAIFunctionDelta: Decodable {
    struct Function: Decodable {
        var name: String?
        var arguments: String?
    }

    var index: Int?
    var id: String?
    var type: String?
    var function: Function?
}

struct ToolCallDraft {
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
            guard call.function.arguments.utf8.count <= CharacterDraft.argumentLimit(call.function.name) else {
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

struct OpenAIResponseMessage: Decodable {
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

struct OpenAIWebToolStep: Decodable {
    var index: Int?
    var calls: [OpenAIWebToolCall]?
    var reasoningContent: String?

    enum CodingKeys: String, CodingKey {
        case index, calls
        case reasoningContent = "reasoning_content"
    }
}

struct OpenAIWebToolEvent: Decodable {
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

struct OpenAIWebToolCall: Decodable {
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

struct OpenAIWebLink: Decodable {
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

struct OpenAIResponseText: Decodable {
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

struct ParsedStreamEvent {
    var didReceiveText: Bool
    var usage: TokenUsage?
    var didUseWebTools = false
    var finishReason: String?
}

struct OpenAIErrorEnvelope: Decodable {
    var error: APIError

    struct APIError: Decodable {
        var message: String
    }
}
