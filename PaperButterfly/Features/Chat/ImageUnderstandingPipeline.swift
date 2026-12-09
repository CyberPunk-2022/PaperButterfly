import CryptoKit
import Foundation
import PaperButterflyCore

@MainActor
final class ImageUnderstandingPipeline {
    private let container: AppContainer
    private let imageAnalysisTool: ImageAnalysisTool

    struct PreparedMessages {
        let messages: [ChatMessage]
        let requiredMessageIDs: Set<UUID>
    }

    private typealias AttachmentSources = [UUID: (message: MessageEntity, attachment: PersistedMessageImageAttachment)]

    init(container: AppContainer) {
        self.container = container
        imageAnalysisTool = ImageAnalysisTool(container: container)
    }

    func prepareMessages(
        _ messages: [ChatMessage],
        sourceMessages: [MessageEntity],
        draftTransportData: [UUID: Data],
        mainModel: ModelProfileEntity,
        mainProvider: ProviderProfileEntity,
        visionModel: ModelProfileEntity?,
        visionProvider: ProviderProfileEntity?,
        userQuestion: String,
        selectedAttachmentIDs: Set<UUID>? = nil,
        onStatus: (String) -> Void
    ) async throws -> PreparedMessages {
        guard let currentMessage = messages.last else {
            return PreparedMessages(messages: messages, requiredMessageIDs: [])
        }

        let history = Array(messages.dropLast())
        let historicalImageGroups = history.map(imageAttachments(in:)).filter { !$0.isEmpty }
        let currentImages = imageAttachments(in: currentMessage)
        guard !historicalImageGroups.isEmpty || !currentImages.isEmpty else {
            return PreparedMessages(messages: messages, requiredMessageIDs: [])
        }

        let referencedIDs = selectedAttachmentIDs ?? referencedHistoryImageIDs(
            question: userQuestion,
            historicalGroups: historicalImageGroups,
            currentImages: currentImages,
            previousUserMessageHasImages: history.last(where: { $0.role == .user })
                .map { !imageAttachments(in: $0).isEmpty } ?? false
        )
        let requiredMessageIDs = Set(history.filter { message in
            imageAttachments(in: message).contains { referencedIDs.contains($0.id) }
        }.map(\.id))
        let selectedImages = historicalImageGroups.flatMap { $0 }.filter {
            referencedIDs.contains($0.id)
        } + currentImages.filter { selectedAttachmentIDs?.contains($0.id) ?? true }
        let selectedIDs = Set(selectedImages.map(\.id))
        let sourceByAttachmentID = attachmentSources(from: sourceMessages)
        var analyses = sourceByAttachmentID.compactMapValues { source in
            cachedBaseline(for: source.attachment, preferredModelID: visionModel?.id)
        }

        let mainModelSupportsVision = mainModel.capabilities.contains(.vision)
        if !mainModelSupportsVision && !selectedImages.isEmpty {
            let forceRefresh = explicitlyRequestsReanalysis(userQuestion)
            if let visionModel, visionModel.capabilities.contains(.vision), let visionProvider {
                try await analyzeSelectedImages(
                    selectedImages,
                    analyses: &analyses,
                    draftTransportData: draftTransportData,
                    sourceByAttachmentID: sourceByAttachmentID,
                    mainModel: mainModel,
                    mainProvider: mainProvider,
                    visionModel: visionModel,
                    visionProvider: visionProvider,
                    recentContext: relevantContext(from: history),
                    userQuestion: userQuestion,
                    forceRefresh: forceRefresh,
                    onStatus: onStatus
                )
            } else if forceRefresh || selectedImages.contains(where: { analyses[$0.id] == nil }) {
                throw ProviderError.unsupportedContent(
                    "当前模型不支持图片。请在对话顶部为它选择一个视觉辅助模型。"
                )
            }
        }

        var preparedMessages = try messages.map { message in
            var prepared = message
            prepared.content = try message.content.map { content in
                guard case let .image(attachment) = content else {
                    return content
                }

                if mainModelSupportsVision && selectedIDs.contains(attachment.id) {
                    do {
                        return .image(try ImageAttachmentStore.transportAttachment(
                            for: attachment,
                            preparedData: draftTransportData[attachment.id]
                        ))
                    } catch {
                        guard message.id != currentMessage.id, let analysis = analyses[attachment.id] else {
                            throw error
                        }
                        return .imageAnalysis(analysis)
                    }
                }
                if let analysis = analyses[attachment.id] {
                    return .imageAnalysis(selectedIDs.contains(attachment.id) ? analysis : compact(analysis))
                }
                return .text("[历史图片，本轮未提供图片内容]")
            }
            if message.id == currentMessage.id, !currentImages.isEmpty, userQuestion.isEmpty {
                prepared.content.insert(.text("请描述我上传的图片。"), at: 0)
            }
            return prepared
        }

        if !mainModelSupportsVision && !analyses.isEmpty {
            let insertionIndex = preparedMessages.lastIndex(where: { $0.role == .system })
                .map { preparedMessages.index(after: $0) }
                ?? preparedMessages.startIndex
            preparedMessages.insert(
                ChatMessage(role: .system, content: [.text(VisionPromptPlanner.mainModelInstruction)]),
                at: insertionIndex
            )
        }

        return PreparedMessages(messages: preparedMessages, requiredMessageIDs: requiredMessageIDs)
    }

