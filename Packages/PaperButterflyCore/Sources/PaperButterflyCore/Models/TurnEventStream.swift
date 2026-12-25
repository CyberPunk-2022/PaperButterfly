import Foundation

// MARK: - TurnEventKind

/// 对话事件流中每条事件的类型。对齐 Codex ThreadItemPayload。
/// 会话内的事件按 seq 排列。
public enum TurnEventKind: String, Codable, Sendable, Equatable {
    // ── 用户侧 ────────────────────────────────────────
    /// 用户发的文字消息（开启一个新 turn）
    case userMessage
    /// 用户上传的图片附件（每张一条，seq 紧随 userMessage）
    case userAttachment

    // ── 助手侧 — 执行过程 ─────────────────────────────
    /// 模型思考过程（<thinking> 段）
    case agentThinking
    /// 搜索活动（started / completed）
    case webSearch
    /// 网页读取
    case pageFetch
    /// 图片搜索
    case imageSearch
    /// 图片分析
    case imageAnalysis
    /// 上下文裁剪通知
    case contextTrim
    /// TurnExecutionRecord 快照（phase 变化时覆写 latest）
    case executionRecord
    case agentCheckpoint

    // ── 助手侧 — 产出 ──────────────────────────────────
    /// 助手发出的文字。phase 区分正式回复和进度消息：
    /// - finalAnswer → 正式回复
    /// - commentary  → report_progress 进度消息
    case agentMessage
    /// 展示图片（每张一条）
    case webImage
    /// 生成的图片或视频
    case createdMedia
    /// 视频任务提交记录
    case videoTask
    /// 视觉分析缓存（每个附件 + 分析目的一条，重进时跳过重新分析）
    case visionCache
    /// 生成式 UI 卡片快照
    case generativeReply
    /// 图库清单快照（turn 完成时写一条）
    case galleryManifest
}

/// 视觉分析缓存 payload，存入 TurnEventEntity 供重进会话时跳过重新分析。
public struct VisionCachePayload: Codable, Sendable, Equatable {
    public var attachmentID: UUID
    public var fingerprint: String
    public var purpose: String          // VisionAnalysisPurpose rawValue
    public var modelID: UUID
    public var analysis: ImageAnalysis

    public init(attachmentID: UUID, fingerprint: String, purpose: String,
                modelID: UUID, analysis: ImageAnalysis) {
        self.attachmentID = attachmentID
        self.fingerprint = fingerprint
        self.purpose = purpose
        self.modelID = modelID
        self.analysis = analysis
    }
}

// MARK: - MessagePhase

/// 助手消息的阶段，对齐 Codex MessagePhase。
public enum TurnMessagePhase: String, Codable, Sendable, Equatable {
    /// 正式回复
    case finalAnswer
    /// 进度消息（report_progress 发出，不打断任务）
    case commentary
    /// 中间思考/过程文字（部分模型会发出）
    case partialAnswer
}

// MARK: - MessageStatus

/// 助手消息的完成状态。
public enum TurnMessageStatus: String, Codable, Sendable, Equatable {
    case pending
    case streaming
    case completed
    case failed
    case cancelled
    case interrupted
    case waitingForUser
}

// MARK: - Payload 结构体

/// userMessage payload
public struct UserMessagePayload: Codable, Sendable, Equatable {
    public var text: String
    public var clientRequestId: String?
    public var executionMode: String?

    public init(text: String, clientRequestId: String? = nil, executionMode: String? = nil) {
        self.text = text
        self.clientRequestId = clientRequestId
        self.executionMode = executionMode
    }
}

/// userAttachment payload
public struct UserAttachmentPayload: Codable, Sendable, Equatable, Identifiable {
    public var id: UUID
    public var fileURL: URL
    public var mimeType: String

    public init(id: UUID = UUID(), fileURL: URL, mimeType: String = "image/jpeg") {
        self.id = id
        self.fileURL = fileURL
        self.mimeType = mimeType
    }
}

/// agentMessage payload
public struct AgentMessagePayload: Codable, Sendable, Equatable {
    public var text: String
    public var phase: TurnMessagePhase
    public var status: TurnMessageStatus
    public var errorMessage: String?
    public var modelIdentifier: String?
    /// Citations can arrive only in the provider summary, without a matching activity.
    public var references: ChatResponseDetails?
    public var characterDraft: CharacterDraft?
    public var createdCharacterID: UUID?

    public init(text: String, phase: TurnMessagePhase = .finalAnswer,
                status: TurnMessageStatus = .completed,
                errorMessage: String? = nil, modelIdentifier: String? = nil) {
        self.text = text
        self.phase = phase
        self.status = status
        self.errorMessage = errorMessage
        self.modelIdentifier = modelIdentifier
    }

