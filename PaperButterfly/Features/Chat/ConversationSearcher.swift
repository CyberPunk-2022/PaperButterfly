import Foundation
import JavaScriptCore
import PaperButterflyCore
import SwiftData
import SwiftUI

struct ConversationSearchResult: Identifiable, Sendable {
    let id: UUID
    let title: String
    let time: Date
    let conversationID: UUID?
    let messageID: UUID?
    let matchCount: Int
    let snippet: SearchSnippet?
}

struct SearchSnippet: Equatable, Sendable {
    let before: String
    let match: String
    let after: String
}

struct ConversationMessageMatch: Identifiable, Sendable {
    let id: UUID
    let conversationID: UUID
    let time: Date
    let isUser: Bool
    let snippet: SearchSnippet

    func isNewer(than other: Self) -> Bool {
        if time != other.time { return time > other.time }
        return id.uuidString > other.id.uuidString
    }
}

struct ConversationSearchMatcher {
    private let keyword: Data

    init(_ query: String) {
        keyword = Self.foldASCII(query)
    }

    static func normalized(_ text: String) -> String {
        let spaces = CharacterSet(charactersIn: "\u{0009}\u{000A}\u{000B}\u{000C}\u{000D} \u{0085}\u{00A0}\u{1680}\u{2000}\u{2001}\u{2002}\u{2003}\u{2004}\u{2005}\u{2006}\u{2007}\u{2008}\u{2009}\u{200A}\u{2028}\u{2029}\u{202F}\u{205F}\u{3000}")
        return text.trimmingCharacters(in: spaces)
    }

    func matches(_ text: String) -> Bool {
        Self.foldASCII(text).range(of: keyword) != nil
    }

    func snippet(_ text: String) -> SearchSnippet? {
        guard let match = Self.foldASCII(text).range(of: keyword) else { return nil }
        let utf8 = Array(text.utf8)
        let location = String(decoding: utf8[..<match.lowerBound], as: UTF8.self).utf16.count
        let length = String(decoding: utf8[match], as: UTF8.self).utf16.count
        let source = text as NSString
        let range = source.rangeOfComposedCharacterSequences(for: NSRange(location: location, length: length))
        let leading = source.substring(to: range.location)
        let trailing = source.substring(from: NSMaxRange(range))
        return SearchSnippet(
            before: (leading.count > 20 ? "…" : "") + leading.suffix(20),
            match: source.substring(with: range),
            after: String(trailing.prefix(20)) + (trailing.count > 20 ? "…" : "")
        )
    }

    private static func foldASCII(_ text: String) -> Data {
        Data(text.utf8.map { (65...90).contains($0) ? $0 + 32 : $0 })
    }
}

