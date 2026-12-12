import Foundation
import XCTest
@testable import PaperButterflyCore

final class MediaGenerationTests: XCTestCase {
    @MainActor
    func testSixthDisplayedPhotoIsTheOnlyVideoInputAfterAVisualFollowUp() async throws {
        let lookup = try XCTUnwrap(ChatWebImage.lookup(in: "找六张滕王阁的照片"))
        XCTAssertEqual(lookup.count, 6)
        let images = try (1...6).map { try XCTUnwrap(ChatWebImage(url: "https://assets.example/\($0).jpg")) }
        let card = ChatImageCards(title: nil, layout: .gallery, items: [.init(image: 2, title: nil)], note: nil)
        let order = ChatImageCards.galleryOrder(images: images, cards: [card])
        let displayed = (order.remaining + order.inline).map { ChatImageReference.web($0.url) }
        let manifest = try XCTUnwrap(GalleryManifest.capture(messageId: "search-message", displayed: displayed))
        let candidates = images.map { ChatImageReference.web($0.url) }
        let visible = try XCTUnwrap(manifest.resolve(messageId: "search-message", available: candidates))
        let expected = [ChatImageReference.web(images[1].url)]
        guard case let .reply(inspection) = ChatTurnPlanner.plan("第六张图有什么特点？", latestImages: { visible }) else {
            return XCTFail("Expected visual follow-up")
        }
        XCTAssertEqual(inspection.referencedImages, expected)
        let request = "只把第六张图做成视频"
        let plan = ChatTurnPlanner.planTool(.animateImage, request: request, attachments: [], latestImages: { visible })
        guard case let .imageToVideo(.assets(selected)) = plan.steps.first else {
            return XCTFail("Expected image-to-video")
        }
        XCTAssertEqual(selected, expected)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MediaFixture.self]
        let client = try MediaGenerationClient(settings: .init(baseURL: "https://gallery-video.example/v3", model: "motion"),
                                              apiKey: "fixture", session: URLSession(configuration: configuration))
        let inputs = try selected.map { ref -> MediaGenerationClient.VideoReference in
            guard case let .web(url) = ref else { throw URLError(.badURL) }
            return .image(url.absoluteString)
        }
        let job = try await VideoCreationAgent { _, _ in "镜头缓慢推进" }
            .submit(request: request, brief: request, references: inputs, client: client) {}
        XCTAssertEqual(job.id, "gallery-task")
    }

    @MainActor
    func testImageAgentSearchesForNamedCharacterAndSendsOnlyReferenceBytesAndVisualDescription() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MediaFixture.self]
        let client = try MediaGenerationClient(settings: .init(baseURL: "https://image-agent.example/v3", model: "stills"),
                                               apiKey: "fixture", session: URLSession(configuration: configuration))
        let unrelated = try XCTUnwrap(ChatWebImage(url: "https://assets.example/robot.png", title: "其他机器人"))
        let reference = try XCTUnwrap(ChatWebImage(url: "https://assets.example/doraemon.png",
                                                   sourceURL: "https://official.example/character", title: "哆啦A梦 官方角色图"))
        var steps: [String] = []
        var activities: [ChatActivity] = []
        let planner = ImageReferencePlanner(model: { instructions, input in
            XCTAssertTrue(instructions.contains("参考图规划器"))
            steps.append("plan")
            XCTAssertTrue(input.contains("哆啦A梦"))
            return #"{"prompt":"草地上挥手","subjects":[],"reference_query":null}"#
        }, search: { query in
            steps.append("search")
            XCTAssertTrue(query.contains("哆啦A梦"))
            return [unrelated, reference]
        }, sample: { image in
            steps.append("read")
            XCTAssertEqual(image, reference)
            return Data([1, 2, 3])
        }, emit: { activities.append($0) })
        let task = try await planner.prepare(request: "画一张哆啦A梦在草地上挥手", brief: "草地上挥手",
                                             references: .automatic, suppliedImages: [], format: .ark, canSearch: true)
        let agent = ImageCreationAgent { instructions, input in
            steps.append("rewrite")
            XCTAssertTrue(instructions.contains("生图子 Agent"))
            XCTAssertTrue(input.contains("参考图 1"))
            XCTAssertFalse(input.contains("哆啦A梦"))
            return "让 Ｄｏｒａｅｍｏｎ 在草地上挥手，保留蓝色圆形造型。"
        }
        let result = try await agent.run(task, format: .ark, client: client) {
            steps.append("submit")
        }
        guard case .link = result else { return XCTFail("Expected an image.") }
        XCTAssertEqual(steps, ["plan", "search", "read", "rewrite", "submit"])
        XCTAssertEqual(activities.map(\.state), [.running, .completed])
        XCTAssertEqual(activities.last?.results.first?.url.absoluteString, "https://official.example/character")
    }

    private let suzuyaPlan = #"{"prompt":"参考图中的角色正面半身像","subjects":[{"name":"铃屋什造","aliases":["铃屋什造","Juuzou Suzuya","鈴屋什造"],"query":"铃屋什造 东京喰种 官方 造型"}]}"#
    private let suzuyaRequest = "能给我画一张铃屋什造吗"

    @MainActor
    func testSuzuyaReferenceFallsBackToAliasAndSendsTheReadableMatchOnce() async throws {
        let unrelated = try XCTUnwrap(ChatWebImage(url: "https://assets.example/9.jpg", title: "东京喰种 海报"))
        let broken = try XCTUnwrap(ChatWebImage(url: "https://assets.example/1.jpg", title: "铃屋什造 正面"))
        var pageReference = try XCTUnwrap(ChatWebImage(url: unrelated.url.absoluteString, sourceURL: "https://official.example/23"))
        pageReference.sourcePageTitle = "Juuzou Suzuya character"
        let selected = pageReference
        let others = try (2...3).map { try XCTUnwrap(ChatWebImage(url: "https://assets.example/\($0).jpg", title: "铃屋什造")) }
        var queries: [String] = []
        var reads: [URL] = []
        var details = ChatResponseDetails()
        let plan = suzuyaPlan
        let planner = ImageReferencePlanner(model: { _, _ in plan }, search: { term in
            queries.append(term)
            switch term {
            case "铃屋什造 东京喰种 官方 造型": return []
            case "铃屋什造": return [unrelated, broken]
            case "Juuzou Suzuya": return [broken] + others + [selected]
            default: XCTFail("Unexpected search term"); return []
            }
        }, sample: { image in
            reads.append(image.url)
            if image == broken { throw URLError(.cannotDecodeContentData) }
            return image == selected ? Data([1, 2, 3]) : nil
        }, emit: { details.recordResearchActivity($0) })
        let prepared = try await planner.prepare(request: suzuyaRequest, brief: suzuyaRequest, references: .automatic,
                                                 suppliedImages: [], format: .ark, canSearch: true)
        XCTAssertEqual(queries, ["铃屋什造 东京喰种 官方 造型", "铃屋什造", "Juuzou Suzuya"])
        XCTAssertEqual(reads, [broken.url] + others.map(\.url) + [selected.url])
        XCTAssertEqual(details.activitySummary, "搜索 3 次")
        XCTAssertEqual(details.activityTimeline.count, 1)
        XCTAssertEqual(details.activityTimeline[0].queries, queries)
        XCTAssertEqual(details.activityTimeline[0].results.first?.title, selected.sourcePageTitle)

        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MediaFixture.self]
        let client = try MediaGenerationClient(settings: .init(baseURL: "https://suzuya.example/v3", model: "stills"),
                                               apiKey: "fixture", session: URLSession(configuration: configuration))
        var submissions = 0
        _ = try await ImageCreationAgent { _, _ in "参考图中的角色正面半身像" }.run(prepared, format: .ark, client: client) {
            submissions += 1
        }
        XCTAssertEqual(submissions, 1)
    }

    @MainActor
    func testReferenceFailuresReportNoResultsNoIdentityOrUnreadableBytes() async throws {
        let wrong = try XCTUnwrap(ChatWebImage(url: "https://assets.example/other.jpg", title: "东京喰种 海报"))
        let matches = try (1...6).map { try XCTUnwrap(ChatWebImage(url: "https://assets.example/\($0).jpg", title: "铃屋什造")) }
        let cases: [([ChatWebImage], Int, Int, String)] = [
            ([], 3, 0, "参考图搜索没有返回图片。"),
            ([wrong], 3, 0, "搜索结果中没有可核对角色名称或别名的参考图。"),
            (matches, 1, 6, "找到了参考图，但未能读取图片内容。")
        ]
        let plan = suzuyaPlan
        for (results, expectedQueries, expectedSamples, message) in cases {
            var searches = 0
            var reads = 0
            var details = ChatResponseDetails()
            let planner = ImageReferencePlanner(model: { _, _ in plan }, search: { _ in
                searches += 1
                return results
            }, sample: { _ in reads += 1; return nil }, emit: { details.recordResearchActivity($0) })
            do {
                _ = try await planner.prepare(request: suzuyaRequest, brief: suzuyaRequest, references: .automatic,
                                              suppliedImages: [], format: .ark, canSearch: true)
                XCTFail("Expected reference failure")
            } catch let error as MediaGenerationClient.Failure {
                XCTAssertEqual(error.localizedDescription, message)
            }
            XCTAssertEqual(searches, expectedQueries)
            XCTAssertEqual(reads, expectedSamples)
            XCTAssertEqual(details.activityTimeline.last?.errorCode, message)
        }
    }

    @MainActor
    func testReferenceSearchPropagatesCancellationAndServiceErrorsImmediately() async throws {
        let image = try XCTUnwrap(ChatWebImage(url: "https://assets.example/character.jpg", title: "铃屋什造"))
        let plan = suzuyaPlan
        for cancelOnRead in [false, true] {
            var queries = 0
            var events: [ChatActivity.State] = []
            let planner = ImageReferencePlanner(model: { _, _ in plan }, search: { _ in
                queries += 1
                guard cancelOnRead else { throw URLError(.notConnectedToInternet) }
                return [image]
            }, sample: { _ in throw CancellationError() }, emit: { events.append($0.state) })
            do {
                _ = try await planner.prepare(request: suzuyaRequest, brief: suzuyaRequest, references: .automatic,
                                              suppliedImages: [], format: .ark, canSearch: true)
                XCTFail("Expected interruption")
            } catch {
                if cancelOnRead { XCTAssertTrue(error is CancellationError) }
                else { XCTAssertEqual((error as? URLError)?.code, .notConnectedToInternet) }
            }
            XCTAssertEqual(queries, 1)
            XCTAssertEqual(events, cancelOnRead ? [.running] : [.running, .failed])
        }
    }

    @MainActor
    func testImageAgentStopsBeforeGenerationIfNamedReferenceCannotBeFound() async throws {
        for canSearch in [false, true] {
            let planner = ImageReferencePlanner(model: { _, _ in
                #"{"prompt":"跳进泳池","subjects":[{"name":"示例角色","aliases":["Example Character"],"query":"示例角色 官方造型"}],"reference_query":null}"#
            }, search: { _ in
                XCTAssertTrue(canSearch)
                return []
            }, sample: { _ in XCTFail("There is no matching reference."); return nil }, emit: { _ in })
            do {
                _ = try await planner.prepare(request: "画示例角色跳进泳池", brief: "跳进泳池", references: .automatic,
                                               suppliedImages: [], format: .ark, canSearch: canSearch)
                XCTFail("Expected the missing reference to stop the image task.")
            } catch let error as MediaGenerationClient.Failure {
                XCTAssertTrue(error.localizedDescription.contains("参考图"))
            }
        }
    }

    @MainActor
    func testVideoAgentPlansMotionAndKeepsExplicitSettingsAndInput() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MediaFixture.self]
        let client = try MediaGenerationClient(settings: .init(baseURL: "https://video-agent.example/v3", model: "motion"),
                                               apiKey: "fixture", session: URLSession(configuration: configuration))
        let agent = VideoCreationAgent { instructions, input in
            XCTAssertTrue(instructions.contains("视频子 Agent"))
            XCTAssertTrue(input.contains("9:16"))
            return "镜头从低处向上推，参考图中的主体逐渐展开翅膀。"
        }
        let task = try await agent.submit(request: "让这张图动起来，11 秒，9:16，静音", brief: "展开翅膀",
                                          references: [.image("https://assets.example/reference.png")], client: client) {}
        XCTAssertEqual(task.id, "task-agent")
    }

    func testImageAndVideoUseSeparateEndpointsAndCredentials() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MediaFixture.self]
        let session = URLSession(configuration: configuration)
        let stills = try MediaGenerationClient(settings: .init(baseURL: "https://stills.example/v3", model: "still-model"),
                                               apiKey: "fixture-still", session: session)
        let motion = try MediaGenerationClient(settings: .init(baseURL: "https://motion.example/v3", model: "motion-model"),
                                               apiKey: "fixture-motion", session: session)

        let result = try await stills.image(prompt: "A paper crane", references: ["https://assets.example/reference.png"],
                                            format: .ark, transparent: true)
        guard case .link(let image) = result else { return XCTFail("Expected a generated image URL.") }
        let task = try await motion.submitVideo(prompt: "Animate the paper crane", references: [
            .image(image.absoluteString), .video("https://assets.example/motion.mp4"), .audio("https://assets.example/tune.mp3")
        ], ratio: "16:9", duration: 11, generateAudio: true)
        var history = ChatResponseDetails()
        history.videoTask = task
        let restored = try JSONDecoder().decode(ChatResponseDetails.self, from: JSONEncoder().encode(history))
        let saved = try XCTUnwrap(restored.videoTask)
        guard case .succeeded(let url) = try await motion.videoState(saved) else { return XCTFail("Expected recovered video result.") }
        XCTAssertEqual(url.absoluteString, "https://assets.example/result.mp4")
    }

    func testCompatibleImagesUseTheirOwnFormat() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MediaFixture.self]
        let client = try MediaGenerationClient(settings: .init(baseURL: "https://compatible.example/v1", model: "generic-image"),
                                               apiKey: "fixture-compatible", session: URLSession(configuration: configuration))
        guard case .bytes(let image) = try await client.image(prompt: "A paper crane", references: [], format: .openAICompatible,
                                                             transparent: false) else { return XCTFail("Expected embedded image data.") }
        XCTAssertEqual(image, Data([1, 2, 3]))
    }
}

