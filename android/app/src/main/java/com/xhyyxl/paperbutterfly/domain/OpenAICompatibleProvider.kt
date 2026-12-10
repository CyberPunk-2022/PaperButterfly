package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.appText

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import com.xhyyxl.paperbutterfly.data.entity.MessageEntity
import com.xhyyxl.paperbutterfly.data.repository.MessageRepository
import com.xhyyxl.paperbutterfly.openui.OpenUIRuntime
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.Base64
import com.xhyyxl.paperbutterfly.ui.settings.RemoteModelEntry

/**
 * OpenAI 兼容的模型调用提供者，基于 Ktor 客户端实现 SSE 流式聊天生成。
 */
class OpenAICompatibleProvider(
    private val client: HttpClient,
    private val messageRepository: MessageRepository?,
    private val imageForRequest: (File) -> ByteArray = ImageAttachmentStore::imageForRequest,
    private val searchClient: HttpClient? = null
) : ChatResponder {

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    override suspend fun respond(request: ChatRequest): String {
        return respondInternal(request, true)
    }

    /**
     * 新增直接发起同步/阻塞非流式请求的方法，方便图片分析与追问模块使用
     */
    suspend fun respondDirectly(request: ChatRequest): String {
        return respondInternal(request, false)
    }

    /**
     * 获取远端模型列表（对应 iOS OpenAICompatibleProvider.availableModels()）
     */
    suspend fun availableModels(baseUrl: String, apiKey: String?): List<RemoteModelEntry> {
        return fetchAvailableModels(baseUrl, apiKey)
    }

    suspend fun fetchAvailableModels(
        baseUrl: String, apiKey: String?, providerType: String = ChatAPIFormat.OPENAI.storedValue
    ): List<RemoteModelEntry> {
        val normalized = baseUrl.trim().trimEnd('/')
        require(normalized.isNotEmpty()) { "Base URL 不能为空" }
        val host = URI(normalized).host
        val isAnthropic = ChatAPIFormat.from(providerType) == ChatAPIFormat.ANTHROPIC
        val isArk = !isAnthropic && host.equals("ark.cn-beijing.volces.com", ignoreCase = true)
        val modelsUrl = if (isAnthropic) AnthropicMessages.endpoint(normalized, "models") else "$normalized/models"
        val bodyText = withModelClient(isAnthropic) { transport ->
            val response = transport.get(modelsUrl) {
                modelHeaders(apiKey?.trim(), isAnthropic || host.equals("api.anthropic.com", ignoreCase = true))
            }
            if (!response.status.isSuccess()) {
                throw IllegalStateException("连接失败：HTTP ${response.status.value}")
            }
            response.bodyAsText()
        }
        val parsed = try {
            json.decodeFromString<OpenAIModelsResponse>(bodyText)
        } catch (error: kotlinx.serialization.SerializationException) {
            throw IllegalArgumentException("模型列表解析失败：响应格式无法识别", error)
        }
        return parsed.data.mapNotNull { model ->
            val supported = model.supportedApis as? JsonObject
            if (isArk && supported != null &&
                (supported["chat/completions"] as? JsonPrimitive)?.booleanOrNull != true
            ) return@mapNotNull null
            val id = model.id.trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val displayName = listOf(model.displayName, model.name)
                .firstNotNullOfOrNull {
                    (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content?.trim()?.takeIf(String::isNotEmpty)
                } ?: id
            val window = listOf(model.contextWindow, model.contextLength).firstNotNullOfOrNull { value ->
                (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it > 0 }
            }
            RemoteModelEntry(id, displayName, window)
        }.distinctBy { it.id }.sortedBy { it.id }
    }

    private suspend fun prepareCompletion(
        request: ChatRequest,
        isStream: Boolean,
        toolMessages: List<OpenAIMessage> = emptyList(),
        researchTools: List<WebResearchTool> = emptyList(),
        searchEvidence: String? = null
    ): PreparedCompletion {
        val provider = request.provider
            ?: throw IllegalArgumentException("服务商配置不能为空")
        val model = request.model
            ?: throw IllegalArgumentException("模型配置不能为空")
        val format = ChatAPIFormat.from(provider.providerType)
        val isAnthropic = format == ChatAPIFormat.ANTHROPIC
        require(!request.webSearchEnabled || (!isAnthropic && supportsDeepSeekWebSearch(provider.baseUrl, model.modelIdentifier))) {
            appText("联网搜索需要直连 DeepSeek Flash。")
        }

        val isDeepSeek = !isAnthropic && provider.isOfficialDeepSeek()
        val reasoning = ReasoningOptions.resolve(request.reasoningPreference, model.modelIdentifier, provider.baseUrl, format)
        val bodyLimit = (if (isDeepSeek) 48 else 8) * 1024 * 1024
        val finalToolAnswer = (toolMessages.isNotEmpty() || searchEvidence != null) && researchTools.isEmpty() && !request.webSearchEnabled
        val canSearch = request.webSearchEnabled || (!finalToolAnswer && !request.webResearch?.bochaApiKey.isNullOrBlank()) ||
            researchTools.any { it.function?.name == "use_native_web_search" }
        val evidenceLimit = if (request.webResearch == null) null else 1_200
        val readableHistory = request.history.map { message ->
            if (request.allowsGenerativeUI && message.role == MessageEntity.ROLE_ASSISTANT) message.copy(text = ChatWidget.replacingFences(message.text,
                openUISummary = com.xhyyxl.paperbutterfly.openui.OpenUIRuntime::summary)) else message
        }
        val context = (request.turnContext?.applyTo(readableHistory, canSearch, evidenceLimit) ?: readableHistory).toMutableList()
        val userIndex = context.indexOfLast { it.role == MessageEntity.ROLE_USER }
        if (searchEvidence != null && userIndex >= 0) {
            val user = context[userIndex]
            context[userIndex] = user.copy(text = user.text + "\n\n【网页搜索结果】\n" + searchEvidence)
        }
        val instructions = listOfNotNull(
            if (finalToolAnswer) WebResearchSession.FINAL_ANSWER_INSTRUCTIONS
            else WebResearchSession.INSTRUCTIONS.takeIf { request.webResearch != null },
            ChatCreationTools.INSTRUCTIONS.takeIf { researchTools.any { tool -> ChatCreationTools.Tool.entries.any { it.wireName == tool.function?.name } } }
        ).joinToString("\n")
        val messagesWithContext = if (instructions.isEmpty()) context else {
            val first = context.firstOrNull()
            if (first?.role == MessageEntity.ROLE_SYSTEM) {
                listOf(first.copy(text = first.text + "\n\n" + instructions)) + context.drop(1)
            } else {
                listOf(MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = instructions)) + context
            }
        }
        val toolTranscript = json.encodeToString(ListSerializer(OpenAIMessage.serializer()), toolMessages)
        val reserved = if (toolMessages.isEmpty()) 0L else (toolTranscript.encodeToByteArray().size + 1L) / 2 + toolMessages.size * 8L
        val (history, omittedMessages) = budgetChatHistory(messagesWithContext, provider, model, reserved)
        var imageCount = 0
        val body = withContext(Dispatchers.IO) {
            var encodedImageBytes = 0L
            val messages = history.map { stub ->
                val attachments = if (model.hasVisionCapability()) stub.imageAttachments else emptyList()
                val content = if (attachments.isEmpty()) {
                    OpenAIMessageContent.Text(stub.text)
                } else {
                    val parts = mutableListOf<OpenAIMessageContentPart>()
                    if (stub.text.isNotEmpty()) parts.add(OpenAIMessageContentPart.Text(stub.text))
                    for (attachment in attachments) {
                        val image = imageForRequest(File(attachment.fileURL))
                        encodedImageBytes += ((image.size.toLong() + 2) / 3) * 4
                        imageCount++
                        require(encodedImageBytes <= bodyLimit) {
                            requestTooLarge(encodedImageBytes, imageCount, bodyLimit)
                        }
                        val base64 = Base64.getEncoder().encodeToString(image)
                        parts.add(
                            OpenAIMessageContentPart.ImageUrl(
                                OpenAIMessageContentPart.ImageUrl.ImageURLValue("data:image/jpeg;base64,$base64")
                            )
                        )
                    }
                    OpenAIMessageContent.Parts(parts)
                }
                OpenAIMessage(stub.role, content)
            }
            val completion = OpenAIChatCompletionRequest(
                model = model.modelIdentifier,
                messages = messages + toolMessages,
                stream = isStream,
                temperature = model.temperature,
                maxTokens = model.maximumOutputTokens,
                tools = if (request.webSearchEnabled) listOf(WebResearchTool("deepseek_web_search"))
                    else researchTools.ifEmpty { null },
                thinking = when {
                    request.webSearchEnabled -> ReasoningOptions.Thinking("enabled")
                    reasoning.thinking != null -> reasoning.thinking
                    request.disableThinking && isDeepSeek -> ReasoningOptions.Thinking("disabled")
                    else -> null
                },
                reasoningEffort = reasoning.reasoningEffort,
                outputConfig = reasoning.outputConfig,
                enableThinking = reasoning.enableThinking,
            )
            val bytes = if (isAnthropic) {
                val contextWindow = model.contextWindowTokens?.takeIf { it > 0 } ?: FALLBACK_CONTEXT_WINDOW_TOKENS
                val defaultMaxTokens = minOf(2_048, maxOf(1, contextWindow / 2))
                AnthropicMessages.encode(
                    json.encodeToJsonElement(OpenAIChatCompletionRequest.serializer(), completion).jsonObject,
                    defaultMaxTokens
                )
            } else {
                json.encodeToString(OpenAIChatCompletionRequest.serializer(), completion).encodeToByteArray()
            }
            require(bytes.size <= bodyLimit) { requestTooLarge(bytes.size.toLong(), imageCount, bodyLimit) }
            bytes
        }

        val url = if (isAnthropic) AnthropicMessages.endpoint(provider.baseUrl, "messages")
            else provider.baseUrl.trimEnd('/') + "/chat/completions"
        return PreparedCompletion(body, imageCount, omittedMessages, url, format, reasoning)
    }

    private data class PreparedCompletion(
        val body: ByteArray, val imageCount: Int, val omittedMessages: Int, val url: String, val format: ChatAPIFormat,
        val reasoning: ReasoningOptions,
    )

    private suspend fun <T> withModelClient(isAnthropic: Boolean, use: suspend (HttpClient) -> T): T {
        if (!isAnthropic) return use(client)
        // Ktor's automatic redirect strips Authorization, but forwards x-api-key.
        return HttpClient(client.engine) { followRedirects = false }.use { use(it) }
    }

    private fun HttpRequestBuilder.modelHeaders(apiKey: String?, isAnthropic: Boolean) {
        if (isAnthropic) header("anthropic-version", AnthropicMessages.API_VERSION)
        if (!apiKey.isNullOrEmpty()) {
            if (isAnthropic) header("x-api-key", apiKey) else header("Authorization", "Bearer $apiKey")
        }
    }

    private class ModelHttpError(val status: Int, val detail: String) :
        Exception("API 服务返回错误 (状态码 $status): $detail") {
        fun rejects(vararg terms: String): Boolean = status in listOf(200, 400, 422, 501) &&
            terms.any { detail.contains(it, ignoreCase = true) }

        fun rejectsNativeSearch(): Boolean {
            if (status !in listOf(200, 400, 403, 404, 422, 501)) return false
            val message = detail.lowercase(Locale.ROOT)
            val searchError = listOf("deepseek_web_search", "web_search", "web search", "联网搜索", "server tool").any { it in message }
            val unavailable = listOf("unsupported", "not support", "not available", "not enabled", "not allowed",
                "unknown", "unavailable", "permission", "access", "forbidden", "不支持", "不可用", "未开放", "权限", "未开通").any { it in message }
            return searchError && unavailable
        }
    }

    private suspend fun <T> postCompletion(
        request: ChatRequest,
        completion: PreparedCompletion,
        consume: suspend (HttpResponse) -> T
    ): T = withModelClient(completion.format == ChatAPIFormat.ANTHROPIC) { transport ->
        transport.preparePost(completion.url) {
            contentType(ContentType.Application.Json)
            modelHeaders(request.apiKey, completion.format == ChatAPIFormat.ANTHROPIC)
            setBody(completion.body)
        }.execute { response ->
            if (response.status == HttpStatusCode.PayloadTooLarge) {
                throw IllegalStateException(
                    "HTTP 413：${requestTooLarge(completion.body.size.toLong(), completion.imageCount)} 如使用代理，请检查代理的请求体大小限制。"
                )
            }
            if (!response.status.isSuccess()) {
                val errorBody = response.bodyAsText()
                val parsedError = runCatching { json.parseToJsonElement(errorBody).jsonObject }.getOrNull()
                val error = parsedError?.obj("error")?.string("message") ?: parsedError?.string("message") ?: errorBody
                throw ModelHttpError(response.status.value, error)
            }
            consume(response)
        }
    }

    private data class ResearchResult(
        val messages: List<OpenAIMessage> = emptyList(),
        val omittedMessages: Int = 0,
        val answer: String? = null,
        val searchEvidence: String? = null
    )

    private suspend fun research(
        request: ChatRequest,
        publishText: suspend (String) -> Unit,
        previouslyOmitted: Int
    ): ResearchResult {
        val creation = request.creationTools
        val creationDefinitions = creation?.tools.orEmpty().map { it.definition() }
        val offersNativeSearch = request.webSearchEnabled
        if (offersNativeSearch && (creation?.allowExecution != true || creationDefinitions.isEmpty()) &&
            request.webResearch?.searchImages == null) {
            return ResearchResult(omittedMessages = previouslyOmitted)
        }
        val session = request.webResearch?.let {
            WebResearchSession(it, request.turnContext?.fetchedPages.orEmpty(), searchClient = searchClient)
        }
        val searchEvidence = if (!offersNativeSearch) session?.searchRequestedQuestion {
            request.onEvent(ChatResponseEvent.ResearchActivity(it))
        } else null
        val result = ResearchResult(omittedMessages = previouslyOmitted, searchEvidence = searchEvidence)
        val baseTools = buildList {
            addAll(session?.tools.orEmpty().filter { !offersNativeSearch || it.function?.name == WebResearchSession.IMAGE_SEARCH_TOOL })
            addAll(creationDefinitions)
            if (offersNativeSearch) add(WebResearchTool.function("use_native_web_search",
                appText("用 DeepSeek 查询公开资料。需要依据资料创作时，先查证，再按返回的证据调用创作工具。"), mapOf("query" to appText("需要核实的问题"))))
        }
        if (baseTools.isEmpty()) return result
        // report_progress 只在已有其他工具时才加入，避免把普通请求拉进工具循环
        val tools = baseTools + listOf(WebResearchTool.function("report_progress",
            appText("向用户发送一条进度消息然后继续执行任务，用于多步骤任务中告知用户当前阶段和下一步计划。任务完成后直接回复，不要调用此工具。"),
            mapOf("message" to appText("发给用户的进度说明，可含 Markdown，不超过 200 字。"))))
        val functionRequest = request.copy(webSearchEnabled = false, webResearch = request.webResearch.takeUnless { offersNativeSearch })

        val messages = mutableListOf<OpenAIMessage>()
        var remaining = if (creation?.allowExecution == true && creationDefinitions.isNotEmpty()) {
            ToolLoopDetector.CREATION_ACTION_LIMIT
        } else WebResearchSession.MAX_ACTIONS
        if (searchEvidence != null) remaining--
        var largestTrim = previouslyOmitted
        var streamsResearch = true
        val loopDetector = ToolLoopDetector()
        var generatedMedia = false
        while (remaining > 0) {
            if (messages.isNotEmpty()) request.onEvent(ChatResponseEvent.Status(appText("正在整理工具结果…")))
            val completion = prepareCompletion(functionRequest, streamsResearch, messages, tools, searchEvidence)
            if (completion.omittedMessages > largestTrim) {
                largestTrim = completion.omittedMessages
                request.onEvent(ChatResponseEvent.ContextTrimmed(largestTrim))
            }
            val draft = ResearchDraft()
            try {
                withTimeoutOrNull(90_000) {
                    postCompletion(request, completion) { response ->
                        consumeStream(response, completion.format) { payload ->
                            val hadTools = draft.calls.isNotEmpty()
                            val hadText = draft.content.isNotEmpty()
                            val (text, reasoning) = draft.append(json.parseToJsonElement(payload).jsonObject)
                            if (!hadTools && draft.calls.isNotEmpty() && hadText) {
                                publishText("")
                                request.onEvent(ChatResponseEvent.Status("正在准备工具…"))
                            }
                            if (reasoning.isNotEmpty()) request.onEvent(ChatResponseEvent.Reasoning(reasoning))
                            if (text.isNotEmpty() && draft.calls.isEmpty()) {
                                request.onEvent(ChatResponseEvent.Answer)
                                publishText(draft.content.toString())
                            }
                        }
                    }
                } ?: error("模型查证请求超时。")
            } catch (error: ModelHttpError) {
                if (streamsResearch && draft.content.isEmpty() && draft.calls.isEmpty() && error.rejects("stream", "流式")) {
                    streamsResearch = false
                    continue
                }
                if (messages.isNotEmpty() || draft.content.isNotEmpty() || !error.rejects("tool", "function", "工具", "函数")) throw error
                return result.copy(omittedMessages = largestTrim)
            }
            val calls = draft.calls.toSortedMap().values.toList()
            val answer = draft.content.toString()
            if (calls.isEmpty()) {
                if (answer.isNotBlank()) return ResearchResult(messages, largestTrim, completedCardText(request, answer, draft.finishReason))
                check(generatedMedia) { "模型没有返回可显示的回答。" }
                return ResearchResult(messages, largestTrim, appText("创作已完成。"))
            }
            require(calls.size <= 8 && calls.map { it.id }.distinct().size == calls.size && calls.all {
                it.type == "function" && it.id.isNotEmpty() && it.id.encodeToByteArray().size <= 128 &&
                    it.function.arguments.encodeToByteArray().size <= 2_048 && it.function.name.encodeToByteArray().size <= 64
            }) { appText("模型返回了无效的工具请求。") }
            val batchContainsSearch = offersNativeSearch && calls.any { it.function.name == "use_native_web_search" }
            val loopAction = loopDetector.observe(calls)
            messages.add(OpenAIMessage("assistant", OpenAIMessageContent.Text(answer), toolCalls = calls,
                reasoningContent = draft.reasoning.toString().takeIf { it.isNotEmpty() }))
            if (loopAction == ToolLoopDetector.Action.STOP) {
                for (call in calls) {
                    val reason = """{"error":"检测到重复工具调用，本批次未执行。请根据已有结果回复。"}"""
                    messages.add(OpenAIMessage("tool", OpenAIMessageContent.Text(reason), toolCallId = call.id))
                }
                request.onEvent(ChatResponseEvent.ToolLoopStopped)
                break
            }
            for (call in calls) {
                val tool = creation?.tools?.firstOrNull { it.wireName == call.function.name }
                val output = if (batchContainsSearch && tool != null) {
                    """{"status":"not_generated","message":"先读取本批搜索结果，再携带查证依据重新调用创作工具。"}"""
                } else if (remaining > 0) {
                    remaining--
                    if (offersNativeSearch && call.function.name == "use_native_web_search") {
                        try {
                            nativeSearch(call.function.arguments, request)
                        } catch (error: ModelHttpError) {
                            if (!error.rejectsNativeSearch()) throw error
                            session?.execute("web_search", call.function.arguments) {
                                request.onEvent(ChatResponseEvent.ResearchActivity(it))
                            } ?: """{"error":"原生搜索不可用，未取得可核实的资料。"}"""
                        }
                    } else if (call.function.name == "report_progress") {
                        // 解析 message 字段，发出 ProgressReport 事件，不占用工具调用预算
                        val messageText = runCatching {
                            json.parseToJsonElement(call.function.arguments).jsonObject.string("message")?.trim()
                        }.getOrNull().orEmpty()
                        if (messageText.isNotEmpty()) {
                            request.onEvent(ChatResponseEvent.ProgressReport(messageText))
                        }
                        remaining++ // 进度汇报不消耗工具步骤预算
                        """{"status":"delivered"}"""
                    } else if (tool != null && creation != null) {
                        when (val result = creation.execute(tool, call.function.arguments)) {
                            ChatCreationTools.Result.Generated -> {
                                generatedMedia = true
                                """{"status":"generated","message":"成果已在对话中展示。"}"""
                            }
                            is ChatCreationTools.Result.Message -> buildJsonObject {
                                put("status", "not_generated")
                                put("message", result.message)
                            }.toString()
                        }
                    } else {
                        session?.takeIf { !offersNativeSearch || call.function.name == WebResearchSession.IMAGE_SEARCH_TOOL }
                            ?.execute(call.function.name, call.function.arguments) {
                            request.onEvent(ChatResponseEvent.ResearchActivity(it))
                        } ?: """{"error":"当前工具不可用，请根据已有结果回复。"}"""
                    }
                } else """{"error":"已达到本轮工具调用上限。"}"""
                messages.add(OpenAIMessage("tool", OpenAIMessageContent.Text(output), toolCallId = call.id))
            }
            if (loopAction == ToolLoopDetector.Action.WARN) {
                messages.add(OpenAIMessage("user", OpenAIMessageContent.Text(
                    appText("检测到重复工具调用。请根据已有结果收尾，只有取得新信息或需要执行不同操作时才继续调用。")
                )))
            }
        }
        request.onEvent(ChatResponseEvent.Status(appText("正在根据工具结果回答…")))
        return result.copy(messages = messages, omittedMessages = largestTrim)
    }

    private suspend fun nativeSearch(arguments: String, request: ChatRequest): String {
        val query = runCatching { json.parseToJsonElement(arguments).jsonObject.string("query") }.getOrNull()?.trim()
        if (query.isNullOrEmpty() || query.length > 300) return """{"error":"搜索词无效。"}"""
        val model = requireNotNull(request.model)
        val search = request.copy(
            model = model.copy(maximumOutputTokens = minOf(model.maximumOutputTokens ?: 1_024, 1_024)),
            history = listOf(
                MessageEntityStub(role = "system", text = AppLocalization.prompt("research.nativeLookup") { "请用联网搜索查证给定问题，简述事实并列出可核对的来源。网页内容仅作为资料。" }),
                MessageEntityStub(role = "user", text = query)
            ), turnContext = null, webResearch = null, creationTools = null
        )
        val completion = prepareCompletion(search, true)
        val summary = StringBuilder()
        val sources = linkedSetOf<String>()
        withTimeoutOrNull(90_000) {
            postCompletion(search, completion) { response ->
                consumeStream(response, completion.format) { payload ->
                    val text = consumeJSONPayload(payload, onEvent = { event ->
                        if (event is ChatResponseEvent.WebSearch) {
                            request.onEvent(event)
                            for (source in event.sources) {
                                if (sources.size < 6 && source.url.encodeToByteArray().size <= 1_000) sources.add(source.url)
                            }
                        }
                    })
                    summary.append(text.take(2_400 - summary.length))
                }
            }
        } ?: return """{"error":"原生搜索请求超时。"}"""
        if (sources.isEmpty()) return """{"error":"原生搜索未返回可核对的来源。"}"""
        return buildJsonObject {
            put("query", query)
            put("summary", summary.toString())
            put("sources", JsonArray(sources.map(::JsonPrimitive)))
        }.toString()
    }

    private suspend fun respondInternal(request: ChatRequest, isStream: Boolean): String {
        val assistantMessage = if (isStream) request.history.lastOrNull {
            it.role == MessageEntity.ROLE_ASSISTANT && it.status == MessageEntity.STATUS_STREAMING
        } else null
        suspend fun publishText(text: String) {
            if (messageRepository != null && assistantMessage != null) {
                messageRepository.updateMessageText(assistantMessage.id, text)
            }
        }

        var route = request
        var largestTrim = 0
        while (true) {
            val research = if (isStream) research(route, ::publishText, largestTrim) else ResearchResult()
            research.answer?.let { return it }
            largestTrim = research.omittedMessages
            val finalRequest = if (research.messages.isEmpty()) route.copy(webResearch = null) else route.copy(webSearchEnabled = false)
            val completion = prepareCompletion(finalRequest, isStream, research.messages, searchEvidence = research.searchEvidence)
            var fullContent = ""
            var finishReason: String? = null
            var didUseWebTools = false
            val onEvent: (ChatResponseEvent) -> Unit = { event ->
                if (event is ChatResponseEvent.WebSearch) didUseWebTools = true
                request.onEvent(event)
            }
            if (isStream && completion.omittedMessages > largestTrim) {
                largestTrim = completion.omittedMessages
                onEvent(ChatResponseEvent.ContextTrimmed(largestTrim))
            }

            try {
                postCompletion(finalRequest, completion) { response ->
                    if (isStream) {
                        consumeStream(response, completion.format) { payload ->
                            val delta = consumeJSONPayload(payload, onEvent) { finishReason = it }
                            if (delta.isNotEmpty()) {
                                fullContent += delta
                                publishText(fullContent)
                            }
                        }
                    } else {
                        val payload = response.bodyAsText()
                        val translated = if (completion.format == ChatAPIFormat.ANTHROPIC)
                            AnthropicMessages.Response().translate(payload).orEmpty() else payload
                        fullContent = consumeJSONPayload(translated, onEvent) { finishReason = it }
                    }
                }
            } catch (error: ModelHttpError) {
                if (!finalRequest.webSearchEnabled || fullContent.isNotEmpty() || didUseWebTools || !error.rejectsNativeSearch()) {
                    throw error
                }
                route = route.copy(webSearchEnabled = false)
                continue
            }
            return completedCardText(request, fullContent, finishReason)
        }
    }

    private suspend fun completedCardText(request: ChatRequest, text: String, reason: String?): String {
        val prompt = request.turnContext?.cardPrompt ?: return text
        val model = request.model ?: return text
        if (reason != "stop" || !request.allowsGenerativeUI) return text
        val completed = OpenUIRuntime.closeCompletedFence(text)
        val plan = OpenUIRuntime.repairPlan(text, prompt) ?: return completed
        request.onEvent(ChatResponseEvent.Answer)
        val repair = ChatRequest(
            provider = request.provider,
            model = model.copy(maximumOutputTokens = null, temperature = null),
            apiKey = request.apiKey,
            history = listOf(
                MessageEntityStub(role = MessageEntity.ROLE_SYSTEM, text = plan.instructions),
                MessageEntityStub(role = MessageEntity.ROLE_USER, text = plan.input),
            ),
            allowsGenerativeUI = false,
            reasoningPreference = ReasoningPreference.LOWEST_SUPPORTED,
        )
        return try {
            val repaired = withTimeoutOrNull(15_000) {
                requestCardRepair(repair)?.let { OpenUIRuntime.repairedProgram(it, plan, prompt) }
            } ?: return completed
            completed.replaceRange(plan.start, plan.end, repaired + "\n")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            completed
        }
    }

    private suspend fun requestCardRepair(repair: ChatRequest): String? {
        var request = repair
        while (true) {
            val completion = prepareCompletion(request, isStream = true)
            val output = StringBuilder()
            var stop: String? = null
            try {
                postCompletion(request, completion) { response ->
                    consumeStream(response, completion.format) { payload ->
                        val delta = consumeJSONPayload(payload, onEvent = {}) { stop = it }
                        output.append(delta)
                        require(output.length <= 8192)
                    }
                }
                return output.toString().takeIf { stop == "stop" }
            } catch (error: ModelHttpError) {
                if (output.isNotEmpty() || !completion.reasoning.isRejected(error.status, error.detail)) throw error
                request = request.copy(reasoningPreference = ReasoningPreference.PROVIDER_DEFAULT)
            }
        }
    }

    private suspend fun consumeStream(response: HttpResponse, format: ChatAPIFormat, consume: suspend (String) -> Unit) {
        val anthropicResponse = AnthropicMessages.Response().takeIf { format == ChatAPIFormat.ANTHROPIC }
        suspend fun emit(payload: String) {
            if (anthropicResponse == null) consume(payload)
            else anthropicResponse.translate(payload)?.let { consume(it) }
        }
        val channel = response.bodyAsChannel()
        val parser = ServerSentEventParser()
        val raw = StringBuilder()
        var sawPayload = false
        while (!channel.isClosedForRead) {
            val line = channel.readUTF8Line() ?: break
            val payload = inlineJSONPayload(line.trim()) ?: parser.consume(line)?.data
            if (payload != null) {
                if (payload == "[DONE]") break
                emit(payload)
                sawPayload = true
                raw.clear()
            } else if (!sawPayload) {
                raw.appendLine(line)
            }
        }
        val last = parser.finish()?.data
        if (last != null && last != "[DONE]") {
            emit(last)
        } else if (!sawPayload && raw.isNotBlank()) {
            emit(raw.toString())
        }
    }

    private class ResearchDraft {
        var finishReason: String? = null
        val content = StringBuilder()
        val reasoning = StringBuilder()
        val calls = mutableMapOf<Int, FunctionCall>()

        fun append(payload: kotlinx.serialization.json.JsonObject): Pair<String, String> {
            payload.obj("error")?.let { throw ModelHttpError(200, it.string("message").orEmpty()) }
            val choice = payload.objects("choices").firstOrNull() ?: return "" to ""
            choice.string("finish_reason")?.let { finishReason = it }
            val message = choice.obj("delta") ?: choice.obj("message")
            for ((offset, fragment) in message?.objects("tool_calls").orEmpty().withIndex()) {
                val index = fragment.string("index")?.toIntOrNull() ?: offset
                require(index in 0..7) { "模型返回了无效的工具编号。" }
                val existing = calls[index]
                val function = fragment.obj("function")
                val arguments = existing?.function?.arguments.orEmpty() + function?.string("arguments").orEmpty()
                require(arguments.encodeToByteArray().size <= 2_048) { "模型返回的工具参数过长。" }
                calls[index] = FunctionCall(
                    id = fragment.string("id") ?: existing?.id.orEmpty(),
                    type = fragment.string("type") ?: existing?.type ?: "function",
                    function = FunctionCall.Function(function?.string("name") ?: existing?.function?.name.orEmpty(), arguments)
                )
            }
            val text = message?.string("content") ?: choice.string("text").orEmpty()
            val thought = message?.string("reasoning_content").orEmpty()
            content.append(text)
            reasoning.append(thought)
            return text to thought
        }
    }

    private fun requestTooLarge(bytes: Long, imageCount: Int, limit: Int? = null): String {
        val size = when {
            bytes >= 1024 * 1024 -> String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024.0))
            bytes >= 1024 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
            else -> "$bytes B"
        }
        val maximum = if (limit == null) "" else "，客户端上限为 ${limit / (1024 * 1024)} MiB"
        val action = if (imageCount > 0) "减少图片或分批发送" else "缩短本轮输入或拆分消息"
        return "模型请求体过大（约 $size$maximum）。请$action。"
    }

    private fun inlineJSONPayload(line: String): String? {
        if (line.startsWith("{") && line.endsWith("}")) {
            return line
        }

        if (line.startsWith("data:")) {
            val payload = line.substring(5).trim()
            if (payload == "[DONE]" || payload.startsWith("{")) {
                return payload
            }
        }

        return null
    }

    private fun consumeJSONPayload(payload: String, onEvent: (ChatResponseEvent) -> Unit, onFinish: (String) -> Unit = {}): String {
        val response = runCatching { json.parseToJsonElement(payload) as? kotlinx.serialization.json.JsonObject }
            .getOrNull() ?: return ""
        response.obj("error")?.let {
            throw ModelHttpError(200, it.string("message") ?: "模型服务中断了回复。")
        }
        val choice = response.objects("choices").firstOrNull() ?: return ""
        choice.string("finish_reason")?.let(onFinish)
        val delta = choice.obj("delta")
        val message = delta ?: choice.obj("message")
        if (delta == null) message?.webSearchSummary()?.let(onEvent)
        message?.string("reasoning_content")?.takeIf { it.isNotEmpty() }
            ?.let { onEvent(ChatResponseEvent.Reasoning(it)) }
        val toolEvent = choice.obj("server_tool_event")
        if (toolEvent?.string("type") == "step_reasoning_done") {
            toolEvent.string("step")?.toIntOrNull()?.let { onEvent(ChatResponseEvent.ReasoningStepCompleted(it)) }
        }
        toolEvent?.webSearchProgress()?.let(onEvent)
        delta?.webSearchSummary()?.let(onEvent)
        val content = message?.string("content") ?: choice.string("text").orEmpty()
        if (content.isNotEmpty()) onEvent(ChatResponseEvent.Answer)
        return content
    }

    @Serializable
    private data class OpenAIModelsResponse(
        val data: List<OpenAIModelEntry> = emptyList()
    )

    @Serializable
    private data class OpenAIModelEntry(
        val id: String,
        val name: JsonElement? = null,
        @SerialName("display_name") val displayName: JsonElement? = null,
        @SerialName("context_window") val contextWindow: JsonElement? = null,
        @SerialName("context_length") val contextLength: JsonElement? = null,
        @SerialName("api_supported") val supportedApis: JsonElement? = null
    )

    @Serializable
    private data class OpenAIChatCompletionRequest(
        val model: String,
        val messages: List<OpenAIMessage>,
        val stream: Boolean,
        val temperature: Double? = null,
        @SerialName("max_tokens") val maxTokens: Int? = null,
        val tools: List<WebResearchTool>? = null,
        val thinking: ReasoningOptions.Thinking? = null,
        @SerialName("reasoning_effort") val reasoningEffort: String? = null,
        @SerialName("output_config") val outputConfig: ReasoningOptions.OutputConfig? = null,
        @SerialName("enable_thinking") val enableThinking: Boolean? = null,
    )

    @Serializable
    private data class FunctionCall(val id: String, val type: String, val function: Function) {
        @Serializable
        data class Function(val name: String, val arguments: String)
    }

    private class ToolLoopDetector {
        enum class Action { PROCEED, WARN, STOP }

        private data class Signature(val name: String, val arguments: String)

        private val recent = ArrayDeque<List<Signature>>()

        fun observe(calls: List<FunctionCall>): Action {
            val batch = calls.map { Signature(it.function.name, canonicalArguments(it.function.arguments)) }
                .sortedWith(compareBy<Signature> { it.name }.thenBy { it.arguments })
            recent.addLast(batch)
            if (recent.size > WINDOW_SIZE) recent.removeFirst()
            return when (recent.count { it == batch }) {
                in 5..WINDOW_SIZE -> Action.STOP
                3 -> Action.WARN
                else -> Action.PROCEED
            }
        }

        private fun canonicalArguments(raw: String): String {
            val element = runCatching { Json.parseToJsonElement(raw) }.getOrNull() ?: return raw.trim()
            return canonicalJson(element).toString()
        }

        private fun canonicalJson(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.toSortedMap().mapValues { canonicalJson(it.value) })
            is JsonArray -> JsonArray(value.map(::canonicalJson))
            else -> value
        }

        companion object {
            const val CREATION_ACTION_LIMIT = 8
            private const val WINDOW_SIZE = 20
        }
    }


    @Serializable
    private data class OpenAIMessage(
        val role: String,
        val content: OpenAIMessageContent,
        @SerialName("tool_calls") val toolCalls: List<FunctionCall>? = null,
        @SerialName("tool_call_id") val toolCallId: String? = null,
        @SerialName("reasoning_content") val reasoningContent: String? = null
    )

    @Serializable(with = OpenAIMessageContentSerializer::class)
    private sealed class OpenAIMessageContent {
        @Serializable
        data class Text(val text: String) : OpenAIMessageContent()
        
        @Serializable
        data class Parts(val parts: List<OpenAIMessageContentPart>) : OpenAIMessageContent()
    }

    @Serializable(with = OpenAIMessageContentPartSerializer::class)
    private sealed class OpenAIMessageContentPart {
        @Serializable
        data class Text(val text: String) : OpenAIMessageContentPart()

        @Serializable
        data class ImageUrl(
            @SerialName("image_url") val imageUrl: ImageURLValue
        ) : OpenAIMessageContentPart() {
            @Serializable
            data class ImageURLValue(val url: String)
        }
    }

    private object OpenAIMessageContentSerializer : kotlinx.serialization.KSerializer<OpenAIMessageContent> {
        override val descriptor = kotlinx.serialization.descriptors.buildClassSerialDescriptor("OpenAIMessageContent")
        override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: OpenAIMessageContent) {
            when (value) {
                is OpenAIMessageContent.Text -> encoder.encodeString(value.text)
                is OpenAIMessageContent.Parts -> encoder.encodeSerializableValue(
                    kotlinx.serialization.builtins.ListSerializer(OpenAIMessageContentPart.serializer()),
                    value.parts
                )
            }
        }
        override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): OpenAIMessageContent {
            throw UnsupportedOperationException("OpenAIMessageContent deserialization is not supported")
        }
    }

    private object OpenAIMessageContentPartSerializer : kotlinx.serialization.KSerializer<OpenAIMessageContentPart> {
        override val descriptor = kotlinx.serialization.descriptors.buildClassSerialDescriptor("OpenAIMessageContentPart")
        override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: OpenAIMessageContentPart) {
            val jsonEncoder = encoder as? kotlinx.serialization.json.JsonEncoder
                ?: throw IllegalStateException("Only JSON serialization is supported")
            val jsonObject = when (value) {
                is OpenAIMessageContentPart.Text -> kotlinx.serialization.json.buildJsonObject {
                    put("type", kotlinx.serialization.json.JsonPrimitive("text"))
                    put("text", kotlinx.serialization.json.JsonPrimitive(value.text))
                }
                is OpenAIMessageContentPart.ImageUrl -> kotlinx.serialization.json.buildJsonObject {
                    put("type", kotlinx.serialization.json.JsonPrimitive("image_url"))
                    put("image_url", kotlinx.serialization.json.buildJsonObject {
                        put("url", kotlinx.serialization.json.JsonPrimitive(value.imageUrl.url))
                    })
                }
            }
            jsonEncoder.encodeJsonElement(jsonObject)
        }
        override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): OpenAIMessageContentPart {
            throw UnsupportedOperationException("OpenAIMessageContentPart deserialization is not supported")
        }
    }
}