@ModelActor
actor ConversationSearcher {
    private let cards = SearchCardRuntime()

    func search(_ query: String, characters: Bool) async throws -> [ConversationSearchResult] {
        try Task.checkCancellation()
        guard !query.isEmpty else { return [] }
        let matcher = ConversationSearchMatcher(query)
        // A fresh read context sees saves from the detail screen even after returning to the same query.
        let context = ModelContext(modelContainer)
        let conversationFilter = #Predicate<ConversationEntity> { chat in
            (characters && chat.characterID != nil) || (!characters && chat.characterID == nil)
        }
        let conversations = try context.fetch(FetchDescriptor(predicate: conversationFilter))
        let targets = Dictionary(uniqueKeysWithValues: conversations.map { ($0.id, $0.characterID ?? $0.id) })
        let activity = Dictionary(conversations.map { ($0.characterID ?? $0.id, $0.updatedAt) }, uniquingKeysWith: max)
        let titles: [(UUID, String, Date)]
        if characters {
            titles = try context.fetch(FetchDescriptor<CharacterProfileEntity>()).map {
                ($0.id, $0.name, activity[$0.id] ?? $0.createdAt)
            }
        } else {
            titles = conversations.map { ($0.id, $0.title, $0.updatedAt) }
        }

        var hits: [UUID: (latest: ConversationMessageMatch, count: Int)] = [:]
        try await forEachMatch(matcher, context: context, targets: targets, characters: characters) { target, match in
            if let prior = hits[target], prior.latest.isNewer(than: match) {
                hits[target] = (prior.latest, prior.count + 1)
            } else {
                hits[target] = (match, (hits[target]?.count ?? 0) + 1)
            }
        }
        return titles.compactMap { id, title, updatedAt -> ConversationSearchResult? in
            if let hit = hits[id] {
                return ConversationSearchResult(id: id, title: title, time: hit.latest.time,
                                                conversationID: hit.latest.conversationID, messageID: hit.latest.id,
                                                matchCount: hit.count, snippet: hit.latest.snippet)
            }
            guard matcher.matches(title) else { return nil }
            return ConversationSearchResult(id: id, title: title, time: updatedAt, conversationID: nil,
                                            messageID: nil, matchCount: 0, snippet: nil)
        }.sorted { left, right in
            if (left.messageID != nil) != (right.messageID != nil) { return left.messageID != nil }
            if left.time != right.time { return left.time > right.time }
            return left.id.uuidString < right.id.uuidString
        }
    }

    func searchMessages(_ query: String, targetID: UUID, characters: Bool) async throws -> [ConversationMessageMatch] {
        try Task.checkCancellation()
        guard !query.isEmpty else { return [] }
        let context = ModelContext(modelContainer)
        let relevantConversation = #Predicate<ConversationEntity> { chat in
            (characters && chat.characterID == targetID) || (!characters && chat.characterID == nil && chat.id == targetID)
        }
        let conversations = try context.fetch(FetchDescriptor(predicate: relevantConversation))
        let targets = Dictionary(uniqueKeysWithValues: conversations.map { ($0.id, targetID) })
        var matches: [ConversationMessageMatch] = []
        try await forEachMatch(ConversationSearchMatcher(query), context: context, targets: targets, characters: characters) { _, match in
            matches.append(match)
        }
        return matches.sorted { $0.isNewer(than: $1) }
    }

    private func forEachMatch(
        _ matcher: ConversationSearchMatcher, context: ModelContext, targets: [UUID: UUID], characters: Bool,
        _ collect: (UUID, ConversationMessageMatch) -> Void
    ) async throws {
        let ids = Array(targets.keys)
        guard !ids.isEmpty else { return }
        let kinds = [
            TurnEventKind.userMessage.rawValue,
            TurnEventKind.agentMessage.rawValue,
            TurnEventKind.generativeReply.rawValue
        ]
        var descriptor = FetchDescriptor<TurnEventEntity>(
            predicate: #Predicate { ids.contains($0.conversationID) && kinds.contains($0.kindRawValue) },
            sortBy: [SortDescriptor(\.seq)]
        )
        descriptor.includePendingChanges = false
        var visited = Set<UUID>()
        var answers: [UUID: TurnEvent] = [:]
        var cardsByConversation: [UUID: GenerativeReply] = [:]

        for entity in try context.fetch(descriptor, batchSize: 128) {
            try Task.checkCancellation()
            guard let event = entity.toTurnEvent(), let target = targets[entity.conversationID] else { continue }
            let conversationID = event.conversationId

            switch event.payload {
            case .userMessage(let payload):
                visited.insert(conversationID)
                let reply = cardsByConversation.removeValue(forKey: conversationID)
                if let answer = answers.removeValue(forKey: conversationID),
                   let match = try await matchAnswer(answer, reply: reply, matcher: matcher) {
                    collect(target, match)
                }
                if let snippet = matcher.snippet(payload.text) {
                    collect(target, ConversationMessageMatch(id: event.id, conversationID: conversationID,
                                                            time: event.createdAt, isUser: true, snippet: snippet))
                }
            case .agentMessage(let payload) where payload.isFinalAnswer:
                if characters {
                    let isOpening = visited.insert(conversationID).inserted
                    if !isOpening, payload.status == .completed, let snippet = matcher.snippet(payload.text) {
                        collect(target, ConversationMessageMatch(id: event.id, conversationID: conversationID,
                                                                time: event.createdAt, isUser: false, snippet: snippet))
                    }
                } else {
                    answers[conversationID] = event
                }
            case .generativeReply(let reply) where !characters:
                cardsByConversation[conversationID] = reply
            default:
                break
            }
        }

        for (conversationID, answer) in answers {
            try Task.checkCancellation()
            guard let target = targets[conversationID],
                  let match = try await matchAnswer(answer, reply: cardsByConversation[conversationID], matcher: matcher) else {
                continue
            }
            collect(target, match)
        }
    }

    private func matchAnswer(_ event: TurnEvent, reply: GenerativeReply?,
                             matcher: ConversationSearchMatcher) async throws -> ConversationMessageMatch? {
        guard case .agentMessage(let payload) = event.payload, payload.status == .completed else { return nil }
        let pieces = await cards.searchableText(text: payload.text, reply: reply)
        try Task.checkCancellation()
        guard let snippet = pieces.lazy.compactMap(matcher.snippet).first else { return nil }
        return ConversationMessageMatch(id: event.id, conversationID: event.conversationId,
                                        time: event.createdAt, isUser: false, snippet: snippet)
    }
}

