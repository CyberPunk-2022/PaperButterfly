import Foundation

/// One model invocation, never a tool dispatch. A reply may request a batch of tools.
public protocol ModelClient: Sendable {
    func sample(_ step: ModelStep, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply
}

public struct ModelStep: Sendable {
    public var request: ChatRequest
    public var transcript: [AgentMessage] = []
    public var tools: [WebResearchTool] = []
    public var streaming = true
    public var evidence: String?
    public var previousTrim = 0
    public var lookup = false

    // Local help and draft tools must not shorten a normal chat's generation timeout.
    var hasRemoteTools: Bool { tools.contains { $0.function?.name != BundledSkill.toolName && $0.function?.name != CharacterDraft.toolName } }

    public var instructions: [String] {
        let finalToolAnswer = (!transcript.isEmpty || evidence != nil) && tools.isEmpty && !request.webSearchEnabled
        let hasCreationTools = tools.contains { tool in
            tool.function.flatMap { ChatCreationTools.Tool(rawValue: $0.name) } != nil
        }
        let researchInstruction = finalToolAnswer ? WebResearchSession.finalAnswerInstructions
            : (request.webResearch != nil ? WebResearchSession.instructions : nil)
        let progressInstruction = tools.contains { $0.function?.name == "report_progress" }
            ? AppLocalization.prompt("agent.progress", chinese: "需要多步查证、检索后比较分析或长时间处理时，第一步必须先调用 report_progress 简述计划，再继续任务。可与第一批工具同时调用。之后只在有重要发现、遇到阻碍或改变方向时更新，内容要有依据，不重复。已获得资料时直接说明下一步。简单问题直接回答。不要在汇报中写内部推理、草稿或最终答案。用用户的语言。") : nil
        return [researchInstruction, progressInstruction,
                hasCreationTools ? ChatCreationTools.instructions : nil].compactMap { $0 }
    }
}

public struct AgentToolCall: Codable, Sendable, Equatable {
    public var id: String
    public var name: String
    public var arguments: String

    public init(id: String, name: String, arguments: String) {
        self.id = id
        self.name = name
        self.arguments = arguments
    }
}

public enum AgentMessage: Codable, Sendable, Equatable {
    case assistant(text: String, calls: [AgentToolCall], reasoning: String?)
    case result(id: String, output: String)
    case notice(String)
}

public struct ModelReply: Sendable {
    public var text = ""
    public var calls: [AgentToolCall] = []
    public var reasoning = ""
    public var finishReason: String?
    public var usage: TokenUsage?
    public var omitted = 0
    public var malformedToolMarkup = false

    public init(text: String = "", calls: [AgentToolCall] = [], reasoning: String = "",
                finishReason: String? = nil, usage: TokenUsage? = nil, omitted: Int = 0,
                malformedToolMarkup: Bool = false) {
        self.text = text
        self.calls = calls
        self.reasoning = reasoning
        self.finishReason = finishReason
        self.usage = usage
        self.omitted = omitted
        self.malformedToolMarkup = malformedToolMarkup
    }
}

/// Only emitted when the server explicitly rejects a parameter before a usable response.
public enum ModelRejection: Error {
    case streaming, tools, nativeSearch, reasoning
}
