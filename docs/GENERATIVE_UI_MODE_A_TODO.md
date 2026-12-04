# PaperButterfly 生成式界面模式 A 实施清单

2026-12-03 · 三个上游目录的 65 种组件已接入双端正式聊天。65 个基础程序均可显示，255 个顶层参数都有可运行输入。最新一轮为新增的 34 种保存了双端截图，并在实体 iPhone 验证了两个教练场景。[最新双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html)

端内 Agent 生成 OpenUI Lang。手机上的共享内核解析程序、求值并更新状态，SwiftUI 和 Compose 展示原生控件，并承载随包分发的交互页面。用户安装 App 并配置可直连的服务后，从普通聊天使用已启用的组件目录。角色对话固定使用流式 Markdown。[端内架构](MOBILE_AGENT_DESIGN.md) · [角色对话](features/F_14_character-chat.md)

**最终目标是双端对齐上游三个模型可调用目录的全部 65 个组件。** 主聊天有 55 个，国际象棋和皇室战争教练各继承主目录、各增加 5 个。阶段 1–3 用储蓄卡验证本地交互、用预算卡验证旧消息迁移。每交付一种能力，就更新阶段 4 的组件清单；全量完成以阶段 5 验收为准。[逐项清单](#4-全部组件的实施与验收) · [全量验收](#5-全量对齐验收)

每阶段在实现改动中同步 F_10、验证记录和遗留项。记录分别注明单测、Release 构建、设备类型和真实服务覆盖。[特性档案约定](features/README.md) · [F_10 消息卡片](features/F_10_message-cards.md) · [验证档案](features/VALIDATION.md)

中国象棋作为端内扩展另行交付，保留上游 65 项的固定对照口径。当前三个上游目录与这一扩展共 66 种组件。[中国象棋棋盘与困毙验收](features/F_12_xiangqi.md)

## 已有基础

- [x] 迁移前，实体 iPhone 曾从普通 DeepSeek 对话生成 RN 预算卡，两端也曾支持原生 Widget。这两种旧卡目前均以文字保留。[旧版真机记录](features/VALIDATION.md#生成式界面里程碑-2-ios-聊天预算卡) · [新版与历史对照](features/F_10_message-cards.md)
- [x] iPhone 17 模拟器的系统 JavaScriptCore 已用 `lang-core 1.2.0` 求值上游储蓄程序，得到 27 个组件节点和 4 个滑块。探针直接将期限从 30 改为 10，图表从 31 点变为 11 点。Android 的 JSC Release 探针复跑相同输入，手机触控待验。[固定输入](../Tools/openui-probe/savings.openui) · [模拟器读数](features/VALIDATION.md#模式-a-储蓄程序-ios-隔离探针)
- [x] Node 中分别用 `0.1.2` 和 `1.2.0` 运行现有固定预算程序，两者的组件顺序、属性、文字摘要相同，加入非法状态声明的样例均被拒绝。覆盖范围为这组输入。[预算程序与目录](../Tools/openui-probe/legacy/budgetCatalog.ts)

- [x] **首批参数回归。** 对当时开放的 31 个组件逐项核对 108 个顶层参数，在共享用例中执行，经过 iOS 和 Android 的生产聊天解析。覆盖六种图表、数字输入与清空、表单校验、用户点击发送和混排内容。保存导致回退的一条真实命名参数写法及修复后的双端画面。[可运行输入](../contracts/openui/examples/native-chat-variants.json) · [双端对照](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html)

## 1 先校对预算程序，再跑通双端原生储蓄卡

- [x] **归档可复跑探针。** 已保存独立锁文件、构建与运行脚本、固定输入和预期输出。脚本关闭依赖安装遥测、替换 Web 渲染模块，从干净目录重建，在禁网的 iOS 模拟器进程中核对实际输出。[复跑命令](../Tools/openui-probe/README.md) · [验证记录](features/VALIDATION.md#模式-a-储蓄程序-ios-隔离探针)
- [x] **固化旧预算兼容用例。** v1 历史样例保存了正文、程序、目录版本及文字快照。Node、iOS 系统 JavaScriptCore 和 Android JSC Release 均在 0.1.2、1.2.0 下逐项比对整棵预算树、文字摘要及非法状态声明。iOS 主工程已验证旧数据写入 SwiftData 后重新开库读取。[预算样例](../contracts/v1/examples/budget-history-v1.json) · [双端记录](features/VALIDATION.md#模式-a-全量目录与预算兼容回归)
- [x] **固定三个上游目录与双端字段表。** 65 种组件都有共享输入和预期解析树。从原始规格生成的 Swift、Kotlin 枚举已在对应原生探针里编译并检查字段。两端使用同一批目录样例，教练目录各自复验继承的主聊天用例。[契约与复跑](../contracts/openui/README.md)
- [ ] **用一份目录约束两端。** 锁定内核版本和储蓄程序所需的首批函数。将已生成的名称、属性表接到实际 SwiftUI / Compose 渲染器，从已启用的组件和函数生成出站提示与运行时校验。构建时检查已声明的组件都有原生映射。共享样例固定求值后的组件树、属性、滑块绑定字段和重置目标，两端驱动同一组事件并比对结果。[现有共享分片样例](../contracts/v1/examples/generative-reply-stream.json)
- [ ] **尽早试真实模型。** 按阶段 2 的新旧目录分派规则，新目录可生成时就用已配置的直连模型试跑储蓄、预算、纯文字与关闭开关四类输入。在双端视图完成前检查实际出站提示、示例、上下文预算、返回的围栏与所选目录。首发时再从两端正常聊天入口复验。[iOS 发送入口](../PaperButterfly/Features/Chat/TurnExecutor.swift) · [Android 发送入口](../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt)
- [x] **模式 A 双端选用 JavaScriptCore。** 为便于单人维护，iOS 使用系统 JSC，Android 随包分发 JSC。两端共用包内 JS、组件契约和回归样例。Android 探针从 npm 锁文件取得 `jsc-android@294992.0.0`（WebKitGTK 2.36.3），以 C API 调用同版本的原生库。[默认构建](../Tools/openui-probe/android/build.gradle.kts) · [选型验证](features/VALIDATION.md#模式-a-双端-jsc-选型)
- [ ] **完成 Android JSC 发布验收。** 当前 arm64 预编译库部分 ELF 加载段按 4 KiB 对齐。优先取得持续维护、支持 16 KiB 的 JSC 发行包；若需自行构建，记录上游版本、构建方式和更新责任。检查目标 ABI 的 ELF 与最终 APK 打包对齐，在 4 KiB 和 16 KiB 环境离线复跑相同输入，并核对最低支持系统。集成主工程后，同机比较实际包体增量、启动和常驻内存，按阶段 2 的性能指标验收。[Android 页大小要求](https://developer.android.com/guide/practices/page-sizes)
- [ ] **补齐储蓄交互验收。** 双端聊天已渲染四个滑块、重置按钮、指标和两组面积数据，另用一张固定卡实操了滑块与重置。下一步在储蓄卡本身完成下表完整手势序列、选中点缩短后的边界以及 Release 离线冷启动验收。[储蓄实拍](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Savings)

**阶段出口**为两端 Release 包断网冷启动后能操作同一份包内储蓄程序。固定初始本金 10,000、每月末投入 500、年利率 5%，比较末点原始余额（误差 ≤0.01）与卡面按整美元格式化的指标。

| 用户操作 | 图表点数 | 累计投入 | 期末余额 | 卡面余额 |
| --- | ---: | ---: | ---: | ---: |
| 打开默认 30 年方案 | 31 | 190,000 | 460,806.76 | $460,807 |
| 将期限改为 10 年 | 11 | 70,000 | 94,111.23 | $94,111 |
| 保留 10 年，将利率调到 0% | 11 | 70,000 | 70,000.00 | $70,000 |
| 再改动本金和月投入，点重置 | 31 | 190,000 | 460,806.76 | $460,807 |

重置后逐个核对四个滑块的默认值。拖动、重置期间模型和工具请求均为零。

## 2 从普通聊天生成、操作和恢复储蓄卡

- [x] **接入正式聊天并切换目录。** 首批接入时，两端在实验开关开启时发送相同的 31 项目录。iOS 读回版本与快照，Android 从 Room 原文重建，旧预算和 Widget 转文字。两端从普通发送入口调用真实 DeepSeek 并收到有效图表。[出站与历史验证](features/VALIDATION.md#模式-a-正式聊天与旧卡下线)
- [ ] **补齐生产流式边界回归。** 双端已经隐藏生成中的围栏源码。卡片通过校验后按阅读顺序入场，后续正文等卡片呈现完成再逐字显示，末尾搜索来源逐条出现。模拟器已覆盖长卡片跟随和多卡混排。继续用分片契约回归撤稿、取消和重试，核对残缺围栏、工具或媒体提前完成后的界面和回读结果。验收用例需确认撤稿后卡片消失、当前尝试单独清理，以及多张卡片和正文各呈现一次并保持原序。[现行呈现顺序](features/F_10_message-cards.md#新生成卡片的入场) · [视口与多卡回归](features/VALIDATION.md#视口跟随与逐字正文) · [分片契约](../contracts/v1/README.md#生成式回复分片)
- [ ] **补齐执行上限和回退的发布验收。** 共享内核已校验允许的组件与动作，并限制程序字节、树深、节点数及迭代。宿主已支持表单及用户点击触发的发送、复制和链接。继续在发布设备上验证极限输入的耗时、内存、操作失败时的文字快照、无正文时的原位提示与用户主动重新生成。当前可复现的错误及正常结束门槛见[自动纠错回归](features/VALIDATION.md#新版卡片自动纠错)。
- [ ] **保存用户调整并核对历史读者。** 当前修改属于卡片视图，重开会话按程序初值展示。拟在滑动结束或重置时按会话、卡片 ID 和修订保存字段，忽略旧实例的迟到写入。拖到 10 年后滑出屏幕、返回、终止进程再打开，逐步核对仍是 10 年和同一余额。普通追问、复制及分享沿用消息提交时的文字快照，检查下一轮实际发给模型的历史文本。读回 SwiftData、Room 核对有序内容块、版本、程序、摘要和本地调整值。覆盖回溯、重复提交与旧卡文字兼容。Android 若改表，从届时数据库版本显式迁移并读回数据。[状态设计](GENERATIVE_UI_V1_DESIGN.md#状态动作和权限) · [iOS 消息结构](../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/GenerativeReply.swift) · [Android 版本与历史库兼容](features/F_03_conversations-rewind.md#行为与实现)
- [x] **把纠错接到所有新版卡片的正式入口。** 同一份规则按组件契约修复无歧义的语法和参数写法，重新求值后展示。首批逐项验证 31 个开放组件并重放真实模型生成的时刻表。端内依据服务的结束原因决定是否补最后一行围栏。保留旧预算消息的只读文字摘要。[共享用例](../contracts/openui/examples/syntax-recovery.json) · [两端发送与读库验证](features/VALIDATION.md#新版卡片自动纠错)
- [x] **覆盖用户未点名图表的分析问题。** 真机旧记录区分仅有正文和无效卡片，双端以同一黄金问题经过联网及最终回答后复测，并保留明确要求纯文字的对照。覆盖安装后的实体 iPhone 已用 DeepSeek 与豆包各生成一张有效卡片。[证据与适用范围](features/VALIDATION.md#趋势分析的选卡与工具收尾)
- [ ] **用固定语料验收模型。** 已将 12 条跨场景应出卡与 8 条应正文的问法、离线评分脚本、两种本地模型的原始输出落仓。使用当时的 3972 字节提示词，两者可渲染率均为 7/12，均低于首发目标 ≥95%。两者的 8 条正文均未误出卡。继续用同组问题对候选发布模型做独立重复测试，分别记录两端出卡、内容、表单提交与滑块重算的结果。自配模型仍由用户选择。[固定语料](../contracts/openui/examples/model-quality-cases.json) · [运行方式](../contracts/openui/README.md#自动纠错与模型回放) · [逐模型结果](features/VALIDATION.md#新版卡片自动纠错)
- [ ] **真机与性能验收。** iPhone、Android 真机各从普通聊天重复生成储蓄卡，核对首张卡、宽度变化、深色、大字、读屏和长会话滚动。用阶段 1 的现有版基线和同机同配置 Release 比较。预热一次，采 20 次冷启动到聊天首帧的 p90，增量 ≤300 ms。在 50 条消息、至少 10 张卡的会话中，滚动掉帧率 <5%、常驻内存增幅 ≤25%。记录设备、采样方式及包体增量。[性能验收依据](GENERATIVE_UI_V1_DESIGN.md#验收条件)

**阶段出口**为用户在两台真机上均能从普通聊天生成储蓄卡、拖动重算、重开恢复，切到预算或纯文字时得到预期格式。模型质量、异常回退和性能结果随本阶段入档。

## 3 下线旧预算与 Widget 并保留可读历史

- [x] **退役两套旧卡。** 新对话使用新版 OpenUI。已保存的 v1 预算优先展示快照，旧原文可解出原有金额；Widget 的内容转为可读文字。旧会话支持复制和作为下轮模型上下文。[预算与费用对照](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#ControlBudget)
- [x] **移除旧渲染及构建依赖。** 已清理 RN、Expo、Pods、测高桥、旧预览及两端旧 Widget 视图。图片图库独立展示。双端使用同一份随包生成的 JSC 资源。[构建入口](../README.md)
- [ ] **完成发布设备验收。** 覆盖实体 iPhone 与 Android、签名归档、16 KiB Android 与低端机性能，记录切换前后的冷启动、包体及内存。

## 4 全部组件的实施与验收

基线固定为 Open Intelligent UI 提交 `068982d3135664386641faab7f2c31feebb1969f`。从三份生成规格的 `components` 字典取并集，主聊天 55 项，两个教练目录各 60 项，按组件名去重得到 65 项。三份规格均以 `Col` 为根；固定储蓄探针使用的 `Card` 根及旧预算方言另有回归用例。后续升级基线时比对组件名、签名、默认值、函数和动作，把增删或行为变化更新到对应行。[主聊天规格](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/generated/spec.json) · [国际象棋规格](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/generated/chess-spec.json) · [皇室战争规格](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/generated/coach-spec.json)

**如何执行。** 阶段 1 建立共享内核与目录，阶段 2 接入流式装配和历史协议。基础接口就绪即可逐组实现，预算卡迁移可同步进行。先完成布局和文字，在此基础上推进输入、数据及绘制；两个教练目录复用主聊天组件，分别接入棋局规则、卡组数据和模拟逻辑。目录提供给模型前，从正常发送入口核对所用场景的根、组件、函数和动作。主聊天保持通用目录，两个教练场景各使用相应的扩展目录。

**如何记进度。** 每行是一种组件。iOS 和 Android 分别填写「待实现 → 部分 → 已验」，最后一列登记共享样例路径和双端验证记录。逐字段覆盖基线中的必填/可选参数、默认值、枚举、绑定及错误输入。表内给出的操作用来验证该组件最容易漏掉的行为。任一变体、平台或样例缺证据时，整行保持未完成；已实现的部分写入对应平台格。历史卡片与隔离求值可用于对照，双端计数以模式 A 正常渲染路径为准。[既有实现与范围盘点](features/F_10_message-cards.md#完整组件范围与交付缺口)

首次接入后，31 种基础组件可以显示。剩余 34 种现已完成双端实现和逐屏验收。表内的「部分」与「基础已验」表示实现已接入、列出的验收范围仍有未覆盖项。YouTube 已打开真实嵌入页，当前网络触发登录验证。完整读屏、全部交互变体和 Android 实体设备等发布条件继续按阶段 5 跟踪。[首批画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html) · [新增 34 种双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html)

三份共享程序均已有双端解析快照。各行最后一列登记当前可复查的证据。后续随组件实现追加原生显示与交互记录。[规格、映射表与快照说明](../contracts/openui/README.md)

### 布局与浮层（9 项）

以窄屏和大字模式打开包含多列、横向卡片和详情浮层的行程卡，验证滚动、换行和焦点。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `Col` | 纵向排列子节点，逐项核对 gap、水平对齐和默认段间距。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Col) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Row` | 给定宽度、gap、两端对齐和 wrap，验证长文字换行以及交叉轴对齐。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Row) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Layout) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Box` | 组合横纵布局、长度或百分比、弹性占比、内边距、边框及圆角裁剪。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Box) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Grid` | 覆盖 1–12 列和最小列宽，旋转屏幕后重新排列且保留子项顺序。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Grid) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Card` | 覆盖 outline、soft、间距和内边距，验证嵌套卡片及新旧目录分派。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Card) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Carousel` | 按指定项宽和间距横滑、吸附。与消息列表纵向滚动共存。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Carousel) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Review) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Popover` | 文字或组件触发器打开文字或组件内容，验证关闭、焦点返回和窄屏定位。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Popover) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Divider` | 在相邻内容之间显示分隔线，核对深浅色以及容器内宽度。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Divider) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Spacer` | 同一行内分配剩余空间，空间不足时仍能读取相邻内容。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Spacer) · [解析快照](../contracts/openui/examples/main-tree.json) |

### 文字与富文本（12 项）

让模型解释一张含引用、时间线、代码、公式的资料卡，核对阅读顺序、链接和复制结果。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `Title` | 覆盖各级字号和颜色，验证大字换行与标题的读屏语义。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Title) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Text` | 混排字符串、行内图标和徽章，覆盖粗斜体、删除线、等宽数字、链接和行数限制。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Text) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Inline) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Caption` | 核对说明文字、颜色和随系统字号缩放的行为。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Caption) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Label` | 验证字段或分组标签的位置与读屏顺序。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Label) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Badge` | 覆盖色调、可选前置图标及长标签。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Badge) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Inline) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Link` | 点击 http(s) 链接打开对应目的地，校验非法地址回退和返回聊天。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Link) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `List` | 字符串和 ListItem 混排，覆盖圆点、编号、无标记及时间线。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#List) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Layout) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `ListItem` | 验证标题、说明、自定义标记和嵌套子组件在列表中的顺序。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#ListItem) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Markdown` | 对同一段含标题、列表、引用、代码和表格的 Markdown 核对渲染。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Markdown) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Quote` | 验证引用正文、可选出处和长文本换行。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Quote) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Code` | 保留多行缩进和语言标记，复制后逐字比较代码。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Code) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Math` | 对同一 TeX 公式核对行内与独立排版，验证无效公式的可读回退。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Math) · [解析快照](../contracts/openui/examples/main-tree.json) |

### 输入、表单与动作（13 项）

让模型生成一份可勾选并提交的行程表。先回读本地编辑，再检查提交给模型的字段、值和请求次数。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `Button` | 覆盖四种外观、图标、禁用和整行按钮。带动作时执行声明的动作，缺省动作时核对发送的按钮文字。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Button) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Actions) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `IconButton` | 点击纯图标按钮只执行一次动作，并用 label 朗读。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#IconButton) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Pressable` | 任意子组件可点击，验证选中样式和绑定动作，滚动经过时不误触。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Pressable) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Input` | 文本与数值输入分别写回对应类型，清空数值为 null。校验错误显示在字段旁。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Input) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#NumericForm) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `TextArea` | 验证多行输入、行数、占位符、编辑回读和字段校验。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#TextArea) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Fields) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Select` | 字符串选项与带 label/value 的选项均可使用，显示标签并写回值。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Select) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Choices) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `SegmentedControl` | 覆盖 2–4 个短选项及整行布局。切换后关联内容同步更新。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#SegmentedControl) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Choices) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Slider` | 覆盖最小值、最大值、小数步长、单位与命名刻度。拖动更新关联图表，回屏和重开恢复。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Slider) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Fields) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Checkbox` | 写回布尔值，覆盖勾选、取消、删除线及必选校验。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Checkbox) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Choices) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `RadioGroup` | 覆盖 list、pills、cards、描述和必选校验。同组仅保留一个选中值。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#RadioGroup) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Choices) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `DatePicker` | 按 YYYY-MM-DD 写回日期，验证 min/max、跨月、所选日期不因时区偏移和必选校验。 | 基础、日期写回已验 | 基础、日期写回已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#DatePicker) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Timer` | 启动、暂停、重置。绑定秒数递减到零，验证条件联动和回屏时的读数。 | 基础、倒数归零已验 | 基础、倒数归零已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Timer) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Form` | 字段规则通过后才提交。覆盖必填、数值、长度、邮箱、URL 与模式校验，在实际下一轮请求核对字段和值。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Form) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#NumericForm) · [解析快照](../contracts/openui/examples/main-tree.json) |

### 媒体、数据与地图（8 项）

从普通聊天生成带来源的图文资料、多种图表的数据比较和可选中地点的路线图。视频单独验证一次实际播放和一次加载失败。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `Image` | 用已知来源 URL 验证下载、解码、替代文本、比例、圆角、cover/contain 和加载失败占位。 | 真实下载与显示已验 | 真实下载与显示已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Image) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `SearchImage` | 仅给查询词即由手机直连图片服务，验证主体、来源、解码、尺寸适配及无结果后的展示。 | 真实检索与显示已验 | 真实检索与显示已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#SearchImage) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Icon` | 按 Lucide 名称映射图形、尺寸与颜色，覆盖未知名称的回退。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Icon) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Inline) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Table` | 列头与单元格顺序一致，数字右对齐，内嵌组件可用，窄屏仍能读取整行。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Table) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Inline) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Chart` | 分别验收 bar、line、area、pie、donut、scatter。另测多序列、柱/面积堆叠、饼/环数值与百分比、散点数值横轴、缺省序列和高度。 | 部分 | 部分 | [基础画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Chart) · [参数组合](reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html#Donut) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `YouTube` | 给出有效的视频 ID 和 URL，验证嵌入播放、标题、离屏停止及视频不可用时的反馈。 | 播放器已开，播放待验 | 播放器已开，播放待验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#YouTube) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Map` | 地图适配标记范围，点击写回 selected。route 模式按标记顺序显示道路，验证真实路线数据和服务失败。 | 基础、道路与选点已验 | 基础、道路与选点已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Map) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `MapMarker` | 核对标签、经纬度、类别、emoji 或默认序号，点击该点时选中对应地点。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#MapMarker) · [解析快照](../contracts/openui/examples/main-tree.json) |

### 翻卡、绘制与嵌入内容（13 项）

通过学习卡片、带标注的矢量图和小型交互页面验证嵌套、状态联动与隔离。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `Flashcard` | 正反面支持文字和组件，点击翻面。在轮播内逐张验证提示和翻面状态。 | 部分 | 部分 | [双端画面](reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Flashcard) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Celebration` | 条件从假变真时触发彩屑效果，普通重绘时检查触发次数。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Celebration) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Svg` | 按 viewBox 缩放可组合图形，核对宽高、读屏标签及状态驱动的重绘。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Svg) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Circle` | 按圆心和半径绘制，验证默认填充、仅描边、线宽与透明度。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Circle) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Ellipse` | 区分横纵半径，验证非圆椭圆的填充和描边。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Ellipse) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Rect` | 核对位置、宽高、圆角半径和仅描边的矩形。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Rect) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Line` | 按两个端点绘制，验证默认描边、线宽与透明度。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Line) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Path` | 覆盖直线、曲线、圆弧和闭合路径，非法路径数据按上游行为处理。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Path) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Polyline` | 多点生成开放折线，核对点序、填充及描边。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Polyline) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `Polygon` | 多点生成闭合多边形，核对闭合边、填充和透明度。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Polygon) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `SvgText` | 覆盖坐标、字号、颜色、字重与 start/middle/end 三种文字锚点。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#SvgText) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `G` | 组合多个形状并施加变换与整体透明度，核对错误变换参数的处理。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#G) · [解析快照](../contracts/openui/examples/main-tree.json) |
| `HtmlView` | 在隔离视图中运行带内联 JS 的交互页及 canvas，核对自适应/固定高度、标题和上游允许的脚本 CDN 边界，验证宿主权限隔离。 | 基础、脚本与测高已验 | 基础、脚本与测高已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#HtmlView) · [解析快照](../contracts/openui/examples/main-tree.json) |

