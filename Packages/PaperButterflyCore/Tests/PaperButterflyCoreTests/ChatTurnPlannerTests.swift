import XCTest
@testable import PaperButterflyCore

final class ChatTurnPlannerTests: XCTestCase {
    func testInformationRequestsAndWidgetsStayInChat() {
        for text in [
            "现在有哪些生图模型？", "生成视频怎么收费？", "帮我画一张用户登录流程图",
            "别生成图片，告诉我怎么写提示词", "生成视频的提示词应该怎么写", "请给我找几张猫的照片",
            "做一份视频内容总结", "生成图片分析报告", "Create a video script about penguins",
            "What are the best models to generate a video?", "刚才那个提示词怎么样？", "画图教程怎么写？",
            "按刚才的设定画一张，先不要实际生成图片，只给我提示词。", "Create it in a spreadsheet"
        ] {
            guard case .reply = ChatTurnPlanner.plan(text) else {
                XCTFail("Expected a chat reply for \(text)")
                continue
            }
        }
    }

    func testCapabilityQuestionUsesApplicationSettingsWithoutRunningCreation() {
        for text in ["你自己没有绘图工具吗", "那你能直接生成图片吗？", "Do you have a drawing tool?"] {
            XCTAssertEqual(ChatTurnPlanner.plan(text), .mediaAvailability(.image), text)
        }
        XCTAssertEqual(ChatTurnPlanner.plan("你能生成视频吗？"), .mediaAvailability(.video))

        let media = ChatMediaAvailability(imageConfigured: true, videoConfigured: false)
        XCTAssertTrue(media.reply(for: .image).contains("可以在这段对话里直接生成图片"))
        XCTAssertTrue(media.reply(for: .video).contains("还没有可用的视频配置"))
        let history = ChatTurnContext(mediaAvailability: media).apply(to: [
            ChatMessage(role: .system, content: [.text("你是一个角色扮演助手。")]),
            ChatMessage(role: .user, content: [.text("你还有哪些能力？")])
        ], webSearchEnabled: false)
        guard case .text(let system)? = history.first?.content.first else { return XCTFail("Missing app instructions.") }
        XCTAssertTrue(system.contains("已配置生图模型"))
        XCTAssertTrue(system.contains("视频模型尚未配置"))
    }

    func testCreationFollowUpsUseTheConversationDescription() throws {
        for text in [
            "按刚才的角色设定画一张", "按刚才那个画", "就按上面那段描述出一张图吧", "把刚才那个提示词画出来",
            "那你画张你自己的照片吧", "给我发一张你的自拍", "按你写的提示词画一张", "把它画出来", "Draw it"
        ] {
            let plan = try creation(ChatTurnPlanner.plan(text))
            XCTAssertEqual(plan.steps, [.image(references: .automatic)], text)
            XCTAssertTrue(plan.usesConversationContext, text)
            XCTAssertNil(plan.resolvedPrompt("NONE", request: text))
            XCTAssertNil(plan.resolvedPrompt("\"NONE\"", request: text))
            XCTAssertNil(plan.resolvedPrompt("`NONE`。", request: text))
            XCTAssertEqual(plan.resolvedPrompt("银色雨衣，望向港口。", request: text), "画面设定\n银色雨衣，望向港口。\n\n当前要求\n\(text)")
        }
        let standalone = try creation(ChatTurnPlanner.plan("画一张海报"))
        XCTAssertFalse(standalone.usesConversationContext)
    }

    func testReadOnlyPreparationPreservesImageAndPageRouting() throws {
        let image = try XCTUnwrap(URL(string: "https://example.org/photo.jpg"))
        let article = try XCTUnwrap(URL(string: "https://example.org/article"))
        guard case .reply(let reply) = ChatTurnPlanner.plan("对比并描述图片 \(image) ，再看看 \(article)") else {
            return XCTFail("Expected a chat reply.")
        }
        XCTAssertEqual(reply.displayImages.map(\.url), [image])
        XCTAssertEqual(reply.pageLinks, [article])
        XCTAssertNil(reply.imageLookup)
        XCTAssertTrue(reply.inspectImages)
        XCTAssertTrue(reply.compareImages)

        guard case .reply(let search) = ChatTurnPlanner.plan("帮我找两张鸟的照片") else {
            return XCTFail("Expected a read-only image search.")
        }
        XCTAssertEqual(search.imageLookup?.query, "鸟的照片")
    }

    func testConversationalRequestsForExistingPicturesUseTheGalleryWithoutCreatingMedia() throws {
        let inputs = [
            ("能照几张哆啦 A 梦的照片给我看吗", "哆啦 A 梦的照片", 6),
            ("你为什么不联网搜索哆啦 A 梦然后用展示图片的组件展示给我呢", "哆啦 A 梦 图片", 6),
            ("随便展示一张照片给我", "自然风景 照片", 1)
        ]
        for (text, expectedQuery, count) in inputs {
            guard case .reply(let route) = ChatTurnPlanner.plan(text) else {
                return XCTFail("Expected image lookup for \(text)")
            }
            let lookup = try XCTUnwrap(route.imageLookup, text)
            XCTAssertEqual(lookup.query, expectedQuery)
            XCTAssertEqual(lookup.count, count)
            XCTAssertTrue(lookup.imagesOnly)
        }
        XCTAssertEqual(ChatWebImage.lookup(in: "找三张鸟的照片，顺便讲讲它们的习性")?.imagesOnly, false)
        XCTAssertEqual(ChatWebImage.lookup(in: "找三张鸟的照片，它们有多大？")?.imagesOnly, false)
    }

