import SwiftUI
import WebKit
import PaperButterflyCore

/// Only the packaged top-level document can update its own declared binding.
struct OpenUISurface: View {
  let node: [String: Any]
  let group: String
  let update: (String, Any?) -> Void
  @Environment(\.isEnabled) private var enabled
  @Environment(\.colorScheme) private var scheme
  @State private var height: CGFloat = 44
  @State private var hasContent = false
  @Environment(\.openUISurfaceMeasured) private var surfaceMeasured
  var body: some View {
    SurfaceWeb(
      node: node, group: group, dark: scheme == .dark, enabled: enabled,
      measured: { measured, presented in
        height = max(1, measured)
        if presented, !hasContent {
          hasContent = true
          if let surface = node["entranceSurface"] as? Int { surfaceMeasured?(surface) }
        }
      }, update: update
    )
    .frame(maxWidth: .infinity).frame(height: height).id(group)
    .openUIReveal(node["entranceStep"] as? Int, ready: hasContent)
  }
}

private struct SurfaceWeb: UIViewRepresentable {
  let node: [String: Any]
  let group: String
  let dark: Bool
  let enabled: Bool
  let measured: (CGFloat, Bool) -> Void
  let update: (String, Any?) -> Void
  private static let documents = NSCache<NSString, NSString>()
  func makeCoordinator() -> Coordinator { Coordinator(self) }
  func makeUIView(context: Context) -> WKWebView {
    let config = WKWebViewConfiguration()
    config.websiteDataStore = .nonPersistent()
    config.allowsInlineMediaPlayback = true
    config.userContentController.add(context.coordinator, name: "surface")
    let web = WKWebView(frame: .zero, configuration: config)
    web.navigationDelegate = context.coordinator
    web.isOpaque = false
    web.backgroundColor = .clear
    web.scrollView.backgroundColor = .clear
    web.scrollView.isScrollEnabled = false
    let key = group as NSString
    let document: String
    if let cached = Self.documents.object(forKey: key) {
      document = cached as String
    } else {
      guard let url = Bundle.main.url(forResource: "openui-" + group, withExtension: "html"),
        let page = try? String(contentsOf: url, encoding: .utf8)
      else { return web }
      Self.documents.setObject(page as NSString, forKey: key)
      document = page
    }
    web.loadHTMLString(document, baseURL: URL(string: "https://com.xhyyxl.paperbutterfly/"))
    return web
  }
  func updateUIView(_ web: WKWebView, context: Context) {
    context.coordinator.parent = self
    context.coordinator.show(web)
  }
  static func dismantleUIView(_ web: WKWebView, coordinator: Coordinator) {
    coordinator.ready = false
    web.configuration.userContentController.removeScriptMessageHandler(forName: "surface")
    web.navigationDelegate = nil
    web.stopLoading()
  }
  @MainActor final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    var parent: SurfaceWeb
    var ready = false
    private var sent: Data?
    init(_ parent: SurfaceWeb) { self.parent = parent }
    func show(_ web: WKWebView) {
      guard ready,
        let key = try? JSONSerialization.data(
          withJSONObject: [parent.node, parent.dark, parent.enabled], options: [.sortedKeys]),
        key != sent
      else { return }
      sent = key
      web.callAsyncJavaScript(
        "window.showSurface(node,dark,enabled)",
        arguments: ["node": parent.node, "dark": parent.dark, "enabled": parent.enabled], in: nil,
        in: .page
      ) { _ in }
    }
    func userContentController(
      _ controller: WKUserContentController, didReceive message: WKScriptMessage
    ) {
      guard ready, message.frameInfo.isMainFrame, let data = message.body as? [String: Any] else {
        return
      }
      if let h = data["height"] as? Double {
        parent.measured(min(3600, max(0, h)), data["presented"] as? Bool == true)
      }
      let props = parent.node["props"] as? [String: Any]
      if parent.enabled, let change = data["change"] as? [String: Any],
        let key = change["binding"] as? String, key == props?["binding"] as? String,
        let value = change["value"]
      {
        parent.update(key, value)
      }
    }
    func webView(_ web: WKWebView, didFinish navigation: WKNavigation!) {
      ready = true
      show(web)
    }
    func webView(
      _ web: WKWebView, decidePolicyFor action: WKNavigationAction,
      decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
      if action.targetFrame?.isMainFrame == false {
        decisionHandler(.allow)
        return
      }
      if !ready && action.navigationType == .other {
        decisionHandler(.allow)
        return
      }
      if parent.enabled, action.navigationType == .linkActivated,
        parent.node["name"] as? String == "YouTube",
        let url = action.request.url, url.scheme == "https", url.host == "www.youtube.com"
      {
        UIApplication.shared.open(url)
      }
      decisionHandler(.cancel)
    }
  }
}

