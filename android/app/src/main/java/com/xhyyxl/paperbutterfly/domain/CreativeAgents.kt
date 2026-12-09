package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URLDecoder
import java.text.Normalizer
import java.util.Base64
import java.util.Locale
import java.util.UUID

internal typealias CreativeAgentModel = suspend (instructions: String, input: String) -> String

internal class ImageReferencePlanner(
    private val model: CreativeAgentModel,
    private val search: suspend (String) -> List<ChatWebImage>,
    private val sample: suspend (ChatWebImage) -> ByteArray?,
    private val emit: (ChatActivity) -> Unit
) {
    @Serializable
    private data class Subject(val name: String, val aliases: List<String>, val query: String) {
        val names: List<String> get() = listOf(name) + aliases
    }

    @Serializable
    private data class Plan(
        val prompt: String,
        val subjects: List<Subject>,
        @SerialName("reference_query") val referenceQuery: String? = null
    )

    data class PreparedTask(val description: String, val references: List<String>, val names: List<String>, val transparent: Boolean)

    suspend fun prepare(
        request: String,
        brief: String,
        references: ChatCreationPlan.ImageReferences,
        suppliedImages: List<String>,
        format: MediaModelSettings.ImageFormat,
        canSearch: Boolean
    ): PreparedTask {
        val response = model(INSTRUCTIONS, "用户原始要求\n${request.take(2_000)}\n\n主 Agent 提供的画面说明\n${brief.take(2_000)}")
        val plan = runCatching { Json.decodeFromString<Plan>(CreativeAgentText.json(response)) }.getOrNull()
        if (plan == null || plan.prompt.isBlank() || plan.subjects.size > 3 ||
            plan.subjects.any { CreativeAgentText.key(it.name).isEmpty() || it.query.isBlank() }
        ) throw MediaGenerationClient.Failure("生图 Agent 没有返回可用的创作计划。")

        val subjects = plan.subjects.toMutableList()
        val namedExample = Subject("哆啦A梦", listOf("多啦A梦", "哆啦A夢", "多啦A夢", "Doraemon"), "哆啦A梦 Doraemon 官方角色造型")
        val requestKey = CreativeAgentText.key("$request\n$brief")
        val exampleKeys = namedExample.names.map(CreativeAgentText::key).toSet()
        if (exampleKeys.any(requestKey::contains)) {
            val index = subjects.indexOfFirst { subject -> subject.names.map(CreativeAgentText::key).any { it in exampleKeys } }
            if (index >= 0) {
                val subject = subjects[index]
                subjects[index] = subject.copy(aliases = subject.aliases + namedExample.names)
            } else {
                subjects.add(namedExample)
            }
        }

        val selected = mutableListOf<String>()
        val mustSearch = subjects.isNotEmpty() || references == ChatCreationPlan.ImageReferences.Search
        if (mustSearch && references == ChatCreationPlan.ImageReferences.None) {
            throw MediaGenerationClient.Failure("这个角色需要先找到可核对的参考图。当前请求关闭了参考图搜索。")
        }
        if ((mustSearch || suppliedImages.isNotEmpty()) && format != MediaModelSettings.ImageFormat.ARK) {
            throw MediaGenerationClient.Failure("本轮需要参考图，请配置支持参考图的生图接口。")
        }
        if (mustSearch && !canSearch) {
            throw MediaGenerationClient.Failure("本轮需要先搜索参考图，请在设置中配置博查 API Key。")
        }

        if (subjects.isNotEmpty()) {
            for (subject in subjects) {
                findReference(subject.query, subject.names, required = true)?.let(selected::add)
            }
        } else if (format == MediaModelSettings.ImageFormat.ARK && canSearch && references != ChatCreationPlan.ImageReferences.None &&
            (suppliedImages.isEmpty() || references == ChatCreationPlan.ImageReferences.Search)
        ) {
            val query = plan.referenceQuery?.trim().orEmpty()
            if (query.isNotEmpty() || references == ChatCreationPlan.ImageReferences.Search) {
                findReference(query.ifEmpty { brief }, emptyList(), required = references == ChatCreationPlan.ImageReferences.Search)
                    ?.let(selected::add)
            }
        }

        val names = subjects.flatMap { it.names }
        val description = CreativeAgentText.prompt(plan.prompt, omitting = names)
        if (description.isEmpty()) throw MediaGenerationClient.Failure("没有准备好可用的画面描述。")
        val inputs = selected
        for (input in suppliedImages.take((4 - inputs.size).coerceAtLeast(0))) {
            if (subjects.isNotEmpty() && !input.startsWith("data:image/")) {
                val image = ChatWebImage.from(input)
                val bytes = image?.let { sample(it) }?.takeIf(ByteArray::isNotEmpty)
                    ?: throw MediaGenerationClient.Failure("无法读取你提供的参考图，请上传图片后重试。")
                inputs.add("data:image/jpeg;base64,${Base64.getEncoder().encodeToString(bytes)}")
            } else {
                inputs.add(input)
            }
        }
        val transparent = Regex("透明(?:背景|底)|transparent background", RegexOption.IGNORE_CASE)
            .containsMatchIn("$request\n$description")
        return PreparedTask(description, inputs.toList(), names, transparent)
    }

    private suspend fun findReference(query: String, names: List<String>, required: Boolean): String? {
        val queries = (listOf(query) + names).map { it.trim().take(160) }
            .filter { CreativeAgentText.key(it).isNotEmpty() }.distinctBy(CreativeAgentText::key).take(3)
        val keys = names.map(CreativeAgentText::key).filter(String::isNotEmpty)
        val id = "creation-reference:${UUID.randomUUID()}"
        val attemptedQueries = mutableListOf<String>()
        val sampledUrls = mutableSetOf<String>()
        var sawCandidates = false
        try {
            for (searchQuery in queries) {
                if (sampledUrls.size >= ChatWebImage.LIMIT) break
                currentCoroutineContext().ensureActive()
                attemptedQueries.add(searchQuery)
                val activity = ChatActivity(id, ActivityKind.IMAGE_SEARCH, ActivityState.RUNNING, "正在搜索参考图",
                    queries = attemptedQueries.toList())
                emit(activity)
                val candidates = search(searchQuery)
                currentCoroutineContext().ensureActive()
                if (candidates.isNotEmpty()) sawCandidates = true
                for (image in candidates.take(ChatWebImage.LIMIT)) {
                    if (sampledUrls.size >= ChatWebImage.LIMIT) break
                    if (!matchesSubject(image, keys) || !sampledUrls.add(image.url)) continue
                    val data = try {
                        sample(image)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                    currentCoroutineContext().ensureActive()
                    if (data == null || data.isEmpty()) continue
                    val source = ChatWebSource(image.sourceUrl ?: image.url, image.title ?: image.sourcePageTitle ?: "参考图")
                    emit(activity.copy(state = ActivityState.COMPLETED, text = "已选中参考图", results = listOf(source)))
                    return "data:image/jpeg;base64,${Base64.getEncoder().encodeToString(data)}"
                }
            }
            val reason = when {
                sampledUrls.isNotEmpty() -> "找到了参考图，但未能读取图片内容。"
                sawCandidates -> "搜索结果中没有可核对角色名称或别名的参考图。"
                else -> "参考图搜索没有返回图片。"
            }
            throw MediaGenerationClient.Failure(reason)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            emit(ChatActivity(id, ActivityKind.IMAGE_SEARCH, ActivityState.FAILED, "未选中参考图",
                queries = attemptedQueries.toList(), errorCode = error.message))
            if (required) throw error
            return null
        }
    }

    private fun matchesSubject(image: ChatWebImage, keys: List<String>): Boolean {
        if (keys.isEmpty()) return true
        return listOfNotNull(image.title ?: image.sourcePageTitle, image.sourceUrl, image.url).any { value ->
            val decoded = runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrDefault(value)
            val evidence = CreativeAgentText.key(decoded)
            keys.any(evidence::contains)
        }
    }

    private companion object {
        val INSTRUCTIONS: String
            get() = AppLocalization.prompt("creation.referencePlanner") { """
            你是 纸蝴蝶主 Agent 的生图参考图规划器。把任务拆成画面描述和可选参考图计划。保留用户指定的主体、动作、风格、场景及构图。
            如果用户要画可识别的既有角色（例如哆啦A梦、多啦A梦、Doraemon 这类已有影视、动漫、漫画或游戏角色），必须在 subjects 中用名字、常见中英文别名及官方造型搜索词标记它，并先以网上的参考图确定外观。即使主 Agent 的说明已省略名字，也从用户原始要求识别。原创角色不要加入 subjects。aliases 优先填写可核对的原文全名或常用外文全名，避免泛称。
            对于已知角色，只在 name、aliases 和 query 中写名字。prompt 改用“参考图中的角色”等称呼，写明保留的造型特征和要修改的动作或场景。既有产品、公开景点等可在 reference_query 给出一条短查询，其余情况填 null。
            只输出 JSON，格式为 {"prompt":"画面描述","subjects":[{"name":"角色名","aliases":["常见别名"],"query":"角色名 官方 造型"}],"reference_query":null}。没有既有角色时 subjects 必须是空数组。无需解释。
        """.trimIndent() }

    }
}

internal class ImageCreationAgent(private val model: CreativeAgentModel) {
    suspend fun run(task: ImageReferencePlanner.PreparedTask, format: MediaModelSettings.ImageFormat,
                    client: MediaGenerationClient, onGenerate: () -> Unit): MediaGenerationClient.ImageResult {
        val inventory = task.references.indices.joinToString("、") { "参考图 ${it + 1}" }
        val mode = if (inventory.isEmpty()) "本轮是文生图。" else "参考图已经选好。可用图片为 $inventory。"
        val rewritten = model(INSTRUCTIONS, "$mode\n\n画面要求\n${task.description}")
        val prompt = CreativeAgentText.prompt(rewritten, omitting = task.names)
        if (prompt.isEmpty()) throw MediaGenerationClient.Failure("生图 Agent 没有准备好可用的画面描述。")
        currentCoroutineContext().ensureActive()
        onGenerate()
        return client.image(prompt, task.references, format, task.transparent)
    }

    private companion object {
        val INSTRUCTIONS: String
            get() = AppLocalization.prompt("creation.image") { """
            你是 纸蝴蝶生图子 Agent。把主 Agent 的画面要求整理成最终生图提示词。用户原本的主体、动作、构图、场景和风格都要保留。
            有参考图时用“参考图 1 中的角色”等指代，描述要保留的画面特征以及用户要求修改的部分。不要输出角色专名、素材标题、地址或解释。仅输出最终画面描述。
        """.trimIndent() }
    }
}

internal class VideoCreationAgent(private val model: CreativeAgentModel) {
    suspend fun submit(
        request: String,
        brief: String,
        references: List<MediaGenerationClient.VideoReference>,
        client: MediaGenerationClient,
        onSubmit: () -> Unit
    ): SubmittedVideoTask {
        val types = references.joinToString("、") { it.kind.name.lowercase(Locale.ROOT) }
        val input = "用户原始要求\n${request.take(2_000)}\n\n主 Agent 提供的画面说明\n${brief.take(2_000)}\n\n参考素材类型 $types"
        val prompt = CreativeAgentText.prompt(model(INSTRUCTIONS, input), omitting = emptyList())
        if (prompt.isEmpty()) throw MediaGenerationClient.Failure("视频 Agent 没有准备好可用的镜头描述。")
        val parameters = "$request\n$brief"
        val duration = Regex("""(?<![0-9-])(?:1[0-5]|[4-9])(?=\s*(?:秒|seconds?\b|s\b))""", RegexOption.IGNORE_CASE)
            .find(parameters)?.value?.toIntOrNull() ?: 5
        val ratio = Regex("16:9|9:16|1:1|4:3|3:4|21:9").find(parameters)?.value
            ?: if ("竖版" in parameters || "竖屏" in parameters) "9:16" else "16:9"
        val silent = Regex("""静音|无声|不要(?:音频|配乐|声音)|\b(?:silent|no audio)\b""", RegexOption.IGNORE_CASE)
            .containsMatchIn(parameters)
        currentCoroutineContext().ensureActive()
        onSubmit()
        return client.submitVideo(prompt, references, ratio, duration, generateAudio = !silent)
    }

    private companion object {
        val INSTRUCTIONS: String
            get() = AppLocalization.prompt("creation.video") { "你是 纸蝴蝶视频子 Agent。根据用户的目标和画面素材写简明的生成提示词。明确动作顺序、镜头运动、环境和用户要求的声音，保留明确指定的限制。使用图、视频或音频参考时，按输入顺序指明用法。已有参考画面的主体用“参考图中的主体”指代。只输出可交给视频模型的镜头描述，不要输出链接、分析或解释。" }
    }
}

private object CreativeAgentText {
    private fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

    fun key(text: String): String = normalize(text).lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)

    fun json(text: String): String = text.trim()
        .replace(Regex("""^\x60{3}(?:json)?\s*|\s*\x60{3}$""", RegexOption.IGNORE_CASE), "")

    fun prompt(text: String, omitting: List<String>): String {
        val visual = normalize(json(text).replace(Regex("""https?://[^\s，。；]+""", RegexOption.IGNORE_CASE), ""))
        val aliases = omitting.map { normalize(it).trim() }.filter(String::isNotEmpty).distinct().sortedByDescending(String::length)
        val result = aliases.fold(visual) { description, alias ->
            description.replace(alias, "参考图中的角色", ignoreCase = true)
        }.trim()
        val normalized = key(result)
        if (normalized.isEmpty() || normalized in setOf("none", "null") ||
            aliases.map(::key).any { it.isNotEmpty() && it in normalized }) return ""
        return result.take(1_500)
    }
}
