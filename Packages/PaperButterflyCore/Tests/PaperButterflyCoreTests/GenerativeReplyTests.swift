import Foundation
import XCTest
@testable import PaperButterflyCore

final class GenerativeReplyTests: XCTestCase {
    func testSharedStreamCases() throws {
        struct Case: Decodable {
            struct Event: Decodable {
                let textDelta: String?
                let draftInvalidated: Bool?
            }

            struct Segment: Decodable {
                let kind: String
                let text: String
                let closed: Bool?

                var part: GenerativeReplyStream.Part {
                    kind == "markdown" ? .markdown(text) : .openUI(program: text, closed: closed == true)
                }
            }

            let name: String
            let events: [Event]
            let expected: [Segment]
        }

        let packageRoot = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        let url = packageRoot.appendingPathComponent("contracts/v1/examples/generative-reply-stream.json")
        for fixture in try JSONDecoder().decode([Case].self, from: Data(contentsOf: url)) {
            var stream = GenerativeReplyStream()
            for event in fixture.events {
                if event.draftInvalidated == true { stream = GenerativeReplyStream() }
                if let text = event.textDelta { stream.append(text) }
            }
            XCTAssertEqual(stream.snapshot(final: true), fixture.expected.map(\.part), fixture.name)
        }
    }

    func testPreviewOnlyReceivesCompleteProgramLines() {
        var stream = GenerativeReplyStream()
        stream.append("正文\n```openui-la")
        XCTAssertEqual(stream.snapshot(final: false), [.markdown("正文\n")])
        stream.append("ng\nroot = Card([title])\ntitle = Text")
        XCTAssertEqual(stream.snapshot(final: false), [
            .markdown("正文\n"), .openUI(program: "root = Card([title])\n", closed: false),
        ])
    }

    func testOversizedProgramBecomesAnEmptyFallbackCandidate() {
        var stream = GenerativeReplyStream()
        stream.append("```openui-lang\n" + String(repeating: "x", count: 9_000) + "\n```\n正文")
        XCTAssertEqual(stream.snapshot(final: true), [.openUI(program: "", closed: true), .markdown("正文")])
    }

    func testAnUnknownBlockCanSupplyTextWithoutDecodingItsPayload() throws {
        let data = Data(#"{"contentSchemaVersion":1,"blocks":[{"kind":"future","payload":[1,2],"fallbackText":"保留正文"}]}"#.utf8)
        let reply = try JSONDecoder().decode(GenerativeReply.self, from: data)
        XCTAssertNil(reply.blocks.first?.payload)
        XCTAssertEqual(reply.textSnapshot, "保留正文")
    }
}
