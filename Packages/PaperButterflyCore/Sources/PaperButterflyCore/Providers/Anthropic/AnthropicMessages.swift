import Foundation

public struct AnthropicProviderFactory: LLMProviderFactory {
    public let providerType = ProviderType.anthropic
    private let session: URLSession

    public init(session: URLSession = .shared) {
        self.session = session
    }

    public func makeProvider(
        configuration: ProviderConfiguration,
        credentialProvider: any ProviderCredentialProviding
    ) throws -> any LLMProvider {
        OpenAICompatibleProvider(configuration: configuration, credentialProvider: credentialProvider, session: session)
    }
}

/// Converts the shared chat pipeline's messages and tool transcript at the HTTP boundary.
enum AnthropicMessages {
    static let apiVersion = "2023-06-01"
    static let redirectDelegate = RedirectDelegate()

    // URLSession does not treat x-api-key as an Authorization header on redirects.
    final class RedirectDelegate: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
            completionHandler(nil)
        }
    }

    static func endpoint(_ baseURL: URL, path: String) -> URL {
        let lastComponent = baseURL.path.split(separator: "/").last
        return baseURL.appending(path: lastComponent == "v1" ? path : "v1/" + path)
    }

    static func encode(_ data: Data, defaultMaxTokens: Int) throws -> Data {
        let request = try object(data)
        let tools = (request["tools"] as? [[String: Any]] ?? []).compactMap { tool -> [String: Any]? in
            guard let function = tool["function"] as? [String: Any] else { return nil }
            return ["name": function["name"], "description": function["description"], "input_schema": function["parameters"]]
                .compactMapValues { $0 }
        }
        let history = request["messages"] as? [[String: Any]] ?? []
        let outgoing = tools.isEmpty ? try messagesWithToolEvidence(history) : history
        var system: [[String: Any]] = []
        var messages: [(role: String, content: [[String: Any]])] = []
        for message in outgoing {
            guard let role = message["role"] as? String else { throw ProviderError.invalidResponse }
            var blocks = try contentBlocks(message["content"])
            if role == "system" {
                system += blocks
                continue
            }
            if let id = message["tool_call_id"] as? String {
                blocks = [["type": "tool_result", "tool_use_id": id, "content": message["content"] as? String ?? ""]]
            }
            for call in message["tool_calls"] as? [[String: Any]] ?? [] {
                guard let id = call["id"] as? String, let function = call["function"] as? [String: Any],
                      let name = function["name"] as? String else { throw ProviderError.invalidResponse }
                let arguments = function["arguments"] as? String ?? ""
                // The tool runner already returns an error for invalid arguments. Keep the tool ID so
                // Anthropic can pair that result with the call.
                let input = (try? object(Data(arguments.utf8))) ?? [:]
                blocks.append(["type": "tool_use", "id": id, "name": name, "input": input])
            }
            guard !blocks.isEmpty else { continue }
            let nativeRole = role == "assistant" ? "assistant" : "user"
            if messages.last?.role == nativeRole {
                messages[messages.count - 1].content += blocks
            } else {
                messages.append((nativeRole, blocks))
            }
        }
        var body: [String: Any] = [
            "messages": messages.map { ["role": $0.role, "content": $0.content] },
            "max_tokens": (request["max_tokens"] as? Int).flatMap { $0 > 0 ? $0 : nil } ?? defaultMaxTokens
        ]
        body["model"] = request["model"]
        body["stream"] = request["stream"]
        body["temperature"] = request["temperature"]
        body["thinking"] = request["thinking"]
        body["output_config"] = request["output_config"]
        if !system.isEmpty { body["system"] = system }
        if !tools.isEmpty { body["tools"] = tools }
        return try JSONSerialization.data(withJSONObject: body, options: [.withoutEscapingSlashes])
    }

    private static func messagesWithToolEvidence(_ history: [[String: Any]]) throws -> [[String: Any]] {
        var messages: [[String: Any]] = []
        var calls: [String: [String: Any]] = [:]
        var evidence: [[String: Any]] = []
        for message in history {
            if let toolCalls = message["tool_calls"] as? [[String: Any]], !toolCalls.isEmpty {
                for call in toolCalls {
                    if let id = call["id"] as? String { calls[id] = call["function"] as? [String: Any] }
                }
            } else if let id = message["tool_call_id"] as? String {
                var observation = calls[id] ?? [:]
                observation["result"] = message["content"] as? String ?? ""
                evidence.append(observation)
            } else {
                messages.append(message)
            }
        }
        if !evidence.isEmpty {
            // Some gateways continue an assistant tool turn even after tools are removed.
            let data = try JSONSerialization.data(withJSONObject: evidence, options: [.withoutEscapingSlashes])
            messages.append(["role": "user", "content": "【本轮工具取得的资料】\n" + String(decoding: data, as: UTF8.self)])
        }
        return messages
    }

    private static func contentBlocks(_ value: Any?) throws -> [[String: Any]] {
        if let text = value as? String {
            return text.isEmpty ? [] : [["type": "text", "text": text]]
        }
        return try (value as? [[String: Any]] ?? []).compactMap { part in
            if let text = part["text"] as? String {
                return text.isEmpty ? nil : part
            }
            guard let image = part["image_url"] as? [String: String], let url = image["url"],
                  url.hasPrefix("data:"), let encoding = url.range(of: ";base64,") else {
                throw ProviderError.unsupportedContent("Anthropic 需要可读取的内联图片。")
            }
            return ["type": "image", "source": [
                "type": "base64",
                "media_type": String(url[url.index(url.startIndex, offsetBy: "data:".count)..<encoding.lowerBound]),
                "data": String(url[encoding.upperBound...])
            ]]
        }
    }

    private static func object(_ data: Data) throws -> [String: Any] {
        guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw ProviderError.decoding("Anthropic 需要 JSON 对象。")
        }
        return object
    }

    struct Response {
        private var toolIndices: [Int: Int] = [:]
        private var inputTokens: Int?
        private var outputTokens: Int?

        mutating func translate(_ payload: String) throws -> String? {
            let event = try object(Data(payload.utf8))
            switch event["type"] as? String {
            case "message_start":
                let message = event["message"] as? [String: Any]
                return try chunk(usage: readUsage(message?["usage"]))
            case "content_block_start":
                guard let index = event["index"] as? Int, let block = event["content_block"] as? [String: Any] else { return nil }
                if block["type"] as? String == "tool_use" {
                    let slot = toolIndices[index] ?? toolIndices.count
                    toolIndices[index] = slot
                    return try chunk(delta: ["tool_calls": [try toolCall(block, index: slot, streaming: true)]])
                }
                return try chunk(delta: textDelta(block, textType: "text", thinkingType: "thinking"))
            case "content_block_delta":
                guard let delta = event["delta"] as? [String: Any] else { return nil }
                if delta["type"] as? String == "input_json_delta",
                   let index = event["index"] as? Int, let slot = toolIndices[index],
                   let fragment = delta["partial_json"] as? String {
                    return try chunk(delta: ["tool_calls": [["index": slot, "function": ["arguments": fragment]]]])
                }
                return try chunk(delta: textDelta(delta, textType: "text_delta", thinkingType: "thinking_delta"))
            case "message_delta":
                let delta = event["delta"] as? [String: Any]
                return try chunk(stop: delta?["stop_reason"] as? String, usage: readUsage(event["usage"]))
            case "message":
                let blocks = event["content"] as? [[String: Any]] ?? []
                let text = blocks.compactMap { $0["text"] as? String }.joined()
                let thinking = blocks.compactMap { $0["thinking"] as? String }.joined()
                let calls = try blocks.filter { $0["type"] as? String == "tool_use" }.enumerated()
                    .map { try toolCall($0.element, index: $0.offset, streaming: false) }
                var message: [String: Any] = ["content": text, "reasoning_content": thinking]
                if !calls.isEmpty { message["tool_calls"] = calls }
                return try chunk(delta: message, stop: event["stop_reason"] as? String, usage: readUsage(event["usage"]))
            case "error":
                return payload
            case nil:
                throw ProviderError.decoding("Anthropic 响应缺少事件类型。")
            default:
                return nil
            }
        }

        private func textDelta(_ block: [String: Any], textType: String, thinkingType: String) -> [String: Any] {
            switch block["type"] as? String {
            case textType:
                return ["content": block["text"] as? String ?? ""]
            case thinkingType:
                return ["reasoning_content": block["thinking"] as? String ?? ""]
            default:
                return [:]
            }
        }

        private func toolCall(_ block: [String: Any], index: Int, streaming: Bool) throws -> [String: Any] {
            guard let id = block["id"] as? String, let name = block["name"] as? String else {
                throw ProviderError.decoding("Anthropic 返回了无效的工具请求。")
            }
            let input = block["input"] as? [String: Any] ?? [:]
            let arguments = streaming && input.isEmpty ? "" : String(decoding: try JSONSerialization.data(withJSONObject: input), as: UTF8.self)
            return ["index": index, "id": id, "type": "function", "function": ["name": name, "arguments": arguments]]
        }

        private mutating func readUsage(_ value: Any?) -> [String: Int]? {
            guard let usage = value as? [String: Any] else { return nil }
            if let input = usage["input_tokens"] as? Int {
                inputTokens = input + (usage["cache_creation_input_tokens"] as? Int ?? 0) + (usage["cache_read_input_tokens"] as? Int ?? 0)
            }
            outputTokens = usage["output_tokens"] as? Int ?? outputTokens
            guard let inputTokens, let outputTokens else { return nil }
            return ["prompt_tokens": inputTokens, "completion_tokens": outputTokens]
        }

        private func chunk(delta: [String: Any] = [:], stop: String? = nil, usage: [String: Int]? = nil) throws -> String? {
            guard !delta.isEmpty || stop != nil || usage != nil else { return nil }
            var choice: [String: Any] = ["delta": delta]
            if let stop {
                choice["finish_reason"] = ["end_turn", "stop_sequence"].contains(stop) ? "stop" : stop
            }
            var chunk: [String: Any] = ["choices": [choice]]
            chunk["usage"] = usage
            return String(decoding: try JSONSerialization.data(withJSONObject: chunk), as: UTF8.self)
        }
    }
}
