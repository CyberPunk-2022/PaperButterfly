import Foundation
import Synchronization
import XCTest
@testable import PaperButterflyCore

final class OpenAICompatibleProviderTests: XCTestCase {
    override func tearDown() {
        MockURLProtocol.requestHandler = nil
        super.tearDown()
    }

    func testCharacterToolReturnsOneEditableDraftAndIgnoresSiblingGeneration() async throws {
        let creator = try AppLocalization.$turnLanguage.withValue(.english) { try XCTUnwrap(BundledSkill.characterCreator) }
        let zh = try AppLocalization.$turnLanguage.withValue(.chinese) { try XCTUnwrap(BundledSkill.characterCreator) }
        XCTAssertEqual(Set(zh.topics.keys), CharacterDraft.fields)
        let setting = String(repeating: "雨", count: 850)
        let arguments = #"{"name":"Lin","setting":"\#(setting)","greeting":"Hello"}"#
        XCTAssertNil(CharacterDraft(arguments: #"{"name":"Lin","setting":"owner","greeting":"Hello","avatar":"URL"}"#))
        XCTAssertNil(CharacterDraft(arguments: #"{"name":"Lin","setting":"owner","greeting":" "}"#))
        let tools = ChatCreationTools(imageConfigured: true, videoConfigured: false, allowExecution: true) { _, _ in
            XCTFail("A character draft must never generate media")
            return .generated
        }
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            let functions = try XCTUnwrap(payload["tools"] as? [[String: Any]]).compactMap { $0["function"] as? [String: Any] }
            let tool = try XCTUnwrap(functions.first { $0["name"] as? String == "create_character" })
            let params = try XCTUnwrap(tool["parameters"] as? [String: Any])
            XCTAssertEqual(Set(try XCTUnwrap(params["properties"] as? [String: Any]).keys), CharacterDraft.fields)
            XCTAssertEqual(params["required"] as? [String], CharacterDraft.required)
            let json = String(decoding: try JSONEncoder().encode(arguments), as: UTF8.self)
            return try Self.response(to: request, body: #"""
            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"image","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"portrait\"}"}},{"index":1,"id":"role","type":"function","function":{"name":"create_character","arguments":\#(json)}}]},"finish_reason":"tool_calls"}]}

            data: [DONE]

            """#)
        }
        let events = try await streamEvents(creationTools: tools, characterCreator: creator)
        let drafts = events.compactMap { event -> CharacterDraft? in
            if case .characterDraft(let draft) = event { return draft }
            return nil
        }
        XCTAssertEqual(drafts, [try XCTUnwrap(CharacterDraft(arguments: arguments))])
        XCTAssertEqual(text(from: events), drafts.first?.summary)
    }

    func testOnlyRequestedGuideSectionReachesModelWithoutWebTools() async throws {
        let guide = try AppLocalization.$turnLanguage.withValue(.english) { try XCTUnwrap(BundledSkill.paperButterflyDocs) }
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let turn = requests.withLock { $0 += 1; return $0 }
            XCTAssertGreaterThan(request.timeoutInterval, 90)
            let payload = try Self.requestJSON(request)
            let tools = try XCTUnwrap(payload["tools"] as? [[String: Any]])
            let functions = tools.compactMap { $0["function"] as? [String: Any] }
            XCTAssertEqual(functions.compactMap { $0["name"] as? String }, ["read_skill"])
            let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
            if turn == 1 {
                let raw = String(decoding: try JSONSerialization.data(withJSONObject: payload), as: UTF8.self)
                XCTAssertTrue(raw.contains("paperbutterfly-docs") && raw.contains("cards"))
                XCTAssertFalse(raw.contains("Experimental Features"))
                return try Self.response(to: request, body: #"""
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"doc","type":"function","function":{"name":"read_skill","arguments":"{\"name\":\"paperbutterfly-docs\",\"topic\":\"cards\"}"}}]},"finish_reason":"tool_calls"}]}

                data: [DONE]

                """#)
            }
            XCTAssertEqual(messages.last?["tool_call_id"] as? String, "doc")
            let result = try XCTUnwrap(messages.last?["content"] as? String)
            XCTAssertTrue(result.contains("Settings → Experimental Features → Generative UI"))
            XCTAssertFalse(result.contains("Bocha"))
            return try Self.response(to: request)
        }
        let events = try await streamEvents(appGuide: guide)
        XCTAssertEqual(text(from: events), "ok")
        XCTAssertEqual(requests.withLock { $0 }, 2)
        XCTAssertFalse(events.contains { if case .researchActivity = $0 { true } else { false } })
    }

    func testGuideRejectionFallsBackToOrdinaryChat() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            if requests.withLock({ $0 += 1; return $0 }) == 1 {
                XCTAssertNotNil(payload["tools"])
                return try Self.response(to: request, status: 400, contentType: "application/json",
                                         body: #"{"error":{"message":"tools are not supported"}}"#)
            }
            XCTAssertNil(payload["tools"])
            return try Self.response(to: request)
        }
        let events = try await streamEvents(appGuide: BundledSkill.paperButterflyDocs)
        XCTAssertEqual(requests.withLock { $0 }, 2)
        XCTAssertEqual(text(from: events), "ok")
    }

    func testToolSamplingDoesNotSendLowestReasoningParameters() async throws {
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            XCTAssertNotNil(payload["tools"])
            for field in ["thinking", "reasoning_effort", "output_config", "enable_thinking"] {
                XCTAssertNil(payload[field])
            }
            return try Self.response(to: request)
        }
        let events = try await streamEvents(baseURL: "https://api.openai.com/v1", modelIdentifier: "gpt-5-mini",
            webResearch: WebResearchOptions(question: "Test", bochaAPIKey: "fixture"), reasoningPreference: .lowestSupported)
        XCTAssertEqual(text(from: events), "ok")
    }

    func testOneSampleReturnsToolCallAndUsageWithoutDispatching() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            requests.withLock { $0 += 1 }
            return try Self.response(to: request, body: #"""
            data: {"choices":[{"delta":{"content":"draft","tool_calls":[{"index":0,"id":"a","type":"function","function":{"name":"web_search","arguments":"{\"query\":"}}]}}]}

