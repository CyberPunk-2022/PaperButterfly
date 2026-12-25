#if DEBUG
import Foundation
import PaperButterflyCore
import SwiftData
import UIKit

@MainActor
enum ConversationSearchFixtures {
    // MARK: - 写入辅助

    private static func appendEvent(_ kind: TurnEventKind, payload: some Encodable,
                                     conversationID: UUID, context: ModelContext,
                                     seq: inout Int64) throws {
        guard let data = try? JSONEncoder().encode(payload),
              let json = String(data: data, encoding: .utf8) else { return }
        seq += 1
        let entity = TurnEventEntity(conversationID: conversationID, seq: seq, kind: kind, payloadJSON: json)
        context.insert(entity)
    }

    private static func appendUser(_ text: String, conversationID: UUID, context: ModelContext,
                                    seq: inout Int64, createdAt: Date = Date()) throws {
        let payload = UserMessagePayload(text: text)
        guard let data = try? JSONEncoder().encode(payload), let json = String(data: data, encoding: .utf8) else { return }
        seq += 1
        let entity = TurnEventEntity(conversationID: conversationID, seq: seq,
                                      kind: .userMessage, payloadJSON: json, createdAt: createdAt)
        context.insert(entity)
    }

    private static func appendAgent(_ text: String, conversationID: UUID, context: ModelContext,
                                     seq: inout Int64, createdAt: Date = Date(),
                                     generativeReply: GenerativeReply? = nil,
                                     responseDetails: ChatResponseDetails? = nil) throws {
        var payload = AgentMessagePayload(text: text, phase: .finalAnswer, status: .completed)
        payload.references = responseDetails?.referenceSnapshot
        guard let data = try? JSONEncoder().encode(payload), let json = String(data: data, encoding: .utf8) else { return }
        seq += 1
        let entity = TurnEventEntity(conversationID: conversationID, seq: seq,
                                      kind: .agentMessage, payloadJSON: json, createdAt: createdAt)
        context.insert(entity)
        // 生成式回复
        if let reply = generativeReply,
           let replyData = try? JSONEncoder().encode(reply), let replyJSON = String(data: replyData, encoding: .utf8) {
            seq += 1
            let replyEntity = TurnEventEntity(conversationID: conversationID, seq: seq,
                                               kind: .generativeReply, payloadJSON: replyJSON, createdAt: createdAt)
            context.insert(replyEntity)
        }
        // responseDetails 中的活动
        if let details = responseDetails {
            for activity in details.activityTimeline {
                if let actData = try? JSONEncoder().encode(activity), let actJSON = String(data: actData, encoding: .utf8) {
                    seq += 1
                    let actEntity = TurnEventEntity(conversationID: conversationID, seq: seq,
                                                     kind: .webSearch, payloadJSON: actJSON, createdAt: createdAt)
                    context.insert(actEntity)
                }
            }
        }
    }

    // MARK: - seed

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
        let cardTime = ProcessInfo.processInfo.arguments.contains("-delay-conversation-search-position") ? 16.5 : 1.0

