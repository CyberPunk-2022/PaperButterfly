# F_05 联网检索与来源追问

首次按现状归档于 2026-12-01。

当前状态为双端直连路径已有实现。本档覆盖网页搜索、正文查证和继续追问来源。图片候选与图库顺序见 [F_06 搜图与图库](F_06_image-gallery.md)。

## 用户可见的行为

- 用户可以让模型查找网页、阅读自己给的链接、在已读正文中查词，并在回复中查看检索活动和来源。
- 连网回复开始显示正文前，「执行过程」自动展开预览，真实搜索、阅读和查找记录按收到的顺序进入，预览显示最近三条。正文出现后自动收起，手动展开可看本轮记录。减少动效时，已收到的活动直接显示。
- 回复展示完成后，正文前显示第一条关键来源，其余最多两条已引用链接在末尾依序显示。关键来源使用服务商提供的引用，或在回复中明确出现且与本轮搜索或已完成阅读记录相符的网址。其他候选和关键词在「搜索详情」内查看。重开历史会话或减少动效时，来源直接显示。[来源入场验证](VALIDATION.md#搜索来源逐条入场)
- 用户明确要求搜索网页时，已适配的模型原生搜索优先。在当前模型无原生搜索或接口拒绝原生搜索的情况下，只要已配置博查 Key，客户端会先搜索，再把结果链接和摘要交给模型。模型接口拒绝函数工具时，客户端携带已有证据发出普通聊天请求。
- 人物资料卡可以使用本轮已读来源页及按姓名找到的补充资料页中的图片。客户端从正文提取图片链接和图注，并用正文中实际出现的图片核对页面声明的主图。展开图片可以查看来源网页。 [人物配图规则](F_06_image-gallery.md)
- 「搜索详情」按历史取证顺序显示编号，服务商已标注引用的来源排在前面。“读一下上一组第二个来源”按此编号取网址。只有一个历史来源时可以直接指代，有多个且用户未指明时提示选序号或给链接。
- 要求“先查证再生成”时，检索摘要和来源先交回主模型，由其根据证据给出创作参数。明确只要提示词时不提交媒体生成。

## 设计与实现

1. `ChatWebTurn` 解析本轮网络意图、显式链接与历史来源。旧消息只在活动记录中保存了已读网页时，也能恢复来源。两端分别见 [Swift 实现](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatWebTurn.swift)和 [Kotlin 实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ChatWebTurn.kt)。
2. 普通研究工具按能力提供 `web_search`、`web_fetch` 和 `find_in_page`。博查提供关键词检索，页面读取使用该轮允许访问的链接，输出正文片段供模型查证。[Swift 工具](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/WebResearch.swift) · [Android 工具](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/WebResearch.kt)
3. DeepSeek 原生搜索分支接收主模型给出的具体查询，将检索摘要与可核对的网址写成工具结果。同一批次同时提出查证和生成时，客户端延后创作，避免把检索前拟定的参数直接提交。[Swift Provider](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/OpenAICompatible/OpenAICompatibleProvider.swift) · [Android Provider](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/OpenAICompatibleProvider.kt)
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
