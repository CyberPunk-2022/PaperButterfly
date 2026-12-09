<p align="center">
  <img src="Tools/PaperButterflyIcon.svg" width="96" height="96" alt="PaperButterfly app icon">
</p>

# PaperButterfly

**Bring your own model API. Get interactive charts and forms in regular chats, or create characters with their own stories and models.**

[Download Android APK](https://github.com/CyberPunk-2022/PaperButterfly/releases/latest) · [Build for iOS](#build-from-source) · [简体中文](README.zh-CN.md)

- **Generative UI:** Turn replies into interactive charts and forms in regular chats. Submit a form to send its values back to the conversation. Enable this feature in Settings.
- **Custom characters:** Set a persona, story background, opening line, and model for each character. Character chats use Markdown.
- **Bring your own API:** Connect a service that uses the OpenAI or Anthropic API format. No PaperButterfly server to deploy. Model access, content rules, and pricing depend on your provider.

<p align="center">
  <img src="docs/reviews/evidence/OPENUI_SIDE_BY_SIDE_DEMO_EN_2026-12-09.gif" width="704" alt="Two full-screen iPhone recordings, with coffee sales on the left and colored gold price badges, a line chart, and sources on the right">
</p>

Both full-screen iPhone recordings show English prompts and live replies. The coffee demo creates a sales trend and horizontal ranking from sample figures. In the gold demo, the model looks up World Bank monthly prices from June to November 2026. Colored badges show the high, low, and overall change above the chart. Monthly prices in US dollars per troy ounce and sources follow. [World Bank September report](https://thedocs.worldbank.org/en/doc/74e8be41ceb20fa0da750cda2f6b9e4e-0050012026/related/CMO-Pink-Sheet-September-2026.pdf#page=2) · [December report](https://thedocs.worldbank.org/en/doc/74e8be41ceb20fa0da750cda2f6b9e4e-0050012026/related/CMO-Pink-Sheet-December-2026.pdf#page=2)

[Watch the coffee dashboard on its own](docs/reviews/evidence/OPENUI_COFFEE_FESTIVAL_DEMO_EN_2026-12-09.gif) · [Watch the gold chart on its own](docs/reviews/evidence/OPENUI_GOLD_PRICE_DEMO_EN_2026-12-09.gif)

## Quick start

Download the signed Android APK from [GitHub Releases](https://github.com/CyberPunk-2022/PaperButterfly/releases) or the [GitCode project](https://gitcode.com/CyberPunk-2022/PaperButterfly). For iOS, [build from source](#build-from-source) and install the app on a device. The minimum versions are iOS 18 and Android 8.0 (API 26). The app interface currently uses Simplified Chinese. The steps below include the labels to look for.

1. Open **Settings → Add provider** (**设置 → 添加服务商**). Choose a preset or enter a custom Base URL, then supply the API key issued by your provider.
2. Tap **Test connection and fetch models** (**测试连接并获取模型**) and select a chat model. If your provider does not expose a model list, enter the model ID manually.
3. Go to **Chats** (**对话**) and start a conversation. You can save multiple models under one provider and switch the primary model in a regular chat.

For custom Base URLs, choose OpenAI Chat Completions or Anthropic Messages to match your provider. Presets are available for DeepSeek, Volcengine Ark, Zhipu GLM, Alibaba Cloud Model Studio (Bailian), Baidu AI Cloud Qianfan, OpenAI, and Anthropic. Presets supply endpoint details. The models and features available depend on your provider and account. Custom endpoints can point to compatible services on your local network if your phone can reach them. [Provider and model settings](docs/features/F_01_provider-model-settings.md)

One chat model is enough to get started. You can configure additional services as needed.

| What you want to do | Where to start |
| --- | --- |
| Chat with a custom character | Open **Characters** (**角色**) in the bottom bar and tap **Add character** (**新增角色**) in the top right. Set the persona and opening line, then pick a chat model. |
| Research the web or find images | Use a supported model's native search for web research. Enter a Bocha API key in **Settings → Multi-step research** (**设置 → 多步查证**) to use Bocha web and image search. |
| Ask about a photo | Mark an image-capable model in **Model management** (**模型管理**). If your primary model takes text inputs, select a vision assistant in the conversation. |
| Generate images or video | Configure separate endpoints, models, and credentials in **Settings → Media generation models** (**设置 → 创作模型**). |
| Get interactive answers | Turn on **Settings → Experimental features → Generative UI** (**设置 → 实验功能 → 生成式界面**) and ask for a comparison, analysis, or exercise in a regular chat. |

**Try a chart:** Enable **Settings → Experimental features → Generative UI** (**设置 → 实验功能 → 生成式界面**) and send this in a regular chat: “Without using the web, compare Store A at 44 yuan and Store B at 23 yuan in a bar chart. Then tell me the difference in one sentence.”

## Features

| Capability | What you can do |
| --- | --- |
| **Chat and history** | Read streaming replies, stop or retry generation, copy content, and rewind a conversation to an earlier message. Chats and messages are stored on the device. [Conversations](docs/features/F_03_conversations-rewind.md) · [Streaming and context](docs/features/F_04_streaming-context.md) |
| **Custom characters** | Give each character a portrait, chat background, and its own model. Open the editor from the top right of the chat. Long-press a completed reply to edit it, or delete a character and its local chat history from the editor. [Character chats](docs/features/F_14_character-chat.md) |
| **Search and sources** | Search the web, read a linked page, and ask follow-up questions about a source. Replies can show citations and search details. Image results retain their display order so a follow-up like “What stands out about the sixth image?” can refer to the right result. [Web research](docs/features/F_05_web-research.md) · [Image gallery](docs/features/F_06_image-gallery.md) |
| **Vision and media generation** | Ask about a photo or attachment, generate an image with an optional reference, or generate a video. Reopen a conversation to check a video job whose provider task ID was saved. [Vision](docs/features/F_07_visual-input.md) · [Image generation](docs/features/F_08_image-generation.md) · [Video generation](docs/features/F_09_video-generation.md) |
| **Interactive answers** | Read Markdown, code, and tables, and enable OpenUI charts, forms, and interactive boards when useful. Practice Xiangqi positions, review moves one at a time, and undo moves in chat. [Generative UI](docs/features/F_10_message-cards.md) · [Xiangqi](docs/features/F_12_xiangqi.md) |
| **Configuration transfer** | Import or export API configuration between iOS and Android, including providers, models, and optional tool settings. [Configuration transfer](docs/features/F_02_config-transfer.md) |

The [validation log](docs/features/VALIDATION.md) records test, device, and live-service coverage for individual features. See also [generative analysis on both platforms](docs/reviews/evidence/OPENUI_UPSTREAM_GOLD_2026-12-03.webp), [interactive Xiangqi](docs/reviews/evidence/XIANGQI_DOUBLE_ROOK_IPHONE_2026-12-03.webp), and [launch screens on both platforms](docs/reviews/evidence/LAUNCH_SCREEN_2026-12-04.webp).

## Data and services

- **On-device storage.** Conversations, messages, and character profiles use SwiftData on iOS and Room on Android. Persisted attachments live in app-private storage. API keys use the iOS Keychain or encrypted storage protected by the Android Keystore.
- **Direct service connections.** The app sends the text, images, links, or generation parameters needed for a request to the configured services. Character chats send the persona, story background, opening line, and any behavior guidelines or story outline to the selected chat model. Quotas, charges, and data handling are governed by the provider. Referencing a previously found web image can require access to its original source.
- **Configuration export.** Exports transfer API settings only and may include plaintext keys. Treat exported settings as credentials. [Configuration scope](docs/features/F_02_config-transfer.md)

## Build from source

Both apps use Node.js to generate shared OpenUI assets during the build. Install **Node.js 20.19.4 or later** and run this once at the repository root.

```bash
OPENUI_TELEMETRY_DISABLED=1 npm ci
```

### iOS

On macOS, install full Xcode with Swift 6 support, an iOS platform that matches your target device or simulator, and XcodeGen. Run these commands at the repository root. Select the `PaperButterfly` scheme and a target device in Xcode, then run the app.

```bash
xcodegen generate
open PaperButterfly.xcodeproj
```

To build from the command line for an installed iPhone 17 simulator, run the command below. You can substitute a simulator available in your Xcode installation.

```bash
xcodebuild -project PaperButterfly.xcodeproj \
  -scheme PaperButterfly \
  -destination 'platform=iOS Simulator,name=iPhone 17,OS=latest' \
  build
```

Select an Apple Developer team for device builds and archives. You can set `DEVELOPMENT_TEAM = <Team ID>` in the local `Configs/LocalSigning.xcconfig` so project regeneration picks up your team. To archive in Xcode, select a generic iOS device and choose **Product → Archive**. If your command-line tools are selected instead of full Xcode, set `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer` for the command.

### Android

Install **JDK 17 or later**. In Android SDK Manager, install SDK Platform 36, Build Tools 36.0.0, NDK 27.1.12297006, and CMake 3.22.1. The project uses the Gradle 8.14.3 Wrapper. Open `android/` in Android Studio or run the following from the repository root.

```bash
cd android
./gradlew :app:assembleDebug
```

The debug APK is written to `android/app/build/outputs/apk/debug/app-debug.apk`. Connect a device with USB debugging enabled or start an emulator, then run `./gradlew :app:installDebug` from `android/` to install it.

### Tests

Run the checks relevant to your change from the repository root.

```bash
npm run typecheck
npm test
swift test --package-path Packages/PaperButterflyCore
./android/gradlew -p android :app:testDebugUnitTest
```

Run iOS app tests in Xcode with **Product → Test**. For changes involving models, tool calls, or history restoration, record which paths you covered with unit tests, builds, device checks, and live services. [Device and live-service validation](docs/features/VALIDATION.md) · [Project collaboration notes](AGENTS.md)

## Architecture and repository layout

A conversation might start with “Find six photos of this building.” The phone saves the image results in the order shown. If you then ask about the roof in the sixth photo, the app resolves the selection and sends that image to the vision model. A request to make a video from the same image can reuse that selection. The phone saves the provider's task ID so it can check the job again later. [On-device agent and media lifecycle](docs/MOBILE_AGENT_DESIGN.md)

| Directory | What lives there |
| --- | --- |
| [`PaperButterfly/`](PaperButterfly/) | The SwiftUI iOS client, including chat, settings, persistence, and native cards. |
| [`android/`](android/) | The Kotlin and Jetpack Compose Android client. |
| [`Packages/PaperButterflyCore/`](Packages/PaperButterflyCore/) | Swift domain models, provider interfaces, and standalone tests. |
| [`GenerativeUI/`](GenerativeUI/) | Shared OpenUI catalogs, JavaScriptCore evaluation, and history-to-text decoding. |
| [`contracts/`](contracts/) | Shared protocols, examples, and OpenUI component specifications. |
| [`docs/features/`](docs/features/) | Feature behavior, implementation entry points, validation, and open items. |

The app icon source is [`Tools/PaperButterflyIcon.svg`](Tools/PaperButterflyIcon.svg). On macOS, run `swift Tools/generate_app_icon.swift` to regenerate the iOS icon bitmaps.

## Release plans

Android releases use **GitHub Releases and GitCode Releases**, with the same signed APK and release notes on both platforms. The app checks both repositories and can download a newer APK for confirmation in the Android installer. To check manually, open **Settings → App version → Check for updates** (**设置 → 应用版本 → 检查更新**). [Android updates and release assets](docs/features/F_15_android-app-updates.md)

GitHub Actions checks iOS, Android, and OpenUI on pull requests and pushes to the main branch. A stable tag builds an unsigned APK for the maintainer to sign on the release Mac and deliver to both repositories. [CI and release guide (Chinese)](docs/RELEASING.md)

Product priorities include context handling in long conversations, reusing images between search and creation, and recovering task state after a network interruption or restart. [Product and development plan](docs/PRODUCT_PLAN.md)

## Community and contributions

Issues and pull requests are welcome in Chinese or English. A reproducible bug, a real mobile workflow, or a small improvement is a good place to start.

| Ways to contribute | How to get started |
| --- | --- |
| **Report a bug** | Open an issue with the app version, OS version, device, steps to reproduce, and expected and actual behavior. For a model issue, include the provider, model ID, and a redacted error. |
| **Propose a feature** | Describe what you want to accomplish on your phone, where the current workflow gets stuck, and what a successful outcome looks like. A concrete conversation or action is a good starting point. |
| **Add a model, tool, or card** | Share the interface format, a reusable example, and the supported use cases. When changing shared behavior, check both clients and record the implementation and validation in the feature record. |
| **Improve docs, translations, or accessibility** | Build notes from another device or OS, setup examples, screen reader feedback, and reproducible validation results are welcome. |

For larger behavior changes, start an issue to agree on the use case. In a pull request or merge request, describe the change, affected platforms, and validation. Remove API keys, private service addresses, and personal conversations from logs and screenshots before sharing. [Collaboration and validation notes](AGENTS.md) · [Feature record template](docs/features/TEMPLATE.md)

## License

PaperButterfly's original code is available under the [MIT License](LICENSE). Bundled third-party code and assets are covered by their respective licenses. [Upstream OpenUI license](contracts/openui/upstream/LICENSE) · [Provider icon license](docs/third-party/lobe-icons-LICENSE.txt)
