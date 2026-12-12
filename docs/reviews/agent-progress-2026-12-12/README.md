# 2026-12-12 主动汇报实测

以下录屏保留了本次调整之前的搜索展示。新版搜索摘要及展开对照见[搜索过程默认收起](../../features/VALIDATION.md#搜索过程默认收起)。

iOS 26.5 模拟器与 Android API 34 模拟器。隔离测试会话使用正式聊天页、发送方法、端内事件库和 DeepSeek Flash 服务。通过测试程序装配独立模型配置并调用发送，未覆盖从设置页手工建模和软键盘点击。下列画面只用于检查进展、正文和来源的展示。不同轮次的金价、时间和归因存在矛盾，Android 其中一轮检索到了 2024 年的网页，不能据此认定答案正确。

- [iOS 录屏](ios.mp4) 展示汇报和工具运行，[同轮结束画面](ios-sources.png) 补充录屏结束之后的完整答复及来源入口。
- [Android 录屏](android.mp4) 展示汇报、搜索和正文出现。[另一轮结束画面](android-sources.png) 展示自动滚动到结论及 74 个候选来源的入口。录屏这一轮有 92 个候选来源。
- 录屏只转码、缩放、降帧，无加速。测试配置、临时凭据通道均已移除。

## 同一组流式问题

中文使用“联网查证最近一周国际黄金价格的走势，再查美联储近期表态，交叉比对两者的时间并简要分析原因，限120字。”和“用一句话说早安。”英文使用 “Search the web for gold price moves over the past week, then check the latest Fed statements and compare the dates. Summarize the causes in 70 words.” 和 “Say good morning in one sentence.” 角色模式只问早安。

|平台与语言|查证时结束前的汇报数|工具活动数|库中候选来源数|简单问答汇报数|角色汇报数|
|---|---:|---:|---:|---:|---:|
|iOS 中文|1|8|28|0|0|
|iOS 英文|1|10|47|0|0|
|Android 中文|1|8|62|0|0|
|Android 英文|1|10|120|0|0|

12 次请求均完成。真实查证均只有一条计划，第二次汇报的顺序和去重另用可控事件测试。早期英文复测出现过 DSML 标签，修复后该组未再出现。

## 脱敏请求与返回

两端另跑中文查证，在测试构建中将外层协调请求的初始 stream 设置为 false，内层原生搜索保持流式。以下按实际编码请求保留模式、工具、消息角色，省略鉴权、正文和内部推理。厂商拒绝流式的自动降级分支另用请求测试覆盖。

|顺序|stream|工具|消息角色|返回摘要|
|---|---|---|---|---|
|1|false|use_native_web_search, report_progress|system, user|1 条计划和 2 个原生查证调用|
|2–3|true|deepseek_web_search|system, user|两次取得检索结果，工具仍运行时已读到计划|
|4|false|use_native_web_search, report_progress|system, user, assistant, tool, tool, tool|完成，iOS 9 条活动、24 个候选来源，Android 8 条活动、88 个候选来源|

另一次 Android 全流式复测触发了工具预算上限。最终请求工具为空，角色依次为 system、user、user，最后一项是标注为不可信资料的工具结果，未携带历史工具调用语法。回答完成，未出现 DSML 标记。
