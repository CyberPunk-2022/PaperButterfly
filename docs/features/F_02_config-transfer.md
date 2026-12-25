# F_02 · 跨设备导入与导出配置

首次按现状归档于 2026-12-01。

**状态**　iOS、Android 已实现。协议兼容样例已有单元测试，执行记录见[本轮测试基线](VALIDATION.md#2026-12-01)。

## 用户场景

换手机或在 iPhone 和 Android 之间迁移时，用户从设置导出配置，通过剪贴板导入另一端。聊天服务商、模型以及可选的生图和视频配置都能随配置传递。

## 行为契约

- 纸蝴蝶导出标识为 `paperbutterfly-api-config`。这是首发标识，导入要求使用同一标识。仅含聊天配置时写 v1。包含创作模型或博查配置时写 v2。博查使用可选的 `bocha.apiKey`，也可以单独导入或导出。传输文本可以包含明文 API Key。会话消息、附件、角色档案及其模型绑定均保存在本机，当前配置格式仅覆盖 API 设置。[Swift 协议](../../Packages/PaperButterflyCore/Sources/PaperButterflyCore/Configuration/APIConfigTransfer.swift) · [Kotlin 协议](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/settings/ApiConfigTransfer.kt) · [角色档案](F_14_character-chat.md)
- 导入先解析与校验，再通过设置页预览并应用。无法识别的格式、较新版本或非法媒体接口会报错。服务商按名称匹配，其下模型按 `modelIdentifier` 匹配。仅更新或增添导入清单中的项。导入的聊天服务商空 Key 会清除其对应凭证。[iOS 导入入口](../../PaperButterfly/Features/Settings/SettingsView.swift) · [Android 预览与合并](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/settings/SettingsViewModel.kt)
- 双端从「设置 → 更多操作 → 从剪贴板导入配置」打开预览。预览按服务商与模型、创作模型和联网搜索分组，顶部可取消或确认，凭据原文不会显示。[双端界面验收](VALIDATION.md#android-共有界面与-ios-对照)
- 导入预览只展示是否新增或更新博查 Key。确认后，iOS 保存到钥匙串，Android 保存到加密存储。“多步查证”随即显示已配置。缺少 `bocha` 的旧文件保留设备原有的博查 Key。需移除 Key 时使用设置页的移除操作。[博查配置迁移验证](VALIDATION.md#博查配置迁移)

- 每个聊天模型可携带可选整数 `contextWindowTokens`。导出当前保存的实际设置。旧载荷未包含该字段时，合并保留同 ID 模型已有的窗口。首次导入没有窗口的模型时走本机的自动规则。格式仍使用 v1/v2。[模型窗口设置](F_01_provider-model-settings.md) · [往返验证](VALIDATION.md#厂商与多模型配置)
- 聊天模型的温度 `temperature` 和最大输出 token 数 `maximumOutputTokens` 为可选字段，双端都导出本机保存的值。导入时，有值就更新对应字段，缺失或为 null 则保留同名服务商下该模型的现有值。新模型缺少这些字段时沿用默认请求行为。[生成参数互导验证](VALIDATION.md#聊天模型生成参数互导)
- 应用语言是设备级偏好，只保存在本机。跨设备导入 API 配置时继续使用目标设备的语言选择。[应用语言](F_17_app-language.md)

## 实现与兼容

iOS 的 `SettingsConfigStore` 在 SwiftData、Keychain 和媒体偏好之间应用变更。服务商数据保存失败时会尝试恢复已变更的密钥。Android 在设置 ViewModel 中依次写入服务商、模型和 Key，已有协议往返测试，跨存储部分写入失败后的恢复仍需单独验证。[iOS 存储实现](../../PaperButterfly/Features/Settings/SettingsConfigStore.swift) · [Android 存储实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/settings/SettingsViewModel.kt)

Grok 按已有的 OpenAI 兼容服务商配置传输，沿用 v1/v2、按名称合并和模型设置规则。导入会保留文件中的 Base URL，包含旧官方地址 `https://api.x.ai/v1` 的配置也会显示 Grok 图标。[服务商预设](F_01_provider-model-settings.md) · [双向互导验证](VALIDATION.md#grok-官方预设)

## 验证与遗留

纸蝴蝶改名后，两端各用新标识的 v1 配置导入聊天服务，重新导出确认标识，再发出实际模型请求并重新读取数据库。[改名验证](VALIDATION.md#纸蝴蝶改名)

| 验收点 | 已有证据或复现方法 |
| --- | --- |
| 跨端 v1 格式与缺省值 | Swift 的 `testImportsAndroidV1WithOmittedDefaultsAndAndroidCapabilities` 和 `testExportsAndroidWireValuesAndChatOnlyVersion` 直接检查 Android 线格式与导出版本。[Swift 协议测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/APIConfigTransferTests.swift) |
| 生图与视频各自迁移 | Swift 的 `testImportsAndroidMediaOnlyUsingSeparateEndpointsAndKeys`、Android 的 `version 2 can import separate creation models without chat providers` 覆盖无聊天服务商的 v2 载荷。[Swift 测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/APIConfigTransferTests.swift) · [Android 测试](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/ApiConfigTransferTest.kt) |
| 真机互导 | 待记录。用测试密钥创建同名服务商和一个额外的本地模型，两端互导一次。分别检查预览、服务商匹配、额外模型保留、空密钥清除和重启后的结果。 |
