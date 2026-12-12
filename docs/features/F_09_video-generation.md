# F_09 视频生成与已提交任务恢复

| 项目 | 内容 |
| --- | --- |
| 归档状态 | iOS、Android 已有直连实现。本文按现有代码补录 |
| 首次按现状归档 | 2026-12-01 |
| 范围 | 文生视频、参考图生视频、视频任务轮询与再次查询 |
| 核验依据 | [测试基线](VALIDATION.md#2026-12-01) |

2026-12-12 更新。普通对话创作工具中断后，已保存任务 ID 时继续轮询原任务。仅有提交意图、缺少任务 ID 和成果时提示先核对服务商记录，避免重复提交。[恢复规则](F_11_mobile-agent.md#工具调用中断与恢复) · [验证记录](VALIDATION.md#模型单次调用与工具循环恢复)

## 用户场景与行为

用户可以说“生成五秒的竖屏视频”，也可以在看过一组图片后说“只用第六张做视频”。如果要求“先生成一张图，再让它动起来”，客户端在图片生成成功后取得该步产物，作为视频步骤的输入。视频处于排队或生成中时，聊天界面显示相应状态。[图片生成](F_08_image-generation.md) · [图库选择](F_06_image-gallery.md)

双端从「设置 → 配置视频模型」进入独立设置页。点击消息里的成片，从底部打开播放弹层，并使用各自平台的播放器控件。Android 模拟器验证了设置入口。本轮实体设备播放待验证。[双端界面验收](VALIDATION.md#android-共有界面与-ios-对照)

## 实现与取舍

1. 两端的创作执行入口根据计划区分文字输入、已选参考图和上一步生成图。在允许联网时，明确给出的受支持视频或音频链接也可作为对应类型的参考素材。[iOS 执行入口](../../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Android 执行入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt)
2. `VideoCreationAgent.submit` 用聊天模型准备镜头描述。比例、支持的时长及静音要求从原始请求和任务说明提取，再传给视频服务。模型改写后的描述与最终结构化参数可以分别检查。[Swift 镜头规划](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/CreativeAgents.swift) · [Kotlin 镜头规划](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/CreativeAgents.kt)
3. `submitVideo` 取得厂商任务 ID 和提交端点。客户端先将 `SubmittedVideoTask` 写回助手消息，再轮询。再次查询走 `resumeVideo → waitForVideo → videoState`。当前设置的端点要与原任务端点匹配。任务成功后记录视频并清除待查询标记。轮询耗尽会提示稍后再查。[Swift 视频接口](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/MediaGeneration.swift) · [Android 视频接口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/MediaGeneration.kt)

## 验证证据与遗留

| 场景 | 可复查的断言 |
| --- | --- |
| 跨轮只用选中的图片 | Swift 的 `testSixthDisplayedPhotoIsTheOnlyVideoInputAfterAVisualFollowUp` 与 Android 的 `sixthDisplayedPhotoIsTheOnlyVideoInputAfterAVisualFollowUp` 用重排后的图库和视觉追问构造请求，检查只传入一张图且为实际展示的第六张。[Swift 用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/MediaGenerationTests.swift) · [Android 用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/MediaGenerationTest.kt) |
| 保留用户指定的生成参数 | Swift 的 `testVideoAgentPlansMotionAndKeepsExplicitSettingsAndInput` 与 Android 的 `videoAgentPlansMotionAndKeepsExplicitSettingsAndInput` 检查镜头描述、指定参数与参考素材。测试环境见[执行记录](VALIDATION.md#2026-12-01)。 |

已受理的任务由视频厂商运行。手机重新打开后可以用保存在原助手消息里的厂商任务 ID 查询结果。若 App 在厂商受理后、保存 ID 前退出，现有恢复入口缺少查询凭据。后续应让用户能辨认这类受理状态未知的任务，避免自动再次提交。恢复时是否只发送查询、成功后能否在真机读取结果，仍需真实厂商验收。[手机端执行档案](F_11_mobile-agent.md#后续验收)
