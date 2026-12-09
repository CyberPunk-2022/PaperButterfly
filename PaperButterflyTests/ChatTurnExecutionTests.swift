import SwiftData
import SwiftUI
import Synchronization
import UIKit
import XCTest
@testable import PaperButterflyCore
@testable import PaperButterfly

@MainActor
final class ChatTurnExecutionTests: XCTestCase {
    func testDraftConversationIsSavedWithItsFirstTurn() async throws {
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor, isDraft: true)
        let readback = ModelContext(store)
        controller.draft = " "
        controller.send(history: [])
        XCTAssertEqual(try readback.fetchCount(FetchDescriptor<ConversationEntity>()), 0)
        XCTAssertEqual(try readback.fetchCount(FetchDescriptor<MessageEntity>()), 0)

        controller.draft = "首条消息"
        controller.send(history: [])
        let conversation = try XCTUnwrap(readback.fetch(FetchDescriptor<ConversationEntity>()).first)
        let turn = try XCTUnwrap(executor.turns.first)
        XCTAssertEqual(conversation.id, turn.user.conversationID)
        XCTAssertEqual(try readback.fetchCount(FetchDescriptor<MessageEntity>()), 2)
        controller.stop()
        try await waitUntilIdle(controller)
    }

    func testRewriteChangesCharacterReplyInPlace() throws {
        let profile = CharacterProfileEntity(name: "馆长", setting: "守夜", greeting: "欢迎。", scene: "", avatar: nil, background: nil)
        let (store, controller) = try makeSession(executor: RecordingExecutor(), character: profile)
        let context = store.mainContext
        let original = try XCTUnwrap(context.fetch(FetchDescriptor<MessageEntity>()).first)
        let user = MessageEntity(conversationID: profile.id, role: .user, text: "你是谁？")
        let reply = MessageEntity(conversationID: profile.id, parentMessageID: user.id, role: .assistant,
                                  text: "我是馆长。", clientRequestID: UUID())
        let later = MessageEntity(conversationID: profile.id, role: .user, text: "请继续。")
        for message in [user, reply, later] { context.insert(message) }
        try context.save()
        let createdAt = reply.createdAt

        XCTAssertThrowsError(try controller.rewriteCharacterReply(original, text: "另一段开场白"))
        XCTAssertThrowsError(try controller.rewriteCharacterReply(reply, text: " \n"))
        try controller.rewriteCharacterReply(reply, text: "我是夜间管理员。")

        let stored = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>(sortBy: [SortDescriptor(\.createdAt)]))
        XCTAssertEqual(stored.map(\.id), [original.id, user.id, reply.id, later.id])
        XCTAssertEqual(stored[2].createdAt, createdAt)
        XCTAssertEqual(stored[2].text, "我是夜间管理员。")
        XCTAssertEqual(stored[3].text, "请继续。")
        let request = controller.makeRequestMessages(history: Array(stored.dropLast()), currentUserMessage: stored[3])
        XCTAssertEqual(request[request.count - 2].content, [.text("我是夜间管理员。")])
    }

    func testDeletingCharacterCleansOnlyItsHistoryAndFiles() throws {
        let profile = CharacterProfileEntity(name: "馆长", setting: "守夜", greeting: "欢迎。", scene: "", avatar: nil, background: nil)
        let other = CharacterProfileEntity(name: "店长", setting: "卖书", greeting: "你好。", scene: "", avatar: nil, background: nil)
        let (store, _) = try makeSession(executor: RecordingExecutor(), character: profile)
        let context = store.mainContext
        let model = try XCTUnwrap(context.fetch(FetchDescriptor<ModelProfileEntity>()).first)
        let selectedID = profile.id
        let otherID = other.id
        context.insert(other)
        _ = try other.openConversation(modelID: model.id, in: context)

        let base = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        let selectedFolder = base.appendingPathComponent("MessageAttachments").appendingPathComponent(selectedID.uuidString)
        let otherFolder = base.appendingPathComponent("MessageAttachments").appendingPathComponent(otherID.uuidString)
        for folder in [selectedFolder, otherFolder] {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            try Data([1]).write(to: folder.appendingPathComponent("fixture.jpg"))
        }
        defer { [selectedID, otherID].forEach(ImageAttachmentStore.removeConversationFiles) }

        try profile.deleteWithChat(in: context)
        let reread = ModelContext(store)
        XCTAssertEqual(try reread.fetch(FetchDescriptor<CharacterProfileEntity>()).map(\.id), [otherID])
        XCTAssertEqual(try reread.fetch(FetchDescriptor<ConversationEntity>()).map(\.id), [otherID])
        XCTAssertEqual(try reread.fetch(FetchDescriptor<MessageEntity>()).map(\.conversationID), [otherID])
        XCTAssertFalse(FileManager.default.fileExists(atPath: selectedFolder.path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: otherFolder.path))
    }

    func testSingleMessagePhotoUsesThumbnailWidth() throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString).appendingPathExtension("png")
        defer { try? FileManager.default.removeItem(at: file) }
        let data = UIGraphicsImageRenderer(size: CGSize(width: 40, height: 80)).pngData { context in
            UIColor.blue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 40, height: 80))
        }
        try data.write(to: file)
        let photos = MessageImageGrid(attachments: [PersistedMessageImageAttachment(fileURL: file)])
        let view = UIHostingController(rootView: photos)
        XCTAssertEqual(view.sizeThatFits(in: CGSize(width: 360, height: 240)).width, 88, accuracy: 1)
    }

    func testEditingRoleKeepsPastMessagesAndChangesTheActiveRequestModel() async throws {
        let profile = CharacterProfileEntity(
            name: "夜班馆长", setting: "图书馆", greeting: "晚上好。", scene: "外面下着雨。",
            avatar: nil, background: nil
        )
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor, character: profile)
        let context = store.mainContext
        let originalModel = try XCTUnwrap(context.fetch(FetchDescriptor<ModelProfileEntity>()).first)
        let profileConversation = try XCTUnwrap(profile.savedConversation(in: context))
        let opening = try XCTUnwrap(context.fetch(FetchDescriptor<MessageEntity>()).first)
        opening.text = "> 外面下着雨。\n\n晚上好。"
        profile.modelProfileID = nil
        let priorUser = MessageEntity(conversationID: profile.id, role: .user, text: "你好。")
        let priorReply = MessageEntity(conversationID: profile.id, role: .assistant, text: "> 可以进来。", clientRequestID: UUID())
        context.insert(priorUser)
        context.insert(priorReply)
        try context.save()

        _ = try profile.openConversation(modelID: UUID(), in: context)
        XCTAssertEqual(opening.text, "晚上好。")
        XCTAssertEqual(profile.modelProfileID, originalModel.id)
        let provider = ProviderProfileEntity(name: "Other", providerType: .openAICompatible, baseURLString: "https://other.invalid")
        let model = ModelProfileEntity(providerID: provider.id, displayName: "Other", modelIdentifier: "edited")
        context.insert(provider)
        context.insert(model)
        profile.name = "新馆长"
        profile.setting = "每天黎明开放。"
        profile.scene = "雨已经停了。"
        profile.greeting = "早上好。"
        profile.behaviorGuidelines = "不代替访客说话。"
        profile.storyOutline = "等访客决定后再开启档案室。"
        profile.modelProfileID = model.id
        profile.avatar = Data([9])
        try profile.updateConversation(profileConversation, in: context)
        try context.save()
        controller.useSavedModel(model, provider: provider)

        let reread = ModelContext(store)
        let savedProfile = try XCTUnwrap(reread.fetch(FetchDescriptor<CharacterProfileEntity>()).first)
        XCTAssertEqual(savedProfile.modelProfileID, model.id)
        XCTAssertEqual(savedProfile.name, "新馆长")
        XCTAssertEqual(savedProfile.greeting, "早上好。")
        XCTAssertEqual(savedProfile.avatar, Data([9]))
        XCTAssertEqual(savedProfile.behaviorGuidelines, "不代替访客说话。")
        XCTAssertEqual(savedProfile.storyOutline, "等访客决定后再开启档案室。")
        XCTAssertEqual(opening.text, "晚上好。")
        XCTAssertEqual(priorReply.text, "> 可以进来。")
        XCTAssertEqual(profileConversation.title, "新馆长")
        controller.draft = "我来借书。"
        let history = [opening, priorUser, priorReply]
        controller.send(history: history)
        let sent = try XCTUnwrap(executor.turns.last)
        XCTAssertEqual(sent.model.id, model.id)
        XCTAssertEqual(sent.provider.id, provider.id)
        let wireMessages = controller.makeRequestMessages(history: history, currentUserMessage: sent.user)
        guard case let .text(system) = wireMessages.first?.content.first else {
            return XCTFail("缺少新角色设定")
        }
        XCTAssertTrue(system.contains("每天黎明开放。"))
        XCTAssertTrue(system.contains("雨已经停了。"))
        XCTAssertTrue(system.contains("AI 行为准则\n不代替访客说话。"))
        XCTAssertTrue(system.contains("等访客决定后再开启档案室。"))
        XCTAssertTrue(system.contains("晚上好。"))
        XCTAssertFalse(system.contains("外面下着雨。"))
        controller.stop()
        try await waitUntilIdle(controller)
        profile.behaviorGuidelines = nil
        profile.storyOutline = nil
        try profile.updateConversation(profileConversation, in: context)
        try context.save()
        let cleared = controller.makeRequestMessages(history: history, currentUserMessage: sent.user)
        guard case let .text(clearedSystem) = cleared.first?.content.first else {
            return XCTFail("缺少角色系统提示")
        }
        XCTAssertFalse(clearedSystem.contains("AI 行为准则"))
        XCTAssertFalse(clearedSystem.contains("故事发展大纲"))
        XCTAssertTrue(clearedSystem.contains("括号内的动作、神态和心理描写使用第一人称"))
    }

    func testCharacterOpeningPersistsAndOutgoingChatOmitsOpenUIInBothGlobalStates() async throws {
        let previous = UserDefaults.standard.object(forKey: GenerativeUIPreferences.enabled)
        defer { UserDefaults.standard.set(previous, forKey: GenerativeUIPreferences.enabled) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ProfileReplyHTTPFixture.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let storeURL = folder.appendingPathComponent("chat.store")
        let profile = CharacterProfileEntity(
            name: "馆长", setting: "只在午夜开放的图书馆", greeting: "你来还哪一本书？",
            scene: "门上的银铃响了。", avatar: Data([1, 2]), background: Data([3, 4]),
            behaviorGuidelines: "只描述自己的动作。\n保持简短。", storyOutline: "先敲门，再寻找地图。"
        )
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
            baseURL: "https://api.deepseek.com/v1", modelID: "deepseek-flash", storeURL: storeURL, character: profile)
        let address = profile.id
        let model = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<ModelProfileEntity>()).first)
        XCTAssertEqual(try profile.openConversation(modelID: model.id, in: store.mainContext).id, address)
        for enabled in [false, true] {
            UserDefaults.standard.set(enabled, forKey: GenerativeUIPreferences.enabled)
            ProfileReplyHTTPFixture.state.withLock { $0 = .init(png: Data(), forcesCard: true) }
            let history = try store.mainContext.fetch(FetchDescriptor<MessageEntity>(sortBy: [SortDescriptor(\.createdAt)]))
            controller.draft = "我来借书。"
            controller.send(history: history)
            try await waitUntilIdle(controller)
            let observed = ProfileReplyHTTPFixture.state.withLock { $0 }
            XCTAssertTrue(observed.system.contains(profile.systemPrompt))
            XCTAssertFalse(observed.system.contains("openui-lang"))
            XCTAssertTrue(observed.system.contains(profile.scene))
            XCTAssertTrue(observed.system.contains(profile.greeting))
            XCTAssertTrue(observed.system.contains("AI 行为准则\n只描述自己的动作。\n保持简短。"))
            XCTAssertTrue(observed.system.contains("先敲门，再寻找地图。"))
            XCTAssertTrue(observed.system.contains("括号内的动作、神态和心理描写使用第一人称"))
            XCTAssertEqual(observed.firstDialogueRole, "user")
            XCTAssertFalse(observed.assistantHistory.contains(profile.greeting))
            XCTAssertEqual(observed.assistantHistory.count, enabled ? 1 : 0)
            let saved = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>(sortBy: [SortDescriptor(\.createdAt)])).last)
            XCTAssertEqual(saved.status, .completed)
            XCTAssertTrue(saved.text.contains("```openui-lang"))
            XCTAssertNil(saved.generativeReply)
        }

        let reopened = try PersistenceController.makeModelContainer(at: storeURL)
        let savedProfile = try XCTUnwrap(reopened.mainContext.fetch(FetchDescriptor<CharacterProfileEntity>()).first)
        XCTAssertEqual(savedProfile.id, address)
        XCTAssertEqual(savedProfile.avatar, Data([1, 2]))
        XCTAssertEqual(savedProfile.background, Data([3, 4]))
        XCTAssertEqual(savedProfile.behaviorGuidelines, profile.behaviorGuidelines)
        XCTAssertEqual(savedProfile.storyOutline, profile.storyOutline)
        let normalChats = try reopened.mainContext.fetch(FetchDescriptor<ConversationEntity>(
            predicate: #Predicate { $0.characterID == nil }
        ))
        XCTAssertTrue(normalChats.isEmpty)
        let persisted = try reopened.mainContext.fetch(FetchDescriptor<MessageEntity>())
        XCTAssertEqual(persisted.filter { $0.text == savedProfile.greeting }.count, 1)
    }

    func testProfileAndExplicitImageRepliesSaveVerifiedImages() async throws {
        let previous = UserDefaults.standard.object(forKey: GenerativeUIPreferences.enabled)
        defer { UserDefaults.standard.set(previous, forKey: GenerativeUIPreferences.enabled) }
        let credentials = KeychainCredentialStore(service: "test.profile-reply.\(UUID())")
        let cleanup = try await credentials.applyChanges([.init(id: WebResearchOptions.bochaCredentialID, apiKey: "fixture")])
        addTeardownBlock { _ = try await credentials.applyChanges(cleanup) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ProfileReplyHTTPFixture.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let png = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 80)).pngData { context in
            UIColor.blue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 80, height: 80))
        }

        let cases = [
            (question: "雾原真是谁", enabled: true, search: true, match: true),
            (question: "介绍一下雾原真", enabled: true, search: true, match: false),
            (question: "介绍一下雾原真，不要图片", enabled: true, search: false, match: false),
            (question: "雾原真是谁", enabled: false, search: false, match: false)
        ]
        for example in cases {
            UserDefaults.standard.set(example.enabled, forKey: GenerativeUIPreferences.enabled)
            ProfileReplyHTTPFixture.state.withLock { $0 = .init(png: png, match: example.match) }
            let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                       credentials: credentials, toolSession: transport,
                                                       baseURL: "https://api.deepseek.com/v1", modelID: "deepseek-flash")
            controller.draft = example.question
            controller.send(history: [])
            try await waitUntilIdle(controller)
            let reply = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
                .first { $0.role == .assistant })
            XCTAssertEqual(reply.status, .completed)
            let images = reply.responseDetails?.displayImages ?? []
            XCTAssertEqual(images.map(\.url.path), example.match ? ["/Makoto.Kirihara.official.png"] : [])
            XCTAssertEqual(images.map(\.portraitFor), example.match ? ["雾原真"] : [])
            XCTAssertEqual(GenerativeUICatalog.portraitSubject(reply.generativeReply)?.title, example.enabled ? "雾原真" : nil)
            XCTAssertEqual(reply.responseDetails?.galleryManifest?.orderedAssetIds.count ?? 0, example.match ? 1 : 0)
            let observed = ProfileReplyHTTPFixture.state.withLock { $0 }
            let expectedQuery = example.match ? "Kirihara Makoto 人物图片" : "雾原真 人物图片"
            XCTAssertEqual(observed.queries, example.search ? ["雾原真 百科", expectedQuery] : [])
            XCTAssertEqual(observed.usedProfilePrompt, example.enabled)
            XCTAssertFalse(observed.offeredPortrait)
            XCTAssertEqual(observed.downloadedPaths.sorted(), example.match ?
                           ["/Kirihara.Makoto.full.123.png", "/Makoto.Kirihara.official.png"] : [])
        }

        ProfileReplyHTTPFixture.state.withLock { $0 = .init(png: png) }
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                   credentials: credentials, toolSession: transport,
                                                   baseURL: "https://api.deepseek.com/v1", modelID: "deepseek-flash")
        controller.draft = "把雾原真的图片展示出来"
        controller.send(history: [])
        try await waitUntilIdle(controller)
        let reply = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
            .first { $0.role == .assistant })
        XCTAssertEqual(reply.status, .completed)
        XCTAssertEqual(reply.text, "找到 1 张相关图片。")
        XCTAssertEqual(reply.responseDetails?.displayImages.map(\.url.path), ["/valid"])
        XCTAssertEqual(reply.responseDetails?.galleryManifest?.orderedAssetIds.count, 1)
        XCTAssertEqual(ProfileReplyHTTPFixture.state.withLock { $0.queries }, ["雾原真的图片"])

        let history = try store.mainContext.fetch(FetchDescriptor<MessageEntity>(sortBy: [SortDescriptor(\.createdAt)]))
        controller.draft = "把刚才搜到的图展示出来"
        controller.send(history: history)
        try await waitUntilIdle(controller)
        let replay = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>(sortBy: [SortDescriptor(\.createdAt)])).last)
        XCTAssertEqual(replay.status, .completed)
        XCTAssertEqual(replay.responseDetails?.displayImages, reply.responseDetails?.displayImages)
        XCTAssertEqual(ProfileReplyHTTPFixture.state.withLock { $0.queries }, ["雾原真的图片"])
    }

    func testBochaConfigWritesKeychainAndOldConfigKeepsExistingKey() async throws {
        let (store, _) = try makeSession(executor: DirectTurnExecutor())
        let credentials = KeychainCredentialStore(service: "test.config-bocha.\(UUID())")
        let configStore = SettingsConfigStore(modelContext: store.mainContext, credentialStore: credentials)
        addTeardownBlock { try await credentials.deleteAPIKey(for: WebResearchOptions.bochaCredentialID) }
        let supplied = #"{"format":"paperbutterfly-api-config","version":2,"bocha":{"apiKey":" test-bocha "}}"#
        try await configStore.importConfig(APIConfigTransfer.parse(supplied))
        let key = try await credentials.apiKey(for: WebResearchOptions.bochaCredentialID)
        XCTAssertEqual(key, "test-bocha")
        let old = #"{"format":"paperbutterfly-api-config","version":1,"providers":[{"name":"Test","baseUrl":"https://example.invalid"}]}"#
        try await configStore.importConfig(APIConfigTransfer.parse(old))
        let exported = try await configStore.exportConfig()
        XCTAssertEqual(try APIConfigTransfer.parse(exported).bocha?.apiKey, "test-bocha")
    }

    func testPureImageSearchHandsFailureToModelForRetryOrExplanation() async throws {
        let credentials = KeychainCredentialStore(service: "test.image-search-recovery.\(UUID())")
        let cleanup = try await credentials.applyChanges([.init(id: WebResearchOptions.bochaCredentialID, apiKey: "fixture")])
        addTeardownBlock { _ = try await credentials.applyChanges(cleanup) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ImageSearchRecoveryHTTPFixture.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let png = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 80)).pngData { context in
            UIColor.blue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 80, height: 80))
        }

        for retry in [true, false] {
            ImageSearchRecoveryHTTPFixture.state.withLock {
                $0 = .init(retry: retry, png: png)
            }
            let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                       credentials: credentials, toolSession: transport)
            controller.draft = "你能找个雾原真的图给我看吗"
            controller.send(history: [])
            try await waitUntilIdle(controller)
            let reply = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
            let details = try XCTUnwrap(reply.responseDetails)
            XCTAssertEqual(reply.text, retry ? "找到 1 张相关图片。" : "有候选，但我无法获取可展示的图片。")
            XCTAssertEqual(details.visibleActivities.map(\.state), retry ? [.failed, .completed] : [.failed])
            XCTAssertEqual(details.visibleActivities.first?.errorCode, "相关候选图片暂时无法加载。")
            XCTAssertEqual(details.displayImages.count, retry ? 1 : 0)
            let observed = ImageSearchRecoveryHTTPFixture.state.withLock { $0 }
            XCTAssertEqual(observed.queries, retry ? ["雾原真的图", "霧原真 角色图"] : ["雾原真的图"])
            XCTAssertTrue(retry ? (2...3).contains(observed.chatRequests) : observed.chatRequests == 1)
        }
    }

    func testImageSearchChecksOnlyNeededCandidatesAndReusesCaptions() async throws {
        let credentials = KeychainCredentialStore(service: "test.image-search-caption.\(UUID())")
        let cleanup = try await credentials.applyChanges([.init(id: WebResearchOptions.bochaCredentialID, apiKey: "fixture")])
        addTeardownBlock { _ = try await credentials.applyChanges(cleanup) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ImageSearchRecoveryHTTPFixture.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let png = UIGraphicsImageRenderer(size: CGSize(width: 80, height: 80)).pngData { context in
            UIColor.blue.setFill()
            context.fill(CGRect(x: 0, y: 0, width: 80, height: 80))
        }

        let caption = "蓝色人物插画。"
        let match = #"{"summary":"\#(caption)","relevant":true}"#
        let reject = #"{"summary":"山路。","relevant":false}"#
        let unknown = #"{"summary":"只能看到远处轮廓。","relevant":null}"#
        let truncated = #"{"summary":"模型输出截断"#
        let cases: [(responses: [String?], download: [Int], vision: [Int], selected: [Int], captions: [String?], inspect: Bool)] = [
            ([match, match], [0], [0], [0], [caption], false),
            ([reject, match, match], [0, 1], [0, 1], [1], [caption], false),
            ([nil, match, match], [0, 1], [1], [1], [caption], false),
            ([unknown, match, match], [0, 1], [0, 1], [1], [caption], false),
            ([truncated, reject], [0, 1], [0, 1], [0], [nil], false),
            ([match, match, match], [0, 1], [0, 1], [0, 1], [caption, caption], true),
        ]
        let inspectionQuestion = "找两张雾原真的照片，并比较它们的色彩"
        for (index, scenario) in cases.enumerated() {
            ImageSearchRecoveryHTTPFixture.state.withLock {
                $0 = .init(png: png, candidateResponses: scenario.responses)
            }
            let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                       credentials: credentials, toolSession: transport,
                                                       baseURL: "https://api.deepseek.com",
                                                       modelCapabilities: .multimodal)
            controller.draft = scenario.inspect ? inspectionQuestion : "找一张雾原真的照片"
            controller.send(history: [])
            try await waitUntilIdle(controller)
            let reply = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
            let details = try XCTUnwrap(reply.responseDetails)
            let observed = ImageSearchRecoveryHTTPFixture.state.withLock { $0 }
            XCTAssertEqual(observed.downloads, scenario.download, "Scenario \(index)")
            XCTAssertEqual(observed.visionRequests, scenario.vision, "Scenario \(index)")
            XCTAssertEqual(observed.chatRequests, scenario.vision.count + (scenario.inspect ? 1 : 0), "Scenario \(index)")
            XCTAssertEqual(details.displayImages.map { Int($0.url.lastPathComponent) }, scenario.selected.map(Optional.some))
            XCTAssertEqual(details.displayImages.map(\.caption), scenario.captions)
            XCTAssertEqual(observed.visionPrompts.filter { $0.contains(inspectionQuestion) }.count,
                           scenario.inspect ? scenario.vision.count : 0)
            if scenario.inspect {
                XCTAssertTrue(observed.mainPrompt?.contains(caption) == true)
                XCTAssertTrue(details.displayImagesSideBySide)
            }
        }
    }

    func testReferenceDiagnosticsWithHTTPFailuresAndThumbnailFallback() async throws {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ReferenceImageHTTPFixture.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        ReferenceImageHTTPFixture.png.withLock {
            $0 = UIGraphicsImageRenderer(size: CGSize(width: 16, height: 16)).pngData { context in
                UIColor.blue.setFill()
                context.fill(CGRect(x: 0, y: 0, width: 16, height: 16))
            }
        }
        let fallback = try XCTUnwrap(ChatWebImage(url: "https://image.example.test/forbidden?signature=log-fixture-secret",
                                                  thumbnailURL: "https://thumb.example.test/valid"))
        let readable = try await GalleryImageLoader.sample(for: fallback, logReference: true, transport: transport)
        XCTAssertNotNil(readable.flatMap(UIImage.init(data:)))

        let broken = try XCTUnwrap(ChatWebImage(url: "https://image.example.test/html",
                                                thumbnailURL: "https://thumb.example.test/broken"))
        let unreadable = try await GalleryImageLoader.sample(for: broken, logReference: true, transport: transport)
        XCTAssertNil(unreadable)

        let oversized = try XCTUnwrap(ChatWebImage(url: "https://image.example.test/large"))
        let rejected = try await GalleryImageLoader.sample(for: oversized, logReference: true, transport: transport)
        XCTAssertNil(rejected)
    }

    func testSendCommitsIdentityAndMessagesBeforeAnyDirectRouting() async throws {
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor)
        executor.atStart = { turn in
            let rows = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
            XCTAssertTrue(rows.contains { $0.id == turn.user.id })
            let assistant = try XCTUnwrap(rows.first { $0.id == turn.assistant.id })
            XCTAssertEqual(assistant.clientRequestID, turn.assistant.id)
            XCTAssertEqual(assistant.executionModeRawValue, "direct")
        }
        for question in ["帮我搜六张滕王阁的图片", "你能生成视频吗？", "给我画一幅山水画"] {
            controller.draft = question
            controller.send(history: [])
            let turn = try XCTUnwrap(executor.turns.last)
            XCTAssertEqual(controller.liveResponseMessageID, turn.assistant.id)
            let independentReader = ModelContext(store)
            let stored = try independentReader.fetch(FetchDescriptor<MessageEntity>())
            let assistant = try XCTUnwrap(stored.first { $0.id == turn.assistant.id })
            XCTAssertTrue(stored.contains { $0.id == turn.user.id && $0.text == question })
            XCTAssertEqual(assistant.parentMessageID, turn.user.id)
            XCTAssertEqual(assistant.executionModeRawValue, "direct")
            XCTAssertEqual(assistant.status, .pending)
            XCTAssertNotNil(assistant.clientRequestID)
            controller.stop()
            try await waitUntilIdle(controller)
            let afterStop = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
            XCTAssertEqual(afterStop.first { $0.id == assistant.id }?.status, .cancelled)
        }
        XCTAssertEqual(executor.turns.count, 3)
        XCTAssertEqual(Set(executor.turns.compactMap { $0.assistant.clientRequestID }).count, 3)
        XCTAssertEqual(executor.cancellationCount, 3)
    }

    func testDirectCapabilityReplyCompletesAndStopCancelsNextSend() async throws {
        let (store, controller) = try makeSession(executor: DirectTurnExecutor())
        controller.draft = "你能生成视频吗？"
        controller.send(history: [])
        try await waitUntilIdle(controller)
        let previous = try store.mainContext.fetch(FetchDescriptor<MessageEntity>())
        let result = try XCTUnwrap(previous.first { $0.role == .assistant })
        XCTAssertEqual(result.status, .completed)
        XCTAssertTrue(result.text.contains("视频"))

        controller.draft = "你能生成视频吗？"
        controller.send(history: previous)
        controller.stop()
        try await waitUntilIdle(controller)
        let persisted = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
        let cancelled = try XCTUnwrap(persisted.first { $0.role == .assistant && $0.id != result.id })
        XCTAssertEqual(cancelled.status, .cancelled)
        XCTAssertNotEqual(cancelled.clientRequestID, result.clientRequestID)
        XCTAssertNil(controller.liveResponseMessageID)
    }

    func testDirectTextRunsTheProviderAndCommitsItsStreamingReply() async throws {
        let registry = ProviderRegistry(factories: [EchoProvider()])
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry)
        controller.draft = "晚安"
        controller.send(history: [])
        try await waitUntilIdle(controller)
        let rows = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
        XCTAssertEqual(rows.count, 2)
        let reply = try XCTUnwrap(rows.first { $0.role == .assistant })
        XCTAssertEqual(reply.text, "收到：晚安")
        XCTAssertEqual(reply.status, .completed)
    }

    func testAssistantCardFencesHideEveryStreamingPrefix() throws {
        let json = #"{"version":2,"type":"profile","title":"小林","summary":"作家","rows":[{"label":"作品","value":"海港"}]}"#
        for (opener, body) in [(ChatWidget.fence, json), (ChatWidget.openUIFence, "root = Col([])")] {
            let source = "前文\n" + opener + "\n" + body + "\n```"
            for end in "前文\n".count..<source.count {
                let prefix = String(source.prefix(end))
                let blocks = MarkdownBlockParser.parse(prefix, widgetsEnabled: true, isStreaming: true)
                XCTAssertEqual(blocks.count, 1, prefix)
                guard case .paragraph("前文") = blocks.first else { return XCTFail(prefix) }
                XCTAssertEqual(ChatWidget.replacingFences(in: prefix, isStreaming: true)
                    .trimmingCharacters(in: .whitespacesAndNewlines), "前文", prefix)
            }
            let closed = MarkdownBlockParser.parse(source + "\n尾段", widgetsEnabled: true, isStreaming: true)
            XCTAssertEqual(closed.count, 3)
            if opener == ChatWidget.fence {
                guard case .widget = closed[1] else { return XCTFail("卡片未显示") }
            } else {
                guard case .unavailableWidget = closed[1] else { return XCTFail("缺少回退") }
            }
            guard case .paragraph("尾段") = closed.last else { return XCTFail("缺少尾段") }
            let user = MarkdownBlockParser.parse(source, widgetsEnabled: false, isStreaming: false)
            guard case .code(body) = user.last else { return XCTFail("用户代码示例丢失") }
            let unfinished = MarkdownBlockParser.parse(opener + "\n" + body, widgetsEnabled: true, isStreaming: false)
            guard case .unavailableWidget = unfinished.first else { return XCTFail("未闭合卡片应回退") }
            for outer in ["````", "~~~"] {
                let example = outer + "markdown\n" + source + "\n" + outer
                let result = MarkdownBlockParser.parse(example, widgetsEnabled: true, isStreaming: false)
                guard case .code(source) = result.first, result.count == 1 else { return XCTFail(example) }
                XCTAssertEqual(ChatWidget.replacingFences(in: example), example)
            }
        }
    }

  func testEachCatalogEntryMatchesTheBundledChatRuntime() throws {
    let resource = try XCTUnwrap(
      Bundle(for: Self.self).url(forResource: "native-chat-cases", withExtension: "json"))
    let cases = try JSONDecoder().decode([[String: String]].self, from: Data(contentsOf: resource))
    let signatures = try ["普通聊天","国际象棋","皇室战争","中国象棋"].flatMap {
      try XCTUnwrap(GenerativeUICatalog.prompt(for: [$0])).components(separatedBy: "\n")
    }
    for row in cases {
      let name = try XCTUnwrap(row["name"]), program = try XCTUnwrap(row["program"])
      let advertised = signatures.contains { $0.hasPrefix(name + "(") }
      let blocks = GenerativeUIReplyAssembler()
      blocks.append("```openui-lang\n" + program + "\n```")
      let card = try XCTUnwrap(blocks.reply(messageID: UUID(), final: true).blocks.first)
      XCTAssertEqual(
        card.payload?.surface?.catalogVersion, advertised ? GenerativeUICatalog.version : nil, name)
      if !advertised { XCTAssertEqual(card.fallbackText, ChatWidget.unavailableText, name) }
      var lines = program.components(separatedBy: "\n")
      if advertised, lines[0].hasSuffix(")") {
        lines[0] = String(lines[0].dropLast()) + ",)"
        let original = try XCTUnwrap(GenerativeUICatalog.result(program)?["tree"] as? NSDictionary)
        let fixed = try XCTUnwrap(GenerativeUICatalog.result(lines.joined(separator: "\n")))
        XCTAssertEqual(fixed["tree"] as? NSDictionary, original, name)
        XCTAssertTrue((fixed["repairs"] as? [String])?.contains("trailing-comma") == true, name)
      }
    }
  }

  func testRecoverMissingFenceOnlyAfterConfirmedStop() throws {
    struct Example: Decodable { let name: String; let body: String; let summary: String? }
    let resource = try XCTUnwrap(
      Bundle(for: Self.self).url(forResource: "syntax-recovery", withExtension: "json"))
    for sample in try JSONDecoder().decode([Example].self, from: Data(contentsOf: resource)) {
      let assembler = GenerativeUIReplyAssembler()
      assembler.append("说明\n```openui-lang\n" + sample.body)
      let id = UUID()
      XCTAssertNil(
        assembler.reply(messageID: id, final: false, recoverFence: true).blocks.last?.payload?
          .surface, sample.name)
      XCTAssertNil(
        assembler.reply(messageID: id, final: true).blocks.last?.payload?.surface, sample.name)
      let block = try XCTUnwrap(
        assembler.reply(messageID: id, final: true, recoverFence: true).blocks.last)
      XCTAssertEqual(block.payload?.surface != nil, sample.summary != nil, sample.name)
      XCTAssertEqual(block.fallbackText, sample.summary ?? ChatWidget.unavailableText, sample.name)
    }
  }

  func testAdvertisedComponentVariantsReachChatAndSubmitTypedFields() throws {
        let resource = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "native-chat-variants", withExtension: "json"))
        let samples = try JSONDecoder().decode([[String:String]].self, from: Data(contentsOf: resource))
        for sample in samples {
            let source = try XCTUnwrap(sample["program"])
            let assembler = GenerativeUIReplyAssembler()
            assembler.append("```openui-lang\n" + source + "\n```")
            let block = try XCTUnwrap(assembler.reply(messageID: UUID(), final: true).blocks.first)
            XCTAssertEqual(block.payload?.surface?.catalogVersion, GenerativeUICatalog.version, sample["name"] ?? "")
            if sample["name"] == "NumericForm" {
                for (value, valid): (Any, Bool) in [(5, true), (NSNull(), false)] {
                    let card = try XCTUnwrap(GenerativeUICatalog.result(source, changes:["$count":value])?["tree"] as? [String:Any])
                    let props = try XCTUnwrap(card["props"] as? [String:Any])
                    let nodes = try XCTUnwrap(props["children"] as? [[String:Any]])
                    let button = try XCTUnwrap(nodes.compactMap { $0["props"] as? [String:Any] }.first { $0["label"] as? String == "提交人数" })
                    if valid {
                        let plan = try XCTUnwrap(button["plan"] as? [[String:String]])
                        XCTAssertEqual(plan.first?["text"], "提交人数\n{\"count\":5}")
                    } else {
                        XCTAssertEqual(button["formError"] as? String, "人数：此项为必填")
                    }
                }
            }
        }
    }

    func testCardSubmissionKeepsTheComposerDraft() async throws {
        let (store, controller) = try makeSession(executor: RecordingExecutor())
        controller.draft = "留在输入框"
        controller.send(history: [], cardMessage: "提交人数\n{\"count\":5}")
        controller.stop()
        try await waitUntilIdle(controller)
        XCTAssertEqual(controller.draft, "留在输入框")
        let messages = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
        XCTAssertEqual(messages.filter { $0.role == .user }.map(\.text), ["提交人数\n{\"count\":5}"])
    }

    func testLegacyRawBudgetReadersAndChineseChartFields() throws {
        let resource = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "budget-history-v1", withExtension: "json"))
        let fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: resource)) as? [String:Any])
        let replyData = try JSONSerialization.data(withJSONObject: try XCTUnwrap(fixture["generativeReply"]))
        let reply = try JSONDecoder().decode(GenerativeReply.self, from: replyData)
        let block = try XCTUnwrap(reply.blocks.first { $0.kind == "openui" })
        let program = try XCTUnwrap(block.payload?.surface?.program)
        let markdown = "```openui-lang\n" + program + "\n```"
        let visible = MarkdownBlockParser.parse(markdown, widgetsEnabled:true, isStreaming:false,
                                                openUISummary:GenerativeUICatalog.readableSummary)
        guard case let .generativeFallback(text) = visible.first else { return XCTFail("缺少历史预算摘要") }
        XCTAssertEqual(text, block.fallbackText)
        XCTAssertEqual(ChatWidget.replacingFences(in:markdown, openUISummary:GenerativeUICatalog.readableSummary), text)
        let chart = #"root = Col([Chart("bar", [{name:"甲", 总价:44}], "name", ["总价"]), Text("比较", weight:"semibold")])"#
        XCTAssertTrue(GenerativeUICatalog.readableSummary(chart)?.contains("甲 · 总价 44") == true)
    }

    func testStoredV1BudgetReopensWithOriginalProgramAndSnapshot() throws {
        let resource = try XCTUnwrap(Bundle(for: Self.self).url(forResource: "budget-history-v1", withExtension: "json"))
        let fixture = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: resource)) as? [String: Any])
        let id = try XCTUnwrap((fixture["id"] as? String).flatMap(UUID.init(uuidString:)))
        let snapshot = try XCTUnwrap(fixture["text"] as? String)
        let payload = try XCTUnwrap(fixture["generativeReply"] as? [String: Any])
        let bytes = try JSONSerialization.data(withJSONObject: payload)
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent("history.store")
        do {
            let store = try PersistenceController.makeModelContainer(at: url)
            let message = MessageEntity(id: id, conversationID: UUID(), role: .assistant, text: snapshot)
            message.generativeReplyData = bytes
            store.mainContext.insert(message)
            try store.mainContext.save()
        }
        let store = try PersistenceController.makeModelContainer(at: url)
        let message = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<MessageEntity>()).first)
        let reply = try XCTUnwrap(message.generativeReply)
        XCTAssertEqual(message.generativeReplyData, bytes)
        XCTAssertEqual(message.text, snapshot)
        XCTAssertEqual(reply.textSnapshot, snapshot)
        XCTAssertEqual(reply.blocks.map(\.kind), ["markdown", "openui", "markdown"])
        let card = try XCTUnwrap(reply.blocks.first { $0.kind == "openui" })
        let surface = try XCTUnwrap(card.payload?.surface)
        XCTAssertEqual(surface.anchorMessageId, message.id)
        XCTAssertEqual(surface.sourceMessageId, message.id)
        XCTAssertEqual(surface.catalogVersion, 1)
        XCTAssertEqual(surface.revision, 1)
        XCTAssertEqual(GenerativeUICatalog.legacySummary(surface.program), card.fallbackText)
    }

    func testGenerativeReplyUsesQualifiedProviderAndReopensOrderedBlocks() async throws {
        let previous = UserDefaults.standard.object(forKey: GenerativeUIPreferences.enabled)
        defer { UserDefaults.standard.set(previous, forKey: GenerativeUIPreferences.enabled) }
        UserDefaults.standard.set(true, forKey: GenerativeUIPreferences.enabled)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [BudgetReplyTransport.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let url = directory.appendingPathComponent("budget.store")
        BudgetReplyTransport.requests.withLock { $0 = [] }
        do {
            let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                      baseURL: "https://api.deepseek.com/v1", modelID: "deepseek-flash", storeURL: url)
            controller.draft = "做一份三人出游预算"
            controller.send(history: [])
            try await waitUntilIdle(controller)
            XCTAssertEqual(try store.mainContext.fetchCount(FetchDescriptor<MessageEntity>()), 2)
        }

        let reopened = try PersistenceController.makeModelContainer(at: url)
        let rows = try reopened.mainContext.fetch(FetchDescriptor<MessageEntity>())
        let message = try XCTUnwrap(rows.first { $0.role == .assistant })
        let reply = try XCTUnwrap(message.generativeReply)
        XCTAssertEqual(message.status, .completed)
        XCTAssertEqual(reply.blocks.map(\.kind), ["markdown", "openui", "markdown", "openui"])
        XCTAssertEqual(reply.blocks.map(\.fallbackText), ["行程说明\n", "门票 ¥120", "分项说明\n", "餐饮 ¥180"])
        XCTAssertEqual(message.text, "行程说明\n\n门票 ¥120\n\n分项说明\n\n餐饮 ¥180")
        XCTAssertTrue(reply.blocks.compactMap { $0.payload?.surface }.allSatisfy { $0.sourceMessageId == message.id })
        XCTAssertEqual(BudgetReplyTransport.requests.withLock { $0 }, [.openUI])
    }

    func testCardRepairWaitsInTheSameReplyAndPersistsTheValidatedReplacement() async throws {
        let previous = UserDefaults.standard.object(forKey: GenerativeUIPreferences.enabled)
        defer { UserDefaults.standard.set(previous, forKey: GenerativeUIPreferences.enabled) }
        UserDefaults.standard.set(true, forKey: GenerativeUIPreferences.enabled)
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [CardRepairTransport.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])

        defer { CardRepairTransport.pending.withLock { $0 = nil } }
        for outcome in ["repaired", "rejected", "cancelled"] {
            CardRepairTransport.pending.withLock { $0 = nil }
            let official = outcome != "cancelled"
            let (store, controller) = try makeSession(
                executor: DirectTurnExecutor(), registry: registry,
                baseURL: official ? "https://api.deepseek.com/v1" : "https://example.invalid",
                modelID: official ? "deepseek-flash" : "test"
            )
            controller.draft = "用卡片显示票价"
            controller.send(history: [])
            let deadline = ContinuousClock.now.advanced(by: .seconds(4))
            while CardRepairTransport.pending.withLock({ $0 == nil }) && ContinuousClock.now < deadline {
                try await Task.sleep(for: .milliseconds(10))
            }
            let repair = try XCTUnwrap(CardRepairTransport.pending.withLock { $0 })
            let live = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
            XCTAssertTrue(controller.isSending)
            XCTAssertEqual(controller.statusText, "正在回答…")
            XCTAssertEqual(live.status, .streaming)
            XCTAssertEqual(live.text, "前文\n")
            XCTAssertNil(live.generativeReply)

            if outcome == "cancelled" {
                controller.stop()
            } else {
                let program = outcome == "repaired"
                    ? #"root = Col([Text("票价 ¥120", color:"muted")])"#
                    : #"root = Col([Unknown("票价 ¥120")])"#
                repair(program)
            }
            try await waitUntilIdle(controller)
            let saved = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
            XCTAssertEqual(saved.status, outcome == "cancelled" ? .cancelled : .completed)
            XCTAssertTrue(saved.text.hasSuffix("回复尾段"))
            if outcome == "repaired" {
                let blocks = try XCTUnwrap(saved.generativeReply?.blocks)
                XCTAssertEqual(blocks.map(\.kind), ["markdown", "openui", "markdown"])
                XCTAssertEqual(blocks[1].payload?.surface?.sourceMessageId, saved.id)
                XCTAssertEqual(blocks[1].fallbackText, "票价 ¥120")
                XCTAssertTrue(controller.newCardIDs.contains(try XCTUnwrap(blocks[1].payload?.surface?.surfaceId)))
            } else {
                XCTAssertTrue(saved.text.contains(ChatWidget.unavailableText))
            }
        }
    }

    func testUnifiedPreferencePreservesEitherLegacyOptInAndRespectsLaterChanges() throws {
        let suite = "test.generative-ui-\(UUID())"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }

        GenerativeUIPreferences.migrate(defaults)
        XCTAssertFalse(defaults.bool(forKey: GenerativeUIPreferences.enabled))

        for key in ["generativeUIPreviewEnabled", "generativeUIChatEnabled"] {
            defaults.removePersistentDomain(forName: suite)
            defaults.set(true, forKey: key)
            GenerativeUIPreferences.migrate(defaults)
            XCTAssertTrue(defaults.bool(forKey: GenerativeUIPreferences.enabled))

            defaults.set(false, forKey: GenerativeUIPreferences.enabled)
            GenerativeUIPreferences.migrate(defaults)
            XCTAssertFalse(defaults.bool(forKey: GenerativeUIPreferences.enabled))
        }
    }

    func testAnyProviderReceivesOpenUICardPromptWhenEnabled() async throws {
        let previous = UserDefaults.standard.object(forKey: GenerativeUIPreferences.enabled)
        defer { UserDefaults.standard.set(previous, forKey: GenerativeUIPreferences.enabled) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [BudgetReplyTransport.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        BudgetReplyTransport.requests.withLock { $0 = [] }
        // 默认会话使用 example.invalid 端点与 test 模型，即非 DeepSeek 厂商组合。
        for enabled in [true, false] {
            UserDefaults.standard.set(enabled, forKey: GenerativeUIPreferences.enabled)
            let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry)
            controller.draft = "比较两家印刷店的价格"
            controller.send(history: [])
            try await waitUntilIdle(controller)
            let reply = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
            XCTAssertEqual(reply.status, .completed)
            // 替身对非 deepseek-flash 模型只回正文，因此没有可落库的 OpenUI 块；
            // 但出站系统提示在开关开启时已经携带完整 OpenUI 目录（见下方 policy 断言）。
            XCTAssertNil(reply.generativeReply)
        }
        XCTAssertEqual(BudgetReplyTransport.requests.withLock { $0 }, [.openUI, .standard])
    }

    func testVisibleReplyWaitsForEachCardBeforeExposingTheTail() throws {
        let first = GenerativeReplyBlock.Surface(surfaceId: "one", messageID: UUID(),
            catalogVersion: GenerativeUICatalog.version, program: "root = Text(\"第一张\")")
        let second = GenerativeReplyBlock.Surface(surfaceId: "two", messageID: UUID(),
            catalogVersion: GenerativeUICatalog.version, program: "root = Text(\"第二张\")")
        let blocks: [MarkdownBlock] = [
            .paragraph("前文"), .generativeSurface(first, "第一张"),
            .paragraph("两卡之间"), .generativeSurface(second, "第二张"), .paragraph("最后的正文")
        ]
        XCTAssertEqual(MarkdownMessageText.visibleBlocks(blocks, through: first.surfaceId).count, 2)
        XCTAssertEqual(MarkdownMessageText.visibleBlocks(blocks, through: second.surfaceId).count, 4)
        let full = MarkdownMessageText.visibleBlocks(blocks, through: nil)
        XCTAssertEqual(full.count, 5)
        if case .paragraph(let text) = full.last { XCTAssertEqual(text, "最后的正文") }
        else { XCTFail("卡片入场后应出现末尾正文") }
    }

    func testBufferedMarkdownExposesOnlyTheRequestedPrefixAndKeepsFollowingCardHidden() throws {
        let first = GenerativeReplyBlock.Surface(surfaceId: "one", messageID: UUID(),
            catalogVersion: GenerativeUICatalog.version, program: "root = Text(\"第一张\")")
        let second = GenerativeReplyBlock.Surface(surfaceId: "two", messageID: UUID(),
            catalogVersion: GenerativeUICatalog.version, program: "root = Text(\"第二张\")")
        let reply = GenerativeReply(blocks: [
            .surface(first, fallbackText: "第一张"), .markdown("👩‍👧接着读"),
            .surface(second, fallbackText: "第二张"), .markdown("最后的正文")
        ])
        XCTAssertEqual(reply.revealingMarkdown(after: "one", characters: 0)?.blocks.count, 1)
        let middle = try XCTUnwrap(reply.revealingMarkdown(after: "one", characters: 2))
        XCTAssertEqual(middle.blocks.count, 2)
        XCTAssertEqual(middle.blocks.last?.payload?.markdown, "👩‍👧接")
        XCTAssertEqual(reply.revealingMarkdown(after: "two", characters: 2)?.blocks.last?.payload?.markdown, "最后")
        XCTAssertEqual(reply.blocks.last?.payload?.markdown, "最后的正文")
    }

    func testReplyPacingEndsAtReadingBoundaries() {
        let english = Array("Monthly prices continued to fall.")
        let englishEnd = ReplyTextPacing.end(in: english, after: 0, target: 12)
        XCTAssertEqual(String(english.prefix(englishEnd)), "Monthly ")
        let chinese = Array("👩‍👧黄金走低，随后公布当月价格。")
        let chineseEnd = ReplyTextPacing.end(in: chinese, after: 0, target: 12)
        XCTAssertEqual(String(chinese.prefix(chineseEnd)), "👩‍👧黄金走低，")
        XCTAssertEqual(ReplyTextPacing.end(in: chinese, after: chineseEnd, target: 50), chinese.count)
    }

    func testGenerativeDraftInvalidationCancellationAndUnsafeProgramFallback() async throws {
        let previous = UserDefaults.standard.object(forKey: GenerativeUIPreferences.enabled)
        defer { UserDefaults.standard.set(previous, forKey: GenerativeUIPreferences.enabled) }
        UserDefaults.standard.set(true, forKey: GenerativeUIPreferences.enabled)
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor)

        controller.draft = "出游预算"
        controller.send(history: [])
        let first = try XCTUnwrap(executor.turns.last?.assistant)
        // 门控只认「生成式界面」开关：关闭时任何模型都没有卡片指令，开启后不再区分服务商与模型。
        UserDefaults.standard.set(false, forKey: GenerativeUIPreferences.enabled)
        XCTAssertNil(controller.cardInstructionsForReply())
        UserDefaults.standard.set(true, forKey: GenerativeUIPreferences.enabled)
        let cardPrompt = try XCTUnwrap(controller.cardInstructionsForReply())
        XCTAssertTrue(cardPrompt.contains("```openui-lang\nroot = Col("))
        XCTAssertFalse(cardPrompt.contains(ChatWidget.fence))
        controller.handle(event: .textDelta("正文\n```openui-lang\nroot = Card([a])\na = Text(\"旧卡\")\n"), assistantMessage: first)
        XCTAssertNil(controller.liveGenerativeReply)
        XCTAssertEqual(first.text, "正文\n")
        controller.handle(event: .textDelta("```"), assistantMessage: first)
        XCTAssertEqual(controller.liveGenerativeReply?.blocks.last?.fallbackText, "旧卡")
        let surface = try XCTUnwrap(controller.liveGenerativeReply?.blocks.last?.payload?.surface)
        XCTAssertTrue(controller.newCardIDs.contains(surface.surfaceId))
        controller.handle(event: .textDelta("\n继续生成正文"), assistantMessage: first)
        XCTAssertEqual(controller.newCardIDs, [surface.surfaceId])

        XCTAssertNil(first.generativeReplyData)
        controller.handle(event: .discardDraft, assistantMessage: first)
        XCTAssertNil(controller.liveGenerativeReply)
        XCTAssertEqual(first.text, "")
        controller.handle(event: .textDelta("保留正文\n```openui-lang\nroot = Card([a])\na = Text(\"未提交\")\n"), assistantMessage: first)
        controller.stop()
        try await waitUntilIdle(controller)
        let cancelled = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>()).first { $0.id == first.id })
        XCTAssertEqual(cancelled.status, .cancelled)
        XCTAssertNil(cancelled.generativeReplyData)
        XCTAssertNil(controller.liveGenerativeReply)
        XCTAssertFalse(cancelled.text.contains("openui-lang"))

        for program in ["root = Card([a])\na = Unknown(1)", "root = Card([a])\na = Query(\"tool\")",
                        "root = Card([a])\na = TextContent(@OpenUrl(\"https://example.invalid\"))",
                        "root = Card([a])\na = TextContent(\"预算\")\nb = Mutation(\"tool\")"] {
            XCTAssertNil(GenerativeUICatalog.summary(of: program, streaming: false))
            XCTAssertNil(GenerativeUICatalog.summary(of: program, streaming: true))
        }
        let assembler = GenerativeUIReplyAssembler()
        assembler.append("预算明细在这里。\n```openui-lang\nroot = Card([Query(\"tool\")])\n```\n")
        let fallback = assembler.reply(messageID: first.id, final: true)
        XCTAssertEqual(fallback.blocks.map(\.kind), ["markdown", "openui"])
        XCTAssertNil(fallback.blocks.last?.payload)
        XCTAssertTrue(fallback.textSnapshot.hasPrefix("预算明细在这里。"))
    }

    func testCreationFailuresPersistOnlyStepsThatStartedFromSend() async throws {
        let defaults = UserDefaults.standard
        let keys = ["creation.image.baseURL", "creation.image.model", "creation.image.format"]
        let previous = keys.map { ($0, defaults.object(forKey: $0)) }
        defer { for (key, value) in previous { defaults.set(value, forKey: key) } }
        let settings = MediaModelSettings(baseURL: "https://images.example.test/v3", model: "fixture")
        MediaPreferences.save(settings, for: .image)
        MediaPreferences.imageFormat = .ark
        let credentials = KeychainCredentialStore(service: "test.creation-order.\(UUID())")
        let imageKey = try MediaPreferences.credential("test-image", endpoint: XCTUnwrap(settings.endpoint))
        let cleanup = try await credentials.applyChanges([
            .init(id: MediaPreferences.credentialID(for: .image), apiKey: imageKey),
            .init(id: WebResearchOptions.bochaCredentialID, apiKey: "test-search")
        ])
        addTeardownBlock { _ = try await credentials.applyChanges(cleanup) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [CreationTransportFixture.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }

        for usesTool in [true, false] {
            for needsReference in [true, false] {
                let provider = CreationProviderFixture(usesTool: usesTool, needsReference: needsReference)
                let (store, controller) = try makeSession(executor: DirectTurnExecutor(),
                    registry: ProviderRegistry(factories: [provider]), credentials: credentials, toolSession: transport)
                CreationTransportFixture.requests.withLock { $0.removeAll() }
                controller.draft = needsReference ? "给我画一张铃屋什造" : "给我画一朵原创小花"
                controller.send(history: [])
                try await waitUntilIdle(controller)
                let persisted = try ModelContext(store).fetch(FetchDescriptor<MessageEntity>())
                let reply = try XCTUnwrap(persisted.first { $0.role == .assistant })
                let details = try XCTUnwrap(reply.responseDetails)
                let rows = details.visibleActivities
                let requests = CreationTransportFixture.requests.withLock { $0 }
                let error = needsReference ? "参考图搜索没有返回图片" : "测试生图服务失败"
                XCTAssertTrue((usesTool ? reply.text : reply.errorMessage ?? "").contains(error))
                XCTAssertEqual(details.activityTimeline.map(\.kind), [needsReference ? .imageSearch : .createImage])
                XCTAssertEqual(rows.map(\.kind), [needsReference ? .imageSearch : .createImage])
                XCTAssertEqual(rows.map(\.state), [.failed])
                XCTAssertTrue(rows.first?.errorCode?.contains(error) == true)
                if needsReference {
                    XCTAssertFalse(requests.isEmpty)
                    XCTAssertTrue(requests.allSatisfy { $0.host == "api.bocha.cn" })
                    XCTAssertFalse(details.activitySummary?.contains("生成图片") == true)
                } else {
                    XCTAssertEqual(requests.map(\.path), ["/v3/images/generations"])
                }
            }
        }

        let stopped = CreationProviderFixture(usesTool: false, needsReference: false, stopsToolLoop: true)
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(),
            registry: ProviderRegistry(factories: [stopped]), credentials: credentials, toolSession: transport)
        CreationTransportFixture.requests.withLock { $0.removeAll() }
        controller.draft = "给我画一朵原创小花"
        controller.send(history: [])
        try await waitUntilIdle(controller)
        let reply = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
        XCTAssertEqual(reply.text, "准备画面。")
        XCTAssertTrue(CreationTransportFixture.requests.withLock { $0.isEmpty })
    }

    func testSendRecordsTwoImageAttemptsAndDoesNotRepeatTheSuccessfulOne() async throws {
        let defaults = UserDefaults.standard
        let keys = ["creation.image.baseURL", "creation.image.model", "creation.image.format"]
        let previous = keys.map { ($0, defaults.object(forKey: $0)) }
        defer { for (key, value) in previous { defaults.set(value, forKey: key) } }
        let settings = MediaModelSettings(baseURL: "https://images.example.test/v3", model: "fixture")
        MediaPreferences.save(settings, for: .image)
        MediaPreferences.imageFormat = .ark
        let credentials = KeychainCredentialStore(service: "test.creation-retry.\(UUID())")
        let imageKey = try MediaPreferences.credential("test-image", endpoint: XCTUnwrap(settings.endpoint))
        let cleanup = try await credentials.applyChanges([.init(id: MediaPreferences.credentialID(for: .image), apiKey: imageKey)])
        addTeardownBlock { _ = try await credentials.applyChanges(cleanup) }
        RetryCreationTransport.counts.withLock { $0 = (0, 0) }
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RetryCreationTransport.self]
        let transport = URLSession(configuration: configuration)
        defer { transport.invalidateAndCancel() }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                  credentials: credentials, toolSession: transport)
        controller.draft = "给我画一朵原创小花"
        controller.send(history: [])
        try await waitUntilIdle(controller)
        let reply = try XCTUnwrap(ModelContext(store).fetch(FetchDescriptor<MessageEntity>()).first { $0.role == .assistant })
        let details = try XCTUnwrap(reply.responseDetails)
        let activities = details.activityTimeline.filter { $0.kind == .createImage }
        XCTAssertEqual(activities.map(\.state), [.failed, .completed])
        XCTAssertEqual(Set(activities.map(\.id)).count, 2)
        XCTAssertEqual(activities.first?.errorCode, "第一次生图失败")
        XCTAssertEqual(details.media.map(\.kind), [.image])
        XCTAssertEqual(reply.status, .completed)
        XCTAssertEqual(reply.text, "修订版已生成。")
        XCTAssertEqual(RetryCreationTransport.counts.withLock { $0.images }, 2)
    }

    private func makeSession(executor: any TurnExecutor, registry: ProviderRegistry? = nil,
                             credentials: KeychainCredentialStore = KeychainCredentialStore(),
                             toolSession: URLSession? = nil, baseURL: String = "https://example.invalid",
                             modelID: String = "test", storeURL: URL? = nil,
                             character: CharacterProfileEntity? = nil,
                             modelCapabilities: ModelCapabilities = .textOnly,
                             isDraft: Bool = false) throws -> (ModelContainer, ChatSessionController) {
        let schema = Schema([ProviderProfileEntity.self, ModelProfileEntity.self,
                             ConversationEntity.self, MessageEntity.self, CharacterProfileEntity.self])
        let store = try storeURL.map { try PersistenceController.makeModelContainer(at: $0) }
            ?? ModelContainer(for: schema, configurations: [ModelConfiguration(isStoredInMemoryOnly: true)])
        let provider = ProviderProfileEntity(name: "Test", providerType: .openAICompatible,
                                             baseURLString: baseURL)
        let model = ModelProfileEntity(providerID: provider.id, displayName: "Test", modelIdentifier: modelID,
                                       capabilities: modelCapabilities)
        let conversation: ConversationEntity
        if let character {
            store.mainContext.insert(character)
            conversation = try character.openConversation(modelID: model.id, in: store.mainContext)
        } else {
            conversation = ConversationEntity(title: isDraft ? "新对话" : "Test", modelProfileID: model.id)
            if !isDraft { store.mainContext.insert(conversation) }
        }
        let session = ChatSessionController(
            conversation: conversation, model: model, provider: provider,
            availableModels: [model], availableProviders: [provider],
            container: AppContainer(providerRegistry: registry, credentialStore: credentials,
                                    turnExecutor: executor, toolSession: toolSession), modelContext: store.mainContext
        )
        store.mainContext.insert(model)
        store.mainContext.insert(provider)
        try store.mainContext.save()
        return (store, session)
    }

    private func waitUntilIdle(_ controller: ChatSessionController) async throws {
        let deadline = ContinuousClock.now.advanced(by: .seconds(5))
        while controller.isSending && ContinuousClock.now < deadline {
            try await Task.sleep(for: .milliseconds(10))
        }
        XCTAssertFalse(controller.isSending)
    }
}

