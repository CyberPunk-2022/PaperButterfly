package com.xhyyxl.paperbutterfly.ui.chat

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity

/**
 * 回溯计划（对应 iOS RewindPlan）
 * @param deleteStartIndex 开始删除的索引（null 表示无需删除）
 * @param messageToRestore 需要恢复到草稿的消息（null 表示无需恢复）
 */
data class RewindPlan(
    val deleteStartIndex: Int?,
    val messageToRestore: MessageEntity?
)