private final class MediaFixture: URLProtocol, @unchecked Sendable {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}

    override func startLoading() {
        do {
            let url = try XCTUnwrap(request.url)
            let body = request.httpMethod == "POST" ? try requestJSON() : [:]
            let response: String
            switch (url.host, url.path) {
            case ("gallery-video.example", "/v3/contents/generations/tasks"):
                let items = try XCTUnwrap(body["content"] as? [[String: Any]])
                XCTAssertEqual(items.compactMap { ($0["image_url"] as? [String: String])?["url"] },
                               ["https://assets.example/2.jpg"])
                response = #"{"id":"gallery-task"}"#
            case ("suzuya.example", "/v3/images/generations"):
                XCTAssertEqual(body["image"] as? String, "data:image/jpeg;base64,AQID")
                XCTAssertEqual(body["prompt"] as? String, "参考图中的角色正面半身像")
                response = #"{"data":[{"url":"https://assets.example/result.png"}]}"#
            case ("image-agent.example", "/v3/images/generations"):
                let prompt = try XCTUnwrap(body["prompt"] as? String)
                XCTAssertEqual(prompt, "让 参考图中的角色 在草地上挥手,保留蓝色圆形造型。")
                XCTAssertEqual(body["image"] as? String, "data:image/jpeg;base64,AQID")
                response = #"{"data":[{"url":"https://assets.example/result.png"}]}"#
            case ("video-agent.example", "/v3/contents/generations/tasks"):
                XCTAssertEqual(body["duration"] as? Int, 11)
                XCTAssertEqual(body["ratio"] as? String, "9:16")
                XCTAssertEqual(body["generate_audio"] as? Bool, false)
                let items = try XCTUnwrap(body["content"] as? [[String: Any]])
                XCTAssertTrue((items.first?["text"] as? String)?.contains("展开翅膀") == true)
                XCTAssertEqual((items.last?["image_url"] as? [String: String])?["url"], "https://assets.example/reference.png")
                response = #"{"id":"task-agent"}"#
            case ("stills.example", "/v3/images/generations"):
                XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture-still")
                XCTAssertEqual(body["model"] as? String, "still-model")
                XCTAssertEqual(body["image"] as? String, "https://assets.example/reference.png")
                XCTAssertEqual(body["background"] as? String, "transparent")
                response = #"{"data":[{"url":"https://assets.example/result.png"}]}"#
            case ("motion.example", "/v3/contents/generations/tasks"):
                XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture-motion")
                XCTAssertEqual(body["model"] as? String, "motion-model")
                XCTAssertEqual(body["duration"] as? Int, 11)
                let content = try XCTUnwrap(body["content"] as? [[String: Any]])
                XCTAssertEqual(content.compactMap { $0["role"] as? String }, ["reference_image", "reference_video", "reference_audio"])
                response = #"{"id":"task-test"}"#
            case ("motion.example", "/v3/contents/generations/tasks/task-test"):
                XCTAssertEqual(request.httpMethod, "GET")
                XCTAssertEqual(request.value(forHTTPHeaderField: "Authorization"), "Bearer fixture-motion")
                response = #"{"status":"succeeded","content":{"video_url":"https://assets.example/result.mp4"}}"#
            case ("compatible.example", "/v1/images/generations"):
                XCTAssertEqual(body["size"] as? String, "1024x1024")
                XCTAssertNil(body["watermark"])
                response = #"{"data":[{"b64_json":"AQID"}]}"#
            default:
                throw URLError(.badURL)
            }
            let http = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil))
            client?.urlProtocol(self, didReceive: http, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(response.utf8))
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    private func requestJSON() throws -> [String: Any] {
        var bytes = request.httpBody ?? Data()
        if bytes.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 4_096)
            while true {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count < 0 { throw URLError(.cannotDecodeContentData) }
                if count == 0 { break }
                bytes.append(contentsOf: buffer.prefix(count))
            }
        }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: bytes) as? [String: Any])
    }
}
