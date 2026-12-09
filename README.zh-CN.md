<p align="center">
  <img src="Tools/PaperButterflyIcon.svg" width="96" height="96" alt="纸蝴蝶应用图标">
</p>

# 纸蝴蝶 · PaperButterfly

**接自己的模型 API。在普通聊天里操作图表和表单，也能创建有专属设定和模型的角色。**

[下载 Android APK](https://github.com/CyberPunk-2022/PaperButterfly/releases/latest) · [iOS 从源码构建](#从源码构建) · [English](README.md)

- **生成式界面**：普通聊天可以把回答变成图表和表单。表单提交后，填写的值回到对话，模型可以接着回答。这项功能可在设置中开启。
- **自定义角色**：给角色写设定、故事背景和开场白，也能为它单独选模型。角色聊天使用 Markdown。
- **自带 API**：可接 OpenAI 或 Anthropic 格式的服务，无需部署纸蝴蝶服务端。可用模型、内容规则和费用由接入的服务决定。

<p align="center">
  <img src="docs/reviews/evidence/OPENUI_SIDE_BY_SIDE_DEMO_2026-12-09.gif" width="704" alt="两段 iPhone 整屏实录，左侧展示咖啡销量，右侧展示黄金高低点彩色标签、月均价走势和来源">
</p>

两段都是 iPhone 整屏实录。左侧从示例销量生成趋势和横向排行。右侧由模型联网查询 2026 年 6–11 月黄金月均价，用彩色标签展示区间高点、低点和涨跌幅，随后绘制走势、列出各月价格及来源。价格单位为美元/金衡盎司。[世界银行 9 月刊](https://thedocs.worldbank.org/en/doc/74e8be41ceb20fa0da750cda2f6b9e4e-0050012026/related/CMO-Pink-Sheet-September-2026.pdf#page=2) · [12 月刊](https://thedocs.worldbank.org/en/doc/74e8be41ceb20fa0da750cda2f6b9e4e-0050012026/related/CMO-Pink-Sheet-December-2026.pdf#page=2)

[单独观看咖啡销量](docs/reviews/evidence/OPENUI_COFFEE_FESTIVAL_DEMO_2026-12-09.gif) · [单独观看黄金走势](docs/reviews/evidence/OPENUI_GOLD_PRICE_DEMO_2026-12-09.gif)

## 快速开始

Android 用户可以从 [GitHub Releases](https://github.com/CyberPunk-2022/PaperButterfly/releases) 或 [GitCode 项目发行版](https://gitcode.com/CyberPunk-2022/PaperButterfly) 下载签名 APK。iOS 用户可以[从源码构建](#从源码构建)并安装到设备。iOS 需要 iOS 18 或更新版本，Android 需要 Android 8.0（API 26）或更新版本。

1. 打开 **设置 → 添加服务商**，选一个预设或使用自定义 Base URL，填写服务商提供的 API Key。
2. 点 **测试连接并获取模型**，从列表选择聊天模型。服务商未开放模型列表时，可以手动填入模型 ID。
3. 返回 **对话**，点 **新对话**。一个服务商可保存多个模型，普通会话也可以切换主模型。

自定义 Base URL 可选择 OpenAI Chat Completions 或 Anthropic Messages 格式，请按服务商要求选择。内置预设包括 DeepSeek、火山方舟、智谱 GLM、阿里云百炼、百度智能云千帆、OpenAI 和 Anthropic。预设提供接入地址，实际可用模型和调用权限取决于服务商及其账号。自定义地址可用于手机能访问的兼容服务，包括局域网中的服务。[服务商与模型设置](docs/features/F_01_provider-model-settings.md)

日常聊天配置一个聊天模型即可。使用搜索、看图和创作功能时，可以在设置里继续添加所需服务。

| 想做什么 | 从哪里开始 |
| --- | --- |
| 和自定义角色聊天 | 打开底栏 **角色**，点右上角 **新增角色**，填写设定和开场白，选择角色的对话模型。 |
| 查资料、搜图片 | 网页查证可使用已适配的模型原生搜索。在 **设置 → 多步查证** 填入博查 API Key 可使用博查网页搜索和搜图。 |
| 就一张照片提问 | 在 **模型管理** 标记支持图片的模型。主模型只接收文字时，可在对话里选择视觉辅助模型。 |
| 生成图片或视频 | 在 **设置 → 创作模型** 分别配置生图和视频的接口、模型及凭证。 |
| 让回答带图表和控件 | 打开 **设置 → 实验功能 → 生成式界面**，在普通对话中提出比较、分析或练习题。 |

**第一次试生成式界面：** 开启 **设置 → 实验功能 → 生成式界面**，在普通对话发一句：「不用联网。用柱状图比较甲店 44 元、乙店 23 元，再用一句话说相差多少。」

## 主要功能

| 能力 | 在纸蝴蝶里可以做什么 |
| --- | --- |
| **对话与历史** | 流式阅读回复，停止或重试生成，复制内容，把对话回溯到较早的消息。会话与消息保存在设备上。 [会话](docs/features/F_03_conversations-rewind.md) · [流式回复与上下文](docs/features/F_04_streaming-context.md) |
| **自定义角色** | 为角色设置头像、聊天背景和专用模型，在聊天右上角继续编辑。长按角色已完成的回复可改写，删除角色时会一并清理其本地聊天。 [角色对话](docs/features/F_14_character-chat.md) |
| **搜索与来源** | 搜网页、阅读指定链接并追问原文。回复可展示引用与检索详情。搜图结果按界面顺序保存，可以接着问「第六张有什么特点」。 [网页查证](docs/features/F_05_web-research.md) · [图片图库](docs/features/F_06_image-gallery.md) |
| **视觉与创作** | 拍照或选图后提问，生成图片、指定参考图或生成视频。已保存厂商任务 ID 的视频可在重开会话后继续查询。 [视觉理解](docs/features/F_07_visual-input.md) · [图片生成](docs/features/F_08_image-generation.md) · [视频生成](docs/features/F_09_video-generation.md) |
| **互动回答** | 阅读 Markdown、代码与表格，按需开启 OpenUI 图表、表单和互动棋盘。在对话中练习中国象棋局面、逐着复盘和悔棋。 [生成式界面](docs/features/F_10_message-cards.md) · [中国象棋](docs/features/F_12_xiangqi.md) |
| **配置迁移** | 在 iOS 与 Android 之间导入或导出 API 配置，包括服务商、模型和可选的工具配置。 [配置导入与导出](docs/features/F_02_config-transfer.md) |

具体能力的测试、设备和真实服务覆盖见[验证记录](docs/features/VALIDATION.md)。更多画面见[双端生成式分析](docs/reviews/evidence/OPENUI_UPSTREAM_GOLD_2026-12-03.webp)、[互动象棋](docs/reviews/evidence/XIANGQI_DOUBLE_ROOK_IPHONE_2026-12-03.webp)和[双端启动页](docs/reviews/evidence/LAUNCH_SCREEN_2026-12-04.webp)。

## 数据与服务

- **本机存储。** 会话、消息和角色档案保存在 iOS 的 SwiftData 或 Android 的 Room 中，持久化附件存放在应用私有目录。API Key 存在 iOS 钥匙串或由 Android Keystore 保护的加密存储中。
- **直连服务。** 本轮需要的文本、图片、链接或生成参数会发给配置的服务，使用范围取决于具体功能。角色设定、故事背景、开场白及选填的行为准则和发展大纲随角色请求发给其对话模型。使用额度、费用和数据处理遵循服务商的规则。再次引用历史网图时，能否读取也取决于原始来源。
- **配置导出。** 导出仅迁移 API 配置，可能包含明文密钥。请按凭证管理导出内容。 [配置传输范围](docs/features/F_02_config-transfer.md)

## 从源码构建

iOS 和 Android 都用 Node.js 生成随 App 打包的共享 OpenUI 资源。安装 **Node.js 20.19.4 或更新版本**后，在项目根目录安装依赖。

```bash
OPENUI_TELEMETRY_DISABLED=1 npm ci
```

### iOS

在 macOS 上准备支持 Swift 6 的完整 Xcode、目标设备或模拟器所需的 iOS 平台，以及 XcodeGen。在项目根目录执行以下命令，然后在 Xcode 中选中 `PaperButterfly` scheme 和目标设备，运行 App。

```bash
xcodegen generate
open PaperButterfly.xcodeproj
```

在命令行构建已安装的 iPhone 17 模拟器目标，也可以换成 Xcode 中已有的设备名称。

```bash
xcodebuild -project PaperButterfly.xcodeproj \
  -scheme PaperButterfly \
  -destination 'platform=iOS Simulator,name=iPhone 17,OS=latest' \
  build
```

真机和归档使用 Apple Developer Team。可以在本机的 `Configs/LocalSigning.xcconfig` 中填写 `DEVELOPMENT_TEAM = <Team ID>`，以便重新生成工程时读取。归档时在 Xcode 中选中通用 iOS 设备，使用 **Product → Archive**。若命令行当前指向 Command Line Tools，可为构建命令设置 `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer`。

### Android

准备 **JDK 17 或更新版本**，并在 Android SDK Manager 安装 SDK Platform 36、Build Tools 36.0.0、NDK 27.1.12297006 和 CMake 3.22.1。项目的 Gradle Wrapper 固定为 8.14.3。可以用 Android Studio 打开 `android/`，也可以在仓库根目录运行下面的命令。

```bash
cd android
./gradlew :app:assembleDebug
```

调试 APK 位于 `android/app/build/outputs/apk/debug/app-debug.apk`。连接启用 USB 调试的设备或启动模拟器后，可以在 `android/` 下运行 `./gradlew :app:installDebug`。

### 测试

在项目根目录运行与本次改动相关的检查。

```bash
npm run typecheck
npm test
swift test --package-path Packages/PaperButterflyCore
./android/gradlew -p android :app:testDebugUnitTest
```

iOS 应用测试可从 Xcode 的 **Product → Test** 运行。涉及模型、工具调用或历史恢复的改动，请在 PR 中说明单测、构建、设备和真实服务各自覆盖了哪些路径。[设备与真实服务验证](docs/features/VALIDATION.md) · [项目协作说明](AGENTS.md)

## 架构与目录

一次典型的创作对话可以从「搜六张建筑照片」开始。App 把当时显示的图库顺序写入会话。用户下一轮问「第六张的屋顶有什么特点」时，App 按保存的顺序找到对应图像并调用视觉模型。继续说「只用这张做视频」时，创作步骤可以引用同一素材，并在厂商返回任务 ID 后保存查询凭据。[端内 Agent 与素材生命周期](docs/MOBILE_AGENT_DESIGN.md)

| 目录 | 职责 |
| --- | --- |
| [`PaperButterfly/`](PaperButterfly/) | SwiftUI iOS 客户端，包含聊天、设置、持久化和原生卡片。 |
| [`android/`](android/) | Kotlin 和 Jetpack Compose Android 客户端。 |
| [`Packages/PaperButterflyCore/`](Packages/PaperButterflyCore/) | Swift 领域模型、Provider 接口与独立测试。 |
| [`GenerativeUI/`](GenerativeUI/) | 两端共用的 OpenUI 目录、JavaScriptCore 求值和历史文本解码。 |
| [`contracts/`](contracts/) | 供两端使用的协议、样例和 OpenUI 组件规格。 |
| [`docs/features/`](docs/features/) | 按功能维护的行为契约、代码入口、验收与遗留项。 |

应用图标的矢量源文件为 [`Tools/PaperButterflyIcon.svg`](Tools/PaperButterflyIcon.svg)。在 macOS 上运行 `swift Tools/generate_app_icon.swift` 可重新生成 iOS 图标位图。

## 发布计划

Android 在 **GitHub Releases 和 GitCode Releases** 分发同一份签名 APK 和更新说明。App 已接入两仓的更新检查和下载。用户也可以打开「设置 → 应用版本 → 检查更新」，在 Android 系统界面确认安装。 [Android 更新与发版附件](docs/features/F_15_android-app-updates.md)

GitHub Actions 在 PR 和主分支推送时检查 iOS、Android 和 OpenUI。正式标签会构建待签名的 Android APK，维护者在发布 Mac 上签名，再发布到双仓。[CI 与双仓发布步骤](docs/RELEASING.md)

产品开发优先处理长对话的上下文、搜索图片到继续创作时的素材复用，以及断网或重启后的任务状态。[产品与开发计划](docs/PRODUCT_PLAN.md)

## 参与社区

欢迎用中文或英文提交 Issue 和 PR。一个能复现的问题、一个实际使用场景，或一项小的改进，都是参与项目的起点。

| 你想参与什么 | 怎样贡献 |
| --- | --- |
| **反馈问题** | 在仓库 Issue 中写明 App 版本、iOS 或 Android 版本、设备、复现步骤、预期和实际结果。模型相关问题附上服务商、模型 ID 和经过脱敏的错误。 |
| **提出功能建议** | 描述你在手机上想完成的任务、现有路径卡在哪里，以及怎样的结果算解决。建议从一个具体对话或操作开始。 |
| **适配模型、工具或卡片** | 给出接口格式、可复用样例和适用范围。改动共享行为时核对双端入口，并用对应的功能档案记录实现和证据。 |
| **贡献文档、翻译或无障碍改进** | 欢迎补充不同系统和设备上的构建步骤、配置示例、读屏体验及可复现的验证结果。 |

较大的行为变更可以先开 Issue 对齐场景。提交 PR 或合并请求时，请说明改动、影响平台和验证结果。上传日志或截图前，移除 API Key、私有服务地址和个人会话内容。[贡献与验收约定](AGENTS.md) · [特性档案模板](docs/features/TEMPLATE.md)

## 许可证

纸蝴蝶的原创代码采用 [MIT 许可证](LICENSE)。第三方代码和资源适用各自的许可。[OpenUI 上游许可](contracts/openui/upstream/LICENSE) · [服务商图标许可](docs/third-party/lobe-icons-LICENSE.txt)
