package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan.Capability
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan.ImageInput
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan.ImageReferences
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan.Step
import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import com.xhyyxl.paperbutterfly.domain.ChatMediaAvailability
import com.xhyyxl.paperbutterfly.domain.ChatTurnContext
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner.Route
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.MessageEntityStub
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTurnPlannerTest {

    @Test fun embeddedImageSearchQuestionWaitsForToolChoice() {
        for (text in listOf("为什么我在纸蝴蝶里能查网页，却搜不到图片？", "How does image search work in this app?")) {
            assertTrue(checkNotNull(ChatWebImage.lookup(text)).deferToAgent)
        }
        for (text in listOf("帮我找两张鸟的照片", "Find pictures of birds", "把刚才搜到的图展示出来")) {
            assertFalse(checkNotNull(ChatWebImage.lookup(text)).deferToAgent)
        }
    }

    // ── 意图路由改为模型驱动后，plan() 只返回 Reply 或 MediaAvailability ──

    @Test
    fun allIntentsNowReturnReplyForModelToDecide() {
        // 创作意图、搜图意图、普通回复 — 一律 .reply，由模型工具调用决定
        val creationRequests = listOf(
            "先核对官方配色，再生成一张海报",
            "画一只白猫",
            "帮我找两张鸟的照片",
            "把第六张图做成视频",
            "按刚才的角色设定画一张"
        )
        for (text in creationRequests) {
            assertTrue("Expected Route.Reply for: $text", ChatTurnPlanner.plan(text) is Route.Reply)
        }
    }

    @Test
    fun capabilityQuestionsStillReturnMediaAvailability() {
        for (text in listOf("你自己没有绘图工具吗", "那你能直接生成图片吗？", "Do you have a drawing tool?")) {
            assertEquals(text, Route.MediaAvailability(CreatedMedia.Kind.IMAGE), ChatTurnPlanner.plan(text))
        }
        assertEquals(Route.MediaAvailability(CreatedMedia.Kind.VIDEO), ChatTurnPlanner.plan("你能生成视频吗？"))

        val media = ChatMediaAvailability(imageConfigured = true, videoConfigured = false)
        assertTrue(media.reply(CreatedMedia.Kind.IMAGE).contains("可以在这段对话里直接生成图片"))
        assertTrue(media.reply(CreatedMedia.Kind.VIDEO).contains("还没有可用的视频配置"))
        val history = ChatTurnContext(mediaAvailability = media).applyTo(listOf(
            MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = "你是一个角色扮演助手。"),
            MessageEntityStub(role = MessageEntity.ROLE_USER, text = "你还有哪些能力？")
        ), webSearchEnabled = false)
        assertTrue(history.first().text.contains("已配置生图模型"))
        assertTrue(history.first().text.contains("视频模型尚未配置"))
    }

    @Test
    fun visualQuestionsAndImageSelectionStillWorkForReply() {
        // ImageSelection 保留：序号/单数/组引用解析不受影响
        val gallery = (1..6).map { ChatImageReference.Web("https://example.org/$it.png") }
        val question = ChatTurnPlanner.plan("第六张有什么特点？", latestImages = { gallery }) as Route.Reply
        assertEquals(listOf(gallery[5]), question.referencedImages)
        assertNull(question.imageLookup)

        val english = ChatTurnPlanner.plan("What is in the second photo?", latestImages = { gallery }) as Route.Reply
        assertEquals(listOf(gallery[1]), english.referencedImages)
    }

    @Test
    fun informationRequestsStayInChat() {
        val requests = listOf(
            "现在有哪些生图模型？", "生成视频怎么收费？", "帮我画一张用户登录流程图",
            "别生成图片，告诉我怎么写提示词", "生成视频的提示词应该怎么写",
            "做一份视频内容总结", "生成图片分析报告", "Create a video script about penguins",
            "What are the best models to generate a video?", "刚才那个提示词怎么样？"
        )
        for (text in requests) {
            assertTrue("Expected a chat reply for $text", ChatTurnPlanner.plan(text) is Route.Reply)
        }
    }

    @Test
    fun readOnlyPreparationPreservesImageAndPageRouting() {
        val image = "https://example.org/photo.jpg"
        val article = "https://example.org/article"
        val reply = ChatTurnPlanner.plan("对比并描述图片 $image ，再看看 $article") as Route.Reply
        assertEquals(listOf(image), reply.displayImages.map { it.url })
        assertEquals(listOf(article), reply.pageLinks.map { it.toASCIIString() })
        assertNull(reply.imageLookup)
        assertTrue(reply.inspectImages)
        assertTrue(reply.compareImages)

        val search = ChatTurnPlanner.plan("帮我找两张鸟的照片") as Route.Reply
        assertEquals("鸟的照片", search.imageLookup?.query)
    }

    @Test
    fun imageLookupIsStillSetForSearchRequests() {
        // imageLookup 仍由 chatWebImage.lookup 解析，供搜索工具参考
        val inputs = listOf(
            Triple("能照几张哆啦 A 梦的照片给我看吗", "哆啦 A 梦的照片", 6),
            Triple("随便展示一张照片给我", "自然风景 照片", 1)
        )
        for ((text, query, count) in inputs) {
            val route = ChatTurnPlanner.plan(text) as Route.Reply
            val lookup = checkNotNull(route.imageLookup) { "Expected imageLookup for: $text" }
            assertEquals(query, lookup.query)
            assertEquals(count, lookup.count)
        }
    }

    @Test
    fun planToolStillWorksForModelInitiatedCreation() {
        // planTool 供模型调用工具时使用，行为不变
        val gallery = (1..6).map { ChatImageReference.Web("https://example.org/$it.png") }

        // 自动参考图
        val auto = ChatTurnPlanner.planTool(
            com.xhyyxl.paperbutterfly.domain.ChatCreationTools.Tool.GENERATE_IMAGE,
            "画一只猫", emptyList()) { emptyList() }
        assertEquals(listOf(Step.Image(ImageReferences.Automatic)), auto.steps)

        // 视频：当前有附件 → 图生视频
        val video = ChatTurnPlanner.planTool(
            com.xhyyxl.paperbutterfly.domain.ChatCreationTools.Tool.GENERATE_VIDEO,
            "把第六张图做成视频", emptyList()) { gallery }
        assertEquals(listOf(Step.ImageToVideo(ImageInput.Assets(listOf(gallery[5])))), video.steps)

        // preflightMessage 仍然有效
        val plan = com.xhyyxl.paperbutterfly.domain.ChatCreationPlan("先画后动", listOf(
            Step.Image(ImageReferences.Automatic), Step.ImageToVideo(ImageInput.PreviousStep)), false)
        assertEquals("当前未配置图生视频能力，本轮还无法完成这个创作请求。", plan.preflightMessage(setOf(Capability.IMAGE)))
        assertNull(plan.preflightMessage(setOf(Capability.IMAGE, Capability.IMAGE_TO_VIDEO)))
    }
}