### 国际象棋教练（5 项）

在国际象棋目录中让模型生成同一局面的棋盘、棋谱和局面说明。用固定 FEN、走法和终局校对，然后从正常聊天走一步并重开。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `ChessBoard` | 覆盖 view、free、computer、line，核对白黑执子与朝向、三个难度、合法走子写回、指定线路偏离、箭头和高亮。 | 基础、悔棋已验 | 基础、悔棋已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#ChessBoard) · [解析快照](../contracts/openui/examples/chess-tree.json) |
| `MoveList` | 从初始局面或指定 FEN 显示带回合号的 SAN 棋谱，走子后标出最新一步。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#MoveList) · [解析快照](../contracts/openui/examples/chess-tree.json) |
| `PositionSummary` | 随走法更新行棋方、将军/将死、子力、被吃棋子和指定一方的开局指标。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#PositionSummary) · [解析快照](../contracts/openui/examples/chess-tree.json) |
| `EvalBar` | 核对正负兵值对应的优势方、将死分值和自定义标签。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#EvalBar) · [解析快照](../contracts/openui/examples/chess-tree.json) |
| `ChessPiece` | 按简写或文字名称显示对应颜色、棋子及尺寸，与棋盘图例一致。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#ChessPiece) · [解析快照](../contracts/openui/examples/chess-tree.json) |

