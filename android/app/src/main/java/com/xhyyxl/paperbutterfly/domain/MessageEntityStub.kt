package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity

/**
 * 临时或者测试用的占位消息实体，避免编译报错，
 * 也代表了 pipeline 内部为了不污染数据库结构而使用的临时内存态结构。
 */
data class MessageEntityStub(
    val id: String = java.util.UUID.randomUUID().toString(),
    val conversationId: String = "",
    val parentMessageId: String? = null,
    val role: String,
    val text: String,
    val status: String = MessageEntity.STATUS_COMPLETED,
    val modelIdentifier: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val errorMessage: String? = null,
    val imageAttachmentsJson: String? = null,
    val keepInContext: Boolean = false
)
