import Foundation
import PaperButterflyCore

struct VisionAnalysisCandidate: Sendable {
    var attachmentID: UUID
    var analysis: ImageAnalysis
}

@MainActor
final class VisionFollowUpPlanner {
    private let container: AppContainer

    init(container: AppContainer) {
        self.container = container
    }

    func decide(
        question: String,
        candidates: [VisionAnalysisCandidate],
        model: ModelProfileEntity,
        provider: ProviderProfileEntity
    ) async -> ImageAnalysisToolInvocation {
        guard !question.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !candidates.isEmpty else {
            return .none
        }

        do {
            let llmProvider = try await container.makeProvider(
                configuration: provider.domainConfiguration()
            )
            let request = ChatRequest(
                model: model.domainConfiguration(),
                messages: [
                    ChatMessage(role: .system, content: [.text(systemInstruction)]),
                    ChatMessage(
                        role: .user,
                        content: [.text(makePrompt(question: question, candidates: candidates))]
                    )
                ]
            )

            var response = ""
            for try await event in llmProvider.stream(request: request) {
                if case let .textDelta(delta) = event {
                    response += delta
                }
            }

            return parse(response, candidates: candidates)
        } catch {
            return .none
        }
    }

    private let systemInstruction = """
    你是图片追问的调度器，不直接回答用户。
    根据用户问题和已有图片分析，判断是否必须重新查看原图才能回答。
    仅当已有分析缺少用户明确需要的视觉细节时才调用工具；否则不调用工具。
    若要调用，只选最少数量的相关图片，不要因为存在多张图片就全部重看。
    只输出 JSON：
    {"tool":null}
    或 {"tool":"analyze_images","arguments":{"imageIDs":["UUID"],"prompt":"需要观察的具体细节"}}。
    """

    private func makePrompt(
        question: String,
        candidates: [VisionAnalysisCandidate]
    ) -> String {
        let imageList = candidates.map { candidate in
            """
            图片 ID：\(candidate.attachmentID.uuidString)
            已有概述：\(candidate.analysis.summary)
            已有文字：\(candidate.analysis.visibleText.prefix(12).joined(separator: "；"))
            已有细节：\(candidate.analysis.relevantDetails.prefix(12).joined(separator: "；"))
            不确定项：\(candidate.analysis.uncertainties.prefix(6).joined(separator: "；"))
            """
        }
        .joined(separator: "\n\n")

        return """
        用户追问：
        \(question)

        可复用的图片分析：
        \(imageList)
        """
    }

    private func parse(
        _ response: String,
        candidates: [VisionAnalysisCandidate]
    ) -> ImageAnalysisToolInvocation {
        struct Payload: Decodable {
            struct Arguments: Decodable {
                var imageIDs: [UUID]?
                var prompt: String?
            }

            var tool: String?
            var arguments: Arguments?
        }

        let normalized = response
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "```json", with: "")
            .replacingOccurrences(of: "```", with: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        guard let data = normalized.data(using: .utf8),
              let payload = try? JSONDecoder().decode(Payload.self, from: data),
              payload.tool == ImageAnalysisToolInvocation.name else {
            return .none
        }

        let candidateIDs = Set(candidates.map(\.attachmentID))
        let selectedIDs = (payload.arguments?.imageIDs ?? []).filter { candidateIDs.contains($0) }
        let prompt = payload.arguments?.prompt?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        guard !selectedIDs.isEmpty, !prompt.isEmpty else {
            return .none
        }

        return ImageAnalysisToolInvocation(
            attachmentIDs: selectedIDs,
            prompt: prompt,
            forceRefresh: false
        )
    }
}
