import Charts
import SwiftUI
import PaperButterflyCore

struct OpenUICard: View {
  static let transcriptCoordinateSpace = "OpenUIChatContent"

  let program: String
  let fallback: String
  private let requestsEntrance: Bool
  @State private var animateEntrance: Bool
  @State private var entranceElapsed = 0
  @State private var entranceStage = -1
  @State private var entranceLayout: EntranceLayout?
  @State private var entranceFinished = false
  @State private var entranceFailed = false
  @State private var measuredSurfaces: Set<Int> = []
  @State private var changes: [String: Any] = [:]
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  private let onStage: ((Int, CGRect?) -> Void)?
  private let onPresented: (() -> Void)?

  private struct EntranceLayout: Equatable {
    let origin: CGPoint
    let height: CGFloat
    let stageBounds: [Int: CGRect]

    func transcriptBounds(for stage: Int) -> CGRect? {
      stageBounds[stage]?.offsetBy(dx: origin.x, dy: origin.y)
    }
  }

  init(program: String, fallback: String, animateEntrance: Bool = false,
       onStage: ((Int, CGRect?) -> Void)? = nil, onPresented: (() -> Void)? = nil) {
    self.program = program
    self.fallback = fallback
    self.onStage = onStage
    self.onPresented = onPresented
    requestsEntrance = animateEntrance
    _animateEntrance = State(initialValue: animateEntrance)
  }

  var body: some View {
    if !entranceFailed, let result = GenerativeUICatalog.result(program, changes: changes),
      let root = result["tree"] as? [String: Any]
    {
      let entrance = result["entrance"] as? [String: Any] ?? [:]
      let times = entrance["times"] as? [Int] ?? [0]
      let duration = entrance["duration"] as? Int ?? 390
      let ready = measuredSurfaces.count >= (entrance["surfaces"] as? Int ?? 0)
      let staging = animateEntrance && requestsEntrance && !entranceFinished
      let growing = staging && !reduceMotion
      let measuring = growing && ready && entranceLayout == nil
      let canPlay = ready && (reduceMotion || entranceLayout != nil)
      let height = growing ? revealedHeight(times: times) : nil
      OpenUINode(node: root) { key, value in
        animateEntrance = false
        changes[key] = value
      }
      .environment(\.openUIAnimateEntrance, staging)
      .environment(\.openUIEntranceElapsed, entranceElapsed)
      .environment(\.openUIEntranceTimes, times)
      .environment(\.openUITrackEntrance, measuring)
      .environment(\.openUISurfaceMeasured, staging ? { measuredSurfaces.insert($0) } : nil)
      .fixedSize(horizontal: false, vertical: true)
      .overlayPreferenceValue(OpenUICardStageAnchors.self) { anchors in
        if measuring {
          GeometryReader { geometry in
            let layout = EntranceLayout(
              origin: geometry.frame(in: .named(Self.transcriptCoordinateSpace)).origin,
              height: geometry.size.height,
              stageBounds: anchors.compactMapValues { group in
                group.map { geometry[$0] }.reduce(nil as CGRect?) { $0?.union($1) ?? $1 }
              }
            )
            Color.clear
              .allowsHitTesting(false)
              .task(id: layout) {
                guard !Task.isCancelled, entranceLayout == nil, layout.height > 0 else { return }
                entranceLayout = layout
              }
          }
        }
      }
      .transaction { if growing { $0.animation = nil } }
      .frame(height: height, alignment: .top)
      .clipped()
      .task(id: staging ? canPlay : nil) {
        guard staging else { return }
        if canPlay {
          if !reduceMotion, let entranceLayout {
            await playEntrance(times: times, layout: entranceLayout,
                               duration: max(duration, (times.last ?? 0) + OpenUIEntranceTiming.growth) + 24)
          }
        } else {
          try? await Task.sleep(for: .seconds(3))
          guard !Task.isCancelled else { return }
          entranceFailed = true
          return
        }
        if !Task.isCancelled {
          entranceFinished = true
          onPresented?()
        }
      }
    } else {
      Text(fallback)
        .task { if animateEntrance && requestsEntrance { onPresented?() } }
    }
  }

  private func playEntrance(times: [Int], layout: EntranceLayout, duration: Int) async {
    let clock = ContinuousClock()
    let tick = OpenUIEntranceTiming.frame
    var sampledAt = clock.now
    var elapsed = entranceElapsed
    var nextStage = entranceStage + 1
    while !Task.isCancelled {
      entranceElapsed = elapsed
      let previousStage = nextStage
      while times.indices.contains(nextStage), times[nextStage] <= elapsed { nextStage += 1 }
      if nextStage > previousStage {
        entranceStage = nextStage - 1
        onStage?(entranceStage, layout.transcriptBounds(for: entranceStage))
      }
      if elapsed >= duration { return }
      let nextPhase = times.indices.contains(nextStage) ? times[nextStage] : duration
      let delay = min(tick, nextPhase - elapsed, duration - elapsed)
      try? await clock.sleep(until: sampledAt.advanced(by: .milliseconds(delay)))
      let now = clock.now
      let delta = sampledAt.duration(to: now).components
      let actual = Int(delta.seconds * 1000 + delta.attoseconds / 1_000_000_000_000_000)
      // After a slow frame, keep each stage visible instead of jumping to the end.
      elapsed = min(nextPhase, duration, elapsed + max(delay, min(actual, 2 * tick)))
      sampledAt = now
    }
  }

