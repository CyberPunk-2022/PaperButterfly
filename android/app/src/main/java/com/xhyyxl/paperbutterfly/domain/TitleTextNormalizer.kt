package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
/**
 * 会话自动标题的提示与输出归一化，与 iOS ChatSessionController.generateInitialTitle 对齐。
 *
 * 模型有时会先输出能力声明（"需要说明，我没有联网能力…"）再给标题，
 * 或整段都是声明；归一化负责剥离声明并截断到标题长度。
 */
object TitleTextNormalizer {

    /**
     * 与 iOS ChatSessionController 对应的系统提示，确保双端行为一致。
     */
    val SYSTEM_INSTRUCTION: String
        get() = AppLocalization.prompt("title.system") {
            "根据用户的第一句话生成简洁的中文对话标题。\n" +
                "只输出标题本身，不要引号、前缀、解释或 Markdown；长度不超过 18 个汉字或 30 个字符。\n" +
                "不要说明你自身的能力限制，不要在回复中提及联网、实时数据或工具；直接根据问题主题给出标题。"
        }

    private val TITLE_PREFIXES = listOf("标题：", "标题:", "对话标题：", "对话标题:")

    private val DISCLAIMER_MARKERS = listOf(
        "没有联网", "无法联网", "联网能力", "实时数据", "实时信息", "我没有办法",
        "我无法", "不能访问", "无法访问", "知识截止", "截止日期", "无法提供实时",
        "不具实时", "无法获取最新"
    )

    /**
     * 归一化模型输出。返回空字符串表示整段都是能力声明，调用方应回退到首问前缀。
     */
    fun normalize(value: String): String {
        var title = value.trim().replace("\n", " ")
        for (prefix in TITLE_PREFIXES) {
            if (title.startsWith(prefix)) {
                title = title.removePrefix(prefix)
                break
            }
        }
        title = title.trim(' ', '"', '“', '”', '‘', '’')

        if (title.length > 12 && looksLikeDisclaimer(title)) {
            val segments = title.split('。', '！', '？', '!', '?', '.', '；', ';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            val after = segments.firstOrNull { !looksLikeDisclaimer(it) }
            if (after != null) title = after
        }
        if (looksLikeDisclaimer(title)) return ""
        return title.take(30)
    }

    fun looksLikeDisclaimer(text: String): Boolean =
        DISCLAIMER_MARKERS.any { text.contains(it) }
}
