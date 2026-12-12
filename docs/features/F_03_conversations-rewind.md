# F_03 · 本地会话、标题与消息回溯

首次按现状归档于 2026-12-01。

**状态**　iOS、Android 已实现。已验证 Android 历史库覆盖升级和双端图片回溯，物理手机验收待记录。角色改写与删除已在双端模拟器读回数据库和文件核验。[回溯测试基线](VALIDATION.md#2026-12-01) · [角色改写与删除](VALIDATION.md#角色删除回复改写和单图气泡)

2026-12-12 更新。普通对话的本机恢复记录归属于原回复。重开后重试只使用本轮及之前的历史，完成或主动停止后清理记录。回溯、删除会话时随对应事件一起删除。[恢复规则](F_11_mobile-agent.md#工具调用中断与恢复) · [验证记录](VALIDATION.md#模型单次调用与工具循环恢复)

## 2026-12-12 本地历史

普通聊天的计划和进展归属于触发本轮的用户消息，保存在本机，标题生成仍只取首问。Android 升级到 Room v8 时迁移 v7 消息、任务和附件，沿用原有消息 ID。iOS 旧消息重置的范围没有扩大。[事件流与中断行为](F_11_mobile-agent.md#主动汇报与事件流) · [重开读回验证](VALIDATION.md#主动汇报与事件流)

## 用户场景

用户打开新对话、返回列表查找历史、修改标题或删除会话。想从旧问题重新提问时，可以选定一条消息回溯，将对应输入恢复到草稿并移除后续内容。

## 行为与实现

普通会话和[角色对话](F_14_character-chat.md)从两个底栏入口管理。角色历史由角色列表打开，角色编辑面板可删除角色和关联聊天，长按已完成的角色回复可改写单条消息。

| 起点 | 用户可观察的结果 |
| --- | --- |
| 新对话 | 进入输入页只创建临时草稿。直接返回列表不会新增记录。首次发送时会话随首轮消息一并保存，主动保存标题也会建立会话。发送后模型失败或被取消时仍能在列表找到该轮。 |
| 会话列表 | 管理本机会话、标题与关联模型。iOS 的列表从 SwiftData 读取，Android 由 Repository 向列表提供状态。删除会话时清理关联记录和本地附件目录。[iOS 列表](../../PaperButterfly/Features/Chat/ChatView.swift) · [Android 列表](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ConversationListViewModel.kt) |
| 回溯到用户消息 | 长按气泡后查看复制、选择文字和回溯。选择文字可用系统选择手柄截取原文。确认后先读取这条输入的全部图片。任一图片读取失败时提示用户，历史和当前草稿均保留。成功后把原文和图片恢复到草稿，删除目标消息及后续消息。[iOS 回溯执行](../../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Android 回溯执行](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatViewModel.kt) |
| 回溯到角色开场白 | 保留最新开场白。首条用户消息的文字和图片均可恢复时才移除后续问答，原输入回到草稿。仅有开场白时隐藏按钮。单独保存角色编辑不会回溯。[双端验证](VALIDATION.md#角色开场白更新与回溯) |
| 回溯到助手消息 | 已完成回复保留，删除后续内容。紧随其后的用户输入可恢复到草稿。失败、取消或待处理的助手占位从该条起删除。位于列表尾部的已完成回复无需回溯。生成进行中先停止。[iOS 消息操作](../../PaperButterfly/Features/Chat/ConversationView.swift) · [Android 消息操作](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatScreen.kt) |

普通对话列表支持本地搜索。对话标题、历史正文和卡片文字可以命中，点开正文或卡片命中结果会定位到对应消息。[聊天记录搜索](F_16_chat-search.md)

Android 的会话列表、聊天工具栏与标题编辑避让状态栏和屏幕切口。输入法弹出时，聊天输入框上移，底部标签暂时隐藏。[Android 导航宿主](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/navigation/AppNavHost.kt) · [标题编辑](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ConversationTitleSheet.kt)

Android 标题编辑采用与 iOS 相同的底部弹层、标题输入分组及顶部操作。iOS 使用系统长按预览，Android 在消息菜单展开时轻微放大气泡，并遵循系统动效设置。[双端界面验收](VALIDATION.md#android-共有界面与-ios-对照)

Android 当前使用 Room 8，历史库经显式迁移升级。4→5 增加角色档案与会话关联，5→6 把旧角色会话已有的对话模型和视觉辅助模型写入角色档案，6→7 增加可选的角色行为准则和发展大纲。7→8 在同一事务内将消息转成事件，核对条数、标识、会话归属、类型和时间后才删除旧表。[Room 迁移实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/data/database/AppDatabase.kt) · [升级前数据库样例](../../android/app/src/androidTest/assets/pre-api36-room-v3.sql)

## 双端差异

两端均在首轮普通聊天回复完成后，调用当前模型异步生成标题，使用相同的系统提示和输出归一化规则（剥离前缀标签、检测并跳过能力声明、截到 30 字符）。模型整段输出都是能力声明时，回退到首问前 20 字符。角色对话不触发自动生成。两端均支持手动命名。iOS 的部分直接处理路径（如创作回复和图片搜索回复）取首问前 20 字符作为快速兜底，不经 LLM 生成。Android 在 `insertTurn` 事务中同样先写入前 20 字兜底，LLM 结果异步覆盖。回溯修改当前会话历史，原先的后续消息会被移除。[iOS 标题实现](../../PaperButterfly/Features/Chat/ChatSessionController.swift) · [Android 标题实现](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/ui/chat/ChatViewModel.kt) · [Android 归一化](../../android/app/src/main/java/com/xhyyxl/paperbutterfly/domain/TitleTextNormalizer.kt)

## 验证与遗留

- Android 14 和 16 模拟器均通过旧库回归和键盘验收。在 Android 16 横屏切口场景中，返回按钮已移至安全区域。标题编辑、历史行和待查视频入口均可访问。[生成式界面构建升级验证](VALIDATION.md#生成式界面里程碑-0)
- iOS 直接调用聊天控制器，Android 从角色页调用 ViewModel，覆盖缺图时拒绝回溯、图片可读时恢复草稿。两端均在数据库变更成功后清理已删除轮次的附件和本地生成文件。[覆盖升级与图片回溯验证](VALIDATION.md#android-历史升级与图片回溯)
- 真机验收待记录。新建含两轮问答的会话，第二轮附图。回溯到第一轮已完成回复，确认第二轮文字和图片回到草稿，重新发送后重启 App 核对历史。另用测试会话检查取消回复的回溯和整会话删除。

- 新建空对话的双端返回与首轮落库见[空白新对话与 Anthropic 组件回复](VALIDATION.md#空白新对话与-anthropic-组件回复)。