private final class SearchCardRuntime {
    private lazy var runtime: JSValue? = {
        guard let url = Bundle.main.url(forResource: "openui-runtime", withExtension: "js"),
              let source = try? String(contentsOf: url, encoding: .utf8), let context = JSContext()
        else { return nil }
        context.evaluateScript(source)
        return context.exception == nil ? context.objectForKeyedSubscript("PaperButterflyOpenUI") : nil
    }()
    private var cache: [String: [String]] = [:]

    func searchableText(text: String, reply: GenerativeReply?, isolation: isolated (any Actor)? = #isolation) async -> [String] {
        guard let reply else { return await rawText(text) }
        var texts: [String] = []
        for block in reply.blocks {
            if Task.isCancelled { break }
            if block.kind == "markdown" {
                texts += await rawText(block.payload?.markdown ?? block.fallbackText)
            } else {
                texts.append(block.fallbackText)
                if let card = block.payload?.surface, card.catalogVersion == 2 {
                    texts += await programText(card.program)
                }
            }
        }
        return texts
    }

    private func rawText(_ text: String, isolation: isolated (any Actor)? = #isolation) async -> [String] {
        guard text.contains(ChatWidget.openUIFence) || text.contains(ChatWidget.fence) else { return [text] }
        var stream = GenerativeReplyStream()
        stream.append(text)
        var texts: [String] = []
        for part in stream.snapshot(final: true) {
            if Task.isCancelled { break }
            switch part {
            case let .markdown(markdown):
                texts.append(ChatWidget.replacingFences(in: markdown))
            case let .openUI(program, closed):
                if closed { texts += await programText(program) }
            }
        }
        return texts
    }

    private func programText(_ program: String, isolation: isolated (any Actor)? = #isolation) async -> [String] {
        guard !program.isEmpty, program.utf8.count <= GenerativeReplyStream.maximumProgramBytes else { return [] }
        if let cached = cache[program] { return cached }
        let output = evaluate(["program": program, "searchText": true])
            ?? evaluate(["program": program, "legacy": true])
        var texts = [output?["summary"] as? String].compactMap { $0 }
            + (output?["searchText"] as? [String] ?? [])
        var renderedAllPages = true
        for page in output?["htmlPages"] as? [[String: Any]] ?? [] {
            guard !Task.isCancelled, let markup = page["markup"] as? String else { break }
            if let rendered = await OfflineHTMLSearch().capture(markup) {
                texts += rendered
            } else {
                renderedAllPages = false
                texts += page["fallback"] as? [String] ?? []
            }
        }
        if !Task.isCancelled && renderedAllPages {
            if cache.count >= 128 { cache.removeAll(keepingCapacity: true) }
            cache[program] = texts
        }
        return texts
    }

    private func evaluate(_ request: [String: Any]) -> [String: Any]? {
        guard let input = try? JSONSerialization.data(withJSONObject: request),
              let output = runtime?.invokeMethod("run", withArguments: [String(decoding: input, as: UTF8.self)])?.toString()
        else { return nil }
        return (try? JSONSerialization.jsonObject(with: Data(output.utf8))) as? [String: Any]
    }
}

struct ConversationSearchMatchesDestination: Hashable {
    let targetID: UUID
    let title: String
    let query: String
}

@MainActor
@Observable
final class ConversationSearchState {
    var text = ""
    private var searcher: ConversationSearcher?
    private var completedQuery: Data?
    private var rows: [ConversationSearchResult] = []
    private var failed = false

    var query: Data { Data(ConversationSearchMatcher.normalized(text).utf8) }
    var results: [ConversationSearchResult]? { completedQuery == query ? rows : nil }
    var hasError: Bool { completedQuery == query && failed }

    private func searcher(in container: ModelContainer) async -> ConversationSearcher {
        if let searcher { return searcher }
        let created = await Task.detached { ConversationSearcher(modelContainer: container) }.value
        if let searcher { return searcher }
        searcher = created
        return created
    }

