# F_10 消息 Markdown 与原生互动卡片

| 项目 | 当前行为 |
| --- | --- |
| 入口 | iOS 和 Android 的「设置 → 实验功能 → 生成式界面」，默认关闭。开启后从普通对话发送消息 |
| 正式聊天 | 两端使用 JavaScriptCore 求值 `lang-core 1.2.0`。通用目录含 55 种组件，国际象棋和皇室战争各扩展 5 种，三个上游目录共 65 种，另有中国象棋扩展，合计 66 种 |
| 历史格式 | RN 预算卡和 `widget` 系列均已下线。历史卡片在原位置显示可读文字，数字、单位、字段与前后正文保留 |
| 首次归档／最近核验 | 2026-12-01／2026-12-04。[全量组件的双端聊天验收](VALIDATION.md#全量组件的双端聊天验收) · [逐元素入场](VALIDATION.md#生成式卡片逐元素入场) |

## 用户场景与行为

[角色对话](F_14_character-chat.md)固定使用普通 Markdown。该类会话在全局开关打开时也跳过组件指令、求值和卡片入场。

在普通对话里问「买齐 100 件，甲店共 44 元，乙店共 23 元，请用柱状图比较」，模型可以返回正文和一张柱状图。围栏还在生成时，用户能读到先到的正文。围栏闭合且程序通过校验后，卡片开始入场。后续正文继续接收，等卡片入场结束再显示。定义、单值问题和用户要求纯文字时，指令要求直接用 Markdown。卡片格式无效或中断时，界面保留正文，并在原位置给出简短提示。用户发送的代码及普通代码示例照常显示。[双端截图与模型原文](../reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Live)

滑块、输入和选择控件修改本张卡片的字段，求值后更新相关文字和图表。`@Reset` 恢复程序声明的初始值。当前交互状态属于视图，重新打开会话按程序初值展示。数字输入保存数值，清空后字段为 null。用户点击无动作按钮会把按钮文字作为新消息发送；表单内提交会先校验必填、格式、范围等规则，并附上本表单的字段值。发送保留输入框里另写的草稿和待发附件。按钮也可以设置或重置本地状态、复制文本或打开 HTTP(S) 链接。[表单与动作实现](../../GenerativeUI/native/controls.mjs) · [提交实测](VALIDATION.md#正式聊天组件参数与交互)

### 新生成卡片的入场

围栏闭合并校验通过后，卡片先量好内容，再按阅读顺序入场。标题与普通标签整块淡入，徽标整块回弹，独立说明以短语为单位，每批间隔约 75 毫秒。表格先显示表头，再显示完整的数据行。带标题的列表条目先显示标记和标题，接着显示说明及子组件。按钮、输入和媒体等可独立理解的组件作为整体出现，嵌入页面从首次量到内容高度后开始入场。

原生图表先显示坐标等结构，折线和面积沿横轴展开，柱形从零刻度长到对应数值，绘图区约 320 毫秒入场。图下的明细在图绘完后逐行上移淡入，相邻两行通常错开约 85 毫秒。短排行可选用 `Chart(..., presentation: "ranking")`，先显示多系列图例，再按行显示类别、横条和行尾数值。此布局适用于最多 12 行非负的非堆叠柱形数据，其他数据使用常规图表。历史消息直接显示最终状态。

同一轮的新卡首次显示时按消息中的顺序入场。生成式界面开启时，客户端约每 75 毫秒合并一次到达的开头正文。每张卡片播完后，已接收的后续正文按短语推进，卡片之间的正文先于下一张卡，末尾搜索来源在正文之后依次入场。普通对话的助手回复统一使用无气泡的通栏布局，图表、表格及来源紧接其所在章节。连接断开、取消或历史重开沿用原有消息状态。嵌入组件三秒内无法完成首次呈现时，在对应位置显示文字回退并继续展示后文。[消息样式](F_04_streaming-context.md#行为与代码入口) · [来源面板](F_05_web-research.md)

输入面板在本轮呈现期间保留方块。收到完整回复后，点击方块可立即展开剩余内容。自然播放时，最后一项动效结束后恢复发送箭头。[输入面板状态](F_04_streaming-context.md)

停留在最新回复时，列表跟随每批新出现的元素，按输入面板上方的可见边界向下滚动。用户上翻时保留阅读位置。系统减少或关闭动效时，卡片就绪后的内容直接显示。以上处理在端内完成。[视口跟随验收](VALIDATION.md#视口跟随与逐字正文)

iOS 在卡片开始入场前测量并保存阶段位置，动画期间复用这些位置。聊天列表在布局后跟随当前阶段，繁忙帧恢复后仍按序展开剩余阶段。[长卡片回溯重发验证](VALIDATION.md#ios-长卡片回溯重发)

组件里的列表字符串和 `ListItem` 文本支持行内 Markdown，`**文字**` 会显示为粗体。

卡片说明可随宽度换行。警告与错误色的文字完整显示，即使生成代码指定了行数上限。表头和单元格按分到的列宽换行，整行按最高单元格排版。系统字号增大时列宽下限随之调整。可用宽度不足以放下所有列时，可横滑查看其余列。历史卡片使用同样的排版。[窄屏长文本验证](VALIDATION.md#生成式卡片窄屏换行)

### 分析类问题的出卡时机

开启生成式界面后，用户询问走势、波动原因或多项比较时，无需在问题中额外指定图表。取得同口径且带日期的数值后，模型应画趋势图并注明单位和资料来源。证据只支持定性分析时，用列表或表格解释驱动因素并指出限制。用户明确要求纯文字时仍按正文回答。选卡由模型依据本轮内容决定，生成的程序经过现有端内校验。[黄金问题双端复测与 iPhone 真机画面](VALIDATION.md#趋势分析的选卡与工具收尾)

### 上游页面编排提示

正式聊天使用上游直连版的页面编排规则、组件说明和完整示例。构建时用 `generateSystemPrompt` 从当前目录的 Spec 生成提示。iOS 与 Android 根据本轮领域、联网许可和搜图配置选择同一份资源。分析页可以用短标题表达判断、用标签概括关键信息，再用表格或列表解释依据。手机端保留组件围栏、纯文字请求、来源约束和流式隐藏。离线示例使用本地内容；购物清单和卡组替换示例适配每段程序一次列表展开的限制。[生成入口](../../GenerativeUI/native/prompt.mjs) · [上游规则与示例](../../contracts/openui/upstream/prompt-options.json) · [双端验证](VALIDATION.md#上游页面编排提示)

开启生成式界面后，Anthropic 对话进入查证收尾时，客户端把已经取得的工具结果作为本轮资料交给模型。收尾请求继续携带组件指令，工具调用阶段仍按 Messages API 传递工具调用及回执。[真实网关与双端落库验证](VALIDATION.md#空白新对话与-anthropic-组件回复)

## 新版卡片自动纠错

开启生成式界面后，每段卡片程序都经过同一个端内 JavaScriptCore 入口。它按组件规格整理可确定的写法，包括跨行的参数列表、单引号字符串、尾随逗号、缺前导零的小数、命名参数和单个子组件缺少的数组括号。端内修复通过后直接显示卡片。[共享纠错规则](../../GenerativeUI/native/syntax.mjs) · [正式求值入口](../../GenerativeUI/native/runtime.mjs)

模型正常结束时，客户端可以为完整程序补最后一行 Markdown 围栏。若仍有已闭合且可诊断的错误，每轮取第一张符合条件的卡片向本轮模型请求修复。请求只带该卡程序、错误和相关组件签名，关闭工具调用。修复通过完整端内校验后，写回同一条助手消息供历史读取。[iOS 聊天入口](../../PaperButterfly/Features/GenerativeUI/GenerativeUIReply.swift) · [Android 聊天入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/OpenAICompatibleProvider.kt)

修卡发出「最低可用思考」请求，双端按 API 格式、服务地址和模型系列选择关闭思考或使用最低档。范围覆盖内置的 OpenAI、Anthropic、DeepSeek、火山方舟、智谱、阿里云百炼、百度千帆的已识别模型，以及 Gemini、Kimi、Grok 和 MiniMax 的已识别模型。自定义 Anthropic Messages 网关按已识别的 Claude 系列适配，MiniMax 官方地址支持两种格式。未知模型沿用服务默认值。若服务在输出正文前明确拒绝修卡所带的思考参数，客户端去掉这些参数后重试一次，两次请求共用 15 秒期限。策略随请求计算，导入配置后直接使用已有的 API 格式、地址和模型标识。[Swift 适配](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/ReasoningOptions.swift) · [Kotlin 适配](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ReasoningOptions.kt) · [验证](VALIDATION.md#二次修卡的跨厂商思考适配)

等待时沿用「正在回答…」，保留卡片前已经显示的内容，卡片后的正文及来源继续等待。修复通过后按原顺序呈现。超时、仍无效、用户停止、服务截断或触及执行限制时，卡片原位降级并保留已有正文。旧预算记录继续读成文字，自动降级为完整的纯文字回答仍待补齐。[输入面板状态](F_04_streaming-context.md) · [双端回放](VALIDATION.md#新版卡片自动纠错)

## 实现与取舍

- 模型请求、运行时校验和求值使用同一份上游规格及已启用名称。构建时生成指令和 JS 资源并随 App 打包。代码和金额以数据方式传入求值入口。iOS 使用系统 JavaScriptCore，Android 随包分发 JSC。两端只给启用生成式界面的聊天轮次注入新版目录。[共享目录](../../GenerativeUI/native/catalog.mjs) · [构建与提示](../../GenerativeUI/native/build.mjs) · [求值与限制](../../GenerativeUI/native/runtime.mjs)
- iOS 在消息中保存版本、程序和文字快照，已保存的 v1 或未知版本优先读快照。Android 从 Room 中的助手原文恢复显示，重新校验其中的程序。复制与发给模型的历史使用可读文字。旧卡的历史记录在读取时转换，无需批量写库。[iOS 消息入口](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 消息入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/markdown/MarkdownMessageText.kt)
- 图表支持柱状、折线、面积、饼图、环形图和数值横轴散点图。柱状和面积图支持堆叠，饼图和环形图可显示占比。文本可混排图标、徽标和 Markdown；表格单元可放组件。图标字体随 App 安装，支持离线展示。[SwiftUI 渲染](../../PaperButterfly/Features/GenerativeUI/OpenUICard.swift) · [Compose 渲染](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/openui/OpenUICard.kt)
- 旧 Widget 的历史解码器继续读取费用、初始计算结果、表单字段、流程关系和人物资料。消息里已保存的图片从图库展示，后续选图沿用消息顺序。[Swift 历史协议](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatWidget.swift) · [Kotlin 历史协议](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ChatWidget.kt) · [图片图库](F_06_image-gallery.md)

历史搜索读取卡片摘要和可从本机还原的卡内文字。含卡片的命中会显示对应摘要片段，点选后定位到承载卡片的消息。网页型卡片通过独立的离线 WebView 读取初次加载后的 DOM 文字，搜索过程不访问外链，也不使用卡片的原生操作通道。[聊天记录搜索](F_16_chat-search.md)

## 中国象棋

通过中国象棋专用目录返回随包互动棋盘，可按指定局面练习、逐着复盘和悔棋。支持区分困毙与将死。[中国象棋主档](F_12_xiangqi.md)

### 人物资料卡

新版用姓名标题、简介及两列「人物资料／内容」表呈现人物。客户端从表中提取可核对的姓名和别名，在允许联网并符合人物问题条件时使用现有检索与图片校验链路。图片作为消息图库保存。旧 `profile` 记录仍可阅读姓名、简介和字段。 命中已核验人物图的 `SearchImage` 查询直接加载对应官网图，来源随图显示。铃屋什造的简单人物介绍也可带出同一官网图。[图片来源与顺序](F_06_image-gallery.md) · [历史的真实人物搜图验证](VALIDATION.md#普通人物问答自动配图)

## 完整组件范围与交付缺口

三个上游目录的 65 种组件都有双端聊天样例。原有 31 种布局、文字、图表与表单沿用原生渲染。本轮增加 34 种，涵盖布局和操作、日期与倒计时、图片与搜图、地图、数学、SVG、自定义页面、国际象棋和皇室战争。当前话题决定模型收到的目录。用户继续相关教练对话时，可以沿用最近用户消息里的场景。未配置博查时，模型目录隐藏 `SearchImage`。禁止联网的轮次同时隐藏远程图片、地图和 YouTube。[逐组件画面与真机模型原文](../reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html)

`Box`、链接、图片及点击动作接入 SwiftUI / Compose。公式、矢量图、日期与计时器、地图和教练组件使用随 App 分发的页面，由 WKWebView / Android WebView 显示。棋局、卡组统计和竞技场在设备上运行。可编辑页面通过宿主核验的字段绑定写回同一张卡。模型生成的 HTML 在独立沙箱中运行。图片使用手机已有的下载与解码路径，地图使用 OpenStreetMap 和 OSRM，YouTube 提供嵌入播放入口及外部链接。[双端共用的页面](../../GenerativeUI/native/surfaces) · [六组交互回归](../../contracts/openui/examples/surface-interactions.json)

共享样例覆盖 65 种组件和规格里的 255 个顶层参数。已核对新增组件的双端画面，并在实体 iPhone 复测两种教练对话。YouTube 实际播放、本轮 Android 实体设备、完整读屏和跨会话恢复编辑值仍待验。[全量验证范围](VALIDATION.md#全量组件的双端聊天验收) · [此前图表表单的双端对照](../reviews/GENERATIVE_UI_COMPONENT_VARIANTS_2026-12-03.html)

Android 当前使用的 arm64 JSC 库包含按 4 KiB 对齐的加载段，16 KiB 设备及发布验收待完成。[全量实施清单](../GENERATIVE_UI_MODE_A_TODO.md) · [逐项截图](../reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html)

## 流式卡片与逐组件视觉实测

2026-12-03 接入前，两端 65 个样例均回退，旧 Widget 费用图可显示。接入后，两端都经过普通聊天完成真实模型出图，并操作原生滑块与重置。旧费用和预算例分别显示 44／23 元和 ¥300／¥100。[接入前基线](../reviews/GENERATIVE_UI_MODE_A_VISUAL_QA_2026-12-03.html) · [接入后记录](VALIDATION.md#模式-a-正式聊天与旧卡下线)

## 第一版生成式界面提案

2026-12-02 曾在独立原型和 iOS 主工程验证 AppLess 与 RN 预算预览，其数据用于迁移对照。[首版设计](../GENERATIVE_UI_V1_DESIGN.md) · [原型数据](VALIDATION.md#生成式界面里程碑-1-隔离原型)

### iOS 预算卡预览

设置预览、RN 测高桥和预算卡渲染已移除。旧预算保留当时保存的数值摘要。[原主工程验证](VALIDATION.md#生成式界面里程碑-1-ios-主工程)

### iOS 聊天卡片优先

旧四组件预算目录已从正式请求移除。历史实体 iPhone 验证对应旧版本，新版覆盖列在本页正式聊天记录中。[旧预算真机记录](VALIDATION.md#生成式界面里程碑-2-ios-聊天预算卡)

## 模式 A 储蓄卡内核验证

储蓄程序是含四个滑块、趋势与重置的固定交互样例。共享运行时验证 30 年、10 年及 0% 情况，两端聊天页也实际显示过该程序。[固定输入](../../Tools/openui-probe/savings.openui) · [求值回归](../../GenerativeUI/native/runtime.test.mjs) · [双端画面](../reviews/GENERATIVE_UI_NATIVE_CHAT_2026-12-03.html#Savings)

## 模式 A 全量目录与历史预算

三份上游目录及解析树固定在仓库。v1 预算包含原程序、目录版本、正文及文字快照。双端历史读者对同一份样例核对摘要。[上游契约](../../contracts/openui/README.md) · [v1 历史样例](../../contracts/v1/examples/budget-history-v1.json)
