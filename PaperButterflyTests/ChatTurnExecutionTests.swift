import SwiftData
import SwiftUI
import Synchronization
import UIKit
import XCTest
@testable import PaperButterflyCore
@testable import PaperButterfly

@MainActor
final class ChatTurnExecutionTests: XCTestCase {
    func testDraftConfirmationWritesEditedCharacterAndReceiptOnlyOnce() async throws {
        let call = AgentToolCall(id: "draft", name: "create_character",
                                 arguments: #"{"name":"Lin","setting":"owner","greeting":"Hello"}"#)
        let registry = ProviderRegistry(factories: [EchoProvider(call: call)])
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry)
        let context = store.mainContext
        controller.draft = "Create a character for my bookshop"
        controller.send(turns: [])
        try await waitUntilIdle(controller)
        let answer = try XCTUnwrap(context.fetch(FetchDescriptor<TurnEventEntity>()).first { $0.kind == .agentMessage })
        let turn = try latestTurn(in: ModelContext(store), conversationID: answer.conversationID)
        let payload = try agentMessage(in: turn)
        XCTAssertEqual(payload.status, .completed)
        XCTAssertEqual(payload.characterDraft?.name, "Lin")
        func history(_ turn: TurnView) -> String {
            controller.makeHistoryMessages(turns: [turn], currentUser: turn.userEvent, currentAttachments: [])
                .filter { $0.role == .assistant }.flatMap(\.content)
                .compactMap { if case .text(let text) = $0 { text } else { nil } }.joined()
        }
        XCTAssertTrue(history(turn).contains("owner"))
        XCTAssertEqual(try context.fetchCount(FetchDescriptor<CharacterProfileEntity>()), 0)
        let edited = CharacterProfileEntity(name: "Lin", setting: "bookseller", greeting: "Welcome", scene: "night",
            avatar: Data([3]), background: Data([7]), behaviorGuidelines: "gentle", storyOutline: "rain")
        try CharacterDraftStore.confirm(edited, answer: answer, in: context)
        XCTAssertThrowsError(try CharacterDraftStore.confirm(edited, answer: answer, in: context))
        let readback = ModelContext(store)
        let profiles = try readback.fetch(FetchDescriptor<CharacterProfileEntity>())
        XCTAssertEqual(profiles.count, 1)
        let profile = try XCTUnwrap(profiles.first)
        XCTAssertEqual(profile.setting, "bookseller")
        XCTAssertEqual(profile.behaviorGuidelines, "gentle")
        XCTAssertEqual(profile.storyOutline, "rain")
        XCTAssertEqual(profile.avatar, Data([3]))
        XCTAssertEqual(profile.background, Data([7]))
        let confirmed = try latestTurn(in: readback, conversationID: answer.conversationID)
        let receipt = try agentMessage(in: confirmed)
        XCTAssertFalse(history(confirmed).contains("owner"))
        XCTAssertFalse(history(confirmed).contains("bookseller"))
        XCTAssertEqual(receipt.createdCharacterID, profile.id)
    }

    func testDraftConversationIsSavedWithItsFirstTurn() async throws {
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor, isDraft: true)
        let readback = ModelContext(store)
        controller.draft = " "
        controller.send(turns: [])
        XCTAssertEqual(try readback.fetchCount(FetchDescriptor<ConversationEntity>()), 0)
        XCTAssertEqual(try readback.fetchCount(FetchDescriptor<TurnEventEntity>()), 0)

