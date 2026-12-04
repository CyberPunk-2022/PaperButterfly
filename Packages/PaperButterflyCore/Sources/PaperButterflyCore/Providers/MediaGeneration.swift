import Foundation

public struct MediaModelSettings: Equatable, Sendable {
    public enum ImageFormat: String, CaseIterable, Sendable {
        case ark, openAICompatible
    }

    public static let arkBaseURL = "https://ark.cn-beijing.volces.com/api/v3"
    public static let imageCredentialID = UUID(uuidString: "00000000-0000-4000-8000-000000004A11")!
    public static let videoCredentialID = UUID(uuidString: "00000000-0000-4000-8000-000000004A12")!
    public static let defaultImageModel = "doubao-seedream-5-5-261028"
    public static let defaultVideoModel = "doubao-seedance-2-5-260628"

    public var baseURL: String
    public var model: String

    public init(baseURL: String, model: String) {
        self.baseURL = baseURL
        self.model = model
    }

    public var endpoint: URL? {
        guard let parts = URLComponents(string: baseURL.trimmingCharacters(in: .whitespacesAndNewlines)),
              parts.scheme?.lowercased() == "https", let host = parts.host, !host.isEmpty,
              parts.user == nil, parts.password == nil, parts.query == nil, parts.fragment == nil else { return nil }
        return parts.url
    }
}

public struct CreatedMedia: Codable, Equatable, Sendable, Identifiable {
    public enum Kind: String, Codable, Sendable { case image, video }
    public let id: UUID
    public let kind: Kind
    public let remoteURL: URL?

    public init(kind: Kind, remoteURL: URL?) {
        id = UUID()
        self.kind = kind
        self.remoteURL = remoteURL
    }
}

public struct SubmittedVideoTask: Codable, Equatable, Sendable {
    public let id: String
    public let endpoint: URL

    public init(id: String, endpoint: URL) {
        self.id = id
        self.endpoint = endpoint
    }
}

public struct MediaGenerationClient: Sendable {
    public struct Failure: LocalizedError, Sendable {
        public let message: String
        public var errorDescription: String? { message }
        public init(_ message: String) { self.message = message }
    }

    public enum ImageResult: Sendable {
        case link(URL)
        case bytes(Data)
    }

    public enum VideoReference: Sendable {
        case image(String), video(String), audio(String)
    }

    public enum VideoState: Sendable {
        case queued, running, succeeded(URL), failed(String)
    }

    private let endpoint: URL
    private let model: String
    private let key: String
    private let session: URLSession

    public init(settings: MediaModelSettings, apiKey: String, session: URLSession? = nil) throws {
        guard let endpoint = settings.endpoint else { throw Failure("创作服务的 Base URL 必须是有效的 HTTPS 地址。") }
        let model = settings.model.trimmingCharacters(in: .whitespacesAndNewlines)
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !model.isEmpty, !key.isEmpty else { throw Failure("请先在设置中填写创作模型 ID 和 API Key。") }
        self.endpoint = endpoint
        self.model = model
        self.key = key
        self.session = session ?? Self.apiSession
    }

    public func image(prompt: String, references: [String], format: MediaModelSettings.ImageFormat, transparent: Bool) async throws -> ImageResult {
        var body: [String: Any] = ["model": model, "prompt": prompt]
        switch format {
        case .ark:
            body["size"] = "2K"
            body["response_format"] = "url"
            body["output_format"] = "png"
            body["stream"] = false
            body["watermark"] = true
            if transparent { body["background"] = "transparent" }
            if references.count == 1 { body["image"] = references[0] }
            if references.count > 1 { body["image"] = references }
        case .openAICompatible:
            guard references.isEmpty else { throw Failure("当前生图接口仅支持文字输入，请在设置中选择支持参考图的接口。") }
            body["size"] = "1024x1024"
        }
        let payload = try await request("images/generations", body: body)
        let item = (payload["data"] as? [[String: Any]])?.first
        if let url = Self.resultURL(item?["url"]) { return .link(url) }
        if let encoded = item?["b64_json"] as? String, !encoded.isEmpty, let bytes = Data(base64Encoded: encoded), !bytes.isEmpty {
            return .bytes(bytes)
        }
        throw Failure(errorMessage(item ?? payload, fallback: "生图服务没有返回可用图片。"))
    }

    public func submitVideo(prompt: String, references: [VideoReference], ratio: String, duration: Int, generateAudio: Bool) async throws -> SubmittedVideoTask {
        var content: [[String: Any]] = [["type": "text", "text": prompt]]
        content += references.map { reference in
            switch reference {
            case .image(let value): ["type": "image_url", "image_url": ["url": value], "role": "reference_image"]
            case .video(let value): ["type": "video_url", "video_url": ["url": value], "role": "reference_video"]
            case .audio(let value): ["type": "audio_url", "audio_url": ["url": value], "role": "reference_audio"]
            }
        }
        let payload = try await request("contents/generations/tasks", body: [
            "model": model, "content": content, "generate_audio": generateAudio, "ratio": ratio,
            "duration": duration, "watermark": false
        ])
        guard let id = payload["id"] as? String, Self.validTaskID(id) else { throw Failure("视频服务没有返回有效的任务 ID。") }
        return SubmittedVideoTask(id: id, endpoint: endpoint)
    }

    public func videoState(_ task: SubmittedVideoTask) async throws -> VideoState {
        guard task.endpoint == endpoint, Self.validTaskID(task.id) else { throw Failure("请恢复提交任务时的视频 Base URL，再查询视频结果。") }
        let payload = try await request("contents/generations/tasks/\(task.id)")
        switch payload["status"] as? String {
        case "queued": return .queued
        case "running": return .running
        case "succeeded":
            guard let url = Self.resultURL((payload["content"] as? [String: Any])?["video_url"]) else {
                return .failed("任务已完成，但服务没有返回视频地址。")
            }
            return .succeeded(url)
        case "failed", "expired", "cancelled", "canceled": return .failed(errorMessage(payload, fallback: "视频任务失败、已取消或已过期。"))
        default: throw Failure("视频服务返回了未知的任务状态。")
        }
    }

    private func request(_ path: String, body: [String: Any]? = nil) async throws -> [String: Any] {
        let url = path.split(separator: "/").reduce(endpoint) { $0.appendingPathComponent(String($1)) }
        var request = URLRequest(url: url, timeoutInterval: 180)
        request.setValue("Bearer \(key)", forHTTPHeaderField: "Authorization")
        if let body {
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else { throw Failure("创作服务响应无效。") }
        let payload = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        guard (200..<300).contains(http.statusCode) else {
            throw Failure(errorMessage(payload ?? [:], fallback: "创作服务请求失败（HTTP \(http.statusCode)）。"))
        }
        guard let payload else { throw Failure("创作服务响应格式无效。") }
        return payload
    }

    private func errorMessage(_ payload: [String: Any], fallback: String) -> String {
        let error = payload["error"] as? [String: Any]
        guard let message = error?["message"] as? String, !message.isEmpty else { return fallback }
        return String(message.replacingOccurrences(of: key, with: "[已隐藏]").prefix(240))
    }

    private static func validTaskID(_ id: String) -> Bool {
        id.range(of: #"^[A-Za-z0-9_-]{1,128}$"#, options: .regularExpression) != nil
    }

    private static func resultURL(_ value: Any?) -> URL? {
        (value as? String).flatMap(ChatWebImage.secureURL)
    }

    private static let apiSession = URLSession(configuration: .ephemeral, delegate: MediaAPIRedirectDelegate(), delegateQueue: nil)
}

private final class MediaAPIRedirectDelegate: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}
