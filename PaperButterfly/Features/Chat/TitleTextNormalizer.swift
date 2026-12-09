import PaperButterflyCore
import Foundation

/// 会话自动标题的提示与输出归一化，与 Android TitleTextNormalizer 对齐。
///
/// 模型有时会先输出能力声明（"需要说明，我没有联网能力…"）再给标题，
/// 或整段都是声明；归一化负责剥离声明并截断到标题长度。
enum TitleTextNormalizer {

    /// 与 Android ChatViewModel 对应的系统提示，确保双端行为一致。
    static var systemInstruction: String {
        AppLocalization.prompt("title.system", chinese: """
        根据用户的第一句话生成简洁的中文对话标题。
        只输出标题本身，不要引号、前缀、解释或 Markdown；长度不超过 18 个汉字或 30 个字符。
        不要说明你自身的能力限制，不要在回复中提及联网、实时数据或工具；直接根据问题主题给出标题。
        """)
    }

    private static let titlePrefixes = ["标题：", "标题:", "对话标题：", "对话标题:"]

    private static let disclaimerMarkers = [
        "没有联网", "无法联网", "联网能力", "实时数据", "实时信息", "我没有办法",
        "我无法", "不能访问", "无法访问", "知识截止", "截止日期", "无法提供实时",
        "不具实时", "无法获取最新"
    ]

    /// 归一化模型输出。返回空字符串表示整段都是能力声明，调用方应回退到首问前缀。
    static func normalize(_ value: String) -> String {
        var title = value
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "\n", with: " ")

        for prefix in titlePrefixes {
            if title.hasPrefix(prefix) {
                title.removeFirst(prefix.count)
                break
            }
        }

        title = title.trimmingCharacters(in: CharacterSet(charactersIn: " \"\u{201C}\u{201D}\u{2018}\u{2019}"))

        // 模型有时先输出能力声明再给标题；取声明后的分句。
        if title.count > 12 && looksLikeDisclaimer(title) {
            let separators = CharacterSet(charactersIn: "。！？!?.；;")
            let segments = title.components(separatedBy: separators)
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .filter { !$0.isEmpty }
            if let after = segments.first(where: { !looksLikeDisclaimer($0) }) {
                title = after
            }
        }
        if looksLikeDisclaimer(title) { return "" }
        return String(title.prefix(30))
    }

    static func looksLikeDisclaimer(_ text: String) -> Bool {
        disclaimerMarkers.contains { text.contains($0) }
    }
}