struct OpenUIPhoto: View {
  let props: [String: Any]
  @State private var bitmap: UIImage?
  @State private var source: ChatWebImage?
  @State private var loading = true
  private var query: String? { props["query"] as? String }
  private var src: String? { props["src"] as? String }
  private var alt: String { props["alt"] as? String ?? query ?? "" }
  var body: some View {
    let ratio = min(5, max(0.2, props["aspectRatio"] as? Double ?? 1.5))
    VStack(alignment: .leading, spacing: 4) {
      Color.secondary.opacity(0.08).aspectRatio(ratio, contentMode: .fit).overlay {
        if let bitmap {
          Image(uiImage: bitmap).resizable().aspectRatio(
            contentMode: props["fit"] as? String == "contain" ? .fit : .fill
          ).accessibilityLabel(alt)
        } else if loading {
          ProgressView()
        } else {
          photoFallback
        }
      }.clipShape(RoundedRectangle(cornerRadius: openUIRadius(props["radius"], fallback: 12)))
      if let link = source?.sourceURL {
        Link(source?.sourcePageTitle ?? link.host ?? "图片来源", destination: link).font(.caption)
          .lineLimit(1)
      }
    }.task(id: [src, query]) {
      bitmap = nil
      source = nil
      loading = true
      var candidates: [(URL, ChatWebImage?)] = []
      if let src, let url = URL(string: src) { candidates.append((url, nil)) }
      if let query, let official = VerifiedPortraits.forImageQuery(query) {
        candidates.append((official.url, official))
      } else if let query,
        let key = try? await KeychainCredentialStore().apiKey(
          for: WebResearchOptions.bochaCredentialID),
        !key.isEmpty,
        let results = try? await ChatImageSearch.lookup(query: query, bochaAPIKey: key),
        let verified = try? await GalleryImageLoader.displayable(Array(results.prefix(6)), count: 1)
      {
        for image in verified {
          if let preview = GalleryImageLoader.cachedPreview(for: image), !Task.isCancelled {
            bitmap = preview
            source = image
            loading = false
            return
          }
          if let thumb = image.thumbnailURL, thumb != image.url {
            candidates.append((thumb, image))
          }
          candidates.append((image.url, image))
        }
      }
      for (url, image) in candidates {
        guard !Task.isCancelled else { return }
        if let decoded = try? await GalleryImageLoader.load(url, maximumEdge: 960),
          !Task.isCancelled
        {
          bitmap = decoded
          source = image
          break
        }
      }
      if !Task.isCancelled { loading = false }
    }
  }
  private var photoFallback: some View {
    Label(alt.isEmpty ? "图片不可用" : alt, systemImage: "photo").font(.caption).foregroundStyle(
      .secondary)
  }
}
func openUIRadius(_ value: Any?, fallback: CGFloat = 0) -> CGFloat {
  if let n = value as? Double { return min(512, max(0, n)) }
  return ["sm": 5, "md": 9, "lg": 14, "xl": 20, "full": 512][value as? String ?? ""] ?? fallback
}

