# PaperButterfly 第一版生成式界面设计

2026-12-02 · 评审修订 · iOS 与 Android

2026-12-03 · 后续模式 A 已选定双端 JavaScriptCore，使用 SwiftUI 和 Compose 渲染。本文记录早期 RN 原型及历史预算卡路径。当前引擎和迁移进度见[模式 A 实施清单](GENERATIVE_UI_MODE_A_TODO.md)。

第一版把生成式界面做成聊天消息的一等内容。**采用 Open Intelligent UI 的组件组合、状态绑定和动作模式，验证 AppLess 的 React Native 渲染层能否进入双端发布包。** 通过发布验证后再用它承载用户可操作的聊天卡片。模型、工具和会话由 PaperButterfly 端内执行。用户继续使用自己配置的直连模型。通过本目录质量验收的模型可以出交互卡，其余模型用正文和现有图库完成任务。[端内架构](MOBILE_AGENT_DESIGN.md) · [评审首稿](reviews/GENERATIVE_UI_V1_DESIGN_REVIEW_2026-12-02.md)

## 模型能力与回退

- ~~按服务商端点、模型 ID 和组件目录版本识别经过验证的组合。首发候选先用项目已配置的 DeepSeek 真实接口评测，实际通过的组合才能进入支持清单。自配端点默认按普通回复。~~ **2026-12-02 实施调整：取消模型与端点门控。** 「生成式界面」开关开启时，任意模型与自配端点都收到同一份组件目录提示词；安全边界完全交给目录白名单、AST 与动作校验，校验失败原位回退文字摘要。用户仍可用「仅文字回复」（即关闭开关）退出。原计划的模型选择页徽标和首次降级提示随后续质量评测体系再补；在没有 benchmark 前，弱模型的实际出卡率不做承诺。
- 需要调参、比较可变结果或提交明确操作时出卡。纯解释、单个数值问答和仅提供来源的回复用正文。新会话可提供「做一个出游预算卡」示例，点击填入输入框。没有出卡时，预算照样给出可继续追问的文字表格，选图继续沿用现有图库及视频入口。
- 单张卡无法解析或加载时，原位置显示文字摘要与「已显示文字版」。模型格式错与渲染失败分别记录。用户可重新加载卡片或发起新的模型轮次，重新显示卡片不重放已提交的工具请求。端内实验开关从关闭起步，本地故障可降级到正文。全量回滚通过同版本的本地开关或后续发版完成。

## 首发体验

- **出游预算。** 同一条回复出现人数滑块、总额和分项。卡片就绪后，人数从 3 改到 4 时立即重算。点「让 AI 复核此预算」才发出下一轮。新结果更新同一张卡，宿主显示「预算已更新」。失败时保留当前值，允许重试或直接在输入框继续对话。
- **选图后继续创作。** 图库显示原顺序、缩略图和来源，用户选择后由宿主预览将提交的同一素材并确认。原图失效时提示重新选择。受理后显示进行中和可查询状态，任务轮询结束时提供「稍后再查」。恢复与去重验收通过后，卡片可向用户配置的服务提交生成任务。服务如有额度或计费规则，按用户在该服务商的账号处理。 [图库顺序与引用](features/F_06_image-gallery.md) · [视频任务与查询](features/F_09_video-generation.md)

![生成式界面从模型输出到操作回传](assets/generative-ui-v1-sequence.svg)

## 架构取舍

| 方案 | 复用与代价 | 第一版决定 |
| --- | --- | --- |
| 将 AppLess 整个应用挂进 PaperButterfly | 可带入其全屏导航、页面栈、模型请求、预取和模拟业务动作。会形成两套会话与工具执行入口。 | 复用范围收窄到渲染运行时和组件实现。 |
| 在 SwiftUI 和 Compose 分别扩写 Widget | 原生构建路径简单。布局、表达式、跨组件状态和动作需要在两端各实现一套，并持续校对相同模型输出。 | v1/v2 Widget 放入历史兼容路径。 |
| 在原生聊天中嵌入一个共享 React Native 渲染模块 | 双端共用解析、状态与组件目录，复用 AppLess 的 Cupertino 和 Material 渲染。主要代价是构建链、测高、键盘焦点和滚动性能。 | **优先验证的生产选型。** 先在双端发布包内验证内嵌视图，再推进依赖该选型的消息重构。若原生宿主阶段达不到验收线，重新评审渲染方案。 |

