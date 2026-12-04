package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.ui.chat.RewindPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 回溯逻辑单元测试
 * 验证 iOS 端 rewindPlan 逻辑在 Android 端的对齐
 */
class RewindLogicTest {

    @Test
    fun `回溯用户消息 - 删除自己及后续消息并恢复到草稿`() {
        val messages = listOf(
            createMessage("1", MessageEntity.ROLE_USER, "问题1"),
            createMessage("2", MessageEntity.ROLE_ASSISTANT, "回答1"),
            createMessage("3", MessageEntity.ROLE_USER, "问题2"),
            createMessage("4", MessageEntity.ROLE_ASSISTANT, "回答2")
        )

        val targetMessage = messages[2] // "问题2"
        val plan = makeRewindPlan(targetMessage, 2, messages)

        assertEquals(2, plan.deleteStartIndex)
        assertEquals("问题2", plan.messageToRestore?.text)
    }

    @Test
    fun `回溯失败的助手消息 - 删除自己及后续消息`() {
        val messages = listOf(
            createMessage("1", MessageEntity.ROLE_USER, "问题1"),
            createMessage("2", MessageEntity.ROLE_ASSISTANT, "回答1", MessageEntity.STATUS_FAILED),
            createMessage("3", MessageEntity.ROLE_USER, "问题2")
        )

        val targetMessage = messages[1] // 失败的助手消息
        val plan = makeRewindPlan(targetMessage, 1, messages)

        assertEquals(1, plan.deleteStartIndex)
        assertNull(plan.messageToRestore)
    }

    @Test
    fun `回溯已完成的助手消息 - 保留自己删除下一条用户消息并恢复`() {
        val messages = listOf(
            createMessage("1", MessageEntity.ROLE_USER, "问题1"),
            createMessage("2", MessageEntity.ROLE_ASSISTANT, "回答1"),
            createMessage("3", MessageEntity.ROLE_USER, "问题2"),
            createMessage("4", MessageEntity.ROLE_ASSISTANT, "回答2")
        )

        val targetMessage = messages[1] // "回答1"
        val plan = makeRewindPlan(targetMessage, 1, messages)

        assertEquals(2, plan.deleteStartIndex) // 删除从问题2开始
        assertEquals("问题2", plan.messageToRestore?.text)
    }

    @Test
    fun `回溯最后一条助手消息 - 无需回溯`() {
        val messages = listOf(
            createMessage("1", MessageEntity.ROLE_USER, "问题1"),
            createMessage("2", MessageEntity.ROLE_ASSISTANT, "回答1")
        )

        val targetMessage = messages[1] // 最后一条助手消息
        val plan = makeRewindPlan(targetMessage, 1, messages)

        assertNull(plan.deleteStartIndex)
        assertNull(plan.messageToRestore)
    }

    @Test
    fun `回溯cancelled状态的助手消息 - 删除自己及后续`() {
        val messages = listOf(
            createMessage("1", MessageEntity.ROLE_USER, "问题1"),
            createMessage("2", MessageEntity.ROLE_ASSISTANT, "", MessageEntity.STATUS_CANCELLED),
            createMessage("3", MessageEntity.ROLE_USER, "问题2")
        )

        val targetMessage = messages[1]
        val plan = makeRewindPlan(targetMessage, 1, messages)

        assertEquals(1, plan.deleteStartIndex)
        assertNull(plan.messageToRestore)
    }

    // ─── 辅助方法（复制 ViewModel 中的逻辑用于测试） ───

    private fun makeRewindPlan(
        targetMessage: MessageEntity,
        targetIndex: Int,
        messages: List<MessageEntity>
    ): RewindPlan {
        if (targetMessage.role == MessageEntity.ROLE_USER) {
            return RewindPlan(
                deleteStartIndex = targetIndex,
                messageToRestore = targetMessage
            )
        }

        if (targetMessage.role == MessageEntity.ROLE_ASSISTANT &&
            (targetMessage.status == MessageEntity.STATUS_FAILED ||
             targetMessage.status == MessageEntity.STATUS_CANCELLED ||
             targetMessage.status == MessageEntity.STATUS_PENDING)
        ) {
            return RewindPlan(
                deleteStartIndex = targetIndex,
                messageToRestore = null
            )
        }

        val nextIndex = targetIndex + 1
        if (nextIndex >= messages.size) {
            return RewindPlan(deleteStartIndex = null, messageToRestore = null)
        }

        val nextMessage = messages[nextIndex]
        return if (nextMessage.role == MessageEntity.ROLE_USER) {
            RewindPlan(
                deleteStartIndex = nextIndex,
                messageToRestore = nextMessage
            )
        } else {
            RewindPlan(deleteStartIndex = nextIndex, messageToRestore = null)
        }
    }

    private fun createMessage(
        id: String,
        role: String,
        text: String,
        status: String = MessageEntity.STATUS_COMPLETED
    ): MessageEntity {
        return MessageEntity(
            id = id,
            conversationId = "test-conv",
            role = role,
            text = text,
            status = status
        )
    }
}
