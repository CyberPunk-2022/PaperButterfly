import Foundation
import XCTest
@testable import PaperButterflyCore

final class GalleryContractTests: XCTestCase {
    private struct Fixture: Decodable {
        struct Turn: Decodable {
            let text: String
            let galleryManifests: [GalleryManifest]
            let selectedRefs: [SelectedRef]
        }
        let searchResults: [ChatWebImage]
        let cards: [ChatImageCards]
        let turn: Turn
        let invalidSelections: [SelectedRef]
    }

    private func fixture() throws -> Fixture {
        let root = (0..<5).reduce(URL(fileURLWithPath: #filePath)) { url, _ in url.deletingLastPathComponent() }
        let file = root.appendingPathComponent("contracts/v1/examples/gallery-selection.json")
        return try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: file))
    }

    func testWireSelectionMatchesRenderedGalleryAndActualVideoInput() throws {
        let example = try fixture()
        let expectedManifest = try XCTUnwrap(example.turn.galleryManifests.first)
        let choice = try XCTUnwrap(example.turn.selectedRefs.first)
        let (remaining, inline) = ChatImageCards.galleryOrder(images: example.searchResults, cards: example.cards)
        let displayed = (remaining + inline).map { ChatImageReference.web($0.url) }
        let manifest = try XCTUnwrap(GalleryManifest.capture(messageId: choice.messageId.uppercased(), displayed: displayed))
        XCTAssertEqual(manifest, expectedManifest)
        XCTAssertEqual(manifest.selection(at: 6), choice)
        XCTAssertEqual(manifest.selection(at: 7)?.assetId, choice.assetId)
        for invalid in example.invalidSelections { XCTAssertFalse(manifest.matches(invalid)) }

        var details = ChatResponseDetails()
        details.galleryManifest = manifest
        let stored = try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(details))
        let candidates = example.searchResults.map { ChatImageReference.web($0.url) }
        let restored = try XCTUnwrap(stored.galleryManifest?.resolve(messageId: choice.messageId, available: candidates))
        XCTAssertEqual(restored, displayed)
        guard case .creation(let plan) = ChatTurnPlanner.plan(example.turn.text, latestImages: { restored }) else {
            return XCTFail("Expected a video creation route")
        }
        XCTAssertEqual(plan.steps, [.imageToVideo(input: .assets([candidates[1]]))])
        let toolPlan = ChatTurnPlanner.planTool(.animateImage, request: example.turn.text, attachments: [], latestImages: { restored })
        XCTAssertEqual(toolPlan.steps, plan.steps)
    }

    func testChangedOrderAdvancesRevisionAndForeignOrMissingAssetsAreRejected() throws {
        let example = try fixture()
        let messageId = try XCTUnwrap(example.turn.selectedRefs.first).messageId
        let image = ChatImageReference.web(example.searchResults[0].url)
        let id = UUID()
        let local = ChatImageReference.attachment(id)
        let original = try XCTUnwrap(GalleryManifest.capture(messageId: messageId, displayed: [image, local]))
        XCTAssertEqual(original.orderedAssetIds[1], id.uuidString.lowercased())
        let same = GalleryManifest.capture(messageId: messageId, displayed: [image, local], previous: original)
        XCTAssertEqual(same, original)
        let changed = try XCTUnwrap(GalleryManifest.capture(messageId: messageId, displayed: [local, image], previous: original))
        XCTAssertEqual(changed.revision, 2)
        XCTAssertFalse(changed.matches(try XCTUnwrap(original.selection(at: 1))))
        XCTAssertNil(original.resolve(messageId: messageId, available: [local]))
        XCTAssertNil(original.resolve(messageId: "another-message", available: [image, local]))
        XCTAssertNil(original.selection(at: Int.min))
        let legacyDetails = try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(ChatResponseDetails()))
        XCTAssertNil(legacyDetails.galleryManifest)
    }
}
