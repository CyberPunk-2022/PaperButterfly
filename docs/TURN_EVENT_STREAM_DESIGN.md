# Turn 事件流存储重构（最终方案）

实施中。2026-12-10。iOS、Android。

整个对话的存储模型改为**一条按 `seq` 排列的事件流**，完全对齐 Codex 的 `ThreadItemPayload` 模型。`MessageEntity` 彻底删除，不保留任何辅助物化视图。事件流是唯一的真相来源，渲染和历史回放使用同一套重建逻辑。

[Turn 执行引擎](TURN_ENGINE_DESIGN.md) · [Agent 能力设计](AGENT_CAPABILITIES_DESIGN.md) · [手机端架构](MOBILE_AGENT_DESIGN.md)

---

## 一、存储模型

### 保留（不变）

```
ConversationEntity
CharacterProfileEntity
ProviderProfileEntity
ModelProfileEntity
```

### 删除

```
MessageEntity  ← 完全删除，不保留
```

### 新增

```
TurnEventEntity
├── id: UUID                   // 主键
├── conversationId: UUID       // 外键 → ConversationEntity.id
├── seq: Int64                 // 全会话级别单调递增，渲染和回放按此排序
├── kind: String               // TurnEventKind rawValue
├── payloadJson: String        // 各 kind 对应的 Codable payload
└── createdAt: Date            // 事件发生时刻
```

**索引**：`(conversationId, seq)` 联合索引，查询时按此排序。

---

## 二、TurnEventKind 枚举

```swift
public enum TurnEventKind: String, Codable, Sendable {
    // ── 用户侧 ────────────────────────────────────────
    case userMessage          // 用户发的文字消息
    case userAttachment       // 用户上传的图片附件（每张一条）

    // ── 助手侧 — 执行过程 ─────────────────────────────
    case agentThinking        // 模型思考过程（<thinking> 段）
    case webSearch            // 搜索活动（started / completed）
    case pageFetch            // 网页读取
    case imageSearch          // 图片搜索
    case imageAnalysis        // 图片分析
    case contextTrim          // 上下文裁剪通知
    case executionRecord      // TurnExecutionRecord 快照（phase 变化时覆写）
    case agentCheckpoint      // 普通对话的工具循环恢复记录，每个回复最多一条

    // ── 助手侧 — 产出 ──────────────────────────────────
    case agentMessage         // 助手发出的文字
                              // phase=finalAnswer → 正式回复
                              // phase=commentary → report_progress 进度消息
    case webImage             // 展示图片（每张一条）
    case createdMedia         // 生成的图片或视频
    case videoTask            // 视频任务提交记录
    case generativeReply      // 生成式 UI 卡片快照
    case galleryManifest      // 图库清单快照（turn 完成时写一条）
}
```

`agentMessage` 对应 Codex 的 `ThreadItemPayload::AgentMessage`，用 `phase` 区分正式回复和进度消息：
- `phase = "finalAnswer"` → 正式回复（原 `MessageEntity.text`）
- `phase = "commentary"` → 进度消息（原 `report_progress`，现在在工具处理时立即写入）

---

## 三、各事件 Payload

### userMessage
```json
{ "text": "帮我调研断背山…", "clientRequestId": "UUID", "executionMode": "direct" }
```

### userAttachment
```json
{ "id": "UUID", "fileURL": "file:///…", "mimeType": "image/jpeg", "visionAnalyses": [] }
```

### agentMessage
```json
{
  "id": "UUID",
  "text": "《断背山》：一座山，两个人，二十年",
  "phase": "finalAnswer",
  "status": "completed",
  "errorMessage": null,
  "modelIdentifier": "deepseek-v3"
}
```

### webSearch / pageFetch / imageSearch / imageAnalysis
直接复用现有 `ChatActivity` 结构（已有 `id`、`kind`、`state`、`text`、`queries`、`results`、`page`）。

### webImage
直接复用现有 `ChatWebImage` 结构。

### createdMedia
直接复用现有 `CreatedMedia` 结构。

### videoTask
直接复用现有 `SubmittedVideoTask` 结构。

### executionRecord
直接复用现有 `TurnExecutionRecord` 结构。

### agentCheckpoint

