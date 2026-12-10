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

    // 助手侧 — 产出
    agentMessage,
    webImage,
    createdMedia,
    videoTask,
    generativeReply,
    galleryManifest
}
