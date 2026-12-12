package com.xhyyxl.paperbutterfly.domain

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * 一轮对话执行进度的持久化记录。进程被杀后，客户端凭这份记录判断
 * 中断位置，跳过已完成的步骤。与 iOS 端的 TurnExecutionRecord 字段
 * 和枚举值对齐，两端共享测试样例。
 */
@Serializable
data class TurnExecutionRecord(
    val phase: TurnPhase = TurnPhase.CONTEXT_ASSEMBLY,
    val steps: List<StepRecord> = emptyList(),
    val interrupted: Boolean = false,
    val ledger: List<ToolDispatchEntry> = emptyList()
) {
    /** 账本中尚未完成的条目（用于恢复创作阶段中断）。 */
    val unfinishedLedgerEntries: List<ToolDispatchEntry>
        get() = ledger.filter { it.status != DispatchStatus.COMPLETED }

    fun beginStep(kind: StepKind, summary: String? = null): TurnExecutionRecord =
        copy(steps = steps + StepRecord(kind = kind, status = StepStatus.RUNNING,
            summary = summary, displayLabel = kind.defaultLabel, startedAt = System.currentTimeMillis()))

    fun finishStep(kind: StepKind, failed: Boolean = false): TurnExecutionRecord {
        val updated = steps.toMutableList()
        val idx = updated.indexOfLast { it.kind == kind && it.status == StepStatus.RUNNING }
        if (idx >= 0) updated[idx] = updated[idx].copy(
            status = if (failed) StepStatus.FAILED else StepStatus.COMPLETED,
            completedAt = System.currentTimeMillis()
        )
        return copy(steps = updated)
    }
}

enum class TurnPhase {
    PREFETCH,
    CONTEXT_ASSEMBLY,
    MODEL_REQUEST,
    CREATION,
    FINISHED
}

@Serializable
data class StepRecord(
    val id: String = UUID.randomUUID().toString(),
    val kind: StepKind,
    val status: StepStatus,
    val summary: String? = null,
    /** 给用户看的步骤名 */
    val displayLabel: String? = null,
    /** 步骤开始时间（ms） */
    val startedAt: Long? = null,
    /** 完成时间（ms，用于展示耗时） */
    val completedAt: Long? = null
) {
    val title: String get() = displayLabel ?: kind.defaultLabel
}

enum class StepKind {
    IMAGE_SEARCH,
    IMAGE_UNDERSTANDING,
    PAGE_FETCH,
    MODEL_REQUEST,
    IMAGE_CREATION,
    VIDEO_CREATION;

    val defaultLabel: String get() = when (this) {
        IMAGE_SEARCH      -> "搜索图片"
        IMAGE_UNDERSTANDING -> "分析图片"
        PAGE_FETCH        -> "读取网页"
        MODEL_REQUEST     -> "生成回复"
        IMAGE_CREATION    -> "生成图片"
        VIDEO_CREATION    -> "生成视频"
    }
}

enum class StepStatus { PENDING, RUNNING, COMPLETED, FAILED }

/**
 * 统一工具账本条目。planner 兜底与模型主动调用都写同一账本，
 * 替代此前 `dispatched` 集合与 `toolLoopStopped` 布尔值的配合判断。
 */
@Serializable
data class ToolDispatchEntry(
    val id: String = UUID.randomUUID().toString(),
    val kind: CreatedMedia.Kind,
    val trigger: DispatchTrigger,
    val status: DispatchStatus = DispatchStatus.PENDING
)

enum class DispatchTrigger { PLANNER_FALLBACK, MODEL_REQUESTED }
enum class DispatchStatus { PENDING, RUNNING, COMPLETED, FAILED }

/**
 * 统一工具账本。与 iOS 的 ToolDispatchLedger 行为对齐。
 */
class ToolDispatchLedger(entries: List<ToolDispatchEntry> = emptyList()) {
    private val _entries = entries.toMutableList()

    val entries: List<ToolDispatchEntry> get() = _entries.toList()

    /** 是否有任何工具调用由模型发起（替代 toolLoopStopped 判断）。 */
    val modelInitiatedAny: Boolean
        get() = _entries.any { it.trigger == DispatchTrigger.MODEL_REQUESTED }

    fun completedKinds(): Set<CreatedMedia.Kind> =
        _entries.filter { it.status == DispatchStatus.COMPLETED }.map { it.kind }.toSet()

    fun modelDispatched(kind: CreatedMedia.Kind): Boolean =
        _entries.any { it.kind == kind && it.trigger == DispatchTrigger.MODEL_REQUESTED }

    fun record(kind: CreatedMedia.Kind, trigger: DispatchTrigger): ToolDispatchEntry {
        val entry = ToolDispatchEntry(kind = kind, trigger = trigger, status = DispatchStatus.RUNNING)
        _entries.add(entry)
        return entry
    }

    fun complete(kind: CreatedMedia.Kind) {
        val idx = _entries.indexOfLast { it.kind == kind && it.status == DispatchStatus.RUNNING }
        if (idx >= 0) _entries[idx] = _entries[idx].copy(status = DispatchStatus.COMPLETED)
    }

    fun fail(kind: CreatedMedia.Kind) {
        val idx = _entries.indexOfLast { it.kind == kind && it.status == DispatchStatus.RUNNING }
        if (idx >= 0) _entries[idx] = _entries[idx].copy(status = DispatchStatus.FAILED)
    }

    fun snapshot(): List<ToolDispatchEntry> = _entries.toList()

    companion object {
        /** 从持久化记录重建账本。 */
        fun from(record: TurnExecutionRecord) = ToolDispatchLedger(record.ledger)
    }
}