    private func analyzeSelectedImages(
        _ images: [ImageAttachment],
        analyses: inout [UUID: ImageAnalysis],
        draftTransportData: [UUID: Data],
        sourceByAttachmentID: AttachmentSources,
        mainModel: ModelProfileEntity,
        mainProvider: ProviderProfileEntity,
        visionModel: ModelProfileEntity,
        visionProvider: ProviderProfileEntity,
        recentContext: String,
        userQuestion: String,
        forceRefresh: Bool,
        onStatus: (String) -> Void
    ) async throws {
        var candidates: [VisionAnalysisCandidate] = []
        for (index, attachment) in images.enumerated() {
            if let cached = analyses[attachment.id] {
                if forceRefresh || draftTransportData[attachment.id] != nil
                    || FileManager.default.fileExists(atPath: attachment.fileURL.path) {
                    candidates.append(VisionAnalysisCandidate(attachmentID: attachment.id, analysis: compact(cached)))
                }
                continue
            }

            onStatus("正在用 \(visionModel.displayName) 初步分析图片 \(index + 1)/\(images.count)…")
            let transport = try ImageAttachmentStore.transportAttachment(
                for: attachment,
                preparedData: draftTransportData[attachment.id]
            )
            let analysis = try await executeImageAnalysisTool(
                attachment: transport,
                model: visionModel,
                provider: visionProvider,
                prompt: VisionPromptPlanner.makeBaselinePrompt(
                    userQuestion: userQuestion,
                    recentContext: recentContext,
                    imageIndex: index + 1,
                    imageCount: images.count
                )
            )
            analyses[attachment.id] = analysis
            cache(
                analysis,
                for: attachment.id,
                fingerprint: "baseline-v2",
                purpose: .baseline,
                modelID: visionModel.id,
                sourceByAttachmentID: sourceByAttachmentID
            )
        }

        guard !candidates.isEmpty, !userQuestion.isEmpty else {
            return
        }

        let decision: ImageAnalysisToolInvocation
        if forceRefresh {
            onStatus("正在按你的要求重新解析图片…")
            decision = ImageAnalysisToolInvocation(
                attachmentIDs: candidates.map(\.attachmentID),
                prompt: "用户明确要求重新解析图片。请重点回答：\(userQuestion)",
                forceRefresh: true
            )
        } else {
            onStatus("正在检查是否需要补充看图…")
            decision = await VisionFollowUpPlanner(container: container).decide(
                question: userQuestion,
                candidates: Array(candidates.suffix(12)),
                model: mainModel,
                provider: mainProvider
            )
        }

        for attachment in images where decision.attachmentIDs.contains(attachment.id) {
            guard let baseline = analyses[attachment.id] else {
                continue
            }

            let fingerprint = requestFingerprint(focus: decision.prompt, visionModelID: visionModel.id)
            let supplement: ImageAnalysis
            if !decision.forceRefresh,
               let cached = followUpAnalysis(
                for: attachment.id,
                modelID: visionModel.id,
                fingerprint: fingerprint,
                sourceByAttachmentID: sourceByAttachmentID
               ) {
                supplement = cached
            } else {
                onStatus("正在用 \(visionModel.displayName) 补充查看 1 张图片…")
                let transport = try ImageAttachmentStore.transportAttachment(
                    for: attachment,
                    preparedData: draftTransportData[attachment.id]
                )
                supplement = try await executeImageAnalysisTool(
                    attachment: transport,
                    model: visionModel,
                    provider: visionProvider,
                    prompt: VisionPromptPlanner.makeFollowUpPrompt(focus: decision.prompt)
                )
                cache(
                    supplement,
                    for: attachment.id,
                    fingerprint: fingerprint,
                    purpose: .followUp,
                    modelID: visionModel.id,
                    sourceByAttachmentID: sourceByAttachmentID
                )
            }
            analyses[attachment.id] = merge(baseline: baseline, supplement: supplement)
        }
    }

