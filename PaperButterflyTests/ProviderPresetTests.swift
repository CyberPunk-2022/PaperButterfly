import XCTest
@testable import PaperButterfly

final class ProviderPresetTests: XCTestCase {
    func testAnthropicPresetDeclaresAnthropicFormat() {
        XCTAssertEqual(ProviderPreset.anthropic.providerType.rawValue, "anthropic")
    }

    func testNonAnthropicPresetsKeepOpenAICompatibleFormat() {
        for preset in ProviderPreset.allCases where preset != .anthropic {
            XCTAssertEqual(
                preset.providerType.rawValue,
                "openAICompatible",
                "\(preset.rawValue) should stay OpenAI compatible"
            )
        }
    }
}
