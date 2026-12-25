package com.xhyyxl.paperbutterfly.domain

import android.content.Context
import com.xhyyxl.paperbutterfly.localization.AppLocalization
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

/** The help skill exposes a topic index. The character skill describes a typed draft tool. */
class BundledSkill private constructor(
    private val summary: String,
    private val guidance: String,
    internal val topics: Map<String, String>
) {
    internal fun definition() = WebResearchTool.function(TOOL_NAME, summary,
        mapOf("name" to NAME, "topic" to topics.keys.sorted().joinToString(", ")))

    internal fun characterDefinition(): WebResearchTool? {
        if (topics.keys != CharacterDraft.fields) return null
        return WebResearchTool.function(CharacterDraft.TOOL, "$summary $guidance", topics, CharacterDraft.required)
    }

    internal fun read(arguments: String): String {
        val fields = runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull()
        val topic = (fields?.get("topic") as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (fields?.size != 2 || fields["name"] != JsonPrimitive(NAME) || topic !in topics) {
            return """{"error":"invalid_skill_or_topic"}"""
        }
        return "PaperButterfly (Android) · $topic\n$guidance\n\n${topics[topic]}"
    }

    companion object {
        internal const val TOOL_NAME = "read_skill"
        private const val NAME = "paperbutterfly-docs"
        private val guides = mutableMapOf<String, BundledSkill>()

        fun paperButterflyDocs(context: Context) = load(context, NAME)
        fun characterCreator(context: Context) = load(context, "character-creator")

        @Synchronized
        private fun load(context: Context, name: String): BundledSkill? {
            val path = "${AppLocalization.language.tag}/$name/SKILL.md"
            return guides.getOrPut(path) {
                val text = try {
                    context.assets.open(path).bufferedReader().use { it.readText() }
                } catch (_: IOException) { return null }
                parse(text, name) ?: return null
            }
        }

        // The only supported format is our single-line front matter and level-two topic headings.
        internal fun parse(markdown: String, name: String = NAME): BundledSkill? {
            val prefix = "---\nname: $name\ndescription: "
            val text = markdown.replace("\r\n", "\n")
            if (!text.startsWith(prefix)) return null
            val parts = text.removePrefix(prefix).split("\n---\n")
            if (parts.size != 2 || parts[0].isBlank()) return null
            val sections = parts[1].split("\n## ")
            val guidance = sections.first().trim()
            val topics = mutableMapOf<String, String>()
            for (section in sections.drop(1)) {
                val id = section.substringBefore('\n')
                val body = section.substringAfter('\n', "").trim()
                if (id.isEmpty() || body.isEmpty() || id in topics) return null
                topics[id] = body
            }
            if (topics.isEmpty() || guidance.isEmpty()) return null
            return BundledSkill(parts[0], guidance, topics)
        }
    }
}