  private func revealedHeight(times: [Int]) -> CGFloat {
    guard let entranceLayout else { return 0 }
    var height: CGFloat = 0
    var priorTarget: CGFloat = 0
    for (stage, start) in times.enumerated() {
      if start > entranceElapsed { break }
      let target: CGFloat
      if stage == times.count - 1 {
        target = entranceLayout.height
      } else if let bounds = entranceLayout.stageBounds[stage] {
        target = min(entranceLayout.height, bounds.maxY + 8)
      } else {
        continue
      }
      let fraction = min(1, CGFloat(entranceElapsed - start) / CGFloat(OpenUIEntranceTiming.growth))
      let remaining = 1 - fraction
      let increase = max(0, target - priorTarget)
      height += increase * (1 - remaining * remaining * remaining)
      priorTarget = max(priorTarget, target)
    }
    return height
  }
}

private extension EnvironmentValues {
  @Entry var openUIAnimateEntrance = false
  @Entry var openUIEntranceElapsed = 0
  @Entry var openUIEntranceTimes: [Int] = []
  @Entry var openUITrackEntrance = false
}

extension EnvironmentValues {
  @Entry var openUISurfaceMeasured: ((Int) -> Void)?
}

extension View {
  @ViewBuilder func openUIReveal(_ step: Int?, ready: Bool = true, tracksBounds: Bool = true,
                                style: OpenUIRevealStyle = .pop, duration: Int = 390) -> some View {
    if let step {
      modifier(OpenUIReveal(step: step, ready: ready, tracksBounds: tracksBounds, style: style, duration: duration))
    }
    else { self }
  }
}

enum OpenUIRevealStyle {
  case pop, fade, row
}

private enum OpenUIEntranceTiming {
  static let frame = 20
  static let growth = 160
}

enum ReplyTextPacing {
  static let interval = 75

  static func end(in characters: [Character], after start: Int, target: Int) -> Int {
    let limit = min(characters.count, max(start + 1, target))
    guard start < limit, limit < characters.count else { return limit }
    let stops = "，。！？；、,.!?;\n"
    if let pause = (min(start + 4, limit)..<limit).first(where: { stops.contains(characters[$0]) }) {
      return pause + 1
    }
    func inWord(_ character: Character) -> Bool {
      character.isASCII && (character.isLetter || character.isNumber || character == "'")
    }
    if inWord(characters[limit - 1]), inWord(characters[limit]),
       let space = (max(start + 1, limit - 6)..<limit).last(where: { characters[$0].isWhitespace }) {
      return space + 1
    }
    return limit
  }
}

private enum OpenUICardStageAnchors: PreferenceKey {
  static var defaultValue: [Int: [Anchor<CGRect>]] { [:] }

  static func reduce(value: inout [Int: [Anchor<CGRect>]], nextValue: () -> [Int: [Anchor<CGRect>]]) {
    value.merge(nextValue(), uniquingKeysWith: +)
  }
}

private struct OpenUIReveal: ViewModifier {
  let step: Int
  let ready: Bool
  let tracksBounds: Bool
  let style: OpenUIRevealStyle
  let duration: Int
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.openUIAnimateEntrance) private var animate
  @Environment(\.openUIEntranceElapsed) private var elapsed
  @Environment(\.openUIEntranceTimes) private var times

  func body(content: Content) -> some View {
    let animating = animate && !reduceMotion
    let start = times.indices.contains(step) ? times[step] : 0
    let progress = animating
      ? (ready ? min(1, max(0, Double(elapsed - start) / Double(duration))) : 0)
      : 1
    content
      .modifier(OpenUITrackBounds(step: step, enabled: tracksBounds))
      .modifier(OpenUIEntranceEffect(style: style, progress: progress))
      .allowsHitTesting(progress >= 1)
      .accessibilityHidden(progress == 0)
  }
}

private struct OpenUIEntranceEffect: ViewModifier {
  let style: OpenUIRevealStyle
  let progress: Double

  func body(content: Content) -> some View {
    switch style {
    case .pop:
      content.modifier(OpenUIPop(progress: progress))
    case .fade:
      content.opacity(progress)
    case .row:
      let eased = 1 - pow(1 - progress, 2)
      content.opacity(eased).offset(y: 5 * (1 - eased))
    }
  }
}

private struct OpenUITrackBounds: ViewModifier {
  let step: Int
  var enabled = true
  @Environment(\.openUITrackEntrance) private var track

  func body(content: Content) -> some View {
    content.background {
      if enabled && track {
        Color.clear.anchorPreference(key: OpenUICardStageAnchors.self, value: .bounds) { [step: [$0]] }
      }
    }
  }
}

private struct OpenUIProse: View {
  let text: AttributedString
  let step: Int?
  let batches: Int
  @Environment(\.openUIAnimateEntrance) private var animate
  @Environment(\.openUIEntranceElapsed) private var elapsed
  @Environment(\.openUIEntranceTimes) private var times
  @Environment(\.accessibilityReduceMotion) private var reduceMotion

  var body: some View {
    if animate, !reduceMotion, let step, times.indices.contains(step) {
      let characters = Array(text.characters)
      let age = elapsed - times[step]
      let interval = ReplyTextPacing.interval
      let batch = max(0, min(batches, age / interval + 1))
      let previous = boundary(batch - 1, characters)
      let shown = boundary(batch, characters)
      let opacity = age < 0 ? 0 : min(1, Double(age - (batch - 1) * interval) / 70)
      Text(masked(previous: previous, shown: shown, opacity: opacity))
        .accessibilityLabel(String(text.characters.prefix(shown)))
        .accessibilityHidden(age < 0 || shown == 0)
        .modifier(OpenUITrackBounds(step: step))
    } else {
      Text(text)
    }
  }

