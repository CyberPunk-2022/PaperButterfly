import SwiftUI
import PaperButterflyCore

/// 长任务进度卡。读取 `TurnExecutionRecord.steps` 渲染步骤列表，
/// 在创作类任务（≥2 步）时在消息气泡内显示。
/// 原生 SwiftUI 组件，不经过 OpenUI 渲染管线。
struct TurnProgressCard: View {
    let record: TurnExecutionRecord
    let liveStatus: String?

    private var isActive: Bool { record.phase != .finished }

    var body: some View {
        let steps = record.steps
        VStack(alignment: .leading, spacing: 0) {
            // 标题行
            HStack(spacing: 6) {
                if isActive {
                    ProgressView().controlSize(.mini)
                } else {
                    Image(systemName: "checkmark.circle.fill")
                        .foregroundStyle(.green)
                        .font(.caption)
                }
                Text(isActive
                     ? (liveStatus.map { AppLocalization.text($0) } ?? AppLocalization.text("正在执行任务…"))
                     : AppLocalization.text("任务完成"))
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                Spacer()
            }
            .padding(.bottom, 6)

            // 步骤列表
            VStack(alignment: .leading, spacing: 4) {
                ForEach(steps) { step in
                    TurnProgressRow(step: step)
                }
            }

            // 完成摘要（折叠态）
            if !isActive, let summary = completionSummary(steps) {
                Text(summary)
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
                    .padding(.top, 4)
            }
        }
        .padding(10)
        .background(.quaternary.opacity(0.6), in: RoundedRectangle(cornerRadius: 8))
    }

    private func completionSummary(_ steps: [StepRecord]) -> String? {
        guard let first = steps.compactMap(\.startedAt).min(),
              let last = steps.compactMap(\.completedAt).max() else { return nil }
        let seconds = Int(last.timeIntervalSince(first))
        let labels = steps.filter { $0.status == .completed }.compactMap(\.displayLabel)
        guard !labels.isEmpty else { return nil }
        let joined = labels.prefix(3).joined(separator: " · ")
        return seconds > 0 ? "\(joined)，共 \(seconds)s" : joined
    }
}

private struct TurnProgressRow: View {
    let step: StepRecord

    var body: some View {
        HStack(spacing: 6) {
            stepIcon
                .frame(width: 14)
            Text(step.title)
                .font(.caption)
                .foregroundStyle(step.status == .pending ? .tertiary : .secondary)
            Spacer()
            if let elapsed = elapsedText {
                Text(elapsed)
                    .font(.caption2)
                    .foregroundStyle(.tertiary)
            }
        }
    }

    @ViewBuilder private var stepIcon: some View {
        switch step.status {
        case .completed:
            Image(systemName: "checkmark.circle.fill")
                .foregroundStyle(.green).font(.caption)
        case .failed:
            Image(systemName: "xmark.circle.fill")
                .foregroundStyle(.red).font(.caption)
        case .running:
            ProgressView().controlSize(.mini)
        case .pending:
            Image(systemName: "circle")
                .foregroundStyle(.tertiary).font(.caption)
        }
    }

    private var elapsedText: String? {
        guard step.status == .completed,
              let started = step.startedAt, let completed = step.completedAt else { return nil }
        let seconds = completed.timeIntervalSince(started)
        return seconds >= 1 ? String(format: "%.1fs", seconds) : nil
    }
}
