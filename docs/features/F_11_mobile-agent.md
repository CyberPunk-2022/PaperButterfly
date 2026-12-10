# F_11 手机端 Agent 执行与素材

2026-12-01。iOS、Android 已统一发送入口并保存图库展示顺序。用户在手机上配置要使用的模型、搜索或生成服务即可开始，无需额外部署。端内上下文组装、选中原图的本地存储与中断状态仍在设计中。[手机端架构设计](../MOBILE_AGENT_DESIGN.md)

## 用户场景与职责

用户先搜六张图，追问第六张里画了什么，最后要求用这张图做视频。手机保存图片的展示顺序，解析“第六张”，组织本轮需要的历史与输入，直接调用配置好的服务。用户再次打开会话时可以查阅已保存的消息；如果视频厂商已经接单且任务 ID 已保存，App 可以查询原任务。[联网搜索](F_05_web-research.md) · [图库顺序](F_06_image-gallery.md) · [视频任务恢复](F_09_video-generation.md)

## 阶段 A 实施记录

1. 用户点发送时，客户端把用户消息、助手占位、创建请求 ID 和本次执行模式一起保存，再把本轮交给 `TurnExecutor`。当前实现 `DirectTurnExecutor` 负责本地规划、工具、模型调用与取消。普通聊天、能力介绍和媒体快捷路径均经过这个入口。[Swift 执行策略](../../PaperButterfly/Features/Chat/TurnExecutor.swift) · [Kotlin 执行策略](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/TurnExecutor.kt) · [Android 直连实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt)
2. 回复完成时，客户端保存 `GalleryManifest`。同一素材出现在两张卡片上时保留两个展示位置。追问使用来源消息、清单版本和展示序号解析素材。没有清单的旧消息在读取时按既有渲染顺序重建。上传与生成图保留已有 UUID，历史网图用来源消息及原图 URL 标识候选。网图的原始字节仍由来源站点提供。[Swift 图库契约](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Gateway/GalleryManifest.swift) · [Kotlin 图库契约](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/gateway/GalleryManifest.kt) · [共用样例](../../contracts/v1/examples/gallery-selection.json)
3. 旧助手消息的执行字段允许为空，已有视频仍用保存的厂商任务 ID 查询。iOS 通过旧版实际创建的 SwiftData 库验证升级；Android 显式迁移 Room 1→2→3 和 2→3，重复请求键会回滚本轮写入。[iOS 旧库回归](../../PaperButterflyTests/LegacyStoreMigrationTests.swift) · [Android 迁移与事务回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/TurnStorageTest.kt) · [本阶段验证](VALIDATION.md#阶段-a-2026-12-01)

## 后续验收

| 场景 | 要检查的实际结果 | 当前证据 |
| --- | --- | --- |
| 查证网页后再创作，或本轮关闭联网 | 对照最终发给模型和工具的请求，确认携带所选来源和查证结果，工具遵守本轮联网选择 | 已有网页查证和生成顺序测试；端内上下文组装重构后需从双端发送入口回归。[网页检索](F_05_web-research.md) |
| 选第六张图，隔一轮再生成 | 重开会话后仍命中同一图片。拟保存原图字节后，需核对本地文件与发送给支持该输入的生成接口的参考图；原图不可取得时提示用户 | 双端已验证图库顺序、清单重读及实际视频请求中的单张原图 URL。原图字节落盘和真实服务验收待实施。[图库档案](F_06_image-gallery.md) |
| 文字流中断或 App 退出 | 再次打开时显示已保存的内容和中断状态；用户能决定是否重新发起 | 现有用例覆盖流式回复与主动取消。系统挂起、杀进程及中断状态仍待真机验收。[流式回复](F_04_streaming-context.md) |
| 视频已提交，重开后查询 | 用本地保存的厂商任务 ID 查询原视频。若受理状态未知，界面提示核对，避免向服务商自动重复提交 | 两端已有厂商任务查询路径；已提交任务的旧库升级有回归。提交到落库之间中断及真实厂商行为待验证。[视频生成](F_09_video-generation.md) |

## Turn 执行引擎

当前 `DirectTurnExecutor` 是单一过程式入口，进度状态保存在局部变量中，进程中断后无法恢复，planner 兜底与模型工具调用靠手写变量对账。已起草分层改造提案，分四步渐进实施：TurnExecutionRecord 外显化 → TurnTask 分层 → ToolDispatchLedger 统一工具账本 → 中断恢复路径。Provider 层的 react loop 和 ToolLoopDetector 不改动。[Turn 执行引擎提案](../TURN_ENGINE_DESIGN.md)

## 路线修订

2026-12-01，产品确定手机即可独立使用，撤销自建 Gateway 与远端运行的原提案。后续改动集中在手机端的上下文组装、素材复用和可查询厂商任务的恢复。阶段 A 已交付内容与当次实测结果保留在本档。[端内重构顺序](../MOBILE_AGENT_DESIGN.md#端内重构顺序) · [已撤销的设计](../AGENT_GATEWAY_DESIGN.md)

旧址 `F_11_gateway-workspace.md` 的路线说明已并入本档，沿用 F_11 编号。
