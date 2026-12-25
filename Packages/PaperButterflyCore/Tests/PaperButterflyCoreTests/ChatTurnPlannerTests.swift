import XCTest
@testable import PaperButterflyCore

final class ChatTurnPlannerTests: XCTestCase {

    func testEmbeddedImageSearchQuestionWaitsForToolChoice() throws {
        for text in ["为什么我在纸蝴蝶里能查网页，却搜不到图片？", "How does image search work in this app?"] {
            XCTAssertTrue(try XCTUnwrap(ChatWebImage.lookup(in: text)).deferToAgent)
        }
        for text in ["帮我找两张鸟的照片", "Find pictures of birds", "把刚才搜到的图展示出来"] {
            XCTAssertFalse(try XCTUnwrap(ChatWebImage.lookup(in: text)).deferToAgent)
        }
    }

    // ── 意图路由改为模型驱动后，plan() 只返回 .reply 或 .mediaAvailability ──

    func testAllIntentsNowReturnReplyForModelToDecide() {
        let creationRequests = [
            "按刚才的角色设定画一张", "画一张海报", "先找角色官方参考图，再画一张竖版插画",
            "让第六张图动起来", "先画一张海报，再让它动起来", "帮我找两张鸟的照片",
            "先核对官方配色，再生成一张海报"
        ]
        for text in creationRequests {
            guard case .reply = ChatTurnPlanner.plan(text) else {
                XCTFail("Expected Route.Reply for: \(text)")
                continue
            }
        }
    }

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

    func testImageLookupIsStillSetForSearchRequests() throws {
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

    func testVisualQuestionsAndImageSelectionStillWorkForReply() {
        // ImageSelection 保留：序号/单数/组引用解析不受影响
        let gallery = (1...6).map { ChatImageReference.web(URL(string: "https://example.org/\($0).png")!) }
        guard case let .reply(question) = ChatTurnPlanner.plan("第六张有什么特点？", latestImages: { gallery }) else {
            return XCTFail("Expected a question about the gallery.")
        }
        XCTAssertEqual(question.referencedImages, [gallery[5]])
        XCTAssertNil(question.imageLookup)

        guard case let .reply(english) = ChatTurnPlanner.plan("What is in the second photo?", latestImages: { gallery }) else { return XCTFail() }
        XCTAssertEqual(english.referencedImages, [gallery[1]])
    }

    func testPlanToolStillWorksForModelInitiatedCreation() throws {
        // planTool 供模型调用工具时使用，行为不变
        let gallery = (1...6).map { ChatImageReference.web(URL(string: "https://example.org/\($0).png")!) }
        let current = UUID()

        // 图生视频 — 序号选择
        XCTAssertEqual(
            ChatTurnPlanner.planTool(.animateImage, request: "让第六张图动起来", attachments: [], latestImages: { gallery }).steps,
            [.imageToVideo(input: .assets([gallery[5]]))])

        // 图生视频 — 当前附件
        XCTAssertEqual(
            ChatTurnPlanner.planTool(.animateImage, request: "让这张图动起来", attachments: [current], latestImages: { gallery }).steps,
            [.imageToVideo(input: .assets([.attachment(current)]))])

        // 生图 — 自动参考
        XCTAssertEqual(
            ChatTurnPlanner.planTool(.generateImage, request: "画一只猫", attachments: [], latestImages: { gallery }).steps,
            [.image(references: .automatic)])

        // 多图工具
        XCTAssertEqual(
            ChatTurnPlanner.planTool(.animateImage, request: "用第二张和第四张图做视频", attachments: [], latestImages: { gallery }).steps,
            [.imageToVideo(input: .assets([gallery[1], gallery[3]]))])

        // preflightMessage 仍然有效
        let plan = ChatCreationPlan(request: "先画后动", steps: [.image(references: .automatic), .imageToVideo(input: .previousStep)])
        XCTAssertEqual(plan.preflightMessage(available: [.image]), "当前未配置图生视频能力，本轮还无法完成这个创作请求。")
        XCTAssertNil(plan.preflightMessage(available: [.image, .imageToVideo]))

        // resolvedPrompt
        XCTAssertNil(plan.resolvedPrompt("NONE", request: "画一张"))
        XCTAssertEqual(plan.resolvedPrompt("银色雨衣，望向港口。", request: "画一张"), "画面设定\n银色雨衣，望向港口。\n\n当前要求\n画一张")
    }
}
