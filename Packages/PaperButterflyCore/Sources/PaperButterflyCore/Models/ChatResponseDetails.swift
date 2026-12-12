import Foundation

public struct ChatWebSource: Codable, Sendable, Equatable, Identifiable {
    public let url: URL
    public var title: String?
    public var cited: Bool

    public var id: URL { url }

    public init?(url: String, title: String?, cited: Bool = false) {
        guard let link = URL(string: url),
              ["http", "https"].contains(link.scheme?.lowercased() ?? ""),
              link.host?.isEmpty == false else { return nil }
        self.url = link
        self.title = title
        self.cited = cited
    }
}

public enum ChatWebSearchPhase: Sendable, Equatable {
    case started(id: String)
    case finished(id: String)
    case summary
}

public struct ChatWebSearchUpdate: Sendable, Equatable {
    public let phase: ChatWebSearchPhase
    public let queries: [String]
    public let sources: [ChatWebSource]
    public let activities: [ChatActivity]
}

public struct ChatActivity: Codable, Sendable, Equatable, Identifiable {
    public enum Kind: String, Codable, Sendable {
        case thinking, search, imageSearch, readPage, findInPage, web, image, fetchPage, contextTrim, research, createImage, createVideo
    }

    public enum State: String, Codable, Sendable {
        case running, completed, failed, stopped, unconfirmed

        public var label: String {
            switch self {
            case .running: "进行中"
            case .completed: "已完成"
            case .failed: "失败"
            case .stopped: "已停止"
            case .unconfirmed: "结果未确认"
            }
        }
    }

    public let id: String
    public var kind: Kind
    public var state: State
    public var text: String = ""
    public var queries: [String] = []
    public var page: ChatWebSource?
    public var results: [ChatWebSource] = []
    public var errorCode: String?
    var step: Int?
    var callOrder: Int?

    public static func search(id: String, query: String) -> Self {
        Self(id: id, kind: .search, state: .running, queries: [query])
    }

    public var title: String {
        switch kind {
        case .thinking: "思考"
        case .search: "搜索网页"
        case .imageSearch: "搜索图片"
        case .readPage: "阅读网页"
        case .fetchPage: "读取网页"
        case .contextTrim: "已自动精简上下文"
        case .research: "多步查证"
        case .findInPage: "页内查找"
        case .web: "联网操作"
        case .image: text
        case .createImage: "生成图片"
        case .createVideo: "生成视频"
        }
    }

    public var isWeb: Bool { kind != .thinking && ![.image, .createImage, .createVideo, .contextTrim, .research].contains(kind) }
    public var isClientActivity: Bool { [.image, .fetchPage, .contextTrim, .createImage, .createVideo].contains(kind) }

    public var displayState: String {
        kind == .fetchPage && state == .completed ? "读取成功" : state.label
    }

    public var preview: String? {
        if let query = queries.first { return query }
        if kind == .contextTrim { return text }
        if kind == .fetchPage { return page?.title ?? page?.url.absoluteString }
        if !text.isEmpty, [.findInPage, .createImage, .createVideo].contains(kind) { return text }
        return page?.title ?? page?.url.host
    }

    public var hasDetails: Bool {
        kind == .thinking || !queries.isEmpty || page != nil || !results.isEmpty || errorCode != nil
    }
}

public struct ChatResponseDetails: Codable, Sendable, Equatable {
    // Replies written before the activity timeline stored reasoning as one string.
    public var reasoning = ""
    public var webSearchEnabled = false
    public private(set) var usedWebSearch = false
    public private(set) var searchQueries: [String] = []
    public private(set) var sources: [ChatWebSource] = []
    private var webImages: [ChatWebImage]?
    private var imageComparison: Bool?
    private var activities: [ChatActivity]?
    private var createdMedia: [CreatedMedia]?
    public var videoTask: SubmittedVideoTask?
    public var galleryManifest: GalleryManifest?
    /// 本轮执行进度记录。进程被杀后从此字段恢复执行位置。旧消息无此字段时为 nil。
    public var executionRecord: TurnExecutionRecord?

    public var displayImages: [ChatWebImage] { webImages ?? [] }
    public var media: [CreatedMedia] { createdMedia ?? [] }
    public var displayImagesSideBySide: Bool { imageComparison == true }
    public var activityTimeline: [ChatActivity] { activities ?? [] }

