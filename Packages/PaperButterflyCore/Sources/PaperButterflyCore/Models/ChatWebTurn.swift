import Foundation

public extension ChatResponseDetails {
    /// Matches the Sources panel, including its cited-first ordering. Direct page reads
    /// in older messages only have an entry in the activity timeline.
    var referenceSources: [ChatWebSource] {
        if !sources.isEmpty { return sources.filter(\.cited) + sources.filter { !$0.cited } }
        var seen = Set<URL>()
        return activityTimeline.compactMap { activity in
            guard activity.state == .completed, [.fetchPage, .readPage].contains(activity.kind),
                  let page = activity.page, seen.insert(page.url).inserted else { return nil }
            return page
        }
    }

    /// Only promote provider citations or reply links corroborated by this turn's tools.
    func citedSources(in reply: String) -> [ChatWebSource] {
        var seen = Set<String>()
        let readPages = activityTimeline.compactMap { activity -> ChatWebSource? in
            guard activity.state == .completed, activity.kind == .fetchPage || activity.kind == .readPage else { return nil }
            return activity.page
        }
        let recorded = (referenceSources + readPages).filter { seen.insert(sourceKey($0.url)).inserted }
        let byURL = Dictionary(uniqueKeysWithValues: recorded.map { (sourceKey($0.url), $0) })
        let explicit = WebPageReader.links(in: reply, limit: 64).compactMap { byURL[sourceKey($0)] }
        seen.removeAll()
        return (recorded.filter(\.cited) + explicit).filter { seen.insert(sourceKey($0.url)).inserted }
    }

    private func sourceKey(_ url: URL) -> String {
        var parts = URLComponents(url: url, resolvingAgainstBaseURL: false)
        parts?.fragment = nil
        return parts?.url?.absoluteString ?? url.absoluteString
    }
}

public struct ChatWebTurn {
    public let allowsNetwork: Bool
    public let allowsSearch: Bool
    public let requestsWebSearch: Bool
    public let sourceNotice: String?
    private let previousLinks: [URL]

    public init(question: String, latestSources: () -> ChatResponseDetails? = { nil }) {
        allowsNetwork = Self.allowsNetwork(question)
        let ordinals = Self.sourceReferences.matches(in: question, range: NSRange(question.startIndex..., in: question)).compactMap { match in
            let ordinal = (1..<match.numberOfRanges).compactMap { Range(match.range(at: $0), in: question) }.first
            return ordinal.flatMap { Self.sourceNumber(String(question[$0])) }
        }
        // A numbered link pasted in this message takes precedence over older replies.
        let hasOrdinalReference = !ordinals.isEmpty && (Self.matches(question, Self.previousMarker) || WebPageReader.links(in: question, limit: 1).isEmpty)
        let refersToHistory = hasOrdinalReference || Self.matches(question, Self.previousSource)
        allowsSearch = allowsNetwork && !refersToHistory && !Self.matches(question, Self.noSearch)
        requestsWebSearch = allowsSearch && Self.matches(question, Self.webSearchRequest)
        guard refersToHistory else {
            previousLinks = []
            sourceNotice = nil
            return
        }

        let sources = latestSources()?.referenceSources ?? []
        let selected = ordinals.isEmpty && sources.count == 1 ? [1] : ordinals
        var links: [URL] = []
        var notes: [String] = []
        for number in selected {
            guard number > 0, number <= sources.count,
                  let url = WebResearchSession.webURL(sources[number - 1].url.absoluteString) else {
                notes.append("上一组中没有可用的第 \(number) 个来源。")
                continue
            }
            if !links.contains(url) {
                links.append(url)
                notes.append("上一组第 \(number) 个来源：\(url.absoluteString)")
            }
        }
        if selected.isEmpty {
            notes.append(sources.isEmpty ? "未找到可供引用的历史来源，请用户提供链接。" : "上一组共有 \(sources.count) 个来源，请用户指定序号或链接。")
        }
        previousLinks = links
        sourceNotice = notes.joined(separator: "\n")
    }

    public func pageLinks(explicit: [URL]) -> [URL] {
        guard allowsNetwork else { return [] }
        var seen = Set<URL>()
        return Array((previousLinks + explicit).filter { seen.insert($0).inserted }.prefix(3))
    }

