import Foundation

public enum ModelContextWindow {
    public static let fallbackTokens = 16_384

    public static func knownTokens(baseURL: URL, modelID: String) -> Int? {
        let deepSeekModels = ["deepseek-flash", "deepseek-v4-pro", "deepseek-v4-flash", "deepseek-v4-flash-vision-exp"]
        guard baseURL.host?.lowercased() == "api.deepseek.com", deepSeekModels.contains(modelID) else { return nil }
        return 1_048_576
    }
}