    /// Save only reference metadata alongside the answer. Activities and assets have their own events.
    public var referenceSnapshot: ChatResponseDetails? {
        guard usedWebSearch || displayImagesSideBySide else { return nil }
        var snapshot = ChatResponseDetails()
        snapshot.usedWebSearch = usedWebSearch
        snapshot.searchQueries = searchQueries
        snapshot.sources = sources
        snapshot.imageComparison = imageComparison
        return snapshot
    }

    public var visibleActivities: [ChatActivity] {
        var rows = activityTimeline.filter { $0.kind != .thinking }
        // Old clients opened create:image before reference lookup and copied its error onto both rows.
        if let index = rows.firstIndex(where: { $0.id == "create:image" && $0.kind == .createImage && $0.state == .failed }),
           let reason = rows[index].errorCode, Self.legacyReferenceErrors.contains(reason),
           !media.contains(where: { $0.kind == .image }),
           rows.dropFirst(index + 1).contains(where: {
               $0.kind == .imageSearch && $0.id.hasPrefix("creation-reference:") && $0.state == .failed && $0.errorCode == reason
           }) {
            rows.remove(at: index)
        }
        return rows
    }
    private static let legacyReferenceErrors: Set<String> = [
        "没有找到可核对且能读取的参考图。", "参考图搜索没有返回图片。",
        "搜索结果中没有可核对角色名称或别名的参考图。", "找到了参考图，但未能读取图片内容。"
    ]
    public var runningWebActivity: ChatActivity? { activities?.last { $0.isWeb && $0.state == .running } }
    public var hasSavedDetails: Bool {
        webSearchEnabled || usedWebSearch || !reasoning.isEmpty || !activityTimeline.isEmpty || !displayImages.isEmpty || !media.isEmpty || videoTask != nil
    }

    public var activitySummary: String? {
        let searches = activityTimeline.count { $0.kind == .search }
            + activityTimeline.filter { $0.kind == .imageSearch }.reduce(0) { $0 + max(1, $1.queries.count) }
        let reads = activityTimeline.count { $0.kind == .readPage }
        let fetches = activityTimeline.count { $0.kind == .fetchPage }
        let finds = activityTimeline.count { $0.kind == .findInPage }
        let other = activityTimeline.count { $0.kind == .web }
        let images = activityTimeline.contains { $0.kind == .image }
        let trimmed = activityTimeline.contains { $0.kind == .contextTrim }
        let summary = [
            trimmed ? AppLocalization.text("已自动精简上下文") : nil,
            activityTimeline.contains { $0.kind == .research } ? AppLocalization.text("查证受限") : nil,
            searches > 0 ? AppLocalization.text("搜索 \(searches) 次", "Searches: \(searches)") : nil,
            reads > 0 ? AppLocalization.text("阅读网页 \(reads) 次", "Pages read: \(reads)") : nil,
            fetches > 0 ? AppLocalization.text("读取网页 \(fetches) 次", "Pages fetched: \(fetches)") : nil,
            finds > 0 ? AppLocalization.text("页内查找 \(finds) 次", "Page matches: \(finds)") : nil,
            other > 0 ? AppLocalization.text("联网操作 \(other) 次", "Web actions: \(other)") : nil,
            visibleActivities.contains { $0.kind == .createImage } ? AppLocalization.text("生成图片") : nil,
            activityTimeline.contains { $0.kind == .createVideo } ? AppLocalization.text("生成视频") : nil,
            images ? AppLocalization.text("图片分析") : nil
        ].compactMap { $0 }
        return summary.isEmpty ? nil : summary.joined(separator: " · ")
    }

    public init() {}

    public mutating func appendMedia(_ result: CreatedMedia) {
        createdMedia = media + [result]
    }

    public mutating func startCreation(_ kind: CreatedMedia.Kind, detail: String = "") {
        let activityKind: ChatActivity.Kind = kind == .image ? .createImage : .createVideo
        recordResearchActivity(ChatActivity(id: "create:\(kind.rawValue):\(UUID())", kind: activityKind,
                                            state: .running, text: detail))
    }

    public mutating func recordCreation(_ kind: CreatedMedia.Kind, state: ChatActivity.State, detail: String = "", error: String? = nil) {
        let activityKind: ChatActivity.Kind = kind == .image ? .createImage : .createVideo
        let id = activityTimeline.last(where: { $0.kind == activityKind })?.id ?? "create:\(kind.rawValue)"
        recordResearchActivity(ChatActivity(id: id, kind: activityKind,
                                            state: state, text: detail, errorCode: error))
    }

    public mutating func failActiveCreation(_ error: String) {
        guard let index = activities?.lastIndex(where: {
            ($0.kind == .createImage || $0.kind == .createVideo) && $0.state == .running
        }) else { return }
        activities?[index].state = .failed
        activities?[index].errorCode = error
    }

