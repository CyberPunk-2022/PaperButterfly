import Foundation
import SwiftData
import PaperButterflyCore

@Model
final class ProviderProfileEntity {
    @Attribute(.unique) var id: UUID
    var name: String
    var providerTypeRawValue: String
    var baseURLString: String
    var createdAt: Date
    var updatedAt: Date

    init(
        id: UUID = UUID(),
        name: String,
        providerType: ProviderType,
        baseURLString: String,
        createdAt: Date = Date(),
        updatedAt: Date = Date()
    ) {
        self.id = id
        self.name = name
        self.providerTypeRawValue = providerType.rawValue
        self.baseURLString = baseURLString
        self.createdAt = createdAt
        self.updatedAt = updatedAt
    }

    var providerType: ProviderType {
        ProviderType(rawValue: providerTypeRawValue) ?? .openAICompatible
    }

    func domainConfiguration() throws -> ProviderConfiguration {
        guard let baseURL = URL(string: baseURLString),
              let scheme = baseURL.scheme?.lowercased(),
              ["http", "https"].contains(scheme),
              baseURL.host != nil else {
            throw ProviderError.invalidBaseURL
        }

        return ProviderConfiguration(
            id: id,
            name: name,
            providerType: providerType,
            baseURL: baseURL
        )
    }
}

@Model
final class ModelProfileEntity {
    @Attribute(.unique) var id: UUID
    var providerID: UUID
    var displayName: String
    var modelIdentifier: String
    var capabilityRawValue: Int
    var temperature: Double?
    var maximumOutputTokens: Int?
    var contextWindowTokens: Int?
    var isDefault: Bool
    var createdAt: Date
    var updatedAt: Date

    init(
        id: UUID = UUID(),
        providerID: UUID,
        displayName: String,
        modelIdentifier: String,
        capabilities: ModelCapabilities = .textOnly,
        temperature: Double? = nil,
        maximumOutputTokens: Int? = nil,
        contextWindowTokens: Int? = nil,
        isDefault: Bool = false,
        createdAt: Date = Date(),
        updatedAt: Date = Date()
    ) {
        self.id = id
        self.providerID = providerID
        self.displayName = displayName
        self.modelIdentifier = modelIdentifier
        self.capabilityRawValue = capabilities.rawValue
        self.temperature = temperature
        self.maximumOutputTokens = maximumOutputTokens
        self.contextWindowTokens = contextWindowTokens
        self.isDefault = isDefault
        self.createdAt = createdAt
        self.updatedAt = updatedAt
    }

    var capabilities: ModelCapabilities {
        ModelCapabilities(rawValue: capabilityRawValue)
    }

    func domainConfiguration() -> PaperButterflyCore.ModelConfiguration {
        PaperButterflyCore.ModelConfiguration(
            id: id,
            providerConfigurationID: providerID,
            displayName: displayName,
            modelIdentifier: modelIdentifier,
            capabilities: capabilities,
            contextWindowTokens: contextWindowTokens,
            defaultParameters: GenerationParameters(
                temperature: temperature,
                maximumOutputTokens: maximumOutputTokens
            )
        )
    }
}

@Model
final class ConversationEntity {
    @Attribute(.unique) var id: UUID
    var title: String
    var modelProfileID: UUID
    var visionModelProfileID: UUID?
    var systemPrompt: String?
    var characterID: UUID?

    var allowsGenerativeUI: Bool { characterID == nil }
    var createdAt: Date
    var updatedAt: Date

    init(
        id: UUID = UUID(),
        title: String,
        modelProfileID: UUID,
        visionModelProfileID: UUID? = nil,
        systemPrompt: String? = nil,
        characterID: UUID? = nil,
        createdAt: Date = Date(),
        updatedAt: Date = Date()
    ) {
        self.id = id
        self.title = title
        self.modelProfileID = modelProfileID
        self.visionModelProfileID = visionModelProfileID
        self.systemPrompt = systemPrompt
        self.characterID = characterID
        self.createdAt = createdAt
        self.updatedAt = updatedAt
    }
}

