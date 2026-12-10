# 端内 Turn 执行引擎

提案中，尚未实施。2026-12-10。iOS、Android。

当前 `DirectTurnExecutor` 把路由、上下文组装、工具调用和创作编排挤在一个过程式函数里，进程中断时中间状态全部丢失，planner 兜底与模型工具调用靠手写变量对账。本文描述把执行路径改造为可持久化、可恢复的分层引擎，不改动 Provider 层的 tool loop。[手机端架构](MOBILE_AGENT_DESIGN.md) · [F_11 执行与素材](features/F_11_mobile-agent.md)

## 现状与问题

### 执行层塌缩

[TurnExecutor.swift](../PaperButterfly/Features/Chat/TurnExecutor.swift) 和 [DirectTurnExecutor.kt](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt) 承担意图路由、上下文组装、图片理解、网页抓取、模型请求、创作派发六个职责，各路径通过提前 `return` 分叉，不同意图之间的分支逻辑耦合在同一函数。

### 状态不可持久化

一次 turn 的执行进度保存在局部变量里：

```swift
// TurnExecutor.swift 散落的关键状态
var toolLoopStopped = false
var dispatched: Set<CreatedMedia.Kind> = []
var fetchedPages: [WebPageFetchResult] = []
var imageSearch: ImageDisplaySearchResult?
var displayImages: [ChatWebImage] = []
```

进程被杀后这些全部丢失，无法区分"模型请求前"和"创作进行中"两种中断，用户只能重新发送。

### 工具账本分裂

planner 识别的创作意图（`fallbackCreation`）和模型主动调用工具（`creationTools`）各走一条路径，用 `dispatched` set 和 `toolLoopStopped` 布尔值手动对账，双端独立维护同一段补丁逻辑：

```kotlin
// DirectTurnExecutor.kt 创作兜底
if (fallbackCreation != null && !toolLoopStopped) {
    val remaining = fallbackCreation.steps.filterNot { it.mediaKind in dispatched }
    if (remaining.isNotEmpty() && (dispatched.isEmpty() || generatedImage != null)) { ... }
}
```

Swift 端有逐行对应的相同结构。

### Provider 层 tool loop 是正确的

[OpenAICompatibleProvider.swift:214](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAICompatibleProvider.swift) 实现了完整的 react 循环（采样 → tool call → 追加结果 → 再采样），`ToolLoopDetector` 按 DeerFlow v2.0.0 参考阈值处理重复（第 3 次警告、第 5 次终止）。这部分不动。

---

## 目标

把 `DirectTurnExecutor` 改造为三层结构：

```
TurnRouter               路由：识别意图，选择 TurnTask
  └── TurnTask           执行：每类意图一个独立类型
        └── Provider     循环：react loop，不改动
```

同时引入两个结构化对象：

- **`TurnExecutionRecord`**：持久化 turn 进度，支持中断后恢复。
- **`ToolDispatchLedger`**：统一工具账本，替代 `dispatched` + `toolLoopStopped`。

---

## 核心设计

### 意图路由改为模型驱动（废除正则前置识别）

Codex 没有 intent classification 层：所有用户输入统一进入 turn loop，模型通过 system prompt 里的工具说明和 `ToolLoopDetector` 的循环约束，自己决定调用哪个工具。所谓"意图识别"就是模型的第一轮 tool call。它保留了两个客户端快捷路径（slash command、slash-command parsing），但那是对显式 `/命令` 前缀的解析，不是对自然语言的正则猜测。

PaperButterfly 沿同样方向改造。`ChatTurnPlanner` 的 300 行正则（创作意图、图片选择、能力询问的 pattern 匹配）废弃，意图判断移入模型的 tool call 决策：

```
用户消息
  └── 统一进入 ReplyTask
        └── ChatRequest.tools = [searchImages, fetchPage, inspectImage,
                                 generateImage, generateVideo, answer]
        └── 模型第一轮 tool call 即意图声明
```

正则层此前承担的三类判断的去向：

| 原正则职责 | 新去向 |
| --- | --- |
| 创作意图识别（"画一只猫"） | 模型调用 `generateImage` / `generateVideo` 工具 |
| 图片选择（"第六张"） | `GalleryManifest` 内容随上下文提供，模型在工具参数里指明素材 ID |
| 能力询问（"你能生图吗"） | system prompt 中写明当前已配置的能力清单，模型直接文字回答 |
| 联网限制（ChatWebTurn） | 保留——这是用户的显式开关，不是猜测的意图，改为不联网时不下发 search 工具 |

