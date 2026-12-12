# F_05 联网检索与来源追问

首次按现状归档于 2026-12-01。

当前状态为双端直连路径已有实现。本档覆盖网页搜索、正文查证和继续追问来源。图片候选与图库顺序见 [F_06 搜图与图库](F_06_image-gallery.md)。

2026-12-12 更新。普通对话重试时保留已完成的查询、来源链接、页面摘录、搜图结果和剩余工具次数。单页全文缓存超过 32 KiB 时仅保留摘录，页内查找可能需要先重读网页。[恢复规则](F_11_mobile-agent.md#工具调用中断与恢复) · [验证记录](VALIDATION.md#模型单次调用与工具循环恢复)

## 用户可见的行为

- 用户可以让模型查找网页、阅读自己给的链接、在已读正文中查词，并在回复中查看检索活动和来源。
- 2026-12-12 起，双端按先后顺序展示主动汇报和搜索摘要。DeepSeek 普通聊天的外层模型按需调用 use_native_web_search 和 report_progress，内层只发原生搜索工具。同一轮可复用成功查询。DeepSeek 关闭工具收尾时仅附上标为不可信资料的工具结果，剔除汇报回执、工具调用语法和内部推理。[请求和来源展示验证](VALIDATION.md#主动汇报与事件流)
- 连续搜索、读网页和页内查找默认收成一行。等待时显示“正在搜索网页…”，有结果后显示“找到 N 篇网页”。每段按网页 URL 去掉片段标识后去重，重复阅读同一网页只计一次。这个数字包含搜索候选，不代表逐篇读过或引用过。失败的读取不会增加篇数。主动汇报和其他操作会分隔前后两段搜索。
- 点击摘要，在原位查看关键词、可打开的网址和失败信息，使用无边框列表。再点收起。展开时暂停跟随最新消息，避免长列表把入口推到屏幕外。结果追加或正文开始不会自动开合。重开会话默认收起。[双端折叠验证](VALIDATION.md#搜索过程默认收起)
- 回复展示完成后，正文前显示第一条关键来源，其余最多两条已引用链接在末尾依序显示。关键来源使用服务商提供的引用，或在回复中明确出现且与本轮搜索或已完成阅读记录相符的网址。没有正式引用、且摘要已完整覆盖来源编号时，候选和关键词只保留在这行摘要里。另有引用或分段列表不足以还原编号时，保留文末「搜索详情」。重开历史会话或减少动效时，来源直接显示。[来源入场验证](VALIDATION.md#搜索来源逐条入场)
- DeepSeek 明确拒绝原生搜索能力时，本轮立即停用该能力。当前批次尚未处理的原生查询沿用各自的调用 ID 和搜索词，已配置博查时转用博查，每次查询仅扣一次动作。后续模型请求仅列出仍可用的工具。中断恢复时先还原降级状态，再校验工具列表。未配置备用搜索时返回工具不可用的结果。临时网络错误或 HTTP 503 保留重试机会。新一轮重新判断能力。[降级和恢复测试](VALIDATION.md#工具循环入口与原生搜索降级)
- 用户明确要求搜索网页时，已适配的模型原生搜索优先。在当前模型无原生搜索或接口拒绝原生搜索的情况下，只要已配置博查 Key，客户端会先搜索，再把结果链接和摘要交给模型。模型接口拒绝函数工具时，客户端携带已有证据发出普通聊天请求。
- 人物资料卡可以使用本轮已读来源页及按姓名找到的补充资料页中的图片。客户端从正文提取图片链接和图注，并用正文中实际出现的图片核对页面声明的主图。展开图片可以查看来源网页。 [人物配图规则](F_06_image-gallery.md)
- 展开的搜索摘要或文末「搜索详情」按历史取证顺序显示编号，服务商已标注引用的来源排在前面。“读一下上一组第二个来源”按此编号取网址。只有一个历史来源时可以直接指代，有多个且用户未指明时提示选序号或给链接。
- 要求“先查证再生成”时，检索摘要和来源先交回主模型，由其根据证据给出创作参数。明确只要提示词时不提交媒体生成。

## 设计与实现

双端从同一轮的活动和来源快照组织搜索摘要，以首个调用 ID 保持折叠状态。每个原生搜索请求有独立的本地标识，服务商从零开始的步骤编号只在这个请求内复用。后续调用运行、停止或失败时，已确认的链接仍留在列表里，折叠行按可展开的去重链接计数。独立汇报前后的搜索分别计数。[计数回退复测](VALIDATION.md#连续搜索篇数回退)汇报、最终答复和搜索活动的存储格式不变。Android 与 iOS 都先恢复来源快照，再按顺序回放活动，避免晚到的答复覆盖先前记录。[Swift 展示逻辑](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/TurnProcess.swift) · [Kotlin 展示逻辑](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/TurnProcess.kt)

1. `ChatWebTurn` 解析本轮网络意图、显式链接与历史来源。旧消息只在活动记录中保存了已读网页时，也能恢复来源。两端分别见 [Swift 实现](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatWebTurn.swift)和 [Kotlin 实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ChatWebTurn.kt)。
2. 普通研究工具按能力提供 `web_search`、`web_fetch` 和 `find_in_page`。博查提供关键词检索，页面读取使用该轮允许访问的链接，输出正文片段供模型查证。[Swift 工具](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/WebResearch.swift) · [Android 工具](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/WebResearch.kt)
3. DeepSeek 原生搜索分支接收主模型给出的具体查询，将检索摘要与可核对的网址写成工具结果。同一批次同时提出查证和生成时，客户端延后创作，避免把检索前拟定的参数直接提交。[Swift 工具调度](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Agent/ToolRegistry.swift) · [Android 工具调度](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/agent/ToolRegistry.kt)
4. 两端网页读取器从正文收集最多 12 个 HTTPS 图片候选，解析相对地址，保留替代文字、标题或图注。导航、隐藏内容、显式小尺寸图片和 SVG 不参与候选。客户端直接读取的页面复用图片候选；搜索服务只回传阅读记录时，客户端至多补读两个已完成阅读的 HTTPS 来源，并限制同域重定向。[Swift 读取器](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/WebPageReader.swift) · [Android 读取器](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/WebPageReader.kt)

## 兼容、边界与遗留

- “不要搜索”仍可按要求读取用户提供的链接。“不要联网”会关闭本轮外部网页读取。重新读取某条历史来源时限定在所选页面。显式链接和来源的处理不依赖博查密钥。
- 检索活动对应真实调用。普通对话可能由模型发起搜索，也可能由客户端为人物资料卡补查来源。常规问题仍由模型按需发起工具，明确搜索的保底查询使用本轮问题，计入同一轮工具预算。博查的查询结果取决于服务响应和来源质量。未取得资料时应展示现有证据或失败状态。
- 真实服务的检索权限、来源可达性与网页内容会变化。下列自动化覆盖请求及结果衔接，真实服务验收需要单独记录。

工具预算用尽或循环结束后，若已取得工具回执，双端会保留原问题、呈现要求与回执，向最终回答请求标明工具阶段已结束。资料不足时需说明范围。启用生成式界面的轮次仍可生成组件。[真实多轮请求](VALIDATION.md#趋势分析的选卡与工具收尾)

## 验证依据

- Swift 的 `testResolvesVisibleSecondSourceAndScopesPageToolsWithoutSearchKey`、Android 的 `resolvesVisibleSecondSourceAndScopesPageToolsWithoutSearchKey` 检查来源顺序及无搜索密钥时按来源查证。[Swift 用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/ChatWebTurnTests.swift) · [Android 用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ChatWebTurnTest.kt)
- `testNativeSearchReturnsEvidenceBeforeExecutingCreation` / `nativeSearchReturnsEvidenceBeforeExecutingCreation` 检查查询、证据与生成器调用。[Swift 用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt)
- `testExplicitSearchPassesBochaEvidenceToModelsThatRejectTools` / `explicitSearchPassesBochaEvidenceToModelsThatRejectTools` 检查搜索顺序、博查摘要进入普通聊天请求，以及搜索来源随回复保存。[联网回退验证](VALIDATION.md#模型无原生联网时回退博查)
- 常规测试的环境和结果见[测试基线](VALIDATION.md#2026-12-01)。
- 网页图片的来源、相对路径、图注、过滤规则及相关性覆盖见[人物资料卡与来源页配图](VALIDATION.md#人物资料卡与来源页配图)。
