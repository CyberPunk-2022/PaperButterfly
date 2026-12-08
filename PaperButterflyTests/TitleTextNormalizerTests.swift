import XCTest
@testable import PaperButterfly

final class TitleTextNormalizerTests: XCTestCase {

    func testPureTitlePreserved() {
        XCTAssertEqual(TitleTextNormalizer.normalize("黄金走势分析"), "黄金走势分析")
    }

    func testStripsLabelPrefix() {
        XCTAssertEqual(TitleTextNormalizer.normalize("标题：黄金走势分析"), "黄金走势分析")
        XCTAssertEqual(TitleTextNormalizer.normalize("对话标题:黄金走势分析"), "黄金走势分析")
    }

    func testStripsQuotes() {
        XCTAssertEqual(TitleTextNormalizer.normalize("\"黄金走势分析\""), "黄金走势分析")
        XCTAssertEqual(TitleTextNormalizer.normalize("\u{201C}黄金走势分析\u{201D}"), "黄金走势分析")
    }

    func testExtractsTitleAfterDisclaimer() {
        let input = "需要说明，我没有联网能力，无法获取实时数据。黄金走势分析"
        XCTAssertEqual(TitleTextNormalizer.normalize(input), "黄金走势分析")
    }

    func testReturnsEmptyForPureDisclaimer() {
        let input = "需要说明，我没有联网能力，无法提供实时的黄金价格分析。"
        XCTAssertEqual(TitleTextNormalizer.normalize(input), "")
    }

    func testNewlineReplacedBySpace() {
        XCTAssertEqual(TitleTextNormalizer.normalize("短标题\n补充"), "短标题 补充")
    }

    func testTruncatesToThirty() {
        let long = String(repeating: "黄金走势分析", count: 10)
        XCTAssertLessThanOrEqual(TitleTextNormalizer.normalize(long).count, 30)
    }

    func testLooksLikeDisclaimerDetectsMarkers() {
        XCTAssertTrue(TitleTextNormalizer.looksLikeDisclaimer("我没有联网能力"))
        XCTAssertFalse(TitleTextNormalizer.looksLikeDisclaimer("帮我分析最近的黄金走势"))
    }
}
