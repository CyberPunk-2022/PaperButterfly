import Foundation

public typealias CreativeAgentModel = @MainActor @Sendable (String, String) async throws -> String

@MainActor
public struct ImageReferencePlanner {
    private struct Subject: Decodable {
        let name: String
        let aliases: [String]
        let query: String

        var names: [String] { [name] + aliases }
    }

    private struct Plan: Decodable {
        let prompt: String
        let subjects: [Subject]
        let referenceQuery: String?

        enum CodingKeys: String, CodingKey {
            case prompt, subjects
            case referenceQuery = "reference_query"
        }
    }

    public struct PreparedTask: Sendable {
        fileprivate let description: String
        fileprivate let references: [String]
        fileprivate let names: [String]
        fileprivate let transparent: Bool
    }

    private let model: CreativeAgentModel
    private let search: @MainActor @Sendable (String) async throws -> [ChatWebImage]
    private let sample: @MainActor @Sendable (ChatWebImage) async throws -> Data?
    private let emit: @MainActor @Sendable (ChatActivity) -> Void

    public init(model: @escaping CreativeAgentModel,
                search: @escaping @MainActor @Sendable (String) async throws -> [ChatWebImage],
                sample: @escaping @MainActor @Sendable (ChatWebImage) async throws -> Data?,
                emit: @escaping @MainActor @Sendable (ChatActivity) -> Void) {
        self.model = model
        self.search = search
        self.sample = sample
        self.emit = emit
    }

