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
        if let kind = mediaAvailabilityQuestion(message) { return .mediaAvailability(kind) }
        let mediaLinks = WebPageReader.links(in: message, limit: 12)
        let currentImages = attachments.map(ChatImageReference.attachment)
            + ChatWebImage.references(in: mediaLinks).map { .web($0.url) }
        if let steps = creationSteps(message, currentImages: currentImages, latestImages: latestImages) {
            let text = message.replacingOccurrences(of: #"https?://[^\s]+"#, with: " ", options: [.regularExpression, .caseInsensitive])
            let useContext = matches(text, conversationReference) || matches(command(text), shortContextLead)
            return .creation(ChatCreationPlan(request: message, steps: steps, usesConversationContext: useContext))
        }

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

    public static func allowsModelCreation(_ message: String, previousReply: String?) -> Bool {
        let text = message.replacingOccurrences(of: #"https?://[^\s]+"#, with: " ", options: [.regularExpression, .caseInsensitive])
        guard !matches(text, textOnlyRequest), !matches(text, discussion), !matches(text, textDeliverable),
              !matches(text, dataWidget), mediaAvailabilityQuestion(text) == nil else { return false }
        if let delimiter = text.range(of: sequence, options: [.regularExpression, .caseInsensitive]),
           matches(command(String(text[..<delimiter.lowerBound])), #"^(?:查证|核实|核对|查阅|搜索|查找|verify|research|check)"#) {
            let (action, _) = nextCommand(text[delimiter.upperBound...])
            if isImageCommand(action) || isVideoCommand(action) { return true }
        }
        if matches(text, #"(?:给我|帮我|请|直接|试着|就|把|能不能|麻烦).{0,28}(?:画|绘制|生图|出图|生成(?:一段|一张|图片|视频)|做成视频|动起来|来一张|来一幅)|(?:画|绘制|出|发|来)(?:一张|一幅|张)|(?:把|将).{0,30}(?:画出来|做成视频|动起来)|(?:画|绘制|生成)(?:出来|一下|吧)|(?:draw|generate|create|animate)\s+(?:it|that|(?:an?|me)\b|this)"#) {
            return true
        }
        guard matches(text, #"^\s*(?:(?:好[的啊吧么]?|行[啊吧]?|可以|yes|sure|sounds good|okay|ok)(?:[，,。！!.\s]+(?:(?:那)?就)?(?:来吧|开始吧|做吧|画吧|直接来|go ahead|do it|please))?|(?:(?:好[的啊吧么]?|行[啊吧]?|可以)[，,。！!.\s]+)?(?:那)?(?:就)?按(?:刚才|之前|前面|上面|这个|那个)(?:的设定|的描述|的提示词|的)?(?:来|做|画)?|来吧|开始吧|做吧|画吧|直接来|go ahead|do it)[，,。！!?.\s]*$"#),
              let previousReply else { return false }
        return matches(previousReply, #"画图|生图|出图|画(?:一张|一幅|张|出来|给)|绘制|生成(?:图片|图像|视频|一张|一段)|(?:生成|创作).{0,20}(?:海报|插画|视频)|\b(?:draw|generate|create|animate)\b.{0,46}\b(?:image|illustration|picture|video|poster|it)\b"#)
    }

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

    private static let politePrefix = #"^\s*(?:那么?[，,\s]*)?(?:(?:只(?=把|将|让)|请(?:你)?|麻烦(?:你)?|帮我|给我|你(?:自己)?(?=\s*(?:画|绘制|生成|出图|给我|发(?:一|张|你的)))|(?:你)?(?:能不能|可以(?:请)?|能否|能)|我想(?:让你|请你|要)?|我需要|先)\s*|(?:please|can you|could you|would you|first)\s+)*"#
    private static let imageAction = #"^(?:画(?!(?:法|画的|图工具|图软件|图教程|图功能|图能力|图提示词|图API))|绘制|生图(?!模型|工具|功能|能力|服务)|(?:生成|制作|创作|做|设计).{0,40}?(?:图片|插画|海报|封面|壁纸|照片|效果图|头像|张图|幅画)|(?:generate|draw|create|make)\b.{0,60}\b(?:image|picture|illustration|poster|photo|wallpaper|cover)s?\b)"#
    private static let videoAction = #"^(?:文生视频|图生视频|(?:生成|制作|做|创作|拍).{0,36}?(?:视频|短片|动画)|(?:generate|create|make|produce)\b.{0,60}\b(?:video|animation|animated clip)s?\b)"#
    private static let convertToVideo = #"^(?:(?:把|将|让).{0,60}?(?:动起来|(?:做|变|转|改|生成)成.{0,12}?(?:视频|短片|动画))|(?:做|变|转|改)成.{0,12}?(?:视频|短片|动画)|用.{0,60}?(?:图|照片|封面).{0,24}?(?:生成|制作|做成).{0,12}?(?:视频|短片|动画)|(?:animate|turn)\s+(?:it|(?:this|that|the|my)\b.{0,40}?(?:image|picture|photo|cover))\b)"#
    private static let contextualImage = #"(?:这|那|上[一]?|前[一]?|刚刚[的]?)\s*(?:张|幅|个封面|图片|照片)|\b(?:this|that|previous|last|above)\s+(?:image|picture|photo|cover)\b"#
    private static let suppliedImage = #"(?:参考|用|基于|按照|根据).{0,24}?(?:我发的|我上传的|附件|这张|那张|上一张|这个图片链接)|\b(?:using|based on|reference)\b.{0,30}\b(?:attached|uploaded|previous|this)\b"#
    private static let discussion = #"(?:怎么(?:收费|使用|用|实现|接入|配置|调用|操作)|如何(?:收费|使用|实现|接入|配置|调用)|要(?:多少钱|多久)|多少钱|有哪些|有什么要求|优缺点|区别|支持吗|能做到吗)\s*[呢啊吗呀]?[？?。.]?$|^(?:生成|制作|做|创作)\s*(?:图片|视频|动画|短片)(?:的)?\s*(?:提示词|教程|原理|接口|API|怎么|如何|prompt)"#
    private static let textDeliverable = #"(?:图片|照片|视频|动画|封面|海报)(?:的|内容|分析)?\s*(?:提示词|文案|脚本|总结|摘要|分析报告|使用教程)|\b(?:image|video|animation|poster)\s+(?:prompt|script|summary|caption|tutorial)\b"#
    private static let dataWidget = #"流程图|时序图|甘特图|图表|散点图|柱状图|折线图|饼图|函数图像|思维导图|表格|\b(?:flowchart|sequence diagram|bar chart|line chart|pie chart|table)\b"#
    private static let sequence = #"\s*[，,、。；;]?\s*(?:然后(?:再)?|接着|最后(?:再)?|之后再|再(?=(?:请|帮我)?(?:把|将|让|做|转|生成|画))|\b(?:and then|then)\b)\s*"#
    private static let referenceLead = #"^(?:参考|用|基于|按照|根据|照着).{1,40}?(?:图(?:片)?|照片|附件|这张|那张|上一张)(?:作为参考|为参考|为底稿)?\s*[，,]?\s*(?=画|绘制|生成|制作|做|创作)"#
    private static let imageVideoCue = #"^图生视频|动起来|^(?:animate|turn)\b|^(?:把|将|用).{0,40}?(?:照片|图片|参考图|封面|附件).{0,40}?(?:做成|转成|变成|生成|改成|制作)"#
    private static let conversationReference = #"(?:刚才|刚刚|刚提到的|之前|前面|上面|上一条|上条|前一条).{0,12}?(?:设定|描述|提示词|角色|说的|写的|样子|人设|信息)|(?:这个|那个|这段|那段|上文|你给的|你写的|你说的|我写的|我说的|你的|我的).{0,6}?(?:描述|提示词|设定|角色|人设)|(?:画|绘制|生成|出图|发|来).{0,20}?(?:你自己|你的(?:外貌|样子|头像|照片)|自拍|(?:扮演里|戏里)的你)|(?:把|将)(?:它|这个角色)\s*(?:画|绘制)出来|\bdraw\s+(?:it|that)\b|\b(?:above|previous|earlier)\b.{0,24}\b(?:description|prompt|character|scene)\b"#
    private static let contextLead = #"^(?:(?:就)?(?:按(?:照)?|根据|照着|参考|用|基于)|把|将).{1,36}?(?:设定|描述|提示词|角色|说的|写的|样子|人设|信息)\s*[，,]?\s*(?:来|再|直接)?\s*(?=(?:给我|帮我)?(?:画|绘制|生成|出|做|来))"#
    private static let shortContextLead = #"^(?:就)?(?:按(?:照)?|照着|参考|根据)(?:刚才|刚刚|前面|上面|上文|上一条|上条|之前)(?:的|那个|这个)?[，,\s]*(?:来|再|直接)?\s*(?=(?:给我|帮我)?(?:画|绘制|生成|出|做|来))"#
    private static let directImage = #"^(?:(?:出图|生一张图)|(?:出|来|给我来).{0,12}?(?:一张|一幅|张).{0,24}?(?:图(?!片生成|标|表)|插画|海报|封面|照片|壁纸|头像)|(?:发|来|给).{0,16}?(?:你的(?:照片|自拍)|一张自拍)|(?:把|将)(?:它|这个角色)\s*(?:画|绘制)出来|\bdraw\s+(?:it|that)\b)"#
    private static let textOnlyRequest = #"(?:先别|别|不要|暂时不|不用)\s*(?:实际|真的|直接)?\s*(?:生图|出图|生成(?:图片|视频)|画图)|(?:只|仅)(?:需要|要|写|给|提供|输出)\s*(?:我)?\s*(?:文字|提示词|文案|脚本)|\b(?:don.t|do not)\s+(?:actually\s+)?(?:draw|generate|create)\b"#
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

    private static func creationSteps(
        _ message: String,
        currentImages: [ChatImageReference],
        latestImages: () -> [ChatImageReference]
    ) -> [ChatCreationPlan.Step]? {
        let text = message.replacingOccurrences(of: #"https?://[^\s]+"#, with: " ", options: [.regularExpression, .caseInsensitive])
        guard !matches(text, textOnlyRequest) else { return nil }
        let (first, remaining) = nextCommand(text[...])
        let (second, last) = nextCommand(remaining)
        let referencePrefix = first.range(of: referenceLead, options: [.regularExpression, .caseInsensitive])
            ?? first.range(of: contextLead, options: [.regularExpression, .caseInsensitive])
            ?? first.range(of: shortContextLead, options: [.regularExpression, .caseInsensitive])
        let firstAction = referencePrefix.map { command(String(first[$0.upperBound...])) } ?? first
        let looksForReference = matches(first, #"^(?:搜(?:索)?|找|查找|收集).{0,60}?(?:参考图|图片|照片|官图)|^(?:find|search for|look up)\b.{0,60}\b(?:reference|image|photo)s?\b"#)

        let selection = ImageSelection(first)
        func imageInput() -> ChatCreationPlan.ImageInput {
            let images = selection.resolve(current: currentImages, previous: latestImages)
            return images.isEmpty ? .missing : .assets(images)
        }

        func imageStep(_ action: String, searchFirst: Bool = false) -> ChatCreationPlan.Step {
            if !currentImages.isEmpty || selection.isExplicit || matches(action, contextualImage) || matches(action, suppliedImage) {
                return .image(references: .input(imageInput()))
            }
            if matches(text, skipReferenceSearch) {
                return .image(references: .none)
            }
            return .image(references: searchFirst ? .search : .automatic)
        }

        func imageSequence(_ image: ChatCreationPlan.Step, followedBy action: String) -> [ChatCreationPlan.Step] {
            isVideoCommand(action) ? [image, .imageToVideo(input: .previousStep)] : [image]
        }

        if isImageCommand(firstAction) {
            return imageSequence(imageStep(first), followedBy: second)
        }
        if looksForReference && isImageCommand(second) {
            return imageSequence(imageStep(second, searchFirst: true), followedBy: nextCommand(last).0)
        }
        if matches(first, #"^(?:参考|用|基于|按照|根据|照着)"#), selection.isExplicit, isImageCommand(second) {
            return imageSequence(imageStep(first), followedBy: nextCommand(last).0)
        }
        if matches(first, conversationReference), isImageCommand(second) {
            return imageSequence(imageStep(first), followedBy: nextCommand(last).0)
        }
        if isVideoCommand(firstAction) {
            let usesImage = !firstAction.hasPrefix("文生视频") && (!currentImages.isEmpty || matches(first, imageVideoCue)
                || selection.isExplicit || matches(first, suppliedImage))
            return [usesImage ? .imageToVideo(input: imageInput()) : .textToVideo]
        }
        return nil
    }

    private static func nextCommand(_ text: Substring) -> (String, Substring) {
        if let separator = text.range(of: sequence, options: [.regularExpression, .caseInsensitive]) {
            return (command(String(text[..<separator.lowerBound])), text[separator.upperBound...])
        }
        return (command(String(text)), "")
    }

    private static func command(_ text: String) -> String {
        text.replacingOccurrences(of: politePrefix, with: "", options: [.regularExpression, .caseInsensitive])
            .trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func isImageCommand(_ text: String) -> Bool {
        (matches(text, imageAction) || matches(text, directImage))
            && !matches(text, dataWidget) && !matches(text, discussion) && !matches(text, textDeliverable)
    }

    private static func isVideoCommand(_ text: String) -> Bool {
        (matches(text, videoAction) || matches(text, convertToVideo)) && !matches(text, discussion) && !matches(text, textDeliverable)
    }

    private static func matches(_ text: String, _ pattern: String) -> Bool {
        text.range(of: pattern, options: [.regularExpression, .caseInsensitive]) != nil
    }
}