@Model
final class CharacterProfileEntity {
    @Attribute(.unique) var id: UUID
    var name: String
    var setting: String
    var greeting: String
    var scene: String
    var behaviorGuidelines: String?
    var storyOutline: String?
    @Attribute(.externalStorage) var avatar: Data?
    @Attribute(.externalStorage) var background: Data?
    var modelProfileID: UUID?
    var visionModelProfileID: UUID?
    var createdAt: Date

    init(name: String, setting: String, greeting: String, scene: String, avatar: Data?, background: Data?,
         modelProfileID: UUID? = nil, visionModelProfileID: UUID? = nil,
         behaviorGuidelines: String? = nil, storyOutline: String? = nil) {
        id = UUID()
        self.name = name
        self.setting = setting
        self.greeting = greeting
        self.scene = scene
        self.behaviorGuidelines = behaviorGuidelines
        self.storyOutline = storyOutline
        self.avatar = avatar
        self.background = background
        self.modelProfileID = modelProfileID
        self.visionModelProfileID = visionModelProfileID
        createdAt = Date()
    }

    var systemPrompt: String { systemPrompt(language: .chinese) }

    func systemPrompt(language: AppLanguage) -> String {
        if language == .english {
            var prompt = """
            Continue a roleplay conversation as “\(name)”. Preserve the character’s voice, profile, and story continuity. Use ordinary text or Markdown.

            Character profile
            \(setting)

            Opening scene
            \(scene)
            """
            if let guidelines = behaviorGuidelines?.trimmingCharacters(in: .whitespacesAndNewlines), !guidelines.isEmpty {
                prompt += "\n\nAI behavior guidelines\n\(guidelines)"
            }
            if let outline = storyOutline?.trimmingCharacters(in: .whitespacesAndNewlines), !outline.isEmpty {
                prompt += "\n\nStory outline (advance gradually in response to the user's actions)\n\(outline)"
            }
            return prompt
        }
        var prompt = """
        你正在与用户进行角色对话。以「\(name)」的身份继续对话，保持角色的语气、设定和故事连续性。使用普通文本或 Markdown。

        角色设定
        \(setting)

        故事开场背景
        \(scene)
        """
        if let guidelines = behaviorGuidelines?.trimmingCharacters(in: .whitespacesAndNewlines), !guidelines.isEmpty {
            prompt += "\n\nAI 行为准则\n\(guidelines)"
        }
        if let outline = storyOutline?.trimmingCharacters(in: .whitespacesAndNewlines), !outline.isEmpty {
            prompt += "\n\n故事发展大纲（结合用户行动逐步推进）\n\(outline)"
        }
        return prompt
    }

    @MainActor
    func savedConversation(in context: ModelContext) throws -> ConversationEntity? {
        try linkedConversations(in: context).first
    }

    @MainActor
    private func linkedConversations(in context: ModelContext) throws -> [ConversationEntity] {
        let profileID = id
        return try context.fetch(FetchDescriptor<ConversationEntity>(
            predicate: #Predicate { $0.characterID == profileID }
        ))
    }

    @MainActor
    func openConversation(modelID: UUID, in context: ModelContext) throws -> ConversationEntity {
        if let conversation = try savedConversation(in: context) {
            if modelProfileID == nil {
                modelProfileID = conversation.modelProfileID
                visionModelProfileID = conversation.visionModelProfileID
            }
            try prepareOpening(for: conversation, in: context)
            if context.hasChanges { try context.save() }
            return conversation
        }

        let conversation = ConversationEntity(
            id: id, title: name, modelProfileID: modelProfileID ?? modelID,
            visionModelProfileID: visionModelProfileID, systemPrompt: systemPrompt, characterID: id
        )
        modelProfileID = conversation.modelProfileID
        context.insert(conversation)
        do {
            try prepareOpening(for: conversation, in: context)
            try context.save()
        } catch {
            context.rollback()
            throw error
        }
        return conversation
    }

