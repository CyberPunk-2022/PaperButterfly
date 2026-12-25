import Foundation

/// Wire parameters for the lowest reasoning mode supported by a model at this endpoint.
struct ReasoningOptions {
    enum Thinking: String, Encodable {
        case disabled, enabled
        case betweenTools = "between_tools"

        func encode(to encoder: Encoder) throws {
            var container = encoder.container(keyedBy: CodingKeys.self)
            try container.encode(rawValue, forKey: .type)
        }

        private enum CodingKeys: String, CodingKey { case type }
    }

    struct OutputConfig: Encodable {
        let effort: String
    }

    var thinking: Thinking? = nil
    var reasoningEffort: String? = nil
    var outputConfig: OutputConfig? = nil
    var enableThinking: Bool? = nil

    static func resolve(_ request: ChatRequest, baseURL: URL, isAnthropic: Bool) -> Self {
        guard request.reasoningPreference == .lowestSupported else { return Self() }
        let model = request.model.modelIdentifier.lowercased()
        let host = baseURL.host?.lowercased()
        let isOfficialMiniMax = host == "api.minimax.io" || host == "api.minimaxi.com"
        func matches(_ families: String...) -> Bool {
            families.contains { model == $0 || model.hasPrefix($0 + "-") }
        }
        let claudeCanDisableThinking = matches("claude-haiku-5-5", "claude-opus-4", "claude-sonnet-4", "claude-haiku-4")
            || ["claude-opus-5", "claude-sonnet-5"].contains { family in
                model == family || (model.hasPrefix(family + "-") && model.dropFirst(family.count + 1).count == 8
                                    && model.suffix(8).allSatisfy(\.isNumber))
            }

        // Native Messages remains the selected protocol on custom gateways.
        if isAnthropic {
            if isOfficialMiniMax {
                if matches("minimax-m4", "minimax-m3.1-flash") { return Self(outputConfig: OutputConfig(effort: "low")) }
                if matches("minimax-m3") { return Self(thinking: .disabled) }
            }
            if matches("claude-opus-5-5", "claude-fable-5", "claude-mythos-5", "claude-mythos-preview") {
                return Self(outputConfig: OutputConfig(effort: "low"))
            }
            if matches("claude-sonnet-5-5") {
                return Self(thinking: .betweenTools, outputConfig: OutputConfig(effort: "low"))
            }
            if claudeCanDisableThinking { return Self(thinking: .disabled) }
            if host == "api.deepseek.com" { return Self(thinking: .disabled) }
            return Self()
        }

        switch host {
        case "api.deepseek.com":
            return Self(thinking: .disabled)
        case "api.anthropic.com":
            // The OpenAI compatibility endpoint documents the thinking extension.
            if matches("claude-sonnet-5-5") { return Self(thinking: .betweenTools) }
            if claudeCanDisableThinking { return Self(thinking: .disabled) }
        case "api.openai.com":
            guard !model.contains("-chat"), !model.hasSuffix("-pro") else { return Self() }
            if matches("gpt-5.1", "gpt-5.2", "gpt-5.4", "gpt-5.5", "gpt-5.6", "gpt-6.1-terra", "gpt-6-luna") {
                return Self(reasoningEffort: "none")
            }
            if matches("gpt-5", "gpt-5-mini", "gpt-5-nano") { return Self(reasoningEffort: "minimal") }
            if matches("o1", "o3", "o4-mini", "gpt-6-astra", "gpt-6.1-sol", "gpt-6.2") {
                return Self(reasoningEffort: "low")
            }
        case "open.bigmodel.cn", "api.z.ai":
            if matches("glm-5.3", "glm-5.4") { return Self(thinking: .enabled, reasoningEffort: "low") }
            if matches("glm-4.5", "glm-4.6", "glm-4.7", "glm-5", "glm-5.1", "glm-5.2") {
                return Self(thinking: .disabled)
            }
        case "ark.cn-beijing.volces.com":
            if matches("doubao-seed-1-6", "doubao-seed-1-8", "doubao-seed-2-0", "doubao-seed-2-1") {
                return Self(thinking: .disabled)
            }
        case "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com", "dashscope-us.aliyuncs.com":
            if isHybridQwen(model) || matches("deepseek-v4-pro") { return Self(enableThinking: false) }
        case "qianfan.baidubce.com":
            if matches("ernie-5.5-flash-preview", "ernie-light-dt-1.0",
                       "deepseek-v4-pro", "deepseek-v4.1-flash", "deepseek-v4-flash-0731",
                       "glm-5", "glm-5.1", "glm-5.2") {
                return Self(thinking: .disabled)
            }
            if isHybridQwen(model), model.hasPrefix("qwen3-") { return Self(enableThinking: false) }
        case "generativelanguage.googleapis.com":
            if matches("gemini-2.5-flash") { return Self(reasoningEffort: "none") }
            if matches("gemini-3-flash", "gemini-3.1-flash-lite") { return Self(reasoningEffort: "minimal") }
            if matches("gemini-2.5-pro", "gemini-3-pro", "gemini-3.1-pro", "gemini-3.8-flash", "gemini-4") {
                return Self(reasoningEffort: "low")
            }
        case "api.moonshot.cn", "api.moonshot.ai":
            if matches("kimi-k2.5", "kimi-k2.6") { return Self(thinking: .disabled) }
        case "api.x.ai", "api.grok.com":
            if matches("grok-4.3") { return Self(reasoningEffort: "none") }
            if matches("grok-4.5", "grok-4.6", "grok-4.7") { return Self(reasoningEffort: "low") }
        case "api.minimax.io", "api.minimaxi.com":
            if matches("minimax-m4", "minimax-m3.1-flash") { return Self(reasoningEffort: "low") }
            if matches("minimax-m3") { return Self(thinking: .disabled) }
        default: break
        }
        return Self()
    }

    private static func isHybridQwen(_ model: String) -> Bool {
        guard !model.contains("-thinking"), !model.contains("-instruct") else { return false }
        return ["qwen4-max", "qwen4-35b-a3b", "qwen3.8-", "qwen3.7-", "qwen3.6-", "qwen3.5-",
                "qwen3-235b-a22b", "qwen3-32b", "qwen3-30b-a3b", "qwen3-14b",
                "qwen3-8b", "qwen3-4b", "qwen-plus-2025-04-28"].contains {
            $0.hasSuffix("-") ? model.hasPrefix($0) : model == $0 || model.hasPrefix($0 + "-")
        }
    }

    func isRejected(status: Int, detail: String?) -> Bool {
        guard [200, 400, 422].contains(status), let detail = detail?.lowercased() else { return false }
        let words = detail.split { !$0.isLetter && !$0.isNumber && $0 != "_" }
        let rejectedField = (thinking != nil && words.contains("thinking"))
            || (reasoningEffort != nil && words.contains("reasoning_effort"))
            || (outputConfig != nil && (words.contains("output_config") || words.contains("effort")))
            || (enableThinking != nil && words.contains("enable_thinking"))
        return rejectedField && ["unsupported", "not support", "unknown", "unrecognized", "unexpected",
                                 "not allowed", "not permitted", "invalid", "extra inputs", "extra_forbidden",
                                 "cannot be disabled", "不支持", "无效", "未知", "不允许"].contains {
            detail.contains($0)
        }
    }
}