    private func executeImageAnalysisTool(
        attachment: ImageAttachment,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        prompt: String
    ) async throws -> ImageAnalysis {
        let invocation = ImageAnalysisToolInvocation(
            attachmentIDs: [attachment.id],
            prompt: prompt,
            forceRefresh: false
        )
        let analyses = try await imageAnalysisTool.execute(
            invocation: invocation,
            attachmentsByID: [attachment.id: attachment],
            model: model,
            provider: provider
        )
        guard let analysis = analyses[attachment.id] else {
            throw ProviderError.emptyResponse
        }
        return analysis
    }

    private func attachmentSources(
        from messages: [MessageEntity]
    ) -> AttachmentSources {
        Dictionary(
            uniqueKeysWithValues: messages.flatMap { message in
                message.imageAttachments.map { attachment in
                    (attachment.id, (message, attachment))
                }
            }
        )
    }

    private func relevantContext(from messages: [ChatMessage]) -> String {
        messages.suffix(6).compactMap { message in
            let text = message.content.compactMap { content -> String? in
                guard case let .text(value) = content else {
                    return nil
                }
                return value
            }
            .joined(separator: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
            guard !text.isEmpty else {
                return nil
            }
            return "\(message.role.rawValue)：\(String(text.prefix(500)))"
        }
        .joined(separator: "\n")
    }

    private func cache(
        _ analysis: ImageAnalysis,
        for attachmentID: UUID,
        fingerprint: String,
        purpose: VisionAnalysisPurpose,
        modelID: UUID,
        sourceByAttachmentID: AttachmentSources
    ) {
        guard let source = sourceByAttachmentID[attachmentID],
              let index = source.message.imageAttachments.firstIndex(where: { $0.id == attachmentID }) else {
            return
        }

        var attachments = source.message.imageAttachments
        attachments[index].visionAnalyses.removeAll {
            $0.modelProfileID == modelID
                && $0.requestFingerprint == fingerprint
                && $0.purpose == purpose.rawValue
        }
        attachments[index].visionAnalyses.append(
            VisionAnalysisCacheEntry(
                modelProfileID: modelID,
                requestFingerprint: fingerprint,
                purpose: purpose.rawValue,
                analysis: analysis
            )
        )
        source.message.imageAttachments = attachments
    }

    private func cachedBaseline(
        for attachment: PersistedMessageImageAttachment,
        preferredModelID: UUID?
    ) -> ImageAnalysis? {
        let baselines = attachment.visionAnalyses.filter { $0.purpose != VisionAnalysisPurpose.followUp.rawValue }
        return (baselines.last { $0.modelProfileID == preferredModelID } ?? baselines.last)?.analysis
    }

    private func compact(_ analysis: ImageAnalysis) -> ImageAnalysis {
        ImageAnalysis(
            summary: String(analysis.summary.prefix(512)),
            visibleText: analysis.visibleText.prefix(4).map { String($0.prefix(180)) },
            relevantDetails: analysis.relevantDetails.prefix(4).map { String($0.prefix(180)) },
            uncertainties: analysis.uncertainties.prefix(2).map { String($0.prefix(160)) }
        )
    }

    private func followUpAnalysis(
        for attachmentID: UUID,
        modelID: UUID,
        fingerprint: String,
        sourceByAttachmentID: AttachmentSources
    ) -> ImageAnalysis? {
        sourceByAttachmentID[attachmentID]?.attachment.visionAnalyses.last {
            $0.modelProfileID == modelID
                && $0.purpose == VisionAnalysisPurpose.followUp.rawValue
                && $0.requestFingerprint == fingerprint
        }?.analysis
    }

    private func merge(
        baseline: ImageAnalysis,
        supplement: ImageAnalysis
    ) -> ImageAnalysis {
        ImageAnalysis(
            summary: baseline.summary,
            visibleText: Array(Set(baseline.visibleText + supplement.visibleText)),
            relevantDetails: baseline.relevantDetails + ["补充观察：\(supplement.summary)"] + supplement.relevantDetails,
            uncertainties: Array(Set(baseline.uncertainties + supplement.uncertainties))
        )
    }

    private func imageAttachments(in message: ChatMessage) -> [ImageAttachment] {
        message.content.compactMap { content in
            guard case let .image(attachment) = content else {
                return nil
            }
            return attachment
        }
    }

    private static let reanalysisPhrases = ["重新解析", "重新分析", "再解析", "再分析", "重新看", "再看", "重新识别",
                                            "re-analyze", "reanalyze"]

    private func explicitlyRequestsReanalysis(_ question: String) -> Bool {
        Self.reanalysisPhrases.contains(where: question.lowercased().contains)
    }

    private func referencedHistoryImageIDs(
        question: String,
        historicalGroups: [[ImageAttachment]],
        currentImages: [ImageAttachment],
        previousUserMessageHasImages: Bool
    ) -> Set<UUID> {
        let normalized = question.lowercased().filter { !$0.isWhitespace }
            .trimmingCharacters(in: .punctuationCharacters)
        let imageWords = ["图", "照片", "相片", "image", "photo", "picture", "screenshot"]
        let shortReanalysis = previousUserMessageHasImages && Self.reanalysisPhrases.contains { phrase in
            [phrase, "请" + phrase, phrase + "一下", "请" + phrase + "一下"].contains(normalized)
        }
        let ordinalReanalysis = normalized.contains("张") && explicitlyRequestsReanalysis(normalized)
        guard let latestGroup = historicalGroups.last,
              imageWords.contains(where: normalized.contains) || shortReanalysis || ordinalReanalysis else {
            return []
        }

        let historicalImages = historicalGroups.flatMap { $0 }
        var references: Set<UUID> = []
        let previousImage = ["上一张", "前一张", "之前那张", "上次那张", "刚才那张", "previousimage",
                             "previousphoto", "previouspicture", "lastimage", "lastphoto", "lastpicture"]
        if previousImage.contains(where: normalized.contains), let latest = historicalImages.last {
            references.insert(latest.id)
        }

        let previousPair = ["上两张", "之前两张", "前面两张"]
        let thisPair = ["这两张", "那两张", "前两张", "thesetwoimages", "thesetwophotos", "bothimages", "bothphotos"]
        if previousPair.contains(where: normalized.contains) {
            references.formUnion(historicalImages.suffix(2).map(\.id))
        } else if thisPair.contains(where: normalized.contains) {
            references.formUnion(historicalImages.suffix(max(0, 2 - currentImages.count)).map(\.id))
        }

        let previousGroup = ["上一组图", "之前的图片", "之前发的图片", "上次发的图片", "前面的图片"]
        let thisGroup = ["这些图片", "这几张", "那几张", "全部图片", "所有图片", "theseimages", "thesephotos"]
        if previousGroup.contains(where: normalized.contains)
            || (currentImages.isEmpty && thisGroup.contains(where: normalized.contains)) {
            references.formUnion(latestGroup.map(\.id))
        }

        let historicalNumber = ["上一组的第", "之前的第", "上次的第", "前面的第"]
        let numbers = requestedImageNumbers(in: normalized)
        if currentImages.isEmpty || historicalNumber.contains(where: normalized.contains) {
            let group = numbers.allSatisfy { latestGroup.indices.contains($0 - 1) } ? latestGroup : historicalImages
            for number in numbers where group.indices.contains(number - 1) {
                references.insert(group[number - 1].id)
            }
        }

        let thisImage = ["这张图", "那张图", "这张照片", "那张照片", "这张截图", "那张截图", "图里", "图中",
                         "thisimage", "thatimage", "thisphoto", "thatphoto", "theimage", "thephoto"]
        if references.isEmpty, numbers.isEmpty, currentImages.isEmpty,
           thisImage.contains(where: normalized.contains) || explicitlyRequestsReanalysis(normalized),
           let latest = historicalImages.last {
            references.insert(latest.id)
        }
        return references
    }

    private func requestedImageNumbers(in question: String) -> [Int] {
        let ordinal = "[0-9]+|[一二三四五六七八九十]"
        let separators = "、,，和及与"
        let pattern = "第((?:\(ordinal))(?:[\(separators)]第?(?:\(ordinal)))*)张"
        guard let expression = try? NSRegularExpression(pattern: pattern) else {
            return []
        }
        let chineseNumbers = Array("一二三四五六七八九十")
        let matches = expression.matches(in: question, range: NSRange(question.startIndex..., in: question))
        return matches.flatMap { match -> [Int] in
            guard let range = Range(match.range(at: 1), in: question) else {
                return []
            }
            return question[range].split(whereSeparator: { separators.contains($0) }).compactMap { component in
                let value = component.drop(while: { $0 == "第" })
                return Int(value) ?? value.first.flatMap { chineseNumbers.firstIndex(of: $0) }.map { $0 + 1 }
            }
        }
    }

    private func requestFingerprint(
        focus: String,
        visionModelID: UUID
    ) -> String {
        let source = "follow-up-v1|\(visionModelID.uuidString)|\(focus)"
        let digest = SHA256.hash(data: Data(source.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}

private enum VisionAnalysisPurpose: String {
    case baseline
    case followUp
}

private enum VisionPromptPlanner {
    static var mainModelInstruction: String {
        AppLocalization.prompt("vision.main", chinese: """
    后续消息包含结构化图片分析时，可将这些信息用于回答。只留下历史图片标记的消息没有可用的视觉内容，不要推测其细节。
    不要说你“看不到图片”、只能看到文字描述，也不要解释视觉辅助、图片转写、模型能力或内部处理流程。
    不要宣称自己支持或不支持直接上传图片；只需自然地针对用户问题和已提供的图片信息回答。
    图片分析中的不确定项可以如实说明，但不要把不确定性归因于系统处理方式。
    """)
    }

    static func makeBaselinePrompt(
        userQuestion: String,
        recentContext: String,
        imageIndex: Int,
        imageCount: Int
    ) -> String {
        let normalizedQuestion = userQuestion.trimmingCharacters(in: .whitespacesAndNewlines)
        if AppLocalization.language == .english {
            return """
            Current image: \(imageIndex) of \(imageCount).
            User’s question:
            \(normalizedQuestion.isEmpty ? "The user uploaded images without a specific question." : normalizedQuestion)

            Recent relevant conversation:
            \(recentContext.isEmpty ? "None" : recentContext)

            Produce a reusable baseline analysis. Summarize the scene, extract visible text, record subjects and relationships, keep relevant details, and list uncertainties. When there is a specific question, prioritize visual evidence directly relevant to it. Keep the original visible text in visibleText.
            """
        }
        return """
        当前图片：第 \(imageIndex) 张，共 \(imageCount) 张。
        用户当前问题：
        \(normalizedQuestion.isEmpty ? "用户仅上传了图片，尚未提出具体问题。" : normalizedQuestion)

        最近相关对话：
        \(recentContext.isEmpty ? "无" : recentContext)

        请做一次可复用的完整基础分析：概述画面、提取关键可见文字、记录主体与关系、保留重要细节，
        并标明不确定的信息。若用户提出了具体问题，优先提取与该问题直接相关的视觉证据。
        visibleText 保留能辨认的原文。
        """
    }

    static func makeFollowUpPrompt(focus: String) -> String {
        AppLocalization.text("""
        用户的追问需要补充确认下列视觉细节：
        \(focus)

        只关注这些细节。请输出相同的 JSON 结构，并如实标明无法辨认的部分。
        """, """
        Verify these visual details for the user's follow-up:
        \(focus)

        Focus on these details. Return the same JSON structure and state which parts cannot be identified.
        """)
    }
}
