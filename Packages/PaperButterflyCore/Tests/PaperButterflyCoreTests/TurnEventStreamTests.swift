import XCTest
@testable import PaperButterflyCore
import Foundation

final class TurnEventStreamTests: XCTestCase {

    private let conversationId = UUID()

    // MARK: - groupIntoTurns

    func testEmptyStreamProducesNoTurns() {
        XCTAssertTrue(groupIntoTurns([]).isEmpty)
    }

    func testSingleUserMessageWithNoReply() {
        let events = [makeUser("你好")]
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns.count, 1)
        XCTAssertEqual(turns[0].agentEvents.isEmpty, true)
        XCTAssertEqual(turns[0].status, .pending)
    }

    func testUserMessageFollowedByFinalAnswer() {
        let events = [
            makeUser("介绍断背山"),
            makeAgent("《断背山》是李安 2005 年的作品。", phase: .finalAnswer, status: .completed)
        ]
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns.count, 1)
        XCTAssertNotNil(turns[0].finalAnswer)
        XCTAssertEqual(turns[0].status, .completed)
        guard case .agentMessage(let p) = turns[0].finalAnswer?.payload else {
            return XCTFail("finalAnswer payload mismatch")
        }
        XCTAssertTrue(p.text.contains("李安"))
    }

    func testReservedAnswerDoesNotReorderReportsAndToolUpdates() throws {
        let user = makeUser("查证")
        let answer = makeAgent("", phase: .finalAnswer, status: .pending)
        let first = makeAgent("核对报价", phase: .commentary, status: .completed)
        var search = ChatActivity.search(id: "a", query: "price")
        let start = makeTurnEvent(kind: .webSearch, payload: .webSearch(search))
        let second = makeAgent("口径不同", phase: .commentary, status: .completed)
        search.state = .completed
        let end = makeTurnEvent(kind: .webSearch, payload: .webSearch(search))
        let read = makeTurnEvent(kind: .pageFetch, payload: .pageFetch(.init(id: "b", kind: .readPage, state: .running)))
        let turn = try XCTUnwrap(groupIntoTurns([user, answer, first, start, second, end, read]).first)
        XCTAssertEqual(turn.processEvents.map(\.id), [first.id, start.id, second.id, read.id])
        XCTAssertEqual(turn.processEvents[1].visibleActivity?.state, .completed)
        XCTAssertEqual(turn.finalAnswer?.id, answer.id)
    }

    func testSearchRowsKeepAnchorAndSplitAtReports() throws {
        let user = makeUser("查证")
        var search = ChatActivity.search(id: "first", query: "book fair")
        let first = makeTurnEvent(kind: .webSearch, payload: .webSearch(search))
        let pending = TurnView(userEvent: user, agentEvents: [first]).processRows(details: nil)
        guard case .search(let running) = pending.first else { return XCTFail("missing search") }
        XCTAssertTrue(running.isRunning)
        XCTAssertTrue(running.pages.isEmpty)
        search.state = .completed
        search.results = [try XCTUnwrap(ChatWebSource(url: "https://example.org/one#date", title: "one"))]
        let end = makeTurnEvent(kind: .webSearch, payload: .webSearch(search))
        let read = ChatActivity(id: "read", kind: .fetchPage, state: .completed,
                                page: ChatWebSource(url: "https://example.org/one", title: "Official"))
        let page = makeTurnEvent(kind: .pageFetch, payload: .pageFetch(read))
        let report = makeAgent("核对地址", phase: .commentary, status: .completed)
        let failed = ChatActivity(id: "failed", kind: .fetchPage, state: .failed,
                                  page: ChatWebSource(url: "https://example.org/two", title: "two"))
        let turn = TurnView(userEvent: user, agentEvents: [first, end, page, report,
            makeTurnEvent(kind: .pageFetch, payload: .pageFetch(failed))])
        let rows = turn.processRows(details: .rebuild(from: turn.agentEvents))
        XCTAssertEqual(rows.count, 3)
        XCTAssertEqual(rows.first?.id, pending.first?.id)
        guard case .search(let group) = rows.first, case .commentary = rows[1],
              case .search(let last) = rows.last else { return XCTFail("report order") }
        XCTAssertEqual(group.pages.compactMap(\.title), ["Official"])
        XCTAssertEqual(group.queries, ["book fair"])
        XCTAssertFalse(group.isRunning)
        XCTAssertTrue(last.pages.isEmpty)
    }

    func testSearchSnapshotDoesNotEraseEarlierActivity() throws {
        let link = try XCTUnwrap(ChatWebSource(url: "https://example.org/b", title: "B"))
        var snapshot = ChatResponseDetails()
        snapshot.record(.init(phase: .summary, queries: ["query"], sources: [link], activities: []))
        let read = ChatActivity(id: "a", kind: .readPage, state: .completed,
                                page: ChatWebSource(url: "https://example.org/a", title: "A"))
        var answer = AgentMessagePayload(text: "ok")
        answer.references = snapshot.referenceSnapshot
        let turn = TurnView(userEvent: makeUser("查证"), agentEvents: [
            makeTurnEvent(kind: .pageFetch, payload: .pageFetch(read)),
            makeTurnEvent(kind: .agentMessage, payload: .agentMessage(answer))])
        let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
        guard case .search(let group) = turn.processRows(details: details).first else { return XCTFail("missing search") }
        XCTAssertEqual(group.pages.compactMap(\.title), ["A", "B"])
        XCTAssertEqual(group.queries, ["query"])
    }

    func testSearchSnapshotAndShorterUpdatesStayWithOriginalGroup() throws {
        let urls = (1...3).compactMap { ChatWebSource(url: "https://example.org/\($0)", title: nil) }
        var details = ChatResponseDetails()
        var first = ChatActivity(id: "a", kind: .search, state: .completed, results: Array(urls.prefix(2)))
        details.recordResearchActivity(first)
        first.results = [urls[0]]
        details.record(.init(phase: .summary, queries: [], sources: [urls[0], urls[2]], activities: [first]))
        let saved = try XCTUnwrap(details.visibleActivities.first)
        let events = [
            makeTurnEvent(kind: .webSearch, payload: .webSearch(saved)),
            makeAgent("核对利率", phase: .commentary, status: .completed),
            makeTurnEvent(kind: .webSearch, payload: .webSearch(.search(id: "b", query: "rates")))
        ]
        let rows = TurnView(userEvent: makeUser("查证"), agentEvents: events).processRows(details: .rebuild(from: events))
        guard case .search(let group) = rows.first, case .search(let next) = rows.last else { return XCTFail("missing groups") }
        XCTAssertEqual(Set(group.pages.map(\.url)), Set(urls.map(\.url)))
        XCTAssertTrue(next.pages.isEmpty)
    }

    func testSearchSnapshotKeepsConfirmedPagesDuringNextRead() throws {
        let hit = try XCTUnwrap(ChatWebSource(url: "https://example.org/a", title: "A"))
        let pending = try XCTUnwrap(ChatWebSource(url: "https://example.org/b", title: "B"))
        let search = ChatActivity(id: "a", kind: .search, state: .completed, queries: ["gold"])
        var details = ChatResponseDetails()
        details.recordResearchActivity(search)
        details.record(.init(phase: .summary, queries: ["gold"], sources: [hit], activities: []))
        let turn = TurnView(userEvent: makeUser("查证"))
        for state: ChatActivity.State in [.running, .stopped, .failed, .unconfirmed, .completed] {
            let read = ChatActivity(id: "b", kind: .readPage, state: state, page: pending)
            details.record(.init(phase: .summary, queries: [], sources: [pending], activities: [read]))
            guard case .search(let group) = turn.processRows(details: details).first else { return XCTFail("missing search") }
            XCTAssertEqual(group.pages, state == .completed ? [hit, pending] : [hit], "\(state)")
        }
    }

    func testImageSearchDoesNotBecomeAnotherWebSummary() throws {
        let hit = try XCTUnwrap(ChatWebSource(url: "https://example.org/image", title: "图"))
        let image = ChatActivity(id: "image", kind: .imageSearch, state: .completed, queries: ["图"], results: [hit])
        var details = ChatResponseDetails()
        details.record(.init(phase: .summary, queries: ["图"], sources: [hit], activities: [image]))
        let turn = TurnView(userEvent: makeUser("图片"))
        let rows = turn.processRows(details: details)
        XCTAssertEqual(rows.count, 1)
        guard case .search(let group) = rows.first else { return XCTFail("missing image search") }
        XCTAssertTrue(group.isImageSearch)
        XCTAssertFalse(group.includesSourceIndex)
    }

    func testProgressMessagesAppearsBeforeFinalAnswer() {
        let events = [
            makeUser("搜几张剧照再生图"),
            makeAgent("正在搜索剧照…", phase: .commentary, status: .completed),
            makeAgent("找到剧照，开始生图…", phase: .commentary, status: .completed),
            makeAgent("搜到 1 张图片，生图失败。", phase: .finalAnswer, status: .completed)
        ]
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns.count, 1)
        XCTAssertEqual(turns[0].progressMessages.count, 2)
        XCTAssertNotNil(turns[0].finalAnswer)
        // 进度消息在正式回复之前（seq 更小）
        let progressSeqs = turns[0].progressMessages.map(\.seq)
        let finalSeq = turns[0].finalAnswer!.seq
        XCTAssertTrue(progressSeqs.allSatisfy { $0 < finalSeq })
    }

    func testMultipleTurnsAreGroupedCorrectly() {
        let events = [
            makeUser("第一轮"),
            makeAgent("回复一", phase: .finalAnswer, status: .completed),
            makeUser("第二轮"),
            makeAgent("回复二", phase: .finalAnswer, status: .completed),
            makeUser("第三轮") // 无回复
        ]
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns.count, 3)
        guard case .userMessage(let p1) = turns[0].userEvent.payload else { return XCTFail() }
        XCTAssertEqual(p1.text, "第一轮")
        guard case .userMessage(let p3) = turns[2].userEvent.payload else { return XCTFail() }
        XCTAssertEqual(p3.text, "第三轮")
        XCTAssertEqual(turns[2].status, .pending)
    }

    func testUserAttachmentsAreSeparatedFromAgentEvents() {
        let attachId = UUID()
        var events = [makeUser("看看这张图")]
        events.append(makeAttachment(attachId))
        events.append(makeAgent("图里是两名牛仔。", phase: .finalAnswer, status: .completed))
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns.count, 1)
        XCTAssertEqual(turns[0].attachments.count, 1)
        XCTAssertEqual(turns[0].agentEvents.count, 1)
        guard case .userAttachment(let p) = turns[0].attachments[0].payload else { return XCTFail() }
        XCTAssertEqual(p.id, attachId)
    }

    func testActivitiesAndMediaAreClassifiedCorrectly() {
        let activity = ChatActivity(id: "s1", kind: .search, state: .completed, queries: ["断背山 剧照"])
        let media = CreatedMedia(kind: .image, remoteURL: URL(string: "https://example.com/img.jpg"))
        var events = [makeUser("搜图并生图")]
        events.append(makeTurnEvent(kind: .webSearch, payload: .webSearch(activity)))
        events.append(makeTurnEvent(kind: .createdMedia, payload: .createdMedia(media)))
        events.append(makeAgent("生图完成。", phase: .finalAnswer, status: .completed))
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns.count, 1)
        XCTAssertEqual(turns[0].activityEvents.count, 1)
        XCTAssertEqual(turns[0].mediaEvents.count, 1)
    }

    func testExecutionRecordIsAccessibleFromTurnView() {
        let record = TurnExecutionRecord(phase: .finished)
        var events = [makeUser("测试")]
        events.append(makeTurnEvent(kind: .executionRecord, payload: .executionRecord(record)))
        events.append(makeAgent("完成。", phase: .finalAnswer, status: .completed))
        let turns = groupIntoTurns(events)
        XCTAssertEqual(turns[0].executionRecord?.phase, .finished)
    }

    func testGroupingPreservesSeqOrder() {
        // 故意乱序传入，groupIntoTurns 应按 seq 排序后分组
        var seq: Int64 = 10
        func next() -> Int64 { defer { seq += 1 }; return seq }

        var events: [TurnEvent] = []
        let s1 = next(); events.append(makeTurnEvent(kind: .webSearch,
            payload: .webSearch(ChatActivity(id: "a", kind: .search, state: .running)), seq: s1))
        let u1 = next(); events.append(makeUser("问题", seq: u1))
        let a1 = next(); events.append(makeAgent("回答", phase: .finalAnswer, status: .completed, seq: a1))
        // 乱序
        let shuffled = [events[2], events[0], events[1]]
        let turns = groupIntoTurns(shuffled)
        // webSearch 在 userMessage 之前，所以不属于任何用户 turn（它出现在第一个 userMessage 之前）
        // groupIntoTurns 忽略 userMessage 之前的助手事件
        XCTAssertEqual(turns.count, 1)
        XCTAssertEqual(turns[0].agentEvents.count, 1) // 只有 agentMessage，webSearch 在 user 之前被丢弃
    }

    // MARK: - ChatResponseDetails.rebuild

    func testRebuildFromEmptyEventsProducesEmptyDetails() {
        let details = ChatResponseDetails.rebuild(from: [])
        XCTAssertTrue(details.activityTimeline.isEmpty)
        XCTAssertTrue(details.displayImages.isEmpty)
        XCTAssertTrue(details.media.isEmpty)
        XCTAssertNil(details.videoTask)
    }

    func testRebuildActivityTimelineFromEvents() {
        let search = ChatActivity(id: "s1", kind: .search, state: .completed, queries: ["断背山"])
        let fetch = ChatActivity(id: "f1", kind: .fetchPage, state: .completed)
        let events = [
            makeTurnEvent(kind: .webSearch, payload: .webSearch(search)),
            makeTurnEvent(kind: .pageFetch, payload: .pageFetch(fetch))
        ]
        let details = ChatResponseDetails.rebuild(from: events)
        XCTAssertEqual(details.activityTimeline.count, 2)
        XCTAssertEqual(details.activityTimeline[0].id, "s1")
        XCTAssertEqual(details.activityTimeline[1].id, "f1")
    }

    func testRebuildMediaFromEvents() {
        let media = CreatedMedia(kind: .image, remoteURL: URL(string: "https://example.com/img.jpg"))
        let events = [makeTurnEvent(kind: .createdMedia, payload: .createdMedia(media))]
        let details = ChatResponseDetails.rebuild(from: events)
        XCTAssertEqual(details.media.count, 1)
        XCTAssertEqual(details.media[0].kind, CreatedMedia.Kind.image)
    }

    func testRebuildVideoTaskFromEvents() {
        let task = SubmittedVideoTask(id: "task-123", endpoint: URL(string: "https://ark.example.com/query")!)
        let events = [makeTurnEvent(kind: .videoTask, payload: .videoTask(task))]
        let details = ChatResponseDetails.rebuild(from: events)
        XCTAssertEqual(details.videoTask?.id, "task-123")
    }

    // MARK: - Helpers

    private var seqCounter: Int64 = 0
    private func nextSeq() -> Int64 { seqCounter += 1; return seqCounter }

    private func makeUser(_ text: String, seq: Int64? = nil) -> TurnEvent {
        TurnEvent(conversationId: conversationId, seq: seq ?? nextSeq(),
                  kind: .userMessage, payload: .userMessage(UserMessagePayload(text: text)))
    }

    private func makeAgent(_ text: String, phase: TurnMessagePhase,
                           status: TurnMessageStatus, seq: Int64? = nil) -> TurnEvent {
        TurnEvent(conversationId: conversationId, seq: seq ?? nextSeq(),
                  kind: .agentMessage,
                  payload: .agentMessage(AgentMessagePayload(text: text, phase: phase, status: status)))
    }

    private func makeAttachment(_ id: UUID, seq: Int64? = nil) -> TurnEvent {
        let url = URL(fileURLWithPath: "/tmp/\(id).jpg")
        return TurnEvent(conversationId: conversationId, seq: seq ?? nextSeq(),
                         kind: .userAttachment,
                         payload: .userAttachment(UserAttachmentPayload(id: id, fileURL: url)))
    }

    private func makeTurnEvent(kind: TurnEventKind, payload: TurnEventPayload, seq: Int64? = nil) -> TurnEvent {
        TurnEvent(conversationId: conversationId, seq: seq ?? nextSeq(),
                  kind: kind, payload: payload)
    }
}
