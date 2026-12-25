# F_06 搜图、图卡与跨轮序号

首次按现状归档于 2026-12-01。

当前状态为双端直连路径已有实现。本档覆盖获取公开图片、展示消息图库和后续选图。上传图片的处理见 [F_07 视觉输入](F_07_visual-input.md)。

## 用户可见的行为

2026-12-15。若搜图表述出现在句中，客户端未提取出独立对象，原本会把整个问题提前发给搜图服务。现在两端先让模型决定是否调用 `search_images`。例如“为什么我在纸蝴蝶里能查网页，却搜不到图片？”可以只查[内置指南](F_18_app-guide.md)。明确指令“帮我找两张鸟的照片”仍先搜图。对于需要模型判断的句式，模型不支持工具调用时可改用明确指令。[验证记录](VALIDATION.md#纸蝴蝶内置使用指南)

- 搜图过程默认收起，按调用次数汇总，点击可看关键词和结果。搜图与网页搜索分开统计，图库的展示和跨轮选图序号保持原样。[搜索过程验证范围](VALIDATION.md#搜索过程默认收起)
- “找六张滕王阁的照片”返回可显示的候选图，最多六张。可以看缩略图、打开大图，并在有来源页时查看出处。图片在助手消息的图库中展示。
- 双端从图库的放大按钮进入大图预览弹层。预览沿用已选的图片，关闭后回到消息内图库。Android 模拟器用本地测试数据覆盖了弹层的打开与关闭。[双端界面验收](VALIDATION.md#android-共有界面与-ios-对照)
- 消息内图库和大图预览使用当前应用语言，已保存的图片标题、图注和出处保留原文。[图库语言验证](VALIDATION.md#图库语言与-readme-动图)
- “第六张有什么特点”与“只把第六张做成视频”按界面上实际看到的第六张选图。中间一轮只回答文字时仍可引用原图库。序号越界会提示重新选择。
- “找几张现有照片”和“画一张图”进入不同的执行分支。查找现有图片不会自动调用生图服务。
- 纯搜图拿到可展示的图片时由客户端直接展示。首次搜索失败时，主 Agent 会收到检索词、候选数量、可展示数量及失败说明，可以组合原文名、作品名或图片类型换词重试。补搜成功后，回复中的图片数量以客户端实际加载结果为准。每次实际搜索在同一条消息下保留独立活动。该轮已试过的词不会再次请求博查。
- 普通搜图按候选顺序逐张加载，找到足够的相关图片即停止。每张可加载的候选在本次搜索中最多做一次视觉分析，同时得到相关性和图注。无法确认的可加载图片只在已确认的图片不足时补位，明确不相关的图片会剔除。没有可用视觉模型时，找到足够的可加载图片即停止。[双端请求计数](VALIDATION.md#搜图提前停止与复用图注)
- 「找图并描述」和「找图并比较」会在这次视觉请求里提取问题所需的可见细节。图库与主 Agent 共用这次观察，换词补搜的结果也会附上已取得的观察。[双端请求计数](VALIDATION.md#搜图提前停止与复用图注)
- 直连 DeepSeek 时，可选支持视觉的 `deepseek-flash` 来生成搜图的相关性判断和图注。该类请求关闭思考。简短校验的输出上限为 160 token，带描述或比较要求时为 384 token。[真实服务联调](VALIDATION.md#博查与-deepseek-flash-真实搜图联调)
- 候选图全部无法下载或解码时，搜索活动提示「相关候选图片暂时无法加载」。可加载的图片均被视觉模型判为不相关时，提示「视觉校验未找到与搜索词相关的图片」。[双端回归](VALIDATION.md#搜图的图注与加载失败提示)
- 视觉模型返回可解析的图片描述时，图库显示图注。响应被截断或无法解析时，保留可展示的图片，省略该次图注。旧消息里保存的原始 JSON 对象或代码块也会从图注和模型的图片引用里省略。[双端回归](VALIDATION.md#搜图的图注与加载失败提示)
- 两端支持「把铃屋什造的图片展示出来」及「把刚才搜到的图展示出来」。后一句优先复用上一条助手回复的可加载网图，沿用图库顺序。没有可用图片时，从近期对话确定对象再搜图。对象无法确定时请用户补充名称。 [验证](VALIDATION.md#人物资料卡与搜图展示)
- “把铃屋什造的图片展示出来”会直接打开已核验的动画官网角色设定图，图库保留官网角色页和原图地址。启用生成式界面后，“铃屋什造是谁”及单主体介绍也可从同一来源配图，即使模型只回答了文字。已核验的来源仍需联网下载。若该图无法加载，显式单主体请求会提示加载失败。[两端官网图验证](VALIDATION.md#铃屋什造官网角色图)
- 允许联网搜图时，普通人物资料卡也会自动配图。客户端先查本轮已读网页，再通过博查找标题含人物姓名的资料页，最后尝试按姓名搜图。新版人物资料表中的可核对别名可用于检索。只展示实际下载并解码的图片，最多两张。人物预览按比例完整显示，资料卡在缺图时照常显示。 [人物资料卡](F_10_message-cards.md#人物资料卡) · [验证](VALIDATION.md#普通人物问答自动配图)

## 设计与实现

1. `ChatWebImage` 保存原图 URL、预览 URL、来源页、标题及可选视觉观察。搜图路径调用博查，过滤不合规或重复的地址，再检查候选能否显示。[图片模型](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatWebImage.swift) · [Swift 搜图工具](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Providers/WebResearch.swift) · [Android 搜图工具](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/WebResearch.kt)
2. 旧图卡解码器用于恢复历史序号。展示时图片集中放入消息图库，先排未被正文采用的图，再排原卡片引用；旧图卡本身展示可读文字。[Swift 图卡排序](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Models/ChatImageCards.swift) · [Android 展示顺序](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/markdown/MarkdownBlock.kt)
3. 客户端在回复完成时把实际展示顺序冻结成带消息 ID 和版本的图库清单。后续优先解析这份清单。缺少新字段的旧消息按原有渲染顺序重建引用列表，再结合本轮上传、显式“上一组”和指定序号做选择。问图及视频入口共用选中项。生成的本地图按 ID 查找，历史搜图按 URL 引用。[iOS 会话入口](../../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Android 直连入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/DirectTurnExecutor.kt)
4. 图片名称、文件名或图注可作为人物证据。没有图注时，标题和正文开头均能确认人物的页面可以使用正文中出现的站点主图。资料页搜索优先检查与人物同名的条目，最多补读四页。只有旧编码路径能解码为同一人物姓名时才重编码。[网页取图规则](F_05_web-research.md)

5. 两端打包同一份已核验人物图索引。仅按确切姓名或别名匹配单一主体，图在源站，加载后才写入图库。当前索引只收录铃屋什造。其余主体仍走现有检索流程。[已核验来源](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Resources/verified-portraits.json)

## 兼容、边界与遗留

Android 旧库升级时，回复详情中一条损坏的图片或来源记录不会使整条消息消失。列表中可独立解析的项目继续展示。[覆盖升级与图片回溯验证](VALIDATION.md#android-历史升级与图片回溯)

- 新的搜图请求需要博查密钥。候选全部无法显示、缺少搜索对象或联网被关闭时，本轮给出相应提示。网页来源的序号与图片位置各自在自己的列表中解析。
- 预览和创作的输入可达性不同。缩略图可加载时仍可能展示候选，视频生成会收到原图 URL。若原站失效或限制访问，生成可能取不到图。[iOS 加载器](../../PaperButterfly/Features/Chat/ChatImageGallery.swift) · [Android 加载器](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/markdown/ChatImageGallery.kt)
- 普通搜图的预览检查会写入 `ReferenceImage` 日志，使用 `purpose=display` 与生图参考图区分。同一候选的缩略图和原图共用 `trace`。除了 HTTP 状态、媒体类型、大文件与解码错误，也会记录预览未达到 40 像素短边要求的情况。[失败后回到主 Agent 的验证](VALIDATION.md#搜图展示失败后回到主-agent)
- 后续拟在手机上把用户选中且可下载的原图保存为本地素材，用于之后的问图与创作。原图下载失败时，需验证两端是否明确提示重新选图。[端内后续验收](F_11_mobile-agent.md#后续验收)

## 验证依据

- Swift 的 `testVisualQuestionsAndVideoUseTheSameDisplayedOrdinal` 与 Android 的 `visualQuestionsAndVideoUseTheSameDisplayedOrdinal` 核对问图、视频和越界处理。[Swift 路由用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/ChatTurnPlannerTests.swift) · [Android 路由用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ChatTurnPlannerTest.kt)
- Swift 的 `testImageCardsResolveOnlyCurrentImageIDsAndKeepVerifiedDescriptions` 和 Android 的 `imageCardsUseCurrentImageIdsAndVerifiedDescriptions` 覆盖批次内图卡引用及视觉描述。[Swift 用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt)
- 本次实际执行的环境和结果见[测试基线](VALIDATION.md#2026-12-01)。真实网站防盗链和厂商抓取同一参考图的效果需联调验证。

2026-12-01 阶段 A 为直连历史网图引入会话消息范围内的稳定候选标识。该标识来自来源消息与原图 URL，原图可用性仍取决于网络。两端使用同一份[排序与选图样例](../../contracts/v1/examples/gallery-selection.json)。[验证结果](VALIDATION.md#阶段-a-2026-12-01)
