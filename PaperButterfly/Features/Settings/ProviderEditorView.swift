import SwiftData
import SwiftUI
import PaperButterflyCore

enum ProviderPreset: String, CaseIterable, Identifiable {
    case volcengine, deepseek, zhipu, bailian, qianfan, openai, anthropic, grok, custom

    var id: String { rawValue }

    var name: String {
        switch self {
        case .volcengine: "火山引擎 · 方舟"
        case .deepseek: "DeepSeek"
        case .zhipu: "智谱 GLM"
        case .bailian: "阿里云百炼"
        case .qianfan: "百度智能云 · 千帆"
        case .openai: "OpenAI"
        case .anthropic: "Anthropic"
        case .grok: "Grok"
        case .custom: "自定义"
        }
    }

    var baseURL: String {
        switch self {
        case .volcengine: "https://ark.cn-beijing.volces.com/api/v3"
        case .deepseek: "https://api.deepseek.com"
        case .zhipu: "https://open.bigmodel.cn/api/paas/v4"
        case .bailian: "https://dashscope.aliyuncs.com/compatible-mode/v1"
        case .qianfan: "https://qianfan.baidubce.com/v2"
        case .openai: "https://api.openai.com/v1"
        case .anthropic: "https://api.anthropic.com/v1"
        case .grok: "https://api.grok.com/v1"
        case .custom: ""
        }
    }

    static func matching(_ baseURL: String) -> Self {
        let normalized = baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/")).lowercased()
        if normalized == "https://api.deepseek.com/v1" { return .deepseek }
        if normalized == "https://api.x.ai/v1" { return .grok }
        return allCases.first { $0.baseURL == normalized } ?? .custom
    }
}

struct ProviderLogo: View {
    let preset: ProviderPreset

    var body: some View {
        Group {
            if preset == .custom {
                Image(systemName: "server.rack")
                    .font(.system(size: 18, weight: .medium))
                    .foregroundStyle(.secondary)
            } else {
                Image("provider_\(preset.rawValue)")
                    .resizable()
                    .scaledToFit()
                    .padding(5)
            }
        }
        .frame(width: 30, height: 30)
        .background(.quaternary.opacity(0.5), in: RoundedRectangle(cornerRadius: 8))
        .accessibilityHidden(true)
    }
}

private struct ProviderModelDraft: Identifiable {
    let model: RemoteModel
    let isRemote: Bool
    var supportsVision = false
    var window: String

    var id: String { model.id }
    var contextWindowTokens: Int? { Int32(window.trimmingCharacters(in: .whitespaces)).map(Int.init) }
    var hasValidWindow: Bool { window.isEmpty || (contextWindowTokens ?? 0) > 0 }

    init(_ model: RemoteModel, isRemote: Bool) {
        self.model = model
        self.isRemote = isRemote
        window = model.contextWindowTokens.map(String.init) ?? ""
    }
}

