package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.appText

import com.xhyyxl.paperbutterfly.localization.AppLocalization
import kotlinx.serialization.json.Json

class ChatCreationTools(
    imageConfigured: Boolean,
    videoConfigured: Boolean,
    internal val allowExecution: Boolean,
    private val run: suspend (Tool, String) -> Result
) {
    enum class Tool(val wireName: String, val kind: CreatedMedia.Kind, private val summary: String) {
        GENERATE_IMAGE("generate_image", CreatedMedia.Kind.IMAGE, "按需准备参考图，再把画面任务交给生图 Agent。"),
        GENERATE_VIDEO("generate_video", CreatedMedia.Kind.VIDEO, "委派给视频 Agent，根据文字规划并生成视频。"),
        ANIMATE_IMAGE("animate_image", CreatedMedia.Kind.VIDEO, "委派给视频 Agent，把用户提供、会话中最近一张或刚生成的图片做成视频。");

        internal fun definition() = WebResearchTool.function(wireName, appText(summary),
            mapOf("prompt" to appText("给创作 Agent 的任务说明。带上用户要求、前文设定及需要核对的角色身份，不含网页地址或无关对话，最多 450 字。")))
    }

    sealed interface Result {
        data object Generated : Result
        data class Message(val message: String) : Result
    }

    internal val tools = buildList {
        if (imageConfigured) add(Tool.GENERATE_IMAGE)
        if (videoConfigured) addAll(listOf(Tool.GENERATE_VIDEO, Tool.ANIMATE_IMAGE))
    }

    internal suspend fun execute(tool: Tool, arguments: String): Result {
        if (tool !in tools) return Result.Message(appText("当前没有配置该创作工具。"))
        if (!allowExecution) return Result.Message(appText("请先由用户明确提出创作请求。"))
        val fields = runCatching { Json.decodeFromString<Map<String, String>>(arguments) }.getOrNull()
        val prompt = fields?.get("prompt")?.trim()?.takeIf(String::isNotEmpty) ?: return Result.Message(appText("缺少画面描述。"))
        val description = prompt.replace(Regex("https?://[^\\s，。；]+", RegexOption.IGNORE_CASE), "").trim()
        if (description.isEmpty()) return Result.Message(appText("缺少画面描述。"))
        return run(tool, description.take(500))
    }

    internal companion object {
        val INSTRUCTIONS: String
            get() = AppLocalization.prompt("creation.tools") { "用户当前明确要生成图片或视频，或明确接受前文的创作提议时，先调用相应的创作工具，再根据工具结果回答。询问能力、讨论创作、引用材料或只要提示词时直接文字回答。把相关前文整理成任务说明。需要先画图再制作视频时，等生图成功后再调用 animate_image。生图任务会先按需搜索参考图，再交给生图 Agent 整理最终提示词。工具成功后 App 会展示成果，不要复述这些工具说明。" }
    }
}
