import Foundation
import WebKit

@MainActor
final class OfflineHTMLSearch: NSObject, WKNavigationDelegate {
    private static let document = Bundle.main.url(forResource: "openui-html-search", withExtension: "html")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) }

    private var web: WKWebView?
    private var initialNavigation: WKNavigation?
    private var completion: CheckedContinuation<[String]?, Never>?
    private var deadline: Task<Void, Never>?
    private var markup = ""

    func capture(_ markup: String) async -> [String]? {
        guard let document = Self.document else { return nil }
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                guard !Task.isCancelled else { return continuation.resume(returning: nil) }
                completion = continuation
                self.markup = markup
                let config = WKWebViewConfiguration()
                config.websiteDataStore = .nonPersistent()
                let web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 600), configuration: config)
                self.web = web
                web.navigationDelegate = self
                deadline = Task { [weak self] in
                    do { try await Task.sleep(for: .seconds(3)) } catch { return }
                    self?.finish(nil)
                }
                initialNavigation = web.loadHTMLString(document, baseURL: nil)
            }
        } onCancel: {
            Task { @MainActor in self.finish(nil) }
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        guard let initialNavigation, navigation === initialNavigation else { return }
        self.initialNavigation = nil
        webView.callAsyncJavaScript(
            "return await window.readCardText(markup, token)",
            arguments: ["markup": markup, "token": UUID().uuidString], in: nil, in: .page
        ) { [weak self] result in
            let text = (try? result.get()) as? String
            self?.finish(text?.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) })
        }
    }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
        guard let frame = action.targetFrame, let url = action.request.url else { return .cancel }
        if frame.isMainFrame, initialNavigation != nil, url.absoluteString == "about:blank" { return .allow }
        if !frame.isMainFrame, ["about:blank", "about:srcdoc"].contains(url.absoluteString) { return .allow }
        return .cancel
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) { finish(nil) }

    private func finish(_ text: [String]?) {
        guard let completion else { return }
        self.completion = nil
        deadline?.cancel()
        web?.navigationDelegate = nil
        web?.stopLoading()
        web = nil
        completion.resume(returning: text)
    }
}