    func messages(for destination: ConversationSearchMatchesDestination, context: ModelContext,
                  characters: Bool) async throws -> [ConversationMessageMatch] {
        let worker = await searcher(in: context.container)
        return try await worker.searchMessages(destination.query, targetID: destination.targetID, characters: characters)
    }

    func refresh(_ query: Data, context: ModelContext, characters: Bool) async {
        guard !query.isEmpty else {
            completedQuery = nil
            rows = []
            failed = false
            return
        }
        do {
            if completedQuery != query { try await Task.sleep(for: .milliseconds(300)) }
            try Task.checkCancellation()
            let worker = await searcher(in: context.container)
            let matches = try await worker.search(String(decoding: query, as: UTF8.self), characters: characters)
            try Task.checkCancellation()
            guard self.query == query else { return }
            #if DEBUG
            ConversationSearchFixtures.expireSearchResult(matches.first, in: context)
            #endif
            rows = matches
            failed = false
            completedQuery = query
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled, self.query == query else { return }
            rows = []
            failed = true
            completedQuery = query
        }
    }
}

struct ConversationSearchRevision: Hashable {
    let query: Data
    let rows: [String]
}

struct ConversationSearchList<Rows: View, Feedback: View>: View {
    let search: ConversationSearchState
    let focused: FocusState<Bool>.Binding
    var grouped = false
    var feedbackIsInteractive = false
    @ViewBuilder let rows: Rows
    @ViewBuilder let feedback: Feedback
    @State private var headerHeight: CGFloat = 0

    var body: some View {
        List {
            Section {
                ConversationSearchBar(search: search, focused: focused, grouped: grouped)
                    .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { headerHeight = $0 }
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color(uiColor: grouped ? .systemGroupedBackground : .systemBackground))
                    .listRowSeparator(.hidden)
            }
            .listSectionSeparator(.hidden)
            rows
        }
        .accessibilityIdentifier("chat.search.list")
        .listSectionSpacing(8)
        .scrollDismissesKeyboard(.interactively)
        .scrollBounceBehavior(.basedOnSize)
        .overlay {
            feedback
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(.top, headerHeight)
                .allowsHitTesting(feedbackIsInteractive)
        }
    }
}

struct ConversationSearchBar: View {
    @Bindable var search: ConversationSearchState
    var focused: FocusState<Bool>.Binding
    let grouped: Bool

    var body: some View {
        HStack {
            HStack {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(.secondary)
                TextField("搜索", text: $search.text)
                    .focused(focused)
                    .accessibilityIdentifier("chat.search")
                    .submitLabel(.search)
                    .onSubmit { focused.wrappedValue = false }
                if !search.text.isEmpty {
                    Button {
                        search.text = ""
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("清除搜索")
                }
            }
            .padding(.horizontal, 12)
            .frame(minHeight: 44)
            .background(Color(uiColor: grouped ? .secondarySystemGroupedBackground : .secondarySystemBackground),
                        in: RoundedRectangle(cornerRadius: 12))
            if focused.wrappedValue {
                Button("取消") {
                    search.text = ""
                    focused.wrappedValue = false
                }
                .buttonStyle(.borderless)
            }
        }
        .padding(.horizontal, grouped ? 0 : 16)
        .padding(.vertical, 8)
    }
}

struct ConversationSearchRow: View {
    @Environment(\.locale) private var locale
    let result: ConversationSearchResult

    var body: some View {
        VStack(alignment: .leading, spacing: 3) {
            HStack {
                Text(result.title).font(.headline).lineLimit(1)
                Spacer()
                Text(ConversationRelativeTimeFormatter.string(from: result.time, locale: locale))
                    .font(.caption).foregroundStyle(.secondary)
            }
            if let snippet = result.snippet {
                snippet.highlightedText()
                    .font(.subheadline)
                    .lineLimit(2)
            }
            if result.matchCount > 1 {
                (Text(AppLocalization.text("共 ", "")).foregroundStyle(.secondary)
                 + Text(result.matchCount.formatted()).bold().foregroundStyle(Color.searchMatch)
                 + Text(AppLocalization.text(" 条相关聊天记录", " matching messages")).foregroundStyle(.secondary))
                    .font(.caption)
            }
        }
        .padding(.vertical, 3)
    }
}

struct ConversationSearchMatchesView: View {
    @Environment(\.locale) private var locale
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var context
    let destination: ConversationSearchMatchesDestination
    let search: ConversationSearchState
    var characters = false
    var avatar: Data? = nil
    let onCancel: () -> Void
    let onOpen: (UUID, UUID?) -> Void

