# 已撤销提案 · PaperButterfly 自建 Gateway

**2026-12-01 决策归档。** 产品采用手机独立使用、无需额外部署的方案。原提案 B–E 的服务端、配对、远端运行与事件补发路线已撤销。阶段 A 落地的执行入口、图库引用和旧库兼容由手机端继续使用。[现行架构](MOBILE_AGENT_DESIGN.md) · [实施记录](features/F_11_mobile-agent.md)

以下保留当时的技术提案和阶段命名，供追溯历史设计及协议样例。

## 1. 从一条用户请求看架构

用户先说“搜六张滕王阁的照片”，接着问“第六张里有哪些建筑特征”，最后说“只把这张做成视频”。手机最清楚用户看到了什么顺序。主 Agent 负责决定搜、看、生成的先后。工作区负责让三次操作指向同一张图。Gateway 负责在手机离线期间完成已提交的任务。

![选中一张搜索结果、生成视频和恢复订阅的时序](assets/gateway-video-sequence.png)

1. 搜图工具返回六个带 ID 的候选项、来源和缩略图。手机结合正文图卡布局，冻结本条回复的最终展示顺序。假设搜图返回的第二项出现在界面第六位，之后“第六张”就绑定第二项的素材 ID。
2. 看图时读取所选素材。主模型支持视觉就直接看。纯文本主模型从视觉助手取得带素材 ID 的观察。问答消息保留引用关系，只含观察文字的回答不覆盖上一组图库。
3. 图生视频时，手机提交选定的素材 ID、来源消息和展示位置。Gateway 取出已固定的原图，或首次取得原图并落盘，再把它交给生成服务。生成工具登记输入素材和输出视频之间的关系。
4. 手机退出页面只断开订阅。Gateway 持续跟踪视频作业。手机回到前台后读取同一运行的新事件，下载产物并写回原来的回复。新一轮对话可以引用该产物。

### 运行方式与上游取舍