    @MainActor
    func updateConversation(_ conversation: ConversationEntity, in context: ModelContext) throws {
        conversation.title = name
        conversation.systemPrompt = systemPrompt
        if let modelProfileID { conversation.modelProfileID = modelProfileID }
        conversation.visionModelProfileID = visionModelProfileID
        try prepareOpening(for: conversation, in: context)
        for other in try linkedConversations(in: context) where other.id != conversation.id {
            try prepareOpening(for: other, in: context)
        }
    }

    @MainActor
    func deleteWithChat(in context: ModelContext) throws {
        let profileID = id
        let conversations = try linkedConversations(in: context)
        let conversationIDs = Set(conversations.map(\.id)).union([profileID])
        do {
            for conversationID in conversationIDs {
                let descriptor = FetchDescriptor<TurnEventEntity>(
                    predicate: #Predicate { $0.conversationID == conversationID }
                )
                try context.fetch(descriptor).forEach(context.delete)
            }
            conversations.forEach(context.delete)
            context.delete(self)
            try context.save()
        } catch {
            context.rollback()
            throw error
        }
        conversationIDs.forEach(ImageAttachmentStore.removeConversationFiles)
    }
}

/// 对话事件流中的一条事件（SwiftData 持久化层）。
/// 会话记录由事件组成。
/// 对齐 Codex ThreadItemPayload 模型。
@Model
final class TurnEventEntity {
    @Attribute(.unique) var id: UUID
    /// 归属的会话 ID
    var conversationID: UUID
    /// 全会话级别单调递增，渲染和回放按此排序
    var seq: Int64
    /// TurnEventKind rawValue
    var kindRawValue: String
    /// 各 kind 对应的 JSON payload
    var payloadJSON: String
    var createdAt: Date

    init(
        id: UUID = UUID(),
        conversationID: UUID,
        seq: Int64,
        kind: TurnEventKind,
        payloadJSON: String,
        createdAt: Date = Date()
    ) {
        self.id = id
        self.conversationID = conversationID
        self.seq = seq
        self.kindRawValue = kind.rawValue
        self.payloadJSON = payloadJSON
        self.createdAt = createdAt
    }

    var kind: TurnEventKind? {
        TurnEventKind(rawValue: kindRawValue)
    }
}

// MARK: - TurnEventEntity helpers

extension TurnEventEntity {
    /// 解码 payload 为具体类型
    func decode<T: Decodable>(_ type: T.Type) -> T? {
        guard let data = payloadJSON.data(using: .utf8) else { return nil }
        return try? JSONDecoder().decode(type, from: data)
    }

    /// 解码 payload 为 TurnEventPayload
    func decodedPayload() -> TurnEventPayload? {
        guard let kind else { return nil }
        switch kind {
        case .userMessage:
            return decode(UserMessagePayload.self).map { .userMessage($0) }
        case .userAttachment:
            return decode(UserAttachmentPayload.self).map { .userAttachment($0) }
        case .agentThinking:
            return decode(ChatActivity.self).map { .agentThinking($0) }
        case .webSearch:
            return decode(ChatActivity.self).map { .webSearch($0) }
        case .pageFetch:
            return decode(ChatActivity.self).map { .pageFetch($0) }
        case .imageSearch:
            return decode(ChatActivity.self).map { .imageSearch($0) }
        case .imageAnalysis:
            return decode(ChatActivity.self).map { .imageAnalysis($0) }
        case .contextTrim:
            return decode(ChatActivity.self).map { .contextTrim($0) }
        case .agentCheckpoint:
            // The transcript is private to the loop, never rendered or sent as chat history.
            return .agentCheckpoint
        case .executionRecord:
            return decode(TurnExecutionRecord.self).map { .executionRecord($0) }
        case .agentMessage:
            return decode(AgentMessagePayload.self).map { .agentMessage($0) }
        case .webImage:
            return decode(ChatWebImage.self).map { .webImage($0) }
        case .createdMedia:
            return decode(CreatedMedia.self).map { .createdMedia($0) }
        case .videoTask:
            return decode(SubmittedVideoTask.self).map { .videoTask($0) }
        case .visionCache:
            return decode(VisionCachePayload.self).map { .visionCache($0) }
        case .generativeReply:
            return decode(GenerativeReply.self).map { .generativeReply($0) }
        case .galleryManifest:
            return decode(GalleryManifest.self).map { .galleryManifest($0) }
        }
    }