保留的最小客户端判断（对齐 Codex 的 slash 模式）：

- 用户显式关闭联网 → 从本轮 `ChatRequest.tools` 中移除 `searchImages` / `fetchPage`
- 媒体服务未配置 → 从工具列表移除对应创作工具（或按 capability 罗列让模型文字回复）
- `imagesOnly` 图片预搜快捷路径 → 评估后删除，统一走模型决策（见"取舍"）

**取舍**：图片预搜路径删除后，"搜六张滕王阁照片"这类请求会多一轮模型往返（模型先发起 `searchImages` tool call，客户端执行后返回结果，模型再组织回复）。预计增加 1-3 秒首字延迟，换取：意图判断与实际执行始终一致（正则误判"画"字导致的错误创作路径消失）、双端不再各维护一份 300 行正则、新意图（新工具）无需改正则。

### TurnExecutionRecord

写入每条助手消息的 `responseDetails` 字段（iOS SwiftData / Android Room），与消息一起持久化。

```
TurnExecutionRecord
├── phase: TurnPhase          // 当前所处阶段
├── steps: [StepRecord]       // 已执行和进行中的步骤
├── interrupted: Bool         // 是否因中断退出
└── budgetUsed: Int           // 本轮已消耗 token 估算

TurnPhase
  .prefetch          // 图片预搜阶段（imagesOnly 快速路径）
  .contextAssembly   // 上下文组装：图片理解、网页抓取
  .modelRequest      // 已进入 Provider 的 react loop
  .creation          // Provider 结束后的兜底创作步骤
  .finished          // 正常完成

StepRecord
├── kind: StepKind            // .pageFetch | .imageSearch | .imageUnderstanding
│                             // | .modelRequest | .imageCreation | .videoCreation
├── status: .pending | .running | .completed | .failed
├── startedAt: Date?
└── summary: String?          // 可展示给用户的简短描述
```

恢复逻辑：turn 开始前读取上一次的 record，`phase == .modelRequest` 表示模型请求前中断，从头执行；`phase == .creation` 表示创作阶段中断，跳过已 `.completed` 的步骤，只补 `.pending` 或 `.failed` 步骤。

### TurnTask 分层

`DirectTurnExecutor` 降级为路由入口，各意图改写为独立类型：

```swift
// iOS
protocol TurnTask {
    func execute(_ turn: PersistedChatTurn, in session: ChatSessionController,
                 record: inout TurnExecutionRecord) async throws
}

struct ReplyTask: TurnTask { }          // 普通回复 + 联网搜索 + 图片理解
struct CreationTask: TurnTask { }       // 图片生成 + 视频生成
struct CapabilityQueryTask: TurnTask { } // 能力询问
```

```kotlin
// Android
interface TurnTask {
    suspend fun execute(
        userMessage: MessageEntity,
        assistantMessage: MessageEntity,
        record: TurnExecutionRecord
    )
}

class ReplyTask(...) : TurnTask
class CreationTask(...) : TurnTask
class CapabilityQueryTask(...) : TurnTask
```

`ChatTurnPlanner` 的正则路由结果直接映射到 task 类型，`DirectTurnExecutor` 自身不再包含业务逻辑。

### ToolDispatchLedger

替代 `dispatched: Set<CreatedMedia.Kind>` 和 `toolLoopStopped: Bool` 两个配合使用的变量。

```swift
// iOS
struct ToolDispatchLedger {
    private(set) var entries: [ToolDispatchEntry] = []

    mutating func record(_ kind: CreatedMedia.Kind, trigger: DispatchTrigger) -> ToolDispatchEntry
    func firstPending(kind: CreatedMedia.Kind) -> ToolDispatchEntry?
    mutating func complete(_ id: UUID, output: ToolOutput)
    mutating func fail(_ id: UUID, reason: String)

    // 替代 toolLoopStopped 判断
    var modelInitiatedAny: Bool { entries.contains { $0.trigger == .modelRequested } }
}

struct ToolDispatchEntry {
    let id: UUID
    let kind: CreatedMedia.Kind
    let trigger: DispatchTrigger     // .plannerFallback | .modelRequested
    var status: DispatchStatus       // .pending | .running | .completed | .failed
    var output: ToolOutput?
}
```

兜底创作逻辑变为：