    public var isFinalAnswer: Bool { phase == .finalAnswer }
    public var isProgressMessage: Bool { phase == .commentary }
}

// MARK: - TurnEventPayload（Tagged Union）

/// 类型安全的 payload 包装，用于从 TurnEventEntity 解码具体内容。
public enum TurnEventPayload: Sendable, Equatable {
    case userMessage(UserMessagePayload)
    case userAttachment(UserAttachmentPayload)
    case agentThinking(ChatActivity)
    case webSearch(ChatActivity)
    case pageFetch(ChatActivity)
    case imageSearch(ChatActivity)
    case imageAnalysis(ChatActivity)
    case contextTrim(ChatActivity)
    case executionRecord(TurnExecutionRecord)
    case agentCheckpoint
    case agentMessage(AgentMessagePayload)
    case webImage(ChatWebImage)
    case createdMedia(CreatedMedia)
    case videoTask(SubmittedVideoTask)
    /// 视觉分析缓存条目
    case visionCache(VisionCachePayload)
    case generativeReply(GenerativeReply)
    case galleryManifest(GalleryManifest)
}

// MARK: - TurnEventEntity（内存模型，iOS SwiftData 和 Android Room 各自定义持久化层）

/// 对话事件流中的一条事件。这是整个对话存储的唯一原子单元。
public struct TurnEvent: Identifiable, Sendable, Equatable {
    public var id: UUID
    public var conversationId: UUID
    /// 全会话级别单调递增，渲染和回放按此排序
    public var seq: Int64
    public var kind: TurnEventKind
    public var payload: TurnEventPayload
    public var createdAt: Date

    public init(id: UUID = UUID(), conversationId: UUID, seq: Int64, kind: TurnEventKind,
                payload: TurnEventPayload, createdAt: Date = Date()) {
        self.id = id
        self.conversationId = conversationId
        self.seq = seq
        self.kind = kind
        self.payload = payload
        self.createdAt = createdAt
    }
}

extension TurnEvent {
    public var visibleActivity: ChatActivity? {
        switch payload {
        case .webSearch(let row), .pageFetch(let row), .imageSearch(let row),
             .imageAnalysis(let row), .contextTrim(let row):
            return row.kind == .thinking ? nil : row
        default: return nil
        }
    }
}

// MARK: - TurnView（渲染模型）

/// 一次用户发送 → 助手回复的完整 turn，由事件流分组构成。
public struct TurnView: Sendable, Equatable {
    /// 用户消息事件（kind = userMessage）
    public let userEvent: TurnEvent
    /// 用户附件（kind = userAttachment，seq 紧随 userMessage）
    public let attachments: [TurnEvent]
    /// 该 turn 下的全部助手事件，按 seq 顺序
    public let agentEvents: [TurnEvent]

    public init(userEvent: TurnEvent, attachments: [TurnEvent] = [], agentEvents: [TurnEvent] = []) {
        self.userEvent = userEvent
        self.attachments = attachments
        self.agentEvents = agentEvents
    }

    /// 开场白没有真实的用户消息，视图用负序号标记占位事件。
    public var isOpening: Bool { userEvent.seq < 0 }

    /// 正式回复事件（phase = finalAnswer）
    public var finalAnswer: TurnEvent? {
        agentEvents.last {
            if case .agentMessage(let p) = $0.payload { return p.isFinalAnswer }
            return false
        }
    }

    /// Preserve the first position and identity of a call when replaying older start/finish pairs.
    /// The reserved answer row is rendered separately, after this sequence.
    public var processEvents: [TurnEvent] {
        var rows: [TurnEvent] = []
        var indices: [String: Int] = [:]
        for event in agentEvents {
            if let activity = event.visibleActivity {
                if let index = indices[activity.id] {
                    rows[index].payload = event.payload
                } else {
                    indices[activity.id] = rows.count
                    rows.append(event)
                }
            } else if case .agentMessage(let message) = event.payload, message.isProgressMessage {
                rows.append(event)
            }
        }
        return rows
    }

    /// 进度消息事件（phase = commentary），按 seq 顺序
    public var progressMessages: [TurnEvent] {
        agentEvents.filter {
            if case .agentMessage(let p) = $0.payload { return p.isProgressMessage }
            return false
        }
    }

    /// 执行过程活动事件（供 MessageActivityTimeline 渲染）
    public var activityEvents: [TurnEvent] {
        agentEvents.filter {
            switch $0.kind {
            case .agentThinking, .webSearch, .pageFetch, .imageSearch, .imageAnalysis, .contextTrim:
                return true
            default:
                return false
            }
        }
    }

