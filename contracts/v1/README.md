# 移动 Agent v1 图库契约

Swift 和 Kotlin 共用 `GalleryManifest` 和 `SelectedRef` 描述一轮回复中图片的展示顺序和用户选中的素材。两端在本地保存图库清单，供后续追问和媒体生成使用。字段定义见 [JSON Schema](protocol.schema.json)，实现范围见[手机端 Agent 特性档案](../../docs/features/F_11_mobile-agent.md)。

- `GalleryManifest` 以来源消息 ID 和正整数版本标识一次冻结的展示顺序。数组允许同一素材重复出现。位置从 1 开始。已保存的相同顺序保留原版本，顺序或成员改变后递增版本。
- `SelectedRef` 必须同时匹配清单的消息、版本、位置与素材 ID。跨对象关系由解码后的业务代码校验。
- 上传图和生成图保留既有 UUID（小写）。历史网图的候选 ID 为 `web-` 加 SHA-256 小写十六进制，输入是 UTF-8 的“来源消息标识 + LF + 已保存的 ASCII 原图 URL”。UUID 消息标识使用小写。该摘要用于识别候选，原图字节仍依赖远端 URL。

[共享样例](examples/gallery-selection.json) 中，第 2 个搜索结果被两张卡片采用，成为展示位置 6 和 7。Swift 和 Kotlin 测试分别从真实的图卡排序开始，校验序号、恢复保存的清单，并对比发送给视频步骤的参考图。示例网址用于离线测试。

## 生成式回复分片

[共享分片样例](examples/generative-reply-stream.json) 用 `textDelta` 追加模型文本，用 `draftInvalidated` 清掉当前尝试。传输层保留未闭合标记。聊天界面只在整张卡片的围栏闭合且程序通过校验后显示组件，等待期间继续展示围栏外的正文。提交时识别 `openui-lang` 围栏、保留普通 Markdown 和围栏内的示例，并按原顺序给出正文与界面块。残缺围栏的 `closed` 为 `false`。Swift 直接验证增量收包，Kotlin 验证当前整段回复的参考消费者。

iOS 保存 `contentSchemaVersion` 和有序 `blocks`。每块含 `kind`、`payload` 和 `fallbackText`。`markdown` 保留正文，`openui` 保存卡片 ID、来源消息、修订、目录版本和程序。消息同时提交可读的 `text` 快照，用于模型上下文、复制与版本回退。[模型候选样例](examples/generative-model-cases.json)

## 历史协议样例

同一份 Schema 和样例中保留了旧版自建 Gateway 提案的创建请求、接单回执、运行事件、快照和错误。这条部署路线已取消。上述消息仅供复现既有协议测试，手机 App 直接调用用户配置的服务。[当前架构](../../docs/MOBILE_AGENT_DESIGN.md)

从项目根目录执行 `python3 contracts/v1/test_contract.py` 可校验历史样例和其中的图库字段（需要 Python 的 jsonschema 包）。两端实际选图路径的验证命令见[验证记录](../../docs/features/VALIDATION.md)。
