package com.xhyyxl.paperbutterfly.domain

import com.xhyyxl.paperbutterfly.domain.ChatWidget.Companion.validLabel
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatImageCards(
    override val title: String = "图片",
    val layout: Layout,
    val items: List<Item>,
    override val note: String? = null
) : ChatWidget {
    @Serializable
    enum class Layout {
        @SerialName("gallery") GALLERY,
        @SerialName("comparison") COMPARISON
    }

    @Serializable
    data class Item(val image: Int, val title: String? = null)

    internal fun isValid(): Boolean {
        val validCount = if (layout == Layout.COMPARISON) items.size == 2 else items.size in 1..ChatWebImage.LIMIT
        return validLabel(title) && (note == null || validLabel(note, 180)) && validCount &&
            items.map { it.image }.toSet().size == items.size &&
            items.all { it.image in 1..ChatWebImage.LIMIT && (it.title == null || validLabel(it.title, 36)) }
    }

    fun resolve(images: List<ChatWebImage>): List<ChatWebImage>? {
        if (!isValid() || items.any { it.image - 1 !in images.indices }) return null
        return items.map { item ->
            val image = images[item.image - 1]
            if (item.title != null && image.observation != null) image.copy(title = item.title) else image
        }
    }

    companion object {
        fun galleryOrder(images: List<ChatWebImage>, cards: List<ChatImageCards>): Pair<List<ChatWebImage>, List<ChatWebImage>> {
            val placed = mutableSetOf<Int>()
            val inline = mutableListOf<ChatWebImage>()
            for (card in cards) {
                val resolved = card.resolve(images) ?: continue
                placed += card.items.map { it.image }
                inline += resolved
            }
            return images.filterIndexed { index, _ -> index + 1 !in placed } to inline
        }
    }

    override val plainText: String
        get() = (listOf(title) + items.map { it.title ?: "图片 ${it.image}" } + listOfNotNull(note)).joinToString("\n")
}
