import Foundation
import XCTest
import PaperButterflyCore

final class APIConfigTransferTests: XCTestCase {
    func testBochaOnlyConfigRoundTripAndOldV2Compatibility() throws {
        let value = APIConfigTransfer(bocha: .init(apiKey: " test-bocha "))
        let text = try value.clipboardText()
        XCTAssertEqual(try APIConfigTransfer.parse(text).bocha?.apiKey, "test-bocha")
        XCTAssertEqual(try APIConfigTransfer.parse(text).version, 2)
        let old = #"{"format":"paperbutterfly-api-config","version":2,"mediaModels":{"image":{"modelIdentifier":"x","baseUrl":"https://example.test/v3"}}}"#
        XCTAssertNil(try APIConfigTransfer.parse(old).bocha)
        for invalid in [#"{"format":"paperbutterfly-api-config","version":2,"bocha":{"apiKey":"  "}}"#,
                        #"{"format":"paperbutterfly-api-config","version":1,"bocha":{"apiKey":"test-bocha"}}"#] {
            XCTAssertThrowsError(try APIConfigTransfer.parse(invalid))
        }
    }

    func testImportsAndroidV1WithOmittedDefaultsAndAndroidCapabilities() throws {
        let payload = try APIConfigTransfer.parse(#"""
        {"format":"paperbutterfly-api-config","version":1,"providers":[{
          "name":"Local","baseUrl":"http://localhost:8080/v1",
          "models":[{"modelIdentifier":"basic","displayName":"Basic"},
                    {"modelIdentifier":"vision","displayName":"Vision","capabilities":15,"isDefault":true}]
        }]}
        """#)
        let provider = try XCTUnwrap(payload.providers.first)
        XCTAssertEqual(provider.type, .openAICompatible)
        XCTAssertEqual(provider.apiKey, "")
        XCTAssertEqual(provider.models[0].modelCapabilities, [])
        XCTAssertNil(provider.models[0].contextWindowTokens)
        XCTAssertEqual(provider.models[1].modelCapabilities, [.vision, .streaming, .tools])
        XCTAssertTrue(provider.models[1].isDefault)
        XCTAssertTrue(payload.mediaModels.entries.isEmpty)
    }

    func testImportsAndroidMediaOnlyUsingSeparateEndpointsAndKeys() throws {
        let payload = try APIConfigTransfer.parse(#"""
        {"format":"paperbutterfly-api-config","version":2,"mediaModels":{
          "image":{"baseUrl":"https://stills.example/v1","modelIdentifier":"stills","apiKey":"image-test","apiFormat":"openai_compatible"},
          "video":{"baseUrl":"https://motion.example/v3","modelIdentifier":"motion","apiKey":"video-test"}
        }}
        """#)
        XCTAssertTrue(payload.providers.isEmpty)
        XCTAssertEqual(payload.mediaModels.image?.apiKey, "image-test")
        XCTAssertEqual(payload.mediaModels.image?.imageFormat, .openAICompatible)
        XCTAssertEqual(payload.mediaModels.video?.apiKey, "video-test")
        XCTAssertEqual(payload.mediaModels.video?.imageFormat, .ark)
        XCTAssertEqual(try APIConfigTransfer.parse(payload.clipboardText()), payload)
    }

    func testExportsAndroidWireValuesAndChatOnlyVersion() throws {
        let model = APIConfigTransfer.Model(modelIdentifier: "vision", displayName: "Vision", capabilities: .multimodal,
                                            isDefault: true, contextWindowTokens: 131_072)
        let provider = APIConfigTransfer.Provider(name: "QA", type: .openAICompatible, baseUrl: "https://chat.example/v1",
                                                  apiKey: "chat-test", models: [model])
        let encoded = try APIConfigTransfer(providers: [provider]).clipboardText()
        let decoded = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(encoded.utf8)) as? [String: Any])
        XCTAssertEqual(decoded["version"] as? Int, 1)
        XCTAssertNil(decoded["mediaModels"])
        let providers = try XCTUnwrap(decoded["providers"] as? [[String: Any]])
        XCTAssertEqual(providers.first?["providerType"] as? String, "openai_compatible")
        let models = try XCTUnwrap(providers.first?["models"] as? [[String: Any]])
        XCTAssertEqual(models.first?["capabilities"] as? Int, 7)
        XCTAssertEqual(models.first?["isDefault"] as? Bool, true)
        XCTAssertEqual(models.first?["contextWindowTokens"] as? Int, 131_072)
        XCTAssertEqual(try APIConfigTransfer.parse(encoded).providers.first?.models.first?.contextWindowTokens, 131_072)
    }

    func testValidatesVideoOnlyAndRejectsUnsupportedFormats() throws {
        let payload = try APIConfigTransfer.parse(#"""
        {"format":"paperbutterfly-api-config","version":2,"mediaModels":{
          "video":{"baseUrl":"https://motion.example/v3","modelIdentifier":"motion"}
        }}
        """#)
        XCTAssertNil(payload.mediaModels.image)
        XCTAssertNil(payload.mediaModels.video?.apiKey)
        XCTAssertThrowsError(try APIConfigTransfer.parse(#"""
        {"format":"paperbutterfly-api-config","version":2,"mediaModels":{
          "video":{"baseUrl":"https://motion.example/v3","modelIdentifier":"motion","apiFormat":"openai_compatible"}
        }}
        """#))
    }
}