    func testCreationSetsReferencePolicyWithoutReusingAnUnrelatedImage() throws {
        let image = try XCTUnwrap(URL(string: "https://example.org/previous.jpg"))
        let route = ChatTurnPlanner.plan("那你能画一个姬小满伸懒腰的图片吗？") {
            XCTFail("Do not look up previous images for a new subject.")
            return [.web(image)]
        }
        XCTAssertEqual(try creation(route).steps, [.image(references: .automatic)])
        XCTAssertEqual(try creation(ChatTurnPlanner.plan("先找角色官方参考图，再画一张竖版插画")).steps,
                       [.image(references: .search)])
        XCTAssertEqual(try creation(ChatTurnPlanner.plan("画一只猫，不要搜索参考图")).steps,
                       [.image(references: .none)])
    }

    func testResearchBeforeCreationRunsThroughTheModelToolLoop() {
        let text = "先核对官方配色，再生成一张海报"
        guard case .reply = ChatTurnPlanner.plan(text) else { return XCTFail("The research must run first.") }
        XCTAssertTrue(ChatTurnPlanner.allowsModelCreation(text, previousReply: nil))
        XCTAssertFalse(ChatTurnPlanner.allowsModelCreation("先核对官方配色，再生成海报的提示词", previousReply: nil))
    }

    func testVisualQuestionsAndVideoUseTheSameDisplayedOrdinal() throws {
        let gallery = (1...6).map { ChatImageReference.web(URL(string: "https://example.org/\($0).png")!) }
        guard case let .reply(question) = ChatTurnPlanner.plan("第六张有什么特点？", latestImages: { gallery }) else {
            return XCTFail("Expected a question about the gallery.")
        }
        XCTAssertEqual(question.referencedImages, [gallery[5]])
        XCTAssertNil(question.imageLookup)
        for text in ["让第六张图动起来", "把第六张图做成视频", "只把第六张图做成视频", "Animate the sixth photo"] {
            XCTAssertEqual(try creation(ChatTurnPlanner.plan(text, latestImages: { gallery })).steps, [.imageToVideo(input: .assets([gallery[5]]))], text)
        }
        XCTAssertEqual(try creation(ChatTurnPlanner.plan("让第七张图动起来", latestImages: { gallery })).steps, [.imageToVideo(input: .missing)])
        let current = UUID()
        XCTAssertEqual(try creation(ChatTurnPlanner.plan("让第一张图动起来", attachments: [current], latestImages: { gallery })).steps,
                       [.imageToVideo(input: .assets([.attachment(current)]))])
        XCTAssertEqual(try creation(ChatTurnPlanner.plan("把上组第六张图做成视频", attachments: [current], latestImages: { gallery })).steps,
                       [.imageToVideo(input: .assets([gallery[5]]))])
        guard case let .reply(english) = ChatTurnPlanner.plan("What is in the second photo?", latestImages: { gallery }) else { return XCTFail() }
        XCTAssertEqual(english.referencedImages, [gallery[1]])
        XCTAssertEqual(ChatTurnPlanner.planTool(.animateImage, request: "用第二张和第四张图做视频", attachments: [], latestImages: { gallery }).steps,
                       [.imageToVideo(input: .assets([gallery[1], gallery[3]]))])
    }

    func testResolvesCurrentAndPreviousReferences() throws {
        let image = try XCTUnwrap(URL(string: "https://example.org/previous.jpg"))
        let attachment = UUID()
        let previous = ChatTurnPlanner.plan("把上一张变成视频") { [.web(image)] }
        XCTAssertEqual(try creation(previous).steps, [.imageToVideo(input: .assets([.web(image)]))])

        let current = ChatTurnPlanner.plan("参考这张图，画一张新封面", attachments: [attachment]) {
            XCTFail("The current attachment supplies the reference.")
            return [.web(image)]
        }
        XCTAssertEqual(try creation(current).steps, [.image(references: .input(.assets([.attachment(attachment)])))])
        XCTAssertEqual(try creation(ChatTurnPlanner.plan("把这段文字做成视频")).steps, [.textToVideo])
    }

    func testPreflightRequiresAllCapabilitiesBeforeRunningACompoundPlan() throws {
        let plan = try creation(ChatTurnPlanner.plan("先画一张海报，再让它动起来"))
        XCTAssertEqual(plan.steps, [.image(references: .automatic), .imageToVideo(input: .previousStep)])
        XCTAssertEqual(plan.preflightMessage(available: [.image]), "当前未配置图生视频能力，本轮还无法完成这个创作请求。")
        XCTAssertNil(plan.preflightMessage(available: [.image, .imageToVideo]))
        let withSearch = try creation(ChatTurnPlanner.plan("先找角色官方参考图，再画一张海报，最后让它动起来"))
        XCTAssertEqual(withSearch.steps, [.image(references: .search), .imageToVideo(input: .previousStep)])

        let missingImage = try creation(ChatTurnPlanner.plan("把上一张动起来"))
        XCTAssertEqual(missingImage.steps, [.imageToVideo(input: .missing)])
        XCTAssertEqual(missingImage.preflightMessage(available: [.imageToVideo]), "你想让哪张图动起来？请上传图片或贴上图片链接。")
    }

    private func creation(_ route: ChatTurnPlanner.Route) throws -> ChatCreationPlan {
        if case .creation(let plan) = route { return plan }
        return try XCTUnwrap(nil as ChatCreationPlan?, "Expected a creation plan.")
    }
}
