import PaperButterflyCore
import SwiftData
import SwiftUI

/// Save the confirmation and the new role in one transaction. Replaying chat history never saves a role.
@MainActor
enum CharacterDraftStore {
    static func confirm(_ profile: CharacterProfileEntity, answer: TurnEventEntity, in context: ModelContext) throws {
        guard answer.modelContext === context, !answer.isDeleted, answer.kind == .agentMessage,
              var payload = answer.decode(AgentMessagePayload.self), payload.isFinalAnswer,
              payload.status == .completed, payload.characterDraft != nil, payload.createdCharacterID == nil else {
            throw NSError(domain: "CharacterDraft", code: 1, userInfo: [
                NSLocalizedDescriptionKey: AppLocalization.text("这份角色草稿已失效或已创建。")
            ])
        }
        payload.createdCharacterID = profile.id
        payload.text = AppLocalization.text("已创建角色「\(profile.name)」。", "Created “\(profile.name)”.")
        let json = String(decoding: try JSONEncoder().encode(payload), as: UTF8.self)
        context.insert(profile)
        answer.payloadJSON = json
        do { try context.save() } catch {
            context.rollback()
            throw error
        }
    }
}

struct CharacterDraftWidget: View {
    let draft: CharacterDraft
    let answer: TurnEventEntity
    let created: Bool

    @Environment(\.modelContext) private var context
    @Query(sort: \ModelProfileEntity.updatedAt, order: .reverse) private var models: [ModelProfileEntity]
    @Query(sort: \ProviderProfileEntity.updatedAt, order: .reverse) private var providers: [ProviderProfileEntity]
    @State private var preview = false
    @State private var error: String?

    var body: some View {
        if created {
            Label(AppLocalization.text("已创建，可在「角色」中查看"), systemImage: "checkmark.circle.fill")
                .font(.subheadline).foregroundStyle(.secondary).padding(.vertical, 6)
        } else {
            VStack(alignment: .leading, spacing: 14) {
                Button { preview = true } label: {
                    VStack(alignment: .leading, spacing: 12) {
                        HStack(spacing: 12) {
                            CharacterAvatar(name: draft.name, data: nil, size: 48)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(AppLocalization.text("角色草稿")).font(.caption.weight(.medium)).foregroundStyle(Color.accentColor)
                                Text(draft.name).font(.title3.bold()).lineLimit(2)
                            }
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right").font(.footnote.bold()).foregroundStyle(.secondary)
                        }
                        Text(draft.setting).font(.subheadline).foregroundStyle(.secondary).lineLimit(3)
                        Text(draft.greeting).font(.body).lineLimit(3)
                            .padding(.leading, 12)
                            .overlay(alignment: .leading) { Capsule().fill(Color.accentColor.opacity(0.6)).frame(width: 3) }
                    }
                    .multilineTextAlignment(.leading).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                HStack(spacing: 10) {
                    Button { preview = true } label: {
                        Text(AppLocalization.text("预览编辑")).frame(maxWidth: .infinity, minHeight: 32)
                    }
                    .buttonStyle(.bordered)
                    .accessibilityIdentifier("character.draft.preview")
                    Button(action: create) {
                        Text(AppLocalization.text("直接创建")).frame(maxWidth: .infinity, minHeight: 32)
                    }
                    .buttonStyle(.borderedProminent)
                    .accessibilityIdentifier("character.draft.create")
                }
                .font(.subheadline.weight(.semibold))
            }
            .padding(16)
            .background(LinearGradient(colors: [Color.accentColor.opacity(0.08), Color(.secondarySystemGroupedBackground)],
                                       startPoint: .topLeading, endPoint: .bottomTrailing),
                        in: RoundedRectangle(cornerRadius: 20))
            .overlay { RoundedRectangle(cornerRadius: 20).stroke(Color.accentColor.opacity(0.16)) }
            .padding(.vertical, 6)
            .sheet(isPresented: $preview) {
                CharacterEditorView(models: models, providers: providers, draft: draft, confirmDraft: { profile in
                    try CharacterDraftStore.confirm(profile, answer: answer, in: context)
                })
            }
            .alert(AppLocalization.text("操作失败"), isPresented: Binding(get: { error != nil }, set: { if !$0 { error = nil } })) {
                Button(AppLocalization.text("好"), role: .cancel) {}
            } message: { Text(error ?? "") }
        }
    }

    private func create() {
        let available = models.filter { model in providers.contains { $0.id == model.providerID } }
        let model = available.first(where: \.isDefault) ?? available.first
        let profile = CharacterProfileEntity(name: draft.name, setting: draft.setting, greeting: draft.greeting,
            scene: draft.scene, avatar: nil, background: nil, modelProfileID: model?.id,
            behaviorGuidelines: draft.behaviorGuidelines.isEmpty ? nil : draft.behaviorGuidelines,
            storyOutline: draft.storyOutline.isEmpty ? nil : draft.storyOutline)
        do { try CharacterDraftStore.confirm(profile, answer: answer, in: context) }
        catch { self.error = error.localizedDescription }
    }
}
