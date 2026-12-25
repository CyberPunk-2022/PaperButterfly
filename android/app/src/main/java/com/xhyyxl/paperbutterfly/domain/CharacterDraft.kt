package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.localization.appText
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

/** The model can only propose text. Photos, bindings and confirmation belong to the client. */
@Serializable
data class CharacterDraft(
    val name: String, val setting: String, val greeting: String, val scene: String,
    val behaviorGuidelines: String, val storyOutline: String
) {
    val summary get() = appText("已拟好角色草稿，可以预览并修改。", "Your character draft is ready to review and edit.")
    val historyText get() = "\n[create_character draft]\n" + Json.encodeToString(this)

    companion object {
        const val TOOL = "create_character"
        internal val required = listOf("name", "setting", "greeting")
        internal val fields = required.toSet() + setOf("scene", "behaviorGuidelines", "storyOutline")
        internal fun argumentLimit(tool: String) = if (tool == TOOL) 16_384 else 2_048

        fun parse(arguments: String): CharacterDraft? {
            if (arguments.encodeToByteArray().size > argumentLimit(TOOL)) return null
            val raw = runCatching { Json.parseToJsonElement(arguments) as? JsonObject }.getOrNull() ?: return null
            if (!fields.containsAll(raw.keys)) return null
            val values = raw.mapValues { (_, v) ->
                if (v !is JsonPrimitive || !v.isString) return null
                v.content.trim()
            }
            if (required.any { values[it].isNullOrEmpty() }) return null
            val name = values.getValue("name")
            if (name.codePointCount(0, name.length) > 80) return null
            return CharacterDraft(name, values.getValue("setting"), values.getValue("greeting"),
                values["scene"].orEmpty(), values["behaviorGuidelines"].orEmpty(), values["storyOutline"].orEmpty())
        }
    }
}
