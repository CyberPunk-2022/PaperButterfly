import Foundation
import JavaScriptCore
import PaperButterflyCore

enum GenerativeUIPreferences {
  static let enabled = "generativeUIEnabled"

  static func migrate(_ defaults: UserDefaults = .standard) {
    guard defaults.object(forKey: enabled) == nil else { return }
    let wasEnabled =
      defaults.bool(forKey: "generativeUIPreviewEnabled")
      || defaults.bool(forKey: "generativeUIChatEnabled")
    defaults.set(wasEnabled, forKey: enabled)
  }
}

@MainActor
enum GenerativeUICatalog {
  static let version = 2
  private static let runtime: JSValue? = {
    guard let url = Bundle.main.url(forResource: "openui-runtime", withExtension: "js"),
      let source = try? String(contentsOf: url, encoding: .utf8), let context = JSContext()
    else { return nil }
    context.evaluateScript(source)
    return context.exception == nil ? context.objectForKeyedSubscript("PaperButterflyOpenUI") : nil
  }()
  static let cardPrompt: String? = Bundle.main.url(
    forResource: "openui-prompt", withExtension: "txt"
  ).flatMap { url in
    guard result(#"root = Col([Text("OK")])"#) != nil else { return nil }
    return try? String(contentsOf: url, encoding: .utf8)
  }
  static func prompt(for questions: [String], network: Bool = true, searchImages: Bool = true)
    -> String?
  {
    guard cardPrompt != nil else { return nil }
    let group = runtime?.invokeMethod("catalogGroup", withArguments: [questions])?.toString() ?? ""
    let domain = ["chess", "coach", "xiangqi"].contains(group) ? "-" + group : ""
    let profile = !network ? "-offline" : searchImages ? "" : "-no-search"
    let locale = AppLocalization.language == .english ? "-en" : ""
    if domain.isEmpty && profile.isEmpty && locale.isEmpty { return cardPrompt }
    guard
      let url = Bundle.main.url(
        forResource: "openui" + domain + profile + locale + "-prompt", withExtension: "txt")
    else { return nil }
    return try? String(contentsOf: url, encoding: .utf8)
  }
  private static let cache = NSCache<NSString, NSDictionary>()
  private static func evaluate(_ request: [String: Any]) -> [String: Any]? {
    guard
      let data = try? JSONSerialization.data(withJSONObject: request),
      let output = runtime?.invokeMethod(
        "run", withArguments: [String(decoding: data, as: UTF8.self)])?.toString()
    else { return nil }
    return (try? JSONSerialization.jsonObject(with: Data(output.utf8))) as? [String: Any]
  }

  static func result(_ program: String, changes: [String: Any] = [:]) -> [String: Any]? {
    guard program.utf8.count <= GenerativeReplyStream.maximumProgramBytes else { return nil }
    if changes.isEmpty, let hit = cache.object(forKey: program as NSString) {
      return hit as? [String: Any]
    }
    guard let tree = evaluate(["program": program, "changes": changes]) else { return nil }
    if changes.isEmpty {
      cache.countLimit = 32
      cache.setObject(tree as NSDictionary, forKey: program as NSString)
    }
    return tree
  }
  static func canRecoverFence(_ program: String) -> Bool {
    guard program.utf8.count <= GenerativeReplyStream.maximumProgramBytes else { return false }
    return runtime?.invokeMethod("canRecoverProgram", withArguments: [program])?.toBool() == true
  }

  static func summary(of program: String, streaming: Bool) -> String? {
    streaming ? nil : result(program)?["summary"] as? String
  }
  static func portraitSubject(_ reply: GenerativeReply?) -> ChatWidget.Profile? {
    let subjects = (reply?.blocks ?? []).compactMap { block -> ChatWidget.Profile? in
      guard let surface = block.payload?.surface, surface.catalogVersion == version,
        let info = result(surface.program)?["portraitSubject"],
        let bytes = try? JSONSerialization.data(withJSONObject: info)
      else { return nil }
      return try? JSONDecoder().decode(ChatWidget.Profile.self, from: bytes)
    }
    return subjects.count == 1 ? subjects.first : nil
  }
  static func readableSummary(_ program: String) -> String? {
    summary(of: program, streaming: false) ?? legacySummary(program)
  }

  static func legacySummary(_ program: String) -> String? {
    guard program.utf8.count <= GenerativeReplyStream.maximumProgramBytes,
      let value = runtime?.invokeMethod("legacySummary", withArguments: [program]), value.isString
    else { return nil }
    return value.toString()
  }

  static func repairInstructions(for program: String, prompt: String) -> (instructions: String, input: String)? {
    guard let plan = evaluate(["cardRepair": ["program": program, "prompt": prompt,
                                             "language": AppLocalization.language.rawValue]]),
          let instructions = plan["instructions"] as? String, let input = plan["input"] as? String
    else { return nil }
    return (instructions, input)
  }

  static func repairedProgram(_ reply: String, original: String, prompt: String) -> String? {
    evaluate(["checkRepair": ["program": original, "reply": reply, "prompt": prompt]])?["program"] as? String
  }
}

@MainActor
final class GenerativeUIReplyAssembler {
  private var stream = GenerativeReplyStream()
  private var validated: [Int: CachedSummary] = [:]
  private var replacement: (index: Int, program: String)?