    /// 生成的素材
    public var mediaEvents: [TurnEvent] {
        agentEvents.filter { $0.kind == .createdMedia }
    }

    /// 展示图片
    public var webImageEvents: [TurnEvent] {
        agentEvents.filter { $0.kind == .webImage }
    }

    /// 助手回复的最终状态（从 finalAnswer 事件读取）
    public var status: TurnMessageStatus {
        if case .agentMessage(let p) = finalAnswer?.payload { return p.status }
        // 有 agentEvents 但还没有 finalAnswer → streaming
        return agentEvents.isEmpty ? .pending : .streaming
    }

    /// 执行记录（取最新一条）
    public var executionRecord: TurnExecutionRecord? {
        for event in agentEvents.reversed() {
            if case .executionRecord(let record) = event.payload { return record }
        }
        return nil
    }

    /// 图库清单（取最新一条）
    public var galleryManifest: GalleryManifest? {
        for event in agentEvents.reversed() {
            if case .galleryManifest(let manifest) = event.payload { return manifest }
        }
        return nil
    }

    /// 视频任务（取最新一条）
    public var videoTask: SubmittedVideoTask? {
        for event in agentEvents.reversed() {
            if case .videoTask(let task) = event.payload { return task }
        }
        return nil
    }
}

// MARK: - groupIntoTurns

/// 把会话事件流按 seq 顺序分组为 TurnView 列表。
/// 每个 userMessage 事件开启一个新 turn，之后的助手事件归属这个 turn。
public func groupIntoTurns(_ events: [TurnEvent]) -> [TurnView] {
    // 保证按 seq 排序
    let sorted = events.sorted { $0.seq < $1.seq }
    var turns: [TurnView] = []
    var currentUser: TurnEvent?
    var currentAttachments: [TurnEvent] = []
    var currentAgentEvents: [TurnEvent] = []

    func flushTurn() {
        if let currentUser {
            turns.append(TurnView(userEvent: currentUser, attachments: currentAttachments, agentEvents: currentAgentEvents))
        } else if let opening = currentAgentEvents.first(where: {
            if case .agentMessage(let payload) = $0.payload { return payload.isFinalAnswer }
            return false
        }) {
            // Keep the view identity stable across edits, confirmation dialogs and history reloads.
            let placeholder = TurnEvent(
                id: opening.id, conversationId: opening.conversationId, seq: -1, kind: .userMessage,
                payload: .userMessage(UserMessagePayload(text: "")), createdAt: opening.createdAt
            )
            turns.append(TurnView(userEvent: placeholder, agentEvents: currentAgentEvents))
        }
    }

    for event in sorted {
        switch event.kind {
        case .userMessage:
            flushTurn()
            currentUser = event
            currentAttachments = []
            currentAgentEvents = []

        case .userAttachment:
            // 用户附件紧随 userMessage，归属当前 turn 的用户侧
            currentAttachments.append(event)

        default:
            // 所有其他事件归属当前 turn 的助手侧
            currentAgentEvents.append(event)
        }
    }

    flushTurn()
    return turns
}

// MARK: - ChatResponseDetails 重建（从事件流）

extension ChatResponseDetails {
    /// 从一个 turn 的助手事件重建 ChatResponseDetails。
    /// 这是唯一的重建路径，流式和历史回放使用同一个函数，消除两个来源的分歧。
    public static func rebuild(from agentEvents: [TurnEvent]) -> ChatResponseDetails {
        let references = agentEvents.reversed().compactMap { event -> ChatResponseDetails? in
            guard case .agentMessage(let message) = event.payload, message.isFinalAnswer else { return nil }
            return message.references
        }.first
        var details = references ?? ChatResponseDetails()
        for event in agentEvents {
            switch event.payload {
            case .agentThinking(let activity),
                 .webSearch(let activity),
                 .pageFetch(let activity),
                 .imageSearch(let activity),
                 .imageAnalysis(let activity),
                 .contextTrim(let activity):
                details.recordResearchActivity(activity)

            case .webImage(let image):
                var current = details.displayImages
                current.append(image)
                details.setDisplayImages(current, comparison: details.displayImagesSideBySide)

            case .createdMedia(let media):
                details.appendMedia(media)

            case .videoTask(let task):
                details.videoTask = task

            case .galleryManifest(let manifest):
                details.galleryManifest = manifest

            case .executionRecord(let record):
                details.executionRecord = record

            case .generativeReply:
                break // 由 iOS/Android 层单独处理 generativeReplyData

            default:
                break
            }
        }
        return details
    }
}