2026-12-12 双端已实现。每条记录只归属当前回复，重试较早的问题时仍写在下一条用户消息之前。存储层保留版本化 AgentSnapshot，视图层只读取事件类型。中断保留，完成或主动停止时删除。该事件不构成可展示的消息或聊天记录搜索内容。[字段与恢复边界](features/F_11_mobile-agent.md#工具调用中断与恢复)

### galleryManifest
直接复用现有 `GalleryManifest` 结构。

---

## 四、seq 生成策略

`seq` 在同一个 `conversationId` 下单调递增，由写入端负责：

```swift
// iOS — TurnEventStore
func nextSeq(for conversationId: UUID) async throws -> Int64 {
    let descriptor = FetchDescriptor<TurnEventEntity>(
        predicate: #Predicate { $0.conversationId == conversationId },
        sortBy: [SortDescriptor(\.seq, order: .reverse)]
    )
    descriptor.fetchLimit = 1
    let last = try modelContext.fetch(descriptor).first
    return (last?.seq ?? 0) + 1
}
```

```kotlin
// Android — TurnEventDao
@Query("SELECT COALESCE(MAX(seq), 0) + 1 FROM turn_events WHERE conversationId = :conversationId")
suspend fun nextSeq(conversationId: String): Long
```

---

## 五、读写接口

### TurnEventStore（iOS）

```swift
protocol TurnEventStore {
    // 写入
    func append<P: Encodable>(_ kind: TurnEventKind, payload: P, to conversationId: UUID) async throws -> TurnEventEntity
    func replaceLatest<P: Encodable>(_ kind: TurnEventKind, payload: P, in conversationId: UUID) async throws

    // 读取
    func events(for conversationId: UUID) async throws -> [TurnEventEntity]
    func events(for conversationId: UUID, since seq: Int64) async throws -> [TurnEventEntity]

    // 查询
    func latest(_ kind: TurnEventKind, in conversationId: UUID) async throws -> TurnEventEntity?
    func allUserMessages(in conversationId: UUID) async throws -> [TurnEventEntity]
}
```

### TurnEventDao（Android）

```kotlin
interface TurnEventDao {
    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId ORDER BY seq ASC")
    fun eventsFlow(conversationId: String): Flow<List<TurnEventEntity>>

    @Query("SELECT * FROM turn_events WHERE conversationId = :conversationId ORDER BY seq ASC")
    suspend fun events(conversationId: String): List<TurnEventEntity>

    @Insert
    suspend fun insert(event: TurnEventEntity): Long

    @Query("DELETE FROM turn_events WHERE conversationId = :conversationId AND kind = :kind")
    suspend fun deleteByKind(conversationId: String, kind: String)

    // 用于 replaceLatest（先删再插）
    @Transaction
    suspend fun replaceLatest(event: TurnEventEntity) {
        deleteByKind(event.conversationId, event.kind)
        insert(event)
    }
}
```

---

## 六、渲染模型

### 对话列表

从 `turn_events` 读取 `kind = userMessage` 和 `kind = agentMessage AND phase = 'finalAnswer'` 的事件，按 `seq` 配对，构成对话预览。

### 消息气泡渲染

读取某个用户消息（`userMessage` event）和对应助手回复（同一 turn 的所有事件）：

```swift
struct TurnView {
    let userEvent: TurnEventEntity        // kind = userMessage
    let attachments: [TurnEventEntity]    // kind = userAttachment，seq 紧随 userMessage
    let agentEvents: [TurnEventEntity]    // 该 turn 下的全部助手事件，按 seq 顺序
}
```

2026-12-12 端内实现按 seq 组织过程事件。预留的 finalAnswer 在过程之后展示，卡片、来源与媒体归属原答复。调用 ID 相同的状态更新原位。连续网页活动在展示时合并成一行，默认收起，点开后显示无边框明细。commentary 保持原位置并分隔搜索段落。合并只影响界面，底层事件仍可逐条读取。[折叠与来源编号验证](features/VALIDATION.md#搜索过程默认收起)内部推理不作为进展发布。实时界面可显示流式草稿，重开后读取已保存事件。[运行验证](features/VALIDATION.md#主动汇报与事件流)

### Turn 分组策略

每个 `userMessage` 事件开启一个 turn。该 turn 的所有后续助手事件（直到下一个 `userMessage`）归属这个 turn。

```swift
func groupIntoTurns(_ events: [TurnEventEntity]) -> [TurnView] {
    var turns: [TurnView] = []
    var currentUserEvent: TurnEventEntity?
    var currentAgentEvents: [TurnEventEntity] = []
    for event in events {
        if event.kind == .userMessage {
            if let user = currentUserEvent {
                turns.append(TurnView(userEvent: user, agentEvents: currentAgentEvents))
            }
            currentUserEvent = event
            currentAgentEvents = []
        } else {
            currentAgentEvents.append(event)
        }
    }
    if let user = currentUserEvent {
        turns.append(TurnView(userEvent: user, agentEvents: currentAgentEvents))
    }
    return turns
}
```

---

## 七、旧数据迁移

**iOS** 从事件流版开始只使用 SwiftData 的 `TurnEventEntity` 保存聊天记录。覆盖安装时允许清空旧消息历史，已保存的会话和模型、服务商配置保留。首个包含此变更的版本在发布说明中注明旧消息历史会重置。[旧库与新事件读回用例](../PaperButterflyTests/LegacyStoreMigrationTests.swift)

**Android** Room v7 → v8 在同一事务内将旧消息转成事件行，保留原有 ID、附件和媒体任务。删除旧消息表前核对主消息数、ID、所属会话、类型和时间。必要字段、写入或校验异常均回滚。仅附件或回复详情解析失败时，保留可用内容并用同轮的 `legacyMetadata` 事件保存损坏字段原文。该事件只留在本地，随原轮次删除。[升级验证](features/VALIDATION.md#android-历史升级与图片回溯) 低版本先沿用原迁移链升级至 v7。[转换实现](../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/database/MessageMigration.kt)

---

## 八、实施顺序

### 步骤一：Core 层定义
- `TurnEventKind` 枚举和各 payload 结构（PaperButterflyCore）
- `TurnView` 渲染模型
- `groupIntoTurns` 分组函数
- 单测：给定一组事件，验证分组和渲染模型正确

### 步骤二：持久化层
- iOS：新增 `TurnEventEntity` SwiftData model，更新 `PersistenceController`，删除 `MessageEntity`
- Android：Room v8 迁移，新增 `TurnEventEntity`，新增 `TurnEventDao`，移除旧消息 DAO，保留 MessageEntity 内存投影及旧库转换
- 两端编译通过

### 步骤三：写入层
- 替换所有 `MessageEntity` 写入点为 `TurnEventStore.append`
- 包含：用户发消息、用户附件、助手回复流式事件、进度消息（立即写入）、素材、视频任务
- `report_progress` 在事件到来时立即 append，不再攒到最后

### 步骤四：读取层
- 对话列表改为从 `turn_events` 读取
- 消息气泡渲染改为从 `TurnView` 渲染
- 历史上下文组装（`makeRequestMessages`）改为从事件流重建
- 视频任务查询改为从 `videoTask` 事件读取
- 搜索（F_16）改为搜索 `userMessage` 和 `agentMessage` 事件的文字字段

### 步骤五：删除旧代码
- 删除 `MessageEntity`、`MessageRepository`、`MessageDao` 及所有引用
- 删除 `ChatResponseDetails` 的 JSON 序列化（其字段拆散成各事件 payload）
- 双端编译通过，单测全绿

---

## 参考

- [Codex protocol/src/items.rs](https://github.com/openai/codex/blob/4e8df8d58161997ccf46374e5537efa0ec9a0e7d/codex-rs/protocol/src/items.rs) — `AgentMessageItem`、`AgentMessageDelivery`、`MessagePhase`
- [Codex app-server-protocol/src/protocol/v2/item.rs](https://github.com/openai/codex/blob/4e8df8d58161997ccf46374e5537efa0ec9a0e7d/codex-rs/app-server-protocol/src/protocol/v2/item.rs) — `ThreadItemPayload` 完整枚举
- [Codex tools/handlers/send_message_to_user_async.rs](https://github.com/openai/codex/blob/4e8df8d58161997ccf46374e5537efa0ec9a0e7d/codex-rs/core/src/tools/handlers/send_message_to_user_async.rs) — `emit_turn_item_started` / `emit_turn_item_completed` 立即写入
