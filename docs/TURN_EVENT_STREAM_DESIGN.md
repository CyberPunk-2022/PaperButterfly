# Turn 事件流存储重构

提案中，尚未实施。2026-12-10。iOS、Android。

当前 `MessageEntity` 把 `responseDetails`（活动时间线、展示图片、生成素材、视频任务、执行记录）、用户图片附件、生成式 UI 卡片全部压缩成 JSON 列存储。这导致：进度消息（`report_progress`）只能作为独立消息写入，时序与流式展示顺序不一致；历史重进时和实时流式展示来源不同，存在渲染差异。

根本解决方式：对齐 Codex 的 `TurnItem` 模型，把助手消息和用户消息在执行过程中产生的所有内容拆成按序存储的**事件行**，`MessageEntity` 只保留元数据和最终文字。

[Turn 执行引擎](TURN_ENGINE_DESIGN.md) · [Agent 能力设计](AGENT_CAPABILITIES_DESIGN.md) · [手机端架构](MOBILE_AGENT_DESIGN.md)

---

## 一、目标与动机

### 现状问题

1. **进度消息顺序乱**：`report_progress` 工具结果批量写入，`createdAt` 晚于正式回复，退出重进后顺序与流式过程不一致。
2. **两个渲染来源**：流式时读 `liveResponseDetails`（内存），历史时读 `responseDetailsData`（数据库），理论上一致但中间状态可能丢失。
3. **MessageEntity 职责过重**：一个消息行里塞着活动时间线、展示图片、视频任务、执行记录、用户附件、生成式卡片，任何字段变化都要序列化整个对象。
4. **无法重放**：无法从存储重建"这条消息的第 N 个工具调用是什么、什么时候发生的"，调试和恢复都很困难。

### 目标

- 一条消息的所有内容（附件、活动、素材、进度消息）都存成按序事件行
- 任意时刻读数据库重建的展示结果与流式过程中一致
- `report_progress` 在事件发生时立即写入，时序天然正确
- `MessageEntity` 瘦身为纯元数据，不再含大 JSON 字段

---

## 二、新数据模型

### 2.1 TurnEventEntity（新增）

```
TurnEventEntity
├── id: UUID                    // 主键
├── messageId: UUID             // 归属哪条消息（外键 → MessageEntity.id）
├── seq: Int                    // 同一消息内的顺序，插入时单调递增
├── kind: String                // TurnEventKind 的 rawValue
├── payloadJson: String         // 各 kind 对应不同的 Codable payload
└── createdAt: Date             // 事件发生时刻（写入时间）
```

**索引**：`(messageId, seq)` 联合唯一，查询时按此排序。

### 2.2 TurnEventKind 枚举

```
// 用户消息侧
userAttachment          // 用户上传的图片附件（原 imageAttachmentsJSON）

// 助手消息 — 执行过程
activityEntry           // 活动时间线条目（原 ChatActivity，每条一行）
webImage                // 展示图片（原 webImages 数组里的每张）
pageFetchResult         // 网页抓取结果（原 fetchedPages）

// 助手消息 — 产出
agentMessage            // report_progress 发出的进度消息（原独立 MessageEntity）
createdMedia            // 生成的图片或视频（原 media 数组里的每个）
videoTask               // 视频任务提交记录（原 videoTask）
generativeReply         // 生成式 UI 卡片快照（原 generativeReplyData）

// 助手消息 — 状态
galleryManifest         // 图库清单快照（原 galleryManifest，完成时写一条）
executionRecord         // TurnExecutionRecord 快照（phase 变化时写一条）
```

### 2.3 MessageEntity 瘦身后

**保留字段：**
```
id, conversationId, parentMessageId
role                  // user / assistant / system
text                  // 供全文搜索；assistant 消息存最终回复文字
status                // pending / streaming / completed / failed / cancelled / interrupted
modelIdentifier       // 生成时使用的模型
createdAt, updatedAt
clientRequestId       // turn 绑定（保留，用于重试和去重）
executionMode         // direct / progressReport（后者标记进度消息来源）
errorMessage
```

**删除字段：**
```
imageAttachmentsJSON  → 迁移为 userAttachment 事件
responseDetailsData   → 拆解为多种事件
generativeReplyData   → 迁移为 generativeReply 事件
```

---

## 三、各事件 Payload 定义

### userAttachment
```json
{
  "id": "UUID",
  "fileURL": "file:///...",
  "mimeType": "image/jpeg",
  "visionAnalyses": [ ... ]
}
```
与现有 `PersistedMessageImageAttachment` 结构完全相同，直接复用。

### activityEntry
与现有 `ChatActivity` 结构完全相同。每次活动状态变化（running → completed）时更新或追加一条。

### agentMessage
```json
{
  "text": "已搜索到 15 条资讯，正在筛选…",
  "allowsCardMarkup": true
}
```
渲染时走同一套 Markdown + OpenUI 管线。

### createdMedia
与现有 `CreatedMedia` 结构完全相同。

### executionRecord
与现有 `TurnExecutionRecord` 结构完全相同，phase 每次变化时覆写（同一消息只保留最新一条）。

### galleryManifest
与现有 `GalleryManifest` 结构完全相同，turn 完成时写一条。

---

## 四、读写接口变化

### 4.1 新增 TurnEventRepository（iOS: TurnEventStore）

```swift
// iOS
protocol TurnEventStore {
    func append(_ event: TurnEventEntity, to messageID: UUID) async throws
    func events(for messageID: UUID) async throws -> [TurnEventEntity]
    func replaceLatest(kind: TurnEventKind, payload: some Encodable, in messageID: UUID) async throws
}
```

