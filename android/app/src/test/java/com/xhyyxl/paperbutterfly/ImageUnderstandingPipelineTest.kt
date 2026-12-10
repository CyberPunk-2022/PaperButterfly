package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.entity.ModelProfileEntity
import com.xhyyxl.paperbutterfly.data.entity.ProviderProfileEntity
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.data.repository.ModelRepository
import com.xhyyxl.paperbutterfly.data.repository.ProviderRepository
import com.xhyyxl.paperbutterfly.domain.ImageAnalysisTool
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan
import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import com.xhyyxl.paperbutterfly.domain.ImageUnderstandingPipeline
import com.xhyyxl.paperbutterfly.domain.PersistedMessageImageAttachment
import com.xhyyxl.paperbutterfly.domain.imageAttachments
import com.xhyyxl.paperbutterfly.security.ApiKeyStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.http.Headers
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ImageUnderstandingPipelineTest {

    private lateinit var mockHttpClient: HttpClient
    private lateinit var messageRepository: MessageRepository
    private lateinit var modelRepository: ModelRepository
    private lateinit var providerRepository: ProviderRepository
    private lateinit var apiKeyStore: ApiKeyStore
    private val visionRequests = AtomicInteger()

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    // 假的 DAO 用于单元测试
    private class FakeMessageDao : com.xhyyxl.paperbutterfly.data.dao.MessageDao {
        val messages = mutableMapOf<String, MessageEntity>()

        override fun getMessagesByConversationFlow(conversationId: String) = throw UnsupportedOperationException()
        override fun getLatestCharacterMessagePreviewFlow(conversationId: String) = throw UnsupportedOperationException()
        override suspend fun getFirstTwoMessages(conversationId: String): List<MessageEntity> = throw UnsupportedOperationException()
        override suspend fun getMessagesByConversation(conversationId: String) = messages.values.toList()
        override suspend fun getMessageById(id: String) = messages[id]
        override suspend fun getChildMessages(parentId: String) = messages.values.filter { it.parentMessageId == parentId }
        override suspend fun insertMessage(message: MessageEntity): Long {
            messages[message.id] = message
            return 1L
        }
        override suspend fun insertTurn(user: MessageEntity, assistant: MessageEntity) {
            error("Turn insertion is outside the image-understanding pipeline")
        }
        override suspend fun updateMessage(message: MessageEntity) {
            messages[message.id] = message
        }
        override suspend fun deleteMessage(message: MessageEntity) {
            messages.remove(message.id)
        }
        override suspend fun deleteMessageById(id: String) {
            messages.remove(id)
        }
        override suspend fun deleteMessagesByConversation(conversationId: String) {
            messages.clear()
        }
        override suspend fun updateMessageStatus(messageId: String, status: String, timestamp: Long) {
            messages[messageId]?.let {
                messages[messageId] = it.copy(status = status, updatedAt = timestamp)
            }
        }
        override suspend fun updateMessageText(messageId: String, text: String, timestamp: Long) {
            messages[messageId]?.let {
                messages[messageId] = it.copy(text = text, updatedAt = timestamp)
            }
        }
        override suspend fun updateMessageError(messageId: String, status: String, error: String, timestamp: Long) {
            messages[messageId]?.let {
                messages[messageId] = it.copy(status = status, errorMessage = error, updatedAt = timestamp)
            }
        }
    }

    private class FakeModelDao : com.xhyyxl.paperbutterfly.data.dao.ModelProfileDao {
        override fun getAllModelsFlow() = throw UnsupportedOperationException()
        override fun getModelsByProviderFlow(providerId: String) = throw UnsupportedOperationException()
        override suspend fun getModelById(id: String): ModelProfileEntity? = null
        override suspend fun getDefaultModel(): ModelProfileEntity? = null
        override suspend fun insertModel(model: ModelProfileEntity) {}
        override suspend fun updateModel(model: ModelProfileEntity) {}
        override suspend fun deleteModel(model: ModelProfileEntity) {}
        override suspend fun deleteModelById(id: String) {}
        override suspend fun clearAllDefaults() {}
        override suspend fun setDefaultModel(modelId: String) {}
    }

    private class FakeProviderDao : com.xhyyxl.paperbutterfly.data.dao.ProviderProfileDao {
        override fun getAllProvidersFlow() = throw UnsupportedOperationException()
        override suspend fun getAllProviders() = emptyList<ProviderProfileEntity>()
        override suspend fun getProviderById(id: String): ProviderProfileEntity? = null
        override suspend fun insertProvider(provider: ProviderProfileEntity) {}
        override suspend fun updateProvider(provider: ProviderProfileEntity) {}
        override suspend fun deleteProvider(provider: ProviderProfileEntity) {}
        override suspend fun deleteProviderById(id: String) {}
    }

    private class FakeApiKeyStore : ApiKeyStore(null) {
        override fun getApiKey(providerId: String) = "fake-key"
    }

    @Before
    fun setUp() {
        visionRequests.set(0)
        val mockEngine = MockEngine { request ->
            visionRequests.incrementAndGet()
            // 拦截看图请求，返回符合 JSON 结构的 ImageAnalysis 模拟数据
            val jsonResponse = """
                {
                    "choices": [
                        {
                            "message": {
                                "role": "assistant",
                                "content": "{\"summary\":\"这是一张示例图片\",\"visibleText\":[\"hello\"],\"relevantDetails\":[\"这是一个细节\"],\"uncertainties\":[]}"
                            }
                        }
                    ]
                }
            """.trimIndent()
            respond(
                content = jsonResponse,
                status = HttpStatusCode.OK,
                headers = headersOf("Content-Type", "application/json")
            )
        }

        mockHttpClient = HttpClient(mockEngine) {
            install(ContentNegotiation) {
                json(Json {
                    ignoreUnknownKeys = true
                    coerceInputValues = true
                })
            }
        }
        messageRepository = MessageRepository(FakeMessageDao())
        modelRepository = ModelRepository(FakeModelDao())
        providerRepository = ProviderRepository(FakeProviderDao())
        apiKeyStore = FakeApiKeyStore()
    }

    @Test
    fun testPrepareMessagesWithoutVisionCapabilities() {
        runBlocking {
            // 创建一个不支持 vision 的主模型
            val mainModel = ModelProfileEntity(
                id = "main-model-id",
                providerId = "provider-id",
                displayName = "Main Text Model",
                modelIdentifier = "gpt-4-text",
                capabilities = ModelProfileEntity.CAPABILITY_TEXT_ONLY
            )
            val mainProvider = ProviderProfileEntity(
                id = "provider-id",
                name = "OpenAI",
                providerType = "openai_compatible",
                baseUrl = "https://api.openai.com/v1"
            )

            // 视觉辅助模型
            val visionModel = ModelProfileEntity(
                id = "vision-model-id",
                providerId = "provider-id",
                displayName = "Vision Helper",
                modelIdentifier = "gpt-4o",
                capabilities = ModelProfileEntity.CAPABILITY_TEXT_ONLY or ModelProfileEntity.CAPABILITY_VISION
            )

            // 写入一个临时图片用于单元测试读取
            val tempFile = File.createTempFile("test_image", ".jpg")
            tempFile.writeBytes(ByteArray(100))

            val attachment = PersistedMessageImageAttachment(
                id = UUID.randomUUID().toString(),
                fileURL = tempFile.absolutePath,
                mimeType = "image/jpeg"
            )

            val secondAttachment = attachment.copy(id = UUID.randomUUID().toString())
            val userMsg = MessageEntity(
                conversationId = "conv-id",
                role = "user",
                text = "看看这张图",
                imageAttachmentsJson = json.encodeToString(
                    ListSerializer(PersistedMessageImageAttachment.serializer()),
                    listOf(attachment, secondAttachment)
                )
            )
            messageRepository.insertMessage(userMsg)

            val pipeline = ImageUnderstandingPipeline(
                client = mockHttpClient,
                messageRepository = messageRepository,
                apiKeyStore = apiKeyStore,
                imageAnalysisTool = ImageAnalysisTool(mockHttpClient, File::readBytes)
            )

            val result = pipeline.prepareMessages(
                messages = listOf(userMsg),
                mainModel = mainModel,
                visionModel = visionModel,
                visionProvider = mainProvider,
                userQuestion = "看看这张图",
                onStatus = {}
            )

            // 验证 System Instruction 是否被成功插入
            assertEquals(2, result.size)
            assertEquals("system", result[0].role)
            assertEquals("user", result[1].role)
            assertTrue(result[1].text.contains("这是一张示例图片"))
            assertTrue(result[1].text.contains("hello"))
            assertTrue(result[1].imageAttachments.isEmpty())
            assertEquals(2, visionRequests.get())
            val saved = requireNotNull(messageRepository.getMessageById(userMsg.id))
            assertTrue(saved.imageAttachments.all { it.visionAnalyses.size == 1 })

            val followUp = pipeline.prepareMessages(
                messages = listOf(userMsg, MessageEntity(conversationId = "conv-id", role = "user", text = "写首诗")),
                mainModel = mainModel,
                visionModel = visionModel,
                visionProvider = mainProvider,
                userQuestion = "写首诗",
                onStatus = {}
            )
            assertEquals(2, visionRequests.get())
            assertTrue(followUp.first().text.contains("历史附件"))

            tempFile.delete()
        }
    }

    @Test
    fun truncatedWebImageCaptionIsDiscarded() = runBlocking {
        val responses = listOf("{\"summary\":\"模型输出截断", """{"summary":"蓝色人物插画。"}""").iterator()
        val engine = MockEngine {
            val content = JsonPrimitive(responses.next())
            respond(
                """{"choices":[{"message":{"role":"assistant","content":$content}}]}""",
                headers = headersOf("Content-Type", "application/json")
            )
        }
        val provider = ProviderProfileEntity(
            name = "Vision", providerType = "openai_compatible", baseUrl = "https://vision.example.test"
        )
        val model = ModelProfileEntity(
            providerId = provider.id, displayName = "Vision", modelIdentifier = "vision",
            capabilities = ModelProfileEntity.CAPABILITY_VISION
        )
        val file = File.createTempFile("test-web-caption-", ".jpg")
        try {
            file.writeBytes(ByteArray(100))
            HttpClient(engine).use { client ->
                val pipeline = ImageUnderstandingPipeline(
                    client, messageRepository, apiKeyStore, imageAnalysisTool = ImageAnalysisTool(client, File::readBytes)
                )
                assertNull(pipeline.describeWebImage(file, 0, "找一张角色照片", model, provider))
                assertEquals("蓝色人物插画。", pipeline.describeWebImage(file, 0, "找一张角色照片", model, provider))
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun keepsOnlyCurrentAndExplicitlyReferencedImagesForVision() = runBlocking {
        val model = ModelProfileEntity(
            providerId = "provider-id", displayName = "Vision", modelIdentifier = "vision",
            capabilities = ModelProfileEntity.CAPABILITY_VISION
        )
        val pipeline = ImageUnderstandingPipeline(mockHttpClient, messageRepository, apiKeyStore)
        fun user(text: String, vararg ids: String) = MessageEntity(
            id = UUID.randomUUID().toString(), conversationId = "conv-id", role = MessageEntity.ROLE_USER,
            text = text,
            imageAttachmentsJson = json.encodeToString(
                ListSerializer(PersistedMessageImageAttachment.serializer()),
                ids.map { PersistedMessageImageAttachment(id = it, fileURL = "/fixture/$it.jpg") }
            )
        )
        suspend fun payloadFor(vararg messages: MessageEntity) = pipeline.prepareMessages(
            messages.toList(), model, null, null, messages.last().text, {}
        )
        fun List<com.xhyyxl.paperbutterfly.domain.MessageEntityStub>.imageIds() =
            flatMap { message -> message.imageAttachments.map { it.id } }

        val old = user("Earlier", "first", "second")
        val last = user("Latest image", "third")
        val uploadForVideo = user("让这张照片动起来", "video-input")
        val textModel = model.copy(capabilities = ModelProfileEntity.CAPABILITY_TEXT_ONLY)
        // plan() 现在返回 .reply；通过 planTool 验证图片选择逻辑
        val videoPlan = ChatTurnPlanner.planTool(
            com.xhyyxl.paperbutterfly.domain.ChatCreationTools.Tool.ANIMATE_IMAGE,
            uploadForVideo.text, listOf("video-input")) { emptyList() }
        val videoStep = videoPlan.steps.single() as ChatCreationPlan.Step.ImageToVideo
        assertEquals(
            ChatCreationPlan.ImageInput.Assets(listOf(ChatImageReference.Attachment("video-input"))),
            videoStep.input
        )
        val mediaPrompt = pipeline.prepareMessages(listOf(uploadForVideo), textModel, null, null, uploadForVideo.text,
            selectedAttachmentIDs = emptySet(), onStatus = {})
        assertTrue(mediaPrompt.imageIds().isEmpty())
        assertEquals(0, visionRequests.get())
        val ordinary = payloadFor(old, last, user("继续"))
        assertTrue(ordinary.imageIds().isEmpty())
        assertTrue(ordinary.first().text.contains("历史附件"))
        assertEquals(listOf("third", "fourth"), payloadFor(old, last, user("比较这两张图", "fourth")).imageIds())
        assertEquals(listOf("second", "third"), payloadFor(old, last, user("比较这两张图")).imageIds())
        assertEquals(listOf("first", "second"), payloadFor(old, user("比较第1、2张图")).imageIds())
        val imageOnly = payloadFor(old, user("", "fourth"))
        assertEquals(listOf("fourth"), imageOnly.imageIds())
        assertFalse(imageOnly.last().text.isBlank())
        assertEquals(0, visionRequests.get())
    }
}
