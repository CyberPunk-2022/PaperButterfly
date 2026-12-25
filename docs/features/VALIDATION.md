# 特性验证记录

跨特性共用一次运行结果。各主档链接对应日期，并列出能证明具体行为的具名用例。后续验证追加新日期，历史记录保留原环境与结论。

## 纸蝴蝶改名

2026-12-04。纸蝴蝶首次使用 `com.xhyyxl.paperbutterfly` 作为 iOS Bundle ID 和 Android applicationId。改名前的构建未对用户发行。两端新的安装实例使用各自的应用数据容器和凭据存储。文档中的当前源码路径已随工程名更新，早期取证仍对应当时的构建。

| 验证项 | 结果 |
| --- | --- |
| 安装包和启动 | iOS 模拟器包与 Android Debug APK 中的显示名均为「纸蝴蝶」，安装标识均为 `com.xhyyxl.paperbutterfly`。两端从新标识启动，首页显示新名称。iOS Release 模拟器构建和 Android 未签名 Release APK 构建均通过。iOS 图标母图为不含 alpha 通道的 1024 × 1024 PNG，Android 包使用折纸蝴蝶的自适应图标。 |
| 共享运行时与离线回放 | `npm run typecheck` 和 25 项 JavaScript 测试通过。原有两组各 20 题的回放输出与改名前逐字节一致。评测脚本的采集副命令已移除。 |
| iOS 模拟器 | Swift 核心 83 项通过。iPhone 17、iOS 27.0 上，App 测试 22 项和 UI 测试 1 项通过。另运行下面的真实聊天联调用例。 |
| Android 模拟器 | Android JVM 单测 115 项通过。Android Debug 和仪器测试 APK 构建成功，arm64 模拟器运行 15 项仪器测试通过。另运行下面的真实聊天联调用例。 |
| 配置与实际聊天 | 两端各用独立测试库导入并重新导出 `paperbutterfly-api-config` v1，通过正常设置存储与聊天发送逻辑，使用 DeepSeek Flash 的流式接口得到「42」。本机临时转发记录两端的实际 HTTP 200，之后分别从数据库重新读取已完成回复。凭据留在 Mac 进程内存，转发与临时用例已移出工程。 |

本次真实服务验证通过本机转发，覆盖模型聊天。实体手机、直接连通用户网络、联网搜索和媒体生成沿用各自已有验收记录。

### 工作区旧名清理

2026-12-04。工程目录迁至 `PaperButterfly`。更新历史文档中仍指向旧目录的链接，重新渲染架构图，移出旧生成物和 IDE 缓存。联调钥匙串的服务名由工作区外的本机配置提供，三个联调账户均可查到。

从新目录重新构建 iOS Debug 模拟器包和 Android Debug APK。TypeScript 检查、25 项 JavaScript 测试、115 项 Android JVM 测试均通过。Android 配置窗口测试固定了夹具的导出时间，避免断言受运行时毫秒值影响。重建后，旧名在工作区文件内容、文件名和软链接目标中均为零命中。新 Android APK 解包检查也为零命中。

## 2026-12-01

本次为既有特性首次回填。执行环境为 macOS 26.6.2 arm64、Xcode 27.2、Swift 6.4.2、Gradle 8.9、Android Studio JBR 21.0.10。当前项目目录无 Git 提交号。下表命令从项目根目录执行。

| 验证项 | 操作 | 实际结果 |
| --- | --- | --- |
| PaperButterflyCore | `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer swift test --package-path Packages/PaperButterflyCore` | XCTest 运行 62 个用例，0 失败 |
| Android JVM 单测 | 在 `android/` 运行 `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ./gradlew :app:testDebugUnitTest --rerun` | 重新执行测试任务，JUnit XML 合计 93 个用例，0 失败、0 错误、0 跳过 |
| iOS App 编译 | `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcodebuild -project PaperButterfly.xcodeproj -scheme PaperButterfly -destination 'generic/platform=iOS Simulator' build` | `BUILD SUCCEEDED`，目标是模拟器。此命令未启动 App |
| Android 调试包 | 在 `android/` 用同一 JBR 运行 `./gradlew :app:assembleDebug` | `BUILD SUCCESSFUL`，37 个任务命中最新状态，已有 `app-debug.apk`。本次为增量构建检查 |

### 测试范围

| 领域 | Swift XCTest | Android JVM |
| --- | --- | --- |
| 模型配置与迁移 | APIConfigTransfer 4，ProviderRegistry 2 | ApiConfigExport 6，ApiConfigTransfer 13 |
| 请求、上下文与路由 | OpenAICompatibleProvider 28，ChatTurnPlanner 10 | OpenAICompatibleProvider 19，ChatTurnPlanner 10，ServerSentEventParser 5 |
| 网页、图片与媒体 | ChatWebTurn 3，ImageSearchSubject 1，MediaGeneration 6 | ChatWebTurn 3，ImageSearchSubject 1，MediaGeneration 6，ImageUnderstandingPipeline 2 |
| 富文本与会话操作 | ChatWidget 3，ChatDashboard 3，ChatFlowchart 2 | ChatWidget 3，ChatDashboard 3，ChatFlowchart 2，MarkdownBlockParser 10，CopyText 5，RewindLogic 5 |

本次源码指纹覆盖 142 个 Swift/Kotlin 业务和测试源文件，值为 `4de38fb823bc034eb318e2fc3973035c795440954af3192b3a956c891450968a`。它标识本次检查的源码快照，便于后续缺少提交号时比对。下面的命令可从项目根目录重算。

```python
from hashlib import sha256
from pathlib import Path

patterns = (
    "PaperButterfly/**/*.swift", "Packages/PaperButterflyCore/Sources/**/*.swift",
    "Packages/PaperButterflyCore/Tests/**/*.swift", "android/app/src/**/*.kt",
)
files = sorted({file for pattern in patterns for file in Path(".").glob(pattern)})
digest = sha256()
for file in files:
    digest.update(file.as_posix().encode() + b"\0" + sha256(file.read_bytes()).digest())
print(len(files), digest.hexdigest())
```

本次基线未覆盖真机交互、真实搜索和生成服务、跨设备配置迁移。当时列入草案的 Gateway 故障恢复也未实施，现已撤案。模拟请求能验证请求结构、状态变化或引用顺序，实际厂商接单和生成质量仍需真机和真实服务验收。

## 阶段 A 2026-12-01

以下为当时的实际运行结果。图库清单、手机发送入口与数据库迁移继续用于端内架构。v1 线格式测试同时覆盖当时拟定的远端接口，现行特性与待验证场景见 [F_11 手机端 Agent](F_11_mobile-agent.md)。

| 验证项 | 运行方式 | 本次结果 |
| --- | --- | --- |
| Swift 核心 | 从根目录运行 `swift test --package-path Packages/PaperButterflyCore` | 64 个测试通过 |
| iOS App | Xcode 27.2、iPhone 17 模拟器、iOS 26.5。在根目录运行 `xcodebuild -project PaperButterfly.xcodeproj -scheme PaperButterfly -destination 'platform=iOS Simulator,name=iPhone 17,OS=26.5' -parallel-testing-enabled NO test` | 4 个测试通过，覆盖实际发送入口、取消、流式回复与旧库迁移 |
| Android JVM 与安装包 | 在 `android/` 用 Android Studio JBR 21 运行 `./gradlew :app:testDebugUnitTest --rerun :app:assembleDebug` | 95 个测试通过，调试包构建成功 |
| Android App 与数据库 | 启动 Android 14（API 34）模拟器，在 `android/` 运行 `./gradlew :app:connectedDebugAndroidTest` | 4 个设备测试通过，覆盖发送与取消、Room 两条升级路径和重复请求的事务回滚 |
| v1 线格式 | 在安装了 `jsonschema` 的 Python 环境从根目录运行 `python3 contracts/v1/test_contract.py` | 5 个测试通过，覆盖消息结构、版本、事件载荷和游标范围 |

若当前命令行开发目录指向 Command Line Tools，上述 Swift 和 Xcode 命令需设置 `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer`。

- **搜图 → 追问 → 视频。** 两端读取同一份样例，其中第 2 个搜索结果位于界面第 6 和第 7 格。验证保存并重新读取图库清单后，第 6 格仍指向同一素材；另有测试检查发给模拟视频厂商的 HTTP 请求体只携带选定原图 URL。[共享样例](../../contracts/v1/examples/gallery-selection.json) · [Swift 图库回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/GalleryContractTests.swift) · [Kotlin 图库回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/GalleryContractTest.kt) · [Swift 视频请求](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/MediaGenerationTests.swift) · [Kotlin 视频请求](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/MediaGenerationTest.kt)
- **原版 iOS 覆盖升级。** 用改动前的 App 创建会话和附件，在同一模拟器覆盖安装新版并启动。逐项核对会话与消息 ID、父子关系、六张网图、既有厂商作业 ID 和上传附件的 SHA-256。历史执行字段保持为空。这份脱敏旧库也作为固定输入加入了 App 测试，后续可以重复验证。[迁移用例](../../PaperButterflyTests/LegacyStoreMigrationTests.swift)
- **从实际发送入口走直连。** iOS 从独立存储上下文核实执行前已保存消息对与请求标识，再验证流式内容与取消。Android 验证同一时间戳的消息顺序、提交及执行期间的取消，并从旧库核对附件字节、父消息和已提交视频任务。[iOS 发送用例](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 发送用例](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt) · [Room 迁移与回滚](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/TurnStorageTest.kt)