    public func prepare(request: String, brief: String, references: ChatCreationPlan.ImageReferences,
                        suppliedImages: [String], format: MediaModelSettings.ImageFormat, canSearch: Bool) async throws -> PreparedTask {
        let response = try await model(Self.instructions, "用户原始要求\n\(request.prefix(2_000))\n\n主 Agent 提供的画面说明\n\(brief.prefix(2_000))")
        guard let plan = try? JSONDecoder().decode(Plan.self, from: Data(CreativeAgentText.json(response).utf8)),
              !plan.prompt.isEmpty, plan.subjects.count <= 3,
              plan.subjects.allSatisfy({ !CreativeAgentText.key($0.name).isEmpty && !$0.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty })
        else { throw MediaGenerationClient.Failure("生图 Agent 没有返回可用的创作计划。") }

        var subjects = plan.subjects
        let namedExample = Subject(name: "哆啦A梦", aliases: ["多啦A梦", "哆啦A夢", "多啦A夢", "Doraemon"],
                                   query: "哆啦A梦 Doraemon 官方角色造型")
        let requestKey = CreativeAgentText.key(request + "\n" + brief)
        let exampleKeys = Set(namedExample.names.map(CreativeAgentText.key))
        if exampleKeys.contains(where: { requestKey.contains($0) }) {
            if let index = subjects.firstIndex(where: { !exampleKeys.isDisjoint(with: $0.names.map(CreativeAgentText.key)) }) {
                let subject = subjects[index]
                subjects[index] = Subject(name: subject.name, aliases: subject.aliases + namedExample.names, query: subject.query)
            } else {
                subjects.append(namedExample)
            }
        }

        var selected: [String] = []
        let mustSearch = !subjects.isEmpty || references == .search
        if mustSearch, references == .none {
            throw MediaGenerationClient.Failure("这个角色需要先找到可核对的参考图。当前请求关闭了参考图搜索。")
        }
        if mustSearch || !suppliedImages.isEmpty {
            guard format == .ark else { throw MediaGenerationClient.Failure("本轮需要参考图，请配置支持参考图的生图接口。") }
        }
        if mustSearch && !canSearch {
            throw MediaGenerationClient.Failure("本轮需要先搜索参考图，请在设置中配置博查 API Key。")
        }

        if !subjects.isEmpty {
            for subject in subjects {
                if let reference = try await findReference(query: subject.query, names: subject.names, required: true) {
                    selected.append(reference)
                }
            }
        } else if format == .ark, canSearch, references != .none, suppliedImages.isEmpty || references == .search {
            let query = plan.referenceQuery?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if !query.isEmpty || references == .search,
               let reference = try await findReference(query: query.isEmpty ? brief : query, names: [], required: references == .search) {
                selected.append(reference)
            }
        }

        let names = subjects.flatMap(\.names)
        let description = CreativeAgentText.prompt(plan.prompt, omitting: names)
        guard !description.isEmpty else { throw MediaGenerationClient.Failure("没有准备好可用的画面描述。") }
        var inputs = selected
        for input in suppliedImages.prefix(max(0, 4 - inputs.count)) {
            if !subjects.isEmpty, !input.hasPrefix("data:image/") {
                guard let image = ChatWebImage(url: input), let data = try await sample(image), !data.isEmpty else {
                    throw MediaGenerationClient.Failure("无法读取你提供的参考图，请上传图片后重试。")
                }
                inputs.append("data:image/jpeg;base64,\(data.base64EncodedString())")
            } else {
                inputs.append(input)
            }
        }
        let transparent = CreativeAgentText.contains(request + "\n" + description, #"透明(?:背景|底)|transparent background"#)
        return PreparedTask(description: description, references: inputs, names: names, transparent: transparent)
    }

    private func findReference(query: String, names: [String], required: Bool) async throws -> String? {
        let keys = names.map(CreativeAgentText.key).filter { !$0.isEmpty }
        var queryKeys = Set<String>()
        let queries = ([query] + names).compactMap { raw -> String? in
            let term = String(raw.trimmingCharacters(in: .whitespacesAndNewlines).prefix(160))
            let key = CreativeAgentText.key(term)
            return !key.isEmpty && queryKeys.insert(key).inserted ? term : nil
        }.prefix(3)
        let id = "creation-reference:\(UUID())"
        var attemptedQueries: [String] = []
        var sampled = Set<URL>()
        var sawResults = false
        do {
            for term in queries {
                try Task.checkCancellation()
                if sampled.count >= ChatWebImage.limit { break }
                attemptedQueries.append(term)
                emit(ChatActivity(id: id, kind: .imageSearch, state: .running, text: "正在搜索参考图", queries: attemptedQueries))
                let images = try await search(term)
                try Task.checkCancellation()
                sawResults = sawResults || !images.isEmpty
                for image in images.prefix(ChatWebImage.limit) {
                    if sampled.count >= ChatWebImage.limit { break }
                    guard Self.matches(image, names: keys), sampled.insert(image.url).inserted else { continue }
                    let bytes: Data?
                    do {
                        bytes = try await sample(image)
                    } catch {
                        try Self.propagateCancellation(error)
                        continue
                    }
                    try Task.checkCancellation()
                    guard let bytes, !bytes.isEmpty else { continue }
                    let source = ChatWebSource(url: (image.sourceURL ?? image.url).absoluteString, title: image.title ?? image.sourcePageTitle ?? "参考图")
                    emit(ChatActivity(id: id, kind: .imageSearch, state: .completed, text: "已选中参考图",
                                      queries: attemptedQueries, results: [source].compactMap { $0 }))
                    return "data:image/jpeg;base64,\(bytes.base64EncodedString())"
                }
            }
            if !sampled.isEmpty { throw MediaGenerationClient.Failure("找到了参考图，但未能读取图片内容。") }
            if sawResults { throw MediaGenerationClient.Failure("搜索结果中没有可核对角色名称或别名的参考图。") }
            throw MediaGenerationClient.Failure("参考图搜索没有返回图片。")
        } catch {
            try Self.propagateCancellation(error)
            emit(ChatActivity(id: id, kind: .imageSearch, state: .failed, text: "未选中参考图",
                              queries: attemptedQueries, errorCode: error.localizedDescription))
            if required { throw error }
            return nil
        }
    }

    private static func matches(_ image: ChatWebImage, names: [String]) -> Bool {
        if names.isEmpty { return true }
        return [image.title ?? image.sourcePageTitle, image.sourceURL?.absoluteString, image.url.absoluteString].compactMap { $0 }.contains { field in
            let evidence = CreativeAgentText.key(field.removingPercentEncoding ?? field)
            return names.contains { evidence.contains($0) }
        }
    }

    private static func propagateCancellation(_ error: Error) throws {
        try Task.checkCancellation()
        if error is CancellationError || (error as? URLError)?.code == .cancelled { throw CancellationError() }
    }

    private static var instructions: String {
        AppLocalization.prompt("creation.referencePlanner", chinese: """
    你是 纸蝴蝶主 Agent 的生图参考图规划器。把任务拆成画面描述和可选参考图计划。保留用户指定的主体、动作、风格、场景及构图。
    如果用户要画可识别的既有角色（例如哆啦A梦、多啦A梦、Doraemon 这类已有影视、动漫、漫画或游戏角色），必须在 subjects 中用名字、常见中英文别名及官方造型搜索词标记它，并先以网上的参考图确定外观。即使主 Agent 的说明已省略名字，也从用户原始要求识别。原创角色不要加入 subjects。aliases 优先填写可核对的原文全名或常用外文全名，避免泛称。
    对于已知角色，只在 name、aliases 和 query 中写名字。prompt 改用“参考图中的角色”等称呼，写明保留的造型特征和要修改的动作或场景。既有产品、公开景点等可在 reference_query 给出一条短查询，其余情况填 null。
    只输出 JSON，格式为 {"prompt":"画面描述","subjects":[{"name":"角色名","aliases":["常见别名"],"query":"角色名 官方 造型"}],"reference_query":null}。没有既有角色时 subjects 必须是空数组。无需解释。
    """)
    }

}

@MainActor
public struct ImageCreationAgent {
    private let model: CreativeAgentModel

    public init(model: @escaping CreativeAgentModel) { self.model = model }

