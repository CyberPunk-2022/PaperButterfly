import Foundation
import PaperButterflyCore

struct ImageAnalysisToolInvocation: Sendable {
    static let name = "analyze_images"

    var attachmentIDs: [UUID]
    var prompt: String
    var forceRefresh: Bool

    static let none = Self(attachmentIDs: [], prompt: "", forceRefresh: false)
}

@MainActor
final class ImageAnalysisTool {
    private let container: AppContainer

    init(container: AppContainer) {
        self.container = container
    }

    func execute(
        invocation: ImageAnalysisToolInvocation,
        attachmentsByID: [UUID: ImageAttachment],
        model: ModelProfileEntity,
        provider: ProviderProfileEntity
    ) async throws -> [UUID: ImageAnalysis] {
        let selectedAttachments = invocation.attachmentIDs.compactMap { attachmentsByID[$0] }
        guard selectedAttachments.count == invocation.attachmentIDs.count else {
            throw ProviderError.unsupportedContent("无法找到需要分析的图片附件。")
        }

        var analyses: [UUID: ImageAnalysis] = [:]
        for attachment in selectedAttachments {
            let analysis = try await analyze(
                attachment: attachment,
                prompt: invocation.prompt,
                model: model,
                provider: provider
            )
            analyses[attachment.id] = analysis
        }
        return analyses
    }

    func analyze(
        attachment: ImageAttachment,
        prompt: String,
        model: ModelProfileEntity,
        provider: ProviderProfileEntity,
        maximumOutputTokens: Int? = nil
    ) async throws -> ImageAnalysis {
        let llmProvider = try await container.makeProvider(
            configuration: provider.domainConfiguration()
        )
        let configuration = model.domainConfiguration()
        var parameters = configuration.defaultParameters
        if let maximumOutputTokens { parameters.maximumOutputTokens = maximumOutputTokens }
        let request = ChatRequest(
            model: configuration,
            messages: [
                ChatMessage(role: .system, content: [.text(systemInstruction)]),
                ChatMessage(role: .user, content: [.text(prompt), .image(attachment)])
            ],
            parameters: parameters
        )

        var response = ""
        for try await event in llmProvider.stream(request: request) {
            if case let .textDelta(delta) = event {
                response += delta
            }
        }

        return ImageAnalysisToolResponseParser.parse(response)
    }

    private let systemInstruction = """
    你是视觉分析工具。请只依据图片中可确认的内容回答，不要编造图片外的事实。
    输出 JSON，不要使用 Markdown 代码块，字段必须为 summary、visibleText、relevantDetails、uncertainties。
    """
}

private enum ImageAnalysisToolResponseParser {
    private struct Payload: Decodable {
        var summary: String
        var visibleText: [String]?
        var relevantDetails: [String]?
        var uncertainties: [String]?
    }

    static func parse(_ response: String) -> ImageAnalysis {
        let normalized = response
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "```json", with: "")
            .replacingOccurrences(of: "```", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)

        if let data = normalized.data(using: .utf8),
           let payload = try? JSONDecoder().decode(Payload.self, from: data) {
            return ImageAnalysis(
                summary: payload.summary,
                visibleText: payload.visibleText ?? [],
                relevantDetails: payload.relevantDetails ?? [],
                uncertainties: payload.uncertainties ?? []
            )
        }

        return ImageAnalysis(
            summary: normalized.isEmpty ? "视觉模型未返回可用描述。" : normalized,
            uncertainties: ["视觉模型未按结构化格式返回，以上为原始描述。"]
        )
    }
}
