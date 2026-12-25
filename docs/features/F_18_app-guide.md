# F_18 纸蝴蝶内置使用指南

2026-12-15，iOS 和 Android 已实现。基于 [手机端 Agent](F_11_mobile-agent.md) 和 [应用语言](F_17_app-language.md)，在 1.2.0 之后的工作区验证。

## 用户场景与行为契约

用户在普通对话问“为什么纸蝴蝶能查网页，却搜不到图片？”。支持工具调用的聊天模型可以查阅本机指南，解释网页搜索和搜图的区别，指出「设置 → 多步查证 → 保存博查 API Key」，再说明如何检查查找与下载环节。模型按用户的语言回答，菜单名跟随应用语言。

- 用户直接问即可。无需输入指令、开启生成式界面或配置搜索服务。禁止联网搜索时仍可读本地指南。远程聊天模型仍需手机能连接服务商，所选章节会随本轮工具结果发送给该模型。
- 指南只包含公开的使用方法。它无法读取或更改设备设置，无法查看凭证或其他会话。遇到缺少依据的设备状态，应让用户检查对应入口。已知的本轮能力仍由原有上下文提供。
- 角色聊天、标题、视觉分析、卡片修复和嵌套原生搜索不加载指南。已有的生图和视频可用性快捷问答继续依据本机配置返回。

## 设计决定与实际实现

1. 普通对话的 [iOS ReplyTask](../../PaperButterfly/Features/Chat/ReplyTask.swift) 和 [Android ReplyTask](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ReplyTask.kt) 选择当前语言的 `paperbutterfly-docs`。两端共用同一份[中文](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Skills/zh-Hans/paperbutterfly-docs/SKILL.md)和[英文](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Skills/en/paperbutterfly-docs/SKILL.md)资源。
2. [Swift](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Agent/BundledSkill.swift) 和 [Kotlin](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/agent/BundledSkill.kt) 只把名称、触发说明和主题 ID 放进工具定义。模型决定何时调用 `read_skill`。一次调用只接受 `name` 和 `topic`，如 `{"name":"paperbutterfly-docs","topic":"image_search"}`。结果包含平台、通用答复指引和所选章节。输入只能选择已加载的章节，不能构造路径、访问网址或运行脚本。
3. 以普通工具调用计入本轮预算。格式错误或未知章节会返回 `invalid_skill_or_topic`。缺失或无法解析的指南不加入工具集。仅有指南时保留普通对话的超时，不增加进度汇报工具。首轮服务端明确拒绝工具时按原机制退回普通问答，届时模型无法查阅指南。
4. 待执行调用和已读结果使用现有恢复记录。旧记录按原工具集继续，完成或主动停止后按原规则清理。指南不进入后续消息历史，不新增模型配置、传输字段或数据库表。

## 验收与证据

| 场景 | 2026-12-15 实际结果 |
| --- | --- |
| 首次请求和回传范围 | 双端请求测试确认初次只含目录，读图表章节后返回对应说明，未夹带博查章节。未产生网页活动。 |
| 对话范围、异常和恢复 | 双端发送入口覆盖普通与角色对话。未知主题、额外参数、工具拒绝、旧记录和待读章节恢复均已覆盖。 |
| 模型选择 | DeepSeek Flash 对中英文搜图排障调用指南，对算术直接作答，对找照片调用搜图。详见[验证记录](VALIDATION.md#纸蝴蝶内置使用指南)。 |

## 遗留与修订

2026-12-15。中英文 `characters` 章节补充[从对话创建角色](F_19_character-draft.md)、预览编辑、手动选图和直接创建。指南只回答用法，实际拟稿由独立的 `create_character` 工具完成。[选章与起草对照](VALIDATION.md#对话中新建角色)

这是随版本发布的只读指南。修改入口和行为时同步两种语言，保留单行 `name`、`description` 和相同的二级标题 ID。新增主题要检查模型实际选章结果。模型可能漏查或多查，复杂问题受本轮剩余调用次数限制。暂未在两台真机上逐一核对所有章节。
