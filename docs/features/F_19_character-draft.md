# F_19 对话中新建角色

2026-12-15，iOS 和 Android 已实现，在 1.2.0 之后的工作区验证。关联[端内 Agent](F_11_mobile-agent.md)、[角色对话](F_14_character-chat.md)和[内置指南](F_18_app-guide.md)。

## 用户场景与行为契约

在普通对话中说“帮我新建一个角色，叫林晚，是深夜书店的店主”。支持工具调用的聊天模型拟好第一版后，聊天中显示原生「角色草稿」卡片，含角色名、设定和开场白节选。无需打开生成式界面或配置生图服务。

- 点卡片或「预览编辑」进入角色预览。头像和聊天背景都可留空，分别从系统相册选择，头像可裁剪。随后能改角色名、角色设定、角色开场白、故事背景、AI 行为准则、故事发展大纲，以及对话和视觉辅助模型。模型选项沿用角色编辑器的可用性规则。点击「创建角色」保存当前值。
- 点「直接创建」保存模型给出的原稿，两张照片都留空。沿用手动新增时的默认对话模型选择，没有可用模型时允许先保存角色。
- 取消会丢弃预览内尚未确认的改动，聊天中的原草稿保留。可在普通对话里继续描述修改要求，模型可以发一张新卡。每张卡只能创建一次。角色创建后从底栏「角色」进入或编辑。回溯或删除原对话不删除已经创建的角色。
- 手机直接请求现有聊天服务。起草时离线或模型不支持工具调用，可能无法得到卡片，仍可在「角色」页手动新增。已收到的完整草稿可在本地编辑、保存。系统相册若使用云端照片，取图可能需要网络。

## 设计决定与实际实现

1. 双端共用 [中文](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Skills/zh-Hans/character-creator/SKILL.md)和[英文](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Skills/en/character-creator/SKILL.md) `character-creator`。普通对话的 ReplyTask 提供这个 Skill，ToolRegistry 将说明和字段指导编入 `create_character` 工具定义。询问用法由只读指南的 `characters` 章节回答。角色聊天不开放这两个工具。
2. [Swift](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/CharacterDraft.swift) 和 [Kotlin](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/CharacterDraft.kt) 仅接收六个字符串字段。必填 `name`、`setting`、`greeting`，选填 `scene`、`behaviorGuidelines`、`storyOutline`。名字最多 80 个 Unicode 码点，草稿参数最多 16 KiB。客户端拒绝额外字段、非文本和空必填项，允许模型在本轮工具预算内修正。模型不能指定图片、文件、模型绑定或保存动作。
3. [Swift AgentLoop](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Agent/AgentLoop.swift) 和 [Kotlin AgentLoop](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/agent/AgentLoop.kt) 在同一批中只处理第一份草稿，跳过并列的媒体等调用。校验通过后结束本轮，发出结构化草稿和本地化提示。草稿不触发人物介绍的自动配图。停止或失败的回复不展示可创建的卡片。旧检查点保留原有工具集。
4. [iOS 卡片](../../PaperButterfly/Features/Characters/CharacterDraftWidget.swift) 和 [Android 卡片](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/characters/CharacterDraftWidget.kt) 复用角色编辑器。照片选择使用各自系统的原生控件。用户确认前只保存助手回复中的草稿。确认时 SwiftData 在同一次保存中、[Room 在同一事务中](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/repository/ChatRepositories.kt)写入角色及助手消息的已创建角色 ID。重复确认或原消息已失效会拒绝保存。保存失败时可重试。
5. `AgentMessagePayload` 新增可选草稿和已创建角色 ID。旧消息两项均为空，无需迁移数据库。未确认的原稿随历史发给聊天模型，便于继续修改。已经确认的卡片只回传创建提示，不把编辑后的提示词、照片或模型绑定带回普通对话。角色聊天仍按原规则使用保存后的设定。没有修改服务商、模型或配置导入导出格式。

## 验收与证据

| 场景与预期 | 实际结果 |
| --- | --- |
| 中英文起草、追改、只问用法 | 真实 DeepSeek V4 Flash 产生中英文草稿，改名和修改开场白成功，问用法时读取指南。 |
| 不触发生图 | 两端出站请求检查六个字段和必填项。并列调用测试确认生图回调没有执行。 |
| 预览、取消、编辑、保存和重复点击 | 双端模拟器以同一书店店主为例，核对卡片、预览、两条保存路径和持久化。系统相册另测。 |

[2026-12-15 验证环境、用例与范围](VALIDATION.md#对话中新建角色)

## 遗留与修订

仅覆盖新建和追改未确认的草稿。模型没有查询或覆盖已保存角色的接口。取消预览不会暂存用户手改的字段。模型选择工具及草稿内容仍有不确定性，双端实体设备和更多模型待验证。
