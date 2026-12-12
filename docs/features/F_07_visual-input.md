# F_07 图片附件与视觉理解

首次按现状归档于 2026-12-01。

当前状态为双端直连路径已有实现。本档覆盖从相册选图或拍照发送、视觉模型选择、历史图片分析及复用。

## 用户可见的行为

- 在输入区添加相册图片或拍照，发送后图片随这条消息保存，可继续围绕它提问。[iOS 入口](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 入口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatScreen.kt)
- 单张本地图片使用固定大小的缩略图。只发送这张图片时，气泡宽度随缩略图和内边距收紧。
- 主模型支持视觉时，选中的图片直接进入其视觉输入。主模型为纯文本时，客户端先用视觉辅助模型观察图片，再让主模型结合观察结果回答，并显示分析阶段。
- 已分析的附件可用于后续提问。新问题需要补看细节或用户明确要求重新看图时，可对选定图片重新分析。

## 设计与实现

1. 附件带自己的 ID，本地文件随会话和消息管理。存储与向模型传输各自处理图片。请求时按需准备适合上传的图像，便于历史消息继续引用同一附件。[iOS 文件存储](../../PaperButterfly/Features/Chat/ImageAttachmentStore.swift) · [Android 文件存储](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ImageAttachmentStore.kt)
2. `ImageUnderstandingPipeline` 先计算当前和被引用的历史附件，只为需要的图片准备视觉输入。带图历史很长时，选中附件所在的消息标为本轮需要保留。普通文字追问不会让所有旧图重复进入模型请求。[Swift 管线](../../PaperButterfly/Features/Chat/ImageUnderstandingPipeline.swift) · [Android 管线](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/ImageUnderstandingPipeline.kt)
3. 纯文本模式优先使用适用的基础观察。`VisionFollowUpPlanner` 结合历史分析和新问题选择复用或补看。来源图片、模型及分析记录关联在附件上，后续可以区分已观察到的内容和需要重新核对的细节。[Swift 追问决策](../../PaperButterfly/Features/Chat/VisionFollowUpPlanner.swift) · [Android 追问决策](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/VisionFollowUpPlanner.kt)

## 兼容、边界与遗留

iOS 应用数据容器路径变化后，聊天预览、历史视觉输入、创作参考图和回溯统一从当前附件目录解析旧上传。文件缺失时两端都保留待回溯的历史并提示用户。[覆盖升级与图片回溯验证](VALIDATION.md#android-历史升级与图片回溯)

- 对纯文本模型，选定图片缺乏可用观察、又没有可用视觉辅助模型时，提示配置视觉助手。明确要求重新分析依赖原文件和具备视觉能力的模型。
- “用我上传的图片做视频”可以直接把素材交给媒体生成器。当任务没有问及图片内容时，视频参考图无需先生成文字观察。网络图片的搜索来源和展示顺序见 [F_06 搜图与图库](F_06_image-gallery.md)。
- 相机可用性、系统权限、不同尺寸原片的传输，以及真实视觉模型的回答质量，需要分别记录设备和模型档案。

## 验证依据

- Android 的 `keepsOnlyCurrentAndExplicitlyReferencedImagesForVision` 核对本轮附件及明确引用的旧图，`testPrepareMessagesWithoutVisionCapabilities` 检查纯文本主模型获得视觉助手的描述、附件分析被保存以及普通追问不重复分析。[Android 管线用例](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ImageUnderstandingPipelineTest.kt)
- Swift 的 `testContextTrimmingKeepsAnExplicitlyReferencedImageTurn` 验证预算裁剪保留指定图片所在轮次。覆盖范围是核心请求组装。拍照到实际推理还需要 App 级验证。[Swift 请求用例](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift)
- 单张图片气泡已有双端布局回归，确认缩略图使用 88 pt 或 88 dp。[单图气泡验证](VALIDATION.md#角色删除回复改写和单图气泡)
- 本次实际执行的环境和结果见[测试基线](VALIDATION.md#2026-12-01)。
