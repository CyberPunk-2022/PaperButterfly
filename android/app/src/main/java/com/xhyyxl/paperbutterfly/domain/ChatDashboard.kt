package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.domain.ChatWidget.Companion.formatted
import com.xhyyxl.paperbutterfly.domain.ChatWidget.Companion.inputId
import com.xhyyxl.paperbutterfly.domain.ChatWidget.Companion.validLabel
import com.xhyyxl.paperbutterfly.domain.ChatWidget.Companion.validNumber
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

data class ChatDashboard(
    override val title: String,
    override val note: String?,
    val sections: List<Section>
) : ChatWidget {
    override val plainText: String
        get() = (listOf(title) + sections.map { it.plainText } + listOfNotNull(note)).joinToString("\n\n")

    sealed interface Section {
        val plainText: String

        data class Card(val widget: ChatWidget) : Section {
            override val plainText get() = widget.plainText
        }
    }

    @Serializable
    data class Metrics(val title: String, val items: List<Item>) : Section {
        @Serializable
        data class Item(val label: String, val value: String, val detail: String? = null)

        internal fun isValid() = validLabel(title) && items.size in 1..6 && items.all {
            validLabel(it.label) && validLabel(it.value, 32) && (it.detail == null || validLabel(it.detail, 80))
        }

        override val plainText: String
            get() = (listOf(title) + items.map { listOfNotNull(it.label, it.value, it.detail).joinToString(" · ") }).joinToString("\n")
    }

    @Serializable
    data class Trend(
        val title: String,
        val unit: String? = null,
        val labels: List<String>,
        val series: List<Series>
    ) : Section {
        @Serializable
        data class Series(val name: String, val values: List<Double>)

        internal fun isValid() = validLabel(title) && (unit?.length ?: 0) <= 12 &&
            labels.size in 2..24 && labels.all { validLabel(it, 24) } && series.size in 1..4 &&
            series.all { validLabel(it.name) && it.values.size == labels.size && it.values.all(::validNumber) }

        val bounds: ClosedFloatingPointRange<Double>
            get() {
                val lower = series.minOf { it.values.min() }
                val upper = series.maxOf { it.values.max() }
                if (lower != upper) return lower..upper
                val padding = maxOf(1.0, kotlin.math.abs(lower) * 0.1)
                return (lower - padding)..(upper + padding)
            }

        override val plainText: String
            get() = (listOf(title) + labels.mapIndexed { index, label ->
                (listOf(label) + series.map { "${it.name} ${formatted(it.values[index], unit)}" }).joinToString(" · ")
            }).joinToString("\n")
    }

    data class Tabs(val title: String, val tabs: List<Pane>) : Section {
        data class Pane(val label: String, val sections: List<Section>)

        override val plainText: String
            get() = (listOf(title) + tabs.map { pane ->
                (listOf(pane.label) + pane.sections.map { it.plainText }).joinToString("\n")
            }).joinToString("\n\n")
    }

    @Serializable
    data class Form(val title: String, val fields: List<Field>) : Section {
        @Serializable
        data class Field(
            val id: String,
            val label: String,
            val kind: Kind,
            val value: String,
            val required: Boolean? = null,
            val options: List<Option>? = null
        ) {
            @Serializable
            enum class Kind {
                @SerialName("text") TEXT,
                @SerialName("number") NUMBER,
                @SerialName("select") SELECT,
                @SerialName("toggle") TOGGLE
            }

            @Serializable
            data class Option(val label: String, val value: String)

            internal fun isValid(): Boolean {
                if (!inputId.matches(id) || !validLabel(label)) return false
                if (kind == Kind.SELECT) {
                    if (options == null || options.size !in 1..8 || options.map { it.value }.toSet().size != options.size ||
                        options.any { !validLabel(it.label) || !validLabel(it.value) }
                    ) return false
                } else if (options != null) {
                    return false
                }
                return (value.isEmpty() && (kind == Kind.TEXT || kind == Kind.NUMBER)) || exportValue(value) != null
            }

            internal fun exportValue(raw: String): JsonElement? {
                if (raw.codePointCount(0, raw.length) > 400 || raw.toByteArray(Charsets.UTF_8).size > 1200) return null
                return when (kind) {
                    Kind.TEXT -> if (required == true && raw.isBlank()) null else JsonPrimitive(raw)
                    Kind.NUMBER -> {
                        if (raw.isEmpty()) return if (required == true) null else JsonNull
                        raw.takeIf(decimal::matches)?.toDoubleOrNull()?.takeIf(::validNumber)?.let { number ->
                            val integer = number.toLong()
                            if (integer.toDouble() == number) JsonPrimitive(integer) else JsonPrimitive(number)
                        }
                    }
                    Kind.SELECT -> if (options?.any { it.value == raw } == true) JsonPrimitive(raw) else null
                    Kind.TOGGLE -> raw.toBooleanStrictOrNull()?.let(::JsonPrimitive)
                }
            }

            companion object {
                private val decimal = Regex("""[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?""")
            }
        }

        val initialValues: Map<String, String>
            get() = fields.associate { it.id to it.value }

        internal fun isValid() = validLabel(title) && fields.size in 1..6 &&
            fields.map { it.id }.toSet().size == fields.size && fields.all { it.isValid() }

        fun configurationJson(values: Map<String, String>): String? {
            val entries = fields.associate { field ->
                field.id to (field.exportValue(values[field.id] ?: field.value) ?: return null)
            }
            return formattingJson.encodeToString(JsonObject.serializer(), JsonObject(entries.toSortedMap()))
        }

        override val plainText: String
            get() = (listOf(title) + fields.map { field ->
                val label = field.options?.firstOrNull { it.value == field.value }?.label ?: field.value
                "${field.label} · $label"
            }).joinToString("\n")
    }

    companion object {
        private val formattingJson = Json { prettyPrint = true }

        internal fun decode(element: JsonElement, json: Json): ChatDashboard? {
            val root = element as? JsonObject ?: return null
            val title = root.string("title")?.takeIf { validLabel(it) } ?: return null
            val rawNote = root["note"]
            val note = root.string("note")
            if (rawNote != null && rawNote !is JsonNull && (note == null || !validLabel(note, 180))) return null
            val sections = decodeSections(root["sections"], json, allowTabs = true) ?: return null
            val sectionCount = sections.size + sections.filterIsInstance<Tabs>().sumOf { group ->
                group.tabs.sumOf { it.sections.size }
            }
            return if (sectionCount <= 24) ChatDashboard(title, note, sections) else null
        }

        private fun decodeSections(value: JsonElement?, json: Json, allowTabs: Boolean): List<Section>? {
            val array = value as? JsonArray ?: return null
            val maximum = if (allowTabs) 6 else 4
            if (array.size !in 1..maximum) return null
            return array.map { element ->
                val section = element as? JsonObject ?: return null
                val type = section.string("type") ?: return null
                val decoded = when (type) {
                    "comparison_chart", "calculator" -> ChatWidget.decodeSection(type, section)?.let { Section.Card(it) }
                    "metrics" -> json.decodeFromJsonElement<Metrics>(section).takeIf { it.isValid() }
                    "trend" -> json.decodeFromJsonElement<Trend>(section).takeIf { it.isValid() }
                    "flowchart" -> json.decodeFromJsonElement<ChatFlowchart>(section).takeIf { it.isValid() }
                    "form" -> json.decodeFromJsonElement<Form>(section).takeIf { it.isValid() }
                    "tabs" -> if (allowTabs) decodeTabs(section, json) else null
                    else -> null
                }
                decoded ?: return null
            }
        }

        private fun decodeTabs(value: JsonObject, json: Json): Tabs? {
            val title = value.string("title")?.takeIf { validLabel(it) } ?: return null
            val tabs = value["tabs"] as? JsonArray ?: return null
            if (tabs.size !in 2..4) return null
            val panes = tabs.map { element ->
                val pane = element as? JsonObject ?: return null
                val label = pane.string("label")?.takeIf { validLabel(it, 24) } ?: return null
                val sections = decodeSections(pane["sections"], json, allowTabs = false) ?: return null
                Tabs.Pane(label, sections)
            }
            return Tabs(title, panes).takeIf { panes.map { it.label }.toSet().size == panes.size }
        }

        private fun JsonObject.string(key: String): String? =
            (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    }
}
