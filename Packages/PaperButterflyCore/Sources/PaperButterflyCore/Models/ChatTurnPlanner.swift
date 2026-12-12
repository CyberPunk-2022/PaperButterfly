import Foundation

public enum ChatImageReference: Equatable, Sendable {
    case attachment(UUID)
    case web(URL)
}

public struct ChatCreationPlan: Equatable, Sendable {
    public enum Capability: String, Equatable, Hashable, Sendable {
        case image = "生图"
        case textToVideo = "文生视频"
        case imageToVideo = "图生视频"
    }

    public enum ImageInput: Equatable, Sendable {
        case assets([ChatImageReference])
        case previousStep
        case missing
    }

    public enum ImageReferences: Equatable, Sendable {
        case automatic
        case search
        case none
        case input(ImageInput)
    }

    public enum Step: Equatable, Sendable {
        case image(references: ImageReferences)
        case textToVideo
        case imageToVideo(input: ImageInput)

        public var capability: Capability {
            switch self {
            case .image: .image
            case .textToVideo: .textToVideo
            case .imageToVideo: .imageToVideo
            }
        }

        public var mediaKind: CreatedMedia.Kind { capability == .image ? .image : .video }

        public func usingPreviousImage(_ image: ChatImageReference?) -> Self {
            guard self == .imageToVideo(input: .previousStep), let image else { return self }
            return .imageToVideo(input: .assets([image]))
        }
    }

    public let request: String
    public let steps: [Step]
    public let usesConversationContext: Bool

    public init(request: String, steps: [Step], usesConversationContext: Bool = false) {
        self.request = request
        self.steps = steps
        self.usesConversationContext = usesConversationContext
    }

    public static var contextInstructions: String {
        AppLocalization.prompt("creation.context", chinese: """
    你为当前会话的创作请求提炼画面设定。把前面的会话当作素材，依据最后一条创作请求，保留相关的角色外观、服装、场景、动作和用户指定的风格。仅输出可直接用于生图或视频的画面描述。省略与画面无关的对话和敏感信息。若前文没有足够信息确定用户指的画面，只输出 NONE。
    """)
    }

    public func resolvedPrompt(_ description: String, request: String) -> String? {
        let visual = description.replacingOccurrences(of: #"https?://[^\s，。；]+"#, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
        let marker = visual.trimmingCharacters(in: CharacterSet(charactersIn: "\"`* .。?!？！\t\r\n"))
        guard !marker.isEmpty, visual.count <= 1_600, marker.uppercased() != "NONE" else { return nil }
        return "画面设定\n\(visual)\n\n当前要求\n\(request)"
    }

    public func preflightMessage(available: Set<Capability>) -> String? {
        let missing = steps.map(\.capability).filter { !available.contains($0) }
        if !missing.isEmpty {
            return "当前未配置\(missing.map(\.rawValue).joined(separator: "和"))能力，本轮还无法完成这个创作请求。"
        }

        for step in steps {
            switch step {
            case .image(references: .input(.missing)):
                return "你想用哪张图作为参考？请上传图片或贴上图片链接。"
            case .imageToVideo(input: .missing):
                return "你想让哪张图动起来？请上传图片或贴上图片链接。"
            default:
                continue
            }
        }
        return nil
    }
}

public enum ChatTurnPlanner {
    public struct Reply: Equatable, Sendable {
        public let pageLinks: [URL]
        public let displayImages: [ChatWebImage]
        public let referencedImages: [ChatImageReference]?
        public let referencesHistory: Bool
        public let referencedPositions: [Int]
        public let imageLookup: ChatWebImage.Lookup?
        public let inspectImages: Bool
        public let compareImages: Bool
    }

    public enum Route: Equatable, Sendable {
        case reply(Reply)
        case mediaAvailability(CreatedMedia.Kind)
        case creation(ChatCreationPlan)
    }

