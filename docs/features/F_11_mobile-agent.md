# F_11 手机端 Agent 执行与素材

2026-12-01。iOS、Android 已统一发送入口并保存图库展示顺序。用户在手机上配置要使用的模型、搜索或生成服务即可开始，无需额外部署。2026-12-12 更新了主动汇报、事件流读写和中断恢复。选中原图字节的长期存储仍待实施。[手机端架构设计](../MOBILE_AGENT_DESIGN.md)

## 用户场景与职责

用户先搜六张图，追问第六张里画了什么，最后要求用这张图做视频。手机保存图片的展示顺序，解析“第六张”，组织本轮需要的历史与输入，直接调用配置好的服务。用户再次打开会话时可以查阅已保存的消息；如果视频厂商已经接单且任务 ID 已保存，App 可以查询原任务。[联网搜索](F_05_web-research.md) · [图库顺序](F_06_image-gallery.md) · [视频任务恢复](F_09_video-generation.md)

## 阶段 A 实施记录

1. 用户点发送时，客户端把用户消息、助手占位、创建请求 ID 和本次执行模式一起保存，再把本轮交给 `TurnExecutor`。当前实现 `DirectTurnExecutor` 负责本地规划、工具、模型调用与取消。普通聊天、能力介绍和媒体快捷路径均经过这个入口。[Swift 执行策略](../../PaperButterfly/Features/Chat/TurnExecutor.swift) · [Kotlin 执行策略](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/TurnExecutor.kt) · [Android 直连实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt)
2. 回复完成时，客户端保存 `GalleryManifest`。同一素材出现在两张卡片上时保留两个展示位置。追问使用来源消息、清单版本和展示序号解析素材。没有清单的旧消息在读取时按既有渲染顺序重建。上传与生成图保留已有 UUID，历史网图用来源消息及原图 URL 标识候选。网图的原始字节仍由来源站点提供。[Swift 图库契约](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Gateway/GalleryManifest.swift) · [Kotlin 图库契约](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/gateway/GalleryManifest.kt) · [共用样例](../../contracts/v1/examples/gallery-selection.json)
3. 阶段 A 的旧助手消息执行字段允许为空，已有视频仍用保存的厂商任务 ID 查询。Android 当时显式迁移 Room 1→2→3 和 2→3，重复请求键会回滚本轮写入。[Android 阶段 A 迁移与事务回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/TurnStorageTest.kt) · [本阶段验证](VALIDATION.md#阶段-a-2026-12-01)

## iOS 事件流存储

2026-12-11。iOS 覆盖升级到事件流版时允许重置旧消息历史。会话及模型、服务商配置保留。新消息和卡片从事件流读回。随旧消息保存的视频任务也在本次重置范围内。[事件流设计](../TURN_EVENT_STREAM_DESIGN.md#七旧数据迁移) · [iOS 旧库与新事件读回用例](../../PaperButterflyTests/LegacyStoreMigrationTests.swift) · [验证结果](VALIDATION.md#ios-移除旧消息模型)

## 后续验收

| 场景 | 要检查的实际结果 | 当前证据 |
| --- | --- | --- |
| 查证网页后再创作，或本轮关闭联网 | 对照最终发给模型和工具的请求，确认携带所选来源和查证结果，工具遵守本轮联网选择 | 已有网页查证和生成顺序测试；端内上下文组装重构后需从双端发送入口回归。[网页检索](F_05_web-research.md) |
| 选第六张图，隔一轮再生成 | 重开会话后仍命中同一图片。拟保存原图字节后，需核对本地文件与发送给支持该输入的生成接口的参考图；原图不可取得时提示用户 | 双端已验证图库顺序、清单重读及实际视频请求中的单张原图 URL。原图字节落盘和真实服务验收待实施。[图库档案](F_06_image-gallery.md) |
| 文字流中断或 App 退出 | 再次打开时显示已保存的内容和中断状态；用户能决定是否重新发起 | 现有用例覆盖流式回复与主动取消。系统挂起、杀进程及中断状态仍待真机验收。[流式回复](F_04_streaming-context.md) |
| 视频已提交，重开后查询 | 用本地保存的厂商任务 ID 查询原视频。若受理状态未知，界面提示核对，避免向服务商自动重复提交 | 阶段 A 验证过旧库里的任务。iOS 事件流版待回归新任务的重开查询。提交到落库之间中断及真实厂商行为待验证。[视频生成](F_09_video-generation.md) |

## 主动汇报与事件流

2026-12-12，iOS、Android 普通对话已实现。[验证记录](VALIDATION.md#主动汇报与事件流) · [录屏与脱敏请求](../reviews/agent-progress-2026-12-12/README.md) · [后续计划](../AGENT_PROGRESS_TODO.md)

- **看到进展。** 支持工具的模型可以调用 `report_progress` 告知计划或新发现。收到一条有效汇报，两端就写入本轮并显示，随后继续执行。关闭生成式界面仍生效。简单问答无需汇报，角色聊天不开放这个工具。中英文指引由应用语言决定。客户端不会把模型内部推理、临时正文或定时文案变成汇报。
- **查看过程。** 主动汇报使用普通文字，按收到的顺序穿插展示。同一调用按 ID 更新原位置。双端把连续的网页操作合并为默认收起的一行，点开查看明细，遇到汇报就分段。没有汇报的搜索也遵循这一规则。[搜索过程验收](VALIDATION.md#搜索过程默认收起) [连续查证与停止后的来源](VALIDATION.md#连续搜索篇数回退)答复可以先预留 ID，实际正文排在过程之后，卡片仍绑定这个 ID。工具开始时可清空草稿，已确认的进展继续保留。
- **工具顺序。** 同一批有查证和汇报时先交付汇报，工具结果仍按模型请求顺序回传。每条汇报去掉首尾空白后限 200 个 Unicode 码点，空值、超长内容和本轮相同文本不会新增气泡。汇报不扣工具次数。连续第三批仍只有汇报时终止工具循环并请求收尾。同轮重复的成功查证可复用结果，相同参数的成功创作不会重复提交。工具失败允许更正后继续。
- **停止与继续。** 停止后保留已显示的汇报和实际工具状态。重开时，失去执行者的待处理或流式答复若没有已结束的执行记录及非空正文，会标成中断。重试只读取该问题前的历史，新增事件插在下一轮之前，复用原答复 ID 和已有同类创作结果。视频有已保存任务 ID 时只查询该任务。服务已受理但本机尚未保存 ID 时仍无法保证恢复。
- **回看和追问。** 进度保存在 agentMessage 的 commentary 阶段。仅 finalAnswer 中已完成的正文进入后续模型历史与搜索。标题使用首问，角色摘要跳过汇报。Android 仍用 MessageEntity 作为渲染及旧数据转换的内存对象。
- **Android 旧记录升级。** Room v7 升 v8 时在同一事务中转写正文、附件、活动、来源和媒体任务。原消息 ID 不变。删除旧表前核对消息数和每条记录的 ID、会话、类型、时间。校验或写入失败时回滚，保留原库。
- **部分数据损坏。** 仅在 Android 升级旧库时容忍附件或回复详情的 JSON 损坏。能解析的字段和列表项继续使用，损坏字段的原文与消息 ID 存入同轮的本地 `legacyMetadata` 事件。该事件不展示、不参与搜索或模型请求，回溯或删除时随所属轮次清理。无法解析的附件信息不保证能恢复成图片。[覆盖升级与图片回溯验证](VALIDATION.md#android-历史升级与图片回溯)

[Swift 会话执行](../../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Kotlin 事件写入](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/TurnOutput.kt) · [Android 迁移](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/database/MessageMigration.kt)

## Turn 执行引擎

两端用 DirectTurnExecutor 选择任务，在本机持久化进展及执行记录。2026-12-12 已将普通对话的多步调用从 Provider 移到独立循环。下表是目前的执行边界。

| 组件 | 职责 |
| --- | --- |
| [Swift ModelClient](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Agent/ModelClient.swift) · [Kotlin ModelClient](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/agent/ModelClient.kt) | 每次 sample 只发起一次模型请求。Provider 编码请求、处理 HTTP 和流式响应、合并分片，返回文本、工具调用、结束原因和可用的用量。 |
| [Swift AgentLoop](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Agent/AgentLoop.swift) · [Kotlin AgentLoop](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/agent/AgentLoop.kt) | 模型选择工具。循环依次推进采样、执行当前批次、收尾，交由 ToolRegistry 执行。普通查证最多 3 次动作，开放创作的轮次共享 8 次。参数被明确拒绝时在当前模型步骤降级，已完成的工具结果继续使用。 |
| [Swift AgentCheckpoint](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Agent/AgentCheckpoint.swift) · [Kotlin AgentCheckpoint](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/agent/AgentCheckpoint.kt) | AgentState 记录当前阶段、待执行队列、工具调用与结果、剩余次数、汇报和重复检测状态。和本轮检索资料一起保存在当前回复的 agentCheckpoint 事件中。 |

### 工具循环的入口

2026-12-15。普通对话还可调用 [`create_character`](F_19_character-draft.md) 拟定一份文字角色草稿。工具完成后交给原生卡片，用户确认后才在本地保存角色。同批调用不再执行其他工具。仅提供本地工具时沿用普通回答超时。[双端与真实模型验证](VALIDATION.md#对话中新建角色)

2026-12-15。普通对话可通过 `read_skill` 读取[纸蝴蝶内置指南](F_18_app-guide.md)。模型选择章节，客户端只返回随包内容。单独提供指南时沿用普通回答的超时。恢复旧任务时沿用该任务原有的工具集合。[双端与真实模型验证](VALIDATION.md#纸蝴蝶内置使用指南)

iOS 的 [ReplyTask](../../PaperButterfly/Features/Chat/ReplyTask.swift) 为普通回复创建 AgentLoop 并传入搜索会话。Android 的 [ChatViewModel](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatViewModel.kt) 在构造每轮 DirectTurnExecutor 时注入 AgentLoop，由 [ReplyTask](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ReplyTask.kt) 调用。两端的 Provider 都只提供模型目录、连接校验或单次模型调用。搜索客户端随执行层传入，工具循环的生命周期和取消归本轮任务管理。

接入新 Provider 时，Swift 的 `LLMProvider` 遵循 `ModelClient` 并实现 `sample`，Android 在执行入口把单次采样方法适配为 `ModelClient`。普通聊天使用 Swift 的 `AgentLoop.stream` 或 Android 的 `AgentLoop.respond`。标题、视觉分析、角色问答和创作提示词直接走无工具请求。卡片修复独立调用模型，保留推理参数被拒绝时按默认模式重试的行为。[双端入口与降级验证](VALIDATION.md#工具循环入口与原生搜索降级)

## 工具调用中断与恢复

用户在普通对话点重试时，客户端从原问题重建历史。恢复前核对记录版本、回复 ID、主模型与服务商标识、服务地址、可用工具以及调用和结果的顺序。检查失败时提示用户检查配置或重新发起，避免按新配置执行旧任务。旧会话没有恢复记录时沿用原有重试路径。角色对话保持简单问答。

- **何时保存**　有准备好的页面、图片或检索证据后，在下一次模型调用前保存。收到一批工具请求时保存待处理队列，每个结果写回后推进一次。中断时未完成的只读请求可能重发。纯文字流从模型请求重新生成，无法从某个字继续。
- **如何避免重复创作**　提交前必须先写入本次调用标识及已有成果数量。恢复时如已保存新成果，就补齐这次成功结果。已知视频任务 ID 时沿用原任务查询并结束这一轮。若只有提交意图而没有结果或可查 ID，提示核对厂商记录，停止自动提交。明确失败的工具仍可由模型调整后重试。
- **保留范围**　SwiftData 和 Room 在本机各自保存一份版本化记录。仅记录继续同轮所需的调用上下文，包括服务协议要求回传的工具轮推理字段。记录不包含配置中的密钥、请求头或媒体文件字节，不进入气泡、搜索、标题、下一轮历史和配置导出。大于 32 KiB 的单页全文缓存不随记录保存，保留已选摘录。需要查找全文时可重新抓取允许的链接。
- **清理时机**　完成或主动停止时清理。iOS 后台到期和 Android 页面销毁导致的中断保留记录。回溯或删除会话时随所属轮次删除。

[双端验证与限制](VALIDATION.md#模型单次调用与工具循环恢复) · [端内架构](../MOBILE_AGENT_DESIGN.md)。结构化追问、动态计划和执行中插入新指令仍属后续能力。

## 路线修订

2026-12-01，产品确定手机即可独立使用，撤销自建 Gateway 与远端运行的原提案。后续改动集中在手机端的上下文组装、素材复用和可查询厂商任务的恢复。阶段 A 已交付内容与当次实测结果保留在本档。[端内重构顺序](../MOBILE_AGENT_DESIGN.md#端内重构顺序) · [已撤销的设计](../AGENT_GATEWAY_DESIGN.md)

旧址 `F_11_gateway-workspace.md` 的路线说明已并入本档，沿用 F_11 编号。
