package com.xhyyxl.paperbutterfly.domain

import android.content.Context
import io.ktor.client.HttpClient
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.util.Base64
import java.util.UUID

data class MediaModelSettings(val baseUrl: String, val model: String) {
    @Serializable
    enum class ImageFormat {
        @SerialName("ark") ARK,
        @SerialName("openai_compatible") OPENAI_COMPATIBLE
    }

    val endpoint: String? get() {
        val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return null
        return uri.toASCIIString().takeIf {
            uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty() &&
                uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
        }
    }

    companion object {
        const val ARK_BASE_URL = "https://ark.cn-beijing.volces.com/api/v3"
        const val IMAGE_CREDENTIAL_ID = "00000000-0000-4000-8000-000000004a11"
        const val VIDEO_CREDENTIAL_ID = "00000000-0000-4000-8000-000000004a12"
        const val DEFAULT_IMAGE_MODEL = "doubao-seedream-5-5-261028"
        const val DEFAULT_VIDEO_MODEL = "doubao-seedance-2-5-260628"
    }
}

@Serializable
data class CreatedMedia(val kind: Kind, val remoteUrl: String?, val id: String = UUID.randomUUID().toString()) {
    enum class Kind { IMAGE, VIDEO }
}

@Serializable
data class SubmittedVideoTask(val id: String, val endpoint: String)

internal class MediaPreferences(context: Context) {
    @Serializable
    private data class Credential(val endpoint: String, val key: String)

    private val prefs = context.getSharedPreferences("creation_models", Context.MODE_PRIVATE)

    fun settings(kind: CreatedMedia.Kind) = MediaModelSettings(
        prefs.getString("${kind.name}.base_url", null) ?: MediaModelSettings.ARK_BASE_URL,
        prefs.getString("${kind.name}.model", null).orEmpty()
    )

    fun save(kind: CreatedMedia.Kind, settings: MediaModelSettings, format: MediaModelSettings.ImageFormat) {
        prefs.edit().putString("${kind.name}.base_url", settings.baseUrl)
            .putString("${kind.name}.model", settings.model).apply {
                if (kind == CreatedMedia.Kind.IMAGE) putString("image_format", format.name)
            }.apply()
    }

    fun imageFormat(): MediaModelSettings.ImageFormat = MediaModelSettings.ImageFormat.entries.firstOrNull {
        it.name == prefs.getString("image_format", null)
    } ?: MediaModelSettings.ImageFormat.ARK

    fun credentialId(kind: CreatedMedia.Kind): String = if (kind == CreatedMedia.Kind.IMAGE) {
        MediaModelSettings.IMAGE_CREDENTIAL_ID
    } else MediaModelSettings.VIDEO_CREDENTIAL_ID

    fun credential(key: String, endpoint: String): String = Json.encodeToString(Credential.serializer(), Credential(endpoint, key))

    fun key(stored: String?, settings: MediaModelSettings): String? {
        val credential = stored?.let { runCatching { Json.decodeFromString(Credential.serializer(), it) }.getOrNull() }
        return credential?.key?.takeIf { credential.endpoint == settings.endpoint }
    }
}