    public static func plan(
        _ message: String,
        attachments: [UUID] = [],
        latestImages: () -> [ChatImageReference] = { [] }
    ) -> Route {
        // 能力询问：直接返回，不进模型
        if let kind = mediaAvailabilityQuestion(message) { return .mediaAvailability(kind) }

        // 其余意图（普通回复、搜图、生图、视频）全部走 .reply，由模型通过工具调用决定执行路径
        let mediaLinks = WebPageReader.links(in: message, limit: 12)
        let currentImages = attachments.map(ChatImageReference.attachment)
            + ChatWebImage.references(in: mediaLinks).map { .web($0.url) }

        let directImages = ChatWebImage.references(in: mediaLinks)
        let imageURLs = Set(directImages.map(\.url))
        let selection = ImageSelection(message.replacingOccurrences(of: #"https?://[^\s]+"#, with: " ", options: .regularExpression))
        let referenced = selection.isExplicit ? selection.resolve(current: currentImages, previous: latestImages) : nil
        let displayImages = ChatWebImage.allowsDisplay(in: message) ? directImages.filter { image in
            referenced?.contains(.web(image.url)) ?? true
        } : []
        return .reply(Reply(
            pageLinks: Array(mediaLinks.filter { !imageURLs.contains($0) }.prefix(3)),
            displayImages: displayImages,
            referencedImages: referenced,
            referencesHistory: selection.isExplicit && (currentImages.isEmpty || selection.previousGroup),
            referencedPositions: selection.positions,
            imageLookup: referenced == nil && displayImages.isEmpty && attachments.isEmpty ? ChatWebImage.lookup(in: message) : nil,
            inspectImages: selection.isExplicit || ChatWebImage.wantsObservation(message),
            compareImages: ChatWebImage.wantsComparison(message)
        ))
    }

    // allowsModelCreation 已废弃：意图判断移交模型，工具列表始终下发
    // creationSteps 已废弃：不再由 planner 预判创作意图

    public static func planTool(_ tool: ChatCreationTools.Tool, request: String, attachments: [UUID],
                                latestImages: () -> [ChatImageReference]) -> ChatCreationPlan {
        let direct = ChatWebImage.references(in: WebPageReader.links(in: request, limit: 12)).map { ChatImageReference.web($0.url) }
        let current = attachments.map(ChatImageReference.attachment) + direct
        let selection = ImageSelection(request)
        func input() -> ChatCreationPlan.ImageInput {
            let images = selection.resolve(current: current, previous: latestImages)
            return images.isEmpty ? .missing : .assets(images)
        }
        let step: ChatCreationPlan.Step
        switch tool {
        case .generateImage:
            if !current.isEmpty || selection.isExplicit || matches(request, suppliedImage) {
                step = .image(references: .input(input()))
            } else if matches(request, skipReferenceSearch) {
                step = .image(references: .none)
            } else {
                step = .image(references: .automatic)
            }
        case .generateVideo:
            step = !current.isEmpty || selection.isExplicit ? .imageToVideo(input: input()) : .textToVideo
        case .animateImage:
            step = .imageToVideo(input: input())
        }
        return ChatCreationPlan(request: request, steps: [step])
    }

    /// Positions refer to the order rendered in one message, including reordered image cards.
    private struct ImageSelection {
        let positions: [Int]
        let singular: Bool
        let group: Bool
        let previousGroup: Bool
        var isExplicit: Bool { !positions.isEmpty || singular || group }

        private static let ordinals = try! NSRegularExpression(pattern: #"第\s*((?:[0-9]+|[一二两三四五六七八九十])(?:[、,，和及与]第?(?:[0-9]+|[一二两三四五六七八九十]))*)\s*[张幅]|\b(first|second|third|fourth|fifth|sixth|[0-9]+(?:st|nd|rd|th))\s+(?:image|picture|photo)\b|\b(?:image|picture|photo)\s*#?\s*([0-9]+)\b"#, options: [.caseInsensitive])
        private static let names = ["一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7,
                                    "八": 8, "九": 9, "十": 10, "first": 1, "second": 2, "third": 3,
                                    "fourth": 4, "fifth": 5, "sixth": 6]

        init(_ text: String) {
            var indices: [Int] = []
            for match in Self.ordinals.matches(in: text, range: NSRange(text.startIndex..., in: text)) {
                guard let range = (1..<match.numberOfRanges).compactMap({ Range(match.range(at: $0), in: text) }).first else { continue }
                for part in text[range].components(separatedBy: CharacterSet(charactersIn: "、,，和及与")) {
                    let value = part.trimmingCharacters(in: CharacterSet(charactersIn: "第")).lowercased()
                    let number = Self.names[value] ?? Int(value.prefix(while: \.isNumber)) ?? 0
                    if !indices.contains(number) { indices.append(number) }
                }
            }
            positions = indices
            singular = ChatTurnPlanner.matches(text, ChatTurnPlanner.contextualImage)
            previousGroup = ChatTurnPlanner.matches(text, #"(?:上一?组|上次|上轮|刚才(?:搜到|展示|显示|发)|之前(?:搜到|展示|发)|previous (?:group|set|gallery)|last (?:group|set|gallery))"#)
            group = ChatTurnPlanner.matches(text, #"上一组图|这些图片|这几张图|那几张图|全部图片|所有图片"#)
        }

        func resolve<T>(current: [T], previous: () -> [T]) -> [T] {
            let images = current.isEmpty || previousGroup ? previous() : current
            guard !positions.isEmpty else {
                return singular && !group && images.count > 1 ? [] : images
            }
            let selected = positions.compactMap { GalleryManifest.item(at: $0, in: images) }
            return selected.count == positions.count ? selected : []
        }
    }

    private static let contextualImage = #"(?:这|那|上[一]?|前[一]?|刚刚[的]?)\s*(?:张|幅|个封面|图片|照片)|\b(?:this|that|previous|last|above)\s+(?:image|picture|photo|cover)\b"#
    private static let suppliedImage = #"(?:参考|用|基于|按照|根据).{0,24}?(?:我发的|我上传的|附件|这张|那张|上一张|这个图片链接)|\b(?:using|based on|reference)\b.{0,30}\b(?:attached|uploaded|previous|this)\b"#
    private static let skipReferenceSearch = #"(?:不要|不用|别|无需)\s*(?:联网|找图|搜图|搜索|找参考图|参考图)|\b(?:no reference images?|without (?:a )?reference|(?:don.t|do not) search)\b"#

    private static func mediaAvailabilityQuestion(_ message: String) -> CreatedMedia.Kind? {
        let lead = #"^\s*(?:那(?:么)?[，,\s]*)?(?:(?:你(?:自己|们|这边|这里)?|纸蝴蝶|PaperButterfly|这个(?:对话|应用|App))\s*)?(?:现在\s*)?(?:有没有|没有|有|支持|能不能|能否|能|会不会|会|可不可以|可以)\s*(?:直接|自己|实际|调用|做)?\s*"#
        let end = #"(?:的)?(?:工具|功能|能力)?\s*[吗么呢]?[？?。！!]?\s*$"#
        if matches(message, lead + #"(?:画图|绘图|生图|出图|文生图|图生图|画画|生成(?:图片|图像|图))"# + end)
            || matches(message, #"^\s*(?:do you have (?:an? )?(?:drawing|image generation) tool|can you (?:draw|generate images|create images))\s*[?!.]?\s*$"#) {
            return .image
        }
        if matches(message, lead + #"(?:文生视频|图生视频|生视频|生成视频|制作视频)"# + end)
            || matches(message, #"^\s*(?:do you have (?:a )?video generation tool|can you (?:generate|create) videos)\s*[?!.]?\s*$"#) {
            return .video
        }
        return nil
    }

    private static func matches(_ text: String, _ pattern: String) -> Bool {
        text.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
