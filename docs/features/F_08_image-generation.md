# F_08 图片生成与参考图

| 项目 | 内容 |
| --- | --- |
| 归档状态 | iOS、Android 已有直连实现。本文按现有代码补录 |
| 首次按现状归档 | 2026-12-01 |
| 范围 | 文字生图、参考图选择、生成参数与结果保存 |
| 核验依据 | [测试基线](VALIDATION.md#2026-12-01) |

2026-12-12 更新。普通对话中的创作工具先在本地保存提交意图。恢复时已保存的成果可作为原调用结果，提交状态未知时提示先核对，避免自动重发。[恢复规则](F_11_mobile-agent.md#工具调用中断与恢复) · [验证记录](VALIDATION.md#模型单次调用与工具循环恢复)

## 用户场景与行为

用户要求“画一个原创角色”时，聊天模型准备画面描述，由已配置的图片服务生成。要求画有已知造型的角色时，参考图规划器先匹配角色名称或别名，再尝试读取图片。找不到必需参考图会结束本次创作并说明原因。用户也可以指定上传图或聊天里展示过的图。既有图库中的序号绑定见[图片图库](F_06_image-gallery.md)。

双端从「设置 → 配置生图模型」进入独立设置页，在「接口」一组选择接口格式并填写服务参数。Android 模拟器验证了页面导航。[双端界面验收](VALIDATION.md#android-共有界面与-ios-对照)

例如“能给我画一张铃屋什造吗”，如果首组搜索词找不到可用参考图，手机会在本轮继续尝试角色本名和别名。每个角色最多查询三组不同的词、读取六个不同的候选图片地址，选中即可生成。执行过程列出实际用过的搜索词和选中图片的来源。搜索服务报错时显示相应错误；搜索成功但选图失败时，区分无图片结果、名称依据不足和图片无法读取。[验证记录](VALIDATION.md#角色生图参考图检索-2026-12-01)

**执行过程按实际调用记录。** 必需参考图未找到时，“搜索图片”显示失败并解释原因，主 Agent 收到该次失败。参考图准备好、即将调用生图接口时，才追加“生成图片”。若此时生图服务报错，已完成的搜索和失败的生成分别保留。重新打开旧会话时，能确认由同一次选图失败产生的重复报错只展示在搜索步骤。[执行顺序回归](VALIDATION.md#生图执行过程的顺序与报错)

**同一轮允许重试和多个创作调用。** 主 Agent 收到失败结果后可以再次调用生图工具。双端按工具名和规范化参数比较一批调用，同一批第三次出现后提示收尾，第五次会在执行前拦截并回到纯文字回复。每次实际生成和选图各有独立活动记录。创作轮共用最多 8 次工具调用预算，已提交的待查视频继续保留原厂商任务 ID。[重复调用回归](VALIDATION.md#同轮创作与重复调用检测)

## 实现与取舍

1. `ImageReferencePlanner.prepare` 让聊天模型生成主体、检索词和画面描述。自行搜图时，从名称匹配的候选中选取可读取的图片，将重编码的图像字节交给生成接口。标题和来源保留在聊天活动里。识别依据包括标题与链接，因而“匹配角色名称”只能证明检索线索相符。[Swift 规划器](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/CreativeAgents.swift) · [Kotlin 规划器](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/CreativeAgents.kt)
2. `ImageCreationAgent.run` 让聊天模型根据画面描述和参考图编号整理最终提示词，随后调用图片模型。两次文字调用分别负责选材与表达，第二次只收到文字和编号。需要确认图片细节时，应以实际看图的观察为依据。[Swift 创作入口](../../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Android 创作入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt)
3. 当前 Ark 适配支持参考图，OpenAI Compatible 生图分支支持纯文字输入。图片模型有独立服务地址、模型名和凭据。结果可为图片 URL 或字节，客户端尝试落盘并把 `CreatedMedia` 写回助手消息。[Swift 接口](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/MediaGeneration.swift) · [Kotlin 接口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/MediaGeneration.kt)
4. 博查分别返回网页标题与图片来源页 URL。图片缺少标题时，客户端在同一份搜索响应内按来源页 URL 查找网页标题。仅在该页关联一个不同的图片地址时，才用该标题做名称匹配依据。网页标题仍属于来源信息。原搜索词不能证明图片中的角色身份。[Swift 搜索解析](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/WebResearch.swift) · [Kotlin 搜索解析](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/WebResearch.kt) · [博查 Web Search 字段说明](https://mkp-res.hc-cdn.com/marketplace/public/appv2/attachment/FE5/A96/96F/0000000000FE5A9696F.20250527042304.feac985174234808a69f64e899bd6792.pdf#page=10)
5. 排查“找到了参考图，但未能读取”时，在 Xcode 日志中筛选 `ReferenceImage`，Android 使用 `adb logcat -s ReferenceImage:I`。同一 `trace` 包含一张候选图的原图、缩略图及结果。日志包含域名、HTTP 状态、媒体类型、大小和失败阶段。图片 URL 的路径与参数、请求头、提示词和图片字节均不写入日志。[日志回归](VALIDATION.md#参考图读取诊断)

## 验证证据与遗留

iOS 追问或继续创作时，按图片所属回复的 ID 查找本机生成文件。本地文件可用时，关闭联网也能把图片作为参考输入。双端回溯成功后只清理被删除轮次的本地生成文件。[覆盖升级与图片回溯验证](VALIDATION.md#android-历史升级与图片回溯)

| 场景 | 可复查的断言 |
| --- | --- |
| 已知角色必须有可读参考图 | Swift 的 `testImageAgentStopsBeforeGenerationIfNamedReferenceCannotBeFound` 和 Android 的 `namedReferenceIsRequiredBeforeAnImageRequestIsSent` 检查失败发生在发送生成请求之前。[Swift 用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/MediaGenerationTests.swift) · [Android 用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/MediaGenerationTest.kt) |
| 提交内容与接口兼容 | 同组测试检查自行检索的参考图字节、清理后的画面描述、纯文字接口格式和图视频凭据隔离。详见[执行记录](VALIDATION.md#2026-12-01)。 |

直连实现可以把部分用户指定的历史网图作为 URL 传入，后续创作仍受原图可访问性约束。后续拟将选中的原图保存在手机，按生成服务支持的输入形式交给适配器。真机生成效果、真实服务返回格式以及文字规划开销仍需实测。[端内素材验收](F_11_mobile-agent.md#后续验收)
