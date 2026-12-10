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
        let profileID = id
        return try context.fetch(FetchDescriptor<ConversationEntity>(
            predicate: #Predicate { $0.characterID == profileID }
        )).first
    }

    @MainActor
    func openConversation(modelID: UUID, in context: ModelContext) throws -> ConversationEntity {
        if let conversation = try savedConversation(in: context) {
            if modelProfileID == nil {
                modelProfileID = conversation.modelProfileID
                visionModelProfileID = conversation.visionModelProfileID
            }
            do {
                try removeLegacyScene(from: conversation, in: context)
                if context.hasChanges { try context.save() }
            } catch {
                context.rollback()
                throw error
            }
            return conversation
        }

        let conversation = ConversationEntity(
            id: id, title: name, modelProfileID: modelProfileID ?? modelID,
            visionModelProfileID: visionModelProfileID, systemPrompt: systemPrompt, characterID: id
        )
        modelProfileID = conversation.modelProfileID
        let opening = MessageEntity(conversationID: id, role: .assistant, text: greeting)
        context.insert(conversation)
        context.insert(opening)
        do {
            try context.save()
        } catch {
            context.rollback()
            throw error
        }
        return conversation
    }

    @MainActor
    func removeLegacyScene(from conversation: ConversationEntity, in context: ModelContext) throws {
        guard !scene.isEmpty else { return }
        let quotedScene = scene.components(separatedBy: .newlines).map { "> " + $0 }.joined(separator: "\n")
        let conversationID = conversation.id
        let legacyOpening = quotedScene + "\n\n" + greeting
        var descriptor = FetchDescriptor<MessageEntity>(
            predicate: #Predicate { $0.conversationID == conversationID },
            sortBy: [SortDescriptor(\.createdAt)]
        )
        descriptor.fetchLimit = 1
        if let opening = try context.fetch(descriptor).first, opening.role == .assistant,
           opening.status == .completed, opening.clientRequestID == nil, opening.text == legacyOpening {
            opening.text = greeting
        }
    }

    @MainActor
    func updateConversation(_ conversation: ConversationEntity, in context: ModelContext) throws {
        conversation.title = name
        conversation.systemPrompt = systemPrompt
        if let modelProfileID { conversation.modelProfileID = modelProfileID }
        conversation.visionModelProfileID = visionModelProfileID

        let conversationID = conversation.id
        var descriptor = FetchDescriptor<MessageEntity>(
            predicate: #Predicate { $0.conversationID == conversationID }
        )
        descriptor.fetchLimit = 2
        let messages = try context.fetch(descriptor)
        if messages.count == 1, let opening = messages.first,
           opening.role == .assistant, opening.status == .completed, opening.clientRequestID == nil {
            opening.text = greeting
        }
    }

    @MainActor
    func deleteWithChat(in context: ModelContext) throws {
        let profileID = id
        let conversations = try context.fetch(FetchDescriptor<ConversationEntity>(
            predicate: #Predicate { $0.characterID == profileID }
        ))
        let conversationIDs = Set(conversations.map(\.id)).union([profileID])
        do {
            for conversationID in conversationIDs {
                let descriptor = FetchDescriptor<MessageEntity>(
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

@Model
final class MessageEntity {
    @Attribute(.unique) var id: UUID
    var conversationID: UUID
    var parentMessageID: UUID?
    var roleRawValue: String
    var text: String
    var statusRawValue: String
    var modelIdentifier: String?
    var createdAt: Date
    var errorMessage: String?
    var imageAttachmentsJSON: String?
    var responseDetailsData: Data?
    var generativeReplyData: Data?
    var clientRequestID: UUID?
    var executionModeRawValue: String?

    init(
        id: UUID = UUID(),
        conversationID: UUID,
        parentMessageID: UUID? = nil,
        role: ChatRole,
        text: String,
        status: MessageStatus = .completed,
        modelIdentifier: String? = nil,
        createdAt: Date = Date(),
        errorMessage: String? = nil,
        imageAttachmentsJSON: String? = nil,
        clientRequestID: UUID? = nil,
        executionMode: TurnExecutionMode? = nil
    ) {
        self.id = id
        self.conversationID = conversationID
        self.parentMessageID = parentMessageID
        self.roleRawValue = role.rawValue
        self.text = text
        self.statusRawValue = status.rawValue
        self.modelIdentifier = modelIdentifier
        self.createdAt = createdAt
        self.errorMessage = errorMessage
        self.imageAttachmentsJSON = imageAttachmentsJSON
        self.clientRequestID = clientRequestID
        self.executionModeRawValue = executionMode?.rawValue
    }

    var role: ChatRole {
        get { ChatRole(rawValue: roleRawValue) ?? .user }
        set { roleRawValue = newValue.rawValue }
    }

    var canRewriteCharacterReply: Bool {
        role == .assistant && status == .completed && clientRequestID != nil &&
            !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var executionMode: TurnExecutionMode? {
        guard role == .assistant else { return nil }
        guard let executionModeRawValue else { return .direct }
        return TurnExecutionMode(rawValue: executionModeRawValue)
    }

    var status: MessageStatus {
        get { MessageStatus(rawValue: statusRawValue) ?? .completed }
        set { statusRawValue = newValue.rawValue }
    }

    var responseDetails: ChatResponseDetails? {
        get {
            guard let responseDetailsData else { return nil }
            return try? JSONDecoder().decode(ChatResponseDetails.self, from: responseDetailsData)
        }
        set {
            responseDetailsData = newValue.flatMap { try? JSONEncoder().encode($0) }
        }
    }

    var generativeReply: GenerativeReply? {
        get {
            guard let data = generativeReplyData,
                  let reply = try? JSONDecoder().decode(GenerativeReply.self, from: data),
                  reply.contentSchemaVersion == GenerativeReply.currentSchemaVersion else { return nil }
            return reply
        }
        set {
            generativeReplyData = newValue.flatMap { try? JSONEncoder().encode($0) }
        }
    }

    var imageAttachments: [PersistedMessageImageAttachment] {
        get {
            guard let imageAttachmentsJSON,
                  let data = imageAttachmentsJSON.data(using: .utf8),
                  let attachments = try? JSONDecoder().decode(
                    [PersistedMessageImageAttachment].self,
                    from: data
                  ) else {
                return []
            }

            return attachments
        }
        set {
            guard !newValue.isEmpty,
                  let data = try? JSONEncoder().encode(newValue),
                  let json = String(data: data, encoding: .utf8) else {
                imageAttachmentsJSON = nil
                return
            }

            imageAttachmentsJSON = json
        }
    }
}

enum TurnExecutionMode: String {
    case direct
    /// 模型调用 report_progress 工具写入的进度消息，不加入历史上下文
    case progressReport
}

enum MessageStatus: String, Codable {
    case pending
    case streaming
    case completed
    case failed
    case cancelled
    /// 进程被杀导致任务中断，可由用户手动恢复
    case interrupted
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