    public mutating func setDisplayImages(_ images: [ChatWebImage], comparison: Bool = false) {
        webImages = images.isEmpty ? nil : Array(images.prefix(ChatWebImage.limit))
        imageComparison = comparison ? true : nil
    }

    public mutating func startImageSearch(_ query: String, id: String = "image-search") {
        recordResearchActivity(ChatActivity(id: id, kind: .imageSearch, state: .running, queries: [query]))
    }

    public mutating func finishImageSearch(_ images: [ChatWebImage], error: String? = nil, id: String = "image-search") {
        if let index = activities?.firstIndex(where: { $0.id == id }) {
            activities?[index].state = error == nil ? .completed : .failed
            activities?[index].errorCode = error
            activities?[index].results = images.compactMap { image in
                ChatWebSource(url: (image.sourceURL ?? image.url).absoluteString, title: image.title)
            }
        }
        setDisplayImages(images)
    }

    public mutating func startPageFetch(_ url: URL) {
        var timeline = activityTimeline
        timeline.append(ChatActivity(id: "fetch:\(url.absoluteString)", kind: .fetchPage, state: .running,
                                     page: ChatWebSource(url: url.absoluteString, title: nil)))
        activities = timeline
    }

    public mutating func finishPageFetch(_ result: WebPageFetchResult) {
        guard let index = activities?.firstIndex(where: { $0.id == "fetch:\(result.requestedURL.absoluteString)" }) else { return }
        activities?[index].page = ChatWebSource(url: result.url.absoluteString, title: result.title)
        var notes: [String] = []
        if result.url != result.requestedURL {
            notes.append("原链接 \(result.requestedURL.absoluteString)")
        }
        switch result.outcome {
        case let .read(_, selection):
            activities?[index].state = .completed
            if let selection { notes.append(selection.note) }
        case let .failed(reason):
            activities?[index].state = .failed
            activities?[index].errorCode = reason
        }
        activities?[index].text = notes.joined(separator: "\n")
    }

    public mutating func recordContextTrim(omittedMessages: Int) {
        guard omittedMessages > 0 else { return }
        recordResearchActivity(ChatActivity(id: "context-trim", kind: .contextTrim, state: .completed,
                                            text: "本轮请求省略了 \(omittedMessages) 条较早的消息。"))
    }

    public mutating func recordResearchActivity(_ activity: ChatActivity) {
        if activity.kind == .search {
            let phase: ChatWebSearchPhase = activity.state == .running ? .started(id: activity.id) : .finished(id: activity.id)
            record(.init(phase: phase, queries: activity.queries, sources: activity.results, activities: [activity]), includeReasoning: false)
            return
        }
        var timeline = activityTimeline
        if let index = timeline.firstIndex(where: { $0.id == activity.id }) {
            timeline[index] = activity
        } else {
            timeline.append(activity)
        }
        activities = timeline
    }

