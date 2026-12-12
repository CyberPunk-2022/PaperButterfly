package com.xhyyxl.paperbutterfly.domain

/**
 * 对话事件流中每条事件的类型。对齐 iOS TurnEventKind。
 * kindRawValue 存储为枚举的 name（如 "userMessage"）。
 */
enum class TurnEventKind {
    // 用户侧
    userMessage,
    userAttachment,

    // 助手侧 — 执行过程
    agentThinking,
    webSearch,
    pageFetch,
    imageSearch,
    imageAnalysis,
    contextTrim,
    executionRecord,
    agentCheckpoint,

    // 助手侧 — 产出
    agentMessage,
    webImage,
    createdMedia,
    videoTask,
    /** 视觉分析缓存（每个附件 + 分析目的一条，重进时跳过重新分析） */
    visionCache,
    generativeReply,
    galleryManifest,
    /** Unreadable optional v7 fields, retained only for local recovery. */
    legacyMetadata
}