  private func boundary(_ batch: Int, _ characters: [Character]) -> Int {
    if batch <= 0 { return 0 }
    if batch >= batches { return characters.count }
    let target = characters.count * batch / batches
    return ReplyTextPacing.end(in: characters, after: max(0, target - 7), target: target)
  }

  private func masked(previous: Int, shown: Int, opacity: Double) -> AttributedString {
    let start = text.characters.index(text.startIndex, offsetBy: min(previous, shown))
    let end = text.characters.index(text.startIndex, offsetBy: shown)
    var displayed = text
    if opacity < 1 {
      displayed[start..<end].foregroundColor = Color.primary.opacity(opacity)
      displayed[start..<end].backgroundColor = Color.clear
    }
    displayed[end...].foregroundColor = Color.clear
    displayed[end...].backgroundColor = Color.clear
    return displayed
  }
}

struct OpenUIPop: ViewModifier, Animatable {
  nonisolated var progress: Double
  nonisolated var animatableData: Double {
    get { progress }
    set { progress = newValue }
  }

  func body(content: Content) -> some View {
    let scale: Double
    if progress < 0.46 {
      scale = 0.88 + 0.175 * smooth(progress / 0.46)
    } else if progress < 0.75 {
      scale = 1.055 - 0.065 * smooth((progress - 0.46) / 0.29)
    } else {
      scale = 0.99 + 0.01 * smooth((progress - 0.75) / 0.25)
    }
    return content
      .opacity(smooth(progress / 0.34))
      .scaleEffect(scale, anchor: .center)
      .offset(y: 8 * (1 - smooth(progress / 0.62)))
  }

  private func smooth(_ value: Double) -> Double {
    let t = min(1, max(0, value))
    return t * t * (3 - 2 * t)
  }
}

private struct OpenUINode: View {
  let node: [String: Any]
  let update: (String, Any?) -> Void
  @State private var revealed = false
  @State private var feedback: String?
  @Environment(\.openUISend) private var send
  @Environment(\.openURL) private var openURL
  @ScaledMetric(relativeTo: .subheadline) private var minTableColumnWidth: CGFloat = 88
  private var name: String { node["name"] as? String ?? "" }
  private var p: [String: Any] { node["props"] as? [String: Any] ?? [:] }
  private func str(_ key: String, _ fallback: String = "") -> String {
    p[key] as? String ?? fallback
  }
  private func num(_ key: String, _ fallback: Double) -> Double { p[key] as? Double ?? fallback }
  private func inset(_ key: String, _ fallback: Double) -> CGFloat {
    min(32, max(0, num(key, fallback) * 4))
  }
  private var children: [Any] { p["children"] as? [Any] ?? [] }
  private var gap: CGFloat { inset("gap", 2) }
  @Environment(\.colorScheme) private var scheme
  private var color: Color {
    if let c = p[scheme == .dark ? "darkInk" : "lightInk"] as? [Double], c.count >= 3 {
      return Color(
        red: c[0] / 255, green: c[1] / 255, blue: c[2] / 255, opacity: c.count > 3 ? c[3] : 1)
    }
    return switch str("color") {
    case "muted": .secondary
    case "faint": Color(uiColor: .secondaryLabel)
    case "canvas": Color(uiColor: .systemBackground)
    case "surface": Color(uiColor: .secondarySystemBackground)
    case "chart1": .blue
    case "chart2": .teal
    case "chart3": .purple
    case "chart4": .orange
    case "chart5": .pink
    case "chart6": .cyan
    case "primary", "info": .accentColor
    case "success":
      scheme == .dark
        ? Color(red: 0.55, green: 0.86, blue: 0.69) : Color(red: 0.08, green: 0.41, blue: 0.26)
    case "purple":
      scheme == .dark
        ? Color(red: 0.84, green: 0.67, blue: 1) : Color(red: 0.42, green: 0.22, blue: 0.59)
    case "pink":
      scheme == .dark
        ? Color(red: 1, green: 0.64, blue: 0.8) : Color(red: 0.62, green: 0.17, blue: 0.37)
    case "danger": .red
    case "warning": scheme == .dark ? .orange : Color(red: 0.56, green: 0.31, blue: 0.06)
    default: .primary
    }
  }
  private func dimension(_ key: String) -> String {
    if let n = p[key] as? NSNumber { return n.stringValue }
    return str(key)
  }
  private func flex(_ item: Any) -> CGFloat {
    guard let child = item as? [String: Any], let props = child["props"] as? [String: Any] else {
      return 0
    }
    return max(0, props["flex"] as? Double ?? 0)
  }
  private var boxColor: Color {
    if str("background") == "canvas" { return Color(uiColor: .systemBackground) }
    if let c = p["bgRGBA"] as? [Double], c.count >= 3 {
      return Color(
        red: c[0] / 255, green: c[1] / 255, blue: c[2] / 255, opacity: c.count > 3 ? c[3] : 1)
    }
    return .clear
  }
  private var align: HorizontalAlignment {
    switch str("align") {
    case "center": .center
    case "end": .trailing
    default: .leading
    }
  }
  private func child(_ item: Any) -> AnyView {
    if let dict = item as? [String: Any] { return AnyView(OpenUINode(node: dict, update: update)) }
    if let list = item as? [Any] {
      return AnyView(VStack(alignment: .leading, spacing: 6) { items(list) })
    }
    if let string = item as? String { return AnyView(inline(string)) }
    if item is NSNull { return AnyView(Text("")) }
    return AnyView(Text(verbatim: String(describing: item)))
  }
  private func items(_ list: [Any]) -> some View {
    ForEach(list.indices, id: \.self) { i in child(list[i]) }
  }
  private var text: Text { inline(str("text")) }
  private func inline(_ string: String) -> Text {
    Text(inlineAttributes(string))
  }
  private func inlineAttributes(_ string: String) -> AttributedString {
    (try? AttributedString(
      markdown: string, options: .init(interpretedSyntax: .inlineOnlyPreservingWhitespace)))
      ?? AttributedString(string)
  }
  private var textBody: some View {
    OpenUIProse(text: inlineAttributes(str("text")),
                step: batches == nil ? nil : node["entranceStep"] as? Int,
                batches: batches ?? 1)
  }
  private var batches: Int? { node["entranceTextBatches"] as? Int }
  private var options: [(String, String)] {
    (p["options"] as? [Any] ?? []).compactMap { v in
      if let s = v as? String { return (s, s) }
      guard let o = v as? [String: String], let key = o["value"] else { return nil }
      return (key, o["label"] ?? key)
    }
  }
  private var value: Binding<String> {
    Binding(get: { str("value") }, set: { update(str("binding"), $0) })
  }
  private func icon(_ glyph: String, size: CGFloat = 16) -> some View {
    Text(verbatim: glyph).font(.custom("lucide", size: size)).accessibilityHidden(true)
  }
  private var plan: [[String: Any]] { p["plan"] as? [[String: Any]] ?? [] }
  private func act() {
    if let error = p["formError"] as? String, !error.isEmpty {
      feedback = error
      return
    }
    feedback = nil
    for step in plan {
      switch step["type"] as? String {
      case "send": if let text = step["text"] as? String { send?(text) }
      case "copy": UIPasteboard.general.string = step["text"] as? String
      case "open":
        if let text = step["text"] as? String, let url = URL(string: text) { openURL(url) }
      case "set": if let key = step["target"] as? String { update(key, step["value"] ?? NSNull()) }
      case "reset": for key in step["targets"] as? [String] ?? [] { update(key, nil) }
      default: break
      }
    }
  }
  var body: some View {
    let fade = ["Title", "Caption", "Label"].contains(name)
    content.openUIReveal(name != "Chart" && name != "ListItem" && p["surfaceGroup"] == nil && batches == nil
                         ? node["entranceStep"] as? Int : nil,
                         style: fade ? .fade : .pop, duration: fade ? 150 : 390)
  }

