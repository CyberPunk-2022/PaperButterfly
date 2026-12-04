package com.xhyyxl.paperbutterfly.domain

import java.text.NumberFormat
import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.round

sealed interface ChatWidget {
    val title: String
    val note: String?
    val plainText: String

    @Serializable
    data class Profile(
        override val title: String,
        val summary: String,
        val rows: List<Row>,
        val portrait: Portrait? = null
    ) : ChatWidget {
        @Serializable data class Row(val label: String, val value: String)
        @Serializable data class Portrait(val query: String, val aliases: List<String>? = null)

        override val note: String? get() = null
        override val plainText: String get() = (listOf(title, summary) + rows.map { "${it.label} ${it.value}" }).joinToString("\n")

        internal fun isValid(): Boolean =
            validLabel(title, 64) && validLabel(summary, 220) && rows.size in 1..8 &&
                rows.all { validLabel(it.label, 22) && validLabel(it.value, 120) } &&
                rows.map { it.label.trim().lowercase(Locale.ROOT) }.distinct().size == rows.size

        val portraitQuery: String?
            get() {
                val request = portrait ?: return null
                if (!validLabel(request.query, 140) || "://" in request.query ||
                    request.aliases.orEmpty().size > 3 ||
                    request.aliases.orEmpty().any { !validLabel(it, 64) }) return null
                val queryWords = words(request.query)
                return request.query.takeIf {
                    names().any { name -> queryWords.windowed(name.size).any { it == name } }
                }
            }

        val portraitSourceQuery: String get() = "$title 百科"

        fun namesSubject(text: String): Boolean {
            val terms = words(text)
            return names().any { name -> terms.windowed(name.size).any { it == name } }
        }

        fun isSubjectPageTitle(text: String): Boolean = words(text.substringBefore(" - ").substringBefore(" | ")) in names()

        fun identifiesPortrait(image: ChatWebImage): Boolean {
            val fileName = ChatWebImage.secureUrl(image.url)?.path?.substringAfterLast('/')?.substringBeforeLast('.')
            return listOfNotNull(image.title, fileName).any { descriptor ->
                val words = words(descriptor)
                names().any { name ->
                    words.take(name.size) == name && words.drop(name.size).all { term ->
                        term.all(Char::isDigit) || term in portraitSuffixes
                    }
                }
            }
        }

        fun portraits(page: WebPageFetchResult): List<ChatWebImage> {
            val names = names()
            val namesSubject = namesSubject(page.documentText.orEmpty().take(1_200))
            val nameParts = names.filter { it.size > 1 }.flatten()
                .filter { it.length >= 5 && it.all { char -> char in 'a'..'z' } }.toSet()
            return page.images.filter { image ->
                if (identifiesPortrait(image)) return@filter true
                if (image.title == null && namesSubject && image.url == page.leadImageUrl &&
                    page.title?.let(::isSubjectPageTitle) == true) return@filter true
                val file = ChatWebImage.secureUrl(image.url)?.path?.substringAfterLast('/')?.substringBeforeLast('.')
                val terms = words(file.orEmpty())
                image.title == null && namesSubject && terms.firstOrNull() in nameParts && terms.drop(1).all {
                    it.all(Char::isDigit) || it in portraitSuffixes
                }
            }
        }

        private fun names(): List<List<String>> = (listOf(title) + portrait?.aliases.orEmpty().take(3))
            .map(::words).filter { it.isNotEmpty() && it.sumOf(String::length) >= 3 }

        companion object {
            private val marks = Regex("""\p{M}+""")
            private val separators = Regex("""[^\p{L}\p{N}]+""")
            private val portraitSuffixes = setOf(
                "full", "large", "small", "thumb", "thumbnail", "image", "photo", "portrait", "official", "screenshot",
                "jpg", "jpeg", "png", "webp", "头像", "剧照", "立绘", "角色图", "画像"
            )

            private fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace(marks, "").lowercase(Locale.ROOT).split(separators).filter { it.isNotEmpty() }

        }
    }

    @Serializable
    data class Comparison(
        override val title: String,
        override val note: String? = null,
        val unit: String? = null,
        val series: List<String>,
        val groups: List<Group>
    ) : ChatWidget {
        @Serializable
        data class Group(val label: String, val values: List<Double>)

        internal fun isValid(): Boolean =
            validLabel(title) && (note == null || validLabel(note, 180)) && (unit?.length ?: 0) <= 12 &&
                series.size in 1..4 && series.all { validLabel(it) } && groups.size in 1..8 &&
                groups.all { group ->
                    validLabel(group.label) && group.values.size == series.size &&
                        group.values.all { it in 0.0..LIMIT }
                }

        override val plainText: String
            get() = (listOf(title) + groups.map { group ->
                (listOf(group.label) + series.zip(group.values).map { (label, value) ->
                    "$label ${formatted(value, unit)}"
                }).joinToString(" · ")
            } + listOfNotNull(note)).joinToString("\n")
    }

