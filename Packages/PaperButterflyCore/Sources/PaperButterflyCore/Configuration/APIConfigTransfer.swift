import Foundation

public struct APIConfigTransfer: Codable, Sendable, Equatable {
    public static let identifier = "paperbutterfly-api-config"
    public static let chatOnlyVersion = 1
    public static let supportedVersion = 2

    public let format: String
    public let version: Int
    public let exportedAt: Int64?
    public let providers: [Provider]
    public let mediaModels: MediaModels
    public let bocha: Bocha?

    public init(providers: [Provider] = [], mediaModels: MediaModels = MediaModels(),
                bocha: Bocha? = nil,
                exportedAt: Int64 = Int64(Date().timeIntervalSince1970 * 1_000)) {
        format = Self.identifier
        version = mediaModels.entries.isEmpty && bocha == nil ? Self.chatOnlyVersion : Self.supportedVersion
        self.exportedAt = exportedAt
        self.providers = providers
        self.mediaModels = mediaModels
        self.bocha = bocha
    }

    private enum CodingKeys: String, CodingKey { case format, version, exportedAt, providers, mediaModels, bocha }

    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        format = try values.decode(String.self, forKey: .format)
        version = try values.decode(Int.self, forKey: .version)
        exportedAt = try values.decodeIfPresent(Int64.self, forKey: .exportedAt)
        providers = try values.decodeIfPresent([Provider].self, forKey: .providers) ?? []
        mediaModels = try values.decodeIfPresent(MediaModels.self, forKey: .mediaModels) ?? MediaModels()
        bocha = try values.decodeIfPresent(Bocha.self, forKey: .bocha)
    }

    public func encode(to encoder: any Encoder) throws {
        var values = encoder.container(keyedBy: CodingKeys.self)
        try values.encode(format, forKey: .format)
        try values.encode(version, forKey: .version)
        try values.encodeIfPresent(exportedAt, forKey: .exportedAt)
        try values.encode(providers, forKey: .providers)
        if !mediaModels.entries.isEmpty { try values.encode(mediaModels, forKey: .mediaModels) }
        try values.encodeIfPresent(bocha, forKey: .bocha)
    }

    public struct Bocha: Codable, Sendable, Equatable {
        public let apiKey: String

        public init(apiKey: String) {
            self.apiKey = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        }

        public init(from decoder: any Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            self.init(apiKey: try values.decode(String.self, forKey: .apiKey))
        }

        private enum CodingKeys: String, CodingKey { case apiKey }
    }

    public struct Provider: Codable, Sendable, Equatable {
        public let name: String
        private let providerType: String
        public let baseUrl: String
        public let apiKey: String
        public let models: [Model]

        public var type: ProviderType? {
            providerType == "openai_compatible" ? .openAICompatible : ProviderType(rawValue: providerType)
        }

        public init(name: String, type: ProviderType, baseUrl: String, apiKey: String, models: [Model]) {
            self.name = name
            providerType = type == .openAICompatible ? "openai_compatible" : type.rawValue
            self.baseUrl = baseUrl
            self.apiKey = apiKey
            self.models = models
        }

        private enum CodingKeys: String, CodingKey { case name, providerType, baseUrl, apiKey, models }

        public init(from decoder: any Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            name = try values.decode(String.self, forKey: .name)
            providerType = try values.decodeIfPresent(String.self, forKey: .providerType) ?? "openai_compatible"
            baseUrl = try values.decode(String.self, forKey: .baseUrl)
            apiKey = try values.decodeIfPresent(String.self, forKey: .apiKey) ?? ""
            models = try values.decodeIfPresent([Model].self, forKey: .models) ?? []
        }
    }

    public struct Model: Codable, Sendable, Equatable {
        public let modelIdentifier: String
        public let displayName: String
        private let capabilities: Int
        public let isDefault: Bool
        public let temperature: Double?
        public let maximumOutputTokens: Int?
        public let contextWindowTokens: Int?

        // The clipboard uses the Android bitmap, whose first bit denotes text support.
        public var modelCapabilities: ModelCapabilities {
            var result: ModelCapabilities = []
            if capabilities & 2 != 0 { result.insert(.vision) }
            if capabilities & 4 != 0 { result.insert(.streaming) }
            if capabilities & 8 != 0 { result.insert(.tools) }
            return result
        }

        public init(modelIdentifier: String, displayName: String, capabilities: ModelCapabilities, isDefault: Bool,
                    temperature: Double? = nil, maximumOutputTokens: Int? = nil, contextWindowTokens: Int? = nil) {
            self.modelIdentifier = modelIdentifier
            self.displayName = displayName
            var bitmap = 1
            if capabilities.contains(.vision) { bitmap |= 2 }
            if capabilities.contains(.streaming) { bitmap |= 4 }
            if capabilities.contains(.tools) { bitmap |= 8 }
            self.capabilities = bitmap
            self.isDefault = isDefault
            self.temperature = temperature
            self.maximumOutputTokens = maximumOutputTokens
            self.contextWindowTokens = contextWindowTokens
        }

        private enum CodingKeys: String, CodingKey {
            case modelIdentifier, displayName, capabilities, isDefault, temperature, maximumOutputTokens, contextWindowTokens
        }

        public init(from decoder: any Decoder) throws {
            let values = try decoder.container(keyedBy: CodingKeys.self)
            modelIdentifier = try values.decode(String.self, forKey: .modelIdentifier)
            displayName = try values.decode(String.self, forKey: .displayName)
            capabilities = try values.decodeIfPresent(Int.self, forKey: .capabilities) ?? 1
            isDefault = try values.decodeIfPresent(Bool.self, forKey: .isDefault) ?? false
            temperature = try values.decodeIfPresent(Double.self, forKey: .temperature)
            maximumOutputTokens = try values.decodeIfPresent(Int.self, forKey: .maximumOutputTokens)
            contextWindowTokens = try values.decodeIfPresent(Int32.self, forKey: .contextWindowTokens).map(Int.init)
        }
    }

    public struct MediaModels: Codable, Sendable, Equatable {
        public let image: MediaModel?
        public let video: MediaModel?

        public init(image: MediaModel? = nil, video: MediaModel? = nil) {
            self.image = image
            self.video = video
        }

        public var entries: [(kind: CreatedMedia.Kind, model: MediaModel)] {
            var result: [(CreatedMedia.Kind, MediaModel)] = []
            if let image { result.append((.image, image)) }
            if let video { result.append((.video, video)) }
            return result
        }
    }

    public struct MediaModel: Codable, Sendable, Equatable {
        public let baseUrl: String
        public let modelIdentifier: String
        public let apiKey: String?
        private let apiFormat: String?

        public var settings: MediaModelSettings {
            MediaModelSettings(baseURL: baseUrl.trimmingCharacters(in: .whitespacesAndNewlines),
                               model: modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines))
        }

        public var imageFormat: MediaModelSettings.ImageFormat? {
            switch apiFormat {
            case nil, "ark": .ark
            case "openai_compatible": .openAICompatible
            default: nil
            }
        }

        public init(baseUrl: String, modelIdentifier: String, apiKey: String? = nil,
                    imageFormat: MediaModelSettings.ImageFormat = .ark) {
            self.baseUrl = baseUrl
            self.modelIdentifier = modelIdentifier
            self.apiKey = apiKey
            apiFormat = imageFormat == .ark ? nil : "openai_compatible"
        }
    }

    public struct Failure: LocalizedError, Sendable {
        public let message: String
        public var errorDescription: String? { AppLocalization.text(message) }
        public init(_ message: String) { self.message = message }
    }

    public static func mediaLabel(_ kind: CreatedMedia.Kind) -> String {
        AppLocalization.text(kind == .image ? "生图模型" : "视频模型")
    }

    public func clipboardText() throws -> String {
        try validate()
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes]
        return String(decoding: try encoder.encode(self), as: UTF8.self)
    }

    public static func parse(_ text: String) throws -> Self {
        let input = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !input.isEmpty else { throw Failure("剪贴板内容为空，请先复制导出的配置。") }
        guard let payload = try? JSONDecoder().decode(Self.self, from: Data(input.utf8)) else {
            throw Failure("不是有效的纸蝴蝶配置（JSON 解析失败）。")
        }
        try payload.validate()
        return payload
    }

    private func validate() throws {
        guard format == Self.identifier else { throw Failure("不是有效的纸蝴蝶配置（format 标识不匹配）。") }
        guard version <= Self.supportedVersion else { throw Failure(AppLocalization.text("配置版本过新（v\(version)），请升级应用后再导入。", "Config version v\(version) is newer than this app supports. Update the app and try again.")) }
        let media = mediaModels.entries
        guard version >= Self.chatOnlyVersion, version != Self.chatOnlyVersion || (media.isEmpty && bocha == nil) else {
            throw Failure("配置内容与版本不匹配。")
        }
        if let bocha, bocha.apiKey.isEmpty { throw Failure("博查 API Key 不能为空。") }
        guard !providers.isEmpty || !media.isEmpty || bocha != nil else { throw Failure("配置中没有服务商、创作模型或博查设置。") }
        for (kind, item) in media {
            let label = Self.mediaLabel(kind)
            guard !item.settings.model.isEmpty else { throw Failure(AppLocalization.text("\(label)缺少模型 ID。", "\(label) is missing a model ID.")) }
            guard item.settings.endpoint != nil else { throw Failure(AppLocalization.text("\(label)的 Base URL 必须是有效的 HTTPS 地址。", "\(label) must have a valid HTTPS Base URL.")) }
            guard let format = item.imageFormat, kind != .video || format == .ark else {
                throw Failure(AppLocalization.text("\(label)的接口格式不受支持。", "The API format for \(label) is not supported."))
            }
        }
        for (index, provider) in providers.enumerated() {
            let name = provider.name.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !name.isEmpty else { throw Failure(AppLocalization.text("第 \(index + 1) 个服务商缺少名称。", "Provider \(index + 1) has no name.")) }
            guard provider.type != nil else { throw Failure(AppLocalization.text("服务商「\(name)」的类型不受支持。", "The provider type for \(name) is not supported.")) }
            let url = URLComponents(string: provider.baseUrl.trimmingCharacters(in: .whitespacesAndNewlines))
            guard let scheme = url?.scheme?.lowercased(), ["http", "https"].contains(scheme), url?.host?.isEmpty == false else {
                throw Failure(AppLocalization.text("服务商「\(name)」的 Base URL 无效（需为 HTTP 或 HTTPS 地址）。", "The Base URL for \(name) must use HTTP or HTTPS."))
            }
            for (modelIndex, model) in provider.models.enumerated() {
                guard !model.modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
                    throw Failure(AppLocalization.text("服务商「\(name)」的第 \(modelIndex + 1) 个模型缺少模型 ID。", "Model \(modelIndex + 1) for \(name) has no model ID."))
                }
                if let window = model.contextWindowTokens, window <= 0 || window > Int32.max {
                    throw Failure(AppLocalization.text("模型「\(model.modelIdentifier)」的上下文窗口必须是正整数。", "The context window for \(model.modelIdentifier) must be a positive integer."))
                }
            }
        }
    }
}
