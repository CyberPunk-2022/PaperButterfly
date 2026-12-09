import Foundation
import XCTest
@testable import PaperButterflyCore

final class ChatWebTurnTests: XCTestCase {
    private let first = URL(string: "https://docs.example.org/first")!
    private let second = URL(string: "https://docs.example.org/second")!

    private func previousReply() -> ChatResponseDetails {
        var reply = ChatResponseDetails()
        let sources = [ChatWebSource(url: second.absoluteString, title: "Found")!,
                       ChatWebSource(url: first.absoluteString, title: "Cited", cited: true)!]
        reply.record(ChatWebSearchUpdate(phase: .summary, queries: [], sources: sources, activities: []))
        return reply
    }

    func testReplySourcesPromoteRecordedLinksWithoutReorderingHistoricalOrdinals() {
        let reply = previousReply()
        XCTAssertEqual(reply.citedSources(in: "[Unknown](https://example.org/unconfirmed)").map(\.url), [first])
        XCTAssertEqual(reply.citedSources(in: "[Table](\(second)#page=1)").map(\.url), [first, second])
        XCTAssertEqual(reply.referenceSources.map(\.url), [first, second])
    }

    func testResolvesVisibleSecondSourceAndScopesPageToolsWithoutSearchKey() async throws {
        let saved = try JSONEncoder().encode(previousReply())
        let reloaded = try JSONDecoder().decode(ChatResponseDetails.self, from: saved)
        let question = "第二个来源的原文怎么说？"
        let turn = ChatWebTurn(question: question) { reloaded }
        XCTAssertEqual(turn.pageLinks(explicit: []), [second])
        XCTAssertFalse(turn.allowsSearch)
        XCTAssertTrue(turn.isHistorical(second))
        let page = WebPageFetchResult(requestedURL: second, url: second, title: "Found",
                                      outcome: .read(text: "这里有原文", selection: nil), documentText: "这里有原文")
        let payload = ChatTurnContext(fetchedPages: [page], sourceNotice: turn.sourceNotice)
            .apply(to: [ChatMessage(role: .user, content: [.text(question)])], webSearchEnabled: false)
        let text = payload.last?.content.compactMap { part -> String? in
            if case let .text(value) = part { return value }
            return nil
        }.joined(separator: "\n") ?? ""
        XCTAssertTrue(text.contains("上一组第 2 个来源"))
        XCTAssertTrue(text.contains("这里有原文"))
        XCTAssertFalse(text.contains(first.absoluteString))
        let options = try XCTUnwrap(WebResearchOptions.automatic(question: question, hasPages: true, bochaAPIKey: nil))
        var session = WebResearchSession(options: options, fetchedPages: [page])
        XCTAssertFalse(session.tools.contains { $0.function?.name == "web_search" })
        let output = try await session.execute(name: "find_in_page", arguments: #"{"url":"https://docs.example.org/second","pattern":"原文"}"#) { _ in }
        XCTAssertTrue(output.contains("这里有原文"))
        let unselected = try await session.execute(name: "web_fetch", arguments: #"{"url":"https://docs.example.org/first"}"#) { _ in }
        XCTAssertTrue(unselected.contains("error"))
    }

    func testReadsLegacyDirectLinkAndClarifiesAmbiguousOrMissingSources() {
        var reply = ChatResponseDetails()
        reply.startPageFetch(first)
        reply.finishPageFetch(WebPageFetchResult(requestedURL: first, url: first, title: nil, outcome: .read(text: "正文", selection: nil)))
        XCTAssertEqual(ChatWebTurn(question: "上次的链接呢") { reply }.pageLinks(explicit: []), [first])
        XCTAssertTrue(ChatWebTurn(question: "上次的链接呢") { previousReply() }.pageLinks(explicit: []).isEmpty)
        let missing = ChatWebTurn(question: "第九个来源") { reply }
        XCTAssertTrue(missing.pageLinks(explicit: []).isEmpty)
        XCTAssertFalse(missing.allowsSearch)
        XCTAssertTrue(missing.sourceNotice?.contains("没有可用") == true)
    }

    func testUnrelatedPromptsAndNetworkOptOut() {
        for question in ["2026 年有什么节日？", "把第二张照片做成视频", "第二个链接的域名是什么？https://a.example.org https://b.example.org"] {
            let turn = ChatWebTurn(question: question) { XCTFail("Unrelated history lookup"); return nil }
            XCTAssertTrue(turn.allowsSearch)
            XCTAssertNil(turn.sourceNotice)
        }
        for question in ["不要打开这个链接，只告诉我域名", "不要打开上次第二个链接", "不要联网，请读历史回答", "Do not open this URL"] {
            let turn = ChatWebTurn(question: question) { previousReply() }
            XCTAssertFalse(turn.allowsNetwork, question)
            XCTAssertFalse(turn.allowsSearch, question)
            XCTAssertTrue(turn.pageLinks(explicit: [first]).isEmpty, question)
            XCTAssertFalse(turn.isHistorical(second), question)
        }
        for question in ["请联网搜一下 Kafka 4.0", "帮我搜一下 Kafka 的发布公告", "Please search the web for Kafka"] {
            XCTAssertTrue(ChatWebTurn(question: question).requestsWebSearch, question)
        }
        for question in ["不要在网上查 Kafka", "Please do not look up online", "不要联网，请联网搜 Kafka",
                         "请检索上次的来源", "什么是联网搜索？"] {
            XCTAssertFalse(ChatWebTurn(question: question).requestsWebSearch, question)
        }

        let noSearch = ChatWebTurn(question: "不用搜索，只读这个链接")
        XCTAssertFalse(noSearch.allowsSearch)
        XCTAssertEqual(noSearch.pageLinks(explicit: [first]), [first])
    }
}