    public func isHistorical(_ url: URL) -> Bool { allowsNetwork && previousLinks.contains(url) }

    public static func allowsNetwork(_ question: String) -> Bool { !matches(question, noNetwork) }

    private static let sourceReferences = try! NSRegularExpression(
        pattern: #"第\s*([0-9]{1,3}|[一二两三四五六七八九十]{1,3})\s*(?:个|条|份|篇|项)?\s*(?:来源|链接|网页|文献|参考资料)|(?:来源|链接|网页|文献|参考资料)\s*[#＃]?\s*([0-9]{1,3})(?![0-9])|\b(first|second|third|[0-9]{1,3}(?:st|nd|rd|th))\s+(?:source|link|reference)\b"#,
        options: .caseInsensitive
    )
    private static let previousMarker = #"上次|上回|上轮|上一|刚才|之前|前面|方才|刚刚|那个|\b(?:last|previous|earlier|that)\b"#
    private static let previousSource = #"(?:上次|上回|上轮|前面|上一(?:轮|条|个)|刚才|之前|方才|刚刚|那个)(?:你|我)?(?:发给[我你]|给[我你]|提到|引用|找到|打开|读过|提供|给出|查到|发|给|看)?的?(?:那|这)?(?:个|条|篇)?(?:网页|链接|来源|文献)|\b(?:previous|last|earlier|that)\s+(?:source|link|webpage|reference)\b"#
    private static let noNetwork = #"(?:不要|不用|无需|不必|别|禁止|请勿|勿|不允许|不准|不)\s*(?:再|去|直接|主动|擅自)?\s*(?:联网|上网|使用网络|(?:打开|访问|抓取|读取|点开|浏览|点击)(?:[^，。；！?\n]{0,15}(?:链接|网页|网站|网址|URL)|\s*https?://))|(?:仅|只)(?:用|根据|基于)(?:现有|已有|本地|当前对话|对话中已有)(?:资料|材料|内容|信息|数据|记录)|\b(?:(?:do\s+not|don['’]t|never)\s+(?:go\s+online|use\s+(?:the\s+)?(?:web|internet)|(?:open|visit|fetch|browse|access|follow)\s+(?:https?://|(?:the|this|that|any|a|external|web|internet)\b))|(?:without|no)\s+(?:internet|network|web)\s+access|offline\s+only)\b"#
    private static let noSearch = #"(?:不要|不用|无需|不必|别|禁止|请勿|勿|不允许|不)\s*(?:再|去|重新)?\s*(?:(?:在网上|网上|上网|在线)\s*(?:搜|查|核实|检索)|搜(?:索|图|一下|一搜|下)|检索|找参考图|网搜)|\b(?:do\s+not|don['’]t|never)\s+(?:search\b|(?:look\s+up|check)\s+(?:online|(?:on\s+)?the\s+(?:web|internet))\b)"#
    private static let webSearchRequest = #"(?:^|[，。！？,!?\n])\s*(?:(?:你能不能|你能|你可以|能不能|能否|可以|能|请|帮我|麻烦|先)\s*)*(?:(?:联网|上网|在网上|网上|在线)\s*(?:帮我\s*)?(?:搜|查|核实|检索)|搜(?:索|一下|一搜|下)|检索)|\b(?:search|look\s+up|check)\s+(?:online|(?:on\s+)?the\s+(?:web|internet))\b"#

    private static func sourceNumber(_ value: String) -> Int? {
        let digits = value.prefix { $0.isASCII && $0.isNumber }
        if !digits.isEmpty { return Int(digits) }
        if let n = ["first": 1, "second": 2, "third": 3][value.lowercased()] { return n }
        let units: [Character: Int] = ["一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7, "八": 8, "九": 9]
        if let tens = value.firstIndex(of: "十") {
            return (value[..<tens].last.flatMap { units[$0] } ?? 1) * 10 + (value[value.index(after: tens)...].first.flatMap { units[$0] } ?? 0)
        }
        return value.first.flatMap { units[$0] }
    }

    private static func matches(_ question: String, _ pattern: String) -> Bool {
        question.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