        context.insert(provider)
        context.insert(model)
        if ProcessInfo.processInfo.arguments.contains("-character-draft-fixture") {
            let demo = ConversationEntity(title: "深夜书店", modelProfileID: model.id)
            context.insert(demo)
            var seq: Int64 = 0
            try appendUser("帮我新建一个角色，叫林晚，是深夜书店的店主。", conversationID: demo.id, context: context, seq: &seq)
            var reply = AgentMessagePayload(text: "已拟好角色草稿，可以预览并修改。", phase: .finalAnswer, status: .completed)
            reply.characterDraft = CharacterDraft(arguments: #"""
            {"name":"林晚","setting":"你在旧城区经营一家只在夜里开门的书店。你说话温和，习惯用一本书回应陌生人的心事。",
             "greeting":"雨还没停。进来坐会儿吧，窗边那盏灯是给你留的。","scene":"深秋的雨夜，旧城区的书店。",
             "behaviorGuidelines":"不替读者决定行动。","storyOutline":"一起寻找旧书里的手写信。"}
            """#)
            try appendEvent(.agentMessage, payload: reply, conversationID: demo.id, context: context, seq: &seq)
            try context.save()
            return
        }
        if ProcessInfo.processInfo.arguments.contains("-conversation-search-process") {
            let demo = ConversationEntity(title: "周末书展", modelProfileID: model.id)
            context.insert(demo)
            var seq: Int64 = 0
            try appendUser("帮我查一下周末书展的活动安排。", conversationID: demo.id, context: context, seq: &seq)
            try appendAgent("周六上午有新书分享会，周日下午有读者见面会。", conversationID: demo.id, context: context, seq: &seq)
            let longSearch = ProcessInfo.processInfo.arguments.contains("-conversation-search-long")
            if !longSearch {
                try appendEvent(.agentMessage, payload: AgentMessagePayload(text: "我先核对主办方的日程和场馆公告。", phase: .commentary),
                                conversationID: demo.id, context: context, seq: &seq)
            }
            var search = ChatActivity.search(id: "search", query: "书展 活动日程")
            search.state = .completed
            search.results = [ChatWebSource(url: "https://example.org/fair#events", title: "书展日程"),
                              ChatWebSource(url: "https://example.org/meet", title: "读者见面会")].compactMap { $0 }
            try appendEvent(.webSearch, payload: search, conversationID: demo.id, context: context, seq: &seq)
            var more = ChatActivity.search(id: "more", query: "书展 场馆公告")
            more.state = .completed
            more.results = [ChatWebSource(url: "https://example.org/venue", title: "场馆公告")].compactMap { $0 }
            if longSearch {
                more.results += (1...24).compactMap {
                    ChatWebSource(url: "https://example.org/result/\($0)", title: "活动介绍 \($0)")
                }
            }
            try appendEvent(.webSearch, payload: more, conversationID: demo.id, context: context, seq: &seq)
            var read = ChatActivity.search(id: "read", query: "")
            read.kind = .fetchPage
            read.state = .completed
            read.page = ChatWebSource(url: "https://example.org/fair", title: "周末书展活动日程")
            try appendEvent(.pageFetch, payload: read, conversationID: demo.id, context: context, seq: &seq)
            try context.save()
            return
        }
        if ProcessInfo.processInfo.arguments.contains("-character-backdrop-fixture") {
            // Alternating light and dark bands expose any backdrop bleeding through the text.
            role.name = "图书管理员"
            roleChat.title = role.name
            role.greeting = "欢迎回来。上次借的那本书看完了吗？"
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            role.background = UIGraphicsImageRenderer(size: CGSize(width: 400, height: 800), format: format).pngData { renderer in
                for column in 0..<8 {
                    (column.isMultiple(of: 2) ? UIColor(white: 0.08, alpha: 1) : UIColor(white: 0.94, alpha: 1)).setFill()
                    renderer.fill(CGRect(x: column * 50, y: 0, width: 50, height: 800))
                }
            }
            context.insert(role)
            context.insert(roleChat)
            var seq: Int64 = 0
            try appendAgent(role.greeting, conversationID: roleChat.id, context: context, seq: &seq)
            try appendUser("看完了，还有类似的书吗？", conversationID: roleChat.id, context: context, seq: &seq)
            try appendAgent("有。我给你留了两本，放在窗边的书架上。", conversationID: roleChat.id, context: context, seq: &seq)
            try context.save()
            return
        }
        context.insert(chat)
        context.insert(unrelated)

        if ProcessInfo.processInfo.arguments.contains("-conversation-language-fixture") {
            chat.updatedAt = Date().addingTimeInterval(-86_420)
            unrelated.updatedAt = Date().addingTimeInterval(-3_620)
        }

        // chat: 助手回复含 OpenUI 卡片
        var chatSeq: Int64 = 0
        try appendAgent("CARDBODY\n```openui-lang\n\(program)\n```\néclair",
                        conversationID: chat.id, context: context, seq: &chatSeq,
                        createdAt: Date(timeIntervalSince1970: cardTime))

        if ProcessInfo.processInfo.arguments.contains("-conversation-gallery-language") {
            let gallery = ConversationEntity(title: "Gallery Language Fixture", modelProfileID: model.id)
            context.insert(gallery)
            var gallerySeq: Int64 = 0
            try appendAgent("Gallery fixture", conversationID: gallery.id, context: context, seq: &gallerySeq)
        }

        // roleChat: 角色开场白 + 用户消息
        context.insert(role)
        context.insert(roleChat)
        var roleChatSeq: Int64 = 0
        let needsOpeningRepair = ProcessInfo.processInfo.arguments.contains("-character-opening-repair-fixture")
        if needsOpeningRepair {
            role.setting = "守夜"
        } else {
            try appendAgent(role.greeting, conversationID: roleChat.id, context: context, seq: &roleChatSeq,
                            createdAt: Date(timeIntervalSince1970: 1))
        }
        try appendUser("ROLEBODY", conversationID: roleChat.id, context: context, seq: &roleChatSeq,
                       createdAt: Date(timeIntervalSince1970: 2))
        if needsOpeningRepair {
            try appendAgent("SAVEDREPLY", conversationID: roleChat.id, context: context, seq: &roleChatSeq,
                            createdAt: Date(timeIntervalSince1970: 3))
        }

        for index in 3...30 {
            try appendUser("Later message \(index)", conversationID: chat.id, context: context, seq: &chatSeq,
                           createdAt: Date(timeIntervalSince1970: Double(index)))
            if !needsOpeningRepair {
                try appendUser("Later message \(index)", conversationID: roleChat.id, context: context, seq: &roleChatSeq,
                               createdAt: Date(timeIntervalSince1970: Double(index)))
            }
        }

        if ProcessInfo.processInfo.arguments.contains("-conversation-search-scroll") {
            let now = Date()
            for index in 1...24 {
                let time = now.addingTimeInterval(Double(index))
                context.insert(ConversationEntity(title: "Browse Chat \(index)", modelProfileID: model.id, updatedAt: time))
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
            var unrelatedSeq: Int64 = 0; var olderRoleChatSeq: Int64 = 0
            let messages: [(UUID, Bool, String, Double)] = [
                (chat.id, true, "最早的 Weekly 记录，Weekly 出现两次", 4),
                (chat.id, false, "较早的会议卡片\n```openui-lang\nroot = Col([Text(\"较早的 Weekly 议题\")])\n```", 3),
                (unrelated.id, true, "下次 Weekly 带上笔记", 2),
                (chat.id, true, "周五 Weekly 确认发布安排", 1),
                (olderRoleChat.id, false, "Weekly 开场白不参与搜索", 6),
                (olderRoleChat.id, false, "在上一次 Weekly 决定了标题", 5),
                (roleChat.id, true, "对一下今天的 Weekly", 1)
            ]
            for (conversationID, isUser, body, daysAgo) in messages {
                let createdAt = now.addingTimeInterval(-daysAgo * 86_400)
                var seqRef: Int64
                if conversationID == chat.id { seqRef = chatSeq }
                else if conversationID == unrelated.id { seqRef = unrelatedSeq }
                else if conversationID == olderRoleChat.id { seqRef = olderRoleChatSeq }
                else { seqRef = roleChatSeq }
                if isUser {
                    try appendUser(body, conversationID: conversationID, context: context, seq: &seqRef, createdAt: createdAt)
                } else {
                    try appendAgent(body, conversationID: conversationID, context: context, seq: &seqRef, createdAt: createdAt)
                }
                if conversationID == chat.id { chatSeq = seqRef }
                else if conversationID == unrelated.id { unrelatedSeq = seqRef }
                else if conversationID == olderRoleChat.id { olderRoleChatSeq = seqRef }
                else { roleChatSeq = seqRef }
            }
            for index in 1...30 {
                try appendUser("After the search results \(index)", conversationID: chat.id, context: context, seq: &chatSeq,
                               createdAt: now.addingTimeInterval(Double(index)))
                try appendUser("After the search results \(index)", conversationID: olderRoleChat.id, context: context, seq: &olderRoleChatSeq,
                               createdAt: now.addingTimeInterval(Double(index)))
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
            let webProgram = "root = Col([HtmlView(\(String(decoding: escaped, as: UTF8.self)), 180, \"Web attachment\")])"
            context.insert(webpage)
            var webSeq: Int64 = 0
            try appendAgent("WEBANCHOR\n```openui-lang\n\(webProgram)\n```",
                            conversationID: webpage.id, context: context, seq: &webSeq,
                            createdAt: Date(timeIntervalSince1970: 1))
        }

        if ProcessInfo.processInfo.arguments.contains("-conversation-reply-layout") {
            let layoutChat = ConversationEntity(title: "回复排版", modelProfileID: model.id)
            context.insert(layoutChat)
            var layoutSeq: Int64 = 0
            let turns: [(Bool, String)] = [
                (true, "中午好"), (false, "欢迎回来。今天想聊些什么？"),
                (true, "帮我整理今天的安排"), (false, "可以从这两件事开始。")
            ]
            for (index, turn) in turns.enumerated() {
                let createdAt = Date(timeIntervalSince1970: Double(index))
                if turn.0 {
                    try appendUser(turn.1, conversationID: layoutChat.id, context: context,
                                   seq: &layoutSeq, createdAt: createdAt)
                } else if index == turns.count - 1 {
                    let includesSource = ProcessInfo.processInfo.arguments.contains("-conversation-key-source")
                    let layoutProgram = includesSource
                        ? #"root = Card([Text("今日安排"), Text("[参考日程](https://example.org/official)")])"#
                        : #"root = Card([Text("今日安排"), Text("上午整理笔记，下午准备汇报。")])"#
                    let msgID = UUID()
                    let surface = GenerativeReplyBlock.Surface(surfaceId: "reply-layout", messageID: msgID,
                        catalogVersion: GenerativeUICatalog.version, program: layoutProgram)
                    let reply = GenerativeReply(blocks: [
                        .markdown(turn.1), .surface(surface, fallbackText: "上午整理笔记，下午准备汇报。")
                    ])
                    var details: ChatResponseDetails? = nil
                    if includesSource {
                        let detailsJSON = #"{"reasoning":"","webSearchEnabled":true,"usedWebSearch":true,"searchQueries":["日程"],"sources":[{"url":"https://example.org/result","title":"搜索候选","cited":false},{"url":"https://example.org/official#1","title":"官方日程表","cited":false}]}"#
                        details = try? JSONDecoder().decode(ChatResponseDetails.self, from: Data(detailsJSON.utf8))
                    }
                    try appendAgent(reply.textSnapshot ?? turn.1, conversationID: layoutChat.id,
                                   context: context, seq: &layoutSeq, createdAt: createdAt,
                                   generativeReply: reply, responseDetails: details)
                } else {
                    try appendAgent(turn.1, conversationID: layoutChat.id, context: context,
                                   seq: &layoutSeq, createdAt: createdAt)
                }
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
                try context.delete(model: TurnEventEntity.self,
                                   where: #Predicate { $0.conversationID == conversationID })
            } else if arguments.contains("-conversation-search-remove-only-target") {
                try context.delete(model: TurnEventEntity.self,
                                   where: #Predicate { $0.id == messageID })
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