private final class ProfileReplyHTTPFixture: URLProtocol, @unchecked Sendable {
    struct State {
        var png: Data
        var match = false
        var queries: [String] = []
        var downloadedPaths: [String] = []
        var usedProfilePrompt = false
        var offeredPortrait = false
        var forcesCard = false
        var system = ""
        var firstDialogueRole: String?
        var assistantHistory: [String] = []
    }

    static let state = Mutex(State(png: Data()))
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        do {
            let url = try XCTUnwrap(request.url)
            let status: Int
            let mime: String
            let data: Data
            switch url.host {
            case "api.bocha.cn":
                let query = try XCTUnwrap(ImageSearchRecoveryHTTPFixture.requestJSON(request)["query"] as? String)
                let match = Self.state.withLock { $0.queries.append(query); return $0.match }
                status = 200
                mime = "application/json"
                let candidates: [[String: String]]
                if query == "雾原真的图片" {
                    candidates = [["contentUrl": "https://profile-images.example.test/broken"],
                                  ["contentUrl": "https://profile-images.example.test/valid"]]
                } else {
                    candidates = [["contentUrl": "https://profile-images.example.test/Izayoi.Sakuya.600.png"]] + (match ? [
                        ["contentUrl": "https://profile-images.example.test/Kirihara.Makoto.full.123.png"],
                        ["contentUrl": "https://profile-images.example.test/Makoto.Kirihara.official.png"]
                    ] : [])
                }
                data = try JSONSerialization.data(withJSONObject: ["code": 200, "data": ["images": ["value": candidates]]])
            case "profile-images.example.test":
                let png = Self.state.withLock { $0.downloadedPaths.append(url.path); return $0.png }
                let broken = url.path == "/broken" || url.path == "/Kirihara.Makoto.full.123.png"
                status = broken ? 403 : 200
                mime = broken ? "text/html" : "image/png"
                data = broken ? Data() : png
            case "api.deepseek.com":
                let body = try ImageSearchRecoveryHTTPFixture.requestJSON(request)
                let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
                let system = messages.filter { $0["role"] as? String == "system" }.compactMap { $0["content"] as? String }
                let showsProfile = system.contains { $0.contains(#"Table(["人物资料","内容"]"#) && $0.contains("Title(姓名)") }
                let offersPortrait = system.contains { $0.contains("可在同一 profile 中加 portrait") }
                let outgoingAssistants = messages.filter { $0["role"] as? String == "assistant" }.compactMap { $0["content"] as? String }
                let firstDialogueRole = messages.compactMap { $0["role"] as? String }.first { $0 != "system" }
                let forcesCard = Self.state.withLock {
                    $0.system = system.joined(separator: "\n")
                    $0.firstDialogueRole = firstDialogueRole
                    $0.assistantHistory = outgoingAssistants
                    $0.usedProfilePrompt = showsProfile
                    $0.offeredPortrait = offersPortrait
                    XCTAssertTrue($0.queries.isEmpty)
                    return $0.forcesCard
                }
                if forcesCard && firstDialogueRole == "assistant" {
                    status = 400
                    mime = "application/json"
                    data = Data(#"{"error":{"message":"an assistant message must follow a user message"}}"#.utf8)
                    break
                }
                var answer = "雾原真是《东京喰种》中的角色。"
                if showsProfile || forcesCard {
                    let aliases = Self.state.withLock { $0.match } ? #",["外文名","Kirihara Makoto"],["原名","Makoto Kirihara"]"# : ""
                    answer = "```openui-lang\n" + #"root = Col([Title("雾原真"), Text("《东京喰种》中的角色。"), Table(["人物资料","内容"],[["所属作品","东京喰种"]"# + aliases + "])])\n```"

                }
                let json = try JSONSerialization.data(withJSONObject: ["choices": [["delta": ["content": answer]]]])
                status = 200
                mime = "text/event-stream"
                data = Data("data: \(String(decoding: json, as: UTF8.self))\n\ndata: [DONE]\n\n".utf8)
            default:
                throw URLError(.unsupportedURL)
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: status, httpVersion: nil,
                                                         headerFields: ["Content-Type": mime, "Content-Length": String(data.count)]))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

private final class CardRepairTransport: URLProtocol, @unchecked Sendable {
    static let pending = Mutex<(@Sendable (String) -> Void)?>(nil)
    private static let reply = "前文\n```openui-lang\n"
        + #"root = Col([Text("票价 ¥120", colour:"muted")])"#
        + "\n```\n回复尾段"

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        do {
            let body = try ImageSearchRecoveryHTTPFixture.requestJSON(request)
            let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
            let system = try XCTUnwrap(messages.first?["content"] as? String)
            if system.hasPrefix("修复一段 OpenUI Lang 卡片") {
                XCTAssertNil(body["tools"])
                let official = request.url?.host == "api.deepseek.com"
                XCTAssertEqual(body["model"] as? String, official ? "deepseek-flash" : "test")
                XCTAssertNil(body["max_tokens"])
                XCTAssertEqual((body["thinking"] as? [String: String])?["type"], official ? "disabled" : nil)
                let instruction = try XCTUnwrap(messages.last?["content"] as? String)
                XCTAssertTrue(instruction.contains("invalid-arguments"))
                XCTAssertTrue(instruction.contains("colour"))
                XCTAssertFalse(instruction.contains("回复尾段"))
                XCTAssertTrue(system.contains("Text(text:"))
                let complete: @Sendable (String) -> Void = { [self] in finish(with: $0) }
                let first = Self.pending.withLock {
                    guard $0 == nil else { return false }
                    $0 = complete
                    return true
                }
                XCTAssertTrue(first)
            } else {
                finish(with: Self.reply)
            }
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    func finish(with text: String) {
        do {
            let json = try JSONSerialization.data(withJSONObject: ["choices": [["delta": ["content": text], "finish_reason": "stop"]]])
            let response = try XCTUnwrap(HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil,
                                                        headerFields: ["Content-Type": "text/event-stream"]))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data("data: ".utf8) + json + Data("\n\ndata: [DONE]\n\n".utf8))
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

private final class BudgetReplyTransport: URLProtocol, @unchecked Sendable {
    enum Policy { case native, openUI, standard }

    static let requests = Mutex<[Policy]>([])

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        do {
            let url = try XCTUnwrap(request.url)
            let body = try ImageSearchRecoveryHTTPFixture.requestJSON(request)
            let qualified = body["model"] as? String == "deepseek-flash"
            XCTAssertEqual(url.absoluteString, qualified ? "https://api.deepseek.com/v1/chat/completions" : "https://example.invalid/chat/completions")
            let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
            let instructions = messages.filter { $0["role"] as? String == "system" }
                .compactMap { $0["content"] as? String }.joined(separator: "\n")
            let policy: Policy
            if instructions.contains("```openui-lang\nroot = Col(") {
                policy = .openUI
            } else if instructions.contains("卡片优先"), !instructions.contains("openui-lang") {
                policy = .native
            } else {
                policy = .standard
            }
            XCTAssertFalse(instructions.contains(ChatWidget.fence))
            Self.requests.withLock { $0.append(policy) }
            let chunks = qualified ? [
                "行程说明\n``", "`openui-lang\nroot = Card([a])\n", "a = Text(\"门票 ¥120\")\n``",
                "`\n分项说明\n```openui-lang\nroot = Card([b])\n", "b = Text(\"餐饮 ¥180\")\n```"
            ] : ["B 店的两档价格都更低。"]
            let data = try chunks.map { chunk -> String in
                let json = try JSONSerialization.data(withJSONObject: ["choices": [["delta": ["content": chunk]]]])
                return "data: \(String(decoding: json, as: UTF8.self))\n\n"
            }.joined() + "data: [DONE]\n\n"
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil,
                                                         headerFields: ["Content-Type": "text/event-stream"]))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(data.utf8))
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

private final class ImageSearchRecoveryHTTPFixture: URLProtocol, @unchecked Sendable {
    struct State {
        var retry = false
        var png = Data()
        var queries: [String] = []
        var chatRequests = 0
        var candidateResponses: [String?]?
        let candidatePath = UUID().uuidString
        var downloads: [Int] = []
        var visionRequests: [Int] = []
        var visionPrompts: [String] = []
        var mainPrompt: String?
    }

    static let state = Mutex(State())
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        do {
            let url = try XCTUnwrap(request.url)
            let status: Int
            let mime: String
            let data: Data
            switch url.host {
            case "api.bocha.cn":
                let query = try XCTUnwrap(Self.requestJSON(request)["query"] as? String)
                Self.state.withLock { $0.queries.append(query) }
                let state = Self.state.withLock { $0 }
                let paths = if let responses = state.candidateResponses {
                    responses.indices.map { "\(state.candidatePath)/\($0)" }
                } else {
                    [query == "霧原真 角色图" ? "valid" : "forbidden"]
                }
                status = 200
                mime = "application/json"
                let images = paths.map { ["contentUrl": "https://search-recovery.example.test/\($0)", "name": "霧原真"] }
                data = try JSONSerialization.data(withJSONObject: ["code": 200, "data": ["images": ["value": images]]])
            case "search-recovery.example.test":
                let loads = Self.state.withLock { state in
                    if let index = Int(url.lastPathComponent), let responses = state.candidateResponses {
                        state.downloads.append(index)
                        return responses[index] != nil
                    }
                    return url.path == "/valid"
                }
                status = loads ? 200 : 403
                mime = loads ? "image/png" : "text/html"
                data = loads ? Self.state.withLock { $0.png } : Data("Forbidden".utf8)
            case "example.invalid", "api.deepseek.com":
                let state = Self.state.withLock { $0.chatRequests += 1; return $0 }
                let index = state.chatRequests
                let retry = state.retry
                let body = try Self.requestJSON(request)
                let messages = try XCTUnwrap(body["messages"] as? [[String: Any]])
                let choice: [String: Any]
                if let responses = state.candidateResponses {
                    let verification = messages.contains {
                        ($0["content"] as? String)?.contains("你是图片相关性校验工具") == true
                    }
                    let prompt = String(decoding: try JSONSerialization.data(withJSONObject: messages), as: UTF8.self)
                    let answer: String
                    if verification {
                        let candidate = try XCTUnwrap(state.downloads.last)
                        XCTAssertEqual((body["thinking"] as? [String: String])?["type"], "disabled")
                        Self.state.withLock {
                            $0.visionRequests.append(candidate)
                            $0.visionPrompts.append(prompt)
                        }
                        XCTAssertTrue(prompt.contains("无法判断时为 null"))
                        answer = try XCTUnwrap(responses[candidate])
                    } else {
                        Self.state.withLock { $0.mainPrompt = prompt }
                        answer = "两张图片的色彩接近。"
                    }
                    choice = ["delta": ["content": answer]]
                } else {
                    XCTAssertTrue(messages.contains { ($0["content"] as? String)?.contains(#""candidate_count":1,"displayable_count":0"#) == true })
                    XCTAssertTrue(messages.contains { ($0["content"] as? String)?.contains("相关候选图片暂时无法加载。") == true })
                    let tools = try XCTUnwrap(body["tools"] as? [[String: Any]])
                    XCTAssertTrue(tools.contains { ($0["function"] as? [String: Any])?["name"] as? String == "search_images" })
                    if retry && index <= 2 {
                        if index == 2 {
                            XCTAssertEqual(messages.last?["tool_call_id"] as? String, "same-query")
                            XCTAssertTrue((messages.last?["content"] as? String)?.contains("这个搜索词本轮已试过") == true)
                        }
                        let call: [String: Any] = ["id": index == 1 ? "same-query" : "image-retry", "type": "function", "function": [
                            "name": "search_images",
                            "arguments": index == 1 ? #"{"query":"雾原真的图"}"# : #"{"query":"霧原真 角色图"}"#
                        ]]
                        choice = ["message": ["tool_calls": [call]]]
                    } else {
                        if retry {
                            XCTAssertEqual(messages.last?["tool_call_id"] as? String, "image-retry")
                            XCTAssertTrue((messages.last?["content"] as? String)?.contains(#""displayable_count":1"#) == true)
                        }
                        choice = ["delta": ["content": retry ? "目前没有找到能展示的图。" : "有候选，但我无法获取可展示的图片。"]]
                    }
                }
                let json = try JSONSerialization.data(withJSONObject: ["choices": [choice]])
                status = 200
                mime = "text/event-stream"
                data = Data("data: \(String(decoding: json, as: UTF8.self))\n\ndata: [DONE]\n".utf8)
            default:
                throw URLError(.unsupportedURL)
            }
            let response = try XCTUnwrap(HTTPURLResponse(url: url, statusCode: status, httpVersion: nil,
                                                         headerFields: ["Content-Type": mime, "Content-Length": String(data.count)]))
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    static func requestJSON(_ request: URLRequest) throws -> [String: Any] {
        var data = request.httpBody ?? Data()
        if data.isEmpty, let input = request.httpBodyStream {
            input.open()
            defer { input.close() }
            var buffer = [UInt8](repeating: 0, count: 4_096)
            while true {
                let count = input.read(&buffer, maxLength: buffer.count)
                if count < 0 { throw input.streamError ?? URLError(.cannotDecodeRawData) }
                if count == 0 { break }
                data.append(contentsOf: buffer.prefix(count))
            }
        }
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    override func stopLoading() {}
}

private final class ReferenceImageHTTPFixture: URLProtocol, @unchecked Sendable {
    static let png = Mutex(Data())
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let status = url.path == "/forbidden" ? 403 : 200
        let mime = ["/html", "/forbidden"].contains(url.path) ? "text/html" : "image/png"
        let bytes = url.path == "/valid" ? Self.png.withLock { $0 } : Data("not a PNG".utf8)
        let length = url.path == "/large" ? 9 * 1024 * 1024 : bytes.count
        let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: nil,
            headerFields: ["Content-Type": mime, "Content-Length": String(length)])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: bytes)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}
}

private struct CreationProviderFixture: LLMProviderFactory, LLMProvider {
    let providerType: ProviderType = .openAICompatible
    let usesTool: Bool
    let needsReference: Bool
    var stopsToolLoop = false

    func makeProvider(configuration: ProviderConfiguration, credentialProvider: any ProviderCredentialProviding) throws -> any LLMProvider { self }
    func validateConnection() async throws {}
    func availableModels() async throws -> [RemoteModel] { [] }

    func stream(request: ChatRequest) -> AsyncThrowingStream<ChatStreamEvent, Error> {
        AsyncThrowingStream { continuation in
            let task = Task {
                do {
                    let text: String
                    if let tools = request.creationTools {
                        if stopsToolLoop { continuation.yield(.toolLoopStopped) }
                        if usesTool, case let .message(reason) = try await tools.execute(.generateImage, arguments: #"{"prompt":"一张插图"}"#) {
                            text = reason
                        } else {
                            text = "准备画面。"
                        }
                    } else if case let .text(instructions) = request.messages.first?.content.first,
                              instructions.contains("参考图规划器") {
                        text = needsReference
                            ? #"{"prompt":"参考图中的角色半身像","subjects":[{"name":"铃屋什造","aliases":[],"query":"铃屋什造 官方造型"}]}"#
                            : #"{"prompt":"白色的小花","subjects":[]}"#
                    } else {
                        text = "白色的小花。"
                    }
                    continuation.yield(.textDelta(text))
                    continuation.yield(.completed(usage: nil))
                    continuation.finish()
                } catch {
                    continuation.finish(throwing: error)
                }
            }
            continuation.onTermination = { _ in task.cancel() }
        }
    }
}

private final class CreationTransportFixture: URLProtocol, @unchecked Sendable {
    static let requests = Mutex<[URL]>([])
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let url = request.url!
        Self.requests.withLock { $0.append(url) }
        let search = url.host == "api.bocha.cn"
        let body = search ? #"{"code":200,"data":{"images":{"value":[]}}}"# : #"{"error":{"message":"测试生图服务失败"}}"#
        let response = HTTPURLResponse(url: url, statusCode: search ? 200 : 503, httpVersion: nil,
                                       headerFields: ["Content-Type": "application/json"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

private final class RetryCreationTransport: URLProtocol, @unchecked Sendable {
    static let counts = Mutex<(chat: Int, images: Int)>((0, 0))
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let url = request.url!
        let isImage = url.path.hasSuffix("/images/generations")
        let status: Int
        let body: String
        if isImage {
            let attempt = Self.counts.withLock { $0.images += 1; return $0.images }
            status = attempt == 1 ? 503 : 200
            body = attempt == 1 ? #"{"error":{"message":"第一次生图失败"}}"#
                : #"{"data":[{"b64_json":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jL1sAAAAASUVORK5CYII="}]}"#
        } else if url.path.hasSuffix("/chat/completions") {
            let request = Self.counts.withLock { $0.chat += 1; return $0.chat }
            status = 200
            switch request {
            case 1: body = Self.toolCall(id: "first", prompt: "画白色小花")
            case 4: body = Self.toolCall(id: "second", prompt: "画蓝色小花")
            case 2, 5:
                body = Self.text(#"{"prompt":"原创小花","subjects":[]}"#)
            case 3, 6: body = Self.text("一朵原创小花。")
            case 7: body = Self.text("修订版已生成。")
            default: body = Self.text("意外的模型请求")
            }
        } else {
            status = 404
            body = ""
        }
        let response = HTTPURLResponse(url: url, statusCode: status, httpVersion: nil,
            headerFields: ["Content-Type": isImage ? "application/json" : "text/event-stream"])!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    private static func text(_ value: String) -> String {
        sse(["delta": ["content": value]])
    }

    private static func toolCall(id: String, prompt: String) -> String {
        let arguments = #"{"prompt":"\#(prompt)"}"#
        let call: [String: Any] = ["id": id, "type": "function",
                                   "function": ["name": "generate_image", "arguments": arguments]]
        return sse(["message": ["tool_calls": [call]]])
    }

    private static func sse(_ choice: [String: Any]) -> String {
        let json = try! JSONSerialization.data(withJSONObject: ["choices": [choice]])
        return "data: \(String(decoding: json, as: UTF8.self))\n\ndata: [DONE]\n"
    }

    override func stopLoading() {}
}

private struct EchoProvider: LLMProviderFactory, LLMProvider {
    let providerType: ProviderType = .openAICompatible

    func makeProvider(configuration: ProviderConfiguration, credentialProvider: any ProviderCredentialProviding) throws -> any LLMProvider { self }
    func validateConnection() async throws {}
    func availableModels() async throws -> [RemoteModel] { [] }

    func stream(request: ChatRequest) -> AsyncThrowingStream<ChatStreamEvent, Error> {
        AsyncThrowingStream { continuation in
            if case let .text(question) = request.messages.last?.content.first {
                continuation.yield(.textDelta("收到："))
                continuation.yield(.textDelta(question))
            }
            continuation.yield(.completed(usage: nil))
            continuation.finish()
        }
    }
}

@MainActor
private final class RecordingExecutor: TurnExecutor {
    let mode = TurnExecutionMode.direct
    private(set) var turns: [PersistedChatTurn] = []
    private(set) var cancellationCount = 0
    var atStart: ((PersistedChatTurn) throws -> Void)?

    func start(_ turn: PersistedChatTurn, in session: ChatSessionController) -> TurnHandle {
        turns.append(turn)
        XCTAssertNoThrow(try atStart?(turn))
        let task = Task { try await Task.sleep(for: .seconds(30)) }
        return TurnHandle(completion: task) {
            self.cancellationCount += 1
            task.cancel()
        }
    }
}