// CSS lengths resolve against the proposed parent size. An unbounded parent
// leaves percentages intrinsic, as happens for card height in a scrolling chat.
struct OpenUIBoxSize: Layout {
  let width: String
  let height: String
  let viewport: CGSize
  func length(_ text: String, parent: CGFloat?) -> CGFloat? {
    let units: [(String, CGFloat?)] = [
      ("rem", 16), ("em", 16), ("px", 1), ("%", parent.map { $0 / 100 }),
      ("vw", viewport.width / 100), ("vh", viewport.height / 100),
    ]
    for (suffix, factor) in units where text.hasSuffix(suffix) {
      guard let factor, let n = Double(text.dropLast(suffix.count)), factor.isFinite else {
        return nil
      }
      return min(3600, max(0, n * factor))
    }
    return Double(text).map { min(3600, max(0, $0)) }
  }
  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Void) -> CGSize {
    let w = length(width, parent: proposal.width)
    let h = length(height, parent: proposal.height)
    let ideal = subviews[0].sizeThatFits(
      .init(width: w ?? proposal.width, height: h ?? proposal.height))
    return CGSize(width: w ?? ideal.width, height: h ?? ideal.height)
  }
  func placeSubviews(
    in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout Void
  ) {
    subviews[0].place(at: bounds.origin, anchor: .topLeading, proposal: .init(bounds.size))
  }
}

struct OpenUIFlexWeight: LayoutValueKey { static let defaultValue: CGFloat = 0 }
struct OpenUIWeightedStack: Layout {
  let row: Bool
  let gap: CGFloat
  let align: String
  let justify: String
  private func main(_ size: CGSize) -> CGFloat { row ? size.width : size.height }
  private func cross(_ size: CGSize) -> CGFloat { row ? size.height : size.width }
  private func size(_ m: CGFloat, _ c: CGFloat) -> CGSize {
    row ? .init(width: m, height: c) : .init(width: c, height: m)
  }
  private func offer(_ m: CGFloat?, _ c: CGFloat?) -> ProposedViewSize {
    row ? .init(width: m, height: c) : .init(width: c, height: m)
  }
  private func measure(_ proposed: ProposedViewSize, _ views: Subviews) -> [CGSize] {
    let available = row ? proposed.width : proposed.height
    let across = row ? proposed.height : proposed.width
    var sizes = views.map { $0.sizeThatFits(offer(nil, across)) }
    let weights = views.map { $0[OpenUIFlexWeight.self] }
    let total = weights.reduce(0, +)
    guard let available, available.isFinite, total > 0 else { return sizes }
    let fixed = zip(sizes, weights).reduce(CGFloat(0)) { $0 + ($1.1 > 0 ? 0 : main($1.0)) }
    let free = max(0, available - fixed - gap * CGFloat(max(0, views.count - 1)))
    for i in views.indices where weights[i] > 0 {
      let share = free * weights[i] / total
      sizes[i] = size(share, cross(views[i].sizeThatFits(offer(share, across))))
    }
    return sizes
  }
  func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Void) -> CGSize {
    let sizes = measure(proposal, subviews)
    let m = sizes.map(main).reduce(0, +) + gap * CGFloat(max(0, sizes.count - 1))
    let c = sizes.map(cross).max() ?? 0
    return size((row ? proposal.width : proposal.height) ?? m, (row ? nil : proposal.width) ?? c)
  }
  func placeSubviews(
    in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout Void
  ) {
    let sizes = measure(.init(bounds.size), subviews)
    let space = max(
      0, main(bounds.size) - sizes.map(main).reduce(0, +) - gap * CGFloat(max(0, sizes.count - 1)))
    var offset = justify == "center" ? space / 2 : justify == "end" ? space : 0
    let spacing =
      gap + (justify == "between" && sizes.count > 1 ? space / CGFloat(sizes.count - 1) : 0)
    for i in subviews.indices {
      let c = align == "stretch" ? cross(bounds.size) : cross(sizes[i])
      let delta = cross(bounds.size) - c
      let other = align == "end" ? delta : align == "center" ? delta / 2 : 0
      subviews[i].place(
        at: CGPoint(
          x: bounds.minX + (row ? offset : other), y: bounds.minY + (row ? other : offset)),
        anchor: .topLeading, proposal: offer(main(sizes[i]), c))
      offset += main(sizes[i]) + spacing
    }
  }
}