struct ProviderEditorView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext
    @EnvironmentObject private var container: AppContainer

    let provider: ProviderProfileEntity?
    let savedModels: [ModelProfileEntity]

    @State private var name: String
    @State private var baseURL: String
    @State private var providerType: ProviderType
    @State private var apiKey = ""
    @State private var manualModelID = ""
    @State private var drafts: [ProviderModelDraft] = []
    @State private var remoteModels: [RemoteModel] = []
    @State private var status: String?
    @State private var errorMessage: String?
    @State private var testTask: Task<Void, Never>?
    @State private var isSaving = false

    init(provider: ProviderProfileEntity? = nil, savedModels: [ModelProfileEntity] = []) {
        self.provider = provider
        self.savedModels = savedModels
        _name = State(initialValue: provider?.name ?? "")
        _baseURL = State(initialValue: provider?.baseURLString ?? "")
        _providerType = State(initialValue: provider?.providerType ?? .openAICompatible)
    }

    var body: some View {
        NavigationStack {
            Form {
                connectionSection
                modelSection
            }
            .disabled(isSaving)
            .navigationTitle(provider == nil ? "添加服务商" : "编辑服务商")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }.disabled(isSaving)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存", action: save).disabled(!canSave)
                }
            }
            .onChange(of: baseURL) { oldValue, newValue in
                if !Self.sameOrigin(URL(string: oldValue), URL(string: newValue)) { apiKey = "" }
                drafts.removeAll(where: \.isRemote)
                clearRemoteModels()
            }
            .onChange(of: apiKey) { clearRemoteModels() }
            .alert("配置失败", isPresented: Binding(
                get: { errorMessage != nil },
                set: { if !$0 { errorMessage = nil } }
            )) {
                Button("好", role: .cancel) {}
            } message: {
                Text(AppLocalization.text(errorMessage ?? ""))
            }
        }
        .interactiveDismissDisabled(isSaving)
        .onDisappear { clearRemoteModels() }
    }

    private var connectionSection: some View {
        Section("服务商") {
            NavigationLink {
                List(ProviderPreset.allCases) { preset in
                    ProviderPresetRow(preset: preset, selected: self.preset, onSelect: select)
                }
                .navigationTitle("Base URL")
                .navigationBarTitleDisplayMode(.inline)
            } label: {
                HStack {
                    ProviderLogo(preset: preset)
                    Text("Base URL")
                    Spacer()
                    Text(AppLocalization.text(preset.name)).foregroundStyle(.secondary)
                }
            }
            TextField("https://api.example.com/v1", text: $baseURL)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .accessibilityLabel("Base URL 地址")
            if preset == .custom || providerType == .anthropic {
                VStack(alignment: .leading, spacing: 8) {
                    Text("API 格式")
                    Picker("API 格式", selection: Binding(get: { providerType }, set: selectFormat)) {
                        Text("OpenAI").tag(ProviderType.openAICompatible)
                        Text("Anthropic").tag(ProviderType.anthropic)
                    }
                    .pickerStyle(.segmented)
                }
                .padding(.vertical, 4)
            }
            TextField("服务商名称", text: $name)
            SecureField(usesSavedKey ? "留空则保留原 API Key" : "API Key（可选）", text: $apiKey)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
            if provider != nil && !usesSavedKey && url != nil {
                Text("服务地址已更换。请输入新地址的 API Key（如需）。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var modelSection: some View {
        Section("模型配置") {
            Button(action: fetchModels) {
                if testTask != nil {
                    HStack {
                        ProgressView()
                        Text("正在获取模型…")
                    }
                } else {
                    Label("测试连接并获取模型", systemImage: "arrow.down.circle")
                }
            }
            .disabled(!canConnect || testTask != nil)

            if !remoteModels.isEmpty {
                NavigationLink {
                    ProviderModelPicker(
                        models: remoteModels, savedIDs: savedIDs, drafts: $drafts
                    )
                } label: {
                    Label(AppLocalization.text("勾选模型（已选 \(remoteSelectionCount)）", "Select models (\(remoteSelectionCount) selected)"), systemImage: "checklist")
                }
            }
            if let status {
                Text(AppLocalization.text(status)).font(.footnote).foregroundStyle(.secondary)
            }

            ForEach(savedModels) { model in
                VStack(alignment: .leading, spacing: 4) {
                    Label(model.displayName, systemImage: "checkmark.circle.fill")
                    if let window = model.contextWindowTokens {
                        Text("上下文 \(window.formatted()) tokens")
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
            }
            ForEach($drafts) { $draft in
                DisclosureGroup {
                    LabeledContent("上下文窗口（tokens）") {
                        TextField("自动", text: $draft.window)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .accessibilityLabel("上下文窗口 tokens")
                    }
                    if !draft.hasValidWindow {
                        Text("上下文窗口请输入正整数。").font(.footnote).foregroundStyle(.secondary)
                    }
                    Toggle("支持图片理解", isOn: $draft.supportsVision)
                    Button("移除", role: .destructive) { drafts.removeAll { $0.id == draft.id } }
                } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(draft.model.displayName)
                        if let window = draft.contextWindowTokens {
                            Text("上下文 \(window.formatted()) tokens")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            }

            HStack {
                TextField("手动输入模型 ID", text: $manualModelID)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .onSubmit(addManualModel)
                Button("添加", action: addManualModel)
                    .buttonStyle(.borderless)
                    .disabled(!canAddManualModel)
            }
        }
    }

    private var remoteSelectionCount: Int {
        Set(remoteModels.map(\.id)).intersection(drafts.map(\.id)).count
    }
    private var preset: ProviderPreset { .matching(baseURL) }
    private var savedIDs: Set<String> { Set(savedModels.map(\.modelIdentifier)) }
    private var trimmedManualID: String { manualModelID.trimmingCharacters(in: .whitespacesAndNewlines) }
    private var canAddManualModel: Bool {
        !trimmedManualID.isEmpty && !savedIDs.contains(trimmedManualID) && !drafts.contains { $0.id == trimmedManualID }
    }
    private var normalizedBaseURL: String {
        baseURL.trimmingCharacters(in: .whitespacesAndNewlines)
            .trimmingCharacters(in: CharacterSet(charactersIn: "/"))
    }
    private var url: URL? {
        guard let candidate = URL(string: normalizedBaseURL),
              let scheme = candidate.scheme?.lowercased(), ["http", "https"].contains(scheme),
              candidate.host != nil else { return nil }
        return candidate
    }
    private var usesSavedKey: Bool {
        Self.sameOrigin(provider.flatMap { URL(string: $0.baseURLString) }, url)
    }
    private var canConnect: Bool {
        url != nil && !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }
    private var canSave: Bool {
        canConnect && !isSaving && (provider != nil || !drafts.isEmpty) && drafts.allSatisfy(\.hasValidWindow)
    }

    private static func sameOrigin(_ left: URL?, _ right: URL?) -> Bool {
        guard let left, let right, let scheme = left.scheme?.lowercased(),
              let host = left.host?.lowercased(), scheme == right.scheme?.lowercased(),
              host == right.host?.lowercased() else { return false }
        let defaultPort = scheme == "https" ? 443 : 80
        return (left.port ?? defaultPort) == (right.port ?? defaultPort)
    }

    private func select(_ selected: ProviderPreset) {
        guard selected != preset else { return }
        if selected != .custom && (name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || name == preset.name) {
            name = selected.name
        }
        if selected != .custom { selectFormat(.openAICompatible) }
        baseURL = selected.baseURL
    }

    private func selectFormat(_ format: ProviderType) {
        guard format != providerType else { return }
        providerType = format
        drafts.removeAll(where: \.isRemote)
        clearRemoteModels()
        errorMessage = nil
    }

    private func addManualModel() {
        guard canAddManualModel else { return }
        let remote = remoteModels.first { $0.id == trimmedManualID }
        drafts.append(ProviderModelDraft(remote ?? RemoteModel(id: trimmedManualID), isRemote: remote != nil))
        manualModelID = ""
    }

    private func clearRemoteModels() {
        testTask?.cancel()
        testTask = nil
        remoteModels = []
        status = nil
    }

    private func fetchModels() {
        guard let url, testTask == nil else { return }
        let id = provider?.id ?? UUID()
        let type = providerType
        let configuration = ProviderConfiguration(id: id, name: name, providerType: type, baseURL: url)
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let fallback = usesSavedKey
        testTask = Task { @MainActor in
            do {
                let credential: String? = if key.isEmpty && fallback {
                    try await container.credentialStore.apiKey(for: id)
                } else {
                    key
                }
                let provider = try await container.providerRegistry.makeProvider(
                    configuration: configuration, credentialProvider: ConnectionTestCredential(apiKey: credential)
                )
                let models = try await provider.availableModels()
                try Task.checkCancellation()
                remoteModels = models
                status = models.isEmpty ? "服务商返回了空列表，可以手动添加模型。" : AppLocalization.text("已获取 \(models.count) 个模型。", "Fetched \(models.count) models.")
            } catch {
                guard !Task.isCancelled else { return }
                errorMessage = error.localizedDescription
            }
            testTask = nil
        }
    }

    private func save() {
        guard canSave else { return }
        isSaving = true
        testTask?.cancel()
        testTask = nil
        let providerID = provider?.id ?? UUID()
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        let shouldReplaceKey = !key.isEmpty || (provider != nil && !usesSavedKey)
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let address = normalizedBaseURL
        let type = providerType
        let drafts = drafts
        let detectedWindows = Dictionary(uniqueKeysWithValues: remoteModels.compactMap { model in
            model.contextWindowTokens.map { (model.id, $0) }
        })

        Task { @MainActor in
            defer { isSaving = false }
            var restore: [KeychainCredentialStore.Change] = []
            do {
                if shouldReplaceKey {
                    restore = try await container.credentialStore.applyChanges([.init(id: providerID, apiKey: key.isEmpty ? nil : key)])
                }
                let allModels = try modelContext.fetch(FetchDescriptor<ModelProfileEntity>())
                let related = allModels.filter { $0.providerID == providerID }
                let storedIDs = Set(related.map(\.modelIdentifier))
                if let provider {
                    provider.name = name
                    provider.baseURLString = address
                    provider.providerTypeRawValue = type.rawValue
                    provider.updatedAt = Date()
                } else {
                    modelContext.insert(ProviderProfileEntity(id: providerID, name: name, providerType: type, baseURLString: address))
                }
                for model in related where model.contextWindowTokens == nil {
                    if let window = detectedWindows[model.modelIdentifier] {
                        model.contextWindowTokens = window
                    }
                }
                var needsDefault = allModels.isEmpty
                for draft in drafts where !storedIDs.contains(draft.id) {
                    modelContext.insert(ModelProfileEntity(
                        providerID: providerID,
                        displayName: draft.model.displayName,
                        modelIdentifier: draft.id,
                        capabilities: draft.supportsVision ? .multimodal : .textOnly,
                        contextWindowTokens: draft.contextWindowTokens,
                        isDefault: needsDefault
                    ))
                    needsDefault = false
                }
                try modelContext.save()
                dismiss()
            } catch {
                modelContext.rollback()
                errorMessage = error.localizedDescription
                do {
                    _ = try await container.credentialStore.applyChanges(restore)
                } catch {
                    errorMessage = "配置保存失败，恢复 API Key 时也遇到错误。\(error.localizedDescription)"
                }
            }
        }
    }
}

private struct ConnectionTestCredential: ProviderCredentialProviding {
    let apiKey: String?
    func apiKey(for providerID: UUID) async throws -> String? { apiKey }
}

private struct ProviderPresetRow: View {
    @Environment(\.dismiss) private var dismiss
    let preset: ProviderPreset
    let selected: ProviderPreset
    let onSelect: (ProviderPreset) -> Void

    var body: some View {
        Button {
            onSelect(preset)
            dismiss()
        } label: {
            HStack {
                ProviderLogo(preset: preset)
                Text(AppLocalization.text(preset.name))
                Spacer()
                if preset == selected {
                    Image(systemName: "checkmark").foregroundStyle(Color.accentColor)
                }
            }
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(preset == selected ? .isSelected : [])
    }
}

private struct ProviderModelPicker: View {
    let models: [RemoteModel]
    let savedIDs: Set<String>
    @Binding var drafts: [ProviderModelDraft]
    @State private var query = ""

    var body: some View {
        List(filteredModels) { model in
            let index = drafts.firstIndex { $0.id == model.id }
            let isSaved = savedIDs.contains(model.id)
            let isSelected = isSaved || index != nil
            Button {
                if let index {
                    drafts.remove(at: index)
                } else {
                    drafts.append(ProviderModelDraft(model, isRemote: true))
                }
            } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 4) {
                        Text(model.displayName)
                        if model.id != model.displayName {
                            Text(model.id).font(.caption).foregroundStyle(.secondary)
                        }
                        if let window = model.contextWindowTokens {
                            Text("上下文 \(window.formatted()) tokens")
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    Spacer()
                    if isSaved {
                        Text("已添加").font(.caption).foregroundStyle(.secondary)
                    }
                    Image(systemName: isSelected ? "checkmark.square.fill" : "square")
                        .foregroundStyle(isSelected ? Color.accentColor : .secondary)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .disabled(isSaved)
            .accessibilityAddTraits(isSelected ? .isSelected : [])
        }
        .navigationTitle("勾选模型")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $query, prompt: "搜索模型")
    }

    private var filteredModels: [RemoteModel] {
        query.isEmpty ? models : models.filter {
            $0.id.localizedCaseInsensitiveContains(query) || $0.displayName.localizedCaseInsensitiveContains(query)
        }
    }
}
