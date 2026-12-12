import Foundation

/// A presentation-only section. The first call stays the anchor as more results arrive.
public struct SearchProcess {
    public let activities: [ChatActivity]
    public let queries: [String]
    public let pages: [ChatWebSource]
    /// Only a complete, unambiguous match can replace the numbered sources below the reply.
    public let includesSourceIndex: Bool
    public var isImageSearch: Bool { activities.first?.kind == .imageSearch }
    public var isRunning: Bool { activities.contains { $0.state == .running } }

    init(_ activities: [ChatActivity], snapshot: ChatResponseDetails? = nil) {
        self.activities = activities
        var seenQueries = Set<String>()
        queries = (activities.flatMap(\.queries) + (snapshot?.searchQueries ?? []))
            .filter { !$0.isEmpty && seenQueries.insert($0).inserted }
        let completed = activities.filter { $0.state == .completed }
        // Prefer the title from the actual read. A second read or a fragment isn't another page.
        func key(_ source: ChatWebSource) -> Substring { source.url.absoluteString.prefix { $0 != "#" } }
        let sources = snapshot?.referenceSources ?? []
        // Keep earlier summary-only hits while another call runs or fails. A requested
        // URL alone isn't a result. Completed calls and explicit citations still count.
        let unresolved = Set(activities.filter { $0.state != .completed }.flatMap {
            ($0.results + [$0.page].compactMap { $0 }).map(key)
        })
        let confirmed = sources.filter { $0.cited || !unresolved.contains(key($0)) }
        let candidates = completed.compactMap(\.page) + completed.flatMap(\.results) + confirmed
        var seen = Set<Substring>()
        let unique = candidates.filter { seen.insert(key($0)).inserted }
        includesSourceIndex = !sources.isEmpty && sources.count == unique.count && Set(sources.map(key)) == seen
        if includesSourceIndex {
            let byURL = Dictionary(uniqueKeysWithValues: unique.map { (key($0), $0) })
            pages = sources.map { $0.cited ? $0 : byURL[key($0)] ?? $0 }
        } else {
            pages = unique
        }
    }

    public var title: String {
        if !isImageSearch && !pages.isEmpty {
            return AppLocalization.text("找到 \(pages.count) 篇网页", pages.count == 1 ? "Found 1 page" : "Found \(pages.count) pages")
        }
        if isRunning { return AppLocalization.text(isImageSearch ? "正在搜索图片…" : "正在搜索网页…") }
        switch activities.last?.state {
        case .failed: return AppLocalization.text("搜索失败")
        case .stopped: return AppLocalization.text("搜索已停止")
        case .unconfirmed: return AppLocalization.text("结果未确认")
        default:
            if isImageSearch {
                let count = activities.count
                return AppLocalization.text("搜图 \(count) 次", count == 1 ? "1 image search" : "\(count) image searches")
            }
            return AppLocalization.text("未找到网页")
        }
    }
}

public enum TurnProcessRow: Identifiable {
    case commentary(UUID, String)
    case search(SearchProcess)
    case activity(ChatActivity)

    public var id: String {
        switch self {
        case .commentary(let id, _): "message:" + id.uuidString
        case .search(let group): "search:" + (group.activities.first?.id ?? "summary")
        case .activity(let activity): "activity:" + activity.id
        }
    }
}

public extension TurnView {
    /// Group only adjacent searches. A visible report must keep its position between calls.
    func processRows(details: ChatResponseDetails?) -> [TurnProcessRow] {
        let events = processEvents
        let hasReports = events.contains { $0.kind == .agentMessage }
        let activities = hasReports ? events.compactMap(\.visibleActivity) : details?.visibleActivities ?? events.compactMap(\.visibleActivity)
        let webCount = activities.filter(\.isWeb).count
        guard hasReports || webCount > 0 || details?.usedWebSearch == true else { return [] }
        var rows: [TurnProcessRow] = []
        var pending: [ChatActivity] = []
        func flush() {
            guard !pending.isEmpty else { return }
            // Summary-only providers can omit result URLs on individual calls.
            let useSnapshot = pending.first?.kind != .imageSearch && pending.count == webCount
            rows.append(.search(SearchProcess(pending, snapshot: useSnapshot ? details : nil)))
            pending.removeAll()
        }
        func append(_ activity: ChatActivity) {
            if !activity.isWeb {
                flush()
                rows.append(.activity(activity))
                return
            }
            if let first = pending.first, (first.kind == .imageSearch) != (activity.kind == .imageSearch) {
                flush()
            }
            pending.append(activity)
        }
        if hasReports {
            for event in events {
                if case .agentMessage(let message) = event.payload {
                    flush()
                    rows.append(.commentary(event.id, message.text))
                } else if let activity = event.visibleActivity {
                    append(activity)
                }
            }
        } else {
            activities.forEach(append)
        }
        flush()
        if webCount == 0, let details, details.usedWebSearch, !details.searchQueries.isEmpty || !details.sources.isEmpty {
            rows.append(.search(SearchProcess([], snapshot: details)))
        }
        return rows
    }
}