    @State private var matches: [ConversationMessageMatch]?
    @State private var failed = false

    var body: some View {
        VStack(spacing: 0) {
            scopeBar
            identityRow
            Rectangle()
                .fill(Color(uiColor: .secondarySystemBackground))
                .frame(height: 8)
                .accessibilityHidden(true)
            Text("相关聊天记录")
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            Divider().padding(.horizontal, 16)
            Group {
                if failed {
                    ContentUnavailableView("搜索失败，请重试", systemImage: "exclamationmark.triangle")
                } else if let matches {
                    if matches.isEmpty {
                        ContentUnavailableView("没有找到相关聊天记录", systemImage: "magnifyingglass")
                    } else {
                        ScrollView {
                            LazyVStack(spacing: 0) {
                                ForEach(matches) { match in
                                    matchRow(match)
                                    Divider().padding(.leading, 62).padding(.trailing, 16)
                                }
                            }
                        }
                    }
                } else {
                    ProgressView()
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Color(uiColor: .systemBackground))
        .toolbar(.hidden, for: .navigationBar)
        .toolbar(.hidden, for: .tabBar)
        .task {
            do {
                let loaded = try await search.messages(for: destination, context: context, characters: characters)
                try Task.checkCancellation()
                matches = loaded
                failed = false
            } catch is CancellationError {
                return
            } catch {
                if !Task.isCancelled { failed = true }
            }
        }
    }

    private var scopeBar: some View {
        HStack(spacing: 8) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.backward")
                    .font(.system(size: 17, weight: .medium))
                    .frame(width: 28, height: 44)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("返回")
            .accessibilityIdentifier("chat.search.matches.back")
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
                Text(destination.title)
                    .foregroundStyle(Color.searchMatch)
                    .lineLimit(1)
                Text(destination.query)
                    .lineLimit(1)
                    .layoutPriority(1)
                Spacer(minLength: 0)
            }
            .font(.subheadline)
            .padding(.horizontal, 10)
            .frame(height: 40)
            .background(Color(uiColor: .systemBackground), in: RoundedRectangle(cornerRadius: 10))
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("chat.search.matches.scope")
            Button("取消", action: onCancel)
                .frame(minHeight: 44)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 4)
        .background {
            Color(uiColor: .secondarySystemBackground).ignoresSafeArea(edges: .top)
        }
    }

    private var identityRow: some View {
        Button {
            if let conversationID = matches?.first?.conversationID { onOpen(conversationID, nil) }
        } label: {
            HStack(spacing: 10) {
                CharacterAvatar(name: destination.title, data: avatar, size: 36)
                Text(destination.title).font(.headline).lineLimit(1)
                Spacer()
                Image(systemName: "chevron.forward")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(matches?.isEmpty != false)
        .accessibilityIdentifier("chat.search.matches.conversation")
    }

    private func matchRow(_ match: ConversationMessageMatch) -> some View {
        let sender = match.isUser ? AppLocalization.text("我") : characters ? destination.title : AppLocalization.text("助手")
        return Button {
            onOpen(match.conversationID, match.id)
        } label: {
            HStack(alignment: .top, spacing: 10) {
                CharacterAvatar(name: sender, data: match.isUser ? nil : avatar, size: 36)
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(sender).lineLimit(1)
                        Spacer(minLength: 8)
                        Text(ConversationRelativeTimeFormatter.string(from: match.time, locale: locale))
                    }
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    match.snippet.highlightedText(foreground: .primary)
                        .font(.subheadline)
                        .lineLimit(2)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private extension SearchSnippet {
    func highlightedText(foreground: Color = .secondary) -> Text {
        Text(before).foregroundStyle(foreground)
        + Text(match).fontWeight(.semibold).foregroundStyle(Color.searchMatch)
        + Text(after).foregroundStyle(foreground)
    }
}

private extension Color {
    static let searchMatch = Color(uiColor: UIColor { traits in
        traits.userInterfaceStyle == .dark
            ? UIColor(red: 124.0 / 255, green: 184.0 / 255, blue: 1, alpha: 1)
            : UIColor(red: 0, green: 95.0 / 255, blue: 204.0 / 255, alpha: 1)
    })
}
