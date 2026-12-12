# 手机端 Agent 架构

用户在 iPhone 或 Android 上安装 App，配置可访问的模型服务，即可开始对话。手机按所用功能直接访问模型、搜索或生成服务，负责工具调用、会话历史、展示顺序与素材引用。两端共享行为契约，分别用 Swift 和 Kotlin 执行。产品要求零额外部署。[产品规划](PRODUCT_PLAN.md) · [特性档案](features/F_11_mobile-agent.md) · [Turn 执行引擎提案](TURN_ENGINE_DESIGN.md)

## 从搜图到生成视频

1. 用户说“搜六张滕王阁的照片”。手机根据本轮联网要求访问图片搜索服务，把候选与出处交给聊天界面。回复完成时，按用户看到的顺序保存 `GalleryManifest`。原始搜索结果 #2 可以是界面第 6 张。[图库与排序](features/F_06_image-gallery.md)
2. 用户问“第六张的屋顶有什么特点”。端内规划器从来源消息的图库清单解析第六格，视觉模型读取选中图像。网页标题、检索摘要和对像素的观察各有来源。后续只有文字的回复仍能追溯到那组图。[视觉输入](features/F_07_visual-input.md)
3. 用户说“把这张做成视频”。手机把已选参考图交给视频接口。当前历史网图可按 URL 传递。如果厂商返回异步作业 ID，手机保存 ID 和提交端点。下次打开会话时可以查询同一作业。[视频任务与查询](features/F_09_video-generation.md)

## 角色对话

角色从底栏进入各自的本地会话，使用角色绑定的对话模型和视觉辅助模型，并沿用两端的发送入口。客户端把设定、故事背景、选填的行为准则和发展大纲、开场白以及默认叙述规则放入系统上下文，传给模型的首轮历史从用户发言开始。角色头像和聊天背景在本机用于展示。生成式界面的全局开关作用于普通会话，角色请求和回复跳过 OpenUI 提示、求值及卡片播放。[角色档案](features/F_14_character-chat.md) · [流式回复与上下文](features/F_04_streaming-context.md)

## 代码职责

| 位置 | 已有实现 | 后续端内改动 |
| --- | --- | --- |
| 发送与规划 | 两端的 `TurnExecutor` 和 `DirectTurnExecutor` 接收已落库的一轮消息。`ChatTurnPlanner` 处理意图、快捷路径和素材选择。 | 继续把普通回复、搜索和媒体工具接到同一执行入口。具体模型及媒体 API 的差异留给各 Provider 适配器。[Swift 入口](../PaperButterfly/Features/Chat/TurnExecutor.swift) · [Android 入口](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt) |
| 模型与工具 | iOS 在 ReplyTask 创建 AgentLoop，Android 在装配 DirectTurnExecutor 时注入 AgentLoop。循环向 ModelClient 请求一次采样，收到 ModelReply 后通过 ToolRegistry 执行模型提出的工具调用。AgentState 与检索上下文写入本轮恢复记录。 | 后续新增工具时同时检查执行、权限、中断与重试语义。[双端实现和验证](features/F_11_mobile-agent.md#turn-执行引擎) |
| 上下文组装 | `ChatWebTurn` 解析联网意图与来源，`ChatTurnContext` 组装本轮证据，Provider 处理模型请求和预算。 | 在两端整理一个 `TurnContextBuilder`，复用现有预算和引用解析。输入包括当前问题、当前分支历史、联网限制、来源、所选素材和工具结果。输出交给选定的模型适配器。搜索、看图、创作各步骤都能单独检查最终请求。[Swift 上下文](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatTurnContext.swift) · [Android 上下文](../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ChatTurnContext.kt) |
| 素材与展示 | `GalleryManifest` 保存展示顺序，`SelectedRef` 记录来源消息、版本、位置和素材 ID。本机附件存储已支持上传图片。 | 以现有附件存储为基础，用端内仓储按素材 ID 取得原图并记录来源。首次选用历史网图时校验原图并落盘，问图和创作复用同一份内容。厂商输入格式由适配器转换，原图过期时向用户说明可用选项。[共享图库样例](../contracts/v1/examples/gallery-selection.json) · [Swift 附件存储](../PaperButterfly/Features/Chat/ImageAttachmentStore.swift) · [Android 附件存储](../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ImageAttachmentStore.kt) |
| 生成与作业状态 | `ImageCreationAgent`、`VideoCreationAgent` 及媒体适配器负责提示词、提交和查询，已受理的视频可用 `SubmittedVideoTask` 找回。 | 图像、视频模型可独立配置。由手机的主执行流程通过工具调用这些能力，优先把任务状态与选中素材写回同一条助手消息。[图片生成](features/F_08_image-generation.md) · [视频生成](features/F_09_video-generation.md) |

模型提议的工具批次按工具名和参数识别重复。参考 DeerFlow `v2.0.0` 的默认阈值，第三次重复提示主模型收尾，第五次终止工具循环并生成文字答复。创作轮共享手机端总预算。模型决定是否创作，客户端校验调用并复用相同参数的成功结果。[DeerFlow 配置](https://github.com/bytedance/deer-flow/blob/v2.0.0/backend/packages/harness/deerflow/config/loop_detection_config.py#L25-L64)

## 进程中断与恢复

| 中断时机 | 约定的用户体验 |
| --- | --- |
| 文本流、搜索或多步创作仍由手机推进 | 重开后可主动重试。普通对话在工具结果之间保存进度，复用已完成的结果和剩余次数。未完成的文本请求重新生成。 |
| 视频厂商已接单，手机已保存任务 ID | 厂商可独立完成已受理的作业。用户回到会话后，手机凭原任务 ID 查询状态、接收结果。 |
| 外部生成请求已发出，返回状态未知且缺少可查凭据 | 已有创作提交记录但未保存成果或任务 ID 时，恢复流程提示先核对厂商记录，避免自动二次提交。[工具调用中断与恢复](features/F_11_mobile-agent.md#工具调用中断与恢复) |

## 端内重构顺序

| 工作项 | 验收依据 |
| --- | --- |
| 已完成的基础 | 双端发送入口、持久化的图库清单和旧库兼容已经有实测记录。[阶段 A 验证](features/VALIDATION.md#阶段-a-2026-12-01) |
| 优先整理上下文 | 在双端覆盖“搜图 → 指定第六张 → 看图 → 只用这张生成视频”。长历史裁剪后核对来源、用户的联网限制、视觉请求中选中的图片，以及创作请求的唯一输入。 |
| 固定实际用过的素材 | 首次使用原图后，让原 URL 失效，验证后续查看和支持本地内容输入的生成适配器仍使用同一内容。另测仅有预览可用、参考图不受厂商支持和删除会话时的文件生命周期。 |
| 完善中断状态 | 用中断的文字流、可查询的视频作业，以及提交结果未知三种情形验证。核对本地消息、厂商查询和外部生成任务的提交次数，并分别记录真机及真实服务覆盖。 |

2026-12-01 起，项目按上述端内顺序推进。此前提出的个人 Gateway 已撤销，旧提案作为决策历史保存。[归档提案](AGENT_GATEWAY_DESIGN.md)