  private func rowStep(_ index: Int) -> Int? {
    guard let steps = node["entranceRows"] as? [Int], steps.indices.contains(index) else {
      return nil
    }
    return steps[index]
  }

  @ViewBuilder private var content: some View {
    switch name {
    case "Box", "Pressable":
      let shape = RoundedRectangle(
        cornerRadius: openUIRadius(p["radius"], fallback: name == "Pressable" ? 9 : 0))
      let inner = OpenUIBoxSize(
        width: dimension("width"), height: dimension("height"), viewport: UIScreen.main.bounds.size
      ) {
        if p["wrap"] as? Bool == true && str("direction") == "row" {
          OpenUIFlow(gap: gap, align: str("align"), justify: str("justify")) { items(children) }
            .padding(inset("padding", 0))
        } else {
          OpenUIWeightedStack(
            row: str("direction") == "row", gap: gap, align: str("align"), justify: str("justify")
          ) {
            ForEach(children.indices, id: \.self) { i in
              child(children[i]).layoutValue(key: OpenUIFlexWeight.self, value: flex(children[i]))
            }
          }.padding(inset("padding", 0))
        }
      }
      .background { shape.fill(boxColor).openUIReveal(node["entranceDecoration"] as? Int, tracksBounds: false) }
      .overlay {
        shape.strokeBorder(
          p["selected"] as? Bool == true ? Color.accentColor : .secondary.opacity(0.3),
          lineWidth: p["border"] as? Bool == true || p["selected"] as? Bool == true ? 1 : 0
        ).openUIReveal(node["entranceDecoration"] as? Int, tracksBounds: false).allowsHitTesting(false)
      }
      if name == "Pressable", !plan.isEmpty {
        Button(action: act) { inner.contentShape(Rectangle()) }.buttonStyle(.plain)
        if let feedback { Text(feedback).font(.caption).foregroundStyle(.red) }
      } else {
        inner
      }
    case "Link":
      if let url = URL(string: str("url")) { Link(str("text"), destination: url) }
    case "Image", "SearchImage": OpenUIPhoto(props: p)
    case "Row" where children.contains(where: { flex($0) > 0 }) && p["wrap"] as? Bool != true,
      "Col" where children.contains(where: { flex($0) > 0 }):
      OpenUIWeightedStack(
        row: name == "Row", gap: gap, align: str("align"), justify: str("justify")
      ) {
        ForEach(children.indices, id: \.self) { i in
          child(children[i]).layoutValue(key: OpenUIFlexWeight.self, value: flex(children[i]))
        }
      }
    case "Col", "Form":
      VStack(alignment: align, spacing: gap) {
        ForEach(children.indices, id: \.self) { i in
          child(children[i]).frame(
            maxWidth: str("align") == "stretch" ? .infinity : nil, alignment: .leading)
        }
      }.frame(
        maxWidth: .infinity,
        alignment: str("align") == "end" ? .trailing : str("align") == "center" ? .center : .leading
      )
    case "Row":
      if p["wrap"] as? Bool == true {
        OpenUIFlow(gap: gap, align: str("align", "center"), justify: str("justify", "start")) {
          items(children)
        }
      } else {
        HStack(
          alignment: str("align") == "start" ? .top : str("align") == "end" ? .bottom : .center,
          spacing: gap
        ) {
          ForEach(children.indices, id: \.self) { i in
            if str("justify") == "between" && i > 0 { Spacer(minLength: 0) }
            child(children[i])
          }
        }.frame(
          maxWidth: .infinity,
          alignment: str("justify") == "center"
            ? .center : str("justify") == "end" ? .trailing : .leading)
      }
    case "Card":
      VStack(alignment: .leading, spacing: gap) { items(children) }
        .frame(maxWidth: .infinity, alignment: .leading).padding(inset("padding", 3))
        .background {
          RoundedRectangle(cornerRadius: 14)
            .fill(Color.secondary.opacity(str("variant") == "soft" ? 0.09 : 0.035))
            .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(.secondary.opacity(0.2)))
            .openUIReveal(node["entranceDecoration"] as? Int, tracksBounds: false)
        }
    case "Grid":
      let count = Int(min(6, max(1, num("columns", 2))))
      let cols =
        p["minChildWidth"] != nil
        ? [GridItem(.adaptive(minimum: min(260, max(64, num("minChildWidth", 120)))))]
        : Array(
          repeating: GridItem(.flexible(), spacing: gap, alignment: .topLeading), count: count)
      LazyVGrid(columns: cols, alignment: .leading, spacing: gap) { items(children) }
    case "Carousel":
      ScrollView(.horizontal) {
        HStack(alignment: .top, spacing: gap) {
          ForEach(children.indices, id: \.self) { i in
            child(children[i]).frame(width: min(360, max(100, num("itemWidth", 200))))
          }
        }
      }
    case "Popover", "Flashcard":
      VStack(alignment: .leading, spacing: 8) {
        Button {
          revealed.toggle()
        } label: {
          HStack {
            child(p[name == "Popover" ? "trigger" : (revealed ? "back" : "front")] ?? "")
            Spacer()
            Image(systemName: name == "Popover" ? "info.circle" : "arrow.triangle.2.circlepath")
          }
        }.buttonStyle(.bordered)
        if revealed && name == "Popover" { child(p["content"] ?? "") }
        if !revealed && !str("hint").isEmpty { Text(str("hint")).font(.caption) }
      }
    case "Divider": Divider()
    case "Spacer": Spacer(minLength: 4)
    case "Title":
      textBody.font(
        [
          "sm": Font.subheadline, "md": .headline, "lg": .title2, "xl": .title, "2xl": .largeTitle,
          "3xl": .system(.largeTitle, design: .rounded).weight(.heavy),
        ][str("size", "md")]
      ).bold().accessibilityAddTraits(.isHeader)
        .foregroundStyle(color)
    case "Caption", "Label":
      text.font(name == "Caption" ? .footnote : .subheadline).foregroundStyle(
        str("color").isEmpty ? .secondary : color).fixedSize(horizontal: false, vertical: true)
    case "Badge":
      HStack(spacing: 4) {
        if let glyph = p["glyph"] as? String { icon(glyph, size: 12) }
        text
      }.font(.caption.weight(.semibold)).foregroundStyle(color).padding(.horizontal, 8).padding(
        .vertical, 4
      ).background(color.opacity(0.1), in: Capsule())
    case "Markdown":
      MarkdownMessageText(
        markdown: str("text"), widgetsEnabled: false, isStreaming: false, generativeReply: nil,
        images: [], comparesImages: false)
    case "Text":
      let lineLimit = ["warning", "danger"].contains(str("color"))
        ? nil : (p["maxLines"] as? Int).map { max(1, $0) }
      Group {
        if let parts = p["text"] as? [Any] {
          OpenUIFlow(gap: 2, align: "center", maxLines: lineLimit) {
            ForEach(parts.indices, id: \.self) { i in
              if let string = parts[i] as? String { inline(string) } else { child(parts[i]) }
            }
          }.clipped()
        } else {
          textBody
        }
      }.font(
        str("size") == "xs"
          ? .caption : str("size") == "sm" ? .subheadline : str("size") == "lg" ? .title3 : .body
      )
      .fontWeight(
        str("weight") == "semibold" ? .semibold : str("weight") == "medium" ? .medium : .regular
      )
      .italic(p["italic"] as? Bool == true).strikethrough(p["lineThrough"] as? Bool == true)
      .foregroundStyle(color)
      .monospacedDigitIf(p["tabularNums"] as? Bool == true).lineLimit(lineLimit)
      .fixedSize(horizontal: false, vertical: true)
    case "Quote":
      HStack {
        Rectangle().fill(.secondary).frame(width: 3)
        VStack(alignment: .leading) {
          text.italic()
          if !str("cite").isEmpty { Text(str("cite")).font(.caption) }
        }
      }.fixedSize(horizontal: false, vertical: true)
    case "Code":
      VStack(alignment: .leading) {
        HStack {
          Text(str("language")).font(.caption)
          Spacer()
          Button {
            UIPasteboard.general.string = str("code")
          } label: {
            Image(systemName: "doc.on.doc")
          }.accessibilityLabel("复制代码")
        }
        ScrollView(.horizontal) {
          Text(verbatim: str("code")).font(.system(.footnote, design: .monospaced)).textSelection(
            .enabled)
        }
      }.padding(8)
    case "List":
      let list = p["items"] as? [Any] ?? []
      VStack(alignment: .leading, spacing: 0) {
        ForEach(list.indices, id: \.self) { i in
          let item = list[i] as? [String: Any]
          let lp = item?["props"] as? [String: Any]
          let structured = item?["name"] as? String == "ListItem"
          HStack(alignment: .top, spacing: 8) {
            if str("marker") != "none" || lp?["marker"] != nil || p["timeline"] as? Bool == true {
              VStack(spacing: 2) {
                if let glyph = lp?["markerGlyph"] as? String, !glyph.isEmpty {
                  icon(glyph)
                } else {
                  Text(
                    verbatim: lp?["marker"] as? String
                      ?? (str("marker") == "number" ? "\(i+1)." : "•"))
                }
                if p["timeline"] as? Bool == true && i < list.count - 1 {
                  Rectangle().fill(.secondary.opacity(0.5)).frame(width: 1).frame(minHeight: 12)
                }
              }.foregroundStyle(.secondary)
                .openUIReveal(structured ? rowStep(i) : nil, style: .fade, duration: 150)
            }
            child(list[i]).padding(.bottom, 6)
          }.fixedSize(horizontal: false, vertical: true)
            .openUIReveal(structured ? nil : rowStep(i), style: .fade, duration: 150)
        }
      }
    case "ListItem":
      VStack(alignment: .leading, spacing: 4) {
        inline(str("title")).font(.headline)
          .openUIReveal(node["entranceStep"] as? Int, style: .fade, duration: 150)
        if !str("description").isEmpty {
          inline(str("description")).font(.subheadline)
            .openUIReveal(node["entranceDetail"] as? Int, style: .fade, duration: 150)
        }
        items(children)
      }
    case "Table":
      let cols = p["columns"] as? [String] ?? []
      let rows = p["rows"] as? [[Any]] ?? []
      let count = CGFloat(max(1, max(cols.count, rows.map(\.count).max() ?? 0)))
      let spacing: CGFloat = 12
      let columnWidth = { (available: CGFloat, _: Axis) in
        max(minTableColumnWidth, (available - spacing * (count - 1)) / count)
      }
      ScrollView(.horizontal) {
        Grid(alignment: .topLeading, horizontalSpacing: spacing, verticalSpacing: 7) {
          let header = node["entranceHeader"] as? Int
          GridRow {
            ForEach(cols.indices, id: \.self) { i in
              Text(cols[i]).bold()
              .openUIReveal(header, style: .fade, duration: 150)
              .fixedSize(horizontal: false, vertical: true)
              .containerRelativeFrame(.horizontal, alignment: .topLeading, columnWidth)
            }
          }
          Divider().gridCellUnsizedAxes(.horizontal).openUIReveal(header, style: .fade, duration: 150)
          ForEach(rows.indices, id: \.self) { i in
            GridRow {
              ForEach(rows[i].indices, id: \.self) { j in
                let cell = rows[i][j]
                child(cell).openUIReveal(rowStep(i), style: .fade, duration: 150)
                .monospacedDigit().fixedSize(horizontal: false, vertical: true)
                .containerRelativeFrame(.horizontal, alignment: cell is NSNumber ? .topTrailing : .topLeading, columnWidth)
              }
            }
          }
        }.font(.subheadline)
      }
    case "Chart" where str("presentation") == "ranking":
      OpenUIRanking(props: p, legendStep: node["entranceStep"] as? Int,
                    rowSteps: node["entranceRows"] as? [Int] ?? [])
    case "Chart": OpenUIChart(props: p, plotStep: node["entranceStep"] as? Int,
                             rowSteps: node["entranceRows"] as? [Int] ?? [],
                             timing: node["entranceChart"] as? [String: Int] ?? [:])
    case "Icon":
      Text(verbatim: str("glyph")).font(
        .custom("lucide", size: ["sm": 14, "md": 18, "lg": 24, "xl": 32][str("size", "md")] ?? 18)
      ).foregroundStyle(color).accessibilityLabel(str("name"))
    case "Slider":
      VStack(alignment: .leading) {
        HStack {
          Text(str("label"))
          Spacer()
          Text(
            ChatWidget.formatted(
              num("value", 0), unit: str("unit").trimmingCharacters(in: .whitespaces))
          ).monospacedDigit()
        }
        Slider(
          value: Binding(get: { num("value", 0) }, set: { update(str("binding"), $0) }),
          in: num("min", 0)...num("max", 1), step: num("step", 1)
        ).accessibilityLabel(str("label"))
        if let marks = p["marks"] as? [[String: Any]], !marks.isEmpty {
          OpenUIFlow(gap: 6) {
            ForEach(marks.indices, id: \.self) { i in
              Button(marks[i]["label"] as? String ?? "") {
                if let v = marks[i]["value"] as? Double { update(str("binding"), v) }
              }.buttonStyle(.bordered).font(.caption)
            }
          }
        }
      }
    case "Checkbox":
      Toggle(
        isOn: Binding(get: { p["checked"] as? Bool == true }, set: { update(str("binding"), $0) })
      ) {
        Text(str("label")).strikethrough(
          p["lineThrough"] as? Bool == true && p["checked"] as? Bool == true)
      }
    case "Input", "TextArea":
      OpenUIInput(props: p, multiline: name == "TextArea") { update(str("binding"), $0) }
    case "RadioGroup":
      let choice = p["options"] as? [Any] ?? []
      VStack(alignment: .leading, spacing: 4) {
        if !str("label").isEmpty { Text(str("label")).font(.subheadline) }
        if str("variant") == "pills" {
          OpenUIFlow(gap: 6) {
            ForEach(options.indices, id: \.self) { i in
              Button(options[i].1) { update(str("binding"), options[i].0) }.buttonStyle(
                OpenUIActionStyle(
                  variant: options[i].0 == str("value") ? "solid" : "outline", tint: .accentColor,
                  size: "sm", block: false))
            }
          }
        } else {
          ForEach(options.indices, id: \.self) { i in
            let option = options[i]
            let selected = option.0 == str("value")
            Button {
              update(str("binding"), option.0)
            } label: {
              HStack {
                Image(systemName: selected ? "largecircle.fill.circle" : "circle").foregroundStyle(
                  selected ? Color.accentColor : .secondary)
                VStack(alignment: .leading) {
                  Text(verbatim: option.1)
                  if let info = (choice[i] as? [String: Any])?["description"] as? String {
                    Text(info).font(.caption).foregroundStyle(.secondary)
                  }
                }
              }.frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).padding(
                .horizontal, str("variant") == "cards" ? 8 : 0)
            }.buttonStyle(.plain).overlay {
              if str("variant") == "cards" {
                RoundedRectangle(cornerRadius: 8).strokeBorder(
                  selected ? Color.accentColor : .secondary.opacity(0.35))
              }
            }.accessibilityAddTraits(selected ? .isSelected : [])
          }
        }
      }
    case "Select", "SegmentedControl":
      if name == "Select" {
        VStack(alignment: .leading) {
          if !str("label").isEmpty { Text(str("label")).font(.subheadline) }
          Menu(options.first { $0.0 == str("value") }?.1 ?? str("placeholder", "选择")) {
            ForEach(options.indices, id: \.self) { i in
              Button(options[i].1) { update(str("binding"), options[i].0) }
            }
          }.buttonStyle(.bordered)
        }
      } else {
        Picker(str("label"), selection: value) {
          ForEach(options.indices, id: \.self) { i in Text(options[i].1).tag(options[i].0) }
        }.pickerStyle(.segmented).fixedSize(
          horizontal: p["block"] as? Bool != true, vertical: false)
      }
    case "Button", "IconButton":
      VStack(alignment: .leading) {
        Button(action: act) {
          HStack {
            if let g = p["glyph"] as? String { icon(g) }
            if name != "IconButton" { Text(verbatim: str("label")) }
          }
        }
        .accessibilityLabel(str("label", str("icon")))
        .buttonStyle(
          OpenUIActionStyle(
            variant: str("variant", name == "IconButton" ? "ghost" : "solid"),
            tint: str("color", "primary") == "primary" ? .accentColor : color,
            size: str("size", "md"), block: p["block"] as? Bool == true)
        )
        .disabled(
          p["disabled"] as? Bool == true
            || (plan.contains { $0["type"] as? String == "send" } && send == nil))
        if let feedback, p["formError"] as? String == feedback {
          Text(feedback).font(.caption).foregroundStyle(.red)
        }
      }
    default:
      if let group = p["surfaceGroup"] as? String {
        OpenUISurface(node: node, group: group, update: update)
      }
    }
  }
}