        controller.draft = "首条消息"
        controller.send(turns: [])
        let conversation = try XCTUnwrap(readback.fetch(FetchDescriptor<ConversationEntity>()).first)
        let turn = try XCTUnwrap(executor.turns.first)
        XCTAssertEqual(conversation.id, turn.user.conversationId)
        XCTAssertEqual(try readback.fetchCount(FetchDescriptor<TurnEventEntity>()), 2)
        controller.stop()
        try await waitUntilIdle(controller)
    }

    func testRewriteChangesCharacterReplyInPlace() throws {
        let profile = CharacterProfileEntity(name: "馆长", setting: "守夜", greeting: "欢迎。", scene: "", avatar: nil, background: nil)
        let (store, controller) = try makeSession(executor: RecordingExecutor(), character: profile)
        let context = store.mainContext
        let original = try XCTUnwrap(context.fetch(FetchDescriptor<TurnEventEntity>()).first)
        let events = TurnEventStore(context: context)
        let user = try events.append(.userMessage, payload: UserMessagePayload(text: "你是谁？", clientRequestId: UUID().uuidString), to: profile.id)
        let reply = try events.append(.agentMessage, payload: AgentMessagePayload(text: "我是馆长。"), to: profile.id)
        let later = try events.append(.userMessage, payload: UserMessagePayload(text: "请继续。"), to: profile.id)
        try context.save()
        let createdAt = reply.createdAt

        XCTAssertThrowsError(try controller.rewriteCharacterReply(agentEventRef: original, text: "另一段开场白"))
        XCTAssertThrowsError(try controller.rewriteCharacterReply(agentEventRef: reply, text: " \n"))
        try controller.rewriteCharacterReply(agentEventRef: reply, text: "我是夜间管理员。")

        let reader = TurnEventStore(context: ModelContext(store))
        let stored = try reader.events(for: profile.id)
        XCTAssertEqual(stored.map(\.id), [original.id, user.id, reply.id, later.id])
        XCTAssertEqual(stored[2].createdAt, createdAt)
        XCTAssertEqual(stored[2].decode(AgentMessagePayload.self)?.text, "我是夜间管理员。")
        XCTAssertEqual(stored[3].decode(UserMessagePayload.self)?.text, "请继续。")
        let turns = try reader.turnViews(for: profile.id)
        let request = controller.makeHistoryMessages(
            turns: Array(turns.dropLast()), currentUser: try XCTUnwrap(stored[3].toTurnEvent()), currentAttachments: []
        )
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
        XCTAssertEqual(try reread.fetch(FetchDescriptor<TurnEventEntity>()).map(\.conversationID), [otherID])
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

    func testRelocatedUploadRemainsReadableForHistoryCreationAndRewind() throws {
        let (store, controller) = try makeSession(executor: RecordingExecutor())
        let chat = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<ConversationEntity>()).first)
        defer { ImageAttachmentStore.removeConversationFiles(chat.id) }
        let events = controller.eventStore
        let user = try events.append(.userMessage, payload: UserMessagePayload(text: "photo"), to: chat.id)
        let data = UIGraphicsImageRenderer(size: CGSize(width: 12, height: 10)).pngData { _ in }
        let draft = DraftImageAttachment(id: UUID(), image: try XCTUnwrap(UIImage(data: data)),
                                         mimeType: "image/png", data: data)
        let upload = try XCTUnwrap(ImageAttachmentStore.persist(
            [draft], conversationID: chat.id, messageID: user.id
        ).first)
        let previous = URL(fileURLWithPath: "/old-container/Library/Application Support/MessageAttachments")
            .appendingPathComponent(chat.id.uuidString).appendingPathComponent(user.id.uuidString)
            .appendingPathComponent(upload.fileURL.lastPathComponent)
        let payload = UserAttachmentPayload(id: draft.id, fileURL: previous, mimeType: draft.mimeType)
        try events.append(.userAttachment, payload: payload, to: chat.id)
        try events.append(.agentMessage, payload: AgentMessagePayload(text: "reply"), to: chat.id)
        try store.mainContext.save()
        let turns = try TurnEventStore(context: ModelContext(store)).turnViews(for: chat.id)
        let turn = try XCTUnwrap(turns.first)
        let messages = controller.makeRequestMessages(for: turn, currentUserMessage: nil)
        let file = messages.flatMap(\.content).compactMap { item -> URL? in
            if case .image(let image) = item { return image.fileURL }
            return nil
        }.first
        XCTAssertEqual(try Data(contentsOf: XCTUnwrap(file)), data)
        let inputs = try controller.imageInputs(.assets([.attachment(draft.id)]), allowsNetwork: false)
        XCTAssertTrue(try XCTUnwrap(inputs.first).hasPrefix("data:image/jpeg;base64,"))
        controller.rewind(to: turn, in: turns)
        XCTAssertNil(controller.presentedError)
        XCTAssertEqual(controller.draft, "photo")
        XCTAssertEqual(controller.imageAttachments.map(\.data), [data])
        XCTAssertTrue(try events.turnViews(for: chat.id).isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: upload.fileURL.path))
    }

    func testUnreadableUploadAbortsRewindBeforeDeletingAnything() throws {
        let (store, controller) = try makeSession(executor: RecordingExecutor())
        let chat = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<ConversationEntity>()).first)
        let events = controller.eventStore
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        try UIGraphicsImageRenderer(size: CGSize(width: 10, height: 10)).pngData { _ in }.write(to: file)
        try events.append(.userMessage, payload: UserMessagePayload(text: "two photos"), to: chat.id)
        for url in [file, file.appendingPathExtension("missing")] {
            try events.append(.userAttachment, payload: UserAttachmentPayload(fileURL: url), to: chat.id)
        }
        try events.append(.agentMessage, payload: AgentMessagePayload(text: "reply"), to: chat.id)
        try store.mainContext.save()
        let turns = try events.turnViews(for: chat.id)
        controller.draft = "keep this draft"
        controller.rewind(to: try XCTUnwrap(turns.first), in: turns)
        XCTAssertNotNil(controller.presentedError)
        XCTAssertEqual(controller.draft, "keep this draft")
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
        XCTAssertEqual(try TurnEventStore(context: ModelContext(store)).turnViews(for: chat.id), turns)
    }

    func testCreatedImageUsesAnswerDirectoryForFollowUpAndRewind() async throws {
        let (store, controller) = try makeSession(executor: RecordingExecutor())
        let chat = try XCTUnwrap(store.mainContext.fetch(FetchDescriptor<ConversationEntity>()).first)
        defer { ImageAttachmentStore.removeConversationFiles(chat.id) }
        let events = controller.eventStore
        try events.append(.userMessage, payload: UserMessagePayload(text: "draw"), to: chat.id)
        let answer = try events.append(.agentMessage, payload: AgentMessagePayload(text: "drawn"), to: chat.id)
        let media = CreatedMedia(kind: .image, remoteURL: nil)
        let data = UIGraphicsImageRenderer(size: CGSize(width: 12, height: 10)).pngData { _ in }
        try await ImageAttachmentStore.saveCreatedMedia(media, bytes: data, conversationID: chat.id, messageID: answer.id)
        let event = try events.write(.createdMedia, payload: media, for: answer)
        XCTAssertNotEqual(event.id, answer.id)
        try events.append(.userMessage, payload: UserMessagePayload(text: "edit"), to: chat.id)
        try store.mainContext.save()
        let turns = try TurnEventStore(context: ModelContext(store)).turnViews(for: chat.id)
        let file = try XCTUnwrap(ImageAttachmentStore.generatedImageURL(id: media.id, in: turns))
        XCTAssertEqual(try Data(contentsOf: file), data)
        let references = controller.latestImageReferences(in: turns)
        XCTAssertEqual(references.count, 1)
        let inputs = try controller.imageInputs(.assets(references), allowsNetwork: false)
        let encoded = try XCTUnwrap(inputs.first?.split(separator: ",").last)
        let jpeg = try XCTUnwrap(Data(base64Encoded: String(encoded)))
        XCTAssertNotNil(UIImage(data: jpeg))
        controller.rewind(to: turns[1], in: turns)
        XCTAssertTrue(FileManager.default.fileExists(atPath: file.path))
        let remaining = try events.turnViews(for: chat.id)
        controller.rewind(to: try XCTUnwrap(remaining.first), in: remaining)
        XCTAssertTrue(try events.turnViews(for: chat.id).isEmpty)
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }

    func testRewindToEditedOpeningKeepsGreetingAndRestoresFirstQuestion() throws {
        let profile = CharacterProfileEntity(name: "馆长", setting: "守夜", greeting: "晚上好。", scene: "", avatar: nil, background: nil)
        let (store, controller) = try makeSession(executor: RecordingExecutor(), character: profile)
        let context = store.mainContext
        let chat = try XCTUnwrap(profile.savedConversation(in: context))
        let events = TurnEventStore(context: context)
        let initial = try XCTUnwrap(events.turnViews(for: chat.id).first)
        let opening = try XCTUnwrap(initial.finalAnswer)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: file) }
        let data = UIGraphicsImageRenderer(size: CGSize(width: 10, height: 10)).pngData { _ in }
        try data.write(to: file)
        try events.append(.userMessage, payload: UserMessagePayload(text: "还有座位吗？"), to: chat.id)
        try events.append(.userAttachment, payload: UserAttachmentPayload(fileURL: file, mimeType: "image/png"), to: chat.id)
        try events.append(.agentMessage, payload: AgentMessagePayload(text: "请坐。"), to: chat.id)
        try events.append(.userMessage, payload: UserMessagePayload(text: "谢谢。"), to: chat.id)
        try context.save()
        let history = try events.turnViews(for: chat.id)
        profile.greeting = "早上好。"
        try profile.updateConversation(chat, in: context)
        try context.save()

        let reader = TurnEventStore(context: ModelContext(store))
        let updated = try reader.turnViews(for: chat.id)
        XCTAssertEqual(initial.userEvent.id, updated.first?.userEvent.id)
        XCTAssertEqual(updated.first?.finalAnswer?.id, opening.id)
        XCTAssertEqual(updated.first?.finalAnswer?.createdAt, opening.createdAt)
        XCTAssertEqual(updated.dropFirst(), history.dropFirst())
        XCTAssertEqual(try reader.events(for: chat.id).first?.decode(AgentMessagePayload.self)?.text, profile.greeting)

        // A real question without a request ID must not become the opening in a partial history.
        let partial = controller.makeHistoryMessages(
            turns: [updated[1]], currentUser: updated[2].userEvent, currentAttachments: []
        )
        XCTAssertTrue(partial.contains { $0.role == .assistant && $0.content == [.text("请坐。")] })

        // A confirmation dialog can hold a turn from before a view refresh.
        controller.rewind(to: initial, in: updated)
        XCTAssertNil(controller.presentedError)
        XCTAssertEqual(controller.draft, "还有座位吗？")
        XCTAssertEqual(controller.imageAttachments.map(\.data), [data])
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
        let remaining = try TurnEventStore(context: ModelContext(store)).turnViews(for: chat.id)
        XCTAssertEqual(remaining, Array(updated.prefix(1)))
        controller.rewind(to: initial, in: remaining)
        XCTAssertEqual(controller.draft, "还有座位吗？")
        XCTAssertNil(controller.presentedError)

        // Simulate a greeting edited in a build that did not update the saved opening.
        profile.greeting = "欢迎回来。"
        try context.save()
        _ = try profile.openConversation(modelID: chat.modelProfileID, in: context)
        let reopened = try TurnEventStore(context: ModelContext(store)).events(for: chat.id)
        XCTAssertEqual(reopened.map(\.id), [opening.id])
        XCTAssertEqual(reopened.first?.decode(AgentMessagePayload.self)?.text, profile.greeting)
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
        let opening = try XCTUnwrap(context.fetch(FetchDescriptor<TurnEventEntity>()).first)
        profile.modelProfileID = nil
        _ = try profile.openConversation(modelID: UUID(), in: context)
        let events = TurnEventStore(context: context)
        try events.append(.userMessage, payload: UserMessagePayload(text: "你好。", clientRequestId: UUID().uuidString), to: profile.id)
        let priorReply = try events.append(.agentMessage, payload: AgentMessagePayload(text: "> 可以进来。"), to: profile.id)
        try context.save()
        XCTAssertEqual(opening.decode(AgentMessagePayload.self)?.text, "晚上好。")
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
        XCTAssertEqual(opening.decode(AgentMessagePayload.self)?.text, "早上好。")
        XCTAssertEqual(priorReply.decode(AgentMessagePayload.self)?.text, "> 可以进来。")
        XCTAssertEqual(profileConversation.title, "新馆长")
        controller.draft = "我来借书。"
        let history = try events.turnViews(for: profile.id)
        controller.send(turns: history)
        let sent = try XCTUnwrap(executor.turns.last)
        XCTAssertEqual(sent.model.id, model.id)
        XCTAssertEqual(sent.provider.id, provider.id)
        let wireMessages = controller.makeHistoryMessages(turns: history, currentUser: sent.user, currentAttachments: sent.attachments)
        guard case let .text(system) = wireMessages.first?.content.first else {
            return XCTFail("缺少新角色设定")
        }
        XCTAssertTrue(system.contains("每天黎明开放。"))
        XCTAssertTrue(system.contains("雨已经停了。"))
        XCTAssertTrue(system.contains("AI 行为准则\n不代替访客说话。"))
        XCTAssertTrue(system.contains("等访客决定后再开启档案室。"))
        XCTAssertTrue(system.contains("早上好。"))
        XCTAssertFalse(system.contains("晚上好。"))
        XCTAssertFalse(system.contains("外面下着雨。"))
        controller.stop()
        try await waitUntilIdle(controller)
        profile.behaviorGuidelines = nil
        profile.storyOutline = nil
        try profile.updateConversation(profileConversation, in: context)
        try context.save()
        let cleared = controller.makeHistoryMessages(turns: history, currentUser: sent.user, currentAttachments: sent.attachments)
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
            let history = try TurnEventStore(context: store.mainContext).turnViews(for: controller.conversationID)
            controller.draft = "我来借书。"
            controller.send(turns: history)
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
            XCTAssertFalse(observed.tools.contains("read_skill"))
            XCTAssertFalse(observed.tools.contains("create_character"))
            XCTAssertFalse(observed.assistantHistory.contains(profile.greeting))
            XCTAssertEqual(observed.assistantHistory.count, enabled ? 1 : 0)
            let turn = try latestTurn(in: ModelContext(store), conversationID: address)
            let saved = try agentMessage(in: turn)
            XCTAssertEqual(saved.status, .completed)
            XCTAssertTrue(saved.text.contains("```openui-lang"))
            XCTAssertNil(generativeReply(in: turn))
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
        let persisted = try reopened.mainContext.fetch(FetchDescriptor<TurnEventEntity>())
        XCTAssertEqual(persisted.filter { $0.decode(AgentMessagePayload.self)?.text == savedProfile.greeting }.count, 1)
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
            (question: "为什么我在纸蝴蝶里能查网页，却搜不到图片？", enabled: false, search: false, match: false),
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
            controller.send(turns: [])
            try await waitUntilIdle(controller)
            let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            let reply = try agentMessage(in: turn)
            XCTAssertEqual(reply.status, .completed)
            let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
            let images = details.displayImages
            XCTAssertEqual(images.map(\.url.path), example.match ? ["/Makoto.Kirihara.official.png"] : [])
            XCTAssertEqual(images.map(\.portraitFor), example.match ? ["雾原真"] : [])
            XCTAssertEqual(GenerativeUICatalog.portraitSubject(generativeReply(in: turn))?.title, example.enabled ? "雾原真" : nil)
            XCTAssertEqual(details.galleryManifest?.orderedAssetIds.count ?? 0, example.match ? 1 : 0)
            let observed = ProfileReplyHTTPFixture.state.withLock { $0 }
            let expectedQuery = example.match ? "Kirihara Makoto 人物图片" : "雾原真 人物图片"
            XCTAssertEqual(observed.queries, example.search ? ["雾原真 百科", expectedQuery] : [])
            XCTAssertEqual(observed.usedProfilePrompt, example.enabled)
            XCTAssertTrue(observed.tools.contains("read_skill"))
            XCTAssertTrue(observed.tools.contains("create_character"))
            if example.question.contains("搜不到") { XCTAssertTrue(observed.tools.contains("search_images")) }
            XCTAssertFalse(observed.offeredPortrait)
            XCTAssertEqual(observed.downloadedPaths.sorted(), example.match ?
                           ["/Kirihara.Makoto.full.123.png", "/Makoto.Kirihara.official.png"] : [])
        }

        ProfileReplyHTTPFixture.state.withLock { $0 = .init(png: png) }
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                   credentials: credentials, toolSession: transport,
                                                   baseURL: "https://api.deepseek.com/v1", modelID: "deepseek-flash")
        controller.draft = "把雾原真的图片展示出来"
        controller.send(turns: [])
        try await waitUntilIdle(controller)
        let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        let reply = try agentMessage(in: turn)
        XCTAssertEqual(reply.status, .completed)
        XCTAssertEqual(reply.text, "图片已展示。")
        let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
        XCTAssertEqual(details.displayImages.map(\.url.path), ["/valid"])
        XCTAssertEqual(details.galleryManifest?.orderedAssetIds.count, 1)
        XCTAssertEqual(ProfileReplyHTTPFixture.state.withLock { $0.queries }, ["雾原真的图片"])

        let events = TurnEventStore(context: store.mainContext)
        try events.append(.agentMessage, payload: AgentMessagePayload(text: "PLANONLY", phase: .commentary),
                          to: controller.conversationID)
        try store.mainContext.save()
        let history = try TurnEventStore(context: ModelContext(store)).turnViews(for: controller.conversationID)
        controller.draft = "把刚才搜到的图展示出来"
        controller.send(turns: history)
        try await waitUntilIdle(controller)
        let replay = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        XCTAssertEqual(replay.status, .completed)
        XCTAssertEqual(ChatResponseDetails.rebuild(from: replay.agentEvents).displayImages, details.displayImages)
        XCTAssertEqual(ProfileReplyHTTPFixture.state.withLock { $0.assistantHistory }, [reply.text])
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
            controller.send(turns: [])
            try await waitUntilIdle(controller)
            let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            let reply = try agentMessage(in: turn)
            let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
            XCTAssertEqual(reply.text, retry ? "已换用另一个名字找到图片。" : "有候选，但我无法获取可展示的图片。")
            XCTAssertEqual(details.visibleActivities.map(\.state), retry ? [.failed, .completed] : [.failed])
            XCTAssertEqual(details.visibleActivities.first?.errorCode, "相关候选图片暂时无法加载。")
            XCTAssertEqual(details.displayImages.count, retry ? 1 : 0)
            let observed = ImageSearchRecoveryHTTPFixture.state.withLock { $0 }
            XCTAssertEqual(observed.queries, retry ? ["雾原真的图", "霧原真 角色图"] : ["雾原真的图"])
            XCTAssertEqual(observed.chatRequests, retry ? 3 : 1)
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
            controller.send(turns: [])
            try await waitUntilIdle(controller)
            let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
            let observed = ImageSearchRecoveryHTTPFixture.state.withLock { $0 }
            XCTAssertEqual(observed.downloads, scenario.download, "Scenario \(index)")
            XCTAssertEqual(observed.visionRequests, scenario.vision, "Scenario \(index)")
            XCTAssertEqual(observed.chatRequests, scenario.vision.count + 1, "Scenario \(index)")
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
            let saved = try self.latestTurn(in: ModelContext(store), conversationID: turn.user.conversationId)
            XCTAssertEqual(saved.userEvent.id, turn.user.id)
            XCTAssertEqual(saved.finalAnswer?.id, turn.agentEventRef.id)
            guard case .userMessage(let request) = saved.userEvent.payload else {
                return XCTFail("Missing persisted user payload")
            }
            XCTAssertEqual(request.clientRequestId, turn.user.id.uuidString)
            XCTAssertEqual(request.executionMode, "direct")
        }
        for question in ["帮我搜六张滕王阁的图片", "你能生成视频吗？", "给我画一幅山水画"] {
            controller.draft = question
            let history = try TurnEventStore(context: store.mainContext).turnViews(for: controller.conversationID)
            controller.send(turns: history)
            let turn = try XCTUnwrap(executor.turns.last)
            XCTAssertEqual(controller.liveAgentEventRef?.id, turn.agentEventRef.id)
            let saved = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            guard case .userMessage(let request) = saved.userEvent.payload else {
                return XCTFail("Missing persisted user payload")
            }
            XCTAssertEqual(saved.userEvent.id, turn.user.id)
            XCTAssertEqual(request.text, question)
            XCTAssertEqual(saved.finalAnswer?.id, turn.agentEventRef.id)
            XCTAssertEqual(saved.status, .pending)
            controller.stop()
            try await waitUntilIdle(controller)
            let afterStop = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            XCTAssertEqual(afterStop.finalAnswer?.id, saved.finalAnswer?.id)
            XCTAssertEqual(afterStop.status, .cancelled)
        }
        XCTAssertEqual(executor.turns.count, 3)
        XCTAssertEqual(Set(executor.turns.map { $0.user.id }).count, 3)
        XCTAssertEqual(executor.cancellationCount, 3)
    }

    func testDirectCapabilityReplyCompletesAndStopCancelsNextSend() async throws {
        let (store, controller) = try makeSession(executor: DirectTurnExecutor())
        controller.draft = "你能生成视频吗？"
        controller.send(turns: [])
        try await waitUntilIdle(controller)
        let previous = try TurnEventStore(context: ModelContext(store)).turnViews(for: controller.conversationID)
        let first = try XCTUnwrap(previous.first)
        let result = try agentMessage(in: first)
        XCTAssertEqual(result.status, .completed)
        XCTAssertTrue(result.text.contains("视频"))

        controller.draft = "你能生成视频吗？"
        controller.send(turns: previous)
        controller.stop()
        try await waitUntilIdle(controller)
        let cancelled = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        XCTAssertEqual(cancelled.status, .cancelled)
        XCTAssertNotEqual(cancelled.userEvent.id, first.userEvent.id)
        XCTAssertNotEqual(cancelled.finalAnswer?.id, first.finalAnswer?.id)
        XCTAssertNil(controller.liveAgentEventRef?.id)
    }

    func testAgentLoopResumesFromDiskAfterDisconnect() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [CheckpointTransport.self]
        let transport = URLSession(configuration: config)
        defer { transport.invalidateAndCancel() }
        CheckpointTransport.receipts.withLock { $0 = [] }
        let registry = ProviderRegistry(factories: [OpenAICompatibleProviderFactory(session: transport)])
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        let url = folder.appendingPathComponent("chat.store")
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
            toolSession: transport, baseURL: "https://api.deepseek.com", modelID: "deepseek-flash", storeURL: url)
        let chat = controller.conversationID
        let events = TurnEventStore(context: store.mainContext)
        try events.append(.userMessage, payload: UserMessagePayload(text: "早上好"), to: chat)
        try events.append(.agentMessage, payload: AgentMessagePayload(text: "早"), to: chat)
        try store.mainContext.save()
        controller.draft = "联网查一下杭州天气"
        controller.send(turns: try events.turnViews(for: chat))
        try await waitUntilIdle(controller)

        let reopened = try PersistenceController.makeModelContainer(at: url)
        let context = reopened.mainContext
        let model = try XCTUnwrap(context.fetch(FetchDescriptor<ModelProfileEntity>()).first)
        let provider = try XCTUnwrap(context.fetch(FetchDescriptor<ProviderProfileEntity>()).first)
        let conversation = try XCTUnwrap(context.fetch(FetchDescriptor<ConversationEntity>()).first)
        let read = TurnEventStore(context: context)
        let turns = try read.turnViews(for: chat)
        XCTAssertEqual(turns.last?.status, .interrupted)
        XCTAssertEqual(try read.events(.agentCheckpoint, in: chat).count, 1)
        let anchor = try XCTUnwrap(read.events(for: chat).first { $0.id == turns.last?.finalAnswer?.id })
        let retry = ChatSessionController(conversation: conversation, model: model, provider: provider,
            availableModels: [model], availableProviders: [provider], container: controller.container, modelContext: context)
        retry.retryInterrupted(agentEventRef: anchor, in: turns)
        try await waitUntilIdle(retry)

        let verified = TurnEventStore(context: ModelContext(reopened))
        let completed = try XCTUnwrap(verified.turnViews(for: chat).last)
        XCTAssertEqual(completed.status, .completed, retry.presentedError ?? "")
        XCTAssertEqual(completed.finalAnswer?.id, anchor.id)
        XCTAssertEqual(try agentMessage(in: completed).text, "已恢复。")
        XCTAssertEqual(completed.progressMessages.count, 1)
        XCTAssertTrue(try verified.events(.agentCheckpoint, in: chat).isEmpty)
        XCTAssertEqual(CheckpointTransport.receipts.withLock { $0 }, [[], [], ["progress", "lookup"], ["progress", "lookup"]])
    }

    func testBackgroundExpirationPreservesCheckpointUntilExplicitStop() async throws {
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor)
        let events = TurnEventStore(context: store.mainContext)
        let chat = controller.conversationID
        controller.draft = "查证"
        controller.send(turns: [])
        let anchor = try XCTUnwrap(executor.turns.first?.agentEventRef)
        try events.write(.agentCheckpoint, payload: ["version": 1], for: anchor)
        controller.interruptForBackgroundExpiration(anchor)
        try await waitUntilIdle(controller)
        let read = TurnEventStore(context: ModelContext(store))
        let interrupted = try read.turnViews(for: chat)
        XCTAssertEqual(interrupted.last?.status, .interrupted)
        XCTAssertEqual(try read.events(.agentCheckpoint, in: chat).count, 1)

        controller.retryInterrupted(agentEventRef: anchor, in: interrupted)
        controller.stop()
        try await waitUntilIdle(controller)
        let final = TurnEventStore(context: ModelContext(store))
        XCTAssertEqual(try final.turnViews(for: chat).last?.status, .cancelled)
        XCTAssertTrue(try final.events(.agentCheckpoint, in: chat).isEmpty)
    }

    func testInterruptedProgressStaysWithEarlierTurnOnRetry() async throws {
        let executor = RecordingExecutor()
        let (store, controller) = try makeSession(executor: executor)
        let chat = controller.conversationID
        let rows = TurnEventStore(context: store.mainContext)
        try rows.append(.userMessage, payload: UserMessagePayload(text: "查证"), to: chat)
        let anchor = try rows.append(.agentMessage, payload: AgentMessagePayload(text: "", status: .pending), to: chat)
        try rows.append(.agentMessage, payload: AgentMessagePayload(text: "核对报价", phase: .commentary), to: chat)
        try rows.append(.webSearch, payload: ChatActivity.search(id: "old", query: "price"), to: chat)
        try rows.append(.userMessage, payload: UserMessagePayload(text: "另一轮"), to: chat)
        let later = try rows.append(.agentMessage, payload: AgentMessagePayload(text: "独立答复"), to: chat)
        try store.mainContext.save()
        func read() throws -> [TurnView] {
            try TurnEventStore(context: ModelContext(store)).turnViews(for: chat)
        }
        controller.classifyInterruptedTurns(in: try read())
        let restored = try read()
        XCTAssertEqual(restored.map(\.status), [.interrupted, .completed])
        XCTAssertEqual(restored[0].processEvents.last?.visibleActivity?.state, .stopped)
        controller.retryInterrupted(agentEventRef: anchor, in: restored)
        controller.retryInterrupted(agentEventRef: anchor, in: restored)
        defer { controller.stop() }
        XCTAssertEqual(executor.turns.count, 1)
        XCTAssertEqual(executor.turns.first?.history.count, 0)
        controller.handle(event: .progressReport("核对报价"), agentEventRef: anchor)
        controller.handle(event: .progressReport("再查日期"), agentEventRef: anchor)
        controller.stop()
        controller.handle(event: .progressReport("已停止"), agentEventRef: anchor)
        try await waitUntilIdle(controller)
        let saved = try read()
        XCTAssertEqual(saved.map(\.status), [.cancelled, .completed])
        XCTAssertEqual(saved[0].processEvents.map(\.kind), [.agentMessage, .webSearch, .agentMessage])
        XCTAssertEqual(saved[0].finalAnswer?.id, anchor.id)
        XCTAssertEqual(saved[1].finalAnswer?.id, later.id)
        XCTAssertEqual(try agentMessage(in: saved[1]).text, "独立答复")
        XCTAssertTrue(saved[1].processEvents.isEmpty)
        let history = controller.makeHistoryMessages(turns: [saved[0]], currentUser: saved[1].userEvent, currentAttachments: [])
        XCTAssertEqual(history.filter { $0.role != .system }.map(\.id), saved.map(\.userEvent.id))
    }

    func testSearchCountSurvivesNextLookupAndStopping() async throws {
        let (store, controller) = try makeSession(executor: RecordingExecutor())
        controller.draft = "调研黄金走势"
        controller.send(turns: [])
        let answer = try XCTUnwrap(controller.liveAgentEventRef)
        defer { controller.stop() }
        func emit(_ event: ChatStreamEvent) { controller.handle(event: event, agentEventRef: answer) }
        let urls = (1...85).compactMap { ChatWebSource(url: "https://example.org/\($0)", title: "资料 \($0)") }
        func check(_ count: Int) throws {
            let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            let details = controller.liveResponseDetails ?? .rebuild(from: turn.agentEvents)
            let rows = turn.processRows(details: details)
            XCTAssertEqual(rows.count, 2)
            guard case .search(let group) = rows.last else { return XCTFail("missing search") }
            XCTAssertEqual(group.pages.map(\.url), urls.prefix(count).map(\.url))
        }
        emit(.progressReport("核对金价和利率。"))
        // The server lists 35 URLs but sends only seven on the activity itself.
        let first = ChatActivity(id: "a:web:0:0", kind: .search, state: .completed, queries: ["gold"], results: Array(urls.prefix(7)))
        emit(.researchActivity(first))
        emit(.webSearch(.init(phase: .summary, queries: first.queries, sources: Array(urls.prefix(35)), activities: [])))
        try check(35)
        var next = ChatActivity.search(id: "b:web:0:0", query: "rates")
        emit(.webSearch(.init(phase: .started(id: "b:0:0"), queries: next.queries, sources: [], activities: [next])))
        try check(35)
        next.state = .completed
        next.results = Array(urls.dropFirst(34))
        emit(.webSearch(.init(phase: .finished(id: "b:0:0"), queries: next.queries, sources: next.results, activities: [next])))
        try check(85)
        emit(.researchActivity(.search(id: "c:web:0:0", query: "price")))
        try check(85)
        controller.stop()
        try await waitUntilIdle(controller)
        XCTAssertNil(controller.liveResponseDetails)
        try check(85)
    }

    func testProgressSurvivesDraftDiscardAndCancellationInOrder() async throws {
        let (store, controller) = try makeSession(executor: RecordingExecutor())
        controller.draft = "查证"
        controller.send(turns: [])
        let answer = try XCTUnwrap(controller.liveAgentEventRef)
        defer { controller.stop() }
        func emit(_ event: ChatStreamEvent) { controller.handle(event: event, agentEventRef: answer) }
        emit(.textDelta("临时草稿"))
        emit(.discardDraft)
        emit(.progressReport("  核对报价 "))
        emit(.progressReport("核对报价"))
        var search = ChatActivity.search(id: "a", query: "price")
        emit(.researchActivity(search))
        let running = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        XCTAssertEqual(running.processEvents.map(\.kind), [.agentMessage, .webSearch])
        XCTAssertEqual(running.processEvents.last?.visibleActivity?.state, .running)
        XCTAssertEqual(try agentMessage(in: running).text, "")
        let context = store.mainContext
        let conversation = try XCTUnwrap(context.fetch(FetchDescriptor<ConversationEntity>()).first)
        let model = try XCTUnwrap(context.fetch(FetchDescriptor<ModelProfileEntity>()).first)
        let provider = try XCTUnwrap(context.fetch(FetchDescriptor<ProviderProfileEntity>()).first)
        let reopened = ChatSessionController(conversation: conversation, model: model, provider: provider,
                                             availableModels: [model], availableProviders: [provider],
                                             container: controller.container, modelContext: context)
        reopened.classifyInterruptedTurns(in: [running])
        XCTAssertEqual(try latestTurn(in: ModelContext(store), conversationID: controller.conversationID).status, .pending)
        reopened.draft = "不要重复发送"
        reopened.send(turns: [running])
        XCTAssertFalse(reopened.isSending)
        let citation = try XCTUnwrap(ChatWebSource(url: "https://example.org/summary", title: "Summary", cited: true))
        emit(.webSearch(.init(phase: .summary, queries: [], sources: [citation], activities: [])))
        emit(.progressReport("核对日期"))
        search.state = .completed
        emit(.researchActivity(search))
        emit(.textDelta("另一段草稿"))
        emit(.discardDraft)
        controller.stop()
        try await waitUntilIdle(controller)
        emit(.progressReport("迟到的进度"))
        let saved = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        XCTAssertEqual(saved.finalAnswer?.id, answer.id)
        XCTAssertEqual(saved.status, .cancelled)
        XCTAssertEqual(saved.processEvents.map(\.kind), [.agentMessage, .webSearch, .agentMessage])
        XCTAssertEqual(saved.activityEvents.count, 1)
        XCTAssertEqual(ChatResponseDetails.rebuild(from: saved.agentEvents).sources, [citation])
        XCTAssertEqual(saved.processEvents[1].visibleActivity?.state, .completed)
    }

    func testDirectTextRunsTheProviderAndCommitsItsStreamingReply() async throws {
        let registry = ProviderRegistry(factories: [EchoProvider()])
        let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry)
        controller.draft = "晚安"
        controller.send(turns: [])
        try await waitUntilIdle(controller)
        let rows = try ModelContext(store).fetch(FetchDescriptor<TurnEventEntity>())
        XCTAssertEqual(rows.filter { $0.kind == .userMessage || $0.kind == .agentMessage }.count, 2)
        let reply = try XCTUnwrap(rows.first { $0.kind == .agentMessage }?.decode(AgentMessagePayload.self))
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
        controller.send(turns: [], cardMessage: "提交人数\n{\"count\":5}")
        controller.stop()
        try await waitUntilIdle(controller)
        XCTAssertEqual(controller.draft, "留在输入框")
        let messages = try ModelContext(store).fetch(FetchDescriptor<TurnEventEntity>())
        XCTAssertEqual(messages.filter { $0.kind == .userMessage }.compactMap { $0.decode(UserMessagePayload.self)?.text },
                       ["提交人数\n{\"count\":5}"])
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
        let conversationID = UUID()
        do {
            let store = try PersistenceController.makeModelContainer(at: url)
            let events = TurnEventStore(context: store.mainContext)
            try events.append(.userMessage, payload: UserMessagePayload(text: "出游预算"), to: conversationID)
            let answer = try events.append(.agentMessage, payload: AgentMessagePayload(text: snapshot), to: conversationID)
            answer.id = id
            // Store the original version 1 payload inside the event to exercise the history reader.
            let card = TurnEventEntity(conversationID: conversationID, seq: answer.seq + 1,
                                       kind: .generativeReply, payloadJSON: String(decoding: bytes, as: UTF8.self))
            store.mainContext.insert(card)
            try store.mainContext.save()
        }
        let store = try PersistenceController.makeModelContainer(at: url)
        let turn = try latestTurn(in: store.mainContext, conversationID: conversationID)
        let message = try XCTUnwrap(turn.finalAnswer)
        let reply = try XCTUnwrap(generativeReply(in: turn))
        XCTAssertEqual(try agentMessage(in: turn).text, snapshot)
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
        let conversationID: UUID
        do {
            let (store, controller) = try makeSession(executor: DirectTurnExecutor(), registry: registry,
                                                      baseURL: "https://api.deepseek.com/v1", modelID: "deepseek-flash", storeURL: url)
            controller.draft = "做一份三人出游预算"
            controller.send(turns: [])
            try await waitUntilIdle(controller)
            conversationID = controller.conversationID
            XCTAssertEqual(try TurnEventStore(context: store.mainContext).turnViews(for: conversationID).count, 1)
        }

        let reopened = try PersistenceController.makeModelContainer(at: url)
        let turn = try latestTurn(in: reopened.mainContext, conversationID: conversationID)
        let answer = try XCTUnwrap(turn.finalAnswer)
        let message = try agentMessage(in: turn)
        let reply = try XCTUnwrap(generativeReply(in: turn))
        XCTAssertEqual(turn.status, .completed)
        XCTAssertEqual(reply.blocks.map(\.kind), ["markdown", "openui", "markdown", "openui"])
        XCTAssertEqual(reply.blocks.map(\.fallbackText), ["行程说明\n", "门票 ¥120", "分项说明\n", "餐饮 ¥180"])
        XCTAssertEqual(message.text, "行程说明\n\n门票 ¥120\n\n分项说明\n\n餐饮 ¥180")
        XCTAssertTrue(reply.blocks.compactMap { $0.payload?.surface }.allSatisfy { $0.sourceMessageId == answer.id })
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
            controller.send(turns: [])
            let deadline = ContinuousClock.now.advanced(by: .seconds(4))
            while CardRepairTransport.pending.withLock({ $0 == nil }) && ContinuousClock.now < deadline {
                try await Task.sleep(for: .milliseconds(10))
            }
            let repair = try XCTUnwrap(CardRepairTransport.pending.withLock { $0 })
            let liveTurn = try latestTurn(in: store.mainContext, conversationID: controller.conversationID)
            let live = try agentMessage(in: liveTurn)
            XCTAssertTrue(controller.isSending)
            XCTAssertEqual(controller.statusText, "正在回答…")
            XCTAssertEqual(live.status, .streaming)
            XCTAssertEqual(live.text, "前文\n")
            XCTAssertNil(generativeReply(in: liveTurn))

            if outcome == "cancelled" {
                controller.stop()
            } else {
                let program = outcome == "repaired"
                    ? #"root = Col([Text("票价 ¥120", color:"muted")])"#
                    : #"root = Col([Unknown("票价 ¥120")])"#
                repair(program)
            }
            try await waitUntilIdle(controller)
            let savedTurn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            let saved = try agentMessage(in: savedTurn)
            XCTAssertEqual(saved.status, outcome == "cancelled" ? .cancelled : .completed)
            XCTAssertTrue(saved.text.hasSuffix("回复尾段"))
            if outcome == "repaired" {
                let blocks = try XCTUnwrap(generativeReply(in: savedTurn)?.blocks)
                XCTAssertEqual(blocks.map(\.kind), ["markdown", "openui", "markdown"])
                XCTAssertEqual(blocks[1].payload?.surface?.sourceMessageId, savedTurn.finalAnswer?.id)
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
            controller.send(turns: [])
            try await waitUntilIdle(controller)
            let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
            let reply = try agentMessage(in: turn)
            XCTAssertEqual(reply.status, .completed)
            // 替身对非 deepseek-flash 模型只回正文，因此没有可落库的 OpenUI 块；
            // 但出站系统提示在开关开启时已经携带完整 OpenUI 目录（见下方 policy 断言）。
            XCTAssertNil(generativeReply(in: turn))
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
        controller.send(turns: [])
        let first = try XCTUnwrap(executor.turns.last?.agentEventRef)
        // 门控只认「生成式界面」开关：关闭时任何模型都没有卡片指令，开启后不再区分服务商与模型。
        UserDefaults.standard.set(false, forKey: GenerativeUIPreferences.enabled)
        XCTAssertNil(controller.cardInstructionsForReply())
        UserDefaults.standard.set(true, forKey: GenerativeUIPreferences.enabled)
        let cardPrompt = try XCTUnwrap(controller.cardInstructionsForReply())
        XCTAssertTrue(cardPrompt.contains("```openui-lang\nroot = Col("))
        XCTAssertFalse(cardPrompt.contains(ChatWidget.fence))
        controller.handle(event: .textDelta("正文\n```openui-lang\nroot = Card([a])\na = Text(\"旧卡\")\n"), agentEventRef: first)
        XCTAssertNil(controller.liveGenerativeReply)
        XCTAssertEqual(first.decode(AgentMessagePayload.self)?.text, "正文\n")
        controller.handle(event: .textDelta("```"), agentEventRef: first)
        XCTAssertEqual(controller.liveGenerativeReply?.blocks.last?.fallbackText, "旧卡")
        let surface = try XCTUnwrap(controller.liveGenerativeReply?.blocks.last?.payload?.surface)
        XCTAssertTrue(controller.newCardIDs.contains(surface.surfaceId))
        controller.handle(event: .textDelta("\n继续生成正文"), agentEventRef: first)
        XCTAssertEqual(controller.newCardIDs, [surface.surfaceId])

        let liveTurn = try latestTurn(in: store.mainContext, conversationID: controller.conversationID)
        XCTAssertNil(generativeReply(in: liveTurn))
        controller.handle(event: .discardDraft, agentEventRef: first)
        XCTAssertNil(controller.liveGenerativeReply)
        XCTAssertEqual(first.decode(AgentMessagePayload.self)?.text, "")
        controller.handle(event: .textDelta("保留正文\n```openui-lang\nroot = Card([a])\na = Text(\"未提交\")\n"), agentEventRef: first)
        controller.stop()
        try await waitUntilIdle(controller)
        let cancelledTurn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        XCTAssertEqual(cancelledTurn.finalAnswer?.id, first.id)
        let cancelled = try agentMessage(in: cancelledTurn)
        XCTAssertEqual(cancelled.status, .cancelled)
        XCTAssertNil(generativeReply(in: cancelledTurn))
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
                controller.send(turns: [])
                try await waitUntilIdle(controller)
                let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
                let reply = try agentMessage(in: turn)
                let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
                let rows = details.visibleActivities
                let requests = CreationTransportFixture.requests.withLock { $0 }
                let error = needsReference ? "参考图搜索没有返回图片" : "测试生图服务失败"
                if !usesTool {
                    XCTAssertEqual(reply.text, "准备画面。")
                    XCTAssertEqual(reply.status, .completed)
                    XCTAssertTrue(requests.isEmpty)
                    XCTAssertTrue(rows.isEmpty)
                    continue
                }
                XCTAssertTrue(reply.text.contains(error))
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
        controller.send(turns: [])
        try await waitUntilIdle(controller)
        let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        let reply = try agentMessage(in: turn)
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
        controller.send(turns: [])
        try await waitUntilIdle(controller)
        let turn = try latestTurn(in: ModelContext(store), conversationID: controller.conversationID)
        let reply = try agentMessage(in: turn)
        let details = ChatResponseDetails.rebuild(from: turn.agentEvents)
        let activities = details.activityTimeline.filter { $0.kind == .createImage }
        XCTAssertEqual(activities.map(\.state), [.failed, .completed])
        XCTAssertEqual(Set(activities.map(\.id)).count, 2)
        XCTAssertEqual(activities.first?.errorCode, "第一次生图失败")
        XCTAssertEqual(details.media.map(\.kind), [.image])
        XCTAssertEqual(reply.status, .completed)
        XCTAssertEqual(reply.text, "修订版已生成。")
        XCTAssertEqual(RetryCreationTransport.counts.withLock { $0.images }, 2)
    }

    private func latestTurn(in context: ModelContext, conversationID: UUID) throws -> TurnView {
        try XCTUnwrap(TurnEventStore(context: context).turnViews(for: conversationID).last)
    }

    private func agentMessage(in turn: TurnView, file: StaticString = #filePath, line: UInt = #line) throws -> AgentMessagePayload {
        let payload: AgentMessagePayload? = if case .agentMessage(let value) = turn.finalAnswer?.payload {
            value
        } else {
            nil
        }
        return try XCTUnwrap(payload, file: file, line: line)
    }

    private func generativeReply(in turn: TurnView) -> GenerativeReply? {
        for event in turn.agentEvents.reversed() {
            if case .generativeReply(let reply) = event.payload { return reply }
        }
        return nil
    }

    private func makeSession(executor: any TurnExecutor, registry: ProviderRegistry? = nil,
                             credentials: KeychainCredentialStore = KeychainCredentialStore(),
                             toolSession: URLSession? = nil, baseURL: String = "https://example.invalid",
                             modelID: String = "test", storeURL: URL? = nil,
                             character: CharacterProfileEntity? = nil,
                             modelCapabilities: ModelCapabilities = .textOnly,
                             isDraft: Bool = false) throws -> (ModelContainer, ChatSessionController) {
        let schema = Schema([ProviderProfileEntity.self, ModelProfileEntity.self,
                             ConversationEntity.self, TurnEventEntity.self, CharacterProfileEntity.self])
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
        var tools = Set<String>()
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
                    let definitions = body["tools"] as? [[String: Any]] ?? []
                    $0.tools.formUnion(definitions.compactMap { ($0["function"] as? [String: Any])?["name"] as? String })
                    $0.system = system.joined(separator: "\n")
                    $0.firstDialogueRole = firstDialogueRole
                    $0.assistantHistory = outgoingAssistants
                    $0.usedProfilePrompt = showsProfile
                    $0.offeredPortrait = offersPortrait
                    XCTAssertTrue($0.queries.isEmpty || $0.queries == ["雾原真的图片"])
                    return $0.forcesCard
                }
                if forcesCard && firstDialogueRole == "assistant" {
                    status = 400
                    mime = "application/json"
                    data = Data(#"{"error":{"message":"an assistant message must follow a user message"}}"#.utf8)
                    break
                }
                let hasImage = Self.state.withLock { $0.queries == ["雾原真的图片"] }
                var answer = hasImage ? "图片已展示。" : "雾原真是《东京喰种》中的角色。"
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
                        choice = ["delta": ["content": retry ? "已换用另一个名字找到图片。" : "有候选，但我无法获取可展示的图片。"]]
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

    func sample(_ step: ModelStep, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply {
        let request = step.request
        let text: String
        if let tools = request.creationTools {
            if stopsToolLoop { emit(.toolLoopStopped) }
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
        emit(.textDelta(text))
        return ModelReply(text: text)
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

private final class CheckpointTransport: URLProtocol, @unchecked Sendable {
    static let receipts = Mutex<[[String]]>([])
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        let json = try? ImageSearchRecoveryHTTPFixture.requestJSON(request)
        let messages = json?["messages"] as? [[String: Any]] ?? []
        let ids = messages.compactMap { $0["tool_call_id"] as? String }
        let attempt = Self.receipts.withLock { $0.append(ids); return $0.count }
        let body: String
        switch attempt {
        case 1: body = #"{"choices":[{"message":{"tool_calls":[{"id":"progress","type":"function","function":{"name":"report_progress","arguments":"{\"message\":\"核对预报\"}"}},{"id":"lookup","type":"function","function":{"name":"use_native_web_search","arguments":"{\"query\":\"weather\"}"}}]},"finish_reason":"tool_calls"}]}"#
        case 2: body = #"{"choices":[{"message":{"content":"weather verified","server_tool_calls":[{"index":0,"calls":[{"index":0,"action":{"type":"search","queries":["weather"]},"sources":[{"url":"https://example.org/weather","title":"Forecast"}]}]}]},"finish_reason":"stop"}]}"#
        case 3: body = #"{"error":{"message":"interrupted"}}"#
        default: body = #"{"choices":[{"message":{"content":"已恢复。"},"finish_reason":"stop"}]}"#
        }
        let response = HTTPURLResponse(url: request.url!, statusCode: attempt == 3 ? 503 : 200,
            httpVersion: nil, headerFields: ["Content-Type": "application/json"])!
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
    var call: AgentToolCall?
    let providerType: ProviderType = .openAICompatible

    func makeProvider(configuration: ProviderConfiguration, credentialProvider: any ProviderCredentialProviding) throws -> any LLMProvider { self }
    func validateConnection() async throws {}
    func availableModels() async throws -> [RemoteModel] { [] }

    func sample(_ step: ModelStep, emit: (ChatStreamEvent) -> Void) async throws -> ModelReply {
        guard case let .text(question) = step.request.messages.last?.content.first else { return ModelReply() }
        if let call, step.tools.contains(where: { $0.function?.name == call.name }) {
            return ModelReply(calls: [call])
        }
        emit(.textDelta("收到："))
        emit(.textDelta(question))
        return ModelReply(text: "收到：" + question)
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
