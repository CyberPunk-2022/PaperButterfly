import SwiftUI
import SwiftData
import UIKit
import PaperButterflyCore

struct SettingsView: View {
    @Environment(\.modelContext) private var modelContext
    @EnvironmentObject private var container: AppContainer
    @Query(sort: \ProviderProfileEntity.updatedAt, order: .reverse)
    private var providers: [ProviderProfileEntity]
    @Query(sort: \ModelProfileEntity.updatedAt, order: .reverse)
    private var models: [ModelProfileEntity]

    @AppStorage(GenerativeUIPreferences.enabled) private var generativeUIEnabled = false
    @AppStorage(AppLanguage.preferenceKey) private var language = AppLanguage.chinese
    @State private var isPresentingEditor = false
    @State private var selectedProvider: ProviderProfileEntity?
    @State private var errorMessage: String?
    @State private var transferNotice: String?
    @State private var importPreview: ConfigImportPreview?
    @State private var isTransferring = false
    @State private var bochaKey = ""
    @State private var hasBochaKey = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Picker("语言", selection: $language) {
                        ForEach(AppLanguage.allCases) { option in
                            Text(option.displayName).tag(option)
                        }
                    }
                    .accessibilityIdentifier("settings.language")
                }
                Section("服务商与模型") {
                    if providers.isEmpty {
                        ContentUnavailableView(
                            "尚未配置模型",
                            systemImage: "server.rack",
                            description: Text("添加服务商后先测试连接，再选择模型。")
                        )
                    } else {
                        ForEach(providers) { provider in
                            Button {
                                selectedProvider = provider
                            } label: {
                                ProviderSummaryRow(
                                    provider: provider,
                                    models: models.filter { $0.providerID == provider.id }
                                )
                            }
                            .buttonStyle(.plain)
                        }
                        .onDelete(perform: deleteProviders)
                    }
                }

                Section {
                    SecureField(hasBochaKey ? "博查 API Key 已配置" : "博查 API Key（可选）", text: $bochaKey)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    if !bochaKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Button("保存博查 API Key") { saveBochaKey() }
                    }
                    if hasBochaKey {
                        Button("移除博查 API Key", role: .destructive) { saveBochaKey(remove: true) }
                    }
                } header: {
                    Text("多步查证")
                } footer: {
                    Text("优先使用模型的原生联网搜索。配置博查后，其他支持工具调用的模型也可以按需搜索。")
                }

                Section("图片") {
                    NavigationLink("模型管理") {
                        ModelManagementView()
                            .environmentObject(container)
                    }
                    Text("为模型标记“支持图片”后，可在每个对话的右上角选择视觉辅助模型。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("创作模型") {
                    NavigationLink("配置生图模型") { MediaModelEditor(kind: .image) }
                    NavigationLink("配置视频模型") { MediaModelEditor(kind: .video) }
                }

                Section {
                    Toggle("生成式界面", isOn: $generativeUIEnabled)
                        .accessibilityIdentifier("settings.generative-ui")
                } header: {
                    Text("实验功能")
                } footer: {
                    Text("在普通对话中用原生卡片展示对比、图表和可调参数。")
                }

                Section("说明") {
                    Text("可为同一个服务商保存多个模型；对话中可随时切换主模型，历史消息保留原模型标识。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .disabled(isTransferring)
            .navigationTitle("设置")
            .task {
                hasBochaKey = (try? await container.credentialStore.apiKey(for: WebResearchOptions.bochaCredentialID))?.isEmpty == false
            }
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        Button("导出配置到剪贴板", systemImage: "document.on.document", action: exportConfig)
                        Button("从剪贴板导入配置", systemImage: "document.on.clipboard", action: previewConfigImport)
                    } label: {
                        Label("更多操作", systemImage: "ellipsis")
                    }
                    .disabled(isTransferring)
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("添加服务商", systemImage: "plus") {
                        isPresentingEditor = true
                    }
                    .disabled(isTransferring)
                }
            }
            .sheet(isPresented: $isPresentingEditor) {
                ProviderEditorView()
                    .environmentObject(container)
            }
            .sheet(item: $selectedProvider) { provider in
                ProviderEditorView(provider: provider, savedModels: models.filter { $0.providerID == provider.id })
                    .environmentObject(container)
            }
            .sheet(item: $importPreview) { preview in
                ConfigImportSheet(preview: preview) {
                    importPreview = nil
                    applyConfigImport(preview.payload)
                }
            }
            .alert(
                errorMessage == nil ? "API 配置" : "操作失败",
                isPresented: Binding(
                    get: { errorMessage != nil || transferNotice != nil },
                    set: {
                        if !$0 {
                            errorMessage = nil
                            transferNotice = nil
                        }
                    }
                )
            ) {
                Button("好", role: .cancel) {}
            } message: {
                Text(AppLocalization.text(errorMessage ?? transferNotice ?? ""))
            }
        }
    }

    private var configStore: SettingsConfigStore {
        SettingsConfigStore(modelContext: modelContext, credentialStore: container.credentialStore)
    }

    private func exportConfig() {
        isTransferring = true
        Task {
            defer { isTransferring = false }
            do {
                UIPasteboard.general.string = try await configStore.exportConfig()
                transferNotice = "配置已复制到剪贴板，已保存的 API Key 会以明文导出。"
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func previewConfigImport() {
        do {
            let payload = try APIConfigTransfer.parse(UIPasteboard.general.string ?? "")
            importPreview = ConfigImportPreview(payload: payload, existingProviders: Set(providers.map(\.name)), hasBochaKey: hasBochaKey)
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    private func applyConfigImport(_ payload: APIConfigTransfer) {
        isTransferring = true
        Task {
            defer { isTransferring = false }
            do {
                try await configStore.importConfig(payload)
                if payload.bocha != nil {
                    hasBochaKey = true
                    bochaKey = ""
                }
                transferNotice = "配置已导入。"
            } catch {
                errorMessage = AppLocalization.text("导入失败。\(error.localizedDescription)", "Import failed. \(error.localizedDescription)")
            }
        }
    }

    private func saveBochaKey(remove: Bool = false) {
        let key = bochaKey.trimmingCharacters(in: .whitespacesAndNewlines)
        Task {
            do {
                if remove {
                    try await container.credentialStore.deleteAPIKey(for: WebResearchOptions.bochaCredentialID)
                } else {
                    try await container.credentialStore.save(apiKey: key, for: WebResearchOptions.bochaCredentialID)
                }
                hasBochaKey = !remove
                bochaKey = ""
            } catch {
                errorMessage = error.localizedDescription
            }
        }
    }

    private func deleteProviders(at offsets: IndexSet) {
        for index in offsets {
            let provider = providers[index]
            let relatedModels = models.filter { $0.providerID == provider.id }
            relatedModels.forEach(modelContext.delete)
            modelContext.delete(provider)

            Task { @MainActor in
                do {
                    try await container.credentialStore.deleteAPIKey(for: provider.id)
                } catch {
                    errorMessage = error.localizedDescription
                }
            }
        }

        do {
            try modelContext.save()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private struct ConfigImportPreview: Identifiable {
    let id = UUID()
    let payload: APIConfigTransfer
    let existingProviders: Set<String>
    let hasBochaKey: Bool
}

private struct ConfigImportSheet: View {
    @Environment(\.dismiss) private var dismiss
    let preview: ConfigImportPreview
    let onImport: () -> Void

    var body: some View {
        NavigationStack {
            List {
                if !preview.payload.providers.isEmpty {
                    Section("服务商与模型") {
                        ForEach(preview.payload.providers.indices, id: \.self) { index in
                            let provider = preview.payload.providers[index]
                            let name = provider.name.trimmingCharacters(in: .whitespacesAndNewlines)
                            VStack(alignment: .leading, spacing: 6) {
                                Text(preview.existingProviders.contains(name) ? AppLocalization.text("更新 \(name)", "Update \(name)") : AppLocalization.text("新增 \(name)", "Add \(name)"))
                                Text(provider.baseUrl)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                if !provider.models.isEmpty {
                                    Text(provider.models.map(\.modelIdentifier).joined(separator: "、"))
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
                let media = preview.payload.mediaModels.entries
                if !media.isEmpty {
                    Section("创作模型") {
                        ForEach(media, id: \.kind) { entry in
                            VStack(alignment: .leading, spacing: 6) {
                                Text("\(APIConfigTransfer.mediaLabel(entry.kind)) · \(entry.model.modelIdentifier)")
                                Text(entry.model.baseUrl)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                if preview.payload.bocha != nil {
                    Section("联网搜索") {
                        Text(preview.hasBochaKey ? "更新博查 API Key" : "导入博查 API Key")
                    }
                }
                Section {
                    Text("配置中的 API Key 会写入本机钥匙串。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("导入 API 配置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("确认导入", action: onImport) }
            }
        }
    }
}

private struct MediaModelEditor: View {
    @EnvironmentObject private var container: AppContainer
    @Environment(\.dismiss) private var dismiss
    let kind: CreatedMedia.Kind
    @State private var baseURL = ""
    @State private var model = ""
    @State private var apiKey = ""
    @State private var format = MediaModelSettings.ImageFormat.ark
    @State private var hasKey = false
    @State private var saving = false
    @State private var error: String?

    private var title: String { AppLocalization.text(kind == .image ? "生图模型" : "视频模型") }
    private var example: String { kind == .image ? MediaModelSettings.defaultImageModel : MediaModelSettings.defaultVideoModel }

    var body: some View {
        Form {
            Section("接口") {
                if kind == .image {
                    Picker("接口格式", selection: $format) {
                        Text("火山方舟（支持参考图）").tag(MediaModelSettings.ImageFormat.ark)
                        Text("OpenAI 兼容（文生图）").tag(MediaModelSettings.ImageFormat.openAICompatible)
                    }
                } else {
                    LabeledContent("接口格式", value: "火山方舟兼容")
                }
                TextField("Base URL", text: $baseURL).keyboardType(.URL)
                TextField("模型 ID", text: $model, prompt: Text(example))
                SecureField(hasKey ? "API Key 已配置" : "API Key", text: $apiKey)
                if model.isEmpty, kind == .video || format == .ark {
                    Button("填入示例模型 ID") { model = example }
                }
                if hasKey {
                    Button("移除 API Key", role: .destructive) { save(removeKey: true) }
                }
                if let error { Text(AppLocalization.text(error)).foregroundStyle(.red) }
            }
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
        }
        .navigationTitle(title)
        .toolbar { Button("保存") { save() }.disabled(saving) }
        .task {
            let saved = MediaPreferences.settings(for: kind)
            baseURL = saved.baseURL
            model = saved.model
            format = MediaPreferences.imageFormat
            let stored = try? await container.credentialStore.apiKey(for: MediaPreferences.credentialID(for: kind))
            hasKey = MediaPreferences.key(from: stored, for: saved)?.isEmpty == false
        }
    }

    private func save(removeKey: Bool = false) {
        let settings = MediaModelSettings(baseURL: baseURL.trimmingCharacters(in: .whitespacesAndNewlines),
                                          model: model.trimmingCharacters(in: .whitespacesAndNewlines))
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard removeKey || settings.endpoint != nil else {
            error = "Base URL 必须是有效的 HTTPS 地址。"
            return
        }
        saving = true
        Task {
            defer { saving = false }
            let id = MediaPreferences.credentialID(for: kind)
            do {
                if removeKey {
                    try await container.credentialStore.deleteAPIKey(for: id)
                    hasKey = false
                    apiKey = ""
                    return
                }
                if let change = try MediaPreferences.credentialChange(for: kind, settings: settings, apiKey: key.isEmpty ? nil : key) {
                    _ = try await container.credentialStore.applyChanges([change])
                }
                MediaPreferences.save(settings, for: kind)
                if kind == .image { MediaPreferences.imageFormat = format }
                apiKey = ""
                dismiss()
            } catch {
                self.error = error.localizedDescription
            }
        }
    }
}

private struct ProviderSummaryRow: View {
    let provider: ProviderProfileEntity
    let models: [ModelProfileEntity]

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            ProviderLogo(preset: .matching(provider.baseURLString))
            VStack(alignment: .leading, spacing: 4) {
                Text(provider.name)
                    .font(.headline)
                Text(provider.baseURLString)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)

                ForEach(models) { model in
                    HStack(spacing: 6) {
                        Image(systemName: model.capabilities.contains(.vision) ? "eye" : "text.bubble")
                        Text(model.displayName)
                        if model.isDefault {
                            Text("默认")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .font(.subheadline)
                }
            }
            Spacer()
            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .contentShape(Rectangle())
        .padding(.vertical, 4)
    }
}

private struct ModelManagementView: View {
    @Environment(\.modelContext) private var modelContext
    @EnvironmentObject private var container: AppContainer
    @Query(sort: \ProviderProfileEntity.name) private var providers: [ProviderProfileEntity]
    @Query(sort: \ModelProfileEntity.updatedAt, order: .reverse)
    private var models: [ModelProfileEntity]

    @State private var isPresentingEditor = false
    @State private var selectedModel: ModelProfileEntity?
    @State private var errorMessage: String?

    var body: some View {
        List {
            if models.isEmpty {
                ContentUnavailableView(
                    "还没有模型",
                    systemImage: "cpu",
                    description: Text("先添加一个服务商，再为它添加模型。")
                )
            } else {
                ForEach(models) { model in
                    Button {
                        selectedModel = model
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(model.displayName)
                                .font(.headline)
                            Text("\(providerName(for: model)) · \(model.modelIdentifier)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            HStack(spacing: 6) {
                                Label(
                                    model.capabilities.contains(.vision) ? "支持图片" : "纯文本",
                                    systemImage: model.capabilities.contains(.vision) ? "eye" : "text.bubble"
                                )
                                if model.isDefault {
                                    Text("默认")
                                }
                            }
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)
                }
                .onDelete(perform: deleteModels)
            }
        }
        .navigationTitle("模型管理")
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button("添加模型", systemImage: "plus") {
                    isPresentingEditor = true
                }
                .disabled(providers.isEmpty)
            }
        }
        .sheet(isPresented: $isPresentingEditor) {
            ModelEditorView(mode: .create, providers: providers)
                .environmentObject(container)
        }
        .sheet(item: $selectedModel) { model in
            ModelEditorView(mode: .edit(model), providers: providers)
                .environmentObject(container)
        }
        .alert(
            "操作失败",
            isPresented: Binding(
                get: { errorMessage != nil },
                set: { if !$0 { errorMessage = nil } }
            )
        ) {
            Button("好", role: .cancel) {}
        } message: {
            Text(AppLocalization.text(errorMessage ?? "未知错误"))
        }
    }

    private func providerName(for model: ModelProfileEntity) -> String {
        providers.first(where: { $0.id == model.providerID })?.name ?? "未知服务商"
    }

    private func deleteModels(at offsets: IndexSet) {
        let deletedModels = offsets.map { models[$0] }
        let remainingModels = models.filter { model in
            !deletedModels.contains(where: { $0.id == model.id })
        }

        for model in deletedModels {
            modelContext.delete(model)
        }

        if deletedModels.contains(where: \.isDefault),
           let replacement = remainingModels.first {
            replacement.isDefault = true
        }

        do {
            try modelContext.save()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}

private enum ModelEditorMode {
    case create
    case edit(ModelProfileEntity)
}

private struct ModelEditorView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext
    @EnvironmentObject private var container: AppContainer

    let mode: ModelEditorMode
    let providers: [ProviderProfileEntity]

    @State private var providerID: UUID
    @State private var displayName: String
    @State private var modelIdentifier: String
    @State private var supportsVision: Bool
    @State private var isDefault: Bool
    @State private var contextWindow = ""
    @State private var remoteModels: [RemoteModel] = []
    @State private var selectedRemoteModelID = ""
    @State private var isLoadingModels = false
    @State private var errorMessage: String?

    init(mode: ModelEditorMode, providers: [ProviderProfileEntity]) {
        self.mode = mode
        self.providers = providers

        switch mode {
        case .create:
            _providerID = State(initialValue: providers.first?.id ?? UUID())
            _displayName = State(initialValue: "")
            _modelIdentifier = State(initialValue: "")
            _supportsVision = State(initialValue: false)
            _isDefault = State(initialValue: false)
        case let .edit(model):
            _providerID = State(initialValue: model.providerID)
            _displayName = State(initialValue: model.displayName)
            _modelIdentifier = State(initialValue: model.modelIdentifier)
            _supportsVision = State(initialValue: model.capabilities.contains(.vision))
            _isDefault = State(initialValue: model.isDefault)
            _contextWindow = State(initialValue: model.contextWindowTokens.map(String.init) ?? "")
        }
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("服务商") {
                    Picker("服务商", selection: $providerID) {
                        ForEach(providers) { provider in
                            Text(provider.name).tag(provider.id)
                        }
                    }

                    Button {
                        loadRemoteModels()
                    } label: {
                        Label(
                            isLoadingModels ? "正在获取模型…" : "获取该服务商的模型列表",
                            systemImage: "arrow.clockwise"
                        )
                    }
                    .disabled(isLoadingModels || selectedProvider == nil)
                }

                Section("模型") {
                    TextField("模型 ID，例如 gpt-4o-mini", text: Binding(
                        get: { modelIdentifier }, set: updateModelIdentifier
                    ))
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    if !remoteModels.isEmpty {
                        Picker("远端模型", selection: Binding(
                            get: { selectedRemoteModelID },
                            set: { id in
                                if let model = remoteModels.first(where: { $0.id == id }) {
                                    updateModelIdentifier(id)
                                    if displayName.isEmpty { displayName = model.displayName }
                                }
                            }
                        )) {
                            Text("选择").tag("")
                            ForEach(remoteModels) { model in
                                Text(model.displayName).tag(model.id)
                            }
                        }
                    }
                    TextField("显示名称", text: $displayName)
                    Toggle("支持图片理解", isOn: $supportsVision)
                    Text("仅开启能通过聊天接口理解图片的模型。GPT Image、DALL·E 等生图模型不能作为视觉辅助模型。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Toggle("设为默认模型", isOn: $isDefault)
                }
                Section("上下文窗口") {
                    TextField("tokens（可留空）", text: $contextWindow)
                        .keyboardType(.numberPad)
                        .accessibilityLabel("上下文窗口 tokens")
                    Text(contextHelp).font(.footnote).foregroundStyle(.secondary)
                }
            }
            .onChange(of: providerID) { _, _ in
                remoteModels = []
                selectedRemoteModelID = ""
                contextWindow = ""
            }
            .navigationTitle(isEditing ? "编辑模型" : "添加模型")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save() }
                        .disabled(!isValid)
                }
            }
            .alert(
                "模型配置失败",
                isPresented: Binding(
                    get: { errorMessage != nil },
                    set: { if !$0 { errorMessage = nil } }
                )
            ) {
                Button("好", role: .cancel) {}
            } message: {
                Text(AppLocalization.text(errorMessage ?? "未知错误"))
            }
        }
    }

    private var selectedProvider: ProviderProfileEntity? {
        providers.first { $0.id == providerID }
    }

    private var isEditing: Bool {
        if case .edit = mode { return true }
        return false
    }

    private var isValid: Bool {
        selectedProvider != nil
            && !modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && !displayName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && (contextWindow.isEmpty || contextWindowTokens != nil)
    }

    private var contextWindowTokens: Int? {
        Int32(contextWindow.trimmingCharacters(in: .whitespacesAndNewlines))
            .map(Int.init).flatMap { $0 > 0 ? $0 : nil }
    }

    private var contextHelp: String {
        if !contextWindow.isEmpty && contextWindowTokens == nil { return AppLocalization.text("请输入正整数。") }
        let id = modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let known = selectedProvider.flatMap { URL(string: $0.baseURLString) }
            .flatMap { ModelContextWindow.knownTokens(baseURL: $0, modelID: id) }
        let fallback = known ?? ModelContextWindow.fallbackTokens
        return AppLocalization.text("留空时使用 \(fallback.formatted()) tokens。获取模型列表后，可填入服务商公布的窗口。", "Leave blank to use \(fallback.formatted()) tokens. Fetch the model list to use the provider’s advertised context window.")
    }

    private func updateModelIdentifier(_ identifier: String) {
        let changed = identifier.trimmingCharacters(in: .whitespacesAndNewlines)
            != modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
        modelIdentifier = identifier
        let remote = remoteModels.first { $0.id == identifier.trimmingCharacters(in: .whitespacesAndNewlines) }
        selectedRemoteModelID = remote?.id ?? ""
        if changed { contextWindow = remote?.contextWindowTokens.map(String.init) ?? "" }
    }

    private func loadRemoteModels() {
        guard let provider = selectedProvider else { return }
        isLoadingModels = true

        Task { @MainActor in
            defer { isLoadingModels = false }
            do {
                let llmProvider = try await container.makeProvider(
                    configuration: provider.domainConfiguration()
                )
                let models = try await llmProvider.availableModels()
                guard providerID == provider.id else { return }
                remoteModels = models
                if let matchingModel = models.first(where: { $0.id == modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines) }) {
                    selectedRemoteModelID = matchingModel.id
                    if contextWindow.isEmpty {
                        contextWindow = matchingModel.contextWindowTokens.map(String.init) ?? ""
                    }
                }
            } catch {
                if providerID == provider.id { errorMessage = error.localizedDescription }
            }
        }
    }

    private func save() {
        guard isValid else { return }

        let normalizedIdentifier = modelIdentifier.trimmingCharacters(in: .whitespacesAndNewlines)
        let normalizedName = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        let configuredModel: ModelProfileEntity

        switch mode {
        case .create:
            configuredModel = ModelProfileEntity(
                providerID: providerID,
                displayName: normalizedName,
                modelIdentifier: normalizedIdentifier,
                capabilities: supportsVision ? .multimodal : .textOnly,
                contextWindowTokens: contextWindowTokens,
                isDefault: isDefault
            )
            modelContext.insert(configuredModel)
        case let .edit(model):
            configuredModel = model
            configuredModel.providerID = providerID
            configuredModel.displayName = normalizedName
            configuredModel.modelIdentifier = normalizedIdentifier
            configuredModel.capabilityRawValue = (supportsVision ? ModelCapabilities.multimodal : .textOnly).rawValue
            configuredModel.isDefault = isDefault
            configuredModel.contextWindowTokens = contextWindowTokens
            configuredModel.updatedAt = Date()
        }

        if isDefault {
            let descriptor = FetchDescriptor<ModelProfileEntity>()
            if let allModels = try? modelContext.fetch(descriptor) {
                for model in allModels where model.id != configuredModel.id {
                    model.isDefault = false
                }
            }
        }

        do {
            try modelContext.save()
            dismiss()
        } catch {
            errorMessage = error.localizedDescription
        }
    }
}