### 皇室战争教练（5 项）

在卡组目录中生成可换卡的卡组分析和对战。通过一次换卡联动卡组摘要、模拟结果和竞技场，再回读所选卡组。

| 组件 | 实现与验收用例 | iOS | Android | 共享样例与证据 |
| --- | --- | --- | --- | --- |
| `GameCard` | 按卡名展示费用、稀有度、类型、尺寸、注释和色调，放入 Pressable 后可以选卡。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#GameCard) · [解析快照](../contracts/openui/examples/coach-tree.json) |
| `ElixirMeter` | 十格费用条显示数值及可选标签，卡组平均费用变化后同步更新。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#ElixirMeter) · [解析快照](../contracts/openui/examples/coach-tree.json) |
| `DeckSummary` | 从卡名计算平均费用、四卡循环及胜利条件、防空、法术、范围伤害检查，换卡后重算。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#DeckSummary) · [解析快照](../contracts/openui/examples/coach-tree.json) |
| `DeckSim` | 对八类对手逐类模拟 150 场，显示胜率、换卡差异、威胁与逐步战例，可预选对手。 | 基础已验 | 基础已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#DeckSim) · [解析快照](../contracts/openui/examples/coach-tree.json) |
| `Arena` | 用循环手牌点击或拖动下牌，验证费用、塔桥、对手 AI、三分钟与加时。更换卡组后重新开局。 | 基础、下牌已验 | 基础、下牌已验 | [双端画面](reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html#Arena) · [解析快照](../contracts/openui/examples/coach-tree.json) |

### 组合上述组件所需的函数与动作

三个目录的 71 个去重注册函数已接入共享内核，下列边界测试继续按组跟踪。

- [ ] **主聊天的 59 个注册函数。** 从同版本规格读取函数名和签名，分别为集合操作、数值计算、文字格式、日期与数据汇总准备共享输入和期望输出。核对空集合、舍入、币种、时区、随机结果的合法范围等。循环、条件、声明、绑定及 `@Set`、`@Reset` 等语言能力用组合程序验收，单独登记。
- [ ] **国际象棋的 7 个扩展函数。** 对 `Fen`、`Position`、`LegalMoves`、`PlayMove`、`LineProgress`、`BestMove`、`Score` 使用相同起始局面，验合法走子、非法走子、线路偏离及终局，并与棋盘、棋谱输出对应。[上游棋局用例](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/chess/chess.test.ts)
- [ ] **皇室战争的 5 个扩展函数。** 对 `CardInfo`、`Elixir`、`DeckStats`、`CardsWith`、`SwapCard` 使用固定卡组，验未知卡名、替换位置、重复卡及统计结果。模拟器和竞技场另用固定输入或可复现的随机序列核对规则。[卡组用例](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/coach/cards.test.ts) · [模拟用例](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/coach/sim.test.ts) · [竞技场用例](https://github.com/thesysdev/open-intelligent-ui/blob/068982d3135664386641faab7f2c31feebb1969f/src/lib/coach/arena.test.ts)
- [ ] **三个目录共用的注册动作 `CopyToClipboard`。** 在两端点击购物清单的复制按钮，读回系统剪贴板并逐字比对文本。`Form` / `Button` 触发的下一轮模型请求另验提交字段、次数、取消和工具权限。搜图沿用手机直连链路，验证下载解码、来源及历史顺序。[既有配图路径](features/F_10_message-cards.md#人物资料卡) · [动作设计](GENERATIVE_UI_V1_DESIGN.md#状态动作和权限)

## 5 全量对齐验收

- [ ] **对照规格核数。** 用锁定的三份规格对比两个平台的注册表和共享样例索引。逐目录检查主聊天 55、国际象棋 60、皇室战争 60，并核对继承项的签名。发布时逐个统计通过数，组件目标为双端各 65/65；另核对 71 个去重注册函数（59+7+5）及 1 个去重注册动作。
- [ ] **从模型请求验到历史消息。** 在 iPhone 和 Android 真机用直连模型跑上述七组代表场景，记录实际发送的目录、返回程序、界面、操作结果及重开后的显示。地图、搜图、视频与剪贴板在真实服务或系统端取证。失败、取消、离屏、重试和权限拒绝按受影响场景覆盖。功能差异须在对应行列明用户影响与补齐条件。
- [ ] **发布回归。** 每个组件两端均为「已验」且有可复查证据，再验普通 Markdown、旧预算和旧 Widget 的可读文字、上下文预算和长会话 Release 性能。将结果按日期归入 F_10 与验证档案，保留各批次的实际设备、模型及遗留项。