```kotlin
// Android
interface TurnEventDao {
    suspend fun insertEvent(event: TurnEventEntity): Long
    fun eventsForMessage(messageId: String): Flow<List<TurnEventEntity>>
    suspend fun eventsForMessageOnce(messageId: String): List<TurnEventEntity>
    suspend fun replaceLatestByKind(messageId: String, kind: String, payloadJson: String)
}
```

`replaceLatest` 用于 executionRecord（phase 变化覆写）和 galleryManifest（完成时覆写）。

### 4.2 从事件流重建 ChatResponseDetails

新增 `ChatResponseDetails.init(events: [TurnEventEntity])`：按 `seq` 顺序遍历事件，根据 kind 填充各字段。这个函数同时用于：
- 历史消息渲染（从数据库读事件重建）
- `liveResponseDetails` 的内存更新（流式过程中每次事件到来追加重建）

两个场景使用同一个重建函数，消除两个来源的分歧。

### 4.3 messageRepository 接口变化

```swift
// 现有的 assistant.responseDetails = xxx 全部替换为:
await eventStore.append(.activityEntry(activity), to: assistantMessage.id)
await eventStore.append(.agentMessage(text), to: assistantMessage.id)
await eventStore.append(.createdMedia(media), to: assistantMessage.id)
await eventStore.replaceLatest(.executionRecord(record), in: assistantMessage.id)
```

---

## 五、实施顺序

每步独立可验收，前序不影响后续启动。

### 步骤一：建表，建接口，不改读写路径

- 新增 `TurnEventEntity` 表（iOS SwiftData + Android Room v8）
- 新增 `TurnEventStore` / `TurnEventDao` 接口和空实现
- 新增 `ChatResponseDetails.init(events:)` 重建函数
- 单测：给定一组事件，验证重建结果与手写的 `ChatResponseDetails` 相等
- 现有所有读写路径不动，双端编译通过

**验收**：新表存在，重建函数单测通过，不影响现有功能。

### 步骤二：写入侧切换（先写事件，再写旧格式）

把 `ChatSessionController.handle` / `ReplyTask` / `DirectTurnExecutor` 里所有修改 `liveResponseDetails` 的地方改成同时写事件行（双写）。旧的 `responseDetailsData` 列继续写，作为回退。

写入事件时，`report_progress` 立即写 `agentMessage` 事件（不再攒到最后），解决时序问题。

**验收**：
- 进度消息的事件行 `createdAt` 早于正式回复完成时间
- 退出重进后展示顺序与流式过程中一致
- 旧读路径仍然正常（双写保证）

### 步骤三：读取侧切换

把消息气泡的渲染数据源从 `messageEntity.responseDetails` 改为从事件流重建。`liveResponseDetails` 也改为事件驱动：每次事件写入后调用重建函数更新内存状态。

**验收**：
- 流式和历史两种场景下展示结果一致
- 进度消息、活动时间线、图片、素材均正确渲染
- 旧消息（无事件行）降级显示文字，不崩溃

### 步骤四：用户附件迁移

把用户消息的 `imageAttachmentsJSON` 改为 `userAttachment` 事件，图片上传时写事件，读取时从事件流取。

**验收**：
- 新发的用户附件走事件流
- 旧消息的附件首次读取时迁移写入事件行
- VisionAnalysisCache 随附件事件一起存储

### 步骤五：删除旧列

确认步骤二～四稳定后，从 `MessageEntity` 删除 `imageAttachmentsJSON`、`responseDetailsData`、`generativeReplyData`，同时删除双写逻辑。iOS SwiftData 轻量迁移删除属性，Android Room v9 迁移删除列。

**验收**：
- 旧数据在步骤四完成后已全部迁移，删除列后无数据丢失
- 单测、构建、模拟器冒烟全部通过

---

## 六、旧数据迁移策略

| 数据类型 | 迁移时机 | 迁移失败处理 |
|---|---|---|
| `responseDetailsData` | 步骤三读取时懒迁移：首次重建时把 JSON 拆解写入事件行 | 迁移失败只显示文字，不崩溃 |
| `imageAttachmentsJSON` | 步骤四读取时懒迁移：首次读取时写入 `userAttachment` 事件行 | 迁移失败附件丢失，消息文字正常 |
| `generativeReplyData` | 随 `responseDetailsData` 一起懒迁移 | 同上 |

懒迁移（读时迁移）不需要启动时全量扫描，对用户无感知，失败只影响单条消息。

---

## 七、不改动范围

- `ChatTurnContext` / 请求组装逻辑：从 `TurnEventStore` 取 `userAttachment` 事件重建附件列表，接口不变
- `GalleryManifest` 语义：仍然在 turn 完成时写一次快照，只是存储位置从 `responseDetails.galleryManifest` 改为 `galleryManifest` 事件行
- Provider 层 tool loop 和 ToolLoopDetector：不动
- `SubmittedVideoTask` 查询：从 `videoTask` 事件行读取，接口语义不变
- 聊天搜索（F_16）：搜索 `MessageEntity.text`，不涉及事件行

---

## 参考

- [Codex send_message_to_user_async.rs](../../dev/projects/ai/agent/open-source/codex/codex-rs/core/src/tools/handlers/send_message_to_user_async.rs) — `emit_turn_item_started` / `emit_turn_item_completed` 立即写入的参考
- [Codex user_messaging.rs](../../dev/projects/ai/agent/open-source/codex/codex-rs/core/src/tools/user_messaging.rs) — `capture_delivery` 在工具返回时立即持久化
- [Turn 执行引擎](TURN_ENGINE_DESIGN.md) — TurnExecutionRecord / TurnTask 分层，步骤一已完成
- [Agent 能力设计](AGENT_CAPABILITIES_DESIGN.md) — report_progress / ask_user 工具
