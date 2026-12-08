import SwiftData
import SwiftUI

struct ConversationTitleEditor: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.modelContext) private var modelContext

    let conversation: ConversationEntity
    @State private var title: String
    @State private var errorMessage: String?

    init(conversation: ConversationEntity) {
        self.conversation = conversation
        _title = State(initialValue: conversation.title)
    }

    var body: some View {
        NavigationStack {
            Form {
                TextField("对话标题", text: $title)
                    .textInputAutocapitalization(.sentences)
            }
            .navigationTitle("修改标题")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save() }
                        .disabled(normalizedTitle.isEmpty)
                }
            }
            .alert(
                "保存失败",
                isPresented: Binding(
                    get: { errorMessage != nil },
                    set: { if !$0 { errorMessage = nil } }
                )
            ) {
                Button("好", role: .cancel) {}
            } message: {
                Text(errorMessage ?? "未知错误")
            }
        }
    }

    private var normalizedTitle: String {
        String(title.trimmingCharacters(in: .whitespacesAndNewlines).prefix(30))
    }

    private func save() {
        guard !normalizedTitle.isEmpty else { return }

        let previousTitle = conversation.title
        let previousUpdate = conversation.updatedAt
        let isNewConversation = conversation.modelContext == nil
        conversation.title = normalizedTitle
        conversation.updatedAt = Date()
        if isNewConversation { modelContext.insert(conversation) }

        do {
            try modelContext.save()
            dismiss()
        } catch {
            conversation.title = previousTitle
            conversation.updatedAt = previousUpdate
            if isNewConversation { modelContext.delete(conversation) }
            errorMessage = error.localizedDescription
        }
    }
}
