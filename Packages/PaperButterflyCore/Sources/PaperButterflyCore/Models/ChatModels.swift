import Foundation

public enum ChatRole: String, Codable, Sendable {
    case system
    case user
    case assistant
    case tool
}

public struct ChatMessage: Hashable, Codable, Sendable, Identifiable {
    public let id: UUID
    public var role: ChatRole
    public var content: [MessageContent]
    public var createdAt: Date

    public init(
        id: UUID = UUID(),
        role: ChatRole,
        content: [MessageContent],
        createdAt: Date = Date()
    ) {
        self.id = id
        self.role = role
        self.content = content
        self.createdAt = createdAt
    }
}

public enum MessageContent: Hashable, Codable, Sendable {
    case text(String)
    case image(ImageAttachment)
    case imageAnalysis(ImageAnalysis)
}

public struct ImageAttachment: Hashable, Codable, Sendable, Identifiable {
    public let id: UUID
    public var mimeType: String
    public var fileURL: URL
    public var data: Data?

    public init(
        id: UUID = UUID(),
        mimeType: String,
        fileURL: URL,
        data: Data? = nil
    ) {
        self.id = id
        self.mimeType = mimeType
        self.fileURL = fileURL
        self.data = data
    }
}

public struct ImageAnalysis: Hashable, Codable, Sendable {
    public var summary: String
    public var visibleText: [String]
    public var relevantDetails: [String]
    public var uncertainties: [String]
    /// 视觉校验的相关性判断。nil 表示无法判断或缺少校验结果。
    public var relevant: Bool?

    public init(
        summary: String,
        visibleText: [String] = [],
        relevantDetails: [String] = [],
        uncertainties: [String] = [],
        relevant: Bool? = nil
    ) {
        self.summary = summary
        self.visibleText = visibleText
        self.relevantDetails = relevantDetails
        self.uncertainties = uncertainties
        self.relevant = relevant
    }
}

public enum ReasoningPreference: Sendable {
    case providerDefault
    case lowestSupported
}

public struct ChatRequest: Sendable {
    public var model: ModelConfiguration
    public var messages: [ChatMessage]
    public var parameters: GenerationParameters
    /// Identifies historical turns that must survive context trimming.
    public var requiredMessageIDs: Set<UUID>
    public var webSearchEnabled: Bool
    /// Main chat may coordinate native search via a function call. Nested lookups stay native-only.
    public var coordinateNativeSearch: Bool
    public var turnContext: ChatTurnContext?
    public var webResearch: WebResearchOptions?
    public var creationTools: ChatCreationTools?
    public var appGuide: BundledSkill?
    public var characterCreator: BundledSkill?
    /// Local only. Never encoded into a model request.
    public var agentCheckpoint: AgentCheckpoint?
    public var disableThinking: Bool
    public var reasoningPreference: ReasoningPreference

    public init(
        model: ModelConfiguration,
        messages: [ChatMessage],
        parameters: GenerationParameters? = nil,
        requiredMessageIDs: Set<UUID> = [],
        webSearchEnabled: Bool = false,
        coordinateNativeSearch: Bool = false,
        turnContext: ChatTurnContext? = nil,
        webResearch: WebResearchOptions? = nil,
        creationTools: ChatCreationTools? = nil,
        disableThinking: Bool = false,
        reasoningPreference: ReasoningPreference = .providerDefault
    ) {
        self.model = model
        self.messages = messages
        self.parameters = parameters ?? model.defaultParameters
        self.requiredMessageIDs = requiredMessageIDs
        self.webSearchEnabled = webSearchEnabled
        self.coordinateNativeSearch = coordinateNativeSearch
        self.turnContext = turnContext
        self.webResearch = webResearch
        self.creationTools = creationTools
        self.disableThinking = disableThinking
        self.reasoningPreference = reasoningPreference
    }
}

public enum ChatStreamEvent: Sendable, Equatable {
    case status(String)
    case contextTrimmed(omittedMessages: Int)
    case toolLoopStopped
    case reasoningDelta(String)
    case reasoningStepCompleted(Int)
    case webSearch(ChatWebSearchUpdate)
    case researchActivity(ChatActivity)
    case discardDraft
    case textDelta(String)
    case completed(usage: TokenUsage?, stoppedNormally: Bool = false)
    /// 模型调用 `report_progress` 工具时发出。客户端写入一条进度消息后继续循环。
    case progressReport(String)
    case characterDraft(CharacterDraft)
}

public struct TokenUsage: Sendable, Equatable {
    public var inputTokens: Int
    public var outputTokens: Int

    public init(inputTokens: Int, outputTokens: Int) {
        self.inputTokens = inputTokens
        self.outputTokens = outputTokens
    }
}
