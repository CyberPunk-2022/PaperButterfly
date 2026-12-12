# F_04 · 直连流式对话与上下文预算

首次按现状归档于 2026-12-01。

**状态**　两端直连模式已实现。已有模拟服务与协议解析回归，执行记录见[本轮测试基线](VALIDATION.md#2026-12-01)。

2026-12-12 更新。流式传输每次处理一个模型请求。模型转入工具调用时，临时正文可以撤回。重试时复用已保存的工具结果，未完成的文字从当前模型请求重新生成。[恢复规则](F_11_mobile-agent.md#工具调用中断与恢复) · [验证记录](VALIDATION.md#模型单次调用与工具循环恢复)

双端在携带函数工具的采样请求中忽略最低推理强度偏好。无工具的模型请求仍按服务商能力解析推理配置，DeepSeek 原生联网子请求仍使用所需的 thinking 参数。卡片修复独立执行，避免因参数降级而重放已完成的工具。[请求字段验证](VALIDATION.md#工具循环入口与原生搜索降级)

## 2026-12-12 主动汇报

普通对话中工具调用可以撤回尚未确认的正文。已经发给用户的进展仍保留在聊天中，后续追问只携带用户消息和已完成答复。iOS 在模型正文已完成、卡片仍处于修复阶段时停止，会保存可读的回退文本和尾段。详见[双端行为](F_11_mobile-agent.md#主动汇报与事件流)和[验证范围](VALIDATION.md#主动汇报与事件流)。

## 用户场景

用户在手机上与配置的模型连续聊天，希望文字边生成边出现。历史较长、包含图片或显式引用旧图片时，本轮仍需带上问题所指的材料，并在超出可发送上限时给出具体错误。

## 行为与代码入口

| 场景 | 已实现的行为 |
| --- | --- |
| 增量回复 | 直连请求接收模型文字增量并更新本地的助手占位。SSE 解析与聊天展示分开，兼容行为由 Provider 处理。iOS 还覆盖无 SSE 前缀的 JSON 块及普通 JSON 回包。[Swift Provider](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAICompatibleProvider.swift) · [Kotlin Provider](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/OpenAICompatibleProvider.kt) |
| 新会话首轮 | 消息从聊天区顶部开始排版。首段回复在提问下方展开，短内容继续留在原位。内容超出可视区后，停留在最新回复的列表继续跟随。打开较长的历史会话时显示最新消息。[iOS 聊天列表](../../PaperButterfly/Features/Chat/ConversationView.swift) · [首轮定位验证](VALIDATION.md#首条消息与首段回复的定位) |
| 普通对话的消息样式 | 双端的助手回复左对齐，占用聊天区可用宽度，直接在背景上显示。纯文字、组件、搜索和历史回复使用相同的边距，复制和回溯仍放在回复下方。用户提问使用右侧气泡，角色对话沿用角色头像与消息气泡。[双端排版验证](VALIDATION.md#普通对话的助手回复排版) |
| 第一次设置 | 空对话列表的「配置聊天模型」打开服务商编辑器，保存或取消后回到对话列表。模型管理归入设置的「服务商与模型」。 |
| 输入和工具 | 输入区默认只有附件与工具、草稿和发送。拍照、选图和工具从加号进入，附件预览和多行草稿按需展开，输入字号跟随系统。工具页显示可用状态和配置入口。 |
| 角色对话上下文 | 角色设定、故事背景、选填的行为准则和发展大纲、默认的括号内第一人称规则和已显示的开场白进入系统消息。首次模型请求的对话历史从用户发言开始。改写已完成的回复后，后续请求从本机历史读取更新后的正文。[角色档案](F_14_character-chat.md) · [首轮请求真机与真实服务验证](VALIDATION.md#角色首轮兼容聊天内编辑与模型绑定) |
| 回复跟随与输入面板 | 消息滚动区在输入面板上方结束。键盘和多行草稿改变面板位置时，聊天区随之调整。正文、卡片和搜索来源的滚动跟随使用聊天区的可见边界。回复开始时输入框释放焦点，完成或停止后可点输入框继续输入。[输入面板边界验证](VALIDATION.md#聊天区域与输入面板的边界) |
| 本轮结束 | 发送位置的方块显示到本轮回复呈现完毕。生成及卡片二次修复期间点击方块会停止请求，已有内容继续可读。请求结束后点击会立即显示完整回复。卡片、逐字正文和末条来源播放完后恢复发送箭头。[发送图标验证](VALIDATION.md#发送图标随回复呈现完成恢复) · [卡片修复](F_10_message-cards.md#新版卡片自动纠错) |
| 历史超出预算 | 请求层为输出预留空间，按完整对话轮次选择最近历史，优先保留系统消息、当前轮和标记需保留的历史图片轮。裁剪作用于本次请求，本机会话原文保留。[Swift 预算实现](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAIRequest.swift) · [Android 预算实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ChatContextBudget.kt) |
| 当前输入本身过大 | 必要消息无法装入输入预算或序列化请求体过大时返回错误。服务端拒收过大请求的情形另行处理。窗口上限优先采用模型设置值（从模型列表读入或手填），其次采用已知官方模型的窗口，其他模型使用 16,384 tokens。消息占用仍按客户端估算，预留本轮输出空间后再裁剪。[Swift 请求测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 请求测试](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) |

## 兼容边界

流式请求由 App 进程持有。系统挂起或终止进程、网络断开时，文字回复可能中断。再次打开会话可读取已落库的内容；客户端如何标记中断及发起新请求属于后续端内验收。已提交且有厂商任务 ID 的视频可以再次查询。[手机端执行档案](F_11_mobile-agent.md) · [视频任务恢复](F_09_video-generation.md)

## 验证与遗留

- Swift 的 `testStreamsBareJSONChunksWithoutSSEDataPrefix`、`testParsesNonStreamingTextChoiceFallback` 检查不同回包格式。`testContextTrimmingKeepsAnExplicitlyReferencedImageTurn` 与 `testOversizedCurrentTextIsRejectedBeforeConnecting` 检查保留规则和发送前拒绝。[Swift 测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift)
- Android 的 `sendsExplicitStreamAndKeepsNewestCompleteTurnWithoutAssistantPlaceholders` 和 `rejectsOverBudgetSerializedJsonBeforeSendingAndExplainsUpstream413` 检查实际构造的模型请求。SSE 解析器另测多行 data、事件 ID 和注释。[Android 请求测试](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) · [SSE 测试](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ServerSentEventParserTest.kt)
- 两端验证配置 1,024 tokens 时，出站请求保留本轮并裁掉超预算的旧轮。DeepSeek 直连的两个模型在实际列表中报出 1,048,576 tokens。[窗口探测与出站请求验证](VALIDATION.md#厂商与多模型配置)
- 流式中断真机验收待记录。使用可控的分块响应服务，观察增量、手动停止、发送期间断网及重启后的消息状态。结合发送记录核对长会话被裁剪时本机原文仍在。