    data class Calculator(
        override val title: String,
        override val note: String?,
        val inputs: List<Input>,
        val outputs: List<Output>
    ) : ChatWidget {
        @Serializable
        data class Input(
            val id: String,
            val label: String,
            val value: Double,
            val min: Double? = null,
            val max: Double? = null,
            val options: List<Option>? = null,
            val step: Double? = null
        ) {
            @Serializable
            data class Option(val label: String, val value: Double)

            fun accepts(number: Double): Boolean = validNumber(number) &&
                (options?.any { it.value == number } ?: (number in (min ?: -LIMIT)..(max ?: LIMIT)))

            val sliderSteps: Int?
                get() {
                    if (step == null || min == null || max == null || step <= 0 || max <= min) return null
                    val distance = (max - min) / step
                    val steps = round(distance)
                    return steps.takeIf { it in 1.0..1000.0 && abs(distance - it) < 0.000001 }?.toInt()
                }

            fun sliderPosition(number: Double): Double? {
                val count = sliderSteps ?: return null
                return round((number - requireNotNull(min)) / requireNotNull(step)).coerceIn(0.0, count.toDouble())
            }

            fun sliderValue(position: Double): Double? {
                val count = sliderSteps ?: return null
                if (!position.isFinite()) return null
                val tick = round(position).coerceIn(0.0, count.toDouble())
                return if (tick == count.toDouble()) max else requireNotNull(min) + tick * requireNotNull(step)
            }

            internal fun isValid(): Boolean {
                if (!inputId.matches(id) || !validLabel(label) || !accepts(value)) return false
                if (options != null) {
                    return min == null && max == null && step == null && options.size in 1..8 &&
                        options.all { validLabel(it.label) && validNumber(it.value) } &&
                        options.map { if (it.value == 0.0) 0.0 else it.value }.toSet().size == options.size
                }
                if (min != null && !validNumber(min) || max != null && !validNumber(max)) return false
                if (step == null) return true
                if (min == null || sliderSteps == null) return false
                val position = (value - min) / step
                return abs(position - round(position)) < 0.000001
            }
        }

        data class Output(val label: String, val unit: String?, val expression: Expression)

        override val plainText: String
            get() {
                val initialValues = inputs.associate { it.id to it.value }
                val inputLines = inputs.map { input ->
                    val value = input.options?.firstOrNull { it.value == input.value }?.label ?: formatted(input.value)
                    "${input.label} $value"
                }
                val outputLines = outputs.map { output ->
                    val value = output.expression.evaluate(initialValues)?.let { formatted(it, output.unit) } ?: "—"
                    "${output.label} $value"
                }
                return (listOf(title) + inputLines + outputLines + listOfNotNull(note)).joinToString("\n")
            }
    }

    sealed interface Expression {
        fun evaluate(inputs: Map<String, Double>): Double?

        data class Number(val value: Double) : Expression {
            override fun evaluate(inputs: Map<String, Double>): Double = value
        }

        data class Input(val id: String) : Expression {
            override fun evaluate(inputs: Map<String, Double>): Double? = inputs[id]
        }

        data class Binary(val operation: Operation, val left: Expression, val right: Expression) : Expression {
            override fun evaluate(inputs: Map<String, Double>): Double? {
                val a = left.evaluate(inputs) ?: return null
                val b = right.evaluate(inputs) ?: return null
                val result = when (operation) {
                    Operation.ADD -> a + b
                    Operation.SUB -> a - b
                    Operation.MUL -> a * b
                    Operation.DIV -> if (b != 0.0) a / b else return null
                }
                return result.takeIf(::validNumber)
            }
        }

        enum class Operation { ADD, SUB, MUL, DIV }
    }

    @Serializable
    private data class Header(val version: Int, val type: String)

    @Serializable
    private data class CalculatorPayload(
        val title: String,
        val note: String? = null,
        val inputs: List<Calculator.Input>,
        val outputs: List<Output>
    ) {
        @Serializable
        data class Output(val label: String, val unit: String? = null, @SerialName("expr") val expression: JsonElement)

        fun toWidget(): Calculator? {
            val ids = inputs.map { it.id }.toSet()
            if (!validLabel(title) || (note != null && !validLabel(note, 180)) ||
                inputs.size !in 1..6 || ids.size != inputs.size || inputs.any { !it.isValid() } ||
                outputs.size !in 1..6
            ) return null
            val decodedOutputs = outputs.map { output ->
                if (!validLabel(output.label) || (output.unit?.length ?: 0) > 12) return null
                val expression = decodeExpression(output.expression, ids) ?: return null
                Calculator.Output(output.label, output.unit, expression)
            }
            return Calculator(title, note, inputs, decodedOutputs)
        }
    }