extension View {
  @ViewBuilder fileprivate func monospacedDigitIf(_ enabled: Bool) -> some View {
    if enabled { self.monospacedDigit() } else { self }
  }
}

private struct OpenUIRanking: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.openUIAnimateEntrance) private var animate
  @Environment(\.openUIEntranceElapsed) private var elapsed
  @Environment(\.openUIEntranceTimes) private var times
  let props: [String: Any]
  let legendStep: Int?
  let rowSteps: [Int]
  @ScaledMetric(relativeTo: .footnote) private var valueWidth: CGFloat = 54
  private let tones: [Color] = [.blue, .orange, .teal, .purple]

  var body: some View {
    let rows = props["data"] as? [[String: Any]] ?? []
    let keys = props["series"] as? [String] ?? []
    let categoryKey = props["x"] as? String ?? ""
    let maximum = rows.flatMap { row in keys.compactMap { row[$0] as? Double } }.max() ?? 0
    VStack(alignment: .leading, spacing: 10) {
      if keys.count > 1 {
        OpenUIFlow(gap: 8, align: "center", justify: "start") {
          ForEach(keys.indices, id: \.self) { index in
            Label(keys[index], systemImage: "circle.fill").foregroundStyle(tones[index % tones.count])
              .font(.caption)
          }
        }.openUIReveal(legendStep, style: .fade, duration: 150)
      }
      ForEach(rows.indices, id: \.self) { index in
        let step = rowSteps.indices.contains(index) ? rowSteps[index] : nil
        let row = rows[index]
        VStack(alignment: .leading, spacing: 4) {
          Text(verbatim: String(describing: row[categoryKey] ?? index))
            .font(.subheadline.weight(.medium))
          ForEach(keys.indices, id: \.self) { series in
            let key = keys[series]
            let value = row[key] as? Double ?? 0
            HStack(spacing: 8) {
              GeometryReader { geometry in
                Capsule().fill(tones[series % tones.count])
                  .frame(width: maximum > 0 ? geometry.size.width * value / maximum * progress(step) : 0)
              }
              .frame(height: 7).accessibilityHidden(true)
              Text(value.formatted(.number.precision(.fractionLength(0...2))))
                .monospacedDigit().lineLimit(1).minimumScaleFactor(0.65)
                .frame(width: valueWidth, alignment: .trailing)
                .opacity(min(1, progress(step) * 1.6))
                .accessibilityLabel(keys.count > 1 ? "\(key) \(value.formatted())" : value.formatted())
            }.font(.footnote)
          }
        }
        .openUIReveal(step, style: .row, duration: 150)
      }
    }
  }

  private func progress(_ step: Int?) -> Double {
    guard animate, !reduceMotion, let step, times.indices.contains(step) else { return 1 }
    let t = max(0, min(1, Double(elapsed - times[step] - 40) / 210))
    return 1 - (1 - t) * (1 - t)
  }
}