internal class MediaGenerationClient(
    settings: MediaModelSettings,
    apiKey: String,
    private val client: HttpClient = transport
) {
    class Failure(message: String) : Exception(message)

    sealed interface ImageResult {
        data class Link(val url: String) : ImageResult
        data class Bytes(val data: ByteArray) : ImageResult
    }

    enum class ReferenceKind(val field: String, val role: String) {
        IMAGE("image_url", "reference_image"), VIDEO("video_url", "reference_video"), AUDIO("audio_url", "reference_audio")
    }

    data class VideoReference(val kind: ReferenceKind, val value: String)

    sealed interface VideoState {
        data object Queued : VideoState
        data object Running : VideoState
        data class Succeeded(val url: String) : VideoState
        data class Failed(val message: String) : VideoState
    }

    private val endpoint = settings.endpoint ?: throw Failure("创作服务的 Base URL 必须是有效的 HTTPS 地址。")
    private val model = settings.model.trim()
    private val key = apiKey.trim()

    init {
        if (model.isEmpty() || key.isEmpty()) throw Failure("请先在设置中填写创作模型 ID 和 API Key。")
    }

    suspend fun image(prompt: String, references: List<String>, format: MediaModelSettings.ImageFormat, transparent: Boolean): ImageResult {
        val body = buildJsonObject {
            put("model", model)
            put("prompt", prompt)
            when (format) {
                MediaModelSettings.ImageFormat.ARK -> {
                    put("size", "2K")
                    put("response_format", "url")
                    put("output_format", "png")
                    put("stream", false)
                    put("watermark", true)
                    if (transparent) put("background", "transparent")
                    when (references.size) {
                        0 -> Unit
                        1 -> put("image", references.single())
                        else -> put("image", JsonArray(references.map(::JsonPrimitive)))
                    }
                }
                MediaModelSettings.ImageFormat.OPENAI_COMPATIBLE -> {
                    if (references.isNotEmpty()) throw Failure("当前生图接口仅支持文字输入，请在设置中选择支持参考图的接口。")
                    put("size", "1024x1024")
                }
            }
        }
        val payload = request("images/generations", body)
        val item = (payload["data"] as? JsonArray)?.firstOrNull() as? JsonObject
        resultUrl(item?.value("url"))?.let { return ImageResult.Link(it) }
        val bytes = item?.value("b64_json")?.takeIf(String::isNotEmpty)?.let { encoded ->
            runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
        }
        if (bytes != null && bytes.isNotEmpty()) return ImageResult.Bytes(bytes)
        throw Failure(errorMessage(item ?: payload, "生图服务没有返回可用图片。"))
    }

    suspend fun submitVideo(prompt: String, references: List<VideoReference>, ratio: String, duration: Int, generateAudio: Boolean): SubmittedVideoTask {
        val text = buildJsonObject { put("type", "text"); put("text", prompt) }
        val content = listOf(text) + references.map { reference ->
            buildJsonObject {
                put("type", reference.kind.field)
                put(reference.kind.field, buildJsonObject { put("url", reference.value) })
                put("role", reference.kind.role)
            }
        }
        val payload = request("contents/generations/tasks", buildJsonObject {
            put("model", model)
            put("content", JsonArray(content))
            put("generate_audio", generateAudio)
            put("ratio", ratio)
            put("duration", duration)
            put("watermark", false)
        })
        val id = payload.value("id")?.takeIf(taskId::matches) ?: throw Failure("视频服务没有返回有效的任务 ID。")
        return SubmittedVideoTask(id, endpoint)
    }

    suspend fun videoState(task: SubmittedVideoTask): VideoState {
        if (task.endpoint != endpoint || !taskId.matches(task.id)) throw Failure("请恢复提交任务时的视频 Base URL，再查询视频结果。")
        val payload = request("contents/generations/tasks/${task.id}")
        return when (payload.value("status")) {
            "queued" -> VideoState.Queued
            "running" -> VideoState.Running
            "succeeded" -> resultUrl((payload["content"] as? JsonObject)?.value("video_url"))?.let { VideoState.Succeeded(it) }
                ?: VideoState.Failed("任务已完成，但服务没有返回视频地址。")
            "failed", "expired", "cancelled", "canceled" -> VideoState.Failed(errorMessage(payload, "视频任务失败、已取消或已过期。"))
            else -> throw Failure("视频服务返回了未知的任务状态。")
        }
    }

    private suspend fun request(path: String, body: JsonObject? = null): JsonObject {
        val url = "${endpoint.trimEnd('/')}/$path"
        val response = if (body == null) client.get(url) {
            header(HttpHeaders.Authorization, "Bearer $key")
        } else client.post(url) {
            header(HttpHeaders.Authorization, "Bearer $key")
            header(HttpHeaders.ContentType, "application/json")
            setBody(body.toString())
        }
        val raw = response.bodyAsText()
        val payload = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if (response.status.value !in 200..299) {
            throw Failure(errorMessage(payload, "创作服务请求失败（HTTP ${response.status.value}）。"))
        }
        return payload ?: throw Failure("创作服务响应格式无效。")
    }

    private fun errorMessage(payload: JsonObject?, fallback: String): String =
        (payload?.get("error") as? JsonObject)?.value("message")?.takeIf { it.isNotEmpty() }
            ?.replace(key, "[已隐藏]")?.take(240) ?: fallback

    private fun JsonObject.value(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun resultUrl(raw: String?): String? = raw?.let { ChatWebImage.secureUrl(it)?.toASCIIString() }

    private companion object {
        val taskId = Regex("[A-Za-z0-9_-]{1,128}")
        val transport = HttpClient(Android) {
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                requestTimeoutMillis = 180_000
                socketTimeoutMillis = 180_000
            }
        }
    }
}
