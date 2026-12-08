# F_01 · 服务商、模型与凭证设置

首次按现状归档于 2026-12-01。

**状态**　iOS、Android 已实现。配置重构和上下文窗口的执行证据见[厂商与多模型配置](VALIDATION.md#厂商与多模型配置)。

## 用户场景

用户从设置添加服务商，为一个账户填写一次 API Key，并在同一表单中勾选多个聊天模型。普通会话在聊天工具栏切换模型。角色的对话模型和视觉辅助模型在「编辑角色」中绑定。需要接入代理、内网或其他服务时，可以直接输入自定义 Base URL。[角色模型的选择与兼容规则](F_14_character-chat.md)

## 行为与代码入口

| 用户操作 | 已实现的行为 |
| --- | --- |
| 选择 Base URL | 火山引擎方舟、DeepSeek、智谱 GLM、阿里云百炼、百度智能云千帆、OpenAI、Anthropic 和自定义在同一组。选预设填写地址和可用的缺省名称，并声明服务商格式（Anthropic 预设为 `anthropic`，其余为 OpenAI 兼容）。识别已有配置的常见官方地址并显示对应图标。 |
| 添加模型 | 测试连接后按名称或模型 ID 搜索，勾选多个模型，一次保存。模型列表不可用时可逐条输入 ID。已保存的模型可在模型管理中改名、修改视觉能力、设为默认或删除。重新勾选列表中的已有 ID 不会新增重复记录。 |
| 配置上下文窗口 | 支持读取模型列表中的正整数 `context_window` 或 `context_length`。选择模型时带入探测结果。已有模型的已填值可在「模型管理 → 编辑模型 → 上下文窗口」修改。缺失值可手填，留空采用已知窗口或 16,384 tokens 的通用输入+输出预算。[上下文请求预算](F_04_streaming-context.md) |
| 测试连接 | 设置页向模型服务请求 `GET {Base URL}/models`。OpenAI 兼容格式用 `Authorization: Bearer`；`anthropic` 格式改用 Anthropic Models API 的 `x-api-key` + `anthropic-version`，可解析 Anthropic 的 `{"data":[{"id":...}]}`。只要模型列表接口有权限且格式可解析，即可勾选。方舟明确标记不支持 Chat Completions 的条目不出现在这份聊天模型列表。对话权限需另行调用验证。失败时显示 HTTP 状态码与服务端 `error.message`；响应不是 JSON 时附响应片段。 |
| 保存或替换密钥 | 聊天服务商以 ID 关联独立凭证。iOS 使用 Keychain，Android 使用由 Keystore 主密钥保护的加密偏好存储。媒体配置分别保存图片和视频凭证，并检查与端点的绑定。[iOS 凭证](../../PaperButterfly/Security/KeychainCredentialStore.swift) · [Android 凭证](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/security/ApiKeyStore.kt) · [iOS 媒体配置](../../PaperButterfly/App/AppContainer.swift) · [Android 设置](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/settings/SettingsViewModel.kt) |

两端复用已有服务商 ID 和模型档案。新增多个模型时保留已配置模型的 ID、默认选择和配置。第一个模型建立时选为默认。编辑服务商切换到新来源（协议、主机或端口）时，已保存的 Key 不用于测试新地址，保存时使用新填写的 Key 或清除旧 Key。上下文窗口在 iOS SwiftData 中是可选字段，Android 在 Room 3→4 迁移时为模型档案加入对应可空列。导出随模型携带字段。[iOS 服务商编辑](../../PaperButterfly/Features/Settings/ProviderEditorView.swift) · [Android 服务商编辑](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/settings/ProviderEditViewModel.kt) · [配置传输](F_02_config-transfer.md)

阿里云百炼预设使用北京地域的 DashScope 公共接入地址。可根据 API Key 所属地域填写相应地址，也可填写百炼控制台给出的业务空间专属地址。百度智能云预设使用千帆 v2 推理 API。[百炼 Base URL](https://help.aliyun.com/zh/model-studio/base-url) · [千帆接入文档](https://cloud.baidu.com/doc/qianfan-docs/s/Fm9l6ocai)

Anthropic 的预设是 `https://api.anthropic.com/v1`，并把服务商格式声明为 `anthropic`（以往保存为 OpenAI 兼容的官方地址继续按主机名兼容）。列模型使用 Anthropic Models API 的 `x-api-key` + `anthropic-version`，因此选择 Anthropic 预设后改成第三方 Anthropic 兼容 Base URL 也能取到模型；对话仍通过官方 OpenAI SDK 兼容端点（Bearer）运行。图标取自 LobeHub Icons 的静态 PNG 2.13.0，按浅色和深色模式打包。[Anthropic 协议兼容说明](https://platform.claude.com/docs/en/cli-sdks-libraries/libraries/openai-sdk) · [图标许可](../third-party/lobe-icons-LICENSE.txt)

Android 设置列表与编辑页避让屏幕切口。编辑页在自身窗口内处理系统栏和输入法遮挡，表单内容可以继续滚动。[Android 导航与编辑窗口](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/navigation/AppNavHost.kt) · [界面回归](VALIDATION.md#生成式界面里程碑-0)

双端设置首页按「服务商与模型」「多步查证」「图片」「创作模型」等项目分组。Android 的服务商与模型编辑使用底部弹层，预设地址与远程模型列表各有独立选择页。Android 的应用更新入口位于设置底部。[双端界面验收](VALIDATION.md#android-共有界面与-ios-对照) · [Android 应用更新](F_15_android-app-updates.md)

## 验证与遗留

- `testResolvesRegisteredFactory`、`testRejectsUnregisteredFactory` 和 `testResolvesAnthropicFormatToTheAnthropicAdapter` 检查已注册、未注册类型与 Anthropic 格式的解析结果。[Swift 单元测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/ProviderRegistryTests.swift)
- `testAnthropicFormatUsesNativeModelsAuthenticationAndParsesModels`、`testOfficialAnthropicHostKeepsNativeModelsAuthenticationForLegacyProviders`、`testOpenAICompatibleFormatKeepsBearerAuthentication` 和两条错误提示用例覆盖模型列表的格式鉴权与真实失败原因。[Swift 请求测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/OpenAICompatibleProviderTests.swift) · [Android 请求测试](../../android/app/src/test/java/com/xhyyxl/paperbutterfly/OpenAICompatibleProviderTest.kt)
- `testImageAndVideoUseSeparateEndpointsAndCredentials` 在模拟请求中断言两种创作使用各自端点和凭证。[媒体请求测试](../../Packages/PaperButterflyCore/Tests/PaperButterflyCoreTests/MediaGenerationTests.swift)
- 2026-12-02 验证覆盖模型列表元数据、手动窗口如何改变实际发出的聊天请求，以及旧库迁移和重新读取。[厂商与多模型配置](VALIDATION.md#厂商与多模型配置)
- 真机凭证持久化、智谱、OpenAI、Anthropic、百炼和千帆真实账号的发现与聊天验收待记录。Anthropic 目前只有官方地址可确认真实服务；第三方 Anthropic 兼容端点仍需真实账号补验。
