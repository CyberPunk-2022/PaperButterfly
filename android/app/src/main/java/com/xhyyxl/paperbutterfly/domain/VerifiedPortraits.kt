package com.xhyyxl.paperbutterfly.domain

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.util.Locale

internal object VerifiedPortraits {
    @Serializable
    private data class Entry(
        val name: String, val aliases: List<String>, val imageURL: String,
        val sourceURL: String, val sourceTitle: String,
    ) {
        val names: List<String> get() = (listOf(name) + aliases).map(::normalize)
        fun image(): ChatWebImage? =
            ChatWebImage(imageURL, sourceUrl = sourceURL, title = name, sourcePageTitle = sourceTitle, portraitFor = name)
    }

    @Volatile private var entries: List<Entry>? = null
    private val suffix = Regex("""\s*(?:的)?(?:官方角色图|角色图|图片|照片|图|剧照)$""")
    private val spaces = Regex("""\s+""")

    fun forImageQuery(context: Context, query: String): ChatWebImage? {
        val subject = normalize(query).replace(suffix, "")
        return catalog(context).firstOrNull { subject in it.names }?.image()
    }

    fun forIntroduction(context: Context, question: String): ChatWebImage? {
        val title = normalize(question)
        return catalog(context).firstOrNull { entry ->
            entry.names.any { name ->
                title in listOf("${name}是谁", "谁是$name", "介绍一下$name", "介绍$name", "请介绍一下$name")
            }
        }?.image()
    }

    private fun catalog(context: Context): List<Entry> =
        entries ?: synchronized(this) {
            entries ?: runCatching {
                context.assets.open("verified-portraits.json").bufferedReader().use {
                    Json.decodeFromString<List<Entry>>(it.readText())
                }
            }.getOrDefault(emptyList()).also { entries = it }
        }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
            .trim { it.isWhitespace() || it in "？?。！!" }.replace(spaces, " ")
}