    companion object {
        const val FENCE = "```widget"
        const val OPENUI_FENCE = "```openui-lang"
        const val UNAVAILABLE_TEXT = "暂时无法显示这张卡片。"

        fun isCardFencePrefix(line: String): Boolean =
            line.isNotEmpty() && (FENCE.startsWith(line) || OPENUI_FENCE.startsWith(line))

        fun markdownFence(line: String): String? {
            val symbol = line.firstOrNull()
            if (symbol != '`' && symbol != '~') return null
            return line.takeWhile { it == symbol }.takeIf { it.length >= 3 }
        }

        fun closesMarkdownFence(line: String, opening: String): Boolean =
            line.startsWith(opening) && line.all { it == opening.first() }

        private const val LIMIT = 1_000_000_000_000.0
        internal val inputId = Regex("[a-zA-Z][a-zA-Z0-9_]{0,23}")
        private val json = Json { ignoreUnknownKeys = true }

        fun decode(text: String): ChatWidget? {
            if (text.length > 12_000 || text.toByteArray(Charsets.UTF_8).size > 12_000) return null
            return try {
                val header = json.decodeFromString<Header>(text)
                if (header.version == 2 && header.type == "image_cards") {
                    return json.decodeFromString<ChatImageCards>(text).takeIf { it.isValid() }
                }
                if (header.version == 2 && header.type == "dashboard") {
                    return ChatDashboard.decode(json.parseToJsonElement(text), json)
                }
                if (header.version == 2 && header.type == "profile") {
                    return json.decodeFromString<Profile>(text).takeIf { it.isValid() }
                }
                if (header.version != 1) return null
                when (header.type) {
                    "comparison_chart" -> json.decodeFromString<Comparison>(text).takeIf { it.isValid() }
                    "calculator" -> json.decodeFromString<CalculatorPayload>(text).toWidget()
                    else -> null
                }
            } catch (_: IllegalArgumentException) {
                null
            }
        }

        internal fun decodeSection(type: String, element: JsonObject): ChatWidget? = when (type) {
            "comparison_chart" -> json.decodeFromJsonElement<Comparison>(element).takeIf { it.isValid() }
            "calculator" -> json.decodeFromJsonElement<CalculatorPayload>(element).toWidget()
            else -> null
        }

        private fun decodeExpression(node: JsonElement, ids: Set<String>, depth: Int = 0): Expression? {
            if (depth > 6) return null
            if (node is JsonPrimitive) {
                if (node.isString) return node.content.takeIf { it in ids }?.let { Expression.Input(it) }
                return node.doubleOrNull?.takeIf(::validNumber)?.let { Expression.Number(it) }
            }
            val obj = node as? JsonObject ?: return null
            val operation = when ((obj["op"] as? JsonPrimitive)?.content) {
                "add" -> Expression.Operation.ADD
                "sub" -> Expression.Operation.SUB
                "mul" -> Expression.Operation.MUL
                "div" -> Expression.Operation.DIV
                else -> return null
            }
            val args = obj["args"] as? JsonArray ?: return null
            if (args.size != 2) return null
            val left = decodeExpression(args[0], ids, depth + 1) ?: return null
            val right = decodeExpression(args[1], ids, depth + 1) ?: return null
            return Expression.Binary(operation, left, right)
        }

        fun formatted(number: Double, unit: String? = null): String {
            val value = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 4 }.format(number)
            return when (unit) {
                null, "" -> value
                "¥", "$", "€", "£" -> unit + value
                else -> "$value $unit"
            }
        }

        fun replacingFences(markdown: String, isStreaming: Boolean = false, openUISummary: (String) -> String? = { null }): String {
            if (!isStreaming && !markdown.contains(FENCE) && !markdown.contains(OPENUI_FENCE)) return markdown
            val lines = mutableListOf<String>()
            var outerFence: String? = null
            var cardFence: String? = null
            val body = mutableListOf<String>()
            val source = markdown.split("\n")
            for ((index, line) in source.withIndex()) {
                val marker = line.trim()
                val opening = outerFence
                if (cardFence != null) {
                    if (marker == "```") {
                        val program = body.joinToString("\n")
                        val snapshot = if (cardFence == FENCE) decode(program)?.plainText else openUISummary(program)
                        lines.add(snapshot ?: UNAVAILABLE_TEXT)
                        cardFence = null
                        body.clear()
                    } else {
                        body.add(line)
                    }
                } else if (opening != null) {
                    lines.add(line)
                    if (closesMarkdownFence(marker, opening)) outerFence = null
                } else if (marker == FENCE || marker == OPENUI_FENCE) {
                    cardFence = marker
                } else if (!(isStreaming && index == source.lastIndex && isCardFencePrefix(marker))) {
                    outerFence = markdownFence(marker)
                    lines.add(line)
                }
            }
            if (cardFence != null && !isStreaming) lines.add(UNAVAILABLE_TEXT)
            return lines.joinToString("\n")
        }

        internal fun validNumber(number: Double): Boolean = number in -LIMIT..LIMIT

        internal fun validLabel(value: String, max: Int = 64): Boolean =
            value.isNotBlank() && value.codePointCount(0, value.length) <= max &&
                value.none { it in "\r\n\u000B\u000C\u0085\u2028\u2029" }

    }
}
