package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ActivityKind
import com.xhyyxl.paperbutterfly.domain.ActivityState
import com.xhyyxl.paperbutterfly.domain.ChatActivity
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan
import com.xhyyxl.paperbutterfly.domain.ChatImageSearch
import com.xhyyxl.paperbutterfly.domain.ChatImageCards
import com.xhyyxl.paperbutterfly.domain.gateway.GalleryManifest
import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.CreatedMedia
import com.xhyyxl.paperbutterfly.domain.ImageCreationAgent
import com.xhyyxl.paperbutterfly.domain.ImageReferencePlanner
import com.xhyyxl.paperbutterfly.domain.MediaGenerationClient
import com.xhyyxl.paperbutterfly.domain.MediaModelSettings
import com.xhyyxl.paperbutterfly.domain.VideoCreationAgent
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MediaGenerationTest {
    @Test
    fun sixthDisplayedPhotoIsTheOnlyVideoInputAfterAVisualFollowUp() = runBlocking {
        assertEquals(6, ChatWebImage.lookup("找六张滕王阁的照片")?.count)
        val images = (1..6).map { ChatWebImage("https://assets.example/$it.jpg") }
        val card = ChatImageCards(layout = ChatImageCards.Layout.GALLERY, items = listOf(ChatImageCards.Item(2)))
        val (remaining, inline) = ChatImageCards.galleryOrder(images, listOf(card))
        val displayed = (remaining + inline).map { ChatImageReference.Web(it.url) }
        val manifest = requireNotNull(GalleryManifest.capture("search-message", displayed))
        val candidates = images.map { ChatImageReference.Web(it.url) }
        val visible = requireNotNull(manifest.resolve("search-message", candidates))
        val expected = listOf(ChatImageReference.Web(images[1].url))
        val inspection = ChatTurnPlanner.plan("第六张图有什么特点？") { visible } as ChatTurnPlanner.Route.Reply
        assertEquals(expected, inspection.referencedImages)
        val request = "只把第六张图做成视频"
        // plan() 现在返回 .reply，图生视频由模型工具调用 planTool 决定
        val creationPlan = ChatTurnPlanner.planTool(
            com.xhyyxl.paperbutterfly.domain.ChatCreationTools.Tool.ANIMATE_IMAGE,
            request, emptyList()) { visible }
        val step = creationPlan.steps.single() as ChatCreationPlan.Step.ImageToVideo
        val selected = (step.input as ChatCreationPlan.ImageInput.Assets).images
        assertEquals(expected, selected)
        val engine = MockEngine { outgoing ->
            val body = Json.parseToJsonElement((outgoing.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            val imageUrls = body.getValue("content").jsonArray.mapNotNull {
                it.jsonObject["image_url"]?.jsonObject?.getValue("url")?.jsonPrimitive?.content
            }
            assertEquals(listOf("https://assets.example/2.jpg"), imageUrls)
            respond("""{"id":"gallery-task"}""")
        }
        HttpClient(engine).use { transport ->
            val client = MediaGenerationClient(MediaModelSettings("https://gallery-video.example/v3", "motion"), "fixture", transport)
            val inputs = selected.map {
                MediaGenerationClient.VideoReference(MediaGenerationClient.ReferenceKind.IMAGE, (it as ChatImageReference.Web).url)
            }
            val job = VideoCreationAgent { _, _ -> "镜头缓慢推进" }.submit(request, request, inputs, client) {}
            assertEquals("gallery-task", job.id)
        }
    }

    @Test
    fun imageAgentSendsReferenceBytesAndDescriptionWithoutKnownCharacterNames() = runBlocking {
        val steps = mutableListOf<String>()
        val activities = mutableListOf<ChatActivity>()
        val unrelated = ChatWebImage("https://assets.example/robot.png", title = "其他机器人")
        val reference = ChatWebImage("https://assets.example/doraemon.png",
            sourceUrl = "https://official.example/character", title = "哆啦A梦 官方角色图")
        val planner = ImageReferencePlanner(model = { instructions, input ->
            steps.add("plan")
            assertTrue(instructions.contains("参考图规划器"))
            assertTrue(input.contains("哆啦A梦"))
            """{"prompt":"草地上挥手","subjects":[],"reference_query":null}"""
        }, search = { query ->
            steps.add("search")
            assertTrue(query.contains("哆啦A梦"))
            listOf(unrelated, reference)
        }, sample = { image ->
            steps.add("read")
            assertEquals(reference, image)
            byteArrayOf(1, 2, 3)
        }, emit = activities::add)
        val engine = MockEngine { request ->
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals("让 参考图中的角色 在草地上挥手,保留蓝色圆形造型。", body.getValue("prompt").jsonPrimitive.content)
            assertEquals("data:image/jpeg;base64,AQID", body.getValue("image").jsonPrimitive.content)
            respond("""{"data":[{"url":"https://assets.example/result.png"}]}""")
        }
        HttpClient(engine).use { transport ->
            val client = MediaGenerationClient(MediaModelSettings("https://image-agent.example/v3", "still"), "fixture", transport)
            val task = planner.prepare("画一张哆啦A梦在草地上挥手", "草地上挥手", ChatCreationPlan.ImageReferences.Automatic,
                emptyList(), MediaModelSettings.ImageFormat.ARK, true)
            val agent = ImageCreationAgent { instructions, input ->
                steps.add("rewrite")
                assertTrue(instructions.contains("生图子 Agent"))
                assertTrue(input.contains("参考图 1"))
                assertTrue(!input.contains("哆啦A梦"))
                "让 Ｄｏｒａｅｍｏｎ 在草地上挥手，保留蓝色圆形造型。"
            }
            val result = agent.run(task, MediaModelSettings.ImageFormat.ARK, client) { steps.add("submit") }
            assertEquals(MediaGenerationClient.ImageResult.Link("https://assets.example/result.png"), result)
        }
        assertEquals(listOf("plan", "search", "read", "rewrite", "submit"), steps)
        assertEquals(listOf(ActivityState.RUNNING, ActivityState.COMPLETED), activities.map { it.state })
        assertEquals("https://official.example/character", activities.last().results.first().url)
    }

    private val suzuyaQuery = "铃屋什造 东京喰种 官方 造型"
    private val suzuyaPlan = """{"prompt":"参考图中的角色微笑","subjects":[{"name":"铃屋什造","aliases":["铃屋什造","Juuzou Suzuya","鈴屋什造"],"query":"$suzuyaQuery"}]}"""

    @Test
    fun namedCharacterRetriesWithAliasesAndSendsOnlyTheReadableReferenceOnce() = runBlocking {
        val asked = mutableListOf<String>()
        val sampled = mutableListOf<String>()
        var details = ChatResponseDetails()
        val deadUrl = "https://assets.example/dead.png"
        val readableUrl = "https://assets.example/item.png"
        val dead = """{"contentUrl":"$deadUrl","name":"铃屋什造 角色图"}"""
        val wrong = """{"contentUrl":"$readableUrl","name":"东京喰种 合集"}"""
        val enriched = """{"contentUrl":"$readableUrl","hostPageUrl":"https://series.example/character"}"""
        val page = """{"url":"https://series.example/character","name":"Juuzou Suzuya character art"}"""
        var submissions = 0
        val engine = MockEngine { outgoing ->
            val body = Json.parseToJsonElement((outgoing.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            when (outgoing.url.host) {
                "api.bocha.cn" -> {
                    val query = body.getValue("query").jsonPrimitive.content
                    asked.add(query)
                    when (query) {
                        suzuyaQuery -> respond("""{"code":200,"data":{"images":{"value":[$wrong,$dead]}}}""")
                        "铃屋什造" -> respond("""{"code":200,"data":{"images":{"value":[$dead]}}}""")
                        "Juuzou Suzuya" -> respond("""{"code":200,"data":{"webPages":{"value":[$page]},"images":{"value":[$enriched]}}}""")
                        else -> error("Search exceeded the subject's fallback queries")
                    }
                }
                "images.example" -> {
                    submissions++
                    assertEquals("/v3/images/generations", outgoing.url.encodedPath)
                    assertEquals("data:image/jpeg;base64,BAUG", body.getValue("image").jsonPrimitive.content)
                    assertEquals(listOf(ActivityKind.IMAGE_SEARCH, ActivityKind.CREATE_IMAGE), details.activities.map { it.kind })
                    assertEquals(listOf(ActivityState.COMPLETED, ActivityState.RUNNING), details.activities.map { it.state })
                    respond("""{"data":[{"url":"https://assets.example/drawing.png"}]}""")
                }
                else -> error("Unexpected API call")
            }
        }
        HttpClient(engine).use { transport ->
            val planner = ImageReferencePlanner(model = { _, _ -> suzuyaPlan },
                search = { query -> ChatImageSearch.lookup(query, "fixture", transport) },
                sample = { candidate ->
                    sampled.add(candidate.url)
                    if (candidate.url == deadUrl) error("Image unavailable")
                    assertEquals(readableUrl, candidate.url)
                    assertNull(candidate.title)
                    assertEquals("Juuzou Suzuya character art", candidate.sourcePageTitle)
                    byteArrayOf(4, 5, 6)
                }, emit = { details = details.recordResearchActivity(it) })
            val task = planner.prepare("能给我画一张铃屋什造吗", "画一张角色肖像", ChatCreationPlan.ImageReferences.Automatic,
                emptyList(), MediaModelSettings.ImageFormat.ARK, true)
            val client = MediaGenerationClient(MediaModelSettings("https://images.example/v3", "still"), "fixture", transport)
            ImageCreationAgent { _, _ -> "参考图中的角色微笑" }.run(task, MediaModelSettings.ImageFormat.ARK, client) {
                assertEquals("搜索 3 次", details.activitySummary)
                details = details.recordCreation(CreatedMedia.Kind.IMAGE, ActivityState.RUNNING)
            }
            details = details.recordCreation(CreatedMedia.Kind.IMAGE, ActivityState.COMPLETED)
        }
        assertEquals(listOf(suzuyaQuery, "铃屋什造", "Juuzou Suzuya"), asked)
        assertEquals(listOf(deadUrl, readableUrl), sampled)
        assertEquals(1, submissions)
        assertEquals("搜索 3 次 · 生成图片", details.activitySummary)
        assertEquals(listOf(ActivityState.COMPLETED, ActivityState.COMPLETED), details.activities.map { it.state })
        val final = details.activities.first()
        assertEquals(asked, final.queries)
        assertEquals("Juuzou Suzuya character art", final.results.single().title)
    }

    @Test
    fun rejectedGenerationOnlyFailsTheSubmittedStep() = runBlocking {
        val searched = ChatActivity("creation-reference:铃屋什造", ActivityKind.IMAGE_SEARCH, ActivityState.COMPLETED)
        var details = ChatResponseDetails(activities = listOf(searched))
        val task = ImageReferencePlanner.PreparedTask("角色肖像", listOf("data:image/jpeg;base64,AQID"), emptyList(), false)
        val engine = MockEngine {
            assertEquals(listOf(ActivityState.COMPLETED, ActivityState.RUNNING), details.activities.map { it.state })
            respond("""{"error":{"message":"厂商拒绝了请求"}}""", status = HttpStatusCode.BadRequest)
        }
        HttpClient(engine).use { http ->
            val client = MediaGenerationClient(MediaModelSettings("https://images.example/v3", "still"), "fixture", http)
            try {
                ImageCreationAgent { _, _ -> "角色肖像" }.run(task, MediaModelSettings.ImageFormat.ARK, client) {
                    details = details.recordCreation(CreatedMedia.Kind.IMAGE, ActivityState.RUNNING)
                }
                fail("Expected a rejected generation")
            } catch (error: MediaGenerationClient.Failure) {
                details = details.failActiveCreation(checkNotNull(error.message))
            }
        }
        assertEquals(searched, details.activities.first())
        assertEquals(ActivityKind.CREATE_IMAGE, details.activities.last().kind)
        assertEquals(ActivityState.FAILED, details.activities.last().state)
        assertEquals("厂商拒绝了请求", details.activities.last().errorCode)
        assertEquals(details, details.failActiveCreation("后续视频准备失败"))
    }

    @Test
    fun namedReferenceFailureExplainsEmptyUnmatchedAndUnreadableCandidates() = runBlocking {
        val unrelated = ChatWebImage("https://assets.example/item.png", title = "东京喰种 角色合集")
        val related = unrelated.copy(title = "铃屋什造")
        for ((candidates, expected) in listOf(
            emptyList<ChatWebImage>() to "参考图搜索没有返回图片。",
            listOf(unrelated) to "搜索结果中没有可核对角色名称或别名的参考图。",
            listOf(related) to "找到了参考图，但未能读取图片内容。"
        )) {
            val attempts = mutableListOf<String>()
            val samples = mutableListOf<ChatWebImage>()
            val activities = mutableListOf<ChatActivity>()
            val planner = ImageReferencePlanner(model = { _, _ -> suzuyaPlan },
                search = { attempts.add(it); candidates }, sample = { samples.add(it); null }, emit = activities::add)
            try {
                planner.prepare("画铃屋什造", "画肖像", ChatCreationPlan.ImageReferences.Automatic,
                    emptyList(), MediaModelSettings.ImageFormat.ARK, true)
                fail("Expected reference preparation to stop")
            } catch (error: MediaGenerationClient.Failure) {
                assertEquals(expected, error.message)
            }
            assertEquals(listOf(suzuyaQuery, "铃屋什造", "Juuzou Suzuya"), attempts)
            assertEquals(candidates.filter { it == related }, samples)
            assertEquals(expected, activities.last().errorCode)
        }
    }

    @Test
    fun namedReferenceReadsBeyondThirdMatchAndStopsAtCandidateBudget() = runBlocking {
        val matches = (1..9).map { ChatWebImage("https://assets.example/$it.png", title = "铃屋什造") }
        for (success in listOf(true, false)) {
            val sampled = mutableListOf<ChatWebImage>()
            val asked = mutableListOf<String>()
            val planner = ImageReferencePlanner(model = { _, _ -> suzuyaPlan },
                search = { asked.add(it); matches }, sample = { candidate ->
                    sampled.add(candidate)
                    if (success && candidate == matches[3]) byteArrayOf(7) else null
                }, emit = {})
            try {
                val task = planner.prepare("画铃屋什造", "画肖像", ChatCreationPlan.ImageReferences.Automatic,
                    emptyList(), MediaModelSettings.ImageFormat.ARK, true)
                assertTrue(success)
                assertEquals(listOf("data:image/jpeg;base64,Bw=="), task.references)
            } catch (error: MediaGenerationClient.Failure) {
                assertTrue(!success)
                assertEquals("找到了参考图，但未能读取图片内容。", error.message)
            }
            assertEquals(matches.take(if (success) 4 else 6), sampled)
            assertEquals(listOf(suzuyaQuery), asked)
        }
    }

    @Test
    fun namedReferenceSearchErrorsAndCancellationDoNotRetry() = runBlocking {
        val related = ChatWebImage("https://assets.example/item.png", title = "铃屋什造")
        for (cancel in listOf(true, false)) {
            val asked = mutableListOf<String>()
            val activities = mutableListOf<ChatActivity>()
            val cause = if (cancel) CancellationException("Stopped") else IllegalStateException("Search key rejected")
            val planner = ImageReferencePlanner(model = { _, _ -> suzuyaPlan },
                search = { asked.add(it); if (!cancel) throw cause; listOf(related) },
                sample = { throw cause }, emit = activities::add)
            try {
                planner.prepare("画铃屋什造", "画肖像", ChatCreationPlan.ImageReferences.Automatic,
                    emptyList(), MediaModelSettings.ImageFormat.ARK, true)
                fail("Expected the original cancellation or search service error")
            } catch (error: Exception) {
                assertTrue(error === cause)
            }
            assertEquals(listOf(suzuyaQuery), asked)
            assertEquals(if (cancel) ActivityState.RUNNING else ActivityState.FAILED, activities.last().state)
        }
    }

    @Test
    fun namedReferenceIsRequiredBeforeAnImageRequestIsSent() = runBlocking {
        for (canSearch in listOf(false, true)) {
            val planner = ImageReferencePlanner(model = { _, _ ->
                """{"prompt":"跳进泳池","subjects":[{"name":"示例角色","aliases":["Example Character"],"query":"示例角色 官方造型"}],"reference_query":null}"""
            }, search = { assertTrue(canSearch); emptyList() },
                sample = { error("No matching reference") }, emit = {})
            try {
                planner.prepare("画示例角色跳进泳池", "跳进泳池", ChatCreationPlan.ImageReferences.Automatic,
                    emptyList(), MediaModelSettings.ImageFormat.ARK, canSearch)
                fail("Should stop image generation when a required reference is missing")
            } catch (failure: MediaGenerationClient.Failure) {
                assertTrue(failure.message.orEmpty().contains("参考图"))
            }
        }
    }

    @Test
    fun videoAgentPlansMotionAndKeepsExplicitSettingsAndInput() = runBlocking {
        val agent = VideoCreationAgent { instructions, input ->
            assertTrue(instructions.contains("视频子 Agent"))
            assertTrue(input.contains("9:16"))
            "镜头从低处向上推，参考图中的主体逐渐展开翅膀。"
        }
        val engine = MockEngine { request ->
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals(11, body.getValue("duration").jsonPrimitive.int)
            assertEquals("9:16", body.getValue("ratio").jsonPrimitive.content)
            assertEquals(false, body.getValue("generate_audio").jsonPrimitive.boolean)
            val items = body.getValue("content").jsonArray
            assertTrue(items.first().jsonObject.getValue("text").jsonPrimitive.content.contains("展开翅膀"))
            assertEquals("https://assets.example/reference.png",
                items.last().jsonObject.getValue("image_url").jsonObject.getValue("url").jsonPrimitive.content)
            respond("""{"id":"task-agent"}""")
        }
        HttpClient(engine).use { transport ->
            val client = MediaGenerationClient(MediaModelSettings("https://video-agent.example/v3", "motion"), "fixture", transport)
            val task = agent.submit("让这张图动起来，11 秒，9:16，静音", "展开翅膀",
                listOf(MediaGenerationClient.VideoReference(MediaGenerationClient.ReferenceKind.IMAGE, "https://assets.example/reference.png")),
                client) {}
            assertEquals("task-agent", task.id)
        }
    }

    @Test
    fun imageAndVideoUseSeparateEndpointsAndCredentials() = runBlocking {
        val engine = MockEngine { request ->
            val body = if (request.method == HttpMethod.Post) {
                Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            } else null
            when (request.url.host to request.url.encodedPath) {
                "stills.example" to "/v3/images/generations" -> {
                    assertEquals("Bearer fixture-still", request.headers["Authorization"])
                    assertEquals("still-model", body?.get("model")?.jsonPrimitive?.content)
                    assertEquals("https://assets.example/reference.png", body?.get("image")?.jsonPrimitive?.content)
                    assertEquals("transparent", body?.get("background")?.jsonPrimitive?.content)
                    respond("""{"data":[{"url":"https://assets.example/result.png"}]}""")
                }
                "motion.example" to "/v3/contents/generations/tasks" -> {
                    assertEquals("Bearer fixture-motion", request.headers["Authorization"])
                    assertEquals("motion-model", body?.get("model")?.jsonPrimitive?.content)
                    assertEquals(11, body?.get("duration")?.jsonPrimitive?.int)
                    val roles = body?.get("content")?.jsonArray?.mapNotNull { it.jsonObject["role"]?.jsonPrimitive?.content }
                    assertEquals(listOf("reference_image", "reference_video", "reference_audio"), roles)
                    respond("""{"id":"task-test"}""")
                }
                "motion.example" to "/v3/contents/generations/tasks/task-test" -> {
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("Bearer fixture-motion", request.headers["Authorization"])
                    respond("""{"status":"succeeded","content":{"video_url":"https://assets.example/result.mp4"}}""")
                }
                else -> error("Unexpected media endpoint: ${request.url}")
            }
        }
        HttpClient(engine).use { transport ->
            val stills = MediaGenerationClient(MediaModelSettings("https://stills.example/v3", "still-model"), "fixture-still", transport)
            val motion = MediaGenerationClient(MediaModelSettings("https://motion.example/v3", "motion-model"), "fixture-motion", transport)
            val image = stills.image("A paper crane", listOf("https://assets.example/reference.png"), MediaModelSettings.ImageFormat.ARK, true)
                as MediaGenerationClient.ImageResult.Link
            val task = motion.submitVideo("Animate the paper crane", listOf(
                MediaGenerationClient.VideoReference(MediaGenerationClient.ReferenceKind.IMAGE, image.url),
                MediaGenerationClient.VideoReference(MediaGenerationClient.ReferenceKind.VIDEO, "https://assets.example/motion.mp4"),
                MediaGenerationClient.VideoReference(MediaGenerationClient.ReferenceKind.AUDIO, "https://assets.example/tune.mp3")
            ), "16:9", 11, generateAudio = true)
            val data = Json.encodeToString(ChatResponseDetails.serializer(), ChatResponseDetails(videoTask = task))
            val saved = Json.decodeFromString(ChatResponseDetails.serializer(), data).videoTask
            assertNotNull(saved)
            assertEquals(MediaGenerationClient.VideoState.Succeeded("https://assets.example/result.mp4"),
                motion.videoState(checkNotNull(saved)))
        }
    }

    @Test
    fun compatibleImagesUseTheirOwnFormat() = runBlocking {
        val engine = MockEngine { request ->
            val body = Json.parseToJsonElement((request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()).jsonObject
            assertEquals("/v1/images/generations", request.url.encodedPath)
            assertEquals("1024x1024", body["size"]?.jsonPrimitive?.content)
            assertNull(body["watermark"])
            respond("""{"data":[{"b64_json":"AQID"}]}""")
        }
        HttpClient(engine).use { transport ->
            val client = MediaGenerationClient(MediaModelSettings("https://compatible.example/v1", "generic-image"), "fixture-compatible", transport)
            val result = client.image("A paper crane", emptyList(), MediaModelSettings.ImageFormat.OPENAI_COMPATIBLE, false)
                as MediaGenerationClient.ImageResult.Bytes
            assertArrayEquals(byteArrayOf(1, 2, 3), result.data)
        }
    }
}
