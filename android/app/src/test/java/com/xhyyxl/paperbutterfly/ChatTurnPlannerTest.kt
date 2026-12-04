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
    @Test
    fun researchBeforeCreationRunsThroughTheModelToolLoop() {
        val text = "先核对官方配色，再生成一张海报"
        assertTrue(ChatTurnPlanner.plan(text) is Route.Reply)
        assertTrue(ChatTurnPlanner.allowsModelCreation(text, null))
        assertFalse(ChatTurnPlanner.allowsModelCreation("先核对官方配色，再生成海报的提示词", null))
    }

    @Test
    fun visualQuestionsAndVideoUseTheSameDisplayedOrdinal() {
        val gallery = (1..6).map { ChatImageReference.Web("https://example.org/$it.png") }
        val question = ChatTurnPlanner.plan("第六张有什么特点？", latestImages = { gallery }) as Route.Reply
        assertEquals(listOf(gallery[5]), question.referencedImages)
        assertNull(question.imageLookup)
        for (text in listOf("让第六张图动起来", "把第六张图做成视频", "只把第六张图做成视频", "Animate the sixth photo")) {
            val creation = ChatTurnPlanner.plan(text, latestImages = { gallery }) as Route.Creation
            assertEquals(text, listOf(Step.ImageToVideo(ImageInput.Assets(listOf(gallery[5])))), creation.plan.steps)
        }
        val older = ChatTurnPlanner.plan("把上组第六张图做成视频", listOf("upload"), latestImages = { gallery }) as Route.Creation
        assertEquals(listOf(Step.ImageToVideo(ImageInput.Assets(listOf(gallery[5])))), older.plan.steps)
        val english = ChatTurnPlanner.plan("What is in the second photo?", latestImages = { gallery }) as Route.Reply
        assertEquals(listOf(gallery[1]), english.referencedImages)
        val missing = ChatTurnPlanner.plan("让第七张图动起来", latestImages = { gallery }) as Route.Creation
        assertEquals(listOf(Step.ImageToVideo(ImageInput.Missing)), missing.plan.steps)
        val current = ChatTurnPlanner.plan("让第一张图动起来", listOf("upload"), latestImages = { gallery }) as Route.Creation
        assertEquals(listOf(Step.ImageToVideo(ImageInput.Assets(listOf(ChatImageReference.Attachment("upload"))))), current.plan.steps)
    }

    @Test
    fun informationRequestsAndWidgetsStayInChat() {
        val requests = listOf(
            "现在有哪些生图模型？", "生成视频怎么收费？", "帮我画一张用户登录流程图",
            "别生成图片，告诉我怎么写提示词", "生成视频的提示词应该怎么写", "请给我找几张猫的照片",
            "做一份视频内容总结", "生成图片分析报告", "Create a video script about penguins",
            "What are the best models to generate a video?", "刚才那个提示词怎么样？", "画图教程怎么写？",
            "按刚才的设定画一张，先不要实际生成图片，只给我提示词。", "Create it in a spreadsheet"
        )
        for (text in requests) {
            assertTrue("Expected a chat reply for $text", ChatTurnPlanner.plan(text) is Route.Reply)
        }
    }

    @Test
    fun capabilityQuestionUsesApplicationSettingsWithoutRunningCreation() {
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
    fun creationFollowUpsUseTheConversationDescription() {
        val examples = listOf(
            "按刚才的角色设定画一张", "按刚才那个画", "就按上面那段描述出一张图吧", "把刚才那个提示词画出来",
            "那你画张你自己的照片吧", "给我发一张你的自拍", "按你写的提示词画一张", "把它画出来", "Draw it"
        )
        for (text in examples) {
            val plan = (ChatTurnPlanner.plan(text) as Route.Creation).plan
            assertEquals(text, listOf(Step.Image(ImageReferences.Automatic)), plan.steps)
            assertTrue(text, plan.usesConversationContext)
            assertNull(plan.resolvedPrompt("NONE", text))
            assertNull(plan.resolvedPrompt("`NONE`。", text))
            assertEquals("画面设定\n银色雨衣，望向港口。\n\n当前要求\n$text", plan.resolvedPrompt("银色雨衣，望向港口。", text))
        }
        val standalone = (ChatTurnPlanner.plan("画一张海报") as Route.Creation).plan
        assertFalse(standalone.usesConversationContext)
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
    fun conversationalRequestsForExistingPicturesUseTheGalleryWithoutCreatingMedia() {
        val inputs = listOf(
            Triple("能照几张哆啦 A 梦的照片给我看吗", "哆啦 A 梦的照片", 6),
            Triple("你为什么不联网搜索哆啦 A 梦然后用展示图片的组件展示给我呢", "哆啦 A 梦 图片", 6),
            Triple("随便展示一张照片给我", "自然风景 照片", 1)
        )
        for ((text, query, count) in inputs) {
            val route = ChatTurnPlanner.plan(text) as Route.Reply
            val lookup = checkNotNull(route.imageLookup)
            assertEquals(query, lookup.query)
            assertEquals(count, lookup.count)
            assertTrue(lookup.imagesOnly)
        }
        assertEquals(false, ChatWebImage.lookup("找三张鸟的照片，顺便讲讲它们的习性")?.imagesOnly)
        assertEquals(false, ChatWebImage.lookup("找三张鸟的照片，它们有多大？")?.imagesOnly)
    }

    @Test
    fun creationSetsReferencePolicyWithoutReusingAnUnrelatedImage() {
        val route = ChatTurnPlanner.plan("那你能画一个姬小满伸懒腰的图片吗？") {
            error("Do not look up previous images for a new subject.")
        } as Route.Creation
        assertEquals(listOf(Step.Image(ImageReferences.Automatic)), route.plan.steps)
        val search = ChatTurnPlanner.plan("先找角色官方参考图，再画一张竖版插画") as Route.Creation
        assertEquals(listOf(Step.Image(ImageReferences.Search)), search.plan.steps)
        val noReference = ChatTurnPlanner.plan("画一只猫，不要搜索参考图") as Route.Creation
        assertEquals(listOf(Step.Image(ImageReferences.None)), noReference.plan.steps)
    }

    @Test
    fun resolvesCurrentAndPreviousReferences() {
        val image = ChatImageReference.Web("https://example.org/previous.jpg")
        val previous = ChatTurnPlanner.plan("把上一张变成视频") { listOf(image) } as Route.Creation
        assertEquals(listOf(Step.ImageToVideo(ImageInput.Assets(listOf(image)))), previous.plan.steps)

        val current = ChatTurnPlanner.plan("参考这张图，画一张新封面", listOf("attachment")) {
            error("The current attachment supplies the reference.")
        } as Route.Creation
        val attachment = ChatImageReference.Attachment("attachment")
        assertEquals(listOf(Step.Image(ImageReferences.Input(ImageInput.Assets(listOf(attachment))))), current.plan.steps)

        val fromText = ChatTurnPlanner.plan("把这段文字做成视频") as Route.Creation
        assertEquals(listOf(Step.TextToVideo), fromText.plan.steps)
    }

    @Test
    fun preflightRequiresAllCapabilitiesBeforeRunningACompoundPlan() {
        val plan = (ChatTurnPlanner.plan("先画一张海报，再让它动起来") as Route.Creation).plan
        assertEquals(listOf(Step.Image(ImageReferences.Automatic), Step.ImageToVideo(ImageInput.PreviousStep)), plan.steps)
        assertEquals("当前未配置图生视频能力，本轮还无法完成这个创作请求。", plan.preflightMessage(setOf(Capability.IMAGE)))
        assertNull(plan.preflightMessage(setOf(Capability.IMAGE, Capability.IMAGE_TO_VIDEO)))
        val withSearch = (ChatTurnPlanner.plan("先找角色官方参考图，再画一张海报，最后让它动起来") as Route.Creation).plan
        assertEquals(listOf(Step.Image(ImageReferences.Search), Step.ImageToVideo(ImageInput.PreviousStep)), withSearch.steps)

        val missingImage = (ChatTurnPlanner.plan("把上一张动起来") as Route.Creation).plan
        assertEquals(listOf(Step.ImageToVideo(ImageInput.Missing)), missingImage.steps)
        assertEquals("你想让哪张图动起来？请上传图片或贴上图片链接。", missingImage.preflightMessage(setOf(Capability.IMAGE_TO_VIDEO)))
    }
}
