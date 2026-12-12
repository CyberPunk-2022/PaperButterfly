import CoreFoundation
import Foundation
import libxml2

public struct WebPageFetchResult: Sendable, Codable {
    public struct Selection: Sendable, Codable {
        let included: Int
        let total: Int

        var note: String { "本轮从全文选入 \(included) / \(total) 段。" }
    }

    public enum Outcome: Sendable, Codable {
        case read(text: String, selection: Selection?)
        case failed(String)
    }

    public let requestedURL: URL
    public let url: URL
    public let title: String?
    public let outcome: Outcome
    public internal(set) var images: [ChatWebImage] = []
    public internal(set) var leadImageURL: URL?
    var documentText: String? = nil
    var sameHostRedirectsOnly = false

    func modelEvidence(textLimit: Int? = nil) -> [String: String] {
        var fields = ["url": url.absoluteString]
        if requestedURL != url { fields["requested_url"] = requestedURL.absoluteString }
        fields["title"] = title
        switch outcome {
        case let .read(text, selection):
            let excerpt = textLimit.map { WebResearchSession.bounded(text, bytes: $0) } ?? text
            fields["status"] = excerpt == text ? (selection?.note ?? "已提供全文") : "已提供部分正文，可在页内继续查找。"
            fields["text"] = excerpt
        case let .failed(reason):
            fields["status"] = "读取失败"
            fields["error"] = reason
        }
        return fields
    }
}

