import XCTest
import PaperButterflyCore

final class VerifiedPortraitsTests: XCTestCase {
    func testVerifiedSourceMatchesAliasesAndKeepsItsAttribution() throws {
        let image = try XCTUnwrap(VerifiedPortraits.forImageQuery("铃屋什造的图片"))
        XCTAssertEqual(image.url.lastPathComponent, "suzuya_02.png")
        XCTAssertEqual(image.sourceURL?.host, "www.marv.jp")
        XCTAssertEqual(image.sourceURL?.lastPathComponent, "chara_16.html")
        XCTAssertEqual(VerifiedPortraits.forImageQuery("鈴屋什造"), image)
        XCTAssertEqual(VerifiedPortraits.forImageQuery("Suzuya Juuzou"), image)
        XCTAssertEqual(VerifiedPortraits.forIntroduction("铃屋什造是谁？"), image)
        XCTAssertNil(VerifiedPortraits.forIntroduction("介绍一下铃屋什造，不要图片"))
        XCTAssertNil(VerifiedPortraits.forImageQuery("铃屋什造和金木研的图"))
        XCTAssertNil(VerifiedPortraits.forImageQuery("铃屋什造真人 cosplay"))
    }
}
