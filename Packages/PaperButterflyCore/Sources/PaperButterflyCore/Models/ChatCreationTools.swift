import Foundation

public struct ChatCreationTools: Sendable {
    public enum Tool: String, Sendable {
        case generateImage = "generate_image"
        case generateVideo = "generate_video"
        case animateImage = "animate_image"

        public var kind: CreatedMedia.Kind { self == .generateImage ? .image : .video }

        var definition: WebResearchTool {
            let summary: String = switch self {
            case .generateImage: AppLocalization.text("按需准备参考图，再把画面任务交给生图 Agent。")
            case .generateVideo: AppLocalization.text("委派给视频 Agent，根据文字规划并生成视频。")
            case .animateImage: AppLocalization.text("委派给视频 Agent，把用户提供、会话中最近一张或刚生成的图片做成视频。")
            }
            return .function(rawValue, summary, ["prompt": AppLocalization.text("给创作 Agent 的任务说明。带上用户要求、前文设定及需要核对的角色身份，不含网页地址或无关对话，最多 450 字。")])
        }
    }

    public enum Result: Sendable {
        case generated
        case message(String)
    }

    public static var instructions: String {
        AppLocalization.prompt("creation.tools", chinese: "用户当前明确要生成图片或视频，或明确接受前文的创作提议时，先调用相应的创作工具，再根据工具结果回答。询问能力、讨论创作、引用材料或只要提示词时直接文字回答。把相关前文整理成任务说明。需要先画图再制作视频时，等生图成功后再调用 animate_image。生图任务会先按需搜索参考图，再交给生图 Agent 整理最终提示词。工具成功后 App 会展示成果，不要复述这些工具说明。")
    }

    let tools: [Tool]
    let allowExecution: Bool
    private let run: @MainActor @Sendable (Tool, String) async throws -> Result

    public init(imageConfigured: Bool, videoConfigured: Bool, allowExecution: Bool,
                run: @escaping @MainActor @Sendable (Tool, String) async throws -> Result) {
        var tools: [Tool] = []
        if imageConfigured { tools.append(.generateImage) }
        if videoConfigured { tools += [.generateVideo, .animateImage] }
        self.tools = tools
        self.allowExecution = allowExecution
        self.run = run
    }

    func execute(_ tool: Tool, arguments: String) async throws -> Result {
        guard tools.contains(tool) else { return .message(AppLocalization.text("当前没有配置该创作工具。")) }
        guard allowExecution else { return .message(AppLocalization.text("请先由用户明确提出创作请求。")) }
        guard let fields = try? JSONDecoder().decode([String: String].self, from: Data(arguments.utf8)),
              let prompt = fields["prompt"]?.trimmingCharacters(in: .whitespacesAndNewlines), !prompt.isEmpty else {
            return .message(AppLocalization.text("缺少画面描述。"))
        }
        let description = prompt.replacingOccurrences(of: #"https?://[^\s，。；]+"#, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard !description.isEmpty else { return .message(AppLocalization.text("缺少画面描述。")) }
        return try await run(tool, String(description.prefix(500)))
    }
}