本次厂商请求使用测试替身，设备验证使用模拟器。真机上的搜索与生成联测、选中原图字节在手机落盘、断网或重启后凭厂商任务 ID 查询原视频，按[端内后续验收](F_11_mobile-agent.md#后续验收)跟踪。

## 角色生图参考图检索 2026-12-01

用户在 iPhone 输入“能给我画一张铃屋什造吗”，界面显示一次搜图后选图失败。截图保留了搜索词和结果提示，缺少当次博查响应和下载记录。本次用受控响应复现同类故障，检查手机组装的实际搜索、选图及生成请求。[特性档案](F_08_image-generation.md)

| 验证 | 结果 |
| --- | --- |
| 双端执行截图中的请求 | 在首轮无可用图、部分候选不可读时，规划器在本轮尝试本名和别名。命中后生成接口只收到一次请求，其中的参考图字节与选中项一致。活动摘要显示三次查询。[Swift 请求回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/MediaGenerationTests.swift) · [Android 请求回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/MediaGenerationTest.kt) |
| 搜索响应与失败处理 | 两端均验证缺少图片标题、同页多图、相同域名下不同来源页、既有图片标题优先。空结果、无名称依据、匹配图片不可读分别有提示。取消和服务报错可及时终止。[Swift 搜索解析回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 搜索解析回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) |
| 测试与构建 | Swift 核心 68 项、Android JVM 100 项全部通过；iOS 模拟器目标和 Android 调试 APK 构建成功。使用模拟搜索与生成接口，本次未在真机上调用真实服务。 |

## 生图执行过程的顺序与报错

2026-12-01。此前准备画面时已创建“生成图片”活动，选图失败又将相同的错误写回生成活动。双端前端按首次插入的位置渲染，所以搜索错误出现在生成错误下方。新版在生成器调用边界建立生成活动，收到原生搜索的最终汇总时仍保留端内工具调用的相对顺序。

| 场景 | 观测与断言 |
| --- | --- |
| 必需参考图未找到 | 从手机正常发送入口，分别走模型调用工具和客户端按计划执行的路径。检查发给搜索器的查询，并从 SwiftData / Room 重读助手消息。原始活动只有搜索失败，列表及摘要均未列出生图。[iOS 发送入口回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 发送入口回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt) |
| 已经调用生成器、生成服务返回错误 | 在可控接口返回错误时，生成行保留该错误。已完成的参考图检索保持在前，多步任务中已完成的素材步骤保持成功。[iOS 回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/MediaGenerationTest.kt) |
| 原生搜索汇总与旧会话 | 汇总重复到达后，重新编码、解码消息，检索和生成的顺序保持一致。旧版把同一次参考图匹配失败写入两行的记录，界面仅展示搜索失败；相同的通用网络错误缺乏归因依据，两条原记录继续展示。[Swift 回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) |

本轮 Swift 核心 70 项、iOS 26.5 模拟器 App 测试 5 项、Android JVM 103 项和 Android 14 模拟器设备测试 5 项均通过。测试通过受控接口产生搜索和生成结果，并在独立查询中读回消息。真机和真实厂商服务未参与本轮验证。

## 铃屋什造真实生图请求 2026-12-01

iPhone 17 模拟器从 PaperButterfly 发送入口执行截图原句“能给我画一张铃屋什造吗”。对话模型与图片生成均走真实方舟服务。测试用官方网站的角色图替代博查的搜索响应，由 App 下载并读取参考图。[动画官网角色页](https://www.marv.jp/special/tokyoghoul/first/chara_16.html)

重新读取同一条助手消息，记录顺序为“搜索图片已完成 → 生成图片失败”。方舟返回错误 `The request failed because the output image may be related to copyright restrictions.` 本次没有生成图片。博查自动检索和实体设备未参与这次验证。

### 主 Agent 对生图失败的应答

同日用已记录的方舟错误文本回放生成接口响应。对话模型仍走真实服务。工具结果带有 `not_generated` 和方舟错误文本，主 Agent 用中文说明版权相关限制、无法生成本次请求的图片，并建议选择其他创作内容或调整需求。本轮只触发了一次被拦截的模拟生图调用，助手消息保存了文字答复与失败活动。首次真实生图请求的最终文字未单独留档。[创作工具结果回传](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAICompatibleProvider.swift)

## 同轮创作与重复调用检测

2026-12-01。双端从按图片、视频分别限首次调用切换到按工具名和规范化参数检测重复批次。第三次重复执行完后提醒主 Agent 收尾，第五次提出时拦截。模型收尾请求保留前面的工具结果，不再提供工具。获准创作的轮次使用 8 次工具调用预算，普通联网查证的预算为 3 次。

| 场景 | 验证 |
| --- | --- |
| 首次未生成，主 Agent 调整参数再试 | 双端模型传输回归验证，第一次失败结果仍按原工具调用 ID 传回，第二次调用可以执行。[Swift 回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) |
| 同参数循环 | 测试交替打乱 JSON 字段顺序和空格，确认第三次后提醒排在工具结果之后，第五次完全未执行，收尾模型请求未携带工具定义。[Swift 回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) |
| iOS 从发送入口生成 | 模拟生图服务首次返回 503、第二次返回图片。从 SwiftData 读回失败和成功两条活动及一个图片成果。全过程共两次生图 HTTP 请求，客户端兜底未重复发起。[App 回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) |
| 循环停止后的兜底 | 双端从正常发送入口收到循环停止事件后，保存模型已经给出的答复，未启动客户端兜底的搜图或生图。[iOS 入口](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 入口](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt) |

Swift 核心 71 项、iOS 26.5 模拟器 6 项、Android JVM 104 项、Android 14 模拟器 5 项均通过，Android 调试包构建成功。本轮使用受控模型与生成响应。

## 参考图读取诊断

2026-12-01。展开 Xcode 运行日志并筛选 `ReferenceImage`，或在 Android 使用 `adb logcat -s ReferenceImage:I`。先按 `trace` 找齐该候选图的日志，再对照 `variant=original` 和 `variant=thumbnail` 的 HTTP 状态及 `reason`。发生跳转时以 `response_host` 判断实际返回响应的域名。

iPhone 17 模拟器使用受控响应，实际读取 Xcode 输出。原图返回 403 后，缩略图正常解码，两者使用同一 `trace`。HTTP 200 的 HTML 响应记为 `invalid_mime`，损坏的 PNG 记为 `decode_failed`，超过 8 MiB 的响应记为 `download_too_large`。带测试签名的原图地址在日志里仅保留域名。[模拟器用例](../../PaperButterflyTests/ChatTurnExecutionTests.swift)

iOS 模拟器 7 项及 Android JVM 104 项测试通过，Android 调试包构建成功。本轮用模拟响应检查了 iOS 日志，实体设备上截图中的具体下载错误仍待复现。

## 搜图展示失败后回到主 Agent

2026-12-01。截图中的“搜索结果里的图片暂时无法加载”由 App 在候选未能通过预览检查时生成。旧的纯搜图快捷路径把它直接写入回复。现在仅首次成功走快捷回复。失败时主 Agent 收到该次搜索的结构化结果，并可在预算内调用 `search_images` 或直接解释。

- iOS 正常发送入口使用截图原句和受控接口。首次候选 403，显示失败步骤，模型收到 1 张候选且 0 张可展示。同词重试返回本轮已试过，换用日文词后得到可解码的图片。测试重新读取助手消息，校验搜索活动顺序、恢复的图库和模型回复。另测模型决定直接解释的路径。[iOS 回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift)
- Android 的模型请求测试核对首个失败结果和 `search_images` 的工具响应。设备测试由正常发送入口核对纯搜图无候选时保存主 Agent 的文字解释。[JVM 请求回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) · [Android 发送入口](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt)
- 普通显示预检的取图诊断在 `ReferenceImage` 中标记为 `purpose=display`。截图对应的原站、HTTP 响应及失败阶段，仍需用新版在真实链路复现。[诊断说明](F_06_image-gallery.md)

Swift 核心 71 项、iOS 模拟器 8 项、Android JVM 105 项、Android 14 模拟器 5 项均通过，Android 调试包构建成功。

## 搜图的图注与加载失败提示

2026-12-08，基于 `84a6f8f` 和本地搜图视觉校验改动。两端记录下载解码结果和视觉筛选结果。可展示的网图会保留，补图注响应截断时省略图注。旧图库反序列化后，原始 JSON 文本也会被从图注和图片引用中省略。

- iOS 27 模拟器从发送入口回归。候选地址返回 HTTP 403 时，搜索活动和发给主 Agent 的请求均包含加载失败提示。两次视觉响应都截断时，重新读取的助手消息仍有一张图片，图注为空。补图注返回有效 JSON 时，保存对应描述。[iOS 聊天回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift)
- Android 14 模拟器从发送入口提供一条无法加载的候选，核对主 Agent 请求和 Room 中的搜索活动。JVM 通过图注管线验证截断响应和可解析响应。[Android 发送入口](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt) · [Android 图注管线](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ImageUnderstandingPipelineTest.kt)

Swift Core 83 项、iOS 聊天模拟器 29 项、Android JVM 124 项及 Android 模拟器定向回归 1 项通过，Android 调试包构建成功。失败用例使用受控响应。真实视觉服务与实体设备覆盖待验证。

## 搜图提前停止与复用图注

2026-12-08，在 `84a6f8f` 及本地视觉筛选改动上验证。两端从聊天发送入口运行同组候选，用已保存的图库校验选图顺序和图注，并计数发给视觉模型的请求。

| 请求场景 | 每端观察结果 |
| --- | --- |
| 找一张，首张确认相关 | 加载第 1 张，发 1 次视觉请求，保存第 1 张 |
| 首张不相关，次张确认相关 | 加载前 2 张，发 2 次视觉请求，保存第 2 张 |
| 首张加载失败，次张确认相关 | 尝试加载前 2 张，只给第 2 张发 1 次视觉请求 |
| 首张无法确认，次张确认相关 | 保存确认相关的第 2 张 |
| 首张响应截断，次张不相关 | 保留第 1 张，图注为空，两张各发 1 次请求 |
| 找两张并比较色彩 | 发 2 次视觉请求，均含原问题，主模型收到已有图注，第三张未加载 |

iOS 用受控 HTTP 响应验证下载和解码。Android 用受控预览结果及模型响应验证从发送到 Room 读回的链路。Swift Core 83 项、iOS 聊天模拟器 29 项、Android JVM 124 项及 Android 14 模拟器发送入口 4 项通过。[iOS 回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt)

## 博查与 DeepSeek Flash 真实搜图联调

2026-12-08，iOS 27 和 Android 14 模拟器由聊天发送入口各请求一张埃菲尔铁塔照片。博查在两端各返回 5 个候选。客户端下载并解码图片，发送实际图片给 `deepseek-flash`，随后读回已保存的图库与图注。测试通过本机转发向真实供应商鉴权，使用 Mac 登录钥匙串中的 `bocha` 与 `deepseek` 凭据。

初测时 DeepSeek 的默认思考占用了单张校验的输出额度，产生了达到 160 token 上限的截断响应。iOS 检查 2 张、Android 检查 3 张后才取得完整的相关性结果。仅关闭直连 DeepSeek 搜图校验的思考后，两端在首张可加载候选得到完整 JSON 并停止请求。二次联调均解码出 480 × 720 的夜景照片，iOS 视觉请求使用 30 个输出 token，Android 使用 32 个。iOS 聊天模拟器 29 项、Android JVM 124 项及请求计数的 Android 定向回归通过。真实服务结果覆盖该单图场景，实体设备覆盖待验证。

## 博查配置迁移

2026-12-01。iOS 和 Android 使用相同的 v2 可选字段 `bocha.apiKey`。配置协议测试覆盖博查独立迁移、空值校验与旧 v2 文件。设备测试通过实际钥匙串和加密存储写入并重读，再导入缺少该字段的 v1 文件，确认博查凭据仍可导出。使用测试值验证存储，不请求博查。[iOS 存储测试](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 存储测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/BochaConfigStorageTest.kt)

## 生成式界面接入前基线 2026-12-02

基线使用接入前的 SwiftUI 与 Compose 工程。环境为 macOS arm64、Xcode 27.2、Android Studio JBR 21.0.10 及当前 Gradle 8.9 / AGP 8.5.0。 [生成式界面实施顺序](../GENERATIVE_UI_V1_DESIGN.md#改动范围与落地顺序)

| 验证项 | 运行方式 | 观察结果 |
| --- | --- | --- |
| PaperButterflyCore | `swift test --package-path Packages/PaperButterflyCore` | 72 项通过 |
| iOS App | `xcodebuild -project PaperButterfly.xcodeproj -scheme PaperButterfly -destination 'platform=iOS Simulator,name=iPhone 17,OS=26.5' -parallel-testing-enabled NO test` | 9 项通过 |
| iOS Release | `xcodebuild -project PaperButterfly.xcodeproj -scheme PaperButterfly -configuration Release -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build` | 编译成功。未签名 `.app` 的普通文件字节总和为 8,215,635 B |
| Android JVM 和调试包 | `./gradlew --offline :app:testDebugUnitTest --rerun :app:assembleDebug` | 106 项通过，调试包构建任务成功 |
| Android Release | `./gradlew :app:assembleRelease` | 编译和 lint 成功。未签名 APK 为 13,480,920 B。首次离线尝试缺少 `lint-gradle:31.5.0` 缓存，联网补齐后通过 |
| Android App | `./gradlew --offline :app:connectedDebugAndroidTest` | Android 14 QA 模拟器 6 项通过 |

Swift 和 Xcode 命令使用 `/Applications/Xcode.app/Contents/Developer`。Gradle 命令在 `android/` 下用 Android Studio JBR 执行。当前 Android 构建仍提示 Room schema 导出目录未配置。Mac 已有 Android SDK 与 Build Tools 36.0.0，NDK 27.1.12297006 待布置。iOS 的 CocoaPods 和 XcodeGen 可用，RN 发布工作区待建立。

本次记录了现有版软件回归结果与未签名产物大小。双端各自与同格式、同配置的后续产物比较。真机聊天首帧、长列表滚动和内存基线，以及 RN 内嵌离线发布包验收仍待执行。

本次 Swift 配置单测 5 项、Android 配置单测 14 项及两端各 1 项设备存储测试通过。Mac 使用用户配置的真实凭据请求 DeepSeek 与火山方舟的模型列表，两个接口均返回 HTTP 200。

## 生成式界面里程碑 0

2026-12-02。Android 构建使用 Gradle 8.14.3、AGP 8.11.0、Kotlin 与 Compose 编译器 2.1.20、KSP 2.1.20-2.0.1、SDK 36、Build Tools 36.0.0 和 NDK 27.1.12297006。首次构建在 Room 2.6.1 的 KSP 处理器中报 `unexpected jvm signature V`，将 Room 升至支持 KSP2 的 2.7.2，复测 schema v3 的既有库和 v1、v2 的升级路径。[Android 构建](../../android/app/build.gradle.kts) · [Room 版本说明](https://developer.android.com/jetpack/androidx/releases/room#version_270)

旧库样例的应用表定义和 Room 标识取自升级前的调试包。数据使用合成的会话、消息和视频任务。构建升级前后均从聊天的正常入口检查输入法、导航与历史。Android 16 模拟器开启双切口模拟并横屏时，旧包的返回按钮从 x=71 开始，系统报告左侧切口安全边界为 x=136。[旧库样例](../../android/app/src/androidTest/assets/pre-api36-room-v3.sql)

| 验证项 | 观察结果 |
| --- | --- |
| Android JVM | `:app:testDebugUnitTest` 执行 106 项，全部通过。 |
| Android 调试包与设备测试 | APK 申报 `minSdk=26`、`targetSdk=36`。Android 14 和 16 模拟器分别执行 7 项，覆盖 Room v1/v2 迁移、v3 既有库打开、重复请求回滚和普通发送取消，全部通过。 |
| Android Release | `:app:assembleRelease` 和 Release lint 通过。未签名 APK 为 13,551,109 B，申报 `targetSdk=36`。APK 对齐检查通过。本地测试签名后在 Android 16 覆盖安装，旧会话继续可读。 |
| Android 聊天界面 | 覆盖安装后重新打开旧会话。两台模拟器均检查聊天输入框、标题编辑输入框、输入法开合与深色。Android 16 同一横屏切口场景下返回按钮从 x=207 开始，进入安全区域。服务商编辑窗口弹出输入法后，名称、保存和取消仍位于键盘上方。 |
| Android 历史库 | Android 16 从覆盖安装后的 SQLite 库重读，`user_version=3`、`integrity_check=ok`，原有两条消息及助手请求 ID 可见。 |

Maven Central 和 Google Maven 下载偶发 TLS 中断。重试后使用经过发布方校验值核对的临时本地依赖缓存完成构建。Room schema 自动导出目录待消息存储里程碑配置。本轮覆盖合成历史和模拟服务。真机、TalkBack 和真实厂商生成请求另行验收。

## 生成式界面里程碑 1 隔离原型

2026-12-02。使用锁定的 AppLess `b58b8fe`、React Native 0.81.5 和 OpenUI Lang 0.1.5，在 PaperButterfly 的隔离副本内组装静态预算卡。iPhone 17（iOS 27.0）与 Android 16 arm64 模拟器均运行 Release，从包内 Hermes 字节码在原生聊天列表显示标题、人数、总价和分项。原生桥在各自冷启动中收到一次 `weekend-budget`、修订 `1` 的测高回传，高度分别为 `157 pt` 和 `161.14 dp`。本机无 Metro 监听端口。Android 以飞行模式冷启动，Wi-Fi 和移动数据均关闭。[实施出口](../GENERATIVE_UI_V1_DESIGN.md#改动范围与落地顺序)

上游共享图片组件会经语义图片查询间接加载 AppLess 遥测与 `ExpoSecureStore`，首次包内启动因此在运行时初始化失败。隔离原型将图片组件限定为本地占位后，静态卡成功渲染。后续图片节点接入 PaperButterfly 自己的素材解析器。

隔离目录中的 3 套 OpenUI Lang 测试共 4 项均通过，覆盖两套渲染器内的预算控件绑定、按钮动作载荷、重挂载恢复，以及提示词和保留语法。预算卡原型的原生回传用于测高诊断。

Android 原型的 React Native SVG Codegen 在应用 CMake 配置之前生成头文件。Release 构建和 lint 通过。对最终 APK 执行 `zipalign -c -P 16 4`，并检查 12 个 arm64 原生库的 ELF `LOAD` 段，均满足 16 KB 对齐。Android 16 模拟器内核页大小为 4 KB。

| 产物 | 实测大小 |
| --- | ---: |
| iOS 原生基线未签名 Release `.app` | 8,215,635 B |
| iOS 预算卡原型未签名 Release `.app` | 35,327,273 B |
| Android 工具链升级后的原生未签名 Release APK | 13,551,109 B |
| Android 预算卡原型未签名 Release APK | 35,505,344 B |
| iOS 原型内的 Hermes 字节码 | 4,380,897 B |
| Android 原型的 Hermes 字节码 | 4,389,966 B |

iOS 包体取真机目标 `.app` 的普通文件字节总和，运行证据来自模拟器。后续需补验 iOS 飞行模式、Android 16 KB 内核运行和双端真机首帧、滚动、内存及无障碍。

### 预算卡组件渲染复测

修订 `1` 的验证样例由 `Card` 容器与 `TextContent` 组成，画面表现为排列的文字。修订 `2` 改用同一份固定 OpenUI 脚本，组合 AppLess 的 `StatTiles` 指标组件与 `PieChart` 半环图。指标显示总预算 ¥300 和人均 ¥100，图表以 ¥120 门票与 ¥180 餐饮绘制两段并显示图例。

iOS 27.0 与 Android 16 模拟器均使用重新构建的隔离 Release，从包内加载修订 `2` 并完整显示指标、图表和图例。原生层每端收到一次测高，分别为 `319 pt` 和 `337.52 dp`。Android 在飞行模式运行，APK 和 arm64 原生库的 16 KB 对齐复测通过。

## 生成式界面里程碑 1 iOS 主工程

2026-12-02。Xcode 27.2 从 `PaperButterfly.xcworkspace` 构建 Release，React Native 0.81.5、Expo 54.0.36、OpenUI Lang 0.1.5 与 CocoaPods 1.16.2 均由锁文件固定。AppLess 取 `b58b8fe` 的 Cupertino 预算卡组件。`npm ci` 验证安装与补丁应用，`npm run typecheck` 通过。`swift test --package-path Packages/PaperButterflyCore` 执行 72 项，全部通过。[当时的构建方案](../GENERATIVE_UI_V1_DESIGN.md#双端宿主与构建产物)

在 iPhone 17（iOS 27.0）模拟器执行 `xcodebuild -workspace PaperButterfly.xcworkspace -scheme PaperButterfly -configuration Release -parallel-testing-enabled NO ENABLE_TESTABILITY=YES test`，9 项既有应用测试和 1 项预算卡界面测试全部通过。界面测试从「设置」启用预览，经「对话」打开卡片，断言 AppLess 指标与图例文字可访问，退出并关闭预览后入口隐藏。在无 Metro 监听的环境中，截图显示总预算 ¥300、每人 ¥100 和双色半环图，原生桥记录修订 `2` 一次测高 `319 pt`。初次测试复现只显示文字的错误，修复后 OpenUI 的空错误数组会被忽略。 [界面回归用例](../../PaperButterflyUITests/GenerativeUIPreviewTests.swift)

| 产物 | 实测大小 |
| --- | ---: |
| iOS 主工程未签名 Release `.app`（`generic/platform=iOS`） | 35,302,246 B |
| 相对接入前的同目标 Release 产物增量 | 27,086,611 B |
| 包内 `generative-ui.jsbundle`（Hermes 字节码 v96） | 4,318,372 B |

包体取 `.app` 普通文件字节数之和。应用包还包含 AppLess 许可和 CocoaPods 汇总的隐私清单。预览使用固定样例，真机飞行模式、首帧、滚动、内存和 VoiceOver 仍需验收。 [预览入口与遗留项](F_10_message-cards.md#ios-预算卡预览)

### iOS 签名归档与导出回归

2026-12-02。Xcode 日志中的 Debug 真机目标从 `PaperButterfly.xcodeproj` 构建，依赖图只有 PaperButterfly 和 Swift Package，出现 `No such module 'React'` 及 Expo modulemap 缺失。修复后同入口在编译前提示打开 `PaperButterfly.xcworkspace`。重新用 XcodeGen 生成工程并按锁文件安装 Pods 后，从工作区对 `generic/platform=iOS` 执行 Debug Build 和 Release Archive，均使用本机现有开发签名成功。`xcodebuild -exportArchive` 以 `debugging` 方式导出 IPA。压缩包完整性和 App 代码签名检查通过，包内包含 React、Hermes 框架及 Hermes v96 字节码。[当时的构建方案](../GENERATIVE_UI_V1_DESIGN.md#双端宿主与构建产物)

## 生成式界面里程碑 2 iOS 聊天预算卡

2026-12-02。预算组件目录同时生成模型提示和只读程序校验。SwiftData 增加可选的有序内容字段，并保存可读文本快照。通过 `PaperButterfly.xcworkspace` 构建 Release，包内包含 Hermes 渲染代码与同版本组件校验器。[聊天预算卡历史](F_10_message-cards.md#ios-聊天卡片优先)

| 验证范围 | 观察结果 |
| --- | --- |
| 共享分片与旧库 | Swift Package 76 项、Android JVM 107 项通过。共享样例覆盖围栏拆包、正文与两张卡交错、普通代码围栏、草稿废弃和残缺围栏。Kotlin 只验证整段回复的参考消费者。iOS 从旧 SwiftData 库重读会话、图库和视频任务通过。 |
| iOS 发送与保存 | 从 `ChatSessionController.send` 进入，检查实际编码的聊天请求携带现有 OpenUI 目录提示。固定 SSE 分片经真实 Provider 适配器进入消息处理，关闭并重开数据库读回「正文 → 卡 → 正文 → 卡」和同一文本快照。另验证停止与工具轮改写清掉草稿，以及未知、Query 和动作程序回退。 |
| DeepSeek 官方接口 | `https://api.deepseek.com/v1` 的 `deepseek-flash` 完成 20 次真实 SSE 请求。使用关闭思考、temperature 0.2、最大输出 2048 的固定参数。12 条预算请求全部产生通过锁定版解析和目录校验的卡片，8 条普通请求均输出正文。测试输入为合成数据。 |
| iPhone 17 模拟器 | Release 的 11 项应用测试与 1 项界面测试通过。实验预览在实际消息气泡中渲染十张样例，检查指标、半环图图例、上划与回滑、关闭入口。 |
| iPhone 16 Pro Max 签名 Release | 覆盖安装并启动。用手机已配置的 DeepSeek 从普通对话发送合成问题，收到正文和预算卡。总额 ¥300、人均 ¥100，图例门票 ¥120 和餐饮 ¥180。退出并重开会话，卡片与正文恢复。深色预览滚动后观察到首屏外的其他卡片继续渲染。开启飞行模式并关闭 Wi‑Fi 后重新打开预算卡预览，USB 截图显示状态栏飞机图标，以及完整指标、半环图与图例。真机冷启动性能、帧时间、内存及 VoiceOver 尚待独立验收。 |
| 发布包检查 | `xcodebuild archive` 与开发签名 IPA 导出通过。IPA 内容完整且签名通过检查，包含 Hermes v96 渲染字节码和校验脚本。干净目录 `npm ci --offline` 重新安装锁定依赖并应用 OpenUI 补丁，TypeScript 类型检查通过。 |

### iOS 统一生成式界面开关与卡片优先

2026-12-02。「生成式界面」统一控制预览、聊天出站的卡片优先规则和历史 OpenUI 卡片的展示。升级时合并两个旧开关，任一曾启用则保留启用。设置新值后，再次初始化不会从旧键覆盖。界面测试从设置开关控制对话预览，并检查旧预算卡开关已移除。

出站请求测试从正常发送入口验证三条路径。开关开启、模型和端点通过校验时，可用 OpenUI 和原生 Widget，发送的 OpenUI 提示包含完整示例与围栏。其他模型只接收新增的原生 Widget 优先策略。关闭时读取现有的默认回复策略。两类卡片都沿用原有目录与解码器。

使用 DeepSeek 官方 `deepseek-flash` 完成 29 个合成请求，固定关闭思考、temperature 0.2 和最大输出 2048。14 个预算、指标和占比样例均产出可校验的 OpenUI，6 个对比、趋势、计算器和流程示例均通过现有 Widget 解码器，9 个普通问题均以正文回复。其中 2 个 Widget 和 1 个正文样例使用仅原生格式的策略，模型仍为 DeepSeek。早一轮发现原生流程图的层级和计算器滑块步数有误，补充完整 `dashboard` 示例及数值输入规则后复测通过。 [统一开关的行为](F_10_message-cards.md#ios-聊天卡片优先)

最终版本的 TypeScript 类型检查、iPhone 17 模拟器 Release 应用测试 13 项与界面测试 1 项均通过。签名 Release 归档、开发签名 IPA 导出和导出包签名检查均通过。

### 人物资料卡与搜图展示

2026-12-02。用「铃屋什造是谁」触发 iOS 资料卡，用「把铃屋什造的图片展示出来」和「把刚才搜到的图展示出来」验证双端搜图意图。用例覆盖近期对话中的主体消解、无上下文与用户禁止展示的情况。Swift Package 77 项通过。Android JVM 108 项通过，`:app:assembleDebug` 构建通过。

从 iOS 发送入口检查实际编码的请求，开关开启的具名人物问句接收资料卡规则，参与回答的图片有 `web_search` 来源，并且只包括成功下载的结果。通过新 SwiftData 上下文读回回复、图片和图库清单。开关关闭的人物问句走原有回复。显式搜图在关闭开关时仍保存可展示图片。另验证补搜成功时以客户端加载结果为准，以及重新展示上一轮图片时无需再调博查。

用 DeepSeek 官方 `deepseek-flash` 对同一句提问做真实 SSE 验证。带一张图片的来源数据和不带图片的两组请求均输出能被原生解码器读取的资料卡，关闭卡片策略时输出正文。随后在 iPhone 17 模拟器上将真实模型输出经 Provider 适配器送入聊天。搜图候选由测试提供，首张返回 403，客户端从官方角色页下载第二张 PNG 并解码为 400 × 550 的图片，聊天界面显示图像、可点开的来源和「基本资料」。[图片出处](https://www.marv.jp/special/tokyoghoul/first/chara_16.html)

博查联调凭据已存入 Mac 登录钥匙串，并验证可读回。真实联调中，`铃屋什造 图片` 返回 3 张候选，首张 TLS 连接失败，其余两张返回 404。引导模型结合原名、作品名和图片类型重搜后，其中一轮从博查返回的结果中下载并解码了两张图。最终版本用 iOS 模拟器连跑人物问答、重显上一条图库和显式搜图三轮，三轮都获得了可渲染的图片，人物问答生成原生资料卡，重显复用，显式搜图按实际加载结果显示一张。测试通过的断言覆盖图片可加载、卡片可解码和回复状态，联调也发现博查可能混入无关素材，模型生成的外貌细节有误差。截图中的官方角色图来自单独的渲染验证。

iOS 模拟器 Release 的常规用例与真实联调均通过。iPhone 实体机及 Android 聊天界面需另验。iOS 签名 Release 已完成归档和开发签名 IPA 导出，导出后签名检查通过。

### 人物资料卡与来源页配图

2026-12-02。两端从正常聊天入口提供原生 `profile` 组件规则，模型按场景选卡。卡片按固定两列展示字段和设定，配图只来自通过主体校验及解码的资源。使用双方实际支持的组件和发送规则，参照 Open Intelligent UI 由目录组装提示词的方式。 [人物资料卡](F_10_message-cards.md#人物资料卡)

- Swift Package 78 项和 Android JVM 109 项通过。网页读取用例覆盖相对路径、图注、隐藏或导航图、过小图片、HTTP 与 SVG，以及正文全名和文件名的联合核对。iOS 从发送入口模拟一张加载失败的相关图、一张加载成功的相关图与一张其他角色的可加载图，检查请求、图库顺序和重读后的消息。
- iPhone 17 模拟器 Release 的 14 项应用测试和 1 项界面测试通过。Android Debug 可构建，使用 ADB 安装应用与测试 APK 后 7 项模拟器设备测试通过。Android 测试未做界面像素比对。
- iOS 模拟器真实联调从正常发送入口验证「铃屋什造是谁」和「介绍一下铃屋什造」。DeepSeek 和博查使用登录钥匙串中项目的联调凭据。博查补搜可回传文件名为 `Izayoi.Sakuya` 的无关图，人物资料路径按主体证据排除它。真实模型两种问法都生成 `profile`。带官方介绍页的请求从该页正文取出 `suzuya_02.png`，模拟器得到 HTTP 200 并解码为 400 × 550 图片，保存来源和图库清单。缺少可核对照片时只展示资料。 [官方角色页](https://www.marv.jp/special/tokyoghoul/first/chara_16.html)
- 使用真实模型输出和本轮网页下载图检查 iOS 原生资料卡，截图确认完整肖像、可打开的出处和固定两列。iOS 签名 Release 完成归档和开发签名 IPA 导出。本轮真机安装与 Android 聊天界面验收待补。

### 普通人物问答自动配图

2026-12-02。旧路径要求模型输出 `portrait`，省略该字段会跳过配图。新版为允许联网配图的 `profile` 按姓名查找来源。对旧编码条目、主图与正文匹配、无配图字段、无关图片、坏链、纯文字要求和关闭生成式界面的情况做了回归检查。 [配图策略](F_06_image-gallery.md)

- iOS iPhone 17 模拟器，使用登录钥匙串中的 DeepSeek 和博查凭据，从正常发送入口开三个独立会话，只输入「铃屋什造是谁」。三轮各下载、解码并存回两张堆糖来源页的角色图，重新读取消息验证图库清单，并渲染第三轮的原生卡片截图。同一问法的三轮图片来源相同，选图包含社区插画，仍受源站可达性和素材构图影响。 [来源页](https://www.duitang.com/blog/?id=1347933462)
- Swift `swift test --package-path Packages/PaperButterflyCore` 通过 79 项。`xcodebuild -workspace PaperButterfly.xcworkspace -scheme PaperButterfly -configuration Release -only-testing:PaperButterflyTests ENABLE_TESTABILITY=YES` 通过 15 项，含上述一次三轮联调。iOS Release 成功归档和导出，`codesign --verify --deep --strict` 通过。待补实体 iPhone 上的实际对话。
- Android `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --offline` 成功，110 项单测通过。模拟器通过 `adb shell am instrument` 跑完已有 7 项测试。待补 Android 实际聊天入口的真实服务三轮联调。

### 取消 OpenUI 卡片的模型与端点门控

2026-12-02。「生成式界面」开关成为 OpenUI 预算卡的唯一准入：开关开启时，任意服务商端点与任意模型都收到同一份 OpenUI 组件目录提示，不再要求 `api.deepseek.com` + `deepseek-flash`。安全边界不变——模型产出的程序仍须通过组件白名单、AST 调用限制和 Query/Mutation/state 拒绝校验，失败原位回退文字摘要；开关关闭时所有模型走默认回复策略。`GenerativeUICatalog.prompt(baseURL:model:)` 简化为无参数的 `cardPrompt`，`ChatSessionController.cardInstructionsForReply()` 同步去掉端点与模型入参。

- iPhone 17 模拟器 Debug，`ChatTurnExecutionTests` 全部 12 项通过。新增 `testAnyProviderReceivesOpenUICardPromptWhenEnabled` 用默认的 `example.invalid` 端点与 `test` 模型（非 DeepSeek 组合）验证：开启时出站系统提示携带完整 `openui-lang` 目录（替身记录为 `.openUI`），关闭时为 `.standard`；原有 DeepSeek 预算卡落库与重开顺序用例继续通过。
- 草稿废弃用例改为直接断言门控语义：关闭开关 `cardInstructionsForReply()` 返回 nil，开启后任意模型返回的提示均含 `root = Card(` 示例与原生 Widget 格式说明。
- Swift Package `GenerativeReplyTests` 4 项通过；Android `GenerativeReplyContractTest` 通过（Android 无 OpenUI 宿主，仅共享流式分包契约，本次无生产代码改动）；`npm run typecheck` 通过。
- 弱模型的实际出卡率没有承诺：无 benchmark 前不保证任意模型都能产出可校验程序，失败时按文字摘要展示。真实多模型出卡率待质量评测体系建设后补测。

## 厂商与多模型配置

2026-12-02。iOS 与 Android 从设置编辑服务商，选预设填写官方地址，从同一连接勾选多个聊天模型。上下文窗口随模型保存，并影响出站历史裁剪。[服务商配置](F_01_provider-model-settings.md) · [请求预算](F_04_streaming-context.md)

| 验证 | 结果 |
| --- | --- |
| 单测 | Swift Package 81 项，Android JVM 113 项。新增回归读取 `context_window` 和 `context_length`，识别方舟非聊天模型，检查 1,024 tokens 预算时出站只保留本轮，以及新旧配置字段往返。 |
| 构建与迁移 | iOS 27 模拟器通过 `PaperButterfly.xcworkspace` 构建，旧版 SwiftData 夹具可迁移并重新读出新保存的 131,072。Android Debug APK 和测试 APK 构建通过，`TurnStorageTest` 4 项通过，保留 Room v1–v3 历史和默认模型，v4 保存后可重新打开读取窗口。 |
| 模拟器界面 | iPhone 17 模拟器、Android 16 模拟器通过正常设置入口验证预设、自动填地址、勾选两个模型、保存和重启。短期开在本机的转发仅为测试时从钥匙串注入凭证，真实列表响应来自 DeepSeek。SQLite 重新读到同一服务商的两个模型。iOS 分别保存了 1,048,576，Android 手动覆盖 Pro 后分别读到 1,048,576 和 131,072。 |
| 厂商接口 | macOS 直连 DeepSeek 和火山方舟的 `/models` 均返回 HTTP 200。DeepSeek 的两个模型均报 1,048,576。方舟返回 50 条，其中 26 条明确支持 Chat Completions，25 条带窗口。智谱、OpenAI、Anthropic 在本机缺少测试凭证，待登录后验证。 |
| 真机 | 本轮使用模拟器，待补实际设备的连接和凭证持久化验收。 |

### 阿里云百炼与百度智能云千帆预设

2026-12-02。双端添加百炼北京 DashScope 公共接入和千帆 v2 推理的 Base URL，使用各自的品牌图标。iOS 模拟器从设置选择两项，逐项核对地址栏；Android Debug 构建及 JVM 113 项全通过，Android 模拟器同样核对两项和地址回填。无凭证连通检查中，百炼兼容 `/models` 返回 401，千帆 `/v2/models` 返回 403。本机钥匙串未配置两家测试 Key，待验证带 Key 的模型发现与聊天。[百炼官方地址](https://help.aliyun.com/zh/model-studio/base-url) · [千帆官方地址](https://cloud.baidu.com/doc/qianfan-docs/s/Fm9l6ocai)

### 自定义服务商的 API 格式

2026-12-08。iOS 和 Android 从「设置 → 添加服务商 → 自定义」进入，OpenAI 默认选中。选择 Anthropic 并手动添加模型后保存，重启 App 再次进入编辑页，Anthropic 仍选中。SwiftData 和 Room 重新读出该服务商的 `anthropic` 类型，自定义地址与模型均保留。[服务商行为](F_01_provider-model-settings.md)

| 验证 | 结果 |
| --- | --- |
| 单测与构建 | Swift Package 85 项、Android JVM 126 项通过。iOS Release 模拟器构建、Android Debug App 和测试 APK 构建通过。双端请求用例断言原生模型列表、Messages 请求路径和认证头、系统提示、流式回复和工具结果。Swift 另断言原生图片块和 token 用量，Android 另断言非流式回复。 |
| 模拟器 | iPhone 17（iOS 27.0）通过临时 XCUITest，Android 14 在实际设置页完成同场景。并排检查两端截图和数据库中的格式值。 |
| 真实服务 | Swift 生产适配器在 macOS 直连、Android 生产适配器在 Android 14 模拟器直连同一真实自定义网关。两种格式都读取到 `claude-sonnet-4-6`，发出短问题后收到预期的流式回复。Swift 两种格式各列出 12 个模型。目录中的 `claude-haiku-4-5` 在 Swift 两种格式的对话请求均返回 503，网关提示当前分组无可用渠道。 |
| 遗留 | 真实服务覆盖模型发现和文本对话。Anthropic 视觉图片及工具往返仍为请求测试证据，实体设备和 Anthropic 官方账号待验收。 |

### 聊天模型生成参数互导

2026-12-08。iOS 导出的 v1 Anthropic 配置包含温度 0.4 和最大输出 4,096 tokens。Android 从设置走导入预览、应用并读取 Room，确认两项已写入。同一模型再次导入缺少字段的旧配置，或只更新其中一项时，原值按字段保留。Android 导出温度 0 和最大输出 8,192 tokens 的配置后，iOS 通过设置存储导入并重新读取 SwiftData，两项数值与 Anthropic 类型、400,000 tokens 上下文窗口一并保留。iOS 再导入省略两个可选字段的配置，已存数值仍可读回。[传输规则](F_02_config-transfer.md)

Swift 配置协议单测 5 项、Android JVM 127 项通过。Android Debug 双包构建通过，Android 14 模拟器的存储回归与 iPhone 17 模拟器的跨端导入验证通过。此次验证覆盖配置传输和持久化。

### Grok 官方预设

2026-12-19。基于 `22af444` 的当前工作区，使用 iPhone 17（iOS 27.0）和 Android 14 模拟器。[服务商配置](F_01_provider-model-settings.md) · [配置传输](F_02_config-transfer.md)

| 验证项 | 结果 |
| --- | --- |
| 预设与表单 | 两端从「添加服务商 → Base URL → Grok」选择后，回填 `Grok` 和 `https://api.grok.com/v1`。对照预设列表和表单截图，核对同一图标、字段顺序及测试连接入口。两端手动添加 `grok-4.7` 后保存。 |
| 双向互导 | Android 在设置页导入 iOS 导出的实际 v1 文本，并重新读取 Room。另导入旧式 v1 载荷，省略 `providerType`，仍按 OpenAI 兼容格式保存旧官方地址。iOS 通过设置存储入口导入 Android 导出的实际 v1 文本，并重新打开 SwiftData。核对名称、API 格式、新旧 Base URL 和模型 ID，原 Grok 服务商 ID 在合并后保留。iOS 自动化剪贴板读入未通过，导入验收覆盖设置存储及读回。 |
| 单测与构建 | `swift test --package-path Packages/PaperButterflyCore` 通过 125 项，Android `:app:testDebugUnitTest` 通过 157 项。iOS 模拟器构建、Android `:app:assembleDebug` 与 `:app:assembleDebugAndroidTest` 通过。双端请求用例核对两个官方域名下的默认请求和显式最低思考档位。 |
| 真实服务 | 双端模拟器用生产适配器和已保存的 Grok 预设地址直连官方服务，读取到 12 个模型条目，`grok-4.7` 流式回答 19 + 23 得到 42。测试 Key 从 Mac 登录钥匙串的 `xai` 账户按需读取，经管道传入。 |

## 模式 A 储蓄程序 iOS 隔离探针

2026-12-03。macOS arm64、Node.js 20.20.2、npm 10.8.2、Xcode 27.2（27B52），iPhone 17 模拟器运行 iOS 27.0。以独立锁文件从干净临时目录构建 `lang-core 1.2.0` 探针，使用 `swiftc -O` 编译模拟器可执行文件。以下命令在 npm 缓存齐全时通过，实际 JSON 与已归档预期逐字段相同。[复跑说明](../../Tools/openui-probe/README.md) · [预期输出](../../Tools/openui-probe/expected.json)

```sh
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer npm_config_offline=true bash Tools/openui-probe/run-ios.sh
```

| 模拟器实测 | 图表点数 | 累计投入 | 期末余额 | 卡面余额 |
| --- | ---: | ---: | ---: | ---: |
| 以 30 年初始值求值 | 31 | 190,000 | 460,806.76 | $460,807 |
| 将期限改为 10 年后再次求值 | 11 | 70,000 | 94,111.23 | $94,111 |

- **解析与绑定。** 根节点为 `Card`，初始树有 27 个组件节点。四个滑块和重置动作的目标均为 `$initial`、`$monthly`、`$years`、`$rate`。分片终态与一次性解析的组件树相同，解析错误、未解析引用和求值错误均为零。
- **网络限制与失败对照。** 模拟器中的探针进程在 `deny network*` 规则下从本地加载并完成求值。相同规则下的 TCP 回环连接返回 `Operation not permitted`。在独立副本中将 10 年预期改为 12 点后，脚本报告实测 11、预期 12，并以状态 1 退出。
- **覆盖范围。** 本次验证为 iOS 模拟器隔离构建和内核回归。真机触控、Android Release 和真实模型聊天属于后续任务。[实施清单](../GENERATIVE_UI_MODE_A_TODO.md)

## 模式 A 全量目录与预算兼容回归

2026-12-03。在 iPhone 17 模拟器（iOS 27.0，系统 JavaScriptCore）和 arm64 Android 16 模拟器（API 36，独立 Release APK，Hermes 0.81.5）运行同一批 JS 和输入。Node 20.20.2 也运行相同 10 项。iOS 进程禁止联网，Android APK 从包内读取资源，合并清单无网络权限。[复跑命令](../../Tools/openui-probe/README.md#双端目录与历史兼容回归)

| 验证 | 实际结果 |
| --- | --- |
| 4 项旧目录兼容 | 在 0.1.2 和 1.2.0 下分别通过有效历史消息、拒绝追加非法状态的样例。完整树均含两段文字、两项指标和半环图，金额为总计 ¥300、人均 ¥100、门票 ¥120、餐饮 ¥180，摘要与保存的快照一致。 |
| 1 项储蓄本地求值 | 30 年和 10 年的曲线分别有 31 点和 11 点，余额分别为 460,806.76 和 94,111.23。两端三个卡面指标的美元文本均与预期逐字一致。 |
| 5 项目录解析 | 每个目录各解析同一主聊天程序，两个扩展程序再单独运行。三个目录依次覆盖 55、60、60 个组件名，去重为 65。两端都编译了从同一规格生成的字段表，校验节点名称和必填、可选属性，并与固定树逐字段对比。另核对 71 个去重函数和 1 个注册动作的规格，函数和动作行为按实施清单逐项验收。 |
| iOS 主工程 Release XCTest | 2 项通过。用临时 SwiftData 文件写入 v1 消息原始载荷，重新开库后核对程序、版本、ID、文字快照及三个有序内容块。既有 `DirectTurnExecutor` 发送与读回用例也通过，该用例的模型传输由测试代替。Android 已验证同一条历史消息的程序解析，Room 历史恢复待接入。 |
| Android 引擎对照 | Hermes 使用精确配套的 JSI 库，完成离线求值和货币格式化。另一候选 `jsc-android-intl:2026004.0.1` 可构建安装，加载旧预算 JS 时出现 `BigInt` 未定义，未通过此基线。 |
| 探针体积 | 双端共用的储蓄 JS 为 674,978 B，gzip 为 157,304 B。Hermes Release 的 `libhermes.so` 在 arm64-v8a、armeabi-v7a、x86、x86_64 下分别为 2,136,264、1,479,588、2,615,960、2,221,664 B。四 ABI 探针 APK 共 16,768,959 B，包含 JSI、fbjni、C++ 运行库及全部测试资源，通过 16 KiB ZIP 对齐检查。仅 arm64-v8a 在模拟器上执行。 |

本次登记组件的解析及字段契约。手势、逐组件原生显示、真实模型质量、主工程性能和真机测试待验。[逐组件状态](../GENERATIVE_UI_MODE_A_TODO.md#4-全部组件的实施与验收) · [快照](../../contracts/openui/README.md) · [历史消息](../../contracts/v1/examples/budget-history-v1.json) · [iOS 主工程测试](../../PaperButterflyTests/ChatTurnExecutionTests.swift)

## 模式 A 双端 JSC 选型

2026-12-03。为减少单人维护的运行时和构建分支，模式 A 统一采用 JavaScriptCore。iOS 使用系统框架。Android 默认探针从 npm 锁定的 `jsc-android@294992.0.0` 提取同版本的 C 头文件与带国际化支持的原生库。两端都直接执行 esbuild 产出的包内 JS。早先 Maven 版本缺少 `BigInt` 的对照结果见上节。[Android 构建](../../Tools/openui-probe/android/build.gradle.kts) · [依赖锁](../../Tools/openui-probe/package-lock.json) · [上游构建配置](https://github.com/react-native-community/jsc-android-buildscripts/blob/v294992.0.0/package.json)

| 项目 | 实测结果 |
| --- | --- |
| 双端功能 | iPhone 17 模拟器（iOS 27.0，系统 JSC）和 Android 16 模拟器（API 36，arm64，4 KiB 页，独立 Release APK）各通过 11 项，Node 也通过同组用例。大整数输入 9007199254740993 加 2 后得到 9007199254740995，结果类型为 `bigint`。另 10 项覆盖历史预算、新旧内核拒绝非法状态、储蓄 31→11 点和全部 65 种组件的解析树。 |
| 构建与包体 | 从锁文件安装依赖，使用默认 Gradle 命令打包。四个 ABI 均含 JSC、C++ 运行库和 JNI 桥。arm64 三个库未压缩文件合计 21,195,416 B（20.21 MiB），其中 JSC 为 19,896,032 B。储蓄 JS 为 581,041 B，gzip 为 135,160 B。 |
| 发布遗留 | 在 APK 内检查 ELF，arm64 JSC 有两个 4 KiB 对齐的加载段，x86_64 JSC 的加载段也按 4 KiB 对齐。待取得支持 16 KiB 的 JSC 库并上机复验。当前执行覆盖 arm64 模拟器，主 App 集成、真机启动和常驻内存仍待测。 |

复跑命令、使用的共享输入与预期结果见[探针说明](../../Tools/openui-probe/README.md#双端目录与历史兼容回归)。生产接入与 16 KiB 验收由[实施清单](../GENERATIVE_UI_MODE_A_TODO.md)跟踪。

## 流式卡片与 65 项双端视觉检查

2026-12-03 · 在 iPhone 17 模拟器（iOS 27.0，主工程 Release）和 Android 16 arm64 模拟器（API 36，主工程 Debug）打开实际聊天页。iOS 使用 SwiftData、生产回复装配器和 `ConversationView`，Android 使用 Room 和 `ChatScreen`。下表统计用户能在聊天气泡看到的结果。[双端截图与逐项输入](../reviews/GENERATIVE_UI_MODE_A_VISUAL_QA_2026-12-03.html)

| 测试输入 | iOS | Android |
| --- | --- | --- |
| 模式 A 主聊天 55 项、国际象棋 5 项、皇室战争 5 项 | 65/65 在原位置显示「暂时无法显示这张卡片。」 | 65/65 显示相同提示，修复前 65/65 在横向滚动的代码块中暴露程序 |
| 两端正式支持的费用对比 Widget | 显示甲 44 元、乙 23 元 | 相同标签、数值与相对条长 |
| v1 历史预算程序 | 显示总预算 ¥300、每人 ¥100 和两项支出 | 显示不可用提示 |
| 深色大字 | 分别检查原生对比图与 Slider 回退，使用 accessibility1 | 同两例采用 1.5 倍字体，深色对比图仍能读到两组数值 |

65 项均使用独立程序，必要时包在布局、列表、地图或 SVG 容器内。先用锁定的 1.2.0 目录检查输入确实产生目标节点，再采集各自聊天页，对照截图文字和 Android Compose 语义。两端模式 A 目标组件实际显示数都是 0/65。其排版、触控和读屏仍待接入各自渲染器后验证。已有原生对比图在两个平台都将金额右对齐，44 元的柱条长于 23 元。iOS 标题有图标，两端采用各自平台的配色。本轮设备均为模拟器。

### 真实模型的流式回复

向 DeepSeek 的 `deepseek-flash` 发送项目的原生对比图指令和同一组价格，记录一次真实 SSE 回复的 95 个非空正文分片。在两个客户端的生产展示解析器逐片重放，并从聊天页采集第 69、70 和 95 个分片对应的画面。第 69 片时费用数据已到齐，两端只显示前文。第 70 片闭合围栏，回复仍在生成，图表显示 44 元和 23 元。第 95 片下方已有 21 元差额说明。两个平台均在第 70 片首次生成卡片块，逐片检查均未显示 JSON 或围栏标签。这是同一份在线回复的双端重放。[三个时刻的截图](../reviews/evidence/WIDGET_STREAM_2026-12-03.webp) · [分片记录与聊天截图](../reviews/GENERATIVE_UI_MODE_A_VISUAL_QA_2026-12-03.html#LiveReady)

### 回归覆盖

- Swift Package 81 项、Android JVM 114 项、iOS 主工程 `ChatTurnExecutionTests` 15 项均通过。新增两端逐字符切分测试，覆盖标签、程序体、闭合围栏、后续正文、不支持的目录、普通代码示例、用户消息和复制文本。iOS 同时验证撤稿、取消、旧预算回读和完成前的展示顺序。[Swift 主工程用例](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ChatWidgetTest.kt)
- 修复后每端采集 74 张聊天画面，包括 65 个目标组件和 9 个流式、历史及显示设置对照。截图页额外收录 Slider 修复前的双端画面。菜单中可查看对应的完整测试输入，真实回复的三个条目同时附原始正文分片。[逐项截图](../reviews/GENERATIVE_UI_MODE_A_VISUAL_QA_2026-12-03.html)

## 模式 A 正式聊天与旧卡下线

2026-12-03。iOS 使用 iPhone 17 模拟器、系统 JavaScriptCore 和 Release 配置。Android 使用 Android 16 arm64 模拟器，`getconf PAGE_SIZE` 返回 4096，设备界面用 Debug 包验收，另构建了未签名 Release APK。

| 检查 | 实际观察 |
| --- | --- |
| 真实模型请求 | iOS 从聊天发送控制器、Android 从聊天输入框各自发送“买齐 100 件，甲店共 44 元，乙店共 23 元，请用柱状图展示并说明差额”。本机转发器仅添加服务鉴权并转发实际请求与 SSE。两端送达 `deepseek-flash` 的 system 消息均包含同一份新版目录，不含旧 Widget 或四组件预算指令。两份回复均呈现 44、23 和 21 元差额。[模型原文和截图](../reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Live) |
| 历史会话 | 旧预算保留“总预算 ¥300、每人 ¥100、门票 ¥120、餐饮 ¥180”，旧费用 Widget 保留“100 件 · 甲 44 元 · 乙 23 元”。双端能从助手历史内容恢复这些字段，iOS 另以 SQLite 持久化的 SwiftData 库重开 v1 快照。复制和下一轮上下文共用历史文字转换。[预算与费用截图](../reviews/evidence/MODE_A_NATIVE_CHAT_2026-12-03.webp) |
| 逐组件画面 | 65 条独立输入经过两个正式聊天页，31 个样例在两端都生成原生组件，34 个都显示回退。额外检查储蓄组合、两种历史卡、真实回复，以及 Slider、Chart 的深色大字。修正了 iOS 单点趋势无数据标记、单选器垂直留白、短图缺精确数值及货币单位位置。[逐项对照](../reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html) · [可复跑输入](../../contracts/openui/examples/native-chat-cases.json) |
| 本地互动 | iOS 从历史对话中实际拖动滑块，关联文字从“当前数量 3”变为“当前数量 8”，点击重置回到 3。Android 从正式聊天组件执行同一调节并点击重置，画面数值同为 3 → 8 → 3。单独用上游储蓄程序验证默认 31 点、10 年 11 点、余额 94,111.23 和 0% 时的 70,000.00。 |
| 模型输出兼容 | Android 真实回复曾使用未加引号的中文对象键、给可选样式标注参数名。保留这两种写法的回归输入，验证文字常量原样保留，未知参数、无效控件和循环引用回退。[求值回归](../../GenerativeUI/native/runtime.test.mjs) |
| 随包资源 | 独立目录按锁文件离线安装与重建。JS 和提示与 Release APK 中的资源逐字节相同。JS 460,037 字节，gzip 108,093 字节；APK 中 arm64 的 JSC 动态库 19,896,032 字节。该尺寸为库文件大小。 |

共享 JS 5 项、Swift 核心 81 项、iOS 应用 18 项和设置 UI 1 项、Android JVM 114 项与仪器 10 项均通过；TypeScript 检查通过。另运行了上表的设备手势与视觉检查。长期回归入口为 [iOS 聊天测试](../../PaperButterflyTests/ChatTurnExecutionTests.swift)、[Android 聊天测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt) 和项目根目录的 `npm test`。

实体 iPhone 当时离线，ADB 仅连接模拟器。旧 JSC arm64 库部分 ELF 段按 4 KiB 对齐，仍须替换或重建后在 16 KiB Android 设备验证。真实模型覆盖本次费用对比题；20 条语料、可渲染率 ≥95%、真机冷启动与内存门槛，以及全部组件的视觉变体仍在[实施清单](../GENERATIVE_UI_MODE_A_TODO.md)中。

## 正式聊天组件参数与交互

2026-12-03，在 iPhone 17（iOS 27.0 模拟器）与 Android API 36 模拟器上从普通聊天入口检查已开放目录。共享回归覆盖 31 个组件的 108 个顶层参数。逐屏记录在每个平台各有 16 张，含图文混排、表格内徽标、六类图表、表单、按钮、浮层及两组深色大字画面。[逐屏对照与观察](../reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html) · [参数组合](../../contracts/openui/examples/native-chat-variants.json)

两端均实际请求 DeepSeek 的 `deepseek-flash`，得到交通 40 元、住宿 60 元的环形图。在数字表单清空人数后，提交触发必填提示；输入 5 再提交，两端发往实际模型的用户消息都包含“提交人数”和数值型 `{"count":5}`。另在宿主测试中核对提交保留编辑中的草稿。[模型原文及界面](../reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html)

## 新版卡片自动纠错

2026-12-03，正式聊天共用随 App 分发的纠错规则。iOS 与 Android 对同一组 31 个组件逐个插入尾随逗号，均得到与原程序相同的组件树及文字摘要。额外的 20 条共享用例覆盖可修复与必须回退的输入，其中两例直接取自当日 Gemma 的原始输出。[输入与预期](../../contracts/openui/examples/syntax-recovery.json) · [共享规则](../../GenerativeUI/native/syntax.mjs)

将真实模型的班车时刻表经本机 SSE 回放到两个 App 的普通发送入口。每端读取数据库中的新回复。完整原文和只去掉末尾围栏、由服务正常结束的对照都生成可读卡片，包含“海风号 · 09:20”和“山野号 · 14:35”。同一份缺围栏输入改为 `finish_reason=length` 后，两端都保留原有正文并回退。六次请求都在服务端核对到随包发送的正式卡片指令。这项测试复用了已采集的模型输出。[完整模型回复](../reviews/evidence/OPENUI_MODEL_REPLIES_2026-12-03.json)

用本机模型运行器对两种已安装的 31B 模型各运行相同的 20 道题，一次一题，temperature 0、seed 7、上下文 4096、最大输出 768、关闭思考。模型看到相同的 3972 字节卡片指令，每个回答保留原文及结束原因。用最终安装包对应的 JS 入口分别评分。应出卡题涵盖班车、博物馆、复习、天气、清单、代码、状态徽标、浮层、预算、储蓄、旅行表单和环形图。[固定问题](../../contracts/openui/examples/model-quality-cases.json) · [回放命令](../../contracts/openui/README.md#自动纠错与模型回放)

| 模型 | 开启纠错前可渲染 | 开启纠错后可渲染 | 满足该题内容或交互断言 | 应正文且未误出卡 |
| --- | ---: | ---: | ---: | ---: |
| `gemma4:31b` | 0/12 | 7/12 | 7/12 | 8/8 |
| `nexusriot/gemma-4-abliterated:31b` | 0/12 | 7/12 | 6/12 | 8/8 |

两种模型都从跨行排版、单个组件缺少数组括号等纠错中获益。第二种模型的博物馆卡可渲染，但未通过该题的内容或组件断言。两者均低于首发可渲染率 ≥95% 目标。这批问法用于开发回归，结果仅代表这些输入和权重，每题只生成一次，尚无独立语料复测或真机验收。[带模型权重摘要的原始回答](../reviews/evidence/OPENUI_MODEL_REPLIES_2026-12-03.json)

本轮最终回归为共享内核 13 项、Swift 核心 81 项、iOS 应用 21 项及 UI 1 项、Android 仪器 14 项、Android JVM 114 项，均通过。TypeScript 类型检查与 Android Release 打包通过。Android JVM 的一次较早运行在与卡片无关的 `ApiConfigTransferTest` 序列化时间字段比较上失败，最终完整复跑通过。设备记录来自模拟器。[iOS 回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

### 模型二次修复

2026-12-07，从两端正式聊天执行器回放一个属性名写错的票价卡片，回复包含卡片前后的正文。暂停第二个 SSE 响应时，两端消息仍在生成，展示前文，卡片与后文继续等待。第二次请求只带同一模型、有关签名、坏卡程序和结构化错误。修好后重新读取 SwiftData 和 Room，同一条助手消息中依次为前文、票价卡片和后文。iOS 还覆盖修复后依然无效和用户停止，均保留后文。[iOS 聊天回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 聊天回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

使用相同的共享修复入口向真实 DeepSeek Flash 发出一次 SSE 修复请求。HTTP 200，约 1.21 秒完成，输入 409 token、输出 178 token。返回通过同一端内校验，文字摘要保留「票价 ¥120」。这次实测从本机调用修复接口，手机端聊天链路使用固定 SSE 输入验证。[共享回归](../../GenerativeUI/native/runtime.test.mjs)

共享 JS 28 项、iOS 聊天 XCTest 28 项、Android JVM 123 项、Android 模拟器 OpenUI 仪器 15 项通过。iOS 模拟器 App 与 Android Debug APK 构建通过。实体设备和更多真实模型的修复成功率仍待验证。

同日，对黄金问题第 15 轮的坏卡单独发起两组各 10 次真实 DeepSeek Flash 修复。两组沿用相同程序、错误、组件提示和校验器。默认思考且限制 2,048 输出 token 的组 0/10 通过，十次均触及输出上限。去掉请求输出上限且关闭思考的组 9/10 在 8 秒内通过，均保留折线图原始六个数据点，另一次仍多传一个图表参数。后一组按 API 用量折合 ¥0.11。这是同一个输入的重复试验。[原设置逐次记录](../reviews/evidence/GOLD_ANALYSIS_REPAIR_REPLAY_10_2026-12-07.json) · [新设置逐次记录](../reviews/evidence/GOLD_ANALYSIS_REPAIR_FAST_REPLAY_10_2026-12-07.json)

双端正式执行器测试捕获的官方 DeepSeek 修复请求包含 `thinking.type=disabled`，省略 `max_tokens`，验证通过的卡片仍写回原助手消息。Swift Core 83 项、iOS 聊天 XCTest 28 项、Android JVM 123 项和 Android 模拟器 OpenUI 仪器 15 项通过。

#### 二次修卡的跨厂商思考适配

2026-12-08。Swift 和 Kotlin 通过实际模型传输层捕获同一组 20 种路由的请求体。每种路由分别验证普通请求和最低思考请求，覆盖原生 Claude Messages 的关闭、仅工具间思考和最低档三种情况，以及 OpenAI 兼容接口的各厂商字段。未知网关和未识别模型沿用默认值。回归检查普通首轮和 DeepSeek 官方搜索的请求字段，并验证服务在首段正文前拒绝思考参数时重试一次。iOS 另覆盖其他参数出错、限频及已有正文时的处理。厂商配置和导入导出回归随双端单测执行。[Swift 请求回归](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 请求回归](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt) · [Android 修卡回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

从 Mac 用 Swift 客户端正式模型传输层向真实服务重放同一张黄金走势图的修复输入。为测量完整输出，回放未加当时 App 的 8 秒截止时间，产物仍用同一运行时检查。

| 路由 | 完整返回耗时 | 运行时校验 |
| --- | --- | --- |
| 讯通 Anthropic Messages · Claude Opus 5.5 · `output_config.effort=low` | 3 次分别为 10.31、10.21、11.61 秒 | 3/3 通过，均超过 App 的 8 秒期限 |
| DeepSeek 官方 · DeepSeek Flash · `thinking.type=disabled` | 4.55 秒 | 通过，符合 8 秒期限 |
| 火山方舟 · 豆包 Seed 2.1 Lite · `thinking.type=disabled` | 10.50 秒 | 未通过 |

共享 JS 28 项、Swift Core 88 项、iPhone 17 模拟器 iOS 聊天测试 30 项、Android JVM 134 项、Android 14 模拟器测试 24 项通过，其中 OpenUI 16 项。Android Debug APK 和 iOS 模拟器 Release App 构建通过。其他厂商在本轮使用出站请求回归验证，真实服务和实体手机待复测。

参数依据见 [Claude Messages](https://platform.claude.com/docs/en/build-with-claude/thinking)、[Claude OpenAI 兼容接口](https://platform.claude.com/docs/en/cli-sdks-libraries/libraries/openai-sdk)、[OpenAI](https://developers.openai.com/api/docs/guides/reasoning)、[DeepSeek](https://api-docs.deepseek.com/guides/thinking_mode/)、[火山方舟](https://docs.volcengine.com/docs/ark/structured-output-beta?lang=zh)、[智谱](https://docs.z.ai/guides/capabilities/thinking)、[阿里云百炼](https://www.alibabacloud.com/help/en/model-studio/deep-thinking)、[百度千帆](https://cloud.baidu.com/doc/qianfan-api/s/5mwsodmx3)、[Gemini](https://aistudio.google.com/docs/openai)、[Kimi](https://huggingface.co/moonshotai/Kimi-K2.6)、[Grok](https://docs.grok.com/developers/model-capabilities/text/reasoning)、[MiniMax](https://platform.minimax.io/docs/api-reference/text-openai-api)。

同日将双端二次修卡期限从 8 秒调至 15 秒。从 iPhone 17 和 Android 14 模拟器的聊天执行器回放票价卡片，在修卡响应前额外等待 10.5 秒。双端都通过校验并将修复结果写回原消息。iOS 的取消和无效产物回归、Android 的参数拒绝重试回归通过。本次限时验证使用延迟回放。[iOS 聊天回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [Android 修卡回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 趋势分析的选卡与工具收尾

2026-12-03，连接 iPhone 16 Pro Max，只读核对三条近期国内金价问题、对应助手记录和生成式界面开关。开关已开启。DeepSeek Flash 的两条已完成消息分别保存 48 和 38 个来源，只留下正文。豆包 Seed 2.1 Lite 的一条保存 12 个来源，保留了卡片回退块，没有可渲染程序。旧库没有保存该无效程序的源码，无法还原具体语法错误。三个问题措辞略有不同，原句“分析一下国内最近黄金价格波动和波动原因”对应 38 个来源的那一条。[三轮核验及新版逐请求记录](../reviews/evidence/GOLD_ANALYSIS_MOBILE_2026-12-03.json)

上游基线为 `068982d`。上游直连模式在服务端生成整份 OpenUI 指令，要求用 DSL 构成回答，并给出按内容选图、表格及普通知识题的规则。云端模式还把规格及示例交给 Gateway 生成指令、校验和纠错。PaperButterfly 的聊天保留正文与围栏混排。旧指令只在列举预算等场景后说“可给一张卡”，示例仅有费用柱状图；联网查证轮也没有明确收尾交付。基线复测中，DeepSeek 有一次主动给出有效表格，豆包有一次在已撤工具后仍继续要求调用，最终没有回答正文。设备现象存在生成差异。[上游选材规则](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/prompt-options.ts) · [上游后端路由](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/chat-handler.ts)

修复后使用正常发送入口、空会话、开启生成式界面，分别经过真实的 DeepSeek 官方搜索和方舟模型的客户端工具流程。核对发出的系统消息及最终存储的回复，再用随包 JSC 核对组件树。以下是该轮观察到的结果。

| 原句或对照 | iPhone 17 模拟器（iOS 27.0） | Android API 36 模拟器 |
| --- | --- | --- |
| DeepSeek Flash，原句 | 2 个有效块，折线图与原因列表 | 1 张卡，折线图与表格 |
| 豆包 Seed 2.1 Lite，原句 | 1 张卡，折线图与原因列表 | 1 张定性表，标明搜索失败、仅能解释可能因素。博查未取得来源，未绘制价格曲线 |
| 原句追加“只用纯文字，不要图表和卡片” | DeepSeek 与豆包均返回正文，0 张卡 | 此对照未复测 |

四条原句均有可渲染组件。两次正文对照均按要求返回。在需要工具收尾的请求中验证了原始问题、工具回执和卡片指令同时送达。该检查覆盖呈现方式、消息落库及组件可渲染性，未对模型引用的每个金融点位进行独立审计。单题结果不能代表全目录的模型可渲染率。[逐次结果与指令摘要](../reviews/evidence/GOLD_ANALYSIS_MOBILE_2026-12-03.json) · [跨领域固定用例](../../contracts/openui/examples/implicit-analysis-cases.json)

为隔离搜索结果的影响，另固定同一条豆包真实工具回执历史、用户原句和模型，分别替换系统指令，各生成两次。旧指令得到 0/2 个可渲染回答，其中一次在没有工具的请求上继续发出工具调用，另一次在同一图中混用了人民币/克与美元/盎司，且数值列含 null。单独更新选卡指令的两次仍继续请求工具。加入明确让模型根据已有证据收尾的指令后，这两次均返回了可渲染折线图。该受控样本不能确定真机原有豆包卡片的具体错误。[同证据分组结果](../reviews/evidence/GOLD_ANALYSIS_MOBILE_2026-12-03.json)

独立的四道固定题使用本机 `gemma4:31b` 与同一份新版提示词。订单时间序列、同单位的本地价格序列及无数值的等待原因三题均通过组件与内容断言，要求纯文字的对照未出卡。可从项目根目录运行 `node Tools/openui-benchmark.mjs --replay docs/reviews/evidence/OPENUI_IMPLICIT_ANALYSIS_2026-12-03.json`。[原始回复](../reviews/evidence/OPENUI_IMPLICIT_ANALYSIS_2026-12-03.json)

用户确认覆盖升级后，使用已有应用签名在 iPhone 16 Pro Max（iOS 27.2.1）保留数据安装。用手机已有的两个模型配置，从正常聊天发送入口分别发送原句，两次都完成。DeepSeek 保存 1 张上海金折线图卡和 71 个来源。豆包保存 1 张含国际与国内两幅分单位折线图、原因列表的卡片和 8 个来源。两条记录均无失败卡片。验证结束后重新安装、启动同一指令版本的正式 Release 包，再独立读取手机 SwiftData，确认旧的 3 条问题仍在，新建的两个会话各有 1 张目录版本 2 的卡片。截图取自该手机用落库程序渲染的首张卡片。[DeepSeek 真机画面](../reviews/evidence/GOLD_TREND_IPHONE_DEEPSEEK_2026-12-03.webp) · [豆包真机画面](../reviews/evidence/GOLD_TREND_IPHONE_DOUBAO_2026-12-03.webp) · [读库结果](../reviews/evidence/GOLD_ANALYSIS_MOBILE_2026-12-03.json)

## 空白新对话与 Anthropic 组件回复

2026-12-08。会话基线为打开「新对话」就写入空记录。修复后从 iPhone 17（iOS 27.0）和 Android 14 模拟器的实际对话列表打开新对话，不输入直接返回。双端仍显示「还没有对话」，SwiftData 和 Room 的数据库检查均为零条会话。再次发送首条消息时会话和消息一并写入。Android 另验证首轮写入遇到重复请求约束时整笔回滚，以及主动保存标题能建立会话。[会话规则](F_03_conversations-rewind.md)

使用用户提供的真实自定义网关、`claude-sonnet-4-6` 和博查，复现「分析国内最近黄金价格走向以及波动原因」。基线的查证收尾请求虽已撤下工具定义，仍含原生工具回合。网关返回 HTTP 200 及 `tool_use`，无文字，Swift 出现「模型没有返回任何内容」。修复后检查两端出站请求，查证阶段仍发送工具定义及原生回执。收尾请求保留 OpenUI 指令和查证结果，查证结果作为普通资料送入，模型返回文字及 `end_turn`。[组件回复](F_10_message-cards.md)

| 验证 | 结果 |
| --- | --- |
| iOS | Swift Core 86 项、模拟器应用测试 33 项通过。真实模型经正式发送入口保存 1 张经运行时验证的卡片及 11 条来源。另验证实际返回操作与首轮落库。 |
| Android | JVM 127 项和调试构建通过。模拟器 8 项通过，含真实模型及首轮写入的事务回归。原句一次正常完成但没有可渲染卡片，再次从正式发送入口提交原句，保存 1 张经运行时验证的卡片及 12 条来源。 |
| 覆盖范围 | 真实模型与搜索接口、两端模拟器及 SQLite 读回均已覆盖。这次未更新或验证实体设备。 |

## 全量组件的双端聊天验收

2026-12-03。固定基线的 65 种组件均已由双端聊天加载。一般问题使用 55 项目录。国际象棋和皇室战争各在主目录之上增加 5 项。按组件名去重后，包含 255 个顶层参数。共享回归检查每个参数至少有一个能实际求值的输入，也检查了旧预算的文字回退。[组件契约](../../contracts/openui/README.md) · [基础程序](../../contracts/openui/examples/native-chat-cases.json) · [20 组参数变体](../../contracts/openui/examples/native-chat-variants.json)

| 验证路径 | 实际观察 |
| --- | --- |
| 正式聊天逐屏核对 | iPhone 17 模拟器（iOS 27.0）和 Android 16 模拟器（API 36）分别显示本轮新增的 34 种组件。另存棋盘与公式的深色大字画面、真实道路路线和点击视频后的画面。修复了 Android 复杂卡片高度裁切，以及竞技场首次显示黑屏。 |
| 两端随包页面和状态 | 棋盘悔棋后着法减少一手，2 秒计时器归零，跨月选择写回 2027-01-05，点击第二个地点更新所选值。沙箱内脚本改变内容高度，宿主读到 168 像素。竞技场选手牌并点击己方场地后记录了部署的卡牌。 |
| 图片与地图服务 | 双端真实下载并解码直链图片，使用博查查询「巴黎 埃菲尔铁塔」并展示对应主体。巴黎市政厅至卢浮宫的路线使用 OSRM 响应中的道路几何数据绘制。Android 模拟器通过测试机代理访问这些真实服务。 |
| 真实模型的出站目录 | 从双端正常发送路径各向 DeepSeek 发出国际象棋和皇室战争问题。实际 HTTP 请求中的系统消息包含本领域签名，无另一领域的专用组件。未配置博查的这组请求均未包含搜图组件签名。离线目录另由共享回归核对。 |
| 实体 iPhone 16 Pro Max | 使用手机已配置的 DeepSeek 和独立测试会话，分别取得一张国际象棋卡与一张皇室战争卡。前者包含 64 格棋盘和棋谱，后者对八卡速猪显示平均圣水 2.6、四卡循环 6，胜利条件为 Hog Rider。另以第一次真实回复中的中文卡名建立计算回归。 |
| YouTube | 两端点击后均创建了指向真实视频的嵌入页。用同网络浏览器点击播放时，YouTube 要求登录确认，播放进度仍为零。可从卡片打开原视频。实际连续播放、离屏恢复仍待验。 |

最终构建通过 iOS 已签名 Release 和 Android Release APK 构建。共享运行时的 16 个测试、iOS 3 个针对本次改动的应用测试和 Android 8 个仪器测试全部通过。Android 庆祝动画另在实际屏幕的内容区域检查到了可见彩色粒子。

图片、棋谱、完整的手机模型程序和固定输入收录在同一份离线报告。Node 回归、iOS 应用测试和 Android 仪器测试使用仓库内可复跑的用例。新增 34 张卡逐项截图来自两端模拟器，实体 iPhone 记录覆盖两个教练场景。Android 实体设备、完整读屏、所有游戏模式与长会话性能属于后续发布验收。[逐项截图与真机原文](../reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html) · [交互用例](../../contracts/openui/examples/surface-interactions.json) · [iOS 应用测试](../../PaperButterflyTests/OpenUISurfaceInteractionTests.swift) · [Android 仪器测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUISurfaceInteractionTest.kt) · [逐项验收清单](../GENERATIVE_UI_MODE_A_TODO.md)

## 中国象棋从正式聊天到困毙判负

2026-12-03。关掉棋类扩展时的通用目录、国际象棋目录、中国象棋目录及离线指令均有回归。一般问法“教我走当头炮”和“教我走一个困毙的残局”分别经 iOS 与 Android 的正常发送、模型回复装配及随包棋盘渲染。两端模拟器的真实 DeepSeek 请求均含 `XiangqiBoard` 签名，未混入国际象棋棋盘。初次 iOS 困毙回复额外生成了一张参数写法有误的表，导致整卡回退。更新专用指令后，两端再次用原话各取得两张可以实际走子的卡。各模型的整体出卡率仍须单独采样。

| 操作 | 观察 |
| --- | --- |
| iPhone 16 Pro Max 实体设备 | 手机使用已配置的 DeepSeek，两个新测试会话使用独立的内存聊天库。两题各生成一张中国象棋卡。分别走出炮二平五和车九平六，前者切到黑方并更新棋谱，后者显示“黑方困毙，红方胜”。 |
| iPhone 17 与 Android 16 模拟器 | 在实际模型生成的两张卡上分别完成开局与困毙着法。固定交互用例另验跨端悔棋、黑方视角逐着回放、终局禁止继续落子和悔棋后的恢复。 |
| 端内规则 | 开局有 44 种合法着法。覆盖炮架、无炮架吃子、蹩马腿、塞象眼、未过河卒、将帅照面、非法棋谱、将死、红黑双方困毙。将不能动而卒仍能走的局面继续行棋。 |
| 构建与设备范围 | 通过共享运行时测试、iOS 应用测试、Android 仪器测试和两端 Release 构建。Android 本轮使用 API 36 模拟器。 |

[两题双端画面与真机原文](../reviews/XIANGQI_2026-12-03.html) · [可复跑的规则检查](../../GenerativeUI/native/runtime.test.mjs) · [设备交互输入](../../contracts/openui/examples/surface-interactions.json)

## 上游页面编排提示

2026-12-03，将原先的精简签名目录和分项图表示例换成上游直连版的提示生成器、组件描述、编排规则和整页示例。通用离线提示从 8,540 增至 36,569 个 UTF-8 字节。逐字节比较了 iOS Release 模拟器 App 与 Android Debug APK 中的 12 份提示，并在六个真实 DeepSeek Flash 请求的 system 消息中匹配到对应的完整随包文件。[最终请求指纹、问题与实际组件](../reviews/evidence/OPENUI_UPSTREAM_PROMPT_2026-12-03.json)

| 最终普通对话用例 | iPhone 17 模拟器 | Android 16 模拟器 |
| --- | --- | --- |
| 分析一下国内最近黄金价格波动和波动原因 | 1 页，有折线图、列表与标签，保存 34 个来源 | 1 页，有折线图、列表与标签，保存 72 个来源 |
| 同一句追加“不要联网” | 1 页，有示意图、表格与列表，无行情图 | 1 页，有示意图、表格和分段选择，无行情图 |
| 用一句纯文字解释金价溢价，不要图表和卡片 | 正文，0 张卡 | 正文，0 张卡 |

从端内发送入口请求真实服务，再读取助手消息，检查落库和 JSC 求值。截图使用上述回复的原始程序在正式原生组件视图生成。23 项共享回归、TypeScript 检查、21 项 iOS 应用测试和 8 项 Android 仪器测试通过。覆盖全部 12 份提示中的 33 个整页示例实例、每项组件签名和说明，以及流式隐藏、取消和旧格式读取。[本轮两端首屏](../reviews/evidence/OPENUI_UPSTREAM_GOLD_2026-12-03.webp)

联调时模型也写过自定义函数、混用 Row 与 Grid 的参数，以及在 DSL 字符串内使用未转义的英文引号；这些输出仍可能触发原有回退。对明确可还原的图表高度错位和正文字号超出范围加入了共享回归。最终六次是固定问题的复测，不能据此推断全量模型成功率。本轮未覆盖实体手机安装、其他模型质量或行情数字审计。

## 模型无原生联网时回退博查

2026-12-03。关闭新增的端内预先搜索分支后，复现了模型拒绝函数工具时直接进入普通聊天的旧行为。两种路径均缺少博查请求和来源，一种使用无原生搜索的模型，另一种由原生搜索权限错误触发。启用修复后，双端请求回归验证博查优先返回摘要和链接，模型拒绝函数工具后的普通聊天请求仍携带这批证据。

在 iPhone 17（iOS 27.0）与 Android 16（API 36）模拟器的正式发送入口，以配置博查 Key 的会话执行三种情况。真实服务请求经本机测试代理转送，凭据从登录钥匙串读取。

| 用例 | iOS | Android |
| --- | --- | --- |
| DeepSeek V4 Pro，要求联网查找 OpenAI Structured Outputs | 首次模型请求含博查首批 4 条链接及摘要。重读助手消息有搜索活动和 8 条来源 | 首次模型请求含博查首批 4 条链接及摘要。重读助手消息有搜索活动和 10 条来源 |
| DeepSeek V4 Pro，明确要求禁止联网和搜索 | 普通模型请求，0 条搜索活动和来源 | 普通模型请求，0 条搜索活动和来源 |
| DeepSeek Flash，同一条联网问题 | 模型请求包含原生搜索，博查调用 0 次 | 模型请求包含原生搜索，博查调用 0 次 |

覆盖了真实搜索、模型请求内容和来源保存。博查来源随请求变化，Kafka 试跑中结果未包含指定的官方域名。联调覆盖模拟器，实体手机与直连网络环境待验。

## 双车错无效局面修复

2026-12-03，在 iPhone 16 Pro Max 的原聊天记录中定位问题“教我怎么走象棋里面的双车错”。助手发出了组件，原始局面为 `3aka3/R4R3/9/9/9/9/9/9/9/9 w - - 0 1`，棋规库报告缺红帅。另以红帅位于 f0 做规则对照，原回复声称将死的 a8e8 仍可被 d9 或 f9 的黑士吃掉。历史记录继续保留原局，不擅自补棋子。

修复后，“双车错”引用独立的合法教学局面。对真实模型再次发送原句，已连接 iPhone 和 Android 16 模拟器的 DeepSeek Flash 均返回带“双车错”局面名的棋盘。两端逐个点击 a5→a7、e7→e8、b6→b8、e8→e9、a7→a9，末着显示“黑方被将死，红方胜”。在实体 iPhone 重新读取原失败消息的程序并点击“双车错练习”，也能从起始局面走到将死；复测使用临时会话，未向用户旧聊天插入测试消息。[真机开局与终局](../reviews/evidence/XIANGQI_DOUBLE_ROOK_IPHONE_2026-12-03.webp)

共享回归 24 项及 TypeScript 检查通过。iPhone 17 模拟器与 Android 16 模拟器均通过共享原生视图交互用例，覆盖旧局缺帅、打开替代练习、双车错五着将死，以及原有的困毙判负和悔棋。Android 实体手机未测。[局面与走子回归](../../GenerativeUI/native/runtime.test.mjs) · [双端交互输入](../../contracts/openui/examples/surface-interactions.json)

Swift Core 82 项测试通过。iOS Release 模拟器构建及 22 项应用测试通过，使用 `xcodebuild test` 和 `ENABLE_TESTABILITY=YES ONLY_ACTIVE_ARCH=YES`。Android `:app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest` 通过，含 115 项 JVM 单测。Android 模拟器用 `adb shell am instrument` 执行 15 项现有仪器测试，均通过。一项既有的棋盘 WebView 用例在默认渲染下出现超时和渲染进程退出，切换到软件渲染后全套通过。

## 铃屋什造官网角色图

2026-12-03。实测博查的「铃屋什造 百科」「鈴屋什造 東京喰種 公式 キャラクター」「Suzuya Juuzou Tokyo Ghoul official character」。三组各取至多 8 条网页候选，结果包括百科、社区插画和商品页，没有返回动画官网的角色专页。以官网日文角色名和页面所引用的 `suzuya_02.png` 核验白发四视图。[《东京喰种》动画官网](https://www.marv.jp/special/tokyoghoul/first/chara_16.html)

iPhone 17 和 Android 16 模拟器均从聊天发送入口发送「把铃屋什造的图片展示出来」。两端均从官网下载并解码 400 × 550 图片，从助手消息读回 1 张图及其角色页，并使用正式图库视图呈现。Android 模拟器本地 DNS 无法解析外网域名，验收时用测试机的 HTTPS 隧道直连该站点。官网图片主体、图源和图库界面已人工核对。

Swift 核心 83 项、iOS 聊天执行 21 项、Android 本地 115 项及仪器 3 项测试通过。共享来源索引目前仅登记铃屋什造。已覆盖精确别名与排除多人查询，普通人物介绍和嵌入 `SearchImage` 使用同一索引。这次真实服务验收限于显式搜图入口的图片下载和显示。普通介绍的真实模型输出、其他人物命中率及实体手机待验。


## 生成式卡片逐元素入场

2026-12-04。在 iPhone 17 和 Android 16 模拟器用固定金价样例走随包求值器和正式卡片视图，逐帧检查标题、摘要、三个标签和走势图按阅读顺序出现。卡片的最终位置在动画开始前已经确定。用同一个程序按历史消息方式重新显示时，两端都直接显示内容。Android 另以模拟器系统动画缩放关闭的设置复测，内容一次显示。

共享 JavaScript 回归 25 项、TypeScript 类型检查、iOS Release 模拟器测试 22 项、Android Debug 仪器测试 9 项和 Android Release 构建通过。覆盖流式卡片首次登记、后续正文续写时保留首次时间、长表格按组入场和两端内嵌视图交互。动画帧来自固定程序，本轮未运行真实模型、未覆盖实体设备刷入或长回复上翻手势的真机验收。[iOS 卡片显示](../../PaperButterfly/Features/GenerativeUI/OpenUICard.swift) · [Android 入场动画](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/openui/OpenUIEntrance.kt) · [共享顺序与回归](../../GenerativeUI/native/runtime.test.mjs)

### 原生图表绘制和明细逐行入场

2026-12-09。在 iPhone 17（iOS 27.0）和 Android 14 arm64 模拟器使用同一组柱状图和折线图夹具。iOS 记录两个绘图区及十行明细各自的入场阶段和布局位置。Android 按帧读取正文可访问节点，核对四个咖啡品类和六个月价按序逐个出现，并重新挂载历史卡片，确认明细立即显示。双端截图确认相同的行顺序和数值，坐标轴与图例沿用各自的原生渲染。共享运行时 30 项测试、TypeScript 检查和双端 Debug 构建通过。[iOS 验证](../../PaperButterflyTests/OpenUISurfaceInteractionTests.swift) · [Android 验证](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

### 结构与数据分阶段呈现

2026-12-09。共享计划为标题、分批正文、表头、完整表格行、列表标题与说明、横向排行和原生图表安排呈现顺序。JavaScript 31 项及 TypeScript 检查通过。iOS 模拟器 34 项验证断句、卡片后的正文边界和原生图表位置。Android 模拟器 17 项从实际聊天与组件节点验证标题整块出现、表格行与横条按序入场、正文按批追加，以及后续卡片和来源的呈现顺序。

从 iPhone 模拟器聊天入口以中英文分别发送咖啡销量和黄金月均价问题。咖啡销量来自问题中的示例数字。黄金由 DeepSeek 原生联网搜索，落库的中英文回复均记录查证活动与来源，六个月价与世界银行 9 月和 12 月刊一致。录屏每段为 402 × 874，按模拟器整屏等比缩放，保留查证记录、图表和回复末尾的来源。实体设备未纳入本轮验证。[中文实录](../reviews/evidence/OPENUI_SIDE_BY_SIDE_DEMO_2026-12-09.gif) · [英文实录](../reviews/evidence/OPENUI_SIDE_BY_SIDE_DEMO_EN_2026-12-09.gif)

同日为黄金演示试录两组提问，各用中英文各问一遍。最终采用高点、低点、区间涨跌幅三个短标签，颜色分别为橙黄、绿、蓝。对两条入选回复重新读取本地保存的搜索活动、来源和组件程序，核对六个月价与原表一致。剪辑保留标签依次入场、逐月明细和来源，并在标签和折线同屏时短暂停留。

### iOS 长卡片回溯重发

2026-12-09。在 iPhone 16 Pro Max、iOS 27.2.1 上从 1.1.0 的 Meta-Harness 会话回溯并重发。客户端已保存完整回复和卡片，界面仍停在卡片入场中。真机采样记录了至少 2 分 28 秒的主线程挂起。先前两次的系统日志记录了 watchdog 终止，主线程栈包含 SwiftUI 布局、位置转换和卡片边界测量。

修复版在 iPhone 17 模拟器通过全部 45 项 iOS 应用测试。图表测试模拟首帧延迟，核对绘图区和逐行明细仍各自按序入场。[iOS 组件交互测试](../../PaperButterflyTests/OpenUISurfaceInteractionTests.swift)

同一台 iPhone 和模拟器均在独立会话中用已保存的回复执行回溯重发。真机确认卡片分段入场，流程图、表格和尾部正文完整显示，列表可滚动，回复完成后可返回聊天列表。随后用签名的常规修复包覆盖测试包，打开原会话核对已保存的卡片、正文、搜索来源和所选模型均可读取。

### 普通对话的助手回复排版

2026-12-09。在 iPhone 17（iOS 27）和 Pixel 7（Android 14）模拟器打开含相同两轮历史消息的普通对话。UI 测试确认纯文字回复与卡片前的正文左侧对齐。对照双端画面，助手回复直接显示在聊天背景上，卡片保留组件边框，用户消息保持右侧气泡，复制和回溯均显示在对应回复下方。Android 另通过卡片、后续正文和搜索来源按序呈现的用例。[iOS UI 测试](../../PaperButterflyUITests/ConversationSearchUITests.swift) · [Android UI 测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

基线 `7f8e017` 的 iOS 对齐用例量得两种正文的起点分别为 28 和 20 pt，候选版的对齐断言通过。Android 调试构建、134 项 JVM 测试以及上述两项 UI 测试通过。iOS 应用测试通过 43 项，两项图片搜索用例的失败在基线作同样复测时重现。本次使用历史消息夹具验收排版，设备覆盖为模拟器。

### 消息菜单、输入栏与英文历史列表

2026-12-09。iPhone 17 和 Pixel 7 模拟器打开相同历史夹具，核对用户消息正文的常驻气泡、助手回复下方的操作图标以及单行输入栏。长按用户消息后可打开复制、选择文字和回溯菜单，从加号可打开拍照、相册和工具。空会话列表的配置入口可打开原有服务商编辑器，取消后回到对话列表。

iOS 从中文列表经设置切为英语，核对已显示过的小时、天数和标题同时切换，重新打开应用后仍使用英语。Android 从设置切换到英语并重建 Activity，核对列表标题及配置入口。两端构建均编译了不含文字的系统启动资源，应用内品牌名随已保存语言选择。

已保存的回复夹具覆盖关键来源先于正文、候选来源折叠、编号保留和来源分批入场。Swift Core 的 4 项来源与历史追问测试通过，Android 的 135 项 JVM 测试、11 项模拟器测试通过。界面验收使用模拟器和已保存回复，尚待实体设备复测。[iOS 界面测试](../../PaperButterflyUITests/ConversationSearchUITests.swift) · [Android 界面测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

### 当前界面的 README 实录

2026-12-09。用 iPhone 17 模拟器的普通对话入口分别发送中英文黄金走势与铃屋什造问题。黄金回复由 DeepSeek 实时生成，保存的两条回复均有联网搜索和网页阅读记录。核对图表的 2026 年 6–11 月价格与世界银行 9 月刊及 12 月刊一致，首尾月跌幅为约 9.6%。[世界银行 9 月刊](https://thedocs.worldbank.org/en/doc/74e8be41ceb20fa0da750cda2f6b9e4e-0050012026/related/CMO-Pink-Sheet-September-2026.pdf#page=2) · [12 月刊](https://thedocs.worldbank.org/en/doc/74e8be41ceb20fa0da750cda2f6b9e4e-0050012026/related/CMO-Pink-Sheet-December-2026.pdf#page=2)

人物资料卡采用动画官网角色图。四次提问都省去要求附来源的句子，黄金实录仍可看到应用提供的搜索来源。成片保留查证活动、彩色标签、图表、逐月价格以及人物卡片和图片入场。各段按 iPhone 整屏比例压缩为 402 × 874，README 并排播放。[中文实录](../reviews/evidence/README_GOLD_AND_JUUZOU_ZH_2026-12-09.gif) · [英文实录](../reviews/evidence/README_GOLD_AND_JUUZOU_EN_2026-12-09.gif) · [动画官网角色页](https://www.marv.jp/special/tokyoghoul/first/chara_16.html)

### 图库语言与 README 动图

2026-12-09。iOS 消息内图库标题和大图预览操作接入共享文案目录。iPhone 17 模拟器以两种应用语言分别打开同一条历史图片消息，核对图库标题。Pixel 7 模拟器检查中英文标题并打开、关闭英文大图预览。两项 UI 用例通过。英文实际聊天录屏中，图库显示「Images」，查证进度显示英文。[iOS 用例](../../PaperButterflyUITests/AppLanguageUITests.swift) · [Android 用例](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

把反馈中的人物表格帧与原始录屏对照，残影来自 GIF 导出时跨帧保留了颜色相近的旧像素。重新导出时按每帧原始画面做颜色量化，逐帧解码核对单片和并排版本。 中文黄金动图重新按录屏的连续时间轴取帧，保留标签、折线图、逐月明细到搜索来源的显示顺序，去掉分段定位造成的回跳。


## 卡片回弹与列表粗体

2026-12-04。基线只以 98.5% 大小入场，且 iOS 在登记卡片后超过 450 毫秒会直接显示。Android 完成状态也有 450 毫秒的入场条件。本次改为从本轮新卡首次挂载触发，并用独立的缩放曲线过冲到 105.5%、轻微回落后归位。iPhone 模拟器录屏逐帧测得样例标题稳定宽度 331 像素，峰值 348 像素，之后回到原宽度。Android 模拟器用同一固定程序检查依次入场。

使用与反馈一致的中文、数字及英文混排样例，检查列表原文与带描述的 `ListItem`。Android 仪器回归直接从显示节点取排版区间，验证两个粗体区间及可读文本。iOS 模拟器截图人工确认星号消失、重点变粗。JavaScript 25 项、TypeScript、iOS Release 模拟器 22 项、Android JVM、Android 9 项回归加 1 项入场采样，以及双端 Release 构建通过。本轮未发送模型请求或覆盖实体手机安装。


## 卡片与后续正文按顺序呈现

2026-12-04。基线在每次正文增量到达时一次性布局整个回复，跟随滚动能越过仍在入场的卡片。本次把呈现进度放在聊天视图中。回复可以继续接收和保存，视图只布局到第一个仍在入场的卡片。该卡片达到本地就绪和动画结束条件后，才呈现其后的正文、下一张卡或来源区。WebView 使用首次渲染的信号，空庆祝组件也能正常确认就绪。

在 iPhone 17 模拟器的正式聊天列表一次喂入超出一屏的卡片和长尾正文。分阶段截图确认标题先进入视口，中途显示摘要和标签，尾部正文在入场后才显示。Android 仪器用同一条回复中已返回的尾部正文测试，入场前和入场中均查不到该正文，动画结束后可以读取。Swift 回归另检查两张卡的呈现边界，两端共用的 WebView 回归覆盖无可见内容的 `Celebration(false)`。

JavaScript 26 项和 TypeScript 检查通过。iOS Release 模拟器 22 项，Android JVM 回归、仪器 10 项和双端 Release 构建通过。本轮使用本地输入，未调用模型，也未覆盖安装实体设备。[iOS 渲染顺序](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 渲染顺序](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/markdown/MarkdownMessageText.kt)

2026-12-04。继续微调入场节奏，两端的分批间隔从 105 调到 115 毫秒，单组回弹从 360 调到 390 毫秒，九批动画约 1.3 秒。iOS Release 模拟器的双卡顺序回归通过，Android Debug 构建和动画结束前暂缓显示尾部正文的仪器回归通过。

## 视口跟随与逐字正文

2026-12-04。上一版只把当前卡片的开头带入视口，播完后一次显示已经收到的后续正文。这一版在每批元素入场时只滚动到足以看见该批元素的位置。卡片就绪并播完后，按可见字符逐个呈现正文。提前收到的第二张卡等待两卡之间的正文播完，末尾正文播放结束后再显示消息来源。

iPhone 17 模拟器使用正式聊天列表与固定双卡回复。第一张卡片播出各批元素时，视口纵向偏移从约 1063 点增加到约 1457 点。分时截图可见卡间正文从前缀逐步增长，第二张卡出现后，末尾正文也逐字增长。iOS Release 模拟器 23 项测试通过，含对组合 Emoji 和双卡展示边界的检查。

Android 16 模拟器从聊天的发送入口读取一次性返回的固定双卡回复。仪器测试检查第一张卡入场中有多次视口位移，记录卡间和末尾正文的每个中文前缀，并确认卡间正文未显示完整时第二张卡还未出现。Android JVM 115 项和仪器 11 项通过。实体设备的手势及视觉效果留待真机复验。全部验证使用本地输入。[iOS 聊天列表](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 聊天回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 首条消息与首段回复的定位

2026-12-04。iPhone 17 模拟器从新会话输入并发送短问题。修复前，首条气泡里的文字距导航栏下沿 144 点。iOS 原先在短列表上也执行追尾，当前改为按实际可用高度判断是否需要滚动，空白提示移到滚动内容之外。修复后，等待时与首段正文出现时均为 28 点。固定回复增长至一屏之外后，末尾仍能进入视口。另用 40 条已保存消息确认打开长历史时能看到最新消息。

Android 16 模拟器从同一发送路径核对，短问题在首段返回前后的纵向位置一致，长回复末尾跟随通过。Android 列表维持原有代码。iOS Release 模拟器的聊天执行与嵌入组件测试共 23 项通过。两端使用固定分段回复，实体设备留待复测。[iOS 聊天滚动](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 聊天滚动](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatScreen.kt)

## 搜索来源逐条入场

2026-12-04。此前来源预览在正文结束后整组出现。现在新回复的正文和卡片播完后，每隔约 175 毫秒呈现一条默认展开的来源。两端使用含卡片、末尾正文及四条来源的固定回复，从聊天发送入口验证了来源在正文之后出现。iPhone 17 与 Android 16 模拟器均观察到预览先显示已引用的第 2 条，随后加入第 1、3 条。第 4 条在打开「搜索详情」后可见。

本轮使用端内固定输入，验证范围为聊天渲染。iOS Release 模拟器常规回归 23 项，Android JVM 115 项和模拟器仪器回归 11 项通过。实体手机上的动效与手势待复验。[iOS 来源面板](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 顺序回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 长卡后半段的入场顺序

2026-12-04。用户录屏约 13.84 秒时，「核心档案」和「红色根脉与历史沿革」开始一起出现，约 14.24 秒时视口跳到后面的图表和表格。原有计划最多分九批，第九批以后的元素共用第九批。取消上限后，后续元素继续按原有约 115 毫秒间隔入场。表格和列表仍按每三行分组，末尾正文仍等到最后一批动画结束后出现。

iPhone 17 模拟器在聊天列表用 14 项固定卡片采样画面，确认第 9 至 14 项分次出现，视口向下跟随。Android 16 模拟器通过发送入口记录 14 项各自的首次出现时刻，并检查双卡之间的正文、末尾正文及搜索来源顺序。共享 JavaScript 回归 26 项和 TypeScript 检查通过。验证使用固定输入，真机修复效果待复测。[共享入场计划](../../GenerativeUI/native/runtime.mjs) · [Android 聊天回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 卡片内的标题、说明与表格逐字显示

2026-12-04。用户录屏约 10.18 秒时，「升学表现」及下面的说明整块出现，随后表格按组显示。原先逐字播放覆盖组件围栏之间和末尾的正文。现在共享入场计划也为卡片内独立的标题、说明及纯文字数字表格安排逐字播放。表头先显示，下面每一行从左到右填入，列宽按完整内容计算。接下来的视觉组件在文字显示完整后入场。

iPhone 17 模拟器使用聊天长卡样例采集分时画面，确认「升学表」到「升学表现」、说明文字和表格数字均有逐字进度，后续组件在表格之后出现。Android 16 模拟器的仪器回归逐个核对标题、说明、表头及各单元格的文字前缀，还覆盖组件分批与末尾正文和来源的顺序。共享 JavaScript 27 项、TypeScript 检查、Android JVM 115 项和仪器回归 12 项通过。验证使用固定输入，真机效果待复测。[共享入场计划](../../GenerativeUI/native/runtime.mjs) · [Android 逐字回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 聊天区域与输入面板的边界

2026-12-04。在 iPhone 17 模拟器的带标签栏聊天页中，旧布局在输入面板顶边位于屏幕第 682 点时，把消息滚动区一直算到第 874 点。修复后，输入面板单独参与布局，消息区按剩余空间裁剪。实测空闲、键盘弹出、多行草稿对应的聊天底边分别为 682、436、约 356 点，均与输入面板顶边对齐。

iOS 用固定回复复测了流式正文的末行、长卡最后一节和末条来源，三处均能滚到输入面板上方。打开长历史会话时仍能看到最新消息。Android 的输入面板已经与消息列表分开，模拟器回归从聊天发送入口检查了来源、列表和输入面板的纵向位置。实体设备留待复测。[iOS 聊天布局](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 滚动回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

2026-12-09。iPhone 17 模拟器从输入框打字并发送固定回复，确认自然结束和点击「停止生成」之后键盘均保持收起，再点输入框可打开键盘。Pixel 7 模拟器在卡片、后续正文和来源播放完成后检查输入框处于失焦状态，也验证了手动停止和再次点击输入框的焦点变化。[Android 界面测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 聊天气泡随卡片入场展开

2026-12-04。上一版在组件开始弹出前就给气泡留出了整张卡片的高度。现在先测量完整排版，再按入场顺序扩大显示区域。组件位置和表格列宽沿用测量结果，气泡的底色与轮廓随可见高度变化。

iPhone 17 模拟器在聊天列表里播放六项固定卡片。分时截图显示，只有开头正文时气泡约高 54 点，随后随内容经过约 191、321、444 点等高度。长卡最后一节和搜索来源仍能滚到输入面板上方。Android 16 模拟器的仪器回归检查了卡片高度逐步增加，并验证卡片、正文和来源的顺序。实体设备留待复测。[iOS 入场实现](../../PaperButterfly/Features/GenerativeUI/OpenUICard.swift) · [Android 高度回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 发送图标随回复呈现完成恢复

旧版在本轮请求结束后就恢复发送箭头，卡片、末尾正文和搜索来源可能还在播放。现在方块同时反映请求状态和呈现进度，最后一项播完时恢复箭头。模型返回后，点方块可立即显示已保存的完整回复。

iPhone 17 模拟器从正常发送入口使用固定回复检查了自然播放和点击方块两条路径。Android 16 模拟器在请求状态已结束时逐帧检查方块保留到来源出现，并验证结束和跳过动画后的显示。实体设备留待复测。[iOS 聊天视图](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 顺序回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 静态启动页

2026-12-04。iPhone 17（iOS 27.0）和 Android 16（API 36）模拟器分别以浅色和深色冷启动。两端均显示完整的折纸蝴蝶和字样，随后自动进入对话首页。iOS 截图取自暂停进程后的原生启动阶段，另用正常启动录屏验证首屏切换。Android 截图取自冷启动录屏。Android 模拟器在飞行模式且 Wi-Fi 关闭时也进入「尚未配置模型」的首页，按 Home 后再打开会恢复该界面。[四种启动画面对照](../reviews/evidence/LAUNCH_SCREEN_2026-12-04.webp)

iOS Release 模拟器构建通过，共通过 23 项应用单测和 1 项界面回归。Android `:app:assembleDebug` 及 `:app:testDebugUnitTest` 通过，共 115 项 JVM 测试。本轮只验证本地启动，实体设备及 Android 8–11 启动画面待复测。[启动页特性档案](F_13_launch-screen.md)

## 角色对话

2026-12-04 初版记录。iPhone 17 和 Android 16 模拟器分别从底栏打开「角色」，创建档案，使用系统照片选择器导入头像和聊天背景。iOS 调整头像缩放，Android 另试了拖动取景。保存后重新读取数据库确认头像、背景和开场白持久化。两端页面均显示圆形头像和聊天区域背景。Android 初版将故事背景显示为开场白中的引用，重新进入同一角色后仍只有一条开场消息。后续从气泡移除引用，故事背景继续用于系统上下文。[初版双端截图](../reviews/evidence/CHARACTER_CHAT_SIMULATORS_2026-12-04.webp) · [开场白修订验证](#角色首轮兼容聊天内编辑与模型绑定)

iOS `PaperButterflyTests` 25 项、`PaperButterflyUITests` 2 项通过，覆盖角色创建、重启后列表隔离、旧 SwiftData 数据库兼容及全局开关两种状态下的请求和回复。Android `:app:testDebugUnitTest` 116 项、模拟器 `AndroidJUnitRunner` 22 项和 Debug 构建通过，覆盖 Room 历史迁移、角色隔离、开场消息唯一性，以及传输预算保留首条助手消息。

全局开启生成式界面时，双端从实际发送逻辑各发一条短消息到 DeepSeek Flash。本机转发器仅补充鉴权并检查出站请求。两个请求都包含角色设定、故事背景和开场白，没有组件目录或照片内容。两个真实回复都包含角色设定指定的暗号。Android 首次预检发现历史预算丢弃首轮开场，转发器在发网前拦截，修复后通过出站预检并收到 HTTP 200。本次未安装到实体设备。

### 角色首轮兼容、聊天内编辑与模型绑定

2026-12-04。读取 iPhone 16 Pro Max 的失败会话，DeepSeek Flash 返回 HTTP 400，原因是首条用户消息之前出现了助手开场白。带原生搜索工具的真实请求用固定短句复现了 400。将开场白放到系统上下文后返回 HTTP 200，并收到符合角色设定的短回复。修复版覆盖安装后，从手机数据库确认原会话收到正常的 DeepSeek Flash 回复。

iPhone 17 模拟器从角色聊天右上角打开编辑器，更改名字、故事背景和模型，再打开编辑器确认选中的模型。读取存储确认角色绑定、会话标题和系统提示同步更新，聊天气泡只保留开场白。iOS 应用测试 26 项通过。Android JVM 116 项和 Android 16 模拟器仪器测试 22 项通过。两端测试均覆盖旧开场引用移除、保留已聊天消息，以及编辑完成后下一条请求使用新绑定；Android 构建覆盖 Room 6。包含编辑功能的新版覆盖安装并在 iPhone 16 Pro Max 启动，数据库已迁移且保留原角色的聊天记录。

2026-12-04。角色聊天中助手头像的直径从 32 增至 36。iOS 模拟器构建与 Android Debug 构建通过。

### 角色长文本编辑与列表预览

2026-12-04。在 iPhone 17 模拟器输入约千字设定并切换到开场白。旧版需要额外滚动后才能切换，设定框离开可视区。改用内部可滚动的多行编辑器后，测试验证了切换焦点前后的输入框高度和完整文本，创建角色后重启的回归也通过。另用包含旧开场白、用户消息、有效回复和空生成占位的本机数据验证，角色列表显示有效回复。

Android Debug 构建与 JVM 测试通过。Android 模拟器的角色编辑和存储筛选测试共 6 项通过，覆盖长设定切换到开场白并保存、跳过空占位、显示最新回复和纯图片消息。

### 角色删除、回复改写和单图气泡

2026-12-04。iPhone 17 与 Android 16 模拟器从角色聊天长按已完成的回复，保存编辑内容，再从角色编辑面板确认删除并返回列表。两端重新读取测试数据库和附件目录，确认改写保留原消息位置和后续记录，删除后所选角色的会话、消息和附件均已清理，另一角色的数据仍可读。Android 另测了角色回复运行期间的删除拦截。iOS 从改写后的历史重新组装模型请求，确认读取的是新正文。

iOS 独立缩略图布局测试在 360 pt 的可用宽度下测得单图占 88 pt。Android 的同类测试确认单图占 88 dp。iOS 应用测试 29 项通过，角色界面专项通过。Android JVM 116 项及模拟器仪器测试 27 项通过。验证使用本机测试数据。

### 角色聊天背景原色

2026-12-04。iOS 和 Android 移除了角色聊天背景上的 48% 蒙层。双端构建通过。用同一蓝色样图进入聊天后，iPhone 17 模拟器截图和 Android 16 模拟器界面取样均与源图颜色一致。

### 角色行为准则与发展大纲

2026-12-04。iPhone 17 模拟器从角色列表创建角色，填写两项并保存，结束 App 后重新进入编辑器读回原文。iOS 应用测试 28 项通过，覆盖清除选填项、更新已打开会话的系统提示、历史消息保留与旧库读取，另有两项角色界面用例通过。Android Debug 构建、116 项 JVM 单测和 Android 16 模拟器上的 12 项编辑、发送与数据库仪器测试通过。模拟器已有的 Room 5 数据库覆盖安装后升到 Room 7，原有角色仍可读，两个新增列均为空。[iOS 回归](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [iOS 界面](../../PaperButterflyUITests/CharacterChatsTests.swift) · [Android 界面](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/CharacterEditorTest.kt) · [Android 发送](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt)

双端模拟器各从正式发送逻辑向 DeepSeek Flash 发出一条测试消息。测试转发器核对出站系统消息包含行为准则、发展大纲、括号内第一人称规则及开场白，首条对话历史为用户发言，组件指令未进入请求。两次实际请求均返回 HTTP 200，客户端落库的答复都包含准则指定的「星灯」及大纲指定的「银钥匙」，括号内动作都采用省略主语的写法。本次未覆盖实体设备。

### 角色编辑表单双端对照

2026-12-07。从 iPhone 17 和 Android 16 模拟器的「角色 → 新增角色」打开表单，对照弹层、顶部操作、字段分组、模型和照片入口。Android 检查浅色与深色分组，唤出键盘后确认顶部保存按钮仍在可视区。两端沿用系统键盘和相册选择器。

Android Debug 构建、123 项 JVM 单测及 12 项角色编辑、发送入口和存储回归通过。角色表单测试覆盖在长设定与开场白之间切换、保存选填项、从菜单切换模型并保存、聊天内打开编辑页并删除测试角色。此次视觉对照使用模拟器，实体设备与真实模型未参与。[角色界面回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/CharacterEditorTest.kt)

## Android 共有界面与 iOS 对照

2026-12-07。以 iPhone 17 模拟器（iOS 27.0）的现有页面为基准，分批调整 Android 16 模拟器（API 36）上的共有界面。实际打开两端的对话列表、角色列表、设置首页、服务商编辑、模型管理和生图设置，对照标题、分组、操作位置及底栏。

| 批次 | 改动与验证 |
| --- | --- |
| 角色 | Android 列表采用大标题和头像消息预览，长按通过菜单打开编辑。创建、编辑、头像裁剪与回复改写复用底部弹层样式。回归包括角色表单切换、保存和删除、头像裁剪输出 512 × 512、改写后读回消息。[角色界面回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/CharacterEditorTest.kt) |
| 对话 | 标题编辑与角色回复改写使用统一的标题栏和操作位置。聊天输入区补齐「能力」入口图标与箭头。Android 聊天回归覆盖历史消息与生成式卡片的渲染和交互。[Android 聊天回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt) |
| 设置与模型 | 对照了设置分组、服务商与模型编辑。Android 实际进入了预设地址选择页及模型管理页。配置导入从剪贴板打开分组预览，并验证取消后关闭；该用例未应用测试配置。Android 在设置底部保留应用版本和更新入口。[设置与配置预览回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/AppScreenParityTest.kt) |
| 媒体 | Android 生图与视频配置均从设置进入独立页面。图库大图和消息视频改用底部弹层。已回归图库弹层打开与关闭，真实媒体下载和播放留待设备验收。[媒体设置与图库回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/AppScreenParityTest.kt) |

Android Debug 应用及仪器测试 APK 构建成功，123 项 JVM 单测与 32 项 Android 16 仪器测试通过。iOS 模拟器从 App 正常入口逐页截图的 UI 测试通过。两端使用各自平台的系统键盘、照片选择器、权限确认、分享面板和播放器控件。此轮使用模拟器与本地测试数据，未使用实体设备或请求真实模型与媒体服务。

## Android 应用内更新

2026-12-04。在独立 Android 16 模拟器安装测试签名的 1.0.0，使用两仓格式的本地发行版响应提供同证书的 1.0.1。首帧后自动弹出版本和更新说明。点「稍后」并重开时未重复提示，设置内手动检查能重新弹出。GitHub 测试下载返回 503 后，App 从 GitCode 测试地址下载同 SHA-256 的安装包。首次安装打开该应用的系统授权页，返回后在 Android 安装器确认更新。安装后包管理器显示 1.0.1，数据库和正常对话界面均读回旧消息。[模拟器完整流程](../reviews/evidence/ANDROID_APP_UPDATES_2026-12-04.webp)

当前正式签名的 1.0.0 首发候选包完成签名和 APK 对齐检查，并在同一独立模拟器全新安装。用正式的 GitHub、GitCode 接口从设置检查，两仓均无已发布版本，App 显示当前已是最新可用版本。Android Debug、Release 构建和 123 项 JVM 测试通过，包含 7 项更新测试。发布工具从 APK 生成版本信息及 SHA-256，并拒绝调试 APK。两仓公开 Release 的真实下载和不同厂商实体机的安装确认留待发布验证。[特性档案](F_15_android-app-updates.md)

## 生成式卡片窄屏换行

2026-12-04。在 iPhone 17 和 Android 16 模拟器中，用宽 260 pt／dp 的卡片重放长中文说明和招生统计表。说明使用带单行限制的警告色文字，修复后可完整换行。iOS 截图确认表头和两列的数据均在可视宽度内。Android 从文字布局读取实际行数和溢出状态，并核对下一行两列的顶部对齐。两端另用四列表格检查横滑可到达末列。Android 继续通过表头、单元格按原顺序逐字入场的回归。

iOS 29 项应用测试通过。Android Debug 构建和 123 项 JVM 单元测试通过，OpenUI 聊天仪器回归共 14 项。本次使用固定程序验证排版，实体设备和真实模型未参与。[iOS 排版与截图用例](../../PaperButterflyTests/OpenUISurfaceInteractionTests.swift) · [Android 排版与流式回归](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/OpenUIChatTest.kt)

## 聊天记录搜索

2026-12-08。在 `68884f9` 上验证 F_16 工作区改动。使用本地历史夹具，覆盖旧助手回复、图表摘要、摘要之外的卡内选项文字、角色开场白及后面仍有许多消息的会话。

| 验证项 | 环境与结果 |
| --- | --- |
| 共享卡片运行时 | `npm run typecheck` 和 `npm test` 通过，29 项 JavaScript 测试。新增用例验证可读取未出现在摘要中的选项及静态 HTML 的显示文字，围栏源码、脚本和带隐藏属性的内容未进入文本结果。 |
| iOS 构建和保存后读取 | iPhone 17、iOS 27.0 模拟器 Debug 构建通过，43 项 App 测试通过。搜索用例重新打开 SwiftData 本地库，验证旧原文与结构化卡片、源码过滤、摘要和卡内选项、双 Tab 范围及 Unicode 匹配。 |
| iOS 页面 | 两项 XCUITest 通过。分别从普通对话搜索卡片选项、从角色搜索正文，并确认历史目标消息在可视区。用过滤后顺序异于原列表的夹具执行滑删，原列表第一行仍在。 |
| Android 构建和数据库 | `:app:assembleDebug` 和 `:app:testDebugUnitTest` 通过，134 项 JVM 单测。Android 14 arm64 模拟器通过 10 项仪器测试，覆盖正常搜索入口、Room 旧库和会话操作回归以及页面对齐回归。 |
| Android 页面 | 仪器用例读回 Room，验证图表摘要、卡内选项与源码过滤。通过两个列表打开历史消息，确认目标在可视区，并在切回对话 Tab 后检查原查询结果仍可见。 |

查看了两端的普通对话和角色搜索结果截图，搜索框、取消操作、标题、时间和命中片段排列一致。日期使用设备语言，键盘和底栏沿用各端界面。真实服务不参与本次本地功能验证。实体设备和万条历史性能待验收。

### 搜索框随列表滚动

2026-12-08。在 iPhone 17（iOS 27.0）和 Android 14 arm64 模拟器，用各含 24 条记录的对话与角色列表验收。界面测试从列表顶部上滑，核对搜索框随条目离屏，再将列表滚回顶部并继续搜索。在长搜索结果中重复该流程，返回顶部时关键词仍保留，清除后恢复全量列表。双端在浅色主题下对照了顶部与滚动后的实际画面。iOS 的搜索回归与最终样式复测通过，Android 的 7 项搜索仪器测试通过。[iOS 界面测试](../../PaperButterflyUITests/ConversationSearchUITests.swift) · [Android 界面测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/ConversationSearchTest.kt)

### 多条消息命中的结果行

2026-12-08。在 iPhone 17（iOS 27.0）和 Android 14 arm64 模拟器搜索同一组本地消息。三条消息命中的会话仅显示一行，其中一条消息里重复出现的关键词只计一次。相比单条命中的会话，三条命中的会话因最近命中时间更晚而排在前面，并额外显示「共 3 条相关聊天记录」。双端截图确认摘要取自最新命中，时间显示「1 天前」和「2 天前」，关键词和计数数字使用应用强调色。[iOS 界面测试](../../PaperButterflyUITests/ConversationSearchUITests.swift) · [Android 界面测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/ConversationSearchTest.kt)

### 逐条命中列表与双端界面对照

2026-12-08。在相同的浅色主题和本地消息数据下对照 iPhone 17（iOS 27.0）与 Android 14 arm64 模拟器的实际画面。两端按顺序显示搜索范围及返回与取消、带头像的会话行、「相关聊天记录」标题、带发送方标识和时间的命中行。逐条结果显示三条 `Weekly` 匹配，按 1、3、4 天前倒序排列。其中一条只匹配卡内文字。其他会话的单条命中不进入展开结果。

界面测试从最早一条结果打开聊天并检查该消息可见，返回两级后原搜索词仍在，取消后恢复未过滤列表。单条命中仍从聚合页直达消息。角色测试放入同一角色名下的两个历史会话，排除了开场白和普通对话正文，点旧结果时打开其实际所属的对话。[iOS 界面测试](../../PaperButterflyUITests/ConversationSearchUITests.swift) · [Android 界面测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/ConversationSearchTest.kt)

iOS 的 8 项搜索界面测试和 2 项应用测试通过。Android 的 6 项搜索仪器测试和 134 项 JVM 单测通过。验证使用模拟器和本地历史记录。

### 空会话、提前返回和网页卡片动态文字

2026-12-08。基线为 `68884f9` 上的 F_16 工作区。测试使用本地历史记录，网页快照在专用离线 WebView 运行，未调用模型服务。

| 验证项 | iPhone 17 · iOS 27.0 模拟器 | Android 14 · arm64 模拟器 |
| --- | --- | --- |
| 点击结果时会话已空 | 保留命中结果，在详情读取前清空该测试会话。点击实际结果行后显示「开始对话」，返回后结果消失。 | 同场景通过。Room 已完成空列表读取，显示空会话，返回后查询结果刷新。 |
| 仅命中消息被删除 | 保留其它 28 条历史。修复后等列表布局完成再回到底部，检查最后一条在可视区。 | 同场景通过，在消息已读回后恢复普通跟尾，并断言最后一条可见。 |
| 在定位等待时返回 | 在尚未滚到目标时点返回，再从角色列表打开另一条结果。第二次定位命中正确消息。 | 阻塞第一次定位等待并点返回，断言旧定位协程收到取消。再打开另一条结果并检查目标可视。 |
| 网页卡片动态文字 | 冷启动后从搜索入口命中由脚本分段拼接的文字，点击结果打开对应消息。脚本标识符和由样式表隐藏的文字均不命中。 | 同场景通过。结果行的命中文本由 WebView 渲染结果提供，搜索输入框单独排除在结果断言之外。 |

`ConversationSearchUITests` 6 个场景分两次运行通过，`ConversationSearchTests` 2 项通过。Android Debug 构建、134 项 JVM 测试和 `ConversationSearchTest` 4 项仪器测试通过。共享运行时的类型检查和 29 项 JavaScript 测试通过。对照了双端空会话、返回后重新定位和网页卡片搜索命中截图。空态沿用各平台原有聊天布局。实体手机和万条历史性能待验收。

## 中英文切换

2026-12-09。在 `a225a7c` 上验证 F_17 工作区。两个平台从同一入口切换语言，并检查英文导航、服务商表单、重开后的语言及切回中文。

| 验证项 | 环境与结果 |
| --- | --- |
| iOS | iPhone 17（iOS 27.0）模拟器。设置切换、服务商编辑和重开应用通过，多条聊天搜索结果及 31 项聊天执行测试通过。 |
| Android | Android 14 arm64 模拟器。语言设置、服务商编辑、Activity 重建、提示词组装、既有模型与搜图配置导入读回及聊天搜索共 11 项仪器测试通过。另从设置切到英文，停止进程并冷启动，确认仍为英文，再切回中文。 |
| 提示词与配置兼容 | Swift Core 套件共 6 项通过，覆盖发送到 HTTP 端点的系统文本及 v1/v2 配置回归。共享 OpenUI 类型检查及 32 项测试通过，覆盖各领域和联网组合的英文提示词及修复提示词。 |
| 真实模型 | 用当前 Swift Core 向 DeepSeek Flash 发出中英文对话请求，分别收到「已就绪」和「Ready」。Android 本轮验证模型请求组装，真实服务调用覆盖 Swift Core。 |

实体设备待验收。[应用语言](F_17_app-language.md) · [iOS 界面测试](../../PaperButterflyUITests/AppLanguageUITests.swift) · [Android 界面与提示词测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/AppLanguageTest.kt)

## 已有角色会话的开场白恢复

2026-12-11。以 `feature/turn-engine` 的 `1345b44` 为基线，为同一个已有问答的角色会话准备缺少开场白的本机数据。iOS 基线通过聊天页看到原问答，缺少开场白。修复后，两端页面都按开场白、用户消息、助手回复显示。从本机数据库重新读取验证了相同顺序，重复打开仍只有一条开场白。

| 平台 | 验证结果 |
| --- | --- |
| iOS | iPhone 17、iOS 27.0 模拟器。App 构建通过，已有会话补齐开场白和角色搜索定位到旧会话两项界面测试通过。另从模拟器的 SwiftData 存储复读三条事件。 |
| Android | Android 14 arm64 模拟器。Debug APK 构建和 132 项 JVM 单测通过。针对已有会话的仪器用例通过，覆盖按旧会话 ID 打开、Room 重读保留原消息、重复检查、修改角色档案开场白后保留已存开场白、搜索排除开场白。2026-12-12 起，编辑后[同步更新开场白](#角色开场白更新与回溯)。 |

本次使用本机测试记录，覆盖范围为模拟器上的存储、渲染和搜索。事件流分支从 Android Room 7 升级到 8 时已清除的旧问答需通过升级前的数据库或备份恢复。[iOS 界面用例](../../PaperButterflyUITests/CharacterChatsTests.swift) · [Android 界面和存储用例](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/CharacterOpeningTest.kt)

## iOS 移除旧消息模型

2026-12-11。在 `feature/turn-engine` 上清理 iOS 事件流重构遗留的旧消息模型引用。直接用现有 SwiftData schema 打开旧版应用生成的本地库。原会话和模型、服务商配置仍可读，旧消息历史为空。保存新问答并重新打开数据库后，读到同一轮内的原始事件 ID 与完整文本。旧库样例作为回归输入保留。[覆盖升级用例](../../PaperButterflyTests/LegacyStoreMigrationTests.swift)

| 范围 | iPhone 17、iOS 27.0 模拟器验证 |
| --- | --- |
| 构建与应用测试 | iOS App 及测试目标编译通过，应用测试通过 39 项。覆盖旧库重置、新事件读回、发送与取消、能力回复、角色上下文、生成式卡片存储与卡内文字搜索。另有 6 项图片搜索、生图活动或卡片修复测试失败。[应用测试](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [搜索测试](../../PaperButterflyTests/ConversationSearchTests.swift) |
| 界面测试 | 运行 13 项，通过 10 项，覆盖已有角色开场白、多条命中与定位、目标删除和网页卡片动态文字。引用显示、提前返回时的初次定位、长按选中文字各有 1 项失败。[角色界面测试](../../PaperButterflyUITests/CharacterChatsTests.swift) · [搜索界面测试](../../PaperButterflyUITests/ConversationSearchUITests.swift) |
| Swift Core | 事件流测试通过 12 项。现有分组用例期望忽略首条用户消息前的搜索事件，当前实现会为其产生一轮。[事件流测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/TurnEventStreamTests.swift) |

本轮使用旧库样例、测试传输和模拟器。

## 主动汇报与事件流

2026-12-12，feature/turn-engine。本次验证以手机端直连为边界，未改动服务商、模型配置格式或导入导出规则。[行为契约](F_11_mobile-agent.md#主动汇报与事件流) · [P0 清单](../AGENT_PROGRESS_TODO.md) · [两端录屏、结果画面、脱敏请求与回执](../reviews/agent-progress-2026-12-12/README.md)

| 层次 | 运行范围 | 结果与证据 |
| --- | --- | --- |
| Swift 核心 | PaperButterflyCore 下执行 swift test | 104 项通过。检查普通请求、原生查证、博查、创作及混合工具、流式不支持时的降级、汇报先于同批查证、重复调用、连续仅汇报的退出及 DSML 分片。见 [Provider 测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) 与[事件顺序](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/TurnEventStreamTests.swift)。 |
| iOS 构建与应用测试 | Xcode 构建 PaperButterfly，iOS 26.5 模拟器，完整 PaperButterflyTests | 47 项通过。覆盖中断后重试旧轮、另开控制器时仍在发送、取消、汇报与撤回草稿、仅在工具摘要中出现的引用、卡片修复中取消、追问请求体、搜索、标题和旧库读回。旧库用例按已有 iOS 决策重置旧消息，Core Data 报告对应的历史截断。见[会话测试](../../PaperButterflyTests/ChatTurnExecutionTests.swift)与[搜索测试](../../PaperButterflyTests/ConversationSearchTests.swift)。 |
| Android 构建与单测 | Gradle :app:testDebugUnitTest、:app:installDebug、:app:installDebugAndroidTest | Debug 应用和测试包构建安装成功，19 个测试类 135 项单测通过。检查最终 JSON、工具调用计数、来源、分片、上下文、图片和附件处理。见 [Provider 测试](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt)。 |
| Android 设备测试 | Android API 34 模拟器，选跑 ProgressTurnTest、TurnStorageTest、CharacterOpeningTest、DirectTurnEntryTest、ConversationSearchTest | 21 项通过。验证 Compose 运行中两条汇报与工具排序，Room 写入、取消、迟到事件、失败、同轮重试、追问编码、开场白、旧角色会话定位、搜索目标消失、空会话、提前返回和网页卡片动态文字。见[进度测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/ProgressTurnTest.kt)与[升级测试](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/TurnStorageTest.kt)。 |
| 真实服务 | 两端各用中文、英文运行多步查证、简单问答、普通角色闲聊。另测外层非流式中文查证 | 真实 DeepSeek Flash 流式组 4/4 次查证均在结束前读到 1 条计划，简单问答与角色共 8/8 次未发汇报。两端外层非流式各成功 1 次，内层原生搜索仍为流式。画面可见执行活动、答复与来源入口。录屏为独立复测。 |

### 读回与边界

- Android 对照 v1.1.1 的 Room v7 表结构构造旧库，加入可识别的进度行，升级 v8 后关闭再打开，保留消息 ID、原视频任务与正文。旧版 1、2、3 的升级链和重复请求事务回滚也通过。当时未在真实用户库或已发布 APK 上覆盖安装。后续已补[已发布 APK 覆盖升级](#android-历史升级与图片回溯)。iOS 旧库重置仅限此前批准的 iOS 路径。
- 双端追问测试从应用发送入口捕获编码后的请求，正式答复仍在，汇报不在其中。标题生成按代码核对只发送首问与标题指令，另跑了标题归一化测试。搜索按正式消息 ID 命中，汇报、未完成草稿和卡片源码均不进入摘要或计数。
- 真实模型未产生第二条有实质发现的汇报。多次汇报、失败、重复调用与中断恢复由可控事件和本地库读回验证。未在真机执行系统强杀、后台挂起或实际付费视频恢复。本轮真实联调覆盖 DeepSeek 与原生检索，博查、图片下载与创作接口只跑了可控回归。
- 早期英文实测出现过 DSML 标记。修复后重跑中英文组通过，后续重复查询复用与只在摘要中返回的来源另用自动化回归核对。真实网页可能过期，录屏里有时间范围不符的候选来源，本次未核实金融结论。

## 搜索过程默认收起

2026-12-12。iOS 26.5 和 Android API 34 模拟器，使用相同的本地测试会话。两次搜索返回三条链接，随后读取其中一条的无片段网址。两端都显示“找到 3 篇网页”。主动汇报保留在原位，收起时不显示关键词、来源候选和重复的文末入口。点击后在原位显示两条关键词和三条编号链接，再点收起。

| 平台 | 默认收起 | 点开明细 |
| --- | --- | --- |
| iOS | [收起截图](../reviews/search-process-2026-12-12/ios-collapsed.png) | [展开截图](../reviews/search-process-2026-12-12/ios-expanded.png) |
| Android | [收起截图](../reviews/search-process-2026-12-12/android-collapsed.png) | [展开截图](../reviews/search-process-2026-12-12/android-expanded.png) |

- **单测**　Swift Core 107 项、Android JVM 138 项通过。覆盖调用状态更新保留首个 ID、汇报分段、重复 URL、读取失败、搜图独立分组，以及活动先于来源快照时的历史回放。
- **构建和模拟器**　Xcode 模拟器构建、Android debug 与测试 APK 构建安装成功。iOS 应用测试 47 项、UI 测试 3 项，Android 设备测试 24 项通过。两端均核对无汇报的 27 篇长列表，展开后仍可见摘要及第一条关键词。iOS 长列表使用英语，断言 “Found 27 pages”。Android 在搜索过程中展开，手动停止后明细仍可见。另回归了正式引用、卡片、历史搜索、终止及重试路径。
- **覆盖边界**　截图来自固定测试数据，仅验证展示和交互。未用真机或真实服务复测这次样式，未单独为搜图过程录屏。上面的[主动汇报实测](#主动汇报与事件流)保留改版前的服务验证记录。

## 连续搜索篇数回退

2026-12-12。iOS 和 Android 的协议回归均复现了 35 → 7 → 85。第一次原生查询返回 35 个网址并读取其中 7 个。下一次查询重新使用步骤 0、调用 0，旧版覆盖了前次搜索，运行中还会忽略原有来源汇总。两端修复后，第二次查证开始时仍有 35 篇，随后收到 51 个网址，扣除 1 个重复后显示 85 篇。计数等于实际可展开的链接数。两次工具回执仍对应原始调用 ID。

- **实现与历史**　各次原生请求的客户端事件 ID 相互隔离。已返回的搜索结果与后续短汇总合并，未确认的读取地址单独不计数。汇报分段后仍按段统计。旧库无需迁移。仅存于汇总的来源可以恢复，早已被覆盖且本地未保留的工具明细无法补回。Android 在停止或中断时也将当轮来源快照随最终状态写入。
- **单测与构建**　Swift Core 110 项、Android JVM 141 项通过。双端覆盖步骤重号、汇总缩短、分段、URL 去重、停止、失败与未确认状态。iOS 模拟器构建与 Android debug、测试 APK 构建安装成功。
- **模拟器**　iOS 26.5 的应用测试 48 项和 UI 测试 3 项通过。Android API 34 设备测试 25 项通过。两端向真实聊天控制器发送固定事件，核对 35、35、85、停止后 85。iOS 用新 SwiftData 上下文读回链接，Android 在展开时核对标题、查询及编号，停止后重开 Room 数据库核对全部 85 个链接。
- **真实服务**　用 Mac 上的 Swift Core 直连 DeepSeek Flash 调研黄金走势和美联储近期表态。第一轮 3 次原生请求、53 个搜索事件，篇数从 21 增至 36、75、89、108。补充短汇总合并后又跑一轮，3 次原生请求、39 个事件，按两条汇报分段。第一段为 29、45、70、80，第二段为 30、56。两轮同一行均未减少，事件重建与结束时一致。未在真机或 Android 上重跑在线请求，未核实金融结论。

## 角色背景与文字对比度

2026-12-12。使用同一张专门制作的深浅条纹测试图打开已有角色聊天。条纹用于检查气泡是否透底，应用不会给用户的背景添加条纹。iOS 26.5 和 Android API 34 模拟器分别检查开场白、用户消息和已保存回复。两端浅色模式下，原图深浅条纹处的角色气泡取样均为 RGB (242, 242, 247)，深色模式为 (28, 28, 30)。用户气泡在两种条纹上取样也完全一致。气泡外保留原图灰度 20 和 240。场景由本地测试数据构建，未调用模型，未在实体设备上复测。

| 平台 | 原界面 | 浅色 | 深色 |
| --- | --- | --- | --- |
| iOS | [修改前](../reviews/role-background-2026-12-12/ios-before.png) | [浅色](../reviews/role-background-2026-12-12/ios-light.png) | [深色](../reviews/role-background-2026-12-12/ios-dark.png) |
| Android | [修改前](../reviews/role-background-2026-12-12/android-before.png) | [浅色](../reviews/role-background-2026-12-12/android-light.png) | [深色](../reviews/role-background-2026-12-12/android-dark.png) |

## 角色开场白更新与回溯

2026-12-12。在已有问答的角色会话中修改开场白。修复前，双端下一次请求仍含旧开场白。iOS 重建会话后，确认回溯会提示“找不到要回溯的 turn”。新实现沿用开场白事件的标识，将回溯起点设在首条真实用户消息。

- **编辑与重开**　iOS 26.5 和 Android API 34 模拟器都从聊天页打开「编辑角色」，保存后直接看到新开场白，原来的提问和回复仍在。SwiftData 和 Room 复读确认开场白的事件标识和创建时间不变。旧会话下次打开时可补齐或更新开场白。Android 还覆盖角色 ID 与历史会话 ID 不同的情况。
- **回溯**　双端都从开场白气泡点击回溯并确认。仅保留更新后的开场白，回溯入口随之隐藏。首条问题和可读取的图片恢复到草稿。iOS 重新进入后仍只有一条开场白。Android 另模拟回溯目标失效，验证事务回滚后没有丢失其他消息。测试结束时先停止页面数据订阅，再关闭临时数据库。
- **下一次请求**　检查 iOS 组装后的消息和 Android 发送入口交给聊天服务的请求。系统消息中有新开场白，旧开场白未再出现。iOS 另检查缺少请求 ID 的真实问答不会被当成开场白。
- **范围**　Swift Core 110 项、Android JVM 141 项通过。iOS 模拟器构建通过，应用测试 49 项、界面测试 7 项通过。Android debug 和测试 APK 构建安装成功，模拟器 26 项通过。本次开场白验证使用本机测试数据，未使用实体设备或在线模型。

[iOS 回溯与请求测试](../../PaperButterflyTests/ChatTurnExecutionTests.swift) · [iOS 聊天界面](../../PaperButterflyUITests/CharacterChatsTests.swift) · [Android 聊天与存储](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/CharacterOpeningTest.kt) · [Android 发送入口](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/DirectTurnEntryTest.kt)

## 模型单次调用与工具循环恢复

2026-12-12，feature/turn-engine 分支，基于 `1345b44` 的本地工作区。覆盖 [F_11](F_11_mobile-agent.md#工具调用中断与恢复)、本地会话、流式上下文、查证与创作。未改变模型及厂商配置字段、导入校验、合并或导出格式。恢复记录仅随本地会话保存。

### 单测与故障注入

- Swift 包运行 `swift test`，116 项通过。Android 运行 `./gradlew :app:testDebugUnitTest`，147 项通过。两端的 `oneSampleReturnsToolCallAndUsageWithoutDispatching` 对照 SSE 分片与请求数，确认一次调用返回草稿、工具参数、结束原因和用量。
- 双端 AgentLoop 测试在一批两张图片之间中断，并覆盖连续两次已保存媒体但未写入工具结果的窗口。核对顺序、两次实际提交、剩余 6 次动作，以及状态未知时停止重发。模拟存储失败时没有调用生成器。更换回复 ID 或损坏剩余次数时恢复失败。大页面保留选段，快照中没有测试凭据、超限全文及重复页面。
- iOS 26.5 模拟器用 `xcodebuild test` 执行 PaperButterflyTests 51 项及指定界面用例 7 项，全部通过。Android 14 模拟器安装 Debug 及 androidTest 后运行 `adb shell am instrument`，29 项通过。覆盖 DirectTurnEntryTest、TurnStorageTest、ProgressTurnTest、CharacterOpeningTest、ConversationSearchTest 及 OpenUI 聊天视口用例。UI 回归覆盖搜索折叠、来源、长列表、角色背景与开场白。
- `testAgentLoopResumesFromDiskAfterDisconnect` 和 `agentLoopResumesFromRoomAfterDisconnect` 从聊天发送入口开始。用受控 HTTP 响应返回汇报和原生查证，下一次模型请求注入 503。重新打开 SwiftData 与 Room，检查中断和唯一恢复记录，通过聊天页的重试方法继续。重试前后发给模型的工具结果 ID 顺序均为 progress、lookup，原生查询仅一次，原回复完成，进度仅一条，恢复记录清空。
- `testBackgroundExpirationPreservesCheckpointUntilExplicitStop` 直接触发 iOS 后台到期处理，`agentLoopSurvivesScreenDisposal` 取消 Android 页面任务。两端均保留中断状态。另验用户主动停止时清理记录。

### 真实服务与未覆盖范围

- macOS 上链接 Swift 核心库，使用 DeepSeek Flash 联网查证黄金价格走势。两次独立测试都在首批原生搜索结果写入临时文件后退出，用新进程读取同一份状态并继续。第一轮恢复时已有 2 份查证结果及 1 次剩余动作，第二轮有 1 份及 2 次。两次都收到完成事件，分别记录到 822、937 个字符的文本增量。检查序列化文件未包含模型密钥。
- 博查“杭州西湖 断桥 春天”返回的 4 个候选原图中，1 个 TLS 连接失败，3 个 HTTP 404。改查“故宫 角楼 摄影”，6 个候选中前两张原图均返回 HTTP 200，并解码为 800 × 800。图片可用性取决于来源站。
- 方舟实际生成一张蓝色折纸蝴蝶，解码尺寸为 2496 × 1664。提交一个 4 秒视频任务，另一个进程读取已保存的厂商任务 ID 后查询并下载，收到 3,237,931 字节，检查到 MP4 文件头。未重复提交。
- 真实服务通过 Swift 核心库调用。双端可控失败测试使用固定响应以精确命中中断位置。该轮未做物理手机强退、真实服务下的 Android 跨进程联调、已发布 APK 覆盖安装或从手机聊天界面完整重开视频任务。覆盖安装见[后续验证](#android-历史升级与图片回溯)。

## 工具循环入口与原生搜索降级

2026-12-12，feature/turn-engine 分支，基于 1345b44 的本地工作区。覆盖 [F_04](F_04_streaming-context.md)、[F_05](F_05_web-research.md) 和 [F_11](F_11_mobile-agent.md#工具循环的入口)。改动涉及端内调用及恢复流程，模型、厂商和配置传输字段保持原样。

- 在 PaperButterflyCore 运行 swift test，119 项通过。Android 运行 ./gradlew :app:testDebugUnitTest，150 项通过。两端的 ToolSamplingDoesNotSendLowestReasoningParameters 用例检查真实编码后的请求体，携带函数工具并显式指定最低推理偏好时，thinking、reasoning_effort、output_config 和 enable_thinking 均未发出。
- NativeRejectionSwitchesPendingBatchAndResumesWithBocha 在两端用受控 HTTP 响应让模型一次发出两次原生搜索。收到能力拒绝后，在首次博查请求之前中断并序列化。读回后沿用原调用 ID 和原顺序，原生接口累计 1 次，博查分别收到 first 和 second 两个搜索词。后续模型只看到降级后的工具集合，原有 3 次预算还剩 1 次。NativeRejectionWithoutBochaEndsBatchButTemporaryFailureIsRetryable 验证无博查时可以收尾，HTTP 503 不触发能力降级。
- iOS 26.5 模拟器以 xcodebuild test 运行 PaperButterflyTests 51 项及指定 UI 用例 7 项，全部通过。Android 14 模拟器安装 Debug 应用与测试包后，用 adb shell am instrument 运行 DirectTurnEntryTest、ProgressTurnTest、TurnStorageTest、ConversationSearchTest、CharacterOpeningTest 及 OpenUI 聊天视口用例，29 项通过。覆盖发送、重试、取消、来源、卡片和角色聊天。
- 真实服务通过 macOS 上的 Swift 核心库调用。新 AgentLoop 入口用 DeepSeek Flash 查询黄金走势，保存首批两份查证结果后退出。新进程恢复时还剩 1 次动作，完成回答并收到 733 个字符的文本增量。另一次直接启用博查预查 Swift 6.0 发布年份，收到 8 条来源，DeepSeek 返回含 2024 年和链接的回答。
- 真实接口分开验证正常调用。能力拒绝、服务故障及中断点使用可控响应，未在真实服务上强制造错。未做物理手机验收和 Android 真实联网测试。

## Android 历史升级与图片回溯

2026-12-12，基于 feature/turn-engine 的 1345b44 工作区。覆盖 [F_03](F_03_conversations-rewind.md)、[F_06](F_06_image-gallery.md)、[F_07](F_07_visual-input.md)、[F_08](F_08_image-generation.md) 和 [F_11](F_11_mobile-agent.md)。模型、厂商配置与导入导出格式未改动。

### 已发布 APK 覆盖安装

Android 14 隔离模拟器，各组先安装对应版本的已发布 APK，运行并写入合成的 Room 7 历史，重开旧版读回作为基线。使用同一签名的本地 Release 测试包执行 `adb install -r`，仅在测试构建中上调版本号。升级期间保留应用数据。每组包含 6 个会话、2,017 条消息，含空会话、角色会话、2,000 条消息的长会话、失败和取消记录。

| 起点 | 覆盖结果 |
| --- | --- |
| 1.0.3 | 正常启动，进入聊天看到原问答。升级和重启后两次检查均通过。 |
| 1.1.1 | 除上述检查外，进入会话核对上传图、生成图、检索来源、卡片文字。按卡内文字搜索并定位到旧回复。角色开场白及原问答可见。 |
| 1.1.1，回复详情损坏 | 原先启动崩溃，数据库回滚至 v7。修复后进入聊天，重开仍可读，损坏字段原文与消息 ID 一致。 |
| 1.1.1，附件描述损坏 | 原先启动崩溃，数据库回滚至 v7。修复后进入聊天，重开仍可读，损坏字段原文与消息 ID 一致。 |

四组分别在迁移后和重启后读取数据库。`integrity_check` 通过，Room 已升至 v8。逐条比较消息 ID、会话、顺序、角色、时间、正文和回复状态，检查父消息、请求 ID、来源、图片和视频任务。可解析的记录均保留。两个本地图片文件的路径和 SHA-256 一致。损坏的元数据只验证原文保留，无法据此保证图片能重新显示。

### 存储和界面回归

- [TurnStorageTest](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/TurnStorageTest.kt) 的 11 项测试已纳入 [Android CI](../../.github/workflows/ci.yml)。本地用相同的 Gradle 入口运行通过。覆盖 v1、v2、v3 和 v7 到 v8，损坏的条目与可用内容并存，原文不参与搜索且随回溯清理。另模拟缺行、替换 ID、错会话、错消息类型和多行，均触发保护并验证事务回滚。CI 使用旧库样例，已发布 APK 的覆盖安装在本地单独完成。
- [iOS 聊天控制器](../../PaperButterflyTests/ChatTurnExecutionTests.swift) 覆盖数据容器变化后读取上传、生成图作为离线参考输入、缺一张图片时保留草稿和历史、回溯仅清理目标轮次及之后的文件。[Android 角色聊天](../../android/app/src/androidTest/java/com/xhyyxl/paperbutterfly/CharacterOpeningTest.kt) 覆盖缺图时拒绝回溯、恢复文件后从界面回溯到开场白并检查图片字节。
- Android Debug、Release 与测试 APK 构建通过。JVM 151 项，Android 14 仪器测试 31 项通过，包含上述 11 项。Swift 核心库 119 项、iOS 应用 54 项及角色开场回溯和聊天搜索定位两项界面测试通过。生成式界面类型检查及 32 项测试通过。
- 本轮未读取真实用户数据库，未用物理手机做覆盖安装或重新调用付费服务。未模拟磁盘不足和数据库文件本身损坏。旧表已被更早的开发构建删除时，此迁移无法重建消失的数据。

## 纸蝴蝶内置使用指南

2026-12-15，基于 main 的 `22af444` 加本次工作区改动。[F_18 说明与限制](F_18_app-guide.md) · [F_06 搜图](F_06_image-gallery.md)

| 环境与命令 | 结果和范围 |
| --- | --- |
| 两份 SKILL.md 分别运行 skill-creator 的 `quick_validate.py` | 两种语言均通过，均有 12 个主题。解包后逐字节对比 iOS 模拟器 App、Android Debug APK 和源码中的指南，内容一致。 |
| macOS 上执行 `swift test --package-path Packages/PaperButterflyCore`，Android 执行 `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` | Swift 124 项、Android 156 项单测全部通过。两个 Provider 测试套件均拦截最终 HTTP 请求，验证只提供指南时无搜索工具，首个请求不带正文，第二次只包含指定章节及指引，工具被拒后恢复无工具问答。AgentLoop 测试覆盖参数校验、恢复旧工具集和执行待处理的章节读取。 |
| iOS 26.5 模拟器，`xcodebuild test` 运行 PaperButterflyTests | 54 项通过。ChatTurnExecutionTests 在普通对话检查实际发送的工具名，搜图排障问题未提前发给博查。开启或关闭生成式界面时，角色请求均没有 read_skill。 |
| Android API 36 隔离模拟器，安装两个 Debug APK 并运行 DirectTurnEntryTest | 7 项通过。核对普通对话加载指南、保留按需搜图回调、没有提前查询，角色对话未加载指南。覆盖中断重试、停止与搜图回归。两端发送入口测试使用受控服务响应。 |
| macOS 临时驱动调用 Swift Core 的 AgentLoop、OpenAICompatibleProvider、真实 DeepSeek V4 Flash 和博查 | “为什么我在纸蝴蝶里能查网页，却搜不到图片？”和“How does image search work in this app?”同时提供搜图、原生搜索和指南，模型只读本地章节。英文交互图表问题读到 cards 并解释普通与角色对话的差别。禁止联网搜索的换机问题读到 transfer 和 history，说明导出不含聊天。17 加 26 直接答 43，没有调用工具。 |
| 真实搜图对照 | “我想看看，能给我找两张滕王阁的照片吗？”触发 search_images。一次收到两张候选。追加下载校验的另一次收到三张候选，临时驱动通过 HTTPS 下载并用 ImageIO 解码成功一张，模型据实提示不足两张。此项只核对工具选择、实际检索和下载解码，未验收图库 UI 或画面相关性。 |

真实服务只通过 Swift Core 调用。未在实体设备、Android 真实模型或全部兼容服务商逐章验收，未触发付费媒体生成。多主题问题可能占用多次工具额度，达到本轮上限后由模型依据已有章节收尾。

## 对话中新建角色

2026-12-15，`main` 的 `22af444` 工作区，包含 [F_18](F_18_app-guide.md) 和 [F_19](F_19_character-draft.md)。iOS 26.5 iPhone 17 模拟器和 Android API 36 arm64 模拟器使用相同的「深夜书店」场景，角色名为林晚。

| 验证项 | 实际结果 |
| --- | --- |
| `swift test --package-path Packages/PaperButterflyCore` 和 Android `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest` | Swift Core 125 项、Android JVM 157 项通过。双端请求测试核对 `create_character` 实际出站字段以及超出 2 KiB 的角色设定。拒绝图片参数和空开场白。在同批回复中先给出生图调用再给出草稿，只有草稿返回。旧检查点仍用原工具集。 |
| 技能文件与打包 | 中英文两个 Skill 的四份文件均通过 `quick_validate.py`。检查模拟器 App 的 Core 资源包和 Debug APK 的 assets，两种语言均含 `character-creator/SKILL.md`。 |
| iOS `xcodebuild test`，PaperButterflyTests 和 CharacterChatsTests/testDraftReviewAndDirectCreate | 55 项 App 测试和 1 项 UI 测试通过。测试从发送入口接收受控工具调用，再用独立 ModelContext 读回角色和确认记录。UI 分别走预览改设定和取消后直接创建，进入「角色 → 编辑角色」复核设定。 |
| Android 安装两个 Debug APK，运行 CharacterDraftTest、DirectTurnEntryTest、CharacterEditorTest、ProgressTurnTest | 17 项通过。覆盖普通发送和旧会话重开、取消、确认、默认模型、重复提交、长文本编辑和工具范围。Room 重读核对角色字段和创建记录。一次回归中切换模型后选中项不可见，改为打开菜单时清除输入焦点，再单独连续运行长文本切换用例 3 次均通过。 |
| 两端界面和本地照片 | 对照姓名、设定节选、开场白、按钮和预览顺序。另用临时自动化在隔离模拟器中，通过系统相册选择项目图标作为头像与聊天背景，使用头像裁剪器、编辑设定并保存。iOS 核对照片预览和角色列表，Android 另从 Room 读回两个非空图片字段。两端保留各自原生相册。 |
| 真实模型 | 在 Mac 用临时 Swift 驱动执行 AgentLoop 和 OpenAICompatibleProvider，直连 DeepSeek V4 Flash。中文新建书店店主、追改名字和白猫开场、英文新建天文学家均返回有效草稿。算术题未调用工具。另向模型提供媒体工具定义并禁用实际媒体执行，中英文新建只调用角色工具。一次英文调用漏填名字，校验失败后模型补齐重试，最终返回一份草稿。中文询问如何创建角色和上传头像时只读取指南的 `characters` 章节。 |

服务验证与模拟器 UI 分开执行。模拟器使用固定数据或受控模型响应。此次没有实体手机、Android 直连真实模型或其他厂商的验证，没有运行图片和视频生成，也没有测试云端相册。
