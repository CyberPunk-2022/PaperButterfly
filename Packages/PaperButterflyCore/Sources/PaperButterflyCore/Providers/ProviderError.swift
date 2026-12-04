import Foundation

public enum ProviderError: Error, Equatable, Sendable {
    case unsupportedProvider(ProviderType)
    case unsupportedContent(String)
    case invalidBaseURL
    case missingCredential
    case invalidResponse
    case emptyResponse
    case contextLimitExceeded
    case requestTooLarge(actualBytes: Int?, limitBytes: Int?, message: String?)
    case transport(String)
    case server(statusCode: Int, message: String?)
    case decoding(String)
}

extension ProviderError: LocalizedError {
    public var errorDescription: String? {
        switch self {
        case let .unsupportedProvider(providerType):
            "暂不支持服务商协议：\(providerType.rawValue)"
        case let .unsupportedContent(message):
            message
        case .invalidBaseURL:
            "Base URL 无效。"
        case .missingCredential:
            "尚未配置 API Key。"
        case .invalidResponse:
            "模型服务返回了无法识别的响应。"
        case .emptyResponse:
            "模型没有返回任何内容，请检查模型名称、权限或服务端日志。"
        case .contextLimitExceeded:
            "本轮消息、引用内容或系统提示超出了上下文预算。请缩短问题、减少引用，或调低最大输出长度后重试。"
        case let .requestTooLarge(actualBytes, limitBytes, message):
            requestTooLargeDescription(actualBytes: actualBytes, limitBytes: limitBytes, message: message)
        case let .transport(message):
            "网络请求失败：\(message)"
        case let .server(statusCode, message):
            message.map { "模型服务返回错误（\(statusCode)）：\($0)" }
                ?? "模型服务返回错误（\(statusCode)）。"
        case let .decoding(message):
            "响应解析失败：\(message)"
        }
    }

    private func requestTooLargeDescription(actualBytes: Int?, limitBytes: Int?, message: String?) -> String {
        var details = [limitBytes == nil ? "服务拒绝了过大的请求（HTTP 413）。" : "请求超出了发送大小上限。"]
        if let actualBytes {
            details.append("请求体为 \(actualBytes) 字节。")
        }
        if let limitBytes {
            details.append("上限为 \(limitBytes) 字节。")
        }
        if let message, !message.isEmpty {
            details.append(message)
        }
        details.append("请减少本轮图片数量或缩短输入后重试。")
        return details.joined()
    }
}
