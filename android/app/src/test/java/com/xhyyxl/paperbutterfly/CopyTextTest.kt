package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.ui.chat.copyTextFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CopyTextTest {

    private fun message(
        text: String,
        status: String = MessageEntity.STATUS_COMPLETED,
        errorMessage: String? = null
    ) = MessageEntity(
        conversationId = "c1",
        role = MessageEntity.ROLE_ASSISTANT,
        text = text,
        status = status,
        errorMessage = errorMessage
    )

    @Test
    fun `copies trimmed message text`() {
        assertEquals("你好", copyTextFor(message("  你好  ")))
    }

    @Test
    fun `failed message copies error when text empty`() {
        assertEquals(
            "连接超时",
            copyTextFor(message("", MessageEntity.STATUS_FAILED, "连接超时"))
        )
    }

    @Test
    fun `failed message with text copies text`() {
        assertEquals(
            "部分内容",
            copyTextFor(message("部分内容", MessageEntity.STATUS_FAILED, "连接超时"))
        )
    }

    @Test
    fun `image only message has nothing to copy`() {
        assertNull(copyTextFor(message("")))
    }

    @Test
    fun `failed message without error has nothing to copy`() {
        assertNull(copyTextFor(message(" ", MessageEntity.STATUS_FAILED, "  ")))
    }
}