可靠模式采用**一个 Gateway 进程、一个持久库、一份文件工作区**。建议 Python 3.12、FastAPI、LangGraph、SQLite WAL 和本地文件目录，适合个人 Mac 或 NAS 单实例。运行图用 LangGraph 的 `StateGraph` 组装，节点只装入手机产品开放的工具。复用 DeerFlow 2.0.0 的主 Agent 循环、按轮装配上下文、会话工作区与可选委派设计。首版由 PaperButterfly 自己维护移动端 API、工作区 ID 和作业账本。选择这个边界是因为客户端需要本机主存储、可恢复的事件序号、可验证的图库顺序以及付费任务防重复。这些语义需要落在我们自己的事务里。[DeerFlow 主 Agent 组装](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/packages/harness/deerflow/agents/lead_agent/agent.py#L517-L539) · [官方会话目录](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/packages/harness/deerflow/config/paths.py#L226-L268) · [产品存储约定](PRODUCT_PLAN.md#存储原则)

两端保留现有直连执行器。每次发送前固定执行模式和 Gateway 实例。正在运行的任务持续使用原模式。可靠模式的模型地址须从 Gateway 可达，Gateway 使用部署者配置的模型档案和密钥引用。手机保留直连档案和本机密钥。配对时手机选择 Gateway 上的档案，设置页可对该档案发起服务端连通性测试。模型地址或密钥从手机迁往服务器属于单独的显式配置操作。

## 2. 代码落点与依赖方向

以下目录是新增代码的建议归属。HTTP 路由只依赖应用服务，领域对象用构造参数接收数据库、模型客户端和存储实现。SwiftUI 与 Compose 都通过本地消息投影渲染界面。

| 拟建文件或模块 | 核心类和方法 | 设计模式与选择原因 |
| --- | --- | --- |
| `gateway/app/api/tasks.py`、`runs/service.py` | `RunService.create(command)`、`cancel(run_id)`、`snapshot(run_id)`、`ack(run_id, receipt)` | **应用服务 / 门面**。创建、取消、同步确认共用同一状态机。HTTP 和 SSE 处理器均不负责驱动模型。 |
| `gateway/app/agent/graph.py` | `AgentGraph.compile(deps, checkpointer)`、`advance(run_id)` | **显式状态机**。节点依次准备上下文、调用主模型、分派工具、等待外部作业、生成最终答复。依赖工具结果的步骤回到主模型。确定性的恢复直接进入登记过的步骤。 |
| `gateway/app/agent/context.py` | `ContextBuilder.build(turn, state, budget) -> ModelInput` | **Builder**。在一个地方把用户请求、历史、引用和证据投影成某次模型调用的输入。裁剪规则可脱离模型做测试。 |
| `gateway/app/agent/tools.py` | `ToolRegistry.allowed(capabilities, policy)`、`Tool.invoke(args, ctx) -> ToolResult` | **命令 + 注册表**。每个工具定义参数、可产生的副作用和结果结构。模型调用、短路径与后续委派共用相同校验和执行入口。 |
| `gateway/app/workspace/store.py` | `WorkspaceStore.register_candidate(...)`、`materialize(ref)`、`publish(...)`、`restore(...)` | **Repository**。模型和工具用素材 ID，文件路径、下载、哈希校验、临时保存与回收都留在存储层。 |
| `gateway/app/media/jobs.py`、`providers/*.py` | `MediaJobService.submit_or_resume(op)`、`reconcile(job)`。`MediaProvider.submit/lookup/poll/cancel` | **作业状态机 + Adapter**。作业服务独占付费提交权。适配器只处理各厂商的输入格式、任务 ID 和幂等能力。同步返回图片的厂商也经过同一账本。 |
| `gateway/app/runs/store.py`、`worker.py` | `RunStore.claim(...)`、`append_transition(...)`、`read_after(...)`。`RunWorker.recover()` | **事务仓储 + 持久工作队列**。首版 SQLite 的运行记录兼作待办队列，后台 worker 驱动执行。SSE 从已提交事件读取进展。 |
| 两端的 `Gateway/TurnExecutor`、`RunEventReducer` | `DirectTurnExecutor`、`GatewayTurnExecutor`。`RunEventReducer.apply(binding, event)` | **策略 + Reducer**。发送入口只选一次策略。同一事件序列确定性地产生本地消息、图库和运行游标。两端通过相同的 JSON 样例验证。 |

**模型与子 Agent**

主模型在同一个图里调工具、读结果，必要时再决策。搜图、查网页、看单图、按明确提示生图或生成视频都注册为工具。视觉模型、图片模型、视频模型可以使用不同的档案。需要独立研究多个候选方案、准备多镜头分镜时，后续可注册 `delegate` 工具。子任务收到子目标、只读素材 ID、模型调用预算，返回结构化研究结果。付费提交仍由父运行的作业服务发起。首个里程碑不依赖子 Agent 调度器。[上游委派工具装配](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/packages/harness/deerflow/tools/tools.py#L91-L104) · [上游图生视频技能](https://github.com/bytedance/deer-flow/blob/v2.0.0/skills/public/video-generation/SKILL.md#L107-L128)

### 发送与工具接口草图

```swift
// 两端语义一致。Kotlin 用 suspend / Flow<RunEvent> 对应 async / AsyncThrowingStream。
protocol TurnExecutor {
    func start(_ turn: TurnCommand) async throws -> RunHandle
    func events(for handle: RunHandle, after sequence: Int64)
        -> AsyncThrowingStream<RunEvent, Error>
    func cancel(_ handle: RunHandle) async throws
}
```

阶段 A 在助手占位消息上保存创建请求 ID 和执行模式，与用户消息一起提交。两端原生执行器持有本次直连工作的取消能力，继续由现有消息存储驱动界面。上面的异步事件接口是可靠模式接入时的目标。后续 Gateway 策略将使用已持久化的绑定创建远端运行并订阅事件，出页面时解除订阅，点击“停止生成”才取消远端运行。应用级恢复器将扫描尚未同步的绑定。

```python
class Tool(Protocol):
    name: str
    args_schema: type[BaseModel]
    effect: Literal["read", "workspace", "paid"]

    async def invoke(self, args: BaseModel, ctx: ToolContext) -> ToolResult: ...

class MediaProvider(Protocol):
    capabilities: ProviderCapabilities
    async def submit(self, request: PreparedMediaRequest, operation_key: str) -> Submission: ...
    async def lookup(self, operation_key: str) -> LookupResult: ...
    async def poll(self, provider_job_id: str) -> JobStatus: ...
    async def cancel(self, provider_job_id: str) -> CancelResult: ...
```

`Submission` 为 `Completed(outputs)` 或 `Accepted(providerJobId)`。适配器声明能否按键去重、按键查询和远程取消。能力缺失返回显式结果。组合根负责构造适配器，图节点只依赖这些接口。每次运行的模型请求固定档案和能力快照，设置变更只影响新运行。

### 图节点怎样调用这些类

```text
START → build_context → ask_model
ask_model → finish                                      模型给出最终答复
ask_model → read_tools → build_context                   检索、读网页或看图
ask_model → prepare_inputs → submit_media → build_context 同步返回产物
                                 └→ wait_job → build_context 异步作业完成
finish → END
```

`ask_model` 把本次决定以带版本的动作序列持久化。`read_tools` 通过 ToolRegistry 执行并保存结构化结果。`prepare_inputs` 把创作参数中引用的 ID 交给 WorkspaceStore。`submit_media` 只调用 MediaJobService。异步提交时将等待点和 jobId 持久化、挂起图，worker 在原作业完成后用该 jobId 恢复同一 checkpoint。在每次回到模型和产生外部副作用前检查取消状态、步数、模型调用预算及本轮可用工具。达到上限时以已取得的证据结束或给出具体失败原因。

## 3. 素材、证据与上下文

| 对象 | 最小字段 | 身份和生命周期 |
| --- | --- | --- |
| `WorkspaceAsset` | `assetId, conversationId, originMessageId, kind, origin, sourceUrl?, previewUrl?, objectKey?, sha256?, mime?, size?, parentAssetIds[]` | 上传、搜到及生成的素材共用标识。候选可只有 URL。创作输入必须能解析成已校验的内容。已固定内容发生改变时产生新 ID。 |
| `GalleryManifest` | `messageId, revision, orderedAssetIds[]` | 手机按该回复最终可见的排列冻结顺序，数组允许同一图片出现两次。第 N 张从 1 计数。回复重排、编辑产生新版本。历史引用保留原版本。 |
| `SelectedRef`、`InputRef` | 前者为 `messageId, revision, position, assetId`。后者为 `assetId, role` | 前者记录用户指的是哪一张，后者记录它如何用于创作。保留首帧、普通参考图、音频、视频等角色。 |
| `SourceEvidence`、`Observation` | 来源为 `sourceId, url, title, excerpt, fetchedAt`。观察为 `assetId, sha256, modelProfileVersion, questionKey, text` | 网页事实附来源。视觉观察要对应实际看过的字节和问题。图卡标题和搜索摘要不能替代像素观察。 |
| `ToolResult` | `status, summary, sourceIds[], assetIds[], jobId?, errorCode?` | 结果可进入下一步模型输入。界面拿引用展示来源、图片和进度。历史和事件保存可恢复的标识。 |

手机在 `TurnCommand` 中一并提交被引用的图库版本及选择。Gateway 验证消息在当前会话分支、素材属于该消息可展示的上传附件、生成产物与搜索候选的并集，并核对 `orderedAssetIds[position-1] == assetId`。越界、版本冲突或“这张”有多个合理解释时，请用户重新选图。明确引用前一组、连续看图追问和点击卡片都复用同一份清单。新工具返回的候选号仅在那批搜索有效。[现有图库重排](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatImageCards.swift) · [现有上下文图片编号](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatTurnContext.swift)

**什么时候固定图片。** 上传图直接登记原文件。搜图先存链接。看原图或首次用于创作时，工作区取可访问原图，检查 MIME、解码、尺寸与大小，写临时文件、计算摘要、原子改名，然后提交元数据。并发请求复用同一素材的物化结果。数据库记录文件前已完成落盘，崩溃遗留的无引用文件由回收任务清理。原图失效但预览可见时返回 `source_unavailable`，允许用户显式改用预览，生成一份标明预览来源的新素材。交给外部厂商时由适配器选择上传文件、传字节或签发短期可读地址。厂商无需访问 NAS 的内部路径。[当前两端图像入参](../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Android 对应入口](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatViewModel.kt)

**模型每步看到什么。** `ContextBuilder` 按模型窗口扣除输出和工具定义预算，先放当前请求、用户硬约束、已解析的引用、未完成步骤以及当前工具调用和对应结果，再放相关事实、视觉观察、历史摘要和最近对话。压缩时按整轮和成对的工具消息裁剪，可从本机原始消息重建。素材身份、图库顺序、引用出处独立于摘要。输出预算放不下必要输入时返回可恢复的超限错误。网页正文以工具数据身份进入上下文，搜索摘要标记检索时刻和来源。图片字节只进入实际需要视觉的模型请求。事件和文字模型只携带引用、观察和短摘要。

**模型如何决定下一步。** 可并行的只读搜索、网页抓取进入同一批。若模型同批要求“查证后创作”和生成，先返回搜索证据，让模型读到结果后重新给出创作参数。明确“只要提示词”、本轮关闭联网、缺少选定素材等约束由运行时验证。联网开关控制搜索、读外部链接和远程候选下载，与用户已配置的模型调用分开。提供原生搜索的模型把正文摘要与出处归一为 `SourceEvidence`。缺少工具调用能力的模型走有限的确定性路由，明确的媒体请求可提交，歧义请求结束本轮并返回澄清问题。用户的选图或补充作为一个新 turn，带上被澄清的消息引用。主体名称、色彩、首帧及参考素材必须跟随本轮选择。[现有工具定义](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatCreationTools.swift) · [原生搜索与工具循环](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAICompatibleProvider.swift)

## 4. HTTP、SSE 与持久化协议

沿用产品计划的公开路径 `/v1/tasks`。协议中 `runId` 对应产品计划的 `gatewayTaskID`。`jobId` 是一次图片或视频操作，`providerJobId` 是厂商的标识。统一本机 `conversationId`、`userMessageId`、`assistantMessageId`，避免不同平台对同一字段有不同解释。

| 接口 | 请求与结果 |
| --- | --- |
| `GET /v1/capabilities` | 返回协议版本、Gateway 实例 ID、可用档案、模型能力与工具。配对后客户端只选择已授权的档案。 |
| `PUT /v1/conversations/{id}/assets/{assetId}` | 上传、恢复已物化的本机文件和元数据。携带摘要、长度和 MIME。重复同一 ID 与摘要成功，内容冲突返回 409。产物用对应的 GET 下载，可按长度与摘要检查完整性。 |
| `POST /v1/tasks` | `TurnCommand` 含 `schemaVersion, clientRequestId, conversationId, parentMessageId, userMessageId, assistantMessageId, text, context, selectedRefs, galleryManifests, profiles, policy`。返回 202 与 `{runId,status,lastSequence}`，重发时先检查幂等记录，同一内容返回原运行，已清理则返回过期结果。文件是否仍在不影响此次去重。 |
| `GET /v1/tasks/{runId}` | 返回同一事务读出的 `status, throughSequence, messageProjection, sources, assets, jobs, error`。快照可以替换本地运行投影，已有本地文件按摘要复用。 |
| `GET /v1/tasks/{runId}/events?after=N`、`.../stream?after=N` | 分页补发或持续 SSE。序号作用于单次运行，严格递增。每个 SSE 的 `id` 等于 `seq`。游标过期返回 410 和快照入口。 |
| `POST /v1/tasks/{runId}/resolve` | 对待核对作业提交 `{jobId, resolutionId, action}`。`reconcile` 触发只读对账，待适配器取得权威结果后推进。`close_without_retry` 以 `failed(submission_unknown)` 结束本运行，并保留外部作业状态未知的记录。重复 resolutionId 返回同一结果。另试一次需要用户显式新建带 `retryOf` 的请求。 |
| `POST /v1/tasks/{runId}/cancel`、`.../ack` | 取消幂等。ACK 包含已落盘的终态序号及需保留的素材 ID/摘要。校验完整后允许回收。产品计划的 DELETE 作为显式清理入口，对活动运行和仍被其他运行引用的内容返回冲突。 |

`context` 提供本机当前分支的历史摘要、近期完整轮次、被引用的旧消息及来源目录。历史部分按能力上限分段，素材用 ID 引用。搜索回合清理后，尚未物化的图片只有链接。客户端在 `context.assetCatalog` 恢复原消息、分支、候选集和来源（含原图地址、预览地址、来源 ID）。Gateway 按本会话重建候选元数据，再根据本轮联网权限首次读取，旧直连搜图也走这一路径。已物化过的素材以原摘要为准。若 Gateway 缺少其文件，创建阶段返回 `missing_assets` 和缺失 ID。客户端按原 ID/摘要补传后复用原请求。无法恢复旧网图时显示原图不可用。接单事务同时创建后台工作项并为已存在的输入写入运行引用。

下例摘出一次图生视频请求中与选图有关的字段。短标识便于阅读，实现使用稳定 ID。

```json
{
  "schemaVersion": 1,
  "clientRequestId": "req-27",
  "conversationId": "c1",
  "parentMessageId": "a26",
  "userMessageId": "u27",
  "assistantMessageId": "a27",
  "text": "只把第六张做成视频",
  "galleryManifests": [{"messageId": "a24", "revision": 1, "orderedAssetIds": ["p1","p3","p4","p5","p6","p2"]}],
  "selectedRefs": [{"messageId": "a24", "revision": 1, "position": 6, "assetId": "p2"}],
  "profiles": {"chat": "chat-default", "video": "video-default"},
  "policy": {"allowWeb": true, "allowCreation": true}
}
```

**事件信封与收敛规则。** 每条事件带 `schemaVersion, runId, seq, type, payload`。首版类型包括 `run.started`、`stage.changed`、`text.delta`、`text.reset`、`source.added`、`gallery.ready`、`asset.ready`、`job.updated`、`run.needs_review`、`run.completed/failed/cancelled`。文本增量带 `messageId, segmentId, revision, offset`。offset 为 UTF-8 字节偏移，每条 delta 含完整 Unicode 字符。本地只在偏移等于该版文本字节长度时追加。模型中途重启时先持久化 `text.reset(segmentId, newRevision, replacementText)`，客户端整体替换该段，再从新偏移续接。版本或偏移冲突时从快照收敛。待核对事件带 jobId、原因和允许的处置动作。图库事件发布候选集，最终展示顺序由手机实际渲染结果保存。可将短时间内的文本增量合并持久化，SSE 仅发布已提交的序号。

```json
{"schemaVersion":1,"runId":"r27","seq":8,"type":"job.updated","payload":{"jobId":"j1","kind":"video","state":"submitted","inputAssetIds":["p2"]}}
```

客户端对 `seq <= lastAppliedSequence` 忽略，对下一条连续事件在一个本地事务里更新气泡、素材元数据和游标。遇到缺号先补发。快照只替换绑定到本次运行的投影并把游标移到 `throughSequence`。接下来从该游标订阅。遇到未知的必需协议版本时提示升级并保留游标。文件传输单独记下载状态。终态事件落库并不代表视频已经下载成功。

### 数据归属与恢复

| 位置 | 主要记录与约束 |
| --- | --- |
| 手机 SwiftData / Room | 既有消息与附件作为历史主记录。新增 `RunBinding(clientRequestId, gatewayInstanceId, mode, runId?, assistantMessageId, lastAppliedSequence, status, syncState)`，请求 ID 唯一。`GalleryManifest` 作为回复元数据的可选字段。`LocalAsset` 保存稳定 ID、本地相对路径、摘要、来源、父素材和传输状态。首次创建前把命令快照、用户消息、助手占位和绑定一起落库，处理创建响应丢失。 |
| Gateway SQLite | `runs` 按 `(ownerId, clientRequestId)` 唯一，保存规范化请求摘要、实例内运行 ID、状态、工作租约与同步状态。重用键且请求内容不同返回 409。`run_events` 主键为 `(runId, seq)`。`media_jobs` 按 `(runId, logicalStepId)` 唯一。`assets` 按 `(ownerId, conversationId, assetId)` 唯一，`asset_inputs` 记录产物依赖。`run_asset_refs(runId, assetId)` 在创建运行、工具选用素材时写入，工作区先锁定引用再读取文件。回收事务只标记无活跃引用的对象，物理删除使用不可复用的对象键并与新引用互斥。来源、图库及观察和对应运行绑定。 |
| Gateway 工作区 | 按拥有者和会话隔离文件，上传、处理中间文件与交付分别放入 `uploads/`、`workspace/`、`outputs/`。物理路径由存储层生成。公开的对象只暴露素材 ID 与已授权的下载端点。 |
| 图 checkpoint | 以 `runId` 作为本次 LangGraph 执行的 checkpoint 线程键，保存步骤、待消费的工具结果与模型状态。跨轮历史来自会话输入。checkpoint 负责恢复推理位置，业务库负责判断工具是否已经产生外部效果。两者可独立落盘，图重入时从业务记录复用已完成结果。[LangGraph 持久化](https://docs.langchain.com/oss/python/langgraph/persistence) |

手机保存未物化的候选目录与图库版本，成功落盘并校验用户将来可复用的产物、被物化的输入及其来源后发送 ACK。Gateway 清理已确认且无活跃引用的临时文件、运行上下文、checkpoint 与事件。未完成同步的终态结果受配置的保留期保护，客户端可查询到期时间。轻量幂等记录保留已用请求键与终态标识。已回收的旧请求返回已过期状态，防止旧重试触发新任务。会话删除时清理所属记录，并使旧请求失效。Gateway Token 保存在手机安全存储，服务端以令牌校验会话/文件归属。模型档案解析和取密钥仅发生在适配器调用边界。

## 5. 执行状态、重试与取消

运行和厂商作业是两个独立状态机。运行可以完成一次搜索并在稍后等待一个视频作业。厂商接受任务后，用户仍可停止后续 Agent 步骤。

| 对象 | 主要转换 | 权威状态 |
| --- | --- | --- |
| Run | `queued → running ⇄ waiting_job → running → completed`。活动态可进入 `failed`、`cancel_requested → cancelled` 或 `needs_review`。消除不确定性后从已登记的步骤恢复或结束。 | `RunService` 以条件更新决定一次转换是否生效，同一事务更新运行快照并追加事件。排队和等待作业跨进程重启可见。 |
| MediaJob | `prepared → submitting → submitted → succeeded / failed`。同步生图可以从 `submitting` 直接转到 `succeeded`。提交结果不确定进入 `unknown`，有明确证据后再推进。 | `MediaJobService` 保存输入及摘要、档案版本、请求键、厂商任务 ID、最后查询时间和产物 ID。 |
| 客户端绑定 | `pending_create → attached / detached → downloading → synced`。分离订阅和本地下载均可重试，终态错误也记录到原回复。 | 本机数据库。恢复写原 `assistantMessageId`，重新生成则创建新的消息、请求键和绑定。 |

**Worker 取任务。** 首次 POST 的事务仅创建运行及队列状态，提交后立即应答。单机 worker 在事务内取得有期限的租约和递增的租约版本，续租时带版本。取消、接管和写结果都做条件更新。启动时扫描排队、租约过期及到期可查询的作业。等待远端作业时将下一次查询时间持久化并释放 worker。有结果后唤醒原图继续。手机的 SSE 订阅与执行任务生命周期独立。上游的持久运行记录、SSE 和进程内执行也有不同的恢复边界。[DeerFlow 后台运行](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/app/gateway/routers/thread_runs.py#L142-L165) · [断开与重连处理](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/app/gateway/services.py#L398-L472)

**付费操作的关键边界。** 每个待决策图节点有稳定的输入 checkpoint ID，以 `(runId, inputCheckpointId)` 唯一写入已接受的模型响应及 decisionVersion。重放该节点先读取已有响应。图执行副作用之前，在同一事务内以 `(runId, decisionVersion, actionIndex)` 唯一占用该动作位置、分配 `logicalStepId` 与 `operationKey`、记录校验过的完整参数和输入摘要，并标记决策已接受。模型节点重放先取该位置已接受的决策。参数冲突进入人工核对。同一 checkpoint 重放读取已记录的命令。明确要求两段视频可有两个逻辑步骤。客户端重试、模型重放或 worker 接管不能仅凭新模型生成的 tool-call ID 创建另一份作业。

| 故障窗口 | 恢复动作 |
| --- | --- |
| 手机发送后收不到 202 | 用相同 `clientRequestId` 和原命令重试。用户消息、助手占位、运行数量均保持为一份。 |
| 工作区文件已写完，进程在元数据提交前退出 | 依据 ID、内容摘要复用已验证文件或重新准备输入。未执行的媒体操作保持 `prepared`。 |
| 厂商已受理，Gateway 尚未存下厂商任务 ID | 支持幂等键则以原键重试，支持按请求键查询则优先查回原作业。两者均缺失时将作业标为 `unknown`、运行标为 `needs_review`，界面显示“厂商受理状态待确认”。接管已越过提交边界的操作时先对账。用户确认承担重复计费可能后，先关闭旧运行，再用新的 clientRequestId 显式重试。 |
| 厂商任务 ID 已落库，Gateway 或手机重启 | 用固定的厂商档案轮询原任务，成功后下载并登记输出。作业完成、产物关联和完成事件同一事务提交，重复回调与轮询复用已有结果。 |
| 用户取消与厂商成功同时发生 | 首个落库的运行终态获胜。取消已生效即禁止后续工具。适配器支持时请求远端取消。记录实际厂商状态及已产生的费用/产物信息（若厂商提供），防止界面把“已请求取消”误报为退款或远端撤单。 |
| 删除会话或回溯时仍有运行 | 按绑定找到原 Gateway 实例，发送取消并保留本地删除标记，离线时待重连投递。迟到事件只能更新原绑定，不能重建已删除的气泡。切换模式只影响以后发送。 |

**交付与观测。** 用 `clientRequestId → runId → logicalStepId → jobId → providerJobId` 串起日志，按 run 统计首个可见事件时间、模型调用次数、补发事件数、重复生成被拦截的次数与 `unknown` 作业数。日志只记录标识、阶段和耗时。超时分开处理，搜索超时可返回已获得的证据，提交超时按账本对账，轮询超时可以继续查询。API 返回机器可读错误码和可执行动作，如 `gallery_mismatch/reselect`、`missing_assets/upload`、`source_unavailable/reselect`、`submission_unknown/reconcile`。

## 6. 两端从哪里改

| 现有落点 | 拟实施的改法 |
| --- | --- |
| iOS [ChatSessionController.send](../PaperButterfly/Features/Chat/ChatSessionController.swift)、[AppContainer](../PaperButterfly/App/AppContainer.swift) | 给 `AppContainer` 注入两种执行器及恢复服务。事务保存用户消息、助手占位、请求键和模式后，立即分派策略。把原有从 `ChatTurnPlanner.plan` 到纯搜图提前返回、模型工具及 fallback 的路径包入 Direct 执行器。Gateway 策略直接走远端，消除两边同时规划和提交的机会。 |
| Android [ChatViewModel.send](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatViewModel.kt)、[PaperButterflyApplication](../android/app/src/main/java/com/xhyyxl/paperbutterfly/PaperButterflyApplication.kt) | 在与 iOS 相同的语义位置注入策略。已有 `ChatResponder` 是直连模型接口。若把 Gateway 塞进这里，纯搜图等分支会在它之前执行。Room 事务提交消息和绑定，应用级恢复后通过现有 Flow 更新 UI。 |
| 两端本地消息、图库与旧数据 | 基于现有 [SwiftData 实体](../PaperButterfly/Persistence/PersistenceModels.swift) 和 [Room 实体](../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/entity/Entities.kt) 增量扩展。用小函数 `resolveDisplayedSelection(text, manifest)` 沿用已有序号和实际布局，涵盖上传图、生成图和正文图卡。明确点击优先。旧回复首次被引用时从当前渲染次序重建清单，保留原上传/生成 UUID，给旧网络候选分配 ID 后持久化，避免每次打开重复分配。 |
| 数据库升级及旧视频作业 | SwiftData 把新实体注册进 [PersistenceController](../PaperButterfly/Persistence/PersistenceController.swift)，以旧库验证轻量迁移，必要时添加版本迁移计划。Android 在 [AppDatabase](../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/database/AppDatabase.kt) 注册显式 `2→3` 迁移，保留 `1→2`，生产构建关闭破坏性迁移兜底。历史消息里的 `SubmittedVideoTask` 继续走原 `resumeVideo` 查询。它不参与 Gateway 新作业提交。 |
| 发送、停止、前台与恢复 | 模式按会话选择，绑定保存每次已选值。App 启动或回前台扫描本机未同步的 Gateway 绑定。先找回创建响应丢失的运行，再读快照/补事件，最后补未完成的文件与 ACK。跳过已删除消息的 UI 投影。可靠模式遇到网络错误显示“等待连接 Gateway”，用户可以主动另起一次直连请求。 |

建议把可独立测试的 Swift 契约和 Reducer 放在 `Packages/PaperButterflyCore/Sources/PaperButterflyCore/Gateway/`，依赖 SwiftData 的绑定仓储与恢复器放在 `PaperButterfly/Features/Chat/Gateway/`。Android 在 `domain/gateway/` 放契约和 Reducer，在 `data/repository/` 放绑定仓储。两端恢复器都接收执行器、消息仓储和素材存储；视图层只触发发送、用户取消与展示订阅。协议新增可选字段优先兼容旧 App。改变既有字段语义时提高版本并在 capabilities 协商。

可靠模式继续通过现有的消息详情结构展示搜图卡片、引用来源、生成媒体及阶段文案。服务器发布结构化事件，客户端做投影，从而保留离线阅读、回复布局以及无障碍阅读顺序。

## 7. 迁移、验收和回退

| 阶段 | 可合入的工作包 | 验收与开关 |
| --- | --- | --- |
| A · 固定协议与基线 | 新建 `contracts/v1/`，定义上述请求、事件、错误、快照与示例。先在两端抽 `TurnExecutor`，接入 Direct 实现。新增数据库迁移和读旧图库/旧视频的兼容路径。 | 两端消费同一组“结果 #2 显示为第六张”样例。历史会话数量、文本、附件及旧视频任务保持可读。此时默认走直连。 |
| B · 打通可靠的文字运行 | 新建 `gateway/`，落地鉴权配对、RunService、单机 worker、AgentGraph、持久事件、快照和 ACK。用受控模型与故障注入验证后，再接一个真实模型档案。 | 手机创建后断开、重进、重复接同一事件，始终落在同一气泡。进程崩溃重启后能恢复持久任务。按会话开启内部试用。 |
| C · 搜索、图库与看图 | 接入搜索和抓取工具、WorkspaceStore、视觉适配器和 ContextBuilder。两端上报最终展示清单。补齐手机同步与 Gateway 清理后的按需恢复。 | 覆盖无网、本轮禁搜、原图过期但缩略图可见、问完又追问、上下文裁剪后选第六张、不同会话/分支不可交叉取图。 |
| D · 生图、视频与失效恢复 | 增加 MediaJobService 与首批真实生成适配器，串起“生成一张图再做视频”、取消和断点恢复。保留厂商能力矩阵与可判定的重试行为。 | 故障注入覆盖提交前、受理后未落 ID、落 ID 后、文件落盘未 ACK。真机 iOS 与 Android 各验证一次“搜六张 → 看第六张 → 视频 → 杀 App → 重连”。 |
| E · 扩大使用 | 观察错误率、重复提交、原图固定失败、延迟和上下文成本。稳定后对已配对会话开放可靠模式。复杂分镜或并行研究有实际需求时再加入委派工具。 | 可关闭新运行进入 Gateway 的开关，旧运行继续到终态并同步。数据库保持向前兼容。回退开关不清数据。 |

**必测断言。** 核心自动化使用可记录入参、可模拟“已接单但丢响应”的模型/媒体替身。测试检查调用次数、提交键和实际输入字节摘要。仅检查最终聊天文字不足以证明生成了正确的素材。

| 用例 | 可以判定通过的结果 |
| --- | --- |
| 候选乱序、卡片含重复图、“第六张”后跨轮和压缩 | 实际输入的 SHA-256 等于界面第六项原图。重复出现占两个位置。纯文字追问和摘要都不改变原清单。 |
| 搜索、看图和创作依赖 | 生成参数包含本轮查回的证据。界面可回溯出处。纯文本模型从视觉观察获得图中特征。明确只生成提示词时厂商调用数为零。 |
| 断流、事件重复、缺号或过期 | 消息与游标原子推进。补发或快照收敛到完全相同的文本、图库和作业。重连不增加生成提交次数。 |
| 两个 worker 竞争、服务重启、创建响应丢失 | 同一 `clientRequestId` 只得到一个运行。支持幂等的厂商只受理一个逻辑作业。不支持幂等且结果未知时停在 `needs_review`。 |
| 同步回收、再次引用和使用旧库 | 手机拿到且校验全部必要文件后才 ACK。首次使用尚未点开的旧搜图可从候选元数据恢复。已物化素材清理后仍能按原 ID 和摘要补传。Room v1/v2、SwiftData 历史库能原位打开，旧直连视频继续按旧任务 ID 查询。 |
| 删除/取消与最后一条事件并发 | 后续创作步骤不启动，迟到事件不复活删除的回复。另一次显式重新生成有新的请求键。 |

可直接复用两端现有测试中的输入和断言。[Swift 图库测试](../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/ChatTurnPlannerTests.swift) · [Android 图库测试](../android/app/src/test/java/com/xhyyxl/paperbutterfly/ChatTurnPlannerTest.kt) · [Swift 搜索与工具测试](../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 搜索与工具测试](../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt)

本方案的首个发布判断是 B 至 D 共同打通一条真实的跨轮搜图与视频链路，并能在手机或 Gateway 分别重启后给出可解释的结果。模型服务的幂等与按键查询能力、旧库升级、真机恢复均需在实现阶段按所选厂商及实际设备验证。