    public mutating func appendReasoning(_ text: String) {
        guard !text.isEmpty else { return }
        var timeline = activityTimeline
        if let index = timeline.indices.last, timeline[index].kind == .thinking,
           timeline[index].state == .running {
            timeline[index].text += text
        } else if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            timeline.append(ChatActivity(id: UUID().uuidString, kind: .thinking, state: .running, text: text))
        }
        activities = timeline
    }

    public mutating func completeReasoning(step: Int? = nil) {
        guard let index = activities?.lastIndex(where: { $0.kind == .thinking && $0.state == .running }) else { return }
        activities?[index].state = .completed
        activities?[index].step = step
    }

    public mutating func startImageActivity(_ description: String) {
        completeImageActivity()
        var title = description
        if title.hasPrefix("正在") { title.removeFirst(2) }
        if title.hasSuffix("…") { title.removeLast() }
        var timeline = activityTimeline
        timeline.append(ChatActivity(id: UUID().uuidString, kind: .image, state: .running, text: title))
        activities = timeline
    }

    public mutating func completeImageActivity(errorMessage: String? = nil) {
        if let index = activities?.lastIndex(where: { $0.kind == .image && $0.state == .running }) {
            activities?[index].state = errorMessage == nil ? .completed : .failed
            activities?[index].errorCode = errorMessage
        }
    }

    public mutating func finishActivities(as state: ChatActivity.State) {
        guard var timeline = activities else { return }
        for index in timeline.indices where timeline[index].state == .running {
            timeline[index].state = timeline[index].isWeb && state == .completed ? .unconfirmed : state
        }
        activities = timeline
    }

    public mutating func record(_ update: ChatWebSearchUpdate, includeReasoning: Bool = true) {
        usedWebSearch = true
        for query in update.queries where !query.isEmpty && !searchQueries.contains(query) {
            searchQueries.append(query)
        }
        for source in update.sources {
            if let index = sources.firstIndex(where: { $0.url == source.url }) {
                sources[index].cited = sources[index].cited || source.cited
                if sources[index].title?.isEmpty != false || sources[index].title == source.url.absoluteString {
                    sources[index].title = source.title ?? sources[index].title
                }
            } else {
                sources.append(source)
            }
        }
        if let activity = update.activities.first, update.phase != .summary,
           !activityTimeline.contains(where: { $0.id == activity.id }) {
            completeReasoning(step: activity.step)
        }
        var incoming = includeReasoning ? update.activities : update.activities.filter { $0.kind != .thinking }
        // Keep summary-only hits with their originating search even if a later report
        // splits the turn into sections. A multi-call summary has no such attribution.
        if update.phase == .summary, incoming.filter(\.isWeb).count == 1,
           let index = incoming.firstIndex(where: { $0.kind == .search && $0.state == .completed }) {
            var seen = Set(incoming[index].results.map(\.url))
            incoming[index].results += update.sources.filter { seen.insert($0.url).inserted }
        }
        mergeActivities(incoming, reconcile: update.phase == .summary)
    }

    private mutating func mergeActivities(_ incoming: [ChatActivity], reconcile: Bool) {
        guard !incoming.isEmpty else { return }
        var timeline = activityTimeline

        if reconcile, !timeline.contains(where: { $0.kind == .thinking && $0.step != nil }),
           let tail = timeline.lastIndex(where: { $0.kind == .thinking && $0.step == nil }) {
            let prefix = incoming.filter { $0.kind == .thinking }.map(\.text).joined()
            if !prefix.isEmpty, timeline[tail].text.hasPrefix(prefix) {
                timeline[tail].text.removeFirst(prefix.count)
                if timeline[tail].text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    timeline.remove(at: tail)
                }
            }
        }

        for activity in incoming {
            let existing = timeline.firstIndex { original in
                original.id == activity.id || (activity.kind == .thinking && original.kind == .thinking && original.step == activity.step)
            }
            guard let existing else {
                timeline.append(activity)
                continue
            }
            let previous = timeline[existing]
            var merged = activity
            if activity.kind == .web { merged.kind = previous.kind }
            if activity.state == .unconfirmed, previous.state != .running { merged.state = previous.state }
            if activity.text.isEmpty { merged.text = previous.text }
            if activity.queries.isEmpty { merged.queries = previous.queries }
            if activity.results.isEmpty {
                merged.results = previous.results
            } else if merged.kind == .search, !previous.results.isEmpty {
                // A final summary can contain a shorter list than the streamed result.
                var seen = Set(previous.results.map(\.url))
                merged.results = previous.results + activity.results.filter { seen.insert($0.url).inserted }
            }
            if activity.page?.title == nil { merged.page = previous.page ?? activity.page }
            if activity.errorCode == nil { merged.errorCode = previous.errorCode }
            merged.step = activity.step ?? previous.step
            merged.callOrder = activity.callOrder ?? previous.callOrder
            timeline[existing] = ChatActivity(
                id: previous.id, kind: merged.kind, state: merged.state, text: merged.text,
                queries: merged.queries, page: merged.page, results: merged.results, errorCode: merged.errorCode,
                step: merged.step, callOrder: merged.callOrder
            )
        }
        if reconcile {
            // Provider step numbers order its own events. Keep locally observed tool calls in place.
            let providerSlots = timeline.indices.filter { timeline[$0].step != nil || timeline[$0].kind == .thinking }
            let ordered = providerSlots.map { timeline[$0] }.sorted { lhs, rhs in
                let leftStep = lhs.step ?? Int.max
                let rightStep = rhs.step ?? Int.max
                if leftStep != rightStep { return leftStep < rightStep }
                return (lhs.callOrder ?? -1) < (rhs.callOrder ?? -1)
            }
            for (index, activity) in zip(providerSlots, ordered) { timeline[index] = activity }
        }
        activities = timeline
    }
}

public enum DeepSeekWebSearch {
    public static func isAvailable(baseURL: URL, model: String) -> Bool {
        baseURL.scheme?.lowercased() == "https" &&
            baseURL.host?.lowercased() == "api.deepseek.com" &&
            ["deepseek-flash", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp"].contains(model)
    }
}