```swift
// 替代现有的 fallbackCreation + !toolLoopStopped + dispatched 三方配合
let remaining = fallbackCreation?.steps.filter {
    ledger.firstPending(kind: $0.mediaKind) == nil
        && !ledger.entries.contains { $0.kind == $0.mediaKind && $0.status == .completed }
}
```

账本写入 `TurnExecutionRecord.steps`，随消息持久化，恢复时可重建 ledger 状态。

---

## 双端实现路径

### iOS

| 文件 | 变化 |
| --- | --- |
| [TurnExecutor.swift](../PaperButterfly/Features/Chat/TurnExecutor.swift) | `DirectTurnExecutor` 保留协议，内部改为路由到 task |
| `TurnExecutionRecord.swift`（新增） | 定义 record 结构，提供 SwiftData 序列化 |
| `ReplyTask.swift`（新增） | 从 `DirectTurnExecutor.runChatReply` 迁移 |
| `CreationTask.swift`（新增） | 从 `session.executeCreation` 调用路径迁移 |
| `ToolDispatchLedger.swift`（新增） | 替代 `dispatched` set |
| [ChatSessionController.swift](../PaperButterfly/Features/Chat/ChatSessionController.swift) | `handle(event:)` 更新 record phase |

### Android

| 文件 | 变化 |
| --- | --- |
| [DirectTurnExecutor.kt](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt) | `execute()` 改为路由到 task |
| `TurnExecutionRecord.kt`（新增，`domain/`） | 定义 record，提供 Room JSON 列序列化 |
| `ReplyTask.kt`（新增，`ui/chat/`） | 从 `DirectTurnExecutor.execute` 迁移 |
| `CreationTask.kt`（新增，`ui/chat/`） | 从 `executeCreation` 调用路径迁移 |
| `ToolDispatchLedger.kt`（新增，`domain/`） | 替代 `dispatched` set |

两端的 `TurnExecutionRecord` 字段名和枚举值保持对齐，以便日后共享测试样例。

## 意图路由改造（已完成，2026-12-10）

原有的 `ChatTurnPlanner` 以 300 行正则做前置意图识别，问题在于无法处理组合意图（如"搜几张剧照再生一幅油画"——正则只识别"搜图"，`imagesOnly` 快捷路径直接结束 turn，生图请求永远到不了模型）。

**已实施的改动**：

- `ChatTurnPlanner.plan()` 删除 `creationSteps`/`allowsModelCreation`/`isImageCommand`/`isVideoCommand` 等正则判断，永远返回 `.reply` 或 `.mediaAvailability`
- `ReplyTask` 删除 `imagesOnly` 快捷路径和 `fallbackCreation` 兜底步骤
- `creationTools.allowExecution` 永远为 `true`，模型自己决定何时调用工具
- `cardPrompt` 不再依赖 `fallbackCreation` 条件

**保留的解析**：
- `ImageSelection.resolve`：按"第六张"/"上一张"解析 `GalleryManifest` 中的素材 ID，不是意图猜测
- `ChatWebTurn`：联网开关解析，不是意图猜测
- `ChatTurnPlanner.planTool`：供模型工具调用时使用，根据工具类型和上下文构建 `ChatCreationPlan`

**修复效果**：用户发"帮我调研'断背山'，搜几张剧照，再生一幅油画风格的图片"，模型现在可以完整执行：先 `search_images`，再 `generate_image`，不再被 `imagesOnly` 路径截断。

---

## 重构顺序（已完成）

四步均已在 `feature/turn-engine` 分支实施，Android 单测全部通过，iOS App target 编译通过。

以下为原始验收条件记录，作为后续回归参考：

### 步骤一：TurnExecutionRecord 外显化

把现有局部状态迁移到 record，写入 `responseDetails`，不改变执行逻辑。

**验收**

| 场景 | 操作 | 预期 |
| --- | --- | --- |
| 正常完成的 turn | 完成后读取消息的 responseDetails | record.phase == .finished，steps 包含本轮执行过的步骤 |
| 进程强杀后重启 | 在模型请求期间强杀进程，重启 App | 能从消息读回 record，phase 和已完成 steps 与杀进程前一致 |
| 旧消息（无 record） | 读取改动前保存的消息 | record 为 nil 或默认值，不崩溃，消息内容正常显示 |

### 步骤二：TurnTask 分层

拆出 `ReplyTask`、`CreationTask`、`CapabilityQueryTask`，`DirectTurnExecutor.execute` 改为路由。

**验收**