private struct OpenUIChart: View {
  @Environment(\.accessibilityReduceMotion) private var reduceMotion
  @Environment(\.openUIAnimateEntrance) private var animate
  @Environment(\.openUIEntranceElapsed) private var elapsed
  @Environment(\.openUIEntranceTimes) private var times
  let props: [String: Any]
  let plotStep: Int?
  let rowSteps: [Int]
  let timing: [String: Int]

  private var plotProgress: Double {
    guard animate, !reduceMotion, let plotStep, times.indices.contains(plotStep) else { return 1 }
    let duration = timing["plotDuration"] ?? 320
    let axisLead = 48
    return min(1, max(0, Double(elapsed - times[plotStep] - axisLead) / Double(duration - axisLead)))
  }

  var body: some View {
    let rows = props["data"] as? [[String: Any]] ?? []
    let keys = props["series"] as? [String] ?? []
    let x = props["x"] as? String ?? ""
    let type = props["type"] as? String ?? "bar"
    let stacked = props["stacked"] as? Bool == true
    let radial = type == "pie" || type == "donut"
    let primaryKey = keys.first ?? ""
    let total = rows.reduce(0.0) { $0 + max(0, $1[primaryKey] as? Double ?? 0) }
    let progress = plotProgress
    let sweep = type == "line" || type == "area"
    VStack(alignment: .leading, spacing: 6) {
      Chart {
        if type == "bar", progress < 1 {
          let limits = barLimits(rows, keys: keys, stacked: stacked)
          RuleMark(y: .value("数值", limits.low)).foregroundStyle(Color.clear).accessibilityHidden(true)
          RuleMark(y: .value("数值", limits.high)).foregroundStyle(Color.clear).accessibilityHidden(true)
        }
        ForEach(rows.indices, id: \.self) { i in
          ForEach(keys, id: \.self) { k in
            let category = String(describing: rows[i][x] ?? i)
            let value = rows[i][k] as? Double ?? 0
            if radial {
              if k == primaryKey && value > 0 {
                SectorMark(
                  angle: .value("数值", value), innerRadius: .ratio(type == "donut" ? 0.58 : 0),
                  angularInset: 1
                ).foregroundStyle(by: .value("类别", category))
              }
            } else if type == "scatter" {
              let axis = (rows[i][x] as? Double) ?? Double(category) ?? 0
              PointMark(x: .value("X", axis), y: .value("Y", value)).foregroundStyle(
                by: .value("系列", k))
            } else if type == "bar" && stacked {
              BarMark(x: .value("类别", category),
                      y: .value("数值", value * barGrowth(progress, index: i, count: rows.count)), stacking: .standard)
                .foregroundStyle(by: .value("系列", k))
            } else if type == "bar" {
              BarMark(x: .value("类别", category),
                      y: .value("数值", value * barGrowth(progress, index: i, count: rows.count)))
                .foregroundStyle(by: .value("系列", k)).position(by: .value("系列", k))
            } else {
              if rows.count == 1 {
                PointMark(x: .value("类别", category), y: .value("数值", value))
                  .foregroundStyle(by: .value("系列", k))
              }
              if type == "area" {
                AreaMark(
                  x: .value("类别", category), y: .value("数值", value),
                  stacking: stacked ? .standard : .unstacked
                )
                .foregroundStyle(by: .value("系列", k)).opacity(stacked ? 0.45 : 0.2)
              }
              if type == "line" || !stacked {
                LineMark(x: .value("类别", category), y: .value("数值", value), series: .value("系列", k))
                  .foregroundStyle(by: .value("系列", k))
              }
            }
          }
        }
      }
      .chartXAxis { AxisMarks(values: .automatic(desiredCount: 4)) }
      .chartPlotStyle { plot in
        if sweep && progress < 1 {
          plot.mask(alignment: .leading) {
            GeometryReader { geometry in
              Rectangle().frame(width: geometry.size.width * progress)
            }
          }
        } else { plot }
      }
      .frame(height: radial ? 180 : min(600, max(64, props["height"] as? Double ?? 180)))
      .accessibilityHidden(progress < 1 && (sweep || type == "bar"))
      .openUIReveal(plotStep, style: .fade, duration: 100)
      if rows.count <= 6 || radial {
        ForEach(rows.indices, id: \.self) { i in
          let values = (radial ? [primaryKey] : keys).map { key in
            if radial && props["format"] as? String == "percent" {
              let n = rows[i][key] as? Double ?? 0
              return (total > 0 ? max(0, n) / total : 0).formatted(
                .percent.precision(.fractionLength(0...1)))
            }
            let value = (rows[i][key] as? Double ?? 0).formatted(
              .number.precision(.fractionLength(0...2)))
            return keys.count == 1 ? value : key + " " + value
          }.joined(separator: " · ")
          HStack(alignment: .firstTextBaseline) {
            Text(verbatim: String(describing: rows[i][x] ?? i))
            Spacer()
            Text(verbatim: values).monospacedDigit()
          }
          .font(.footnote)
          .openUIReveal(rowSteps.indices.contains(i) ? rowSteps[i] : nil,
                        style: .row, duration: timing["rowDuration"] ?? 180)
        }
      }
    }
  }

  private func barGrowth(_ progress: Double, index: Int, count: Int) -> Double {
    let delay = 0.22 * Double(index) / Double(max(1, count - 1))
    let portion = min(1, max(0, (progress - delay) / (1 - delay)))
    return 1 - pow(1 - portion, 2)
  }

  private func barLimits(_ rows: [[String: Any]], keys: [String], stacked: Bool) -> (low: Double, high: Double) {
    rows.reduce(into: (low: 0.0, high: 0.0)) { limits, row in
      let values = keys.map { row[$0] as? Double ?? 0 }
      let low = stacked ? values.reduce(0) { $0 + min(0, $1) } : values.min() ?? 0
      let high = stacked ? values.reduce(0) { $0 + max(0, $1) } : values.max() ?? 0
      limits.low = min(limits.low, low)
      limits.high = max(limits.high, high)
    }
  }
}