public struct WebPageReader: Sendable {
    private static let maxBodyBytes = 1_048_576
    private static let linkPattern = try! NSRegularExpression(pattern: #"https?://[^\s<>\x22`\[\]，。！？；、（）【】《》“”‘’]+"#, options: .caseInsensitive)
    private let session: URLSession

    public init() {
        let config = URLSessionConfiguration.ephemeral
        config.httpShouldSetCookies = false
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.urlCache = nil
        config.timeoutIntervalForRequest = 8
        config.timeoutIntervalForResource = 12
        session = URLSession(configuration: config)
    }

    init(session: URLSession) { self.session = session }

    public static func links(in message: String, limit: Int = 3) -> [URL] {
        guard limit > 0 else { return [] }
        var urls: [URL] = []
        linkPattern.enumerateMatches(in: message, range: NSRange(message.startIndex..., in: message)) { match, _, stop in
            guard let match, let range = Range(match.range, in: message) else { return }
            var link = message[range]
            let openParentheses = link.count { $0 == "(" }
            var closeParentheses = link.count { $0 == ")" }
            while let last = link.last {
                if ".,;!?".contains(last) {
                    link.removeLast()
                } else if last == ")", closeParentheses > openParentheses {
                    link.removeLast()
                    closeParentheses -= 1
                } else {
                    break
                }
            }
            guard link.utf8.count <= 2_048, var parts = URLComponents(string: String(link)) else { return }
            parts.fragment = nil
            guard let url = parts.url, isWebURL(url), !urls.contains(url) else { return }
            urls.append(url)
            if urls.count == limit { stop.pointee = true }
        }
        return urls
    }

    public func fetch(_ requestedURL: URL, question: String = "", pageCount: Int = 1, sameHostRedirectsOnly: Bool = false) async throws -> WebPageFetchResult {
        var url = requestedURL
        do {
            guard Self.isWebURL(url) else { throw ReadError("链接格式不受支持。") }
            var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
            request.setValue("text/html, application/xhtml+xml, text/plain;q=0.9", forHTTPHeaderField: "Accept")
            let (bytes, rawResponse) = try await session.bytes(for: request, delegate: WebPageRedirects(allowedHost: sameHostRedirectsOnly ? url.host?.lowercased() : nil))
            guard let response = rawResponse as? HTTPURLResponse else { throw ReadError("网页返回了无法识别的响应。") }
            url = response.url ?? url
            guard (200..<300).contains(response.statusCode) else { throw ReadError("网页返回 HTTP \(response.statusCode)。") }
            let mimeType = response.mimeType?.lowercased()
            guard mimeType == nil || ["text/html", "application/xhtml+xml", "text/plain"].contains(mimeType) else {
                throw ReadError("网页返回的内容类型不受支持。")
            }
            guard response.expectedContentLength <= Self.maxBodyBytes else { throw ReadError("网页超过 1 MB，无法读取。") }
            var data = Data()
            for try await byte in bytes {
                guard data.count < Self.maxBodyBytes else { throw ReadError("网页超过 1 MB，无法读取。") }
                data.append(byte)
            }
            try Task.checkCancellation()
            let parsed = Self.extract(data, mimeType: mimeType, charset: response.textEncodingName, pageURL: url)
            guard !parsed.text.isEmpty else { throw ReadError("未提取到可读的网页正文。") }
            let prompt = Self.linkPattern.stringByReplacingMatches(in: question, range: NSRange(question.startIndex..., in: question), withTemplate: " ")
            let excerpt = WebPageExcerpt.make(from: parsed.text, question: prompt, pageCount: pageCount)
            return WebPageFetchResult(requestedURL: requestedURL, url: url, title: parsed.title,
                                      outcome: .read(text: excerpt.text, selection: excerpt.selection), images: parsed.images,
                                      leadImageURL: parsed.leadImageURL,
                                      documentText: parsed.text, sameHostRedirectsOnly: sameHostRedirectsOnly)
        } catch {
            try Task.checkCancellation()
            if error is CancellationError { throw error }
            let failure: String
            switch error {
            case let error as ReadError: failure = error.message
            case let error as URLError where error.code == .timedOut: failure = "读取网页超时。"
            default: failure = "无法连接网页。"
            }
            return WebPageFetchResult(requestedURL: requestedURL, url: url, title: nil, outcome: .failed(failure), sameHostRedirectsOnly: sameHostRedirectsOnly)
        }
    }

    fileprivate static func isWebURL(_ url: URL) -> Bool {
        ["http", "https"].contains(url.scheme?.lowercased() ?? "") && url.host?.isEmpty == false && url.user == nil && url.password == nil
    }

    private static func extract(_ data: Data, mimeType: String?, charset: String?, pageURL: URL)
        -> (title: String?, text: String, images: [ChatWebImage], leadImageURL: URL?) {
        if mimeType == "text/plain" {
            let encoding = charset.flatMap { name -> String.Encoding? in
                let encoding = CFStringConvertIANACharSetNameToEncoding(name as CFString)
                guard encoding != kCFStringEncodingInvalidId else { return nil }
                return String.Encoding(rawValue: CFStringConvertEncodingToNSStringEncoding(encoding))
            }
            let text = String(data: data, encoding: encoding ?? .utf8) ?? String(decoding: data, as: UTF8.self)
            return (nil, text.trimmingCharacters(in: .whitespacesAndNewlines), [], nil)
        }

        let encoding = charset ?? (String(data: data, encoding: .utf8) != nil ? "UTF-8" : nil)
        let options = HTML_PARSE_NONET.rawValue | HTML_PARSE_NOERROR.rawValue | HTML_PARSE_NOWARNING.rawValue
        let document = data.withUnsafeBytes { buffer in
            htmlReadMemory(buffer.baseAddress?.assumingMemoryBound(to: CChar.self), Int32(buffer.count), nil, encoding, Int32(options))
        }
        guard let document else { return (nil, "", [], nil) }
        defer { xmlFreeDoc(document) }
        guard let root = xmlDocGetRootElement(document) else { return (nil, "", [], nil) }
        let title = firstElement(in: root, names: ["title"]).map { extractText(from: $0) }
        let body = firstElement(in: root, names: ["body"]) ?? root
        let candidates = [firstElement(in: body, names: ["main"]), firstElement(in: body, names: ["article"]), body]
        let content = candidates.compactMap { $0 }.lazy.map { ($0, extractText(from: $0)) }.first { !$0.1.isEmpty }
        guard let (node, text) = content else { return (nil, "", [], nil) }
        let images = extractImages(from: node, pageURL: pageURL)
        return (title.flatMap { $0.isEmpty ? nil : utf8Prefix($0, maxBytes: 320) },
                text, images, declaredLeadImage(in: root, images: images, pageURL: pageURL))
    }

    private static let excluded: Set<String> = ["script", "style", "head", "nav", "header", "footer", "aside", "form", "noscript", "template", "svg", "iframe"]
    private static let blocks: Set<String> = ["address", "article", "blockquote", "br", "dd", "div", "dl", "dt", "figcaption", "h1", "h2", "h3", "h4", "h5", "h6", "li", "main", "p", "pre", "section", "table", "td", "th", "tr"]

    private typealias Node = UnsafeMutablePointer<xmlNode>

    private static func attribute(_ name: String, on node: Node) -> String? {
        guard let property = xmlHasProp(node, name) else { return nil }
        var text = ""
        var child = property.pointee.children
        while let value = child {
            if let content = value.pointee.content { text += String(cString: content) }
            child = value.pointee.next
        }
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func declaredLeadImage(in root: Node, images: [ChatWebImage], pageURL: URL) -> URL? {
        guard !images.isEmpty, let head = firstElement(in: root, names: ["head"]) else { return nil }
        var child = head.pointee.children
        while let node = child {
            child = node.pointee.next
            guard node.pointee.type == XML_ELEMENT_NODE, node.pointee.name.map({ String(cString: $0) }) == "meta",
                  attribute("property", on: node)?.lowercased() == "og:image",
                  let value = attribute("content", on: node), let target = URL(string: value, relativeTo: pageURL)?.absoluteURL,
                  let secure = ChatWebImage.secureURL(target.absoluteString) else { continue }
            // Resizing suffixes keep the same asset path before the transformation.
            let path = secure.path.split(separator: "!", maxSplits: 1).first
            if let image = images.first(where: {
                $0.url.host?.lowercased() == secure.host?.lowercased()
                    && $0.url.path.split(separator: "!", maxSplits: 1).first == path
            }) { return image.url }
        }
        return nil
    }

    private static func extractImages(from root: Node, pageURL: URL) -> [ChatWebImage] {
        var images: [ChatWebImage] = []
        var seen = Set<URL>()
        func visit(_ node: Node, figure: Node?) {
            guard images.count < 12, node.pointee.type == XML_ELEMENT_NODE,
                  let name = node.pointee.name.map({ String(cString: $0) }),
                  !excluded.contains(name), xmlHasProp(node, "hidden") == nil else { return }
            let figure = name == "figure" ? node : figure
            if name == "img" {
                let dimensions = ["width", "height"].compactMap { attribute($0, on: node).flatMap(Int.init) }
                guard dimensions.allSatisfy({ $0 >= 80 }) else { return }
                let caption = figure.flatMap { firstElement(in: $0, names: ["figcaption"]) }.map { extractText(from: $0) }
                let label = attribute("alt", on: node) ?? attribute("title", on: node) ?? caption
                let raw = [attribute("data-src", on: node), attribute("src", on: node)].compactMap { $0 }
                for address in raw {
                    guard let url = URL(string: address, relativeTo: pageURL)?.absoluteURL,
                          url.pathExtension.lowercased() != "svg",
                          let image = ChatWebImage(url: url.absoluteString, sourceURL: pageURL.absoluteString,
                                                     title: label.map { utf8Prefix($0, maxBytes: 128) }),
                          seen.insert(image.url).inserted else { continue }
                    images.append(image)
                    break
                }
                return
            }
            var child = node.pointee.children
            while let current = child {
                visit(current, figure: figure)
                child = current.pointee.next
            }
        }
        visit(root, figure: nil)
        return images
    }

    private static func firstElement(in node: Node, names: Set<String>) -> Node? {
        if let name = node.pointee.name.map({ String(cString: $0) }) {
            if names.contains(name) { return node }
            if excluded.contains(name), name != "head" { return nil }
        }
        var child = node.pointee.children
        while let current = child {
            if let found = firstElement(in: current, names: names) { return found }
            child = current.pointee.next
        }
        return nil
    }

    private static func extractText(from node: Node) -> String {
        var text = ""
        func append(_ node: Node) {
            if node.pointee.type == XML_TEXT_NODE || node.pointee.type == XML_CDATA_SECTION_NODE {
                if let content = node.pointee.content {
                    text += String(cString: content).map { $0.isWhitespace ? " " : String($0) }.joined()
                }
                return
            }
            guard node.pointee.type == XML_ELEMENT_NODE, let name = node.pointee.name.map({ String(cString: $0) }),
                  !excluded.contains(name), xmlHasProp(node, "hidden") == nil else { return }
            let block = blocks.contains(name)
            if block { text += "\n" }
            var child = node.pointee.children
            while let current = child {
                append(current)
                child = current.pointee.next
            }
            if block { text += "\n" }
        }
        append(node)
        return text.split(separator: "\n").compactMap { line in
            let normalized = line.split(separator: " ").joined(separator: " ")
            return normalized.isEmpty ? nil : normalized
        }.joined(separator: "\n")
    }

    private static func utf8Prefix(_ text: String, maxBytes: Int) -> String {
        var bytes = 0
        return String(text.prefix { character in
            bytes += String(character).utf8.count
            return bytes <= maxBytes
        })
    }

    private struct ReadError: Error {
        let message: String

        init(_ message: String) { self.message = message }
    }
}

private final class WebPageRedirects: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var redirectCount = 0
    private let allowedHost: String?

    init(allowedHost: String?) { self.allowedHost = allowedHost }

    func urlSession(
        _ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest
    ) async -> URLRequest? {
        guard let url = request.url, WebPageReader.isWebURL(url), url.absoluteString.utf8.count <= 2_048 else { return nil }
        if let allowedHost, url.host?.lowercased() != allowedHost { return nil }
        return lock.withLock {
            redirectCount += 1
            return redirectCount <= 5 ? request : nil
        }
    }

    func urlSession(
        _ session: URLSession, task: URLSessionTask, didReceive challenge: URLAuthenticationChallenge
    ) async -> (URLSession.AuthChallengeDisposition, URLCredential?) {
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust {
            return (.performDefaultHandling, nil)
        }
        return (.rejectProtectionSpace, nil)
    }
}
