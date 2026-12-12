import Foundation
import SwiftData
import PaperButterflyCore

/// 事件流的读写接口。全部操作在 @MainActor 上执行，与 SwiftData ModelContext 一致。
@MainActor
protocol TurnEventStoreProtocol {
    /// 追加一条事件（seq 自动递增）
    @discardableResult
    func append<P: Encodable>(_ kind: TurnEventKind, payload: P,
                              to conversationID: UUID) throws -> TurnEventEntity

    /// 覆写指定 kind 的最新一条事件（用于 executionRecord / galleryManifest）
    func replaceLatest<P: Encodable>(_ kind: TurnEventKind, payload: P,
                                     in conversationID: UUID) throws

    /// 读取会话的全部事件（按 seq 升序）
    func events(for conversationID: UUID) throws -> [TurnEventEntity]

    /// 读取指定会话的指定 kind 事件
    func events(_ kind: TurnEventKind, in conversationID: UUID) throws -> [TurnEventEntity]

    /// 取指定 kind 的最新一条事件
    func latest(_ kind: TurnEventKind, in conversationID: UUID) throws -> TurnEventEntity?

    /// 删除会话下的全部事件（会话删除时调用）
    func deleteAll(for conversationID: UUID) throws
}

// MARK: - SwiftData 实现

@MainActor
final class TurnEventStore: TurnEventStoreProtocol {
    private let context: ModelContext

    init(context: ModelContext) {
        self.context = context
    }

    // MARK: 写入

    @discardableResult
    func append<P: Encodable>(_ kind: TurnEventKind, payload: P,
                              to conversationID: UUID) throws -> TurnEventEntity {
        let seq = try nextSeq(for: conversationID)
        guard let entity = TurnEventEntity.make(conversationID: conversationID, seq: seq,
                                                kind: kind, payload: payload) else {
            throw TurnEventStoreError.encodingFailed
        }
        context.insert(entity)
        return entity
    }

    func replaceLatest<P: Encodable>(_ kind: TurnEventKind, payload: P,
                                     in conversationID: UUID) throws {
        let start = try latest(.userMessage, in: conversationID)?.seq ?? -1
        if let row = try latest(kind, in: conversationID), row.seq > start {
            row.payloadJSON = String(decoding: try JSONEncoder().encode(payload), as: UTF8.self)
        } else {
            try append(kind, payload: payload, to: conversationID)
        }
    }

    /// Scope updates to the original answer, even when resuming an older turn.
    func rows(for answer: TurnEventEntity) throws -> [TurnEventEntity] {
        let chat = answer.conversationID
        let anchor = answer.seq
        let descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { $0.conversationID == chat && $0.seq > anchor },
            sortBy: [SortDescriptor(\.seq)]
        )
        return Array(try context.fetch(descriptor).prefix { $0.kind != .userMessage })
    }

    @discardableResult
    func write<P: Encodable>(_ kind: TurnEventKind, payload: P, for answer: TurnEventEntity,
                             matching: ((TurnEventEntity) -> Bool)? = nil) throws -> TurnEventEntity {
        if let matching, let row = try rows(for: answer).first(where: { $0.kind == kind && matching($0) }) {
            row.payloadJSON = String(decoding: try JSONEncoder().encode(payload), as: UTF8.self)
            return row
        }
        let chat = answer.conversationID
        if let next = try latest(.userMessage, in: chat), next.seq > answer.seq {
            let later = try events(for: chat)
            if let boundary = later.first(where: { $0.seq > answer.seq && $0.kind == .userMessage })?.seq {
                for row in later.reversed() where row.seq >= boundary { row.seq += 1 }
                guard let row = TurnEventEntity.make(conversationID: chat, seq: boundary, kind: kind, payload: payload)
                else { throw TurnEventStoreError.encodingFailed }
                context.insert(row)
                return row
            }
        }
        return try append(kind, payload: payload, to: chat)
    }

    // MARK: 读取

    func events(for conversationID: UUID) throws -> [TurnEventEntity] {
        let descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { $0.conversationID == conversationID },
            sortBy: [SortDescriptor(\.seq)]
        )
        return try context.fetch(descriptor)
    }

    func events(_ kind: TurnEventKind, in conversationID: UUID) throws -> [TurnEventEntity] {
        let rawKind = kind.rawValue
        let descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { $0.conversationID == conversationID && $0.kindRawValue == rawKind },
            sortBy: [SortDescriptor(\.seq)]
        )
        return try context.fetch(descriptor)
    }

    func latest(_ kind: TurnEventKind, in conversationID: UUID) throws -> TurnEventEntity? {
        let rawKind = kind.rawValue
        var descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { $0.conversationID == conversationID && $0.kindRawValue == rawKind },
            sortBy: [SortDescriptor(\.seq, order: .reverse)]
        )
        descriptor.fetchLimit = 1
        return try context.fetch(descriptor).first
    }

    func deleteAll(for conversationID: UUID) throws {
        let entities = try events(for: conversationID)
        entities.forEach { context.delete($0) }
    }

    // MARK: seq 生成

    private func nextSeq(for conversationID: UUID) throws -> Int64 {
        var descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { $0.conversationID == conversationID },
            sortBy: [SortDescriptor(\.seq, order: .reverse)]
        )
        descriptor.fetchLimit = 1
        let last = try context.fetch(descriptor).first
        return (last?.seq ?? 0) + 1
    }
}

// MARK: - TurnEventStore 便利扩展

extension TurnEventStore {
    /// 把 TurnEventEntity 列表转换为 TurnEvent 列表（丢弃无法解码的条目）
    func turnEvents(for conversationID: UUID) throws -> [TurnEvent] {
        try events(for: conversationID).compactMap { $0.toTurnEvent() }
    }

    /// 分组为 TurnView 列表
    func turnViews(for conversationID: UUID) throws -> [TurnView] {
        groupIntoTurns(try turnEvents(for: conversationID))
    }
}

// MARK: - 错误

enum TurnEventStoreError: Error {
    case encodingFailed
    case decodingFailed
}