AppLess `b58b8fe` 的锁文件实际解析为 Expo 54.0.36、React Native 0.81.5、`react-lang` 0.1.5 和 `lang-core` 0.1.2。第一版用模块自己的锁文件及显式补丁步骤，CI 从干净目录执行 `npm ci` 和补丁检查。保留修改说明及 MIT 版权。1.x 迁移需重新验证原生适配和历史方言。组件真源是基于 AppLess `contract.tsx` 的 PaperButterfly 目录。用该版本 `library.prompt` 生成提示词，显式启用 inline 与 bindings、关闭 toolCalls，覆盖上游只输出代码的默认前言。围栏沿用生成器里的 `openui-lang`。Web 示例的 1.x 目录和 CLI 用于参照交互设计。 [AppLess 锁文件](https://github.com/thesysdev/appless/blob/b58b8fe333cc57299881aae071600d780ec3188f/package-lock.json) · [上游补丁](https://github.com/thesysdev/appless/tree/b58b8fe333cc57299881aae071600d780ec3188f/patches) · [Web 示例依赖](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/package.json) · [许可证](https://github.com/thesysdev/appless/blob/b58b8fe333cc57299881aae071600d780ec3188f/LICENSE)

## 消息与流式渲染

1. **一份组件目录。** 在共享模块里定义 `Card`、`Section`、`Row`、`Text`、指标、列表、图表、`Image`、输入、滑块、选择框和按钮。目录同时产出模型指令、原生宿主校验所需的字段和动作定义以及测试样例。复用 AppLess 的两套视觉组件，补齐消息内横排、窄屏换行和可绑定的控件。图片组件通过宿主解析已有素材 ID 和预览，模型能引用的素材来自本轮可见结果。[AppLess 组件目录](https://github.com/thesysdev/appless/blob/b58b8fe333cc57299881aae071600d780ec3188f/src/appless/ui/contract.tsx) · [OpenUI 状态绑定](https://www.openui.com/docs/openui-lang/reactive-state)
2. **发送给模型的是组件目录和正常会话上下文。** 启用此能力的模型可以在 Markdown 中穿插 `openui-lang` 围栏，围栏内每行一条语句。两端在模型响应边界增量拆出 Markdown 和界面预览。普通代码围栏内的标记按原文读取。图像等快捷分支直接产出成果块，也走同一消息提交入口。
3. **流式预览只供阅读。** 宿主给本轮每个界面块分配独立 ID。围栏外的正文随分片显示。缓存卡片程序，围栏闭合且整段校验通过后，一次展示完整卡片。回复仍在继续时，用户可以滚动和阅读。最终通过校验并落库后，一次切换到「可操作」。工具轮重写、重试或取消只丢弃当前尝试的预览。校验失败以原位摘要回退。预览期间没有用户字段可写，已有卡片的编辑与快照保留。
4. **有序数组是新消息的正文。** 为消息保存 `contentSchemaVersion` 和 `blocks[]`，每个块形如 `{kind, payload, fallbackText}`。数组索引就是消息顺序，`blockIndex` 由宿主分配给事件和视图；落库无需重复一个 `order` 字段。相邻 Markdown 增量并入同一块，遇到界面块就截断。未知块保存原载荷并显示该块的回退文字。整体版本未知时显示在同一事务派生的 `text` 快照。复制、分享文本和标题上下文从有序快照提取，卡片以摘要替换，避免重复拼接。v1/v2 旧卡继续按已有解析器和交互显示。新回复采用新协议或普通正文，旧卡和新卡可在历史会话共存。
5. **每个修订属于产生它的助手消息。** 界面载荷含 `surfaceId`、不可变起始消息 ID `anchorMessageId`、当前产出消息 ID `sourceMessageId`、`revision`、目录版本、程序与初始状态。点击后只允许为宿主指定的目标新增完整快照。提交时为快照编号并写入当前回复，原卡位置只挂载最新可见修订。回溯删除更新消息后恢复上一可见修订，回溯删除起始消息后关闭该卡与动作。失效按钮停止交互并提示「卡片已更新」。失败或取消的回复没有新修订。

Android 目前的回复接口最终返回字符串，iOS 已有文字增量与 `discardDraft` 事件。两端实施时新增共享事件样例，固定 `textDelta`、`surfaceDraft`、`draftInvalidated` 和 `turnCommitted` 的顺序及载荷。增量携带轮次、尝试和块索引。字符跨分片、两个卡穿插正文、工具轮重写和取消用相同输入比对。安卓生产容器继续使用真实 Provider，测试替身从测试入口注入。[Swift 流式工具循环](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAICompatibleProvider.swift#L186) · [Kotlin 请求与回复](../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ChatResponder.kt)

Android 从 Room v3 显式迁移并启用 schema 导出。iOS 以现有结构固化 SwiftData 迁移基线。消息保存块数组，界面修订建立按会话和 `surfaceId/revision` 查询的索引，草稿和提交使用独立记录。升级样例覆盖旧卡、图库顺序和已受理视频 ID。回退开关在支持新库的同一版本内读取 `text`，降级安装视为独立的数据库兼容问题。[Room 数据库版本](../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/database/AppDatabase.kt) · [SwiftData 入口](../PaperButterfly/Persistence/PersistenceController.swift)

## 状态、动作和权限

卡片**就绪后**，`reactive(...)` 与 `useStateField(...)` 绑定 `$guests`，输出读取同一值计算总额和分项。编辑按 `conversationId/surfaceId/revision` 保存，并标「未提交」。滑动结束、字段编辑确认或换页时落盘。进程中断后恢复最后落盘值。普通文字轮次忽略这些未提交字段。点击使用当下的 `formState`，提交事务冻结值和修订。旧渲染实例随后到达的草稿写入丢弃。跨修订继承字段需同时匹配稳定字段键、值类型和目录语义。模型上下文只用已提交字段、宿主提取的摘要和必要的目标快照，均计入现有上下文预算。[AppLess 滑块实现](https://github.com/thesysdev/appless/blob/b58b8fe333cc57299881aae071600d780ec3188f/src/appless/ui/cupertino/forms.tsx#L170-L218) · [OpenUI 状态接口](https://www.openui.com/docs/openui-lang/renderer)

下面是设计验证使用的 OpenUI Lang。`GuestSlider` 是将上游滑块接入共享状态后的测试组件。

```text
root = Card([guests, total, tickets, submit])
$guests = 3
guests = GuestSlider($guests)
total = TextContent("总额 " + ($guests * 100))
tickets = TextContent("门票 " + ($guests * 40))
submit = Button("让 AI 复核此预算", Action([@ToAssistant("让 AI 复核此预算", "adjust_budget")]))
```

渲染桥从锁定版本的 `params.context` 读取字符串动作名，从 `formState` 收集声明的字段。原生宿主补齐来源、版本与请求标识。

```json
{
  "actionId": "adjust_budget",
  "surfaceId": "budget-7",
  "sourceMessageId": "message-42",
  "revision": 1,
  "values": { "guests": 4 },
  "clientRequestId": "request-84"
}
```

- **解析后、渲染前校验。** 围栏闭合后，对完整程序检查 AST 调用名、根和引用、树深及输入上限。检查解析产物的 Query/Mutation 列表为空。首发能跨渲染桥的动作只包括 `ToAssistant`，禁止 `OpenUrl`、`Run`、任意脚本和自定义动作。本地编辑走受控绑定，计算只使用目录声明的函数。用包含保留语法的样例验证拒绝，组件白名单本身不足以覆盖这些调用。[OpenUI 动作语义](https://www.openui.com/docs/openui-lang/interactivity)
- **同一轮次入口携带显式权限。** 宿主核对界面 ID、当前修订、来源和字段值域，从本地动作目录加载 `allowedTools`，构造带来源的 `TurnInput`。`adjust_budget` 首发的 `allowedTools = []`，仅请求模型复核预算。`animate_selected_image` 在宿主确认后只开放与已核对素材绑定的一次视频提交。根据动作裁剪出站工具定义，在工具派发时重查权限，端内规划器及创作兜底也读取同一份权限。对预算卡伪造创作工具调用时记录拒绝，生图与视频请求次数均为零。按钮文案同样不能改变这些规则。[iOS 规划与兜底](../PaperButterfly/Features/Chat/TurnExecutor.swift#L190) · [Android 规划与兜底](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt#L213)
- **去重与恢复由本地事务保证。** 一次点击生成一个手势标识，重复投递沿用该标识。宿主在同一事务按手势去重，锁定 `(surfaceId, revision)` 上正在执行的一次提交，并写入 `clientRequestId`、字段快照和消息对。明确结束后可再次提交符合条件的新请求。外部生成任务已受理或受理结果未知时沿用原记录。对厂商发请求前持久化「已准备发送」。崩溃后若无法证明请求未发出且缺少厂商任务 ID，则进入待核对。查询或重开会话读取原记录和原任务。动作回执在客户端显示「进行中」「已完成」「失败，可重试」或「受理结果待核对」，状态由宿主提供。待核对时提示先确认厂商受理情况，并禁用再次提交。

## 改动范围与落地顺序

### 双端宿主与构建产物

- **Android。** 先在现有 Compose App 独立完成构建升级。试验矩阵按 RN 0.81.5 的 AGP 8.11.0、Gradle 8.14.3、Kotlin 2.1.20、Build Tools 36.0.0、NDK 27.1.12297006 对齐，compile/target SDK 升至 36，JDK 17 为 AGP 兼容下限。AGP 8.10 的版本说明已列出 API 36 兼容性，试验用 RN 自带版本。验证同版 Kotlin/Compose 编译器和配套 KSP、Room 迁移、输入法和系统栏 insets。接入时构建并检查 Release 内的 JS bundle、Hermes 和原生库。对目标 APK/AAB 核对 16 KB 页对齐。 [AGP 8.10 兼容表](https://developer.android.com/build/releases/agp-8-10-0-release-notes#compatibility) · [RN 0.81.5 插件版本](https://github.com/facebook/react-native/blob/v0.81.5/packages/gradle-plugin/gradle/libs.versions.toml) · [RN 0.81 模板](https://github.com/react-native-community/template/tree/0.81-stable/template/android) · [16 KB 验证](https://developer.android.com/guide/practices/page-sizes)
- **iOS。** 选 CocoaPods 集成。保留 XcodeGen 为工程真源，生成项目后以固定版本执行 `bundle exec pod install`，统一从 `PaperButterfly.xcworkspace` 构建。Release 的 bundling 脚本生成并嵌入 `main.jsbundle` 或对应 Hermes 字节码及资源。Release 宿主只读取包内入口 URL。界面桥放在 App target 的 `@MainActor` 承载层，跨到端内执行器只传 `Sendable` 事件值。[RN 原生应用集成](https://reactnative.dev/docs/integration-with-existing-apps) · [PaperButterfly XcodeGen](../project.yml)
- **列表内嵌。** 首选 New Architecture/Fabric 与 Hermes。每个 App 进程按需启动一个 RN 运行时，可见的界面块各挂一个渲染根。iOS 已用 `LazyVStack`，Android 已用 `LazyColumn`。宿主以界面 ID、修订和容器宽度缓存 `onLayout` 高度，用占位高度起步。卡片离开视口预加载范围后卸载，回屏从持久化状态恢复。无界面或渲染报错时保留原生正文和文字摘要。文档中的 Brownfield 接入指引覆盖原生视图集成，内嵌滚动、键盘和异步测高由本项目真机验证。[Expo 原生接入](https://docs.expo.dev/brownfield/overview/) · [iOS 聊天列表](../PaperButterfly/Features/Chat/ConversationView.swift#L260) · [Android 聊天列表](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatScreen.kt#L283)

| 顺序 | 改动 | 出口 |
| --- | --- | --- |
| 0. 基线与原生构建 | 先采双端既有发布包数据，Android 独立升级工具链并处理 insets。保存旧库 fixture、现有回归清单和发布包测试环境。 | 既有具名用例通过，键盘、系统栏、深色和无障碍按升级前用例回归。 |
| 1. 双端发布包验证宿主 | 接入 RN 宿主，锁定依赖与补丁，构建 iOS workspace 和 Android Release。放入固定内容的静态预算卡。 | 飞行模式冷启动时从包内加载 JS，在聊天列表内显示整卡。桥只回传一次带界面 ID 和修订号的诊断事件，无模型轮次。完成基础性能测量后确认 RN 选型。 |
| 2. 重构回复与存储 | 共用分片样例和有序块协议，完成旧库迁移、版本回退和组件目录。 | `正文 → 卡 → 正文 → 卡` 通过分片和重开顺序断言。旧库升级可读。使用通过质量验收的模型验证流式预览与文字回退。 |
| 3. 接通状态和只读动作 | 统一正常消息与卡片事件入口，加入绑定、状态恢复和 `allowedTools`。 | 预算卡可重算、回传、更新原卡。工具误调用测试拒绝，回溯及失败恢复可复现。 |
| 4. 接通外部生成任务 | 加入素材确认及持久化受理和去重路径。 | 真实服务的素材、受理状态、提交次数和重开查询通过后开放。 |

首稿评审给出的整体工作量是 23–39 人周，置信度中低。实际排期以里程碑 0 和 1 的结果重估。构建链、双端列表性能和外部任务恢复各自验证。 [评审成本估算](reviews/GENERATIVE_UI_V1_DESIGN_REVIEW_2026-12-02.md#9-一页纸执行摘要)

## 验收条件

| 场景 | 应观察到的结果 |
| --- | --- |
| 模型能力 | 共享样例含至少 20 个固定输入，区分应出卡、应正文、错误围栏和未知组件。候选端点和版本用固定参数跑批。应出卡的可渲染率目标 ≥95%，最终接纳的卡片均通过目录、AST 与动作校验。未启用模型和仅文字开关保持普通对话，格式坏时按同一语料验证回退。 |
| 双端预算卡 | 生成中控件禁用且有提示。就绪后拖动更新总额和分项，模型和工具请求计数为零。点击后在实际模型请求中核对当前人数与来源。伪造创作工具调用时拒绝并记录。重挂载、未提交发文字、恢复及回溯均按已落盘快照显示。 |
| 双端选图与真实创作 | 从手机使用真实搜索和生成服务。比对确认页所选素材与发给生成器的引用或字节。连点与事件重放只有一次提交。模拟发出后强杀并重开，已受理时查原任务，未知时读回待核对并拒绝重复提交。重新读取 Room / SwiftData 核对来源、状态和产物。 |
| 协议、迁移与既有入口 | 双端比对同一批分片的事件与块序。拒绝未知组件、越界输入、保留语法和旧修订。覆盖旧库升级、消息复制与分享、标题、上下文裁剪、图库原序和视频恢复。 |
| 发布包与真机 | 两端离线从包内渲染卡片并回传诊断事件。核对 Release 构建资源，实测键盘避让、列表测高、VoiceOver/TalkBack、暗色和轮转。选至少一台实际支持的较低性能机型采样。 |

同一设备、相同 Release 配置和内容样例比较现有版与内嵌版。固定长会话脚本测 50 条消息、至少 10 张卡，分别记录 JS 挂载、首帧、帧时间和常驻内存。预热一次后终止进程，采 20 次冷启动到聊天首帧的 p90。现有版数据先入档，试验验收暂定首帧 p90 增量 ≤300 ms、滚动掉帧率 <5%、内存增幅 ≤25%。安装包和 JS bundle 的实际增量单列评审。阈值是方案目标，测试记录填写实测值和设备。 [历史验证记录](features/VALIDATION.md)

## 设计阶段证据

在隔离目录按上游锁文件安装 AppLess 依赖并应用其原生补丁。TypeScript 类型检查通过，上游 4 套共 22 项测试通过。另在 Cupertino 和 Material 渲染器上各运行一项预算卡测试，均通过。测试先给出不完整程序，确认滑块先于按钮渲染。将人数从 3 改为 4 后，两处分项一起更新且尚未派发动作。点提交收到一次 `continue_conversation`，其中动作名为 `adjust_budget`、人数为 4。重挂载后输入与金额恢复。

评审复核再补两项隔离用例。锁定版 `library.prompt` 能生成带 `openui-lang` 围栏和绑定指令的混合提示词。组件目录未注册 `Query` 和 `Mutation` 时，解析器仍会返回对应语句列表。全量重跑 7 套共 26 项测试。PaperButterfly 原生桥、发布构建、真实模型成功率、包体积和真机性能在上述里程碑取证。

## 评审回应

| 首稿评审 | 修订决定 |
| --- | --- |
| BLK-01、BLK-02 | ~~通过质量验收才向模型开启方言。~~ 2026-12-02 改为不做模型门控，开关即唯一准入；只读预览、校验失败文字回退和就绪切换保留，首次降级提示与能力徽标待质量评测体系建设时补齐。 |
| BLK-03、BLK-04 | Android 先单独升级原生工具链，双端 Release 再验证 RN。iOS 选择 CocoaPods 并以固定构建顺序生成 workspace 和包内 bundle。 |
| BLK-05 | 动作权限进入轮次。模型工具定义、派发和兜底三处执行同一规则，AST 校验独立拦截保留语法。外部生成任务单独验收。 |
| BLK-06 | 有序数组是顺序真源，使用派生快照回退，界面修订跟随产出消息和回溯。 |

先用独立锁文件和显式补丁复现 AppLess，等候选版本或补丁有实际维护障碍时再评估 vendored fork。当前产品没有远端配置通道，首版灰度和回退由本机与发布开关负责。评审引用的行号对应修订前首稿，其 23–39 人周工作量为估算。 [原评审报告](reviews/GENERATIVE_UI_V1_DESIGN_REVIEW_2026-12-02.md)
