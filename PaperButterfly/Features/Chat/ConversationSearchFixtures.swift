#if DEBUG
import Foundation
import PaperButterflyCore
import SwiftData

@MainActor
enum ConversationSearchFixtures {
    static func seed(_ store: ModelContainer, includeHTML: Bool = false) throws {
        let context = store.mainContext
        if ProcessInfo.processInfo.arguments.contains("-conversation-empty-store") { return }
        let provider = ProviderProfileEntity(name: "Search fixture", providerType: .openAICompatible,
                                             baseURLString: "https://example.invalid/v1")
        let model = ModelProfileEntity(providerID: provider.id, displayName: "Search fixture",
                                       modelIdentifier: "offline-fixture")
        let chat = ConversationEntity(title: "Card Search Fixture", modelProfileID: model.id,
                                      updatedAt: Date(timeIntervalSince1970: 1))
        let unrelated = ConversationEntity(title: "Unrelated Search Fixture", modelProfileID: model.id)
        let role = CharacterProfileEntity(name: "Role Search Fixture", setting: "", greeting: "GREETINGONLY",
                                          scene: "", avatar: nil, background: nil, modelProfileID: model.id)
        let roleChat = ConversationEntity(id: role.id, title: role.name, modelProfileID: model.id, characterID: role.id)
        let program = [#"root = Col([Chart("bar", [{name:"甲店", 总价:44}], "name", ["总价"]), Select($city, ["Paris", "LyonOption"], "City")])"#,
                       #"$city = "Paris""#].joined(separator: "\n")
        let cardTime = ProcessInfo.processInfo.arguments.contains("-delay-conversation-search-position") ? 16.5 : 1
        let card = MessageEntity(conversationID: chat.id, role: .assistant,
                                 text: "CARDBODY\n```openui-lang\n\(program)\n```\néclair",
                                 createdAt: Date(timeIntervalSince1970: cardTime))
        let opening = MessageEntity(conversationID: roleChat.id, role: .assistant, text: role.greeting,
                                    createdAt: Date(timeIntervalSince1970: 1))
        let user = MessageEntity(conversationID: roleChat.id, role: .user, text: "ROLEBODY",
                                 createdAt: Date(timeIntervalSince1970: 2))
        context.insert(provider)
        context.insert(model)
        context.insert(chat)
        context.insert(unrelated)
        if ProcessInfo.processInfo.arguments.contains("-conversation-language-fixture") {
            chat.updatedAt = Date().addingTimeInterval(-86_420)
            unrelated.updatedAt = Date().addingTimeInterval(-3_620)
        }
        if ProcessInfo.processInfo.arguments.contains("-conversation-gallery-language") {
            let gallery = ConversationEntity(title: "Gallery Language Fixture", modelProfileID: model.id)
            let message = MessageEntity(conversationID: gallery.id, role: .assistant, text: "Gallery fixture")
            if let image = ChatWebImage(url: "https://example.invalid/gallery.png") {
                var details = ChatResponseDetails()
                details.setDisplayImages([image])
                message.responseDetails = details
            }
            context.insert(gallery)
            context.insert(message)
        }
        context.insert(role)
        context.insert(roleChat)
        for message in [card, opening, user] { context.insert(message) }
        for index in 3...30 {
            for conversation in [chat, roleChat] {
                context.insert(MessageEntity(conversationID: conversation.id, role: .user,
                    text: "Later message \(index)", createdAt: Date(timeIntervalSince1970: Double(index))))
            }
        }
        if ProcessInfo.processInfo.arguments.contains("-conversation-search-scroll") {
            let now = Date()
            for index in 1...24 {
                let time = now.addingTimeInterval(Double(index))
                context.insert(ConversationEntity(title: "Browse Chat \(index)", modelProfileID: model.id,
                                                  updatedAt: time))
                let extra = CharacterProfileEntity(name: "Browse Role \(index)", setting: "", greeting: "",
                                                   scene: "", avatar: nil, background: nil, modelProfileID: model.id)
                extra.createdAt = time
                context.insert(extra)
            }
        }
        if ProcessInfo.processInfo.arguments.contains("-conversation-search-multiple-matches") {
            chat.title = "发布计划"
            unrelated.title = "个人备忘"
            let olderRoleChat = ConversationEntity(title: role.name, modelProfileID: model.id, characterID: role.id)
            context.insert(olderRoleChat)
            let now = Date()
            let messages: [(UUID, ChatRole, String, Double)] = [
                (chat.id, .user, "最早的 Weekly 记录，Weekly 出现两次", 4),
                (chat.id, .assistant, "较早的会议卡片\n```openui-lang\nroot = Col([Text(\"较早的 Weekly 议题\")])\n```", 3),
                (unrelated.id, .user, "下次 Weekly 带上笔记", 2),
                (chat.id, .user, "周五 Weekly 确认发布安排", 1),
                (olderRoleChat.id, .assistant, "Weekly 开场白不参与搜索", 6),
                (olderRoleChat.id, .assistant, "在上一次 Weekly 决定了标题", 5),
                (roleChat.id, .user, "对一下今天的 Weekly", 1)
            ]
            for (conversationID, sender, body, daysAgo) in messages {
                context.insert(MessageEntity(conversationID: conversationID, role: sender, text: body,
                    createdAt: now.addingTimeInterval(-daysAgo * 86_400)))
            }
            for index in 1...30 {
                for conversation in [chat, olderRoleChat] {
                    context.insert(MessageEntity(conversationID: conversation.id, role: .user,
                        text: "After the search results \(index)", createdAt: now.addingTimeInterval(Double(index))))
                }
            }
        }
        if includeHTML {
            let webpage = ConversationEntity(title: "Dynamic Web Card Fixture", modelProfileID: model.id)
            let html = """
                <style>.concealed { display: none }</style>
                <p class="concealed">HIDDENSTYLEONLY</p><p id="output">STATICMARKUP</p>
                <script>
                  setTimeout(() => {
                    const marker = "SOURCECODEONLY";
                    document.getElementById("output").textContent = "DYNAMIC" + "WEBRESULT";
                  }, 60);
                </script>
                """
            let escaped = try JSONEncoder().encode(html)
            let program = "root = Col([HtmlView(\(String(decoding: escaped, as: UTF8.self)), 180, \"Web attachment\")])"
            let message = MessageEntity(conversationID: webpage.id, role: .assistant,
                text: "WEBANCHOR\n```openui-lang\n\(program)\n```",
                createdAt: Date(timeIntervalSince1970: 1))
            context.insert(webpage)
            context.insert(message)
        }
        if ProcessInfo.processInfo.arguments.contains("-conversation-reply-layout") {
            let chat = ConversationEntity(title: "回复排版", modelProfileID: model.id)
            context.insert(chat)
            let turns: [(ChatRole, String)] = [
                (.user, "中午好"), (.assistant, "欢迎回来。今天想聊些什么？"),
                (.user, "帮我整理今天的安排"), (.assistant, "可以从这两件事开始。")
            ]
            for (index, turn) in turns.enumerated() {
                let message = MessageEntity(conversationID: chat.id, role: turn.0, text: turn.1,
                                            createdAt: Date(timeIntervalSince1970: Double(index)))
                if index == turns.count - 1 {
                    let includesSource = ProcessInfo.processInfo.arguments.contains("-conversation-key-source")
                    let program = includesSource
                        ? #"root = Card([Text("今日安排"), Text("[参考日程](https://example.org/official)")])"#
                        : #"root = Card([Text("今日安排"), Text("上午整理笔记，下午准备汇报。")])"#
                    let surface = GenerativeReplyBlock.Surface(surfaceId: "reply-layout", messageID: message.id,
                        catalogVersion: GenerativeUICatalog.version, program: program)
                    message.generativeReply = GenerativeReply(blocks: [
                        .markdown(turn.1), .surface(surface, fallbackText: "上午整理笔记，下午准备汇报。")
                    ])
                    message.text = message.generativeReply?.textSnapshot ?? turn.1
                    if includesSource {
                        let details = #"{"reasoning":"","webSearchEnabled":true,"usedWebSearch":true,"searchQueries":["日程"],"sources":[{"url":"https://example.org/result","title":"搜索候选","cited":false},{"url":"https://example.org/official#1","title":"官方日程表","cited":false}]}"#
                        message.responseDetails = try JSONDecoder().decode(ChatResponseDetails.self, from: Data(details.utf8))
                    }
                }
                context.insert(message)
            }
        }
        try context.save()
    }

    static func expireSearchResult(_ result: ConversationSearchResult?, in context: ModelContext) {
        let arguments = ProcessInfo.processInfo.arguments
        guard arguments.contains("-conversation-search-fixture"),
              let result, let messageID = result.messageID, let conversationID = result.conversationID else { return }
        do {
            if arguments.contains("-conversation-search-empty-target") {
                try context.delete(model: MessageEntity.self, where: #Predicate { $0.conversationID == conversationID })
            } else if arguments.contains("-conversation-search-remove-only-target") {
                try context.delete(model: MessageEntity.self, where: #Predicate { $0.id == messageID })
            } else {
                return
            }
            try context.save()
        } catch {
            assertionFailure("Could not clear the search fixture: \(error)")
        }
    }

    static func waitBeforePositioning(_ conversationTitle: String) async {
        let arguments = ProcessInfo.processInfo.arguments
        guard arguments.contains("-conversation-search-fixture"),
              arguments.contains("-delay-conversation-search-position"),
              conversationTitle == "Card Search Fixture" else { return }
        try? await Task.sleep(for: .seconds(10))
    }
}
#endif