    public func run(_ task: ImageReferencePlanner.PreparedTask, format: MediaModelSettings.ImageFormat,
                    client: MediaGenerationClient, onGenerate: @MainActor () -> Void) async throws -> MediaGenerationClient.ImageResult {
        let inventory = task.references.indices.map { "参考图 \($0 + 1)" }.joined(separator: "、")
        let mode = inventory.isEmpty ? "本轮是文生图。" : "参考图已经选好。可用图片为 \(inventory)。"
        let rewritten = try await model(Self.instructions, "\(mode)\n\n画面要求\n\(task.description)")
        let prompt = CreativeAgentText.prompt(rewritten, omitting: task.names)
        guard !prompt.isEmpty else { throw MediaGenerationClient.Failure("生图 Agent 没有准备好可用的画面描述。") }
        try Task.checkCancellation()
        onGenerate()
        return try await client.image(prompt: prompt, references: task.references, format: format, transparent: task.transparent)
    }

    private static var instructions: String {
        AppLocalization.prompt("creation.image", chinese: """
    你是 纸蝴蝶生图子 Agent。把主 Agent 的画面要求整理成最终生图提示词。用户原本的主体、动作、构图、场景和风格都要保留。
    有参考图时用“参考图 1 中的角色”等指代，描述要保留的画面特征以及用户要求修改的部分。不要输出角色专名、素材标题、地址或解释。仅输出最终画面描述。
    """)
    }
}

@MainActor
public struct VideoCreationAgent {
    private let model: CreativeAgentModel

    public init(model: @escaping CreativeAgentModel) { self.model = model }

    public func submit(request: String, brief: String, references: [MediaGenerationClient.VideoReference],
                       client: MediaGenerationClient, onSubmit: @MainActor () -> Void) async throws -> SubmittedVideoTask {
        let types = references.map { reference in
            switch reference {
            case .image: "图片"
            case .video: "视频"
            case .audio: "音频"
            }
        }.joined(separator: "、")
        let input = "用户原始要求\n\(request.prefix(2_000))\n\n主 Agent 提供的画面说明\n\(brief.prefix(2_000))\n\n参考素材类型 \(types)"
        let output = try await model(Self.instructions, input)
        let prompt = CreativeAgentText.prompt(output, omitting: [])
        guard !prompt.isEmpty else { throw MediaGenerationClient.Failure("视频 Agent 没有准备好可用的镜头描述。") }
        let parameters = request + "\n" + brief
        let duration = CreativeAgentText.match(parameters, #"(?<![0-9-])(?:1[0-5]|[4-9])(?=\s*(?:秒|seconds?\b|s\b))"#).flatMap(Int.init) ?? 5
        let ratio = CreativeAgentText.match(parameters, #"(?:16:9|9:16|1:1|4:3|3:4|21:9)"#)
            ?? (CreativeAgentText.contains(parameters, "竖版|竖屏") ? "9:16" : "16:9")
        let silent = CreativeAgentText.contains(parameters, #"静音|无声|不要(?:音频|配乐|声音)|\b(?:silent|no audio)\b"#)
        try Task.checkCancellation()
        onSubmit()
        return try await client.submitVideo(prompt: prompt, references: references, ratio: ratio, duration: duration, generateAudio: !silent)
    }

    private static var instructions: String {
        AppLocalization.prompt("creation.video", chinese: """
    你是 纸蝴蝶视频子 Agent。根据用户的目标和画面素材写简明的生成提示词。明确动作顺序、镜头运动、环境和用户要求的声音，保留明确指定的限制。使用图、视频或音频参考时，按输入顺序指明用法。已有参考画面的主体用“参考图中的主体”指代。只输出可交给视频模型的镜头描述，不要输出链接、分析或解释。
    """)
    }
}

private enum CreativeAgentText {
    static func key(_ text: String) -> String {
        text.precomposedStringWithCompatibilityMapping.lowercased()
            .filter { $0.isLetter || $0.isNumber }
    }

    static func json(_ text: String) -> String {
        text.trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: #"^\x60{3}(?:json)?\s*|\s*\x60{3}$"#, with: "", options: [.regularExpression, .caseInsensitive])
    }

    static func prompt(_ text: String, omitting names: [String]) -> String {
        let visual = json(text).replacingOccurrences(of: #"https?://[^\s，。；]+"#, with: "",
                                                    options: [.regularExpression, .caseInsensitive])
            .precomposedStringWithCompatibilityMapping
        let aliases = Array(Set(names.map { $0.precomposedStringWithCompatibilityMapping.trimmingCharacters(in: .whitespacesAndNewlines) }))
            .filter { !$0.isEmpty }.sorted { $0.count > $1.count }
        let result = aliases.reduce(visual) { text, alias in
            text.replacingOccurrences(of: alias, with: "参考图中的角色", options: .caseInsensitive)
        }.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalized = key(result)
        guard !normalized.isEmpty, !["none", "null"].contains(normalized),
              !aliases.map(key).contains(where: { !$0.isEmpty && normalized.contains($0) }) else { return "" }
        return String(result.prefix(1_500))
    }

    static func match(_ text: String, _ pattern: String) -> String? {
        text.range(of: pattern, options: [.regularExpression, .caseInsensitive]).map { String(text[$0]) }
    }

    static func contains(_ text: String, _ pattern: String) -> Bool { match(text, pattern) != nil }
}
