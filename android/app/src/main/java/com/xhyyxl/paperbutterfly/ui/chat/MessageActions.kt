package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.domain.ChatWidget

/**
 * 计算气泡「复制」按钮应复制的内容（对应 iOS MessageBubble.copyText）：
 * - 正文非空 → 复制正文
 * - 生成失败且有错误信息 → 复制错误信息
 * - 其余情况（如纯图片消息）→ 不展示复制按钮
 */
internal fun copyTextFor(message: MessageEntity, allowsCardMarkup: Boolean = true): String? {
    val text = message.text.trim()
    if (text.isNotEmpty()) {
        if (!allowsCardMarkup || message.role != MessageEntity.ROLE_ASSISTANT) return text
        val streaming = message.status == MessageEntity.STATUS_PENDING || message.status == MessageEntity.STATUS_STREAMING
        return ChatWidget.replacingFences(text, isStreaming = streaming, openUISummary = com.xhyyxl.paperbutterfly.openui.OpenUIRuntime::summary).trim().ifEmpty { null }
    }

    if (message.status == MessageEntity.STATUS_FAILED) {
        val error = message.errorMessage?.trim()
        if (!error.isNullOrEmpty()) return error
    }

    return null
}