  private struct CachedSummary {
    let program: String
    let summary: String?
  }

  func append(_ text: String) {
    stream.append(text)
  }

  func discardDraft() {
    stream = GenerativeReplyStream()
    validated.removeAll()
    replacement = nil
  }

  func repair(using provider: any LLMProvider, model: ModelConfiguration, prompt: String) async throws {
    for (index, part) in stream.snapshot(final: true).enumerated() {
      guard case let .openUI(program, closed: true) = part, summary(of: program, at: index) == nil,
            let plan = GenerativeUICatalog.repairInstructions(for: program, prompt: prompt)
      else { continue }
      let request = ChatRequest(model: model, messages: [
        ChatMessage(role: .system, content: [.text(plan.instructions)]),
        ChatMessage(role: .user, content: [.text(plan.input)]),
      ], parameters: GenerationParameters(), reasoningPreference: .lowestSupported)
      let response: String?
      do {
        response = try await withThrowingTaskGroup(of: String?.self) { group in
          group.addTask {
            var text = ""
            for try await event in provider.stream(request: request) {
              try Task.checkCancellation()
              switch event {
              case .textDelta(let delta):
                text += delta
                guard text.utf8.count <= GenerativeReplyStream.maximumProgramBytes else { return nil }
              case .completed(_, let stoppedNormally):
                return stoppedNormally ? text : nil
              default:
                continue
              }
            }
            return nil
          }
          group.addTask {
            try await Task.sleep(for: .seconds(15))
            return nil
          }
          defer { group.cancelAll() }
          return try await group.next() ?? nil
        }
      } catch {
        try Task.checkCancellation()
        return
      }
      try Task.checkCancellation()
      if let response, let repaired = GenerativeUICatalog.repairedProgram(response, original: program, prompt: prompt) {
        replacement = (index, repaired)
      }
      return
    }
  }

  func reply(messageID: UUID, final: Bool, recoverFence: Bool = false) -> GenerativeReply {
    var blocks: [GenerativeReplyBlock] = []
    for (index, part) in stream.snapshot(final: final).enumerated() {
      switch part {
      case .markdown(let markdown):
        blocks.append(.markdown(markdown))
      case .openUI(let original, let closed):
        let program = replacement?.index == index ? replacement?.program ?? original : original
        guard closed || (final && recoverFence && GenerativeUICatalog.canRecoverFence(program))
        else {
          guard final else { return GenerativeReply(blocks: blocks) }
          blocks.append(.fallback(ChatWidget.unavailableText))
          continue
        }
        guard let summary = summary(of: program, at: index) else {
          guard final else { return GenerativeReply(blocks: blocks) }
          blocks.append(.fallback(ChatWidget.unavailableText))
          continue
        }
        let surface = GenerativeReplyBlock.Surface(
          surfaceId: "\(stream.attemptID.uuidString.lowercased())-\(index)",
          messageID: messageID,
          catalogVersion: GenerativeUICatalog.version,
          program: program
        )
        blocks.append(.surface(surface, fallbackText: summary))
      }
    }
    return GenerativeReply(blocks: blocks)
  }

  private func summary(of program: String, at index: Int) -> String? {
    if let cached = validated[index], cached.program == program {
      return cached.summary
    }
    let summary = GenerativeUICatalog.summary(of: program, streaming: false)
    validated[index] = .init(program: program, summary: summary)
    return summary
  }
}

extension GenerativeReply {
  func markdownAfterCard(_ cardID: String) -> (text: String, hasFollowingBlock: Bool)? {
    guard let index = blocks.firstIndex(where: { $0.payload?.surface?.surfaceId == cardID }) else { return nil }
    let nextIndex = index + 1
    guard blocks.indices.contains(nextIndex) else { return ("", false) }
    let next = blocks[nextIndex]
    guard next.kind == "markdown" else { return ("", true) }
    return (next.payload?.markdown ?? next.fallbackText, blocks.indices.contains(nextIndex + 1))
  }

  func revealingMarkdown(after cardID: String, characters: Int) -> GenerativeReply? {
    guard let index = blocks.firstIndex(where: { $0.payload?.surface?.surfaceId == cardID }),
          let tail = markdownAfterCard(cardID)
    else { return nil }
    var visible = Array(blocks.prefix(through: index))
    if characters > 0 {
      visible.append(.markdown(String(tail.text.prefix(characters))))
    }
    return GenerativeReply(blocks: visible)
  }
}