    /// 把 TurnEventEntity 转换为内存模型 TurnEvent
    func toTurnEvent() -> TurnEvent? {
        guard let payload = decodedPayload(), let kind else { return nil }
        return TurnEvent(id: id, conversationId: conversationID, seq: seq,
                         kind: kind, payload: payload, createdAt: createdAt)
    }
}

// MARK: - TurnEventEntity factory

extension TurnEventEntity {
    static func make<P: Encodable>(conversationID: UUID, seq: Int64,
                                   kind: TurnEventKind, payload: P) -> TurnEventEntity? {
        guard let data = try? JSONEncoder().encode(payload),
              let json = String(data: data, encoding: .utf8) else { return nil }
        return TurnEventEntity(conversationID: conversationID, seq: seq, kind: kind, payloadJSON: json)
    }
}

// MARK: - PersistedMessageImageAttachment（保留用于附件文件管理）

/// Turn 执行模式，存入 userMessage 事件 payload
enum TurnExecutionMode: String, Codable {
    case direct
}

struct PersistedMessageImageAttachment: Hashable, Codable {
    var id: UUID
    var fileURL: URL
    var mimeType: String
    var visionAnalyses: [VisionAnalysisCacheEntry]

    init(
        id: UUID = UUID(),
        fileURL: URL,
        mimeType: String = "image/jpeg",
        visionAnalyses: [VisionAnalysisCacheEntry] = []
    ) {
        self.id = id
        self.fileURL = fileURL
        self.mimeType = mimeType
        self.visionAnalyses = visionAnalyses
    }

    private enum CodingKeys: String, CodingKey {
        case id
        case fileURL
        case mimeType
        case visionAnalyses
    }

    init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        id = try container.decode(UUID.self, forKey: .id)
        fileURL = try container.decode(URL.self, forKey: .fileURL)
        mimeType = try container.decodeIfPresent(String.self, forKey: .mimeType) ?? "image/jpeg"
        visionAnalyses = try container.decodeIfPresent(
            [VisionAnalysisCacheEntry].self,
            forKey: .visionAnalyses
        ) ?? []
    }

    var resolvedFileURL: URL {
        let fileManager = FileManager.default
        if fileManager.fileExists(atPath: fileURL.path) {
            return fileURL
        }

        let pathComponents = fileURL.pathComponents
        guard let attachmentsIndex = pathComponents.lastIndex(of: "MessageAttachments"),
              let applicationSupportDirectory = try? fileManager.url(
                for: .applicationSupportDirectory,
                in: .userDomainMask,
                appropriateFor: nil,
                create: false
              ) else {
            return fileURL
        }

        return pathComponents[attachmentsIndex...].reduce(applicationSupportDirectory) {
            $0.appendingPathComponent($1)
        }
    }
}

struct VisionAnalysisCacheEntry: Hashable, Codable {
    var modelProfileID: UUID
    var requestFingerprint: String
    var purpose: String?
    var analysis: ImageAnalysis
    var createdAt: Date

    init(
        modelProfileID: UUID,
        requestFingerprint: String,
        purpose: String? = nil,
        analysis: ImageAnalysis,
        createdAt: Date = Date()
    ) {
        self.modelProfileID = modelProfileID
        self.requestFingerprint = requestFingerprint
        self.purpose = purpose
        self.analysis = analysis
        self.createdAt = createdAt
    }
}
