# 手机端 Agent 增强能力方案

2026-12-10 提案。2026-12-12 双端已实现主动汇报、同轮工具结果恢复与创作提交保护。下文其余能力仍为设计目标。当前行为及边界见 [F_11](features/F_11_mobile-agent.md#工具调用中断与恢复)。

依托 [Turn 执行引擎](TURN_ENGINE_DESIGN.md)的分层结构，在手机上补齐五项 Agent 核心能力：中断恢复、Agent 主动通信（Ask User + Report Progress）、长任务进度可见、跨轮持续任务。这些能力对齐移动端的真实约束，不引入 PC 端才有意义的能力（代码执行、多 Agent 树、沙箱权限）。

---

## 一、中断恢复

### 现状与目标

进程被杀后，`TurnExecutionRecord.phase` 保存了中断位置（已在步骤一实现）。目标是在 App 重启后，消息列表里未完成的 turn 能显示中断状态，用户可以主动点击恢复，而不是让一条 `.streaming` 消息永远卡在那里。

### 行为契约

**中断检测**：App 启动时，扫描所有 `status == .streaming` 的助手消息。按 `executionRecord.phase` 分类：
- `.finished` → 实际已完成但状态未更新，直接修正为 `.completed`
- `.modelRequest` / `.contextAssembly` → 文字流中断，显示为 `.interrupted`（新增状态）
- `.creation` → 创作阶段中断，显示为 `.interrupted`，但保留已完成的素材（`media` 字段有内容）
- `nil`（旧消息无 record）→ 显示为 `.failed`，沿用现有行为

**UI 状态**：`.interrupted` 消息在气泡底部显示"任务中断，点击继续"。这是消息本身的操作按钮，不依赖生成式 UI。

**恢复逻辑**：用户点击"继续"后，`TurnExecutor` 读取 record：
- `phase == .modelRequest` 或更早 → 从头重新执行整个 turn（已完成的上下文组装代价不大）
- `phase == .creation` → 从 `ToolDispatchLedger` 读取未完成的创作步骤，只补剩余步骤，跳过已完成的

**验收**
| 场景 | 预期 |
| --- | --- |
| 文字流中途强杀进程 | 重启后消息显示中断状态，点击继续能重新发出模型请求并完成 |
| 生图完成后强杀进程（视频未提交） | 重启后只补提交视频步骤，不重新生图 |
| 视频已提交后强杀进程 | 重启后走 `resumeVideo` 查询已有任务 ID，不重新提交 |
| 旧消息（无 record 字段） | 显示为失败，不崩溃，不尝试恢复 |

---

## 二、Agent 主动通信：Ask User 与 Report Progress

这两个工具共同构成 Agent 在多步骤任务中与用户沟通的机制，对应 Codex 的 `request_user_input` 和 `send_message_to_user`。两者的本质区别：

| 工具 | 模型调用后 | 任务状态 | 用户必须操作 |
|---|---|---|---|
| `ask_user` | 任务挂起，等回答 | `.waitingForUser` | 是，回答后继续 |
| `report_progress` | 任务继续，不等待 | `.streaming`（不变） | 否，只是告知 |

有了这两个工具，模型可以在多轮作业中主动汇报进度，实现类似 Codex 的交互模式：

```
用户："帮我调研近期国内 AI 应用融资情况，整理成报告"

模型：[调用 search_web]
模型：[调用 report_progress] → "已搜索到 15 条资讯，正在筛选近 3 个月的融资事件…"
模型：[调用 fetch_page × 3]
模型：[调用 report_progress] → "已读取 3 篇深度报道，发现 12 起融资，正在整理金额和轮次…"
模型：[输出正式回复]           → 完整报告
```

**两个工具都不依赖生成式 UI**，渲染均为原生组件，`allowsGenerativeUI` 开关对它们无效。

---

### 2a. Ask User（结构化追问）

#### 设计原则

Ask User 是 Agent 能力的一部分，即使用户关闭了生成式 UI 开关，模型也应该能暂停任务等待用户回答。实现方式是在 `ChatResponseDetails` 里引入一个独立字段，UI 层读取这个字段渲染原生卡片。

#### 数据结构

```
AgentQuestion（新增，写入 ChatResponseDetails.pendingQuestion）
├── id: String                // 用于匹配用户回答
├── text: String              // 问题正文，模型生成
├── options: [String]?        // 可选的选项列表（nil 表示自由输入）
└── kind: QuestionKind
      .missingInput           // 缺少必要输入（如参考图）
      .clarification          // 意图不明确
      .confirmation           // 执行前确认（高风险操作）
```

#### 执行流程

```
ReplyTask 执行中
  ↓
模型调用 ask_user 工具
  ↓
客户端挂起当前 turn：
  - assistantMessage.status = .waitingForUser（新增状态）
  - responseDetails.pendingQuestion = AgentQuestion(...)
  - 持久化
  ↓
UI 渲染原生 Ask User 卡片（原生 SwiftUI / Compose 组件，非 OpenUI）
  ↓
用户点击选项或提交文字
  ↓
客户端把答案追加为用户消息（带 parentMessageID 指向当前助手消息）
重置 assistantMessage.status = .streaming
恢复 ReplyTask（从 ask_user tool result 继续 react loop）
```

#### ask_user 工具 spec

```json
{
  "name": "ask_user",
  "description": "向用户提问并暂停当前任务，等待回答后继续。用于缺少必要输入（如参考图片、目标数量）或需要用户确认的场景。不要用于礼貌性询问，只在无法继续时调用。",
  "parameters": {
    "question": "string — 向用户呈现的问题，简洁直接",
    "options": "string[] | null — 预设选项；null 时用户自由输入",
    "kind": "missing_input | clarification | confirmation"
  }
}
```

#### UI 卡片规范

原生卡片，不经过 OpenUI 渲染管线：

```
┌─────────────────────────────────────┐
│  🤔  你想用哪张图作为参考？          │
│                                      │
│  ┌──────────┐  ┌──────────────────┐  │
│  │ 上传图片  │  │  从历史消息选择  │  │
│  └──────────┘  └──────────────────┘  │
│          或输入图片链接               │
│  ┌────────────────────────────────┐  │
│  │                                │  │
│  └────────────────────────────────┘  │
│                        [确认]        │
└─────────────────────────────────────┘
```

- 有 `options` 时渲染按钮列表，`options` 为 null 时只显示文本输入框
- 卡片出现时输入框禁用（发送按钮置灰），避免用户绕过卡片直接发新消息
- 用户回答后卡片折叠为已回答状态，不可修改

#### 对现有状态机的修改

```
MessageStatus 新增：
  .waitingForUser  // 任务已挂起，等待用户回答 Ask User 卡片

TurnPhase 新增：
  .waitingForUser  // 对应 executionRecord.phase

TurnExecutionRecord 新增：
  pendingQuestion: AgentQuestion?  // 写入时同步写入 responseDetails
```

#### 验收
| 场景 | 预期 |
| --- | --- |
| 模型调用 ask_user（有选项）| 消息变为 waitingForUser，显示选项卡片，输入框禁用 |
| 用户点选项 | 追加用户消息，任务继续，react loop 收到 tool result |
| 生成式 UI 关闭时 | 卡片仍然正常显示（原生组件） |
| 用户在卡片回答前关闭 App | 重启后卡片仍然可见，可继续回答 |
| ask_user 中途强杀进程 | 重启后 status = waitingForUser，卡片可见，用户回答后恢复任务 |

---

### 2b. Report Progress（主动汇报）

当前事件流架构下的双端实施顺序和验收条件见 [Agent 主动汇报与执行过程 TODO](AGENT_PROGRESS_TODO.md)。

#### 设计原则

模型可以在不打断任务的情况下向用户发送一条消息，告知已完成什么、下一步要做什么。这让长任务具备"边做边说"的体验，不需要用户等到最后才看到结果。

#### 数据结构

```
AgentProgressReport（新增，写入助手消息 responseDetails 或作为独立条目）
├── id: String
└── text: String              // 汇报内容，模型生成
```

进度汇报以**独立的助手消息**写入对话，区别于正式回复：

```
MessageKind（新增字段，写入 MessageEntity）
  .reply         // 正式回复（现有行为）
  .progressReport  // 进度汇报，不计入历史上下文
```

`.progressReport` 消息在历史组装时不加入发给模型的 messages（避免污染上下文），但在 UI 里正常显示，气泡样式轻量化（无操作按钮，时间戳较小）。

#### report_progress 工具 spec

```json
{
  "name": "report_progress",
  "description": "向用户发送一条进度消息，然后继续执行任务。用于多步骤任务中告知用户当前阶段和下一步计划。不要在任务完成后调用，完成后直接输出正式回复即可。message 字段可以包含 Markdown 和 OpenUI 程序块，渲染方式与正式回复相同。",
  "parameters": {
    "message": "string — 发给用户的进度说明，可含 Markdown 或 OpenUI 卡片"
  }
}
```

**与生成式 UI 的兼容性**：`message` 字段走同一套 Markdown 解析和 OpenUI 渲染管线——有程序块就渲染卡片，没有就显示纯文本气泡。生成式 UI 开关只控制正式回复是否注入卡片提示词，对 `report_progress` 的渲染无影响。唯一约束：进度消息不加入历史上下文（`kind = .progressReport`），模型在后续决策里看不到它的内容，包括卡片数据。需要后续轮次复用的数据应放进 tool result 或正式回复，不要只放在进度卡片里。

#### 执行流程

```
ReplyTask 执行中（react loop 进行中）
  ↓
模型调用 report_progress 工具
  ↓
客户端：
  - 创建新的助手消息（kind = .progressReport，status = .completed）
  - 写入数据库
  - UI 立即渲染这条消息
  - 返回 tool result：{ "status": "delivered" }
  ↓
react loop 继续，任务不停止
```

#### UI 样式

进度汇报气泡与正式回复气泡区分：

```
┌─────────────────────────────────────┐
│  💬  已搜索到 15 条资讯，正在筛选   │  ← 轻量气泡，无操作按钮
│      近 3 个月的融资事件…           │
│                           16:34:21  │
└─────────────────────────────────────┘
```

#### 验收
| 场景 | 预期 |
| --- | --- |
| 模型调用 report_progress | 对话里立即出现进度消息，任务不停止 |
| 生成式 UI 关闭 | 进度消息仍然显示（原生气泡） |
| 进度消息不加入下一轮上下文 | 发给模型的 messages 里不含 progressReport 消息 |
| 多条进度消息 | 依次显示在正式回复前，历史对话里保留 |

---

## 三、长任务进度可见

### 现状与目标

现在的进度通过 `statusText`（顶部状态栏文字）和 `activityTimeline`（活动时间线）两个机制展示，但两者都是事件流，不是"步骤列表"。用户看不出"还有几步"，对长任务没有掌控感。

目标：在创作类任务（搜图 → 生图 → 生视频这类多步骤 turn）中，渲染一个轻量的原生步骤卡，让用户知道进行到哪步、还有几步。

### 数据结构

复用已有的 `StepRecord`（`TurnExecutionRecord.steps`），新增渲染相关字段：

```
StepRecord 补充字段：
├── displayLabel: String?    // 给用户看的步骤名，如"搜索参考图"
├── completedAt: Date?       // 完成时间，用于展示耗时
└── mediaId: String?         // 如果这步产出了素材，记录素材 ID
```

### 进度卡触发条件

**只在以下场景显示进度卡**，不干扰普通对话：
1. `fallbackCreation != nil`（planner 识别的创作计划，确定有多步骤）
2. 模型在 react loop 里连续派发了 ≥ 2 个工具调用（动态判断）

触发后，在当前流式消息上方（或消息气泡内顶部）渲染步骤列表：

```
┌─────────────────────────────────────┐
│  正在执行创作任务                    │
│                                      │
│  ✅ 搜索参考图  (1.2s)               │
│  ✅ 整理提示词  (0.8s)               │
│  ⏳ 生成图片…                        │
│  ○  提交视频任务                     │
└─────────────────────────────────────┘
```

- ✅ 已完成步骤显示耗时
- ⏳ 进行中步骤动态指示
- ○ 待执行步骤置灰

**任务完成后**，进度卡折叠为一行摘要（"完成：搜图 · 生图 · 生视频，共 42s"），保留在消息气泡里可展开。

### 实现路径

1. `ReplyTask` 在每个阶段开始/结束时调用 `record.begin(kind)` / `record.finish(kind)`（已有 API）
2. `ReplyTask` 在 `beginStep` 时补填 `displayLabel`（按 `StepKind` 映射固定文案）
3. iOS `ConversationView` 和 Android `ChatScreen` 读取 `liveResponseDetails?.executionRecord?.steps` 渲染进度卡
4. 进度卡是独立的原生组件，不经过 OpenUI

### 验收
| 场景 | 预期 |
| --- | --- |
| 单步普通回复 | 不显示进度卡 |
| 生图任务（搜图+生图两步）| 显示进度卡，两步依次变绿 |
| 生图+视频（三步）| 进度卡三步，视频排队时显示"等待服务端…" |
| 任务完成 | 进度卡折叠为摘要行 |

---

## 四、跨轮持续任务

### 范围

**只针对视频生成场景**。这是唯一一个任务执行时间超出单次对话交互、需要在后续对话里恢复的场景。其他多步骤任务（搜图→生图）在单轮 react loop 里就能完成，不需要跨轮机制。

### 现有基础

`SubmittedVideoTask`（任务 ID + 查询端点）已保存在 `responseDetails.videoTask`。`resumeVideo` 方法已实现查询逻辑。**缺的是自动触发**：现在用户需要手动点击"查询视频"按钮，App 才会查询。

### 目标行为

**后台轮询（App 在前台）**：视频任务提交后，`ChatSessionController` / `ChatViewModel` 在后台启动轮询（每 10 秒），App 进前台时自动触发。轮询结果通过现有 `resumeVideo` 路径写入消息。

**重启恢复**：App 启动时，扫描所有 `responseDetails.videoTask != nil` 的消息，自动在后台开始查询（无需用户操作）。

**跨对话持久**：用户切换到其他对话，回来后如果视频已完成，消息自动更新为完成状态（现在已部分支持，补全自动触发部分）。

**通知**（可选，第二阶段）：视频完成时推送本地通知，用户在后台也能知道。

### 状态流转

```
提交视频后：
  assistantMessage.status = .streaming
  responseDetails.videoTask = SubmittedVideoTask(id, endpoint)
  TurnPhase = .creation（已实现）

轮询中：
  videoTask 保持，每次查询更新 activityTimeline 里的 createVideo 活动

完成：
  assistantMessage.status = .completed
  responseDetails.videoTask = nil
  responseDetails.media 追加视频结果

超时（120次轮询后）：
  assistantMessage.status = .interrupted
  UI 显示"视频仍在生成，可稍后手动查询"
```

### 自动触发时机

| 时机 | 操作 |
| --- | --- |
| App 进前台（`scenePhase == .active`）| 扫描所有待查询任务，启动轮询 |
| 用户打开某个对话 | 检查该对话是否有待查询任务，启动轮询 |
| 视频提交成功时 | 立即启动轮询 |

### 验收
| 场景 | 预期 |
| --- | --- |
| 视频提交后不操作 | 10 秒内自动开始轮询，进度更新可见 |
| 视频提交后退出 App，重启 | 重启后自动恢复轮询，无需用户点击 |
| 视频提交后切换对话，视频完成 | 返回该对话时消息已显示完成状态 |
| 服务端返回失败 | 消息标记 interrupted，保留任务 ID，用户可手动重试 |

---

## 五项能力的依赖关系

```
中断恢复（依赖步骤一的 TurnExecutionRecord）
    └── 是 Ask User 的前提（需要 waitingForUser 状态可持久化）

Agent 主动通信
    ├── Ask User：依赖中断恢复的状态持久化；需加 ask_user 工具
    └── Report Progress：独立，不依赖其他能力；需加 report_progress 工具
        └── 可嵌入 OpenUI 卡片，走同一渲染管线，不受生成式 UI 开关影响

长任务进度可见
    └── 依赖 StepRecord.displayLabel 补充（TurnExecutionRecord 已有骨架）
    └── 独立 UI 组件，不依赖其他能力

跨轮持续任务（视频）
    └── 现有 resumeVideo 路径已完整，只补自动触发逻辑
    └── 不依赖其他能力，可独立实现
```

**建议实施顺序**：跨轮持续任务（改动最小） → Report Progress（工具+轻量消息写入，独立） → 长任务进度可见（UI 层）→ 中断恢复（状态机改动） → Ask User（依赖中断恢复）。

---

## 参考

- [Turn 执行引擎提案](TURN_ENGINE_DESIGN.md) — TurnExecutionRecord / StepRecord / TurnPhase 定义
- [F_09 视频生成与任务恢复](features/F_09_video-generation.md) — resumeVideo 现有路径
- [F_11 手机端 Agent 执行与素材](features/F_11_mobile-agent.md) — 中断恢复待验收场景
- Codex `request_user_input` / `send_message_to_user` tool spec — Ask User / Report Progress 设计参考
