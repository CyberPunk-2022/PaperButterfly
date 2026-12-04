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
    if domain.isEmpty && profile.isEmpty { return cardPrompt }
    guard
      let url = Bundle.main.url(
        forResource: "openui" + domain + profile + "-prompt", withExtension: "txt")
    else { return nil }
    return try? String(contentsOf: url, encoding: .utf8)
  }
  private static let cache = NSCache<NSString, NSDictionary>()
  static func result(_ program: String, changes: [String: Any] = [:]) -> [String: Any]? {
    guard program.utf8.count <= GenerativeReplyStream.maximumProgramBytes else { return nil }
    if changes.isEmpty, let hit = cache.object(forKey: program as NSString) {
      return hit as? [String: Any]
    }
    guard
      let data = try? JSONSerialization.data(withJSONObject: [
        "program": program, "changes": changes,
      ]),
      let output = runtime?.invokeMethod(
        "run", withArguments: [String(decoding: data, as: UTF8.self)])?.toString(),
      let tree = try? JSONSerialization.jsonObject(with: Data(output.utf8)) as? [String: Any]
    else { return nil }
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
}

@MainActor
final class GenerativeUIReplyAssembler {
  private var stream = GenerativeReplyStream()
  private var validated: [Int: CachedSummary] = [:]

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
  }

  func reply(messageID: UUID, final: Bool, recoverFence: Bool = false) -> GenerativeReply {
    let blocks = stream.snapshot(final: final).enumerated().compactMap {
      index, part -> GenerativeReplyBlock? in
      switch part {
      case .markdown(let markdown):
        return .markdown(markdown)
      case .openUI(let program, let closed):
        guard closed || (final && recoverFence && GenerativeUICatalog.canRecoverFence(program))
        else {
          return final ? .fallback(ChatWidget.unavailableText) : nil
        }
        guard let summary = summary(of: program, at: index) else {
          return .fallback(ChatWidget.unavailableText)
        }
        let surface = GenerativeReplyBlock.Surface(
          surfaceId: "\(stream.attemptID.uuidString.lowercased())-\(index)",
          messageID: messageID,
          catalogVersion: GenerativeUICatalog.version,
          program: program
        )
        return .surface(surface, fallbackText: summary)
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
