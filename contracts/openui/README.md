# OpenUI 全量组件契约

上游基线为 Open Intelligent UI 提交 `068982d3135664386641faab7f2c31feebb1969f`。本目录保留该提交的三份原始规格与 MIT 许可。每份文件含模型可见签名、说明、参数 JSON Schema、注册函数和注册动作。[上游目录](https://github.com/thesysdev/open-intelligent-ui/tree/068982d3135664386641faab7f2c31feebb1969f/src/generated) · [许可](upstream/LICENSE)

[提示词选项快照](upstream/prompt-options.json)取自同一提交的 `system-prompt.txt`、`chess-system-prompt.txt` 和 `coach-system-prompt.txt` 的 Examples 及 additionalRules，公共规则只保存一次。手机端用 lang-core 生成器将这些选项与每个领域的 Spec 组合。更新上游时同步这份快照，并运行 `npm test` 核对 12 份能力变体中的模型示例。[手机端适配](../../GenerativeUI/native/prompt.mjs)

| 模型目录 | 组件 | 注册函数 | 用例与预期解析树 |
| --- | ---: | ---: | --- |
| 主聊天 | 55 | 59 | [主聊天程序](examples/main.openui) · [组件树](examples/main-tree.json) |
| 国际象棋 | 60 | 66 | 主聊天程序，加上[棋局程序](examples/chess.openui)与[棋局组件树](examples/chess-tree.json) |
| 皇室战争 | 60 | 64 | 主聊天程序，加上[卡组程序](examples/coach.openui)与[卡组组件树](examples/coach-tree.json) |

三个目录共用 `Col` 根和 `CopyToClipboard` 注册动作，合计 65 种组件、71 种注册函数。生成器从规格的属性声明顺序生成 Swift 和 Kotlin 枚举，保留每个组件的位置参数与必填字段。回归会校验原始文件 SHA-256、继承的签名与 schema，再在所选引擎内解析程序。主聊天程序在三个目录分别执行。两端原生探针读取解析树，检查组件名与允许、必填的字段，最后逐节点比较快照。[生成器](../../Tools/openui-probe/generate-native-catalog.mjs) · [目录校验](../../Tools/openui-probe/catalog-cases.mjs) · [运行说明](../../Tools/openui-probe/README.md#双端目录与历史兼容回归)

快照保留嵌套、文字、数据和绑定目标。例子中的图片和视频标识只作为解析输入。原生视图、联网、动作和聊天入口的逐项进度见[实施清单](../../docs/GENERATIVE_UI_MODE_A_TODO.md#4-全部组件的实施与验收)。

## 正式聊天的逐组件样例

65 种上游组件和 1 种 PaperButterfly 扩展各有一条独立的助手程序，另有 20 组参数变体。项目根目录的 `npm test` 核对三个目录及其对应的能力条件、实际求值树和上游 255 个、扩展 4 个顶层字段的样例覆盖。iOS 应用测试和 Android 仪器测试从同一组文件检查随包 JSC、消息装配、状态读写和操作结果。附加交互在两端正式卡片视图执行，包含首批六组用例，以及中国象棋走子、复盘、悔棋、困毙、双车错五着将死和错误历史局面恢复。[66 个固定程序](examples/native-chat-cases.json) · [参数变体](examples/native-chat-variants.json) · [交互用例](examples/surface-interactions.json) · [逐组件对照与模型原文](../../docs/reviews/GENERATIVE_UI_ALL_COMPONENTS_2026-12-03.html)

## 自动纠错与模型回放

在项目根目录运行 `npm test`。所有已开放组件各使用一组合法程序及带相同尾随逗号的变体，比较纠错前后的完整组件树与摘要。另有 20 条共享的纠错与拒绝用例，含原样保留的真实时刻表、英语翻面卡，以及未闭合字符串、越界动作和尾部多余文字。iOS 与 Android 的应用测试从各自的安装包读取这些输入。[固定输入](examples/syntax-recovery.json)

使用相同的模型原文重算端内纠错的收益。评分器核对采集时的指令全文与 SHA-256、问题与采样参数，并以 `currentPrompt` 标明与当前随包指令是否相同，再对每个回答分别运行严格解析和端内纠错。输出含每题结果、修复类型、可渲染数、内容条件通过数及应正文题的结果。表单会实际改变字段并检查校验和提交，储蓄题会调整滑块重新计算。[语料](examples/model-quality-cases.json) · [评分脚本](../../Tools/openui-benchmark.mjs)

```sh
node Tools/openui-benchmark.mjs --replay docs/reviews/evidence/OPENUI_MODEL_REPLIES_2026-12-03.json
```

评测脚本使用已保存的回答离线评分。采集新回答时使用用户配置的模型服务，按既有证据文件的结构记录问题、模型原文和采样参数。

回放文件的 `suite` 为 `analysis` 时，评分器使用另一套用例测试用户没有指定“画图”的趋势与原因问题，包括定量、定性和明确要求纯文字的对照。定量题核对目标序列的全部数值和顺序，定性题核对必要事实并检查没有出现数值图。[隐含出卡问题集](examples/implicit-analysis-cases.json)

## PaperButterfly 中国象棋扩展

专用目录继承 55 种通用组件及其函数，额外提供 `XiangqiBoard(moves, fen?, mode?, side?)`。moves 是绑定的着法数组。fen 可以是合法 FEN 或内置教学局面名“双车错”“困毙”。棋谱嵌在棋盘内，记录中文着法，支持只读回放。这一项单列于上游基线之外。[本地规格](extensions/xiangqi.json) · [行为与实测](../../docs/features/F_12_xiangqi.md)