| 场景 | 操作 | 预期 |
| --- | --- | --- |
| 普通联网回复 | 发送"介绍一下深度学习"（开启联网）| 路由到 ReplyTask，回复与重构前一致 |
| 生图请求 | 发送"画一只白猫" | 路由到 CreationTask，生图正常完成 |
| 能力询问 | 发送"你能生图吗？" | 路由到 CapabilityQueryTask，能力说明正常返回 |
| 现有单元测试 | 运行 ChatTurnPlannerTest、ChatWebTurnTest | 全部通过，不引入新失败 |

### 步骤三：ToolDispatchLedger 统一工具账本

引入 ledger，替代 `dispatched` + `toolLoopStopped`，账本写入 record。

**验收**

| 场景 | 操作 | 预期 |
| --- | --- | --- |
| 搜图 → 看图 → 生图 → 图生视频 | 完整链路操作 | 账本记录四种 step，每步 status 正确，无重复执行 |
| 模型主动调用生图工具 | 直接发"画一朵玫瑰" | ledger.modelInitiatedAny == true，兜底步骤不重复执行 |
| planner 兜底触发生图 | 发送生图指令，模型未主动调用工具 | ledger 中触发来源为 .plannerFallback，兜底步骤正确执行 |
| 账本持久化 | 生图完成后强杀进程，重启 | 从 record.steps 重建 ledger，已完成的步骤不重新执行 |

### 步骤四：中断恢复路径

turn 开始前检查 record，从 phase 和 steps 决定恢复起点。

**验收**（对应 [MOBILE_AGENT_DESIGN.md 中断表格](MOBILE_AGENT_DESIGN.md#进程中断与恢复)）

| 中断情形 | 操作 | 预期 |
| --- | --- | --- |
| 文字流中途中断（contextAssembly 阶段） | 网页抓取期间强杀进程 | 重启后 phase == .contextAssembly，从头执行本 turn |
| 创作进行中中断（creation 阶段，生图完成、视频未发） | 生图完成后、视频请求前强杀进程 | 重启后 phase == .creation，ledger 显示生图 .completed、视频 .pending，只补视频步骤 |
| 视频厂商已接单（已保存任务 ID） | 视频提交后强杀进程 | 重启后从 SubmittedVideoTask 恢复查询，不重新提交；验证厂商提交次数为 1 |
| 外部生成提交状态未知 | 模拟提交后、落库前中断 | 受理状态标为待核对，让用户决定是否重新提交；不自动重提 |

---

## 不在本提案范围内的改动

- **ChatTurnPlanner 正则意图识别**：已废弃并删除（见"意图路由改造"节）。保留 `ImageSelection.resolve` 和 `ChatWebTurn`，这两者不是意图猜测。
- **Provider 层 tool loop 和 ToolLoopDetector**：逻辑正确，不改动。
- **ChatTurnContext / TurnContextBuilder**：作为独立工作项，参考 [MOBILE_AGENT_DESIGN.md](MOBILE_AGENT_DESIGN.md#代码职责) 的"优先整理上下文"条目推进，与本提案步骤可并行。
- **Multi-agent 树**：单 agent 单对话，不引入子 agent 分叉机制。

---

## 参考

- [Codex codex-rs/core/src/state/turn.rs](../../dev/projects/ai/agent/open-source/codex/codex-rs/core/src/state/turn.rs) — `ActiveTurn`、`TurnState`、`RunningTask` 分层参考
- [Codex codex-rs/core/src/tasks/regular.rs](../../dev/projects/ai/agent/open-source/codex/codex-rs/core/src/tasks/regular.rs) — `RegularTask` 作为独立类型实现 `SessionTask` trait 的结构参考
- [Codex codex-rs/core/src/tools/hosted_spec.rs](../../dev/projects/ai/agent/open-source/codex/codex-rs/core/src/tools/hosted_spec.rs) — 工具按配置开关注入 turn 的方式：Codex 不做前置意图识别，由工具列表本身限定模型可走的路径
- [Codex codex-rs/core/src/tools/spec_plan.rs](../../dev/projects/ai/agent/open-source/codex/codex-rs/core/src/tools/spec_plan.rs) — `build_tool_router`：工具注册表在 turn 开始时构建，不存在意图分类层
- [DeerFlow v2.0.0 loop_detection_config.py](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/packages/harness/deerflow/config/loop_detection_config.py#L25-L64) — 循环检测阈值参考，已在 ToolLoopDetector 实现