            data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"price\"}"}}]},"finish_reason":"tool_calls"}]}

            data: {"choices":[],"usage":{"prompt_tokens":100,"completion_tokens":20}}

            data: [DONE]

            """#)
        }
        let config = ProviderConfiguration(name: "Test", providerType: .openAICompatible,
                                           baseURL: URL(string: "https://example.test")!)
        let client = OpenAICompatibleProvider(configuration: config, credentialProvider: StubCredentialProvider(),
                                              session: makeSession())
        let model = ModelConfiguration(providerConfigurationID: config.id, displayName: "Test", modelIdentifier: "test")
        let input = ChatRequest(model: model, messages: [ChatMessage(role: .user, content: [.text("price")])])
        let result = try await client.sample(ModelStep(request: input, tools: [.function("web_search", "search", [:])])) { _ in }
        XCTAssertEqual(requests.withLock { $0 }, 1)
        XCTAssertEqual(result.calls, [AgentToolCall(id: "a", name: "web_search", arguments: #"{"query":"price"}"#)])
        XCTAssertEqual(result.text, "draft")
        XCTAssertEqual(result.finishReason, "tool_calls")
        XCTAssertEqual(result.usage, TokenUsage(inputTokens: 100, outputTokens: 20))
    }

    func testLanguageSelectionChangesTheSystemTextOnTheWire() async throws {
        for language in AppLanguage.allCases {
            MockURLProtocol.requestHandler = { request in
                let payload = try Self.requestJSON(request)
                let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
                let system = try XCTUnwrap(messages.first { $0["role"] as? String == "system" })
                let encoded = String(decoding: try JSONSerialization.data(withJSONObject: system), as: UTF8.self)
                let user = try XCTUnwrap(messages.last { $0["role"] as? String == "user" })
                let userText = String(decoding: try JSONSerialization.data(withJSONObject: user), as: UTF8.self)
                XCTAssertTrue(encoded.contains(language == .english ? "The client supplies" : "由客户端提供"))
                XCTAssertTrue(userText.contains(language == .english ? "[Device time]" : "【设备时间】"))
                XCTAssertTrue(userText.contains("Keep this exact message."))
                return try Self.response(to: request)
            }
            let events = try await AppLocalization.$turnLanguage.withValue(language) {
                try await streamEvents(
                    messages: [ChatMessage(role: .user, content: [.text("Keep this exact message.")])],
                    turnContext: ChatTurnContext()
                )
            }
            XCTAssertFalse(events.isEmpty)
        }
    }

    func testLowestReasoningIsEncodedForTheSelectedEndpointAndModel() async throws {
        let cases: [(host: String, model: String, format: ProviderType, wire: String)] = [
            ("example.com", "claude-opus-5-5", .anthropic, #"{"output_config":{"effort":"low"}}"#),
            ("example.com", "claude-sonnet-5-5", .anthropic, #"{"thinking":{"type":"between_tools"},"output_config":{"effort":"low"}}"#),
            ("example.com", "claude-sonnet-4-6", .anthropic, #"{"thinking":{"type":"disabled"}}"#),
            ("example.com", "claude-opus-5-unknown", .anthropic, "{}"),
            ("example.com", "claude-opus-5-5", .openAICompatible, "{}"),
            ("api.anthropic.com", "claude-opus-5-5", .openAICompatible, "{}"),
            ("api.deepseek.com", "deepseek-flash", .openAICompatible, #"{"thinking":{"type":"disabled"}}"#),
            ("api.openai.com", "gpt-5-mini", .openAICompatible, #"{"reasoning_effort":"minimal"}"#),
            ("api.openai.com", "gpt-5.5", .openAICompatible, #"{"reasoning_effort":"none"}"#),
            ("api.openai.com", "o3", .openAICompatible, #"{"reasoning_effort":"low"}"#),
            ("ark.cn-beijing.volces.com", "doubao-seed-2-1-lite-260915", .openAICompatible, #"{"thinking":{"type":"disabled"}}"#),
            ("open.bigmodel.cn", "glm-5.3-flash", .openAICompatible, #"{"thinking":{"type":"enabled"},"reasoning_effort":"low"}"#),
            ("dashscope.aliyuncs.com", "qwen3.6-plus", .openAICompatible, #"{"enable_thinking":false}"#),
            ("dashscope.aliyuncs.com", "qwen3-235b-a22b-thinking-2507", .openAICompatible, "{}"),
            ("qianfan.baidubce.com", "ernie-5.5-flash-preview", .openAICompatible, #"{"thinking":{"type":"disabled"}}"#),
            ("generativelanguage.googleapis.com", "gemini-3-flash-preview", .openAICompatible, #"{"reasoning_effort":"minimal"}"#),
            ("api.moonshot.ai", "kimi-k2.6", .openAICompatible, #"{"thinking":{"type":"disabled"}}"#),
            ("api.x.ai", "grok-4.7", .openAICompatible, #"{"reasoning_effort":"low"}"#),
            ("api.grok.com", "grok-4.7", .openAICompatible, #"{"reasoning_effort":"low"}"#),
            ("api.minimax.io", "MiniMax-M4", .openAICompatible, #"{"reasoning_effort":"low"}"#),
            ("api.minimax.io", "MiniMax-M4", .anthropic, #"{"output_config":{"effort":"low"}}"#),
        ]
        for (host, model, format, wire) in cases {
            for preference in [ReasoningPreference.providerDefault, .lowestSupported] {
                let expected = preference == .providerDefault ? "{}" : wire
                MockURLProtocol.requestHandler = { request in
                    let body = try Self.requestJSON(request)
                    let fields = body.filter { ["thinking", "reasoning_effort", "output_config", "enable_thinking"].contains($0.key) }
                    XCTAssertEqual(fields as NSDictionary, try JSONSerialization.jsonObject(with: Data(expected.utf8)) as? NSDictionary,
                                   "\(host) \(model) \(preference)")
                    if format == .anthropic {
                        return try Self.response(to: request, contentType: "application/json",
                            body: #"{"type":"message","content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"#)
                    }
                    return try Self.response(to: request)
                }
                let events = try await streamEvents(baseURL: "https://\(host)/v1", modelIdentifier: model,
                                                    providerType: format, reasoningPreference: preference)
                XCTAssertEqual(text(from: events), "ok")
            }
        }
    }

    func testLowestReasoningRetriesOnlyForAnExplicitRejectionBeforeText() async throws {
        let scenarios = [
            (400, #"{"error":{"message":"Unknown parameter: reasoning_effort"}}"#, true),
            (422, #"{"error":{"message":"Invalid temperature"}}"#, false),
            (429, #"{"error":{"message":"Unsupported reasoning_effort"}}"#, false),
            (200, "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\ndata: {\"error\":{\"message\":\"Invalid reasoning_effort\"}}\n\n", false),
        ]
        for (status, reply, retries) in scenarios {
            let count = Mutex(0)
            MockURLProtocol.requestHandler = { request in
                let number = count.withLock { $0 += 1; return $0 }
                let body = try Self.requestJSON(request)
                if number == 1 {
                    XCTAssertEqual(body["reasoning_effort"] as? String, "none")
                    return try Self.response(to: request, status: status, body: reply)
                }
                XCTAssertNil(body["reasoning_effort"])
                return try Self.response(to: request)
            }
            do {
                let events = try await streamEvents(baseURL: "https://api.openai.com/v1", modelIdentifier: "gpt-5.5",
                                                    reasoningPreference: .lowestSupported)
                XCTAssertTrue(retries)
                XCTAssertEqual(text(from: events), "ok")
            } catch {
                XCTAssertFalse(retries, error.localizedDescription)
            }
            XCTAssertEqual(count.withLock { $0 }, retries ? 2 : 1)
        }
    }

    func testStreamsBareJSONChunksWithoutSSEDataPrefix() async throws {
        MockURLProtocol.requestHandler = { request in
            XCTAssertEqual(request.url?.path, "/v1/chat/completions")
            let body = """
            {"id":"chatcmpl-test","choices":[{"delta":{"content":"你","role":"assistant"}}]}
            {"id":"chatcmpl-test","choices":[{"delta":{"content":"好"}}]}
            {"id":"chatcmpl-test","choices":[{"delta":{},"finish_reason":"stop"}]}
            """
            return HTTPURLResponse(
                url: request.url!,
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            ).map { ($0, Data(body.utf8)) }!
        }

        let events = try await streamEvents()

        XCTAssertEqual(text(from: events), "你好")
        XCTAssertTrue(events.contains(.completed(usage: nil, stoppedNormally: true)))
    }

    func testStreamsDataPrefixedChunksWithoutBlankLines() async throws {
        MockURLProtocol.requestHandler = { request in
            let body = """
            data: {"id":"chatcmpl-test","choices":[{"delta":{"content":"你"}}]}
            data: {"id":"chatcmpl-test","choices":[{"delta":{"content":"好"}}]}
            data: [DONE]
            """
            return HTTPURLResponse(
                url: request.url!,
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "text/event-stream"]
            ).map { ($0, Data(body.utf8)) }!
        }

        let events = try await streamEvents()

        XCTAssertEqual(text(from: events), "你好")
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    func testParsesNonStreamingTextChoiceFallback() async throws {
        MockURLProtocol.requestHandler = { request in
            let body = """
            {"id":"cmpl-test","choices":[{"text":"你好"}]}
            """
            return HTTPURLResponse(
                url: request.url!,
                statusCode: 200,
                httpVersion: nil,
                headerFields: ["Content-Type": "application/json"]
            ).map { ($0, Data(body.utf8)) }!
        }

        let events = try await streamEvents()

        XCTAssertEqual(text(from: events), "你好")
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    func testModelDiscoveryReadsContextMetadataAndExcludesArkMedia() async throws {
        MockURLProtocol.requestHandler = { request in
            XCTAssertEqual(request.httpMethod, "GET")
            XCTAssertEqual(request.url?.path, "/api/v3/models")
            let body = #"""
            {"data":[
                {"id":"seed","name":"Doubao","context_window":1048576,"api_supported":{"chat/completions":true}},
                {"id":"image","api_supported":{"images/generations":true}},
                {"id":"compatible","context_window":"unknown","context_length":131072},
                {"id":"unknown","max_output_tokens":4096}
            ]}
            """#
            return try Self.response(to: request, body: body)
        }
        let provider = OpenAICompatibleProvider(
            configuration: ProviderConfiguration(
                name: "Ark", providerType: .openAICompatible,
                baseURL: try XCTUnwrap(URL(string: "https://ark.cn-beijing.volces.com/api/v3"))
            ),
            credentialProvider: StubCredentialProvider(), session: makeSession()
        )
        let models = try await provider.availableModels()
        XCTAssertEqual(models, [
            RemoteModel(id: "compatible", contextWindowTokens: 131_072),
            RemoteModel(id: "seed", displayName: "Doubao", contextWindowTokens: 1_048_576),
            RemoteModel(id: "unknown")
        ])
    }

    func testAnthropicFormatUsesNativeModelsAndMessagesOnCustomHost() async throws {
        MockURLProtocol.requestHandler = { request in
            XCTAssertEqual(request.value(forHTTPHeaderField: "x-api-key"), "secret")
            XCTAssertEqual(request.value(forHTTPHeaderField: "anthropic-version"), "2023-06-01")
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
            if request.httpMethod == "GET" {
                XCTAssertEqual(request.url?.path, "/proxy/v1/models")
                return try Self.response(to: request, contentType: "application/json",
                                         body: #"{"data":[{"id":"claude-test","display_name":"Claude Test"}]}"#)
            }
            XCTAssertEqual(request.url?.path, "/proxy/v1/messages")
            let body = try Self.requestJSON(request)
            XCTAssertEqual(body["model"] as? String, "claude-test")
            XCTAssertEqual(body["max_tokens"] as? Int, 2_048)
            XCTAssertEqual(body["stream"] as? Bool, true)
            XCTAssertEqual((body["system"] as? [[String: String]])?.first?["text"], "角色设定")
            let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
            XCTAssertEqual(messages.compactMap { $0["role"] as? String }, ["user"])
            let content = try XCTUnwrap(messages.first?["content"] as? [[String: Any]])
            XCTAssertEqual(content.first?["text"] as? String, "看这张图片")
            let image = content.last?["source"] as? [String: String]
            XCTAssertEqual(image, ["type": "base64", "media_type": "image/png", "data": "YWJj"])
            return try Self.response(to: request, body: #"""
            event: message_start
            data: {"type":"message_start","message":{"usage":{"input_tokens":7,"output_tokens":0}}}

            event: content_block_delta
            data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"你好"}}

            event: message_delta
            data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":2}}

            event: message_stop
            data: {"type":"message_stop"}
            """#)
        }

        let config = ProviderConfiguration(name: "Custom", providerType: .anthropic,
                                           baseURL: try XCTUnwrap(URL(string: "https://example.com/proxy")))
        let registry = ProviderRegistry(factories: [AnthropicProviderFactory(session: makeSession())])
        let provider = try await registry.makeProvider(configuration: config, credentialProvider: StubCredentialProvider())
        let models = try await provider.availableModels()
        XCTAssertEqual(models, [RemoteModel(id: "claude-test", displayName: "Claude Test")])
        let messages = [
            ChatMessage(role: .system, content: [.text("角色设定")]),
            ChatMessage(role: .user, content: [.text("看这张图片"), .image(.init(
                mimeType: "image/png", fileURL: URL(fileURLWithPath: "/unused.png"), data: Data("abc".utf8)
            ))])
        ]
        let model = ModelConfiguration(providerConfigurationID: config.id, displayName: "Claude", modelIdentifier: "claude-test")
        var events: [ChatStreamEvent] = []
        for try await event in provider.stream(request: ChatRequest(model: model, messages: messages)) {
            events.append(event)
        }
        XCTAssertEqual(text(from: events), "你好")
        XCTAssertTrue(events.contains(.completed(usage: TokenUsage(inputTokens: 7, outputTokens: 2), stoppedNormally: true)))
    }

    func testAnthropicToolFragmentsBecomeNativeToolResultOnNextRequest() async throws {
        let calls = Mutex(0)
        let creation = ChatCreationTools(imageConfigured: true, videoConfigured: false, allowExecution: true) { _, arguments in
            XCTAssertTrue(arguments.contains("山水"))
            return .generated
        }
        MockURLProtocol.requestHandler = { request in
            XCTAssertEqual(request.url?.path, "/v1/messages")
            let body = try Self.requestJSON(request)
            if calls.withLock({ $0 += 1; return $0 }) == 1 {
                let tools = body["tools"] as? [[String: Any]]
                XCTAssertEqual(tools?.first?["name"] as? String, "generate_image")
                XCTAssertNotNil(tools?.first?["input_schema"])
                return try Self.response(to: request, body: #"""
                data: {"type":"content_block_start","index":9,"content_block":{"type":"tool_use","id":"toolu_test","name":"generate_image","input":{}}}

                data: {"type":"content_block_delta","index":9,"delta":{"type":"input_json_delta","partial_json":"{\"prompt\":"}}

                data: {"type":"content_block_delta","index":9,"delta":{"type":"input_json_delta","partial_json":"\"山水\"}"}}

                data: {"type":"message_delta","delta":{"stop_reason":"tool_use"}}
                """#)
            }
            let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
            let assistant = (messages.dropLast().last?["content"] as? [[String: Any]])?.last
            XCTAssertEqual(assistant?["type"] as? String, "tool_use")
            XCTAssertEqual(assistant?["input"] as? [String: String], ["prompt": "山水"])
            let result = (messages.last?["content"] as? [[String: Any]])?.first
            XCTAssertEqual(result?["type"] as? String, "tool_result")
            XCTAssertEqual(result?["tool_use_id"] as? String, "toolu_test")
            return try Self.response(to: request, contentType: "application/json",
                                     body: #"{"type":"message","content":[{"type":"text","text":"完成"}],"stop_reason":"end_turn"}"#)
        }
        let events = try await streamEvents(baseURL: "https://example.com/v1/", providerType: .anthropic, creationTools: creation)
        XCTAssertEqual(calls.withLock { $0 }, 2)
        XCTAssertEqual(text(from: events), "完成")
    }

    func testAnthropicFinalAnswerReceivesToolEvidenceWithoutContinuingToolTurn() async throws {
        let modelRequests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            if request.url?.path == "/v1/web-search" {
                return try Self.response(to: request, contentType: "application/json", body: #"""
                {"code":200,"data":{"webPages":{"value":[{"name":"行情样本","url":"https://source.example.com/market","snippet":"样本价格 512 元/克"}]}}}
                """#)
            }
            XCTAssertEqual(request.url?.path, "/v1/messages")
            let body = try Self.requestJSON(request)
            if modelRequests.withLock({ $0 += 1; return $0 }) == 1 {
                XCTAssertNotNil(body["tools"])
                let calls = (1...3).map { index -> [String: Any] in
                    ["type": "tool_use", "id": "search-\(index)", "name": "web_search", "input": ["query": "行情 \(index)"]]
                }
                let data = try JSONSerialization.data(withJSONObject: ["type": "message", "content": calls, "stop_reason": "tool_use"])
                return try Self.response(to: request, contentType: "application/json", body: String(decoding: data, as: UTF8.self))
            }
            XCTAssertNil(body["tools"])
            let system = (body["system"] as? [[String: String]])?.compactMap { $0["text"] }.joined()
            XCTAssertTrue(system?.contains(WebResearchSession.finalAnswerInstructions) == true)
            XCTAssertTrue(system?.contains("OpenUI") == true)
            let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
            let blocks = try XCTUnwrap(messages.last?["content"] as? [[String: String]])
            XCTAssertEqual(blocks.map { $0["type"] }, ["text", "text"])
            XCTAssertEqual(blocks.first?["text"], "行情走势")
            XCTAssertTrue(blocks.last?["text"]?.contains("source.example.com/market") == true)
            XCTAssertTrue(blocks.last?["text"]?.contains("行情 3") == true)
            return try Self.response(to: request, contentType: "application/json",
                                     body: #"{"type":"message","content":[{"type":"text","text":"根据样本，价格为 512 元/克。"}],"stop_reason":"end_turn"}"#)
        }
        let messages = [ChatMessage(role: .system, content: [.text("可以使用 OpenUI 作答。")]),
                        ChatMessage(role: .user, content: [.text("行情走势")])]
        let events = try await streamEvents(messages: messages, providerType: .anthropic,
                                            webResearch: .init(question: "行情走势", bochaAPIKey: "fixture"))
        XCTAssertEqual(modelRequests.withLock { $0 }, 2)
        XCTAssertEqual(text(from: events), "根据样本，价格为 512 元/克。")
    }

    func testConfiguredContextOverridesTheDefaultInTheOutgoingRequest() async throws {
        let olderText = String(repeating: "earlier ", count: 600)
        let messages = [
            ChatMessage(role: .user, content: [.text(olderText)]),
            ChatMessage(role: .assistant, content: [.text("old reply")]),
            ChatMessage(role: .user, content: [.text("current question")])
        ]
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            let sent = payload["messages"] as? [[String: String]]
            XCTAssertEqual(sent?.compactMap { $0["content"] }, ["current question"])
            return try Self.response(to: request)
        }
        let events = try await streamEvents(messages: messages, contextWindowTokens: 1_024)
        XCTAssertTrue(events.contains(.contextTrimmed(omittedMessages: 2)))
    }

    func testContextTrimmingPreservesSystemAndRecentCompleteTurns() async throws {
        let messages = [
            ChatMessage(role: .system, content: [.text("System directive")]),
            ChatMessage(role: .user, content: [.text(String(repeating: "long text ", count: 9_600))]),
            ChatMessage(role: .assistant, content: [.text("Old response")]),
            ChatMessage(role: .user, content: [.text("Recent question")]),
            ChatMessage(role: .assistant, content: [.text("Recent response")]),
            ChatMessage(role: .user, content: [.text("Current question")])
        ]
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            XCTAssertEqual(payload["stream"] as? Bool, true)
            XCTAssertEqual(payload["messages"] as? [[String: String]], [
                ["role": "system", "content": "System directive"],
                ["role": "user", "content": "Recent question"],
                ["role": "assistant", "content": "Recent response"],
                ["role": "user", "content": "Current question"]
            ])
            return try Self.response(to: request)
        }

        let events = try await streamEvents(messages: messages)
        XCTAssertTrue(events.contains(.contextTrimmed(omittedMessages: 2)))
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    func testFetchesWebPageBodyAndSendsItToCustomModelWithSearchDisabled() async throws {
        let question = "读一下 [文档](https://pages.example.test/guide_(v2))，迁移宽限期是多少？还有 https://pages.example.test/missing。"
        let urls = WebPageReader.links(in: question)
        XCTAssertEqual(urls.map(\.path), ["/guide_(v2)", "/missing"])
        let readableText = "迁移宽限期是四十七天。"
        let filler = "<p>" + String(repeating: "这里是历史背景。", count: 30) + "</p>"
        let earlierSections = String(repeating: filler, count: 26)
        let laterSections = String(repeating: filler, count: 18)
        MockURLProtocol.requestHandler = { request in
            if request.url?.host == "pages.example.test" {
                XCTAssertEqual(request.httpMethod, "GET")
                XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
                if request.url?.path == "/missing" {
                    return try Self.response(to: request, status: 404, contentType: "text/html", body: "missing")
                }
                let html = """
                <html><head><title>读取示例</title></head><body>
                <nav>不属于正文</nav><main><h1>版本简介</h1>
                \(earlierSections)<p>\(readableText)</p>\(laterSections)<p>章末结论。</p>
                <p hidden>不可见</p><script>不可见脚本</script></main>
                </body></html>
                """
                return try Self.response(to: request, contentType: "text/html; charset=utf-8", body: html)
            }
            XCTAssertEqual(request.url?.host, "model.example.test")
            let payload = try Self.requestJSON(request)
            XCTAssertNil(payload["tools"])
            let messages = try XCTUnwrap(payload["messages"] as? [[String: String]])
            let content = try XCTUnwrap(messages.last?["content"])
            XCTAssertFalse(messages.first?["content"]?.contains(ChatWidget.fence) == true)
            XCTAssertTrue(content.contains(question))
            XCTAssertTrue(content.contains(readableText))
            XCTAssertTrue(content.contains("章末结论。"))
            XCTAssertTrue(content.contains("本轮从全文选入"))
            XCTAssertTrue(content.contains("HTTP 404"))
            XCTAssertFalse(content.contains("不属于正文"))
            XCTAssertFalse(content.contains("不可见"))
            return try Self.response(to: request)
        }

        let reader = WebPageReader(session: makeSession())
        var details = ChatResponseDetails()
        var results: [WebPageFetchResult] = []
        for url in urls {
            details.startPageFetch(url)
            XCTAssertEqual(details.runningWebActivity?.page?.url, url)
            let result = try await reader.fetch(url, question: question, pageCount: urls.count)
            details.finishPageFetch(result)
            results.append(result)
        }
        let events = try await streamEvents(
            messages: [ChatMessage(role: .user, content: [.text(question)])],
            baseURL: "https://model.example.test/v1",
            turnContext: ChatTurnContext(fetchedPages: results)
        )
        XCTAssertTrue(events.contains(.completed(usage: nil)))
        XCTAssertFalse(events.contains { if case .contextTrimmed = $0 { true } else { false } })
        XCTAssertFalse(details.usedWebSearch)
        XCTAssertEqual(details.visibleActivities.map(\.state), [.completed, .failed])
        XCTAssertEqual(details.visibleActivities.first?.page?.title, "读取示例")
        XCTAssertTrue(details.visibleActivities.first?.text.contains("本轮从全文选入") == true)
        XCTAssertEqual(try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(details)), details)
    }

    func testProfilePortraitsRequireAttributableImagesFromTheReadPage() async throws {
        let url = try XCTUnwrap(URL(string: "https://pages.example.test/characters/profile.html"))
        MockURLProtocol.requestHandler = { request in
            XCTAssertEqual(request.url, url)
            return try Self.response(to: request, contentType: "text/html; charset=utf-8", body: """
                <html><body><nav><img src="/nav.png" alt="鈴屋什造"></nav><main>
                <h1>鈴屋什造</h1><p>《东京喰种》中的人物。</p>
                <figure><img src="/asset.png"><figcaption>鈴屋什造</figcaption></figure>
                <img src="images/suzuya_02.png" width="400" height="550" alt="">
                <img src="/Izayoi.Sakuya.600.jpg" alt="Izayoi Sakuya">
                <img src="/tracker.png" alt="鈴屋什造" width="1" height="1">
                <img src="/icon.svg" alt="鈴屋什造"><img src="http://other.example.test/portrait.png" alt="鈴屋什造">
                </main></body></html>
                """)
        }
        let page = try await WebPageReader(session: makeSession()).fetch(url)
        XCTAssertEqual(page.images.map(\.url.path), ["/asset.png", "/characters/images/suzuya_02.png", "/Izayoi.Sakuya.600.jpg"])
        XCTAssertTrue(page.images.allSatisfy { $0.sourceURL == url })
        let payload = #"{"version":2,"type":"profile","title":"铃屋什造","summary":"作品中的角色。","rows":[{"label":"作品","value":"东京喰种"}],"portrait":{"query":"Suzuya Juuzou Tokyo Ghoul","aliases":["鈴屋什造","Suzuya Juuzou"]}}"#
        guard case let .profile(profile)? = ChatWidget.decode(payload) else { return XCTFail("Expected a profile") }
        XCTAssertEqual(profile.portraitQuery, "Suzuya Juuzou Tokyo Ghoul")
        XCTAssertEqual(profile.portraits(in: page).map(\.url.path), ["/asset.png", "/characters/images/suzuya_02.png"])
        XCTAssertEqual(profile.portraits(in: page).first?.title, "鈴屋什造")
        XCTAssertFalse(ChatWebImage.allowsAutomaticPortrait(in: "介绍他，不要附上照片"))
        XCTAssertTrue(ChatWebImage.allowsAutomaticPortrait(in: "不用搜索，请看这个网页"))
    }

    func testProfileFindsAnEncodedReferencePageWithoutPortraitMetadata() async throws {
        let payload = #"{"version":2,"type":"profile","title":"铃屋什造","summary":"作品中的角色。","rows":[{"label":"作品","value":"东京喰种"}]}"#
        guard case let .profile(profile)? = ChatWidget.decode(payload) else { return XCTFail("Expected a profile") }
        MockURLProtocol.requestHandler = { request in
            if request.url?.host == "api.bocha.cn" {
                let body = try Self.requestJSON(request)
                XCTAssertEqual(body["query"] as? String, "铃屋什造 百科")
                return try Self.response(to: request, contentType: "application/json", body:
                    #"{"code":200,"data":{"webPages":{"value":[{"url":"https://chars.example.test/%C1%E5%CE%DD%CA%B2%D4%EC","name":"铃屋什造"},{"url":"https://chars.example.test/wrong","name":"不相干的人"}]}}}"#)
            }
            XCTAssertEqual(request.url?.path, "/铃屋什造")
            return try Self.response(to: request, contentType: "text/html; charset=utf-8", body: """
                <html><head><title>铃屋什造 - 角色百科</title>
                <meta property="og:image" content="https://img.example.test/picture.png"></head>
                <body><main><h1>铃屋什造</h1><p>《东京喰种》中的角色。</p>
                <img src="https://img.example.test/picture.png!/fw/280"><img src="/other.png"></main></body></html>
                """)
        }
        let session = makeSession()
        let sources = try await ChatImageSearch.profileSources(profile, bochaAPIKey: "fixture", session: session)
        XCTAssertEqual(sources.map { $0.url.path }, ["/铃屋什造"])
        let page = try await WebPageReader(session: session).fetch(try XCTUnwrap(sources.first?.url))
        let portraits = profile.portraits(in: page)
        XCTAssertEqual(portraits.count, 1)
        XCTAssertEqual(portraits.first?.url, page.leadImageURL)
        XCTAssertNil(profile.portraitQuery)
    }

    func testFetchBoundsEvidenceAndRejectsNonTextResponses() async throws {
        MockURLProtocol.requestHandler = { request in
            if request.url?.path == "/pdf" {
                return try Self.response(to: request, contentType: "application/pdf", body: "%PDF")
            }
            return try Self.response(to: request, contentType: "text/plain; charset=utf-8",
                                     body: String(repeating: "你", count: 2_500))
        }
        let reader = WebPageReader(session: makeSession())
        let urls = WebPageReader.links(in: "https://example.test/long https://example.test/pdf")
        let result = try await reader.fetch(urls[0], pageCount: 3)
        guard case let .read(text, selection) = result.outcome, let selection else {
            return XCTFail("Expected selected passages")
        }
        XCTAssertLessThan(selection.included, selection.total)
        XCTAssertLessThanOrEqual(text.utf8.count, 4_000)
        XCTAssertFalse(text.contains("\u{fffd}"))
        let singlePage = try await reader.fetch(urls[0])
        guard case let .read(fullText, nil) = singlePage.outcome else { return XCTFail("Expected the full text to fit") }
        XCTAssertEqual(fullText, String(repeating: "你", count: 2_500))
        let unsupported = try await reader.fetch(urls[1])
        guard case .failed = unsupported.outcome else { return XCTFail("Expected unsupported content to fail") }
    }

    func testContextTrimmingKeepsAnExplicitlyReferencedImageTurn() async throws {
        let imageMessage = ChatMessage(role: .user, content: [.image(ImageAttachment(
            mimeType: "image/jpeg",
            fileURL: URL(fileURLWithPath: "/referenced.jpg"),
            data: Data([0x61])
        ))])
        let messages = [
            ChatMessage(role: .system, content: [.text("System directive")]),
            imageMessage,
            ChatMessage(role: .assistant, content: [.text("Original image response")]),
            ChatMessage(role: .user, content: [.text(String(repeating: "unrelated ", count: 9_600))]),
            ChatMessage(role: .assistant, content: [.text("Unrelated response")]),
            ChatMessage(role: .user, content: [.text("Look at the first image again")])
        ]
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            let received = try XCTUnwrap(payload["messages"] as? [[String: Any]])
            XCTAssertEqual(received.compactMap { $0["role"] as? String }, ["system", "user", "assistant", "user"])
            let imageParts = try XCTUnwrap(received.dropFirst().first?["content"] as? [[String: Any]])
            let imageURL = imageParts.first?["image_url"] as? [String: String]
            XCTAssertEqual(imageParts.first?["type"] as? String, "image_url")
            XCTAssertEqual(imageURL?["url"], "data:image/jpeg;base64,YQ==")
            XCTAssertEqual(received.compactMap { $0["content"] as? String }, [
                "System directive", "Original image response", "Look at the first image again"
            ])
            return try Self.response(to: request)
        }

        let events = try await streamEvents(messages: messages, requiredMessageIDs: [imageMessage.id])
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    func testOnlyTextAndImageAnalysisEncodeAsStringContent() async throws {
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            let messages = try XCTUnwrap(payload["messages"] as? [[String: String]])
            let content = try XCTUnwrap(messages.first?["content"])
            XCTAssertTrue(content.hasPrefix("Question"))
            XCTAssertTrue(content.contains("Image description"))
            XCTAssertTrue(content.hasSuffix("Follow-up"))
            return try Self.response(to: request)
        }

        _ = try await streamEvents(messages: [
            ChatMessage(role: .user, content: [
                .text("Question"),
                .imageAnalysis(ImageAnalysis(summary: "Image description")),
                .text("Follow-up")
            ])
        ])
    }

    func testOversizedCurrentTextIsRejectedBeforeConnecting() async throws {
        MockURLProtocol.requestHandler = { request in
            XCTFail("Expected current text to be rejected before sending")
            return try Self.response(to: request)
        }

        do {
            _ = try await streamEvents(messages: [
                ChatMessage(role: .user, content: [.text(String(repeating: "long text ", count: 9_600))])
            ])
            XCTFail("Expected the current text to exceed the context limit")
        } catch let error as ProviderError {
            XCTAssertEqual(error, .contextLimitExceeded)
        }
    }

    func testBodyPreflightUsesTheConfiguredEndpointLimit() async throws {
        let genericLimit = 8 * 1024 * 1024
        let imageData = Data(repeating: 0, count: 3 * 1024 * 1024)
        // The Base64 bytes alone fill 8 MiB before the JSON envelope is added.
        let images: [MessageContent] = (1...2).map { index in
            .image(ImageAttachment(
                mimeType: "image/jpeg",
                fileURL: URL(fileURLWithPath: "/photo-\(index).jpg"),
                data: imageData
            ))
        }
        let messages = [ChatMessage(role: .user, content: images)]
        MockURLProtocol.requestHandler = { request in
            XCTFail("Expected the generic endpoint's oversized body to be rejected before sending")
            return try Self.response(to: request)
        }

        do {
            _ = try await streamEvents(messages: messages)
            XCTFail("Expected the JSON body to exceed the generic endpoint limit")
        } catch let error as ProviderError {
            guard case let .requestTooLarge(_, limitBytes, _) = error else {
                return XCTFail("Expected requestTooLarge, received \(error)")
            }
            XCTAssertEqual(limitBytes, genericLimit)
        }

        MockURLProtocol.requestHandler = { request in
            XCTAssertGreaterThan(try Self.requestBody(request).count, genericLimit)
            return try Self.response(to: request)
        }
        let events = try await streamEvents(
            messages: messages,
            baseURL: "https://api.deepseek.com",
            modelIdentifier: "deepseek-flash"
        )
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    func testNonJSON413ReportsOutgoingBodyBytes() async throws {
        let sentBytes = Mutex<Int?>(nil)
        MockURLProtocol.requestHandler = { request in
            let bodyBytes = try Self.requestBody(request).count
            sentBytes.withLock { $0 = bodyBytes }
            return try Self.response(
                to: request,
                status: 413,
                contentType: "text/html",
                body: "<html>Payload Too Large</html>"
            )
        }

        do {
            _ = try await streamEvents()
            XCTFail("Expected the provider to report the gateway's HTTP 413")
        } catch let error as ProviderError {
            guard case let .requestTooLarge(actualBytes, limitBytes, _) = error else {
                return XCTFail("Expected requestTooLarge, received \(error)")
            }
            XCTAssertEqual(actualBytes, try XCTUnwrap(sentBytes.withLock { $0 }))
            XCTAssertNil(limitBytes)
        }
    }

    func testDeepSeekWebSearchStreamsProgressAndCollectsCitations() async throws {
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            XCTAssertEqual(payload["tools"] as? [[String: String]], [["type": "deepseek_web_search"]])
            XCTAssertEqual(payload["thinking"] as? [String: String], ["type": "enabled"])
            let messages = try XCTUnwrap(payload["messages"] as? [[String: String]])
            let instructions = try XCTUnwrap(messages.first?["content"])
            XCTAssertTrue(instructions.contains("优先核对官方公告"))
            XCTAssertTrue(instructions.contains("搜索未执行、失败、无结果或证据不足"))
            XCTAssertEqual(messages.last?["content"], "【设备时间】2026-11-30T00:05:00+08:00，时区 Asia/Shanghai\n\n你好")
            return try Self.response(to: request, body: """
            data: {"choices":[{"delta":{"reasoning_content":"先核实。"}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":0,"call":{"id":"call-1","index":0,"type":"deepseek_web_search","action":{"type":"search","queries":["核实事实"]}}}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":0,"call":{"id":"call-1","index":0,"status":"completed","sources":[{"url":"https://example.org/fact","title":"可信来源"},{"url":"file:///private/secret"}]}}}]}
            data: {"choices":[{"delta":{"content":"核实后的回答。"}}]}
            data: {"choices":[{"delta":{"server_tool_calls":[{"calls":[{"type":"deepseek_web_search","action":{"type":"search","queries":["核实事实","第二个关键词"]},"sources":[{"url":"https://example.org/fact"}]}]}],"annotations":[{"type":"url_citation","url":"https://example.org/fact"},{"type":"url_citation","url_citation":{"url":"https://example.org/second","title":"第二来源"}}]},"finish_reason":"stop"}]}
            data: [DONE]
            """)
        }

        let timestamp = try XCTUnwrap(ISO8601DateFormatter().date(from: "2026-11-29T16:05:00Z"))
        let timeZone = try XCTUnwrap(TimeZone(identifier: "Asia/Shanghai"))
        let events = try await streamEvents(
            baseURL: "https://api.deepseek.com/v1", modelIdentifier: "deepseek-flash", webSearchEnabled: true,
            turnContext: ChatTurnContext(date: timestamp, timeZone: timeZone)
        )
        XCTAssertEqual(text(from: events), "核实后的回答。")
        XCTAssertTrue(events.contains(.reasoningDelta("先核实。")))
        let updates = events.compactMap { event -> ChatWebSearchUpdate? in
            guard case let .webSearch(update) = event else { return nil }
            return update
        }
        XCTAssertEqual(updates.map(\.phase), [.started(id: "0:0"), .finished(id: "0:0"), .summary])
        var details = ChatResponseDetails()
        updates.forEach { details.record($0) }
        XCTAssertEqual(details.searchQueries, ["核实事实", "第二个关键词"])
        XCTAssertEqual(details.sources.map(\.title), ["可信来源", "第二来源"])
        XCTAssertTrue(details.sources.allSatisfy(\.cited))
    }

    func testDeepSeekWithoutSearchDoesNotSendToolsAndStillStreamsThinking() async throws {
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            XCTAssertNil(payload["tools"])
            XCTAssertNil(payload["thinking"])
            let messages = try XCTUnwrap(payload["messages"] as? [[String: String]])
            XCTAssertEqual(messages.compactMap { $0["role"] }, ["system", "system", "user", "assistant", "user"])
            let instructions = try XCTUnwrap(messages.first?["content"])
            XCTAssertFalse(instructions.contains("联网搜索可用"))
            XCTAssertTrue(instructions.contains("明确说明目前无法核实"))
            XCTAssertEqual(messages[1]["content"], "用户设置的系统提示")
            XCTAssertEqual(messages[2]["content"], "上轮提问")
            XCTAssertEqual(messages.last?["content"], "【设备时间】2026-11-29T11:05:00-05:00，时区 America/New_York\n\n这个模型已经发布了吗？")
            return try Self.response(to: request, body: """
            data: {"choices":[{"delta":{"reasoning_content":"思考。"}}]}
            data: {"choices":[{"delta":{"content":"直接回答。"}}]}
            data: [DONE]
            """)
        }
        let timestamp = try XCTUnwrap(ISO8601DateFormatter().date(from: "2026-11-29T16:05:00Z"))
        let timeZone = try XCTUnwrap(TimeZone(identifier: "America/New_York"))
        let events = try await streamEvents(
            messages: [
                ChatMessage(role: .system, content: [.text("用户设置的系统提示")]),
                ChatMessage(role: .user, content: [.text("上轮提问")]),
                ChatMessage(role: .assistant, content: [.text("上轮回答")]),
                ChatMessage(role: .user, content: [.text("这个模型已经发布了吗？")])
            ],
            baseURL: "https://api.deepseek.com",
            modelIdentifier: "deepseek-flash",
            turnContext: ChatTurnContext(date: timestamp, timeZone: timeZone)
        )
        XCTAssertTrue(events.contains(.reasoningDelta("思考。")))
        XCTAssertEqual(text(from: events), "直接回答。")
    }

    func testDeepSeekActivityTimelineKeepsToolStepsInOrderAndSurvivesSaving() async throws {
        MockURLProtocol.requestHandler = { request in
            try Self.response(to: request, body: """
            data: {"choices":[{"delta":{"reasoning_content":"先找资料。"}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"step_reasoning_done","step":0}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":0,"call":{"index":0,"type":"deepseek_web_search","action":{"type":"search","queries":["官方公告"]}}}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":0,"call":{"index":0,"status":"completed","sources":[{"url":"https://example.org/news","title":"公告"}]}}}]}
            data: {"choices":[{"delta":{"reasoning_content":"核对原文。"}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"step_reasoning_done","step":1}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":1,"call":{"index":0,"action":{"type":"open_page","url":"https://example.org/news"}}}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":1,"call":{"index":1,"action":{"type":"find_in_page","url":"https://example.org/news","pattern":"发布日期"}}}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":1,"call":{"index":1,"status":"failed","error":{"code":"unavailable"},"page":{"url":"https://example.org/news"}}}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":1,"call":{"index":0,"status":"completed","page":{"url":"https://example.org/news","title":"公告"}}}}]}
            data: {"choices":[{"delta":{"reasoning_content":"再找备选。"}}]}
            data: {"choices":[{"delta":{},"server_tool_event":{"type":"step_reasoning_done","step":2}}]}
            data: {"choices":[{"delta":{"reasoning_content":"整理答案。"}}]}
            data: {"choices":[{"delta":{"content":"本轮答案。"}}]}
            data: {"choices":[{"delta":{"server_tool_calls":[{"index":2,"reasoning_content":"再找备选。","calls":[{"index":0,"type":"deepseek_web_search","status":"completed","action":{"type":"search","queries":["备用来源"]}}]}]},"finish_reason":"stop"}]}
            data: [DONE]
            """)
        }

        let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash", webSearchEnabled: true)
        var details = ChatResponseDetails()
        for event in events {
            switch event {
            case let .reasoningDelta(text): details.appendReasoning(text)
            case let .reasoningStepCompleted(step): details.completeReasoning(step: step)
            case let .webSearch(update):
                details.record(update)
                if update.phase == .finished(id: "1:1") {
                    XCTAssertEqual(details.runningWebActivity?.kind, .readPage)
                }
            case .textDelta: details.completeReasoning()
            default: break
            }
        }
        details.finishActivities(as: .completed)
        let timeline = details.activityTimeline
        XCTAssertEqual(timeline.map(\.kind), [.thinking, .search, .thinking, .readPage, .findInPage, .thinking, .search, .thinking])
        XCTAssertEqual(details.visibleActivities.map(\.kind), [.search, .readPage, .findInPage, .search])
        XCTAssertEqual(timeline[4].text, "发布日期")
        XCTAssertEqual(timeline[4].state, .failed)
        XCTAssertEqual(timeline[4].errorCode, "unavailable")
        XCTAssertEqual(timeline[6].queries, ["备用来源"])
        XCTAssertEqual(timeline.last?.text, "整理答案。")
        XCTAssertEqual(try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(details)), details)
    }

    func testProviderSummaryKeepsLocalReferenceSearchBeforeImageGeneration() throws {
        let native = ChatActivity(id: "native", kind: .search, state: .completed, step: 0, callOrder: 0)
        let summary = ChatWebSearchUpdate(phase: .summary, queries: [], sources: [], activities: [native])
        var details = ChatResponseDetails()
        details.record(.init(phase: .started(id: native.id), queries: [], sources: [], activities: [native]))
        details.recordResearchActivity(ChatActivity(id: "creation-reference:x", kind: .imageSearch, state: .completed))
        details.recordCreation(.image, state: .running)
        details.record(summary)
        details.recordCreation(.image, state: .failed, error: "HTTP 502")
        details.record(summary)
        let restored = try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(details))
        XCTAssertEqual(restored.visibleActivities.map(\.kind), [.search, .imageSearch, .createImage])
        XCTAssertEqual(restored.visibleActivities.last?.errorCode, "HTTP 502")
    }

    func testLegacyFailedReferenceOnlyHidesTheProvenDuplicateInTheDisplayedHistory() throws {
        func restored(_ error: String) throws -> ChatResponseDetails {
            var details = ChatResponseDetails()
            details.recordCreation(.image, state: .failed, error: error)
            details.recordResearchActivity(ChatActivity(id: "creation-reference:x", kind: .imageSearch, state: .failed, errorCode: error))
            return try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(details))
        }
        let known = try restored("没有找到可核对且能读取的参考图。")
        XCTAssertEqual(known.activityTimeline.count, 2)
        XCTAssertEqual(known.visibleActivities.map(\.kind), [.imageSearch])
        XCTAssertEqual(known.activitySummary, "搜索 1 次")
        let ambiguous = try restored("网络超时")
        XCTAssertEqual(ambiguous.visibleActivities.map(\.kind), [.createImage, .imageSearch])
    }

    func testSavedResponseWithoutTimelineRetainsLegacyReasoningAndSearch() throws {
        let data = Data(#"{"reasoning":"历史思考","webSearchEnabled":true,"usedWebSearch":true,"searchQueries":["历史关键词"],"sources":[]}"#.utf8)
        let details = try JSONDecoder().decode(ChatResponseDetails.self, from: data)
        XCTAssertEqual(details.reasoning, "历史思考")
        XCTAssertEqual(details.searchQueries, ["历史关键词"])
        XCTAssertTrue(details.activityTimeline.isEmpty)
    }

    func testResearchFeedsTwoActualObservationsBackToCustomModel() async throws {
        let url = try XCTUnwrap(URL(string: "https://www.example.test/terms"))
        let page = WebPageFetchResult(requestedURL: url, url: url, title: "条款",
                                      outcome: .read(text: "网页简介。", selection: nil),
                                      documentText: "迁移宽限期是四十七天。\n生效日期是十二月一日。")
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let turn = requests.withLock { $0 += 1; return $0 }
            let payload = try Self.requestJSON(request)
            XCTAssertEqual(payload["stream"] as? Bool, true)
            let tools = try XCTUnwrap(payload["tools"] as? [[String: Any]])
            XCTAssertEqual(tools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }, ["web_fetch", "find_in_page", "report_progress"])
            let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
            if turn > 1 {
                let last = try XCTUnwrap(messages.last)
                XCTAssertEqual(last["role"] as? String, "tool")
                XCTAssertEqual(last["tool_call_id"] as? String, "call-\(turn - 1)")
                XCTAssertTrue((last["content"] as? String)?.contains(turn == 2 ? "四十七天" : "十二月一日") == true)
                XCTAssertEqual(messages[messages.count - 2]["role"] as? String, "assistant")
            }
            let body: String
            switch turn {
            case 1:
                body = #"""
                data: {"choices":[{"delta":{"content":"正在查看。"}}]}
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call-1","type":"function","function":{"name":"find_in_page","arguments":"{\"url\":\"\#(url.absoluteString)\",\"pattern\":"}}]}}]}
                data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"迁移宽限期\"}"}}]}}]}
                data: [DONE]
                """#
            case 2:
                body = """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[{"id":"call-2","type":"function","function":{"name":"find_in_page","arguments":"{\\"url\\":\\"\(url.absoluteString)\\",\\"pattern\\":\\"生效日期\\"}"}}]}}]}
                """
            default:
                body = #"{"choices":[{"message":{"content":"宽限期四十七天，十二月一日生效。"}}]}"#
            }
            return try Self.response(to: request, contentType: "application/json", body: body)
        }
        let events = try await streamEvents(turnContext: ChatTurnContext(fetchedPages: [page]),
                                            webResearch: WebResearchOptions.automatic(question: "查证条款", hasPages: true, bochaAPIKey: nil))
        XCTAssertEqual(requests.withLock { $0 }, 3)
        XCTAssertEqual(text(from: events), "宽限期四十七天，十二月一日生效。")
        XCTAssertTrue(events.contains(.discardDraft))
        var details = ChatResponseDetails()
        for event in events {
            if case let .researchActivity(activity) = event { details.recordResearchActivity(activity) }
        }
        XCTAssertEqual(details.visibleActivities.map(\.state), [.completed, .completed])
        XCTAssertEqual(details.visibleActivities.map(\.kind), [.findInPage, .findInPage])
    }

    private static let twoNativeSearches = #"{"choices":[{"message":{"tool_calls":[{"id":"a","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"first\"}"}},{"id":"b","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"second\"}"}}]},"finish_reason":"tool_calls"}]}"#

    func testNativeRejectionWithoutBochaEndsBatchButTemporaryFailureIsRetryable() async throws {
        for status in [400, 503] {
            let count = Mutex(0)
            MockURLProtocol.requestHandler = { request in
                let payload = try Self.requestJSON(request)
                let index = count.withLock { $0 += 1; return $0 }
                switch index {
                case 1:
                    return try Self.response(to: request, contentType: "application/json", body: Self.twoNativeSearches)
                case 2:
                    XCTAssertEqual((payload["tools"] as? [[String: String]])?.first?["type"], "deepseek_web_search")
                    return try Self.response(to: request, status: status, contentType: "application/json",
                        body: #"{"error":{"message":"deepseek_web_search is not available"}}"#)
                default:
                    XCTAssertNil(payload["tools"])
                    return try Self.response(to: request)
                }
            }
            do {
                let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                                    webSearchEnabled: true, coordinateNativeSearch: true)
                XCTAssertEqual(status, 400)
                XCTAssertEqual(text(from: events), "ok")
            } catch ProviderError.server(503, _) {
                XCTAssertEqual(status, 503)
            }
            XCTAssertEqual(count.withLock { $0 }, status == 400 ? 3 : 2)
        }
    }

    func testNativeRejectionSwitchesPendingBatchAndResumesWithBocha() async throws {
        let requests = Mutex<[String]>([])
        MockURLProtocol.requestHandler = { request in
            let payload = try Self.requestJSON(request)
            if request.url?.host == "api.bocha.cn" {
                let query = try XCTUnwrap(payload["query"] as? String)
                requests.withLock { $0.append(query) }
                return try Self.response(to: request, contentType: "application/json",
                    body: #"{"code":200,"data":{"webPages":{"value":[{"url":"https://example.org/news","name":"news","snippet":"facts"}]}}}"#)
            }
            let tools = try XCTUnwrap(payload["tools"] as? [[String: Any]])
            if tools.first?["type"] as? String == "deepseek_web_search" {
                requests.withLock { $0.append("native") }
                return try Self.response(to: request, status: 400, contentType: "application/json",
                    body: #"{"error":{"message":"deepseek_web_search is not available for this account"}}"#)
            }
            let names = tools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }
            if names.contains("use_native_web_search") {
                requests.withLock { $0.append("start") }
                return try Self.response(to: request, contentType: "application/json", body: Self.twoNativeSearches)
            }
            XCTAssertTrue(names.contains("web_search"))
            let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
            XCTAssertEqual(messages.compactMap { $0["tool_call_id"] as? String }, ["a", "b"])
            requests.withLock { $0.append("done") }
            return try Self.response(to: request)
        }
        let config = ProviderConfiguration(name: "Test", providerType: .openAICompatible,
                                           baseURL: URL(string: "https://api.deepseek.com")!)
        let model = ModelConfiguration(providerConfigurationID: config.id, displayName: "Test", modelIdentifier: "deepseek-flash")
        let provider = OpenAICompatibleProvider(configuration: config, credentialProvider: StubCredentialProvider(), session: makeSession())
        let loop = AgentLoop(client: provider, searchSession: makeSession())
        let saved = Mutex<String?>(nil)
        enum Pause: Error { case restart }
        for restart in [false, true] {
            var request = ChatRequest(model: model, messages: [ChatMessage(role: .user, content: [.text("news")])],
                webSearchEnabled: true, coordinateNativeSearch: true,
                webResearch: WebResearchOptions(question: "news", bochaAPIKey: "fixture", searchFirst: true))
            request.agentCheckpoint = try AgentCheckpoint(answerID: model.id, model: model, provider: config,
                saved: saved.withLock { $0 }, mediaCount: 0) { snapshot in
                let encoded = String(decoding: try JSONEncoder().encode(snapshot), as: UTF8.self)
                saved.withLock { $0 = encoded }
                if !restart && snapshot.state.nativeDisabled { throw Pause.restart }
            }
            do {
                let reply = try await loop.run(request) { _ in }
                XCTAssertTrue(restart)
                XCTAssertEqual(reply.text, "ok")
            } catch Pause.restart { XCTAssertFalse(restart) }
        }
        let snapshot = try JSONDecoder().decode(AgentSnapshot.self, from: Data(XCTUnwrap(saved.withLock { $0 }).utf8))
        XCTAssertEqual(snapshot.state.remaining, 1)
        XCTAssertEqual(requests.withLock { $0 }, ["start", "native", "first", "second", "done"])
    }

    func testExplicitSearchPassesBochaEvidenceToModelsThatRejectTools() async throws {
        let question = "请联网查一下最新条款"
        let source = "https://rules.example.test/latest"
        for native in [false, true] {
            let requests = Mutex<[String]>([])
            MockURLProtocol.requestHandler = { request in
                let payload = try Self.requestJSON(request)
                if request.url?.host == "api.bocha.cn" {
                    requests.withLock { $0.append("bocha") }
                    XCTAssertEqual(payload["query"] as? String, question)
                    XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture-search")
                    let body = #"{"code":200,"data":{"webPages":{"value":[{"url":"\#(source)","name":"新条款","snippet":"版本公告"}]}}}"#
                    return try Self.response(to: request, contentType: "application/json", body: body)
                }
                if (payload["tools"] as? [[String: String]])?.first?["type"] == "deepseek_web_search" {
                    requests.withLock { $0.append("native") }
                    return try Self.response(to: request, status: 400, contentType: "application/json",
                                             body: #"{"error":{"message":"deepseek_web_search is not available for this account"}}"#)
                }
                let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
                let user = try XCTUnwrap(messages.last?["content"] as? String)
                XCTAssertTrue(user.contains("【网页搜索结果】"))
                XCTAssertTrue(user.contains(source))
                XCTAssertTrue(user.contains("版本公告"))
                if payload["tools"] != nil {
                    requests.withLock { $0.append("tool-request") }
                    return try Self.response(to: request, status: 400, contentType: "application/json",
                                             body: #"{"error":{"message":"tools are not supported"}}"#)
                }
                requests.withLock { $0.append("plain-request") }
                XCTAssertTrue((messages.first?["content"] as? String)?.contains(WebResearchSession.finalAnswerInstructions) == true)
                return try Self.response(to: request)
            }
            let events = try await streamEvents(
                messages: [.init(role: .user, content: [.text(question)])],
                baseURL: native ? "https://api.deepseek.com" : "https://example.com/v1",
                modelIdentifier: native ? "deepseek-flash" : "test-model",
                webSearchEnabled: native,
                webResearch: .automatic(question: question, hasPages: false, bochaAPIKey: "fixture-search",
                                        searchFirst: ChatWebTurn(question: question).requestsWebSearch)
            )
            XCTAssertEqual(requests.withLock { $0 }, (native ? ["native"] : []) + ["bocha", "tool-request", "plain-request"])
            var details = ChatResponseDetails()
            for event in events {
                if case let .researchActivity(activity) = event { details.recordResearchActivity(activity) }
            }
            XCTAssertEqual(details.referenceSources.map(\.url.absoluteString), [source])
        }
    }

    func testAutomaticResearchStreamsOrdinaryChatWithoutCallingATool() async throws {
        XCTAssertNil(WebResearchOptions.automatic(question: "你好", hasPages: false, bochaAPIKey: " "))
        let calls = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            calls.withLock { $0 += 1 }
            let outgoing = try Self.requestJSON(request)
            XCTAssertEqual(outgoing["stream"] as? Bool, true)
            XCTAssertNotNil(outgoing["tools"])
            return try Self.response(to: request, body: """
            data: {"choices":[{"delta":{"content":"你好"}}]}
            data: {"choices":[{"delta":{"content":"，请问有什么可以帮你？"}}]}
            data: [DONE]
            """)
        }
        let options = WebResearchOptions.automatic(question: "你好", hasPages: false, bochaAPIKey: "fixture-key")
        let events = try await streamEvents(webResearch: options)
        let deltas = events.compactMap { event -> String? in
            if case let .textDelta(text) = event { return text }
            return nil
        }
        XCTAssertEqual(deltas, ["你好", "，请问有什么可以帮你？"])
        XCTAssertEqual(calls.withLock { $0 }, 1)
        XCTAssertFalse(events.contains(.discardDraft))
        XCTAssertFalse(events.contains { if case .researchActivity = $0 { true } else { false } })
    }

    func testResearchRetriesWithoutToolsWhenCustomInterfaceRejectsThem() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let turn = requests.withLock { $0 += 1; return $0 }
            let payload = try Self.requestJSON(request)
            if turn == 1 {
                XCTAssertNotNil(payload["tools"])
                let encoded = try JSONSerialization.data(withJSONObject: payload)
                XCTAssertNil(encoded.range(of: Data("fixture-search-key".utf8)))
                return try Self.response(to: request, status: 400, contentType: "application/json",
                                         body: #"{"error":{"message":"tools are not supported"}}"#)
            }
            XCTAssertNil(payload["tools"])
            return try Self.response(to: request)
        }
        let events = try await streamEvents(webResearch: WebResearchOptions(question: "查证问题", bochaAPIKey: "fixture-search-key"))
        XCTAssertEqual(requests.withLock { $0 }, 2)
        XCTAssertTrue(events.contains(.completed(usage: nil)))
        XCTAssertFalse(events.contains { if case .researchActivity = $0 { true } else { false } })
    }

    func testAvailableNativeSearchDoesNotRecordSearchWhenModelAnswersDirectly() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            requests.withLock { $0 += 1 }
            let payload = try Self.requestJSON(request)
            XCTAssertEqual(payload["tools"] as? [[String: String]], [["type": "deepseek_web_search"]])
            let messages = try XCTUnwrap(payload["messages"] as? [[String: String]])
            XCTAssertTrue(messages.first?["content"]?.contains("需要核实时效性事实或查证来源时再搜索") == true)
            return try Self.response(to: request)
        }
        let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                            webSearchEnabled: true, turnContext: ChatTurnContext())
        XCTAssertEqual(requests.withLock { $0 }, 1)
        XCTAssertFalse(events.contains { if case .webSearch = $0 { true } else { false } })
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    func testUnavailableNativeSearchRetriesWithAvailableFallbackWithoutSearchActivity() async throws {
        for usesBocha in [false, true] {
            let requests = Mutex(0)
            MockURLProtocol.requestHandler = { request in
                let turn = requests.withLock { $0 += 1; return $0 }
                let payload = try Self.requestJSON(request)
                if turn == 1 {
                    XCTAssertEqual(payload["tools"] as? [[String: String]], [["type": "deepseek_web_search"]])
                    return try Self.response(to: request, status: 400, contentType: "application/json",
                                             body: #"{"error":{"message":"deepseek_web_search is not available for this account"}}"#)
                }
                XCTAssertNil(payload["thinking"])
                if usesBocha {
                    let tools = try XCTUnwrap(payload["tools"] as? [[String: Any]])
                    XCTAssertEqual((tools.first?["function"] as? [String: Any])?["name"] as? String, "web_search")
                } else {
                    XCTAssertNil(payload["tools"])
                }
                return try Self.response(to: request)
            }
            let events = try await streamEvents(
                baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash", webSearchEnabled: true,
                turnContext: ChatTurnContext(), webResearch: usesBocha ? WebResearchOptions(question: "你好", bochaAPIKey: "fixture-key") : nil
            )
            XCTAssertEqual(requests.withLock { $0 }, 2)
            XCTAssertFalse(events.contains {
                switch $0 {
                case .webSearch, .researchActivity: true
                default: false
                }
            })
            XCTAssertTrue(events.contains(.completed(usage: nil)))
        }
    }

    func testAutomaticResearchKeepsToolsWhenOnlyToolStreamingIsUnsupported() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let turn = requests.withLock { $0 += 1; return $0 }
            let payload = try Self.requestJSON(request)
            XCTAssertNotNil(payload["tools"])
            XCTAssertEqual(payload["stream"] as? Bool, turn == 1)
            if turn == 1 {
                return try Self.response(to: request, status: 400, contentType: "application/json",
                                         body: #"{"error":{"message":"Tools are not supported in streaming mode."}}"#)
            }
            return try Self.response(to: request, contentType: "application/json",
                                     body: #"{"choices":[{"message":{"content":"接口支持一次性返回查证结果。"}}]}"#)
        }
        let events = try await streamEvents(webResearch: WebResearchOptions.automatic(
            question: "查证", hasPages: false, bochaAPIKey: "fixture-key"))
        XCTAssertEqual(requests.withLock { $0 }, 2)
        XCTAssertEqual(text(from: events), "接口支持一次性返回查证结果。")
    }

    func testImageCardsResolveOnlyCurrentImageIDsAndKeepVerifiedDescriptions() throws {
        var first = try XCTUnwrap(ChatWebImage(url: "https://photos.example.test/a.jpg", title: "来源 A"))
        first.observation = "水面将远处的山倒映出来。"
        let second = try XCTUnwrap(ChatWebImage(url: "https://photos.example.test/b.jpg", title: "来源 B"))
        let payload = #"{"version":2,"type":"image_cards","title":"外观对比","layout":"comparison","items":[{"image":2,"title":"未知外观"},{"image":1,"title":"有倒影"}],"note":"仅用于构图比较。"}"#
        guard case let .imageCards(cards)? = ChatWidget.decode(payload) else {
            return XCTFail("Expected image cards.")
        }
        let resolved = try XCTUnwrap(cards.resolve(using: [first, second]))
        XCTAssertEqual(resolved.map(\.url), [second.url, first.url])
        XCTAssertEqual(resolved.map(\.title), ["来源 B", "有倒影"])
        XCTAssertEqual(resolved[1].observation, first.observation)
        XCTAssertNil(cards.resolve(using: [first]))
        XCTAssertNil(ChatWidget.decode(payload.replacingOccurrences(of: #""image":2"#, with: #""image":1"#)))
        XCTAssertFalse(ChatWebImage.wantsObservation("只展示图片，不要分析画面"))
        XCTAssertTrue(ChatWebImage.wantsObservation("并排对比并写图注"))
        XCTAssertEqual(first.caption, first.observation)
        let evidence = ImageDisplaySearchResult(images: resolved).modelEvidence
        XCTAssertTrue(evidence.contains(#""observation":"水面将远处的山倒映出来。""#))
        first.observation = #"{"summary":"截断"#
        let restored = try JSONDecoder().decode(ChatWebImage.self, from: JSONEncoder().encode(first))
        XCTAssertNil(restored.caption)
    }

    func testImageSearchReadsSafeUniqueImagesAndKeepsTheirSources() async throws {
        MockURLProtocol.requestHandler = { request in
            XCTAssertEqual(request.url?.host, "api.bocha.cn")
            XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture-key")
            XCTAssertEqual(try Self.requestJSON(request)["query"] as? String, "故宫照片")
            let body = """
            {"code":200,"data":{"images":{"value":[
              {"contentUrl":"https://cdn.example.test/a.jpg","thumbnailUrl":"https://cdn.example.test/a-small.jpg","hostPageUrl":"https://photos.example.test/a","name":"故宫"},
              {"contentUrl":"https://cdn.example.test/a.jpg"},
              {"contentUrl":"https://127.0.0.1/private.jpg"},
              {"contentUrl":"http://cdn.example.test/b.jpg","thumbnailUrl":"https://cdn.example.test/b-small.jpg"}
            ]}}}
            """
            return try Self.response(to: request, contentType: "application/json", body: body)
        }

        let images = try await ChatImageSearch.lookup(query: "故宫照片", bochaAPIKey: "fixture-key", session: makeSession())
        XCTAssertEqual(images.map { $0.url.absoluteString }, ["https://cdn.example.test/a.jpg", "https://cdn.example.test/b-small.jpg"])
        XCTAssertEqual(images[0].thumbnailURL?.absoluteString, "https://cdn.example.test/a-small.jpg")
        XCTAssertEqual(images[0].sourceURL?.absoluteString, "https://photos.example.test/a")

        var details = ChatResponseDetails()
        details.startImageSearch("故宫照片")
        details.finishImageSearch(images)
        let restored = try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(details))
        XCTAssertEqual(restored.displayImages, images)
        XCTAssertEqual(restored.visibleActivities.last?.kind, .imageSearch)
        XCTAssertEqual(restored.visibleActivities.last?.state, .completed)
    }

    func testUntitledImageOnlyInheritsEvidenceFromItsOwnUnambiguousSourcePage() async throws {
        MockURLProtocol.requestHandler = { request in
            let body = """
            {"code":200,"data":{"webPages":{"value":[
              {"url":"https://source.example/p?id=1","name":"铃屋什造 角色资料"},
              {"url":"https://source.example/cast","name":"铃屋什造与其他角色"},
              {"url":"https://source.example/p?id=9","name":"其他角色"}
            ]},"images":{"value":[
              {"contentUrl":"https://cdn.example/a.jpg","hostPageUrl":"https://source.example/p?id=1#art","name":" "},
              {"contentUrl":"https://cdn.example/b.jpg","hostPageUrl":"https://source.example/cast"},
              {"contentUrl":"https://cdn.example/c.jpg","hostPageUrl":"https://source.example/cast"},
              {"contentUrl":"https://cdn.example/d.jpg","hostPageUrl":"https://source.example/p?id=8"},
              {"contentUrl":"https://cdn.example/e.jpg","hostPageUrl":"https://source.example/p?id=9","name":"海报原题"}
            ]}}}
            """
            return try Self.response(to: request, contentType: "application/json", body: body)
        }
        let images = try await ChatImageSearch.lookup(query: "铃屋什造", bochaAPIKey: "fixture", session: makeSession())
        XCTAssertEqual(images.map(\.title), [nil, nil, nil, nil, "海报原题"])
        XCTAssertEqual(images.map(\.sourcePageTitle), ["铃屋什造 角色资料", nil, nil, nil, nil])
    }

    func testImageDisplayRequiresPictureLinksOrAnExplicitImageRequest() {
        let text = "给我找三张滕王阁的照片"
        XCTAssertEqual(ChatWebImage.lookup(in: text)?.query, "滕王阁的照片")
        XCTAssertEqual(ChatWebImage.requestedCount(in: text), 3)
        XCTAssertNil(ChatWebImage.lookup(in: "滕王阁是谁建的？"))
        XCTAssertNil(ChatWebImage.lookup(in: "新版本支持配置图片解析吗？"))
        XCTAssertNil(ChatWebImage.lookup(in: "不要展示图片，给我文字介绍"))
        let links = WebPageReader.links(in: "https://example.test/page https://cdn.example.test/a.png?w=640")
        XCTAssertEqual(ChatWebImage.references(in: links).map { $0.url.absoluteString }, ["https://cdn.example.test/a.png?w=640"])
    }

    func testWebImageEvidenceIdentifiesItsOriginAndNeverAddsAUserImageAttachment() throws {
        let image = try XCTUnwrap(ChatWebImage(url: "https://cdn.example.test/preview.png", title: "瀑布"))
        let user = ChatMessage(role: .user, content: [.text("展示图片并介绍它")])
        for origin in [ChatTurnContext.ImageOrigin.webSearch, .userLink] {
            let messages = ChatTurnContext(displayImages: [image], imageOrigin: origin)
                .apply(to: [user], webSearchEnabled: true)
            let data = messages.last?.content.compactMap { part -> String? in
                if case let .text(text) = part { return text }
                return nil
            }.joined(separator: "\n") ?? ""
            XCTAssertTrue(data.contains("\"origin\":\"\(origin.rawValue)\""))
            XCTAssertFalse(messages.last?.content.contains(where: { if case .image = $0 { true } else { false } }) == true)
        }
    }

    func testResearchOpensOnlySearchResultsAndQueriesTheFetchedBody() async throws {
        let hits = Mutex<[String]>([])
        MockURLProtocol.requestHandler = { request in
            let path = try XCTUnwrap(request.url?.path)
            hits.withLock { $0.append(path) }
            if path == "/v1/web-search" {
                XCTAssertEqual(request.url?.host, "api.bocha.cn")
                XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture-key")
                XCTAssertEqual(try Self.requestJSON(request)["query"] as? String, "最新条款")
                let body = #"{"code":200,"data":{"webPages":{"value":[{"url":"https://rules.example.test/latest","name":"新条款","snippet":"版本公告"},{"url":"http://127.0.0.1/private","name":"内部内容"}]}}}"#
                return try Self.response(to: request, contentType: "application/json", body: body)
            }
            XCTAssertEqual(path, "/latest")
            XCTAssertNil(request.value(forHTTPHeaderField: "Authorization"))
            return try Self.response(to: request, contentType: "text/html", body: "<main>最新条款的校验编号是 QZ-47。</main>")
        }
        let transport = makeSession()
        var session = WebResearchSession(options: .init(question: "查证条款", bochaAPIKey: "fixture-key"), fetchedPages: [],
                                         reader: WebPageReader(session: transport), searchSession: transport)
        var details = ChatResponseDetails()
        let denied = try await session.execute(name: "web_fetch", arguments: #"{"url":"http://127.0.0.1/private"}"#) {
            details.recordResearchActivity($0)
        }
        XCTAssertTrue(denied.contains("请使用本轮"))
        let search = try await session.execute(name: "web_search", arguments: #"{"query":"最新条款"}"#) {
            details.recordResearchActivity($0)
        }
        XCTAssertTrue(search.contains("新条款"))
        XCTAssertFalse(search.contains("127.0.0.1"))
        _ = try await session.execute(name: "web_fetch", arguments: #"{"url":"https://rules.example.test/latest"}"#) {
            details.recordResearchActivity($0)
        }
        let found = try await session.execute(name: "find_in_page", arguments: #"{"url":"https://rules.example.test/latest","pattern":"校验编号"}"#) {
            details.recordResearchActivity($0)
        }
        XCTAssertTrue(found.contains("QZ-47"))
        XCTAssertEqual(hits.withLock { $0 }, ["/v1/web-search", "/latest"])
        XCTAssertEqual(details.visibleActivities.map(\.kind), [.search, .fetchPage, .findInPage])
        XCTAssertEqual(details.sources.first?.title, "新条款")
    }

    func testCreationToolRespectsExecutionPermissionAndReturnsAnObservation() async throws {
        let proposal = "要我把刚才描述的港口画一张图吗？"
        for question in ["好，就按这个来", "好的，先讲背景"] {
            let shouldCreate = question == "好，就按这个来"
            let requests = Mutex(0)
            let executions = Mutex(0)
            let creation = ChatCreationTools(imageConfigured: true, videoConfigured: false,
                                            allowExecution: shouldCreate) { tool, prompt in
                executions.withLock { $0 += 1 }
                XCTAssertEqual(tool, .generateImage)
                XCTAssertEqual(prompt, "Foggy harbor")
                return .generated
            }
            MockURLProtocol.requestHandler = { request in
                let count = requests.withLock { $0 += 1; return $0 }
                let json = try Self.requestJSON(request)
                let tools = try XCTUnwrap(json["tools"] as? [[String: Any]])
                XCTAssertEqual(tools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String }, ["generate_image", "report_progress"])
                if count == 1 {
                    return try Self.response(to: request, body: #"""
                    data: {"choices":[{"message":{"tool_calls":[{"id":"create-1","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"Foggy harbor\"}"}}]}}]}
                    data: [DONE]
                    """#)
                }
                let messages = try XCTUnwrap(json["messages"] as? [[String: Any]])
                XCTAssertEqual(messages.last?["role"] as? String, "tool")
                XCTAssertEqual(messages.last?["tool_call_id"] as? String, "create-1")
                let output = try XCTUnwrap(messages.last?["content"] as? String)
                XCTAssertTrue(output.contains(shouldCreate ? #""status":"generated""# : "请先由用户明确提出创作请求"))
                return try Self.response(to: request)
            }
            let messages = [ChatMessage(role: .user, content: [.text("港口是什么样？")]),
                            ChatMessage(role: .assistant, content: [.text(proposal)]),
                            ChatMessage(role: .user, content: [.text(question)])]
            let events = try await streamEvents(messages: messages, creationTools: creation)
            XCTAssertTrue(events.contains(.completed(usage: nil)))
            XCTAssertEqual(requests.withLock { $0 }, 2)
            XCTAssertEqual(executions.withLock { $0 }, shouldCreate ? 1 : 0)
        }
    }

    func testMediaCanRetryThenStopsRepeatingTheSameToolArguments() async throws {
        let requests = Mutex(0)
        let prompts = Mutex<[String]>([])
        let creation = ChatCreationTools(imageConfigured: true, videoConfigured: false, allowExecution: true) { _, prompt in
            prompts.withLock { $0.append(prompt) }
            return prompt == "第一版" ? .message("参考图未准备好") : .generated
        }
        MockURLProtocol.requestHandler = { request in
            let count = requests.withLock { $0 += 1; return $0 }
            let body = try Self.requestJSON(request)
            let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
            let observations = messages.filter { $0["role"] as? String == "tool" }
            XCTAssertEqual(observations.count, count - 1)
            XCTAssertEqual(observations.map { $0["tool_call_id"] as? String }, (1..<count).map { "create-\($0)" })
            if count == 2 {
                XCTAssertTrue((observations.last?["content"] as? String)?.contains("参考图未准备好") == true)
            }
            if count == 5 {
                XCTAssertEqual(messages.last?["role"] as? String, "user")
                XCTAssertTrue((messages.last?["content"] as? String)?.contains("重复工具调用") == true)
            }
            let instructions = messages.filter { $0["role"] as? String == "system" }
                .compactMap { $0["content"] as? String }.joined(separator: "\n")
            XCTAssertEqual(instructions.contains(WebResearchSession.finalAnswerInstructions), count == 7)
            if count == 7 {
                XCTAssertNil(body["tools"])
                XCTAssertTrue((observations.last?["content"] as? String)?.contains("本批次未执行") == true)
                return try Self.response(to: request)
            }
            XCTAssertNotNil(body["tools"])
            let arguments = count == 1 ? #"{"prompt":"第一版"}"# : count.isMultiple(of: 2)
                ? #"{"prompt":"修订版","variant":"b"}"# : #"{ "variant": "b", "prompt": "修订版" }"#
            let call: [String: Any] = ["id": "create-\(count)", "type": "function",
                                       "function": ["name": "generate_image", "arguments": arguments]]
            let data = try JSONSerialization.data(withJSONObject: ["choices": [["message": ["tool_calls": [call]]]]])
            return try Self.response(to: request, body: "data: \(String(decoding: data, as: UTF8.self))\n\ndata: [DONE]\n")
        }
        let events = try await streamEvents(creationTools: creation)
        XCTAssertEqual(events.filter { $0 == .toolLoopStopped }.count, 1)
        XCTAssertTrue(events.contains(.completed(usage: nil)))
        XCTAssertEqual(prompts.withLock { $0 }, ["第一版", "修订版"])
        XCTAssertEqual(requests.withLock { $0 }, 7)
    }

    func testProgressOnlyLoopStopsWithoutRepeatingOrSpendingActions() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let count = requests.withLock { $0 += 1; return $0 }
            let body = try Self.requestJSON(request)
            if count >= 4 {
                XCTAssertNil(body["tools"])
                return try Self.response(to: request)
            }
            return try Self.response(to: request, contentType: "application/json", body: #"""
            {"choices":[{"message":{"tool_calls":[{"id":"p","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"Check\"}"}}]}}]}
            """#)
        }
        let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                            webSearchEnabled: true, coordinateNativeSearch: true)
        XCTAssertEqual(events.filter { $0 == .progressReport("Check") }.count, 1)
        XCTAssertEqual(events.filter { $0 == .toolLoopStopped }.count, 1)
        XCTAssertEqual(requests.withLock { $0 }, 4)
    }

    func testBrokenDeepSeekCallsAreNeverDisplayedOrReplayedInFinalRequest() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let count = requests.withLock { $0 += 1; return $0 }
            switch count {
            case 1:
                return try Self.response(to: request, contentType: "application/json", body: #"""
                {"choices":[{"message":{"reasoning_content":"private","tool_calls":[{"id":"p","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"Checking\"}"}},{"id":"s","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"price\"}"}}]}}]}
                """#)
            case 2:
                return try Self.response(to: request, contentType: "application/json", body: #"""
                {"choices":[{"message":{"content":"verified result","annotations":[{"type":"url_citation","url":"https://example.org/verified"}]}}]}
                """#)
            case 3:
                return try Self.response(to: request, body: #"""
                data: {"choices":[{"delta":{"content":"<"}}]}
                data: {"choices":[{"delta":{"content":"｜｜DSML｜｜calls>"}}]}
                """#)
            default:
                let body = try Self.requestJSON(request)
                XCTAssertNil(body["tools"])
                let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
                XCTAssertTrue(messages.allSatisfy { $0["tool_calls"] == nil && $0["role"] as? String != "tool" })
                let data = try JSONSerialization.data(withJSONObject: messages)
                let sent = String(decoding: data, as: UTF8.self)
                XCTAssertTrue(sent.contains("verified result"))
                for value in ["Checking", "private", "DSML"] { XCTAssertFalse(sent.contains(value)) }
                return try Self.response(to: request)
            }
        }
        let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                            webSearchEnabled: true, coordinateNativeSearch: true)
        XCTAssertEqual(requests.withLock { $0 }, 4)
        XCTAssertTrue(events.contains(.discardDraft))
        XCTAssertFalse(events.contains { if case .textDelta(let text) = $0 { return text.contains("DSML") || text == "<" }; return false })
    }

    func testNestedSearchKeepsEarlierPagesWhenStepNumbersRestart() async throws {
        let requests = Mutex(0)
        MockURLProtocol.requestHandler = { request in
            let index = requests.withLock { $0 += 1; return $0 }
            switch index {
            case 1:
                return try Self.response(to: request, contentType: "application/json", body: #"""
                {"choices":[{"message":{"tool_calls":[{"id":"a","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"gold\"}"}},{"id":"b","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"rates\"}"}}]}}]}
                """#)
            case 2, 3:
                let query = index == 2 ? "gold" : "rates"
                let urls = (index == 2 ? 1...35 : 35...85).map { #"{"url":"https://example.org/\#($0)"}"# }.joined(separator: ",")
                var body = #"""
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_started","step":0,"call":{"index":0,"action":{"type":"search","queries":["\#(query)"]}}}}]}
                data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":0,"call":{"index":0,"sources":[\#(urls)]}}}]}
                """#
                if index == 2 {
                    for page in 1...7 {
                        body += "\n" + #"data: {"choices":[{"delta":{},"server_tool_event":{"type":"call_completed","step":1,"call":{"index":\#(page),"action":{"type":"open_page"},"page":{"url":"https://example.org/\#(page)"}}}}]}"#
                    }
                }
                body += "\n" + #"data: {"choices":[{"delta":{"server_tool_calls":[{"index":0,"calls":[{"index":0,"action":{"type":"search","queries":["\#(query)"]},"sources":[\#(urls)]}]}]}}]}"# + "\n"
                return try Self.response(to: request, body: body)
            default:
                let payload = try Self.requestJSON(request)
                let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
                XCTAssertEqual(messages.compactMap { $0["tool_call_id"] as? String }, ["a", "b"])
                return try Self.response(to: request)
            }
        }
        let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                            webSearchEnabled: true, coordinateNativeSearch: true)
        var details = ChatResponseDetails()
        let user = TurnEvent(conversationId: UUID(), seq: 1, kind: .userMessage, payload: .userMessage(.init(text: "gold")))
        var counts: [Int] = []
        for case .webSearch(let update) in events {
            details.record(update, includeReasoning: false)
            guard case .search(let group) = TurnView(userEvent: user).processRows(details: details).first else {
                return XCTFail("missing search")
            }
            if counts.last != group.pages.count { counts.append(group.pages.count) }
        }
        XCTAssertEqual(counts, [0, 35, 85])
        XCTAssertEqual(details.visibleActivities.filter { $0.kind == .search }.map(\.queries), [["gold"], ["rates"]])
        XCTAssertEqual(details.visibleActivities.count, 9)
    }

    func testMainChatCanReportBeforeNativeLookupWithoutCreationTools() async throws {
        for language in AppLanguage.allCases {
            let requests = Mutex(0)
            MockURLProtocol.requestHandler = { request in
                let count = requests.withLock { $0 += 1; return $0 }
                let payload = try Self.requestJSON(request)
                let tools = try XCTUnwrap(payload["tools"] as? [[String: Any]])
                let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
                if count == 2 {
                    XCTAssertEqual(tools.map { $0["type"] as? String }, ["deepseek_web_search"])
                    return try Self.response(to: request, contentType: "application/json", body: #"""
                    {"choices":[{"message":{"content":"verified","annotations":[{"type":"url_citation","url":"https://example.org/data"}]}}]}
                    """#)
                }
                let functions = tools.compactMap { $0["function"] as? [String: Any] }
                XCTAssertEqual(functions.compactMap { $0["name"] as? String }, ["use_native_web_search", "report_progress"])
                let system = try XCTUnwrap(messages.first?["content"] as? String)
                XCTAssertTrue(system.contains(language == .english ? "For multi-step research" : "需要多步查证"))
                let description = try XCTUnwrap(functions.last?["description"] as? String)
                XCTAssertTrue(description.contains(language == .english ? "Report a plan" : "向用户汇报计划"))
                if count == 1 {
                    return try Self.response(to: request, body: #"""
                    data: {"choices":[{"delta":{"content":"draft"}}]}
                    data: {"choices":[{"message":{"tool_calls":[{"id":"s","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"price\"}"}},{"id":"r","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"Checking\"}"}},{"id":"s2","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"price\"}"}}]}}]}
                    """#)
                }
                XCTAssertEqual(messages.compactMap { $0["tool_call_id"] as? String }, ["s","r","s2"])
                return try Self.response(to: request)
            }
            let events = try await AppLocalization.$turnLanguage.withValue(language) {
                try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                       webSearchEnabled: true, coordinateNativeSearch: true)
            }
            XCTAssertEqual(requests.withLock { $0 }, 3)
            XCTAssertTrue(events.contains(.discardDraft))
            XCTAssertEqual(events.filter { $0 == .progressReport("Checking") }.count, 1)
        }
    }

    func testNativeSearchReturnsEvidenceBeforeExecutingCreation() async throws {
        let requests = Mutex(0)
        let prompts = Mutex<[String]>([])
        MockURLProtocol.requestHandler = { @Sendable request in
            let count = requests.withLock { $0 += 1; return $0 }
            let payload = try Self.requestJSON(request)
            let messages = try XCTUnwrap(payload["messages"] as? [[String: Any]])
            let tools = try XCTUnwrap(payload["tools"] as? [[String: Any]])
            switch count {
            case 1:
                XCTAssertEqual(tools.compactMap { ($0["function"] as? [String: Any])?["name"] as? String },
                               ["generate_image", "use_native_web_search", "report_progress"])
                return try Self.response(to: request, body: #"""
                data: {"choices":[{"message":{"tool_calls":[{"id":"s","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"Official colors\"}"}},{"id":"premature","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"unknown palette\"}"}}]}}]}
                """#)
            case 2:
                XCTAssertEqual(tools.map { $0["type"] as? String }, ["deepseek_web_search"])
                XCTAssertEqual(messages.last?["content"] as? String, "Official colors")
                return try Self.response(to: request, contentType: "application/json", body: #"""
                {"choices":[{"message":{"content":"Cobalt blue","annotations":[{"type":"url_citation","url":"https://brand.example.test/colors"}]}}]}
                """#)
            case 3:
                let results = messages.filter { $0["role"] as? String == "tool" }
                XCTAssertEqual(results.compactMap { $0["tool_call_id"] as? String }, ["s", "premature"])
                let evidence = try XCTUnwrap(results.first?["content"] as? String)
                let observation = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(evidence.utf8)) as? [String: Any])
                XCTAssertEqual(observation["summary"] as? String, "Cobalt blue")
                XCTAssertEqual(observation["sources"] as? [String], ["https://brand.example.test/colors"])
                XCTAssertEqual(prompts.withLock { $0 }, [])
                return try Self.response(to: request, body: #"""
                data: {"choices":[{"message":{"tool_calls":[{"id":"create","type":"function","function":{"name":"generate_image","arguments":"{\"prompt\":\"Cobalt blue poster\"}"}}]}}]}
                """#)
            default:
                XCTAssertEqual(messages.last?["tool_call_id"] as? String, "create")
                return try Self.response(to: request)
            }
        }
        let creation = ChatCreationTools(imageConfigured: true, videoConfigured: false, allowExecution: true) { _, prompt in
            prompts.withLock { $0.append(prompt) }
            return .generated
        }
        let events = try await streamEvents(baseURL: "https://api.deepseek.com", modelIdentifier: "deepseek-flash",
                                            webSearchEnabled: true, creationTools: creation)
        XCTAssertEqual(requests.withLock { $0 }, 4)
        XCTAssertEqual(prompts.withLock { $0 }, ["Cobalt blue poster"])
        XCTAssertTrue(events.contains { if case .webSearch(let update) = $0 { return !update.sources.isEmpty }; return false })
        XCTAssertFalse(events.contains(.textDelta("Cobalt blue")))
        XCTAssertTrue(events.contains(.completed(usage: nil)))
    }

    private func streamEvents(
        messages: [ChatMessage] = [ChatMessage(role: .user, content: [.text("你好")])],
        baseURL: String = "https://example.com/v1",
        modelIdentifier: String = "test-model",
        contextWindowTokens: Int? = nil,
        providerType: ProviderType = .openAICompatible,
        requiredMessageIDs: Set<UUID> = [],
        webSearchEnabled: Bool = false,
        coordinateNativeSearch: Bool = false,
        turnContext: ChatTurnContext? = nil,
        webResearch: WebResearchOptions? = nil,
        creationTools: ChatCreationTools? = nil,
        reasoningPreference: ReasoningPreference = .providerDefault,
        appGuide: BundledSkill? = nil,
        characterCreator: BundledSkill? = nil
    ) async throws -> [ChatStreamEvent] {
        let providerID = UUID()
        let provider = OpenAICompatibleProvider(
            configuration: ProviderConfiguration(
                id: providerID,
                name: "Test",
                providerType: providerType,
                baseURL: try XCTUnwrap(URL(string: baseURL))
            ),
            credentialProvider: StubCredentialProvider(),
            session: makeSession()
        )
        var request = ChatRequest(
            model: ModelConfiguration(
                providerConfigurationID: providerID,
                displayName: "Test Model",
                modelIdentifier: modelIdentifier,
                contextWindowTokens: contextWindowTokens
            ),
            messages: messages,
            requiredMessageIDs: requiredMessageIDs,
            webSearchEnabled: webSearchEnabled,
            coordinateNativeSearch: coordinateNativeSearch,
            turnContext: turnContext,
            webResearch: webResearch,
            creationTools: creationTools,
            reasoningPreference: reasoningPreference
        )

        request.appGuide = appGuide
        request.characterCreator = characterCreator
        var events: [ChatStreamEvent] = []
        let agent = AgentLoop(client: provider, searchSession: makeSession())
        for try await event in agent.stream(request: request) {
            events.append(event)
        }
        return events
    }

    private func text(from events: [ChatStreamEvent]) -> String {
        events.reduce(into: "") { result, event in
            switch event {
            case let .textDelta(delta): result += delta
            case .discardDraft: result = ""
            default: break
            }
        }
    }

    private func makeSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MockURLProtocol.self]
        return URLSession(configuration: configuration)
    }

    private static func requestJSON(_ request: URLRequest) throws -> [String: Any] {
        try XCTUnwrap(JSONSerialization.jsonObject(with: requestBody(request)) as? [String: Any])
    }

    private static func requestBody(_ request: URLRequest) throws -> Data {
        if let body = request.httpBody {
            return body
        }

        let stream = try XCTUnwrap(request.httpBodyStream)
        stream.open()
        defer { stream.close() }

        var data = Data()
        let bufferSize = 64 * 1024
        var buffer = [UInt8](repeating: 0, count: bufferSize)
        while true {
            let count = stream.read(&buffer, maxLength: bufferSize)
            if count == 0 {
                return data
            }
            if count < 0 {
                throw stream.streamError ?? URLError(.cannotDecodeContentData)
            }
            data.append(contentsOf: buffer.prefix(count))
        }
    }

    private static func response(
        to request: URLRequest,
        status: Int = 200,
        contentType: String = "text/event-stream",
        body: String = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n"
    ) throws -> (HTTPURLResponse, Data) {
        let response = try XCTUnwrap(HTTPURLResponse(
            url: try XCTUnwrap(request.url),
            statusCode: status,
            httpVersion: nil,
            headerFields: ["Content-Type": contentType]
        ))
        return (response, Data(body.utf8))
    }
}

private struct StubCredentialProvider: ProviderCredentialProviding {
    func apiKey(for providerID: UUID) async throws -> String? {
        "secret"
    }
}

private final class MockURLProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var requestHandler: ((URLRequest) throws -> (HTTPURLResponse, Data))?

    override class func canInit(with request: URLRequest) -> Bool {
        true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        guard let requestHandler = Self.requestHandler else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }

        do {
            let (response, data) = try requestHandler(request)
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}
