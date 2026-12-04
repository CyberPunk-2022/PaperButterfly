package com.xhyyxl.paperbutterfly.domain.gateway

import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import java.security.MessageDigest
import kotlinx.serialization.Serializable

@Serializable
data class SelectedRef(val messageId: String, val revision: Int, val position: Int, val assetId: String)

@Serializable
data class GalleryManifest(val messageId: String, val revision: Int, val orderedAssetIds: List<String>) {
    companion object {
        internal fun capture(messageId: String, displayed: List<ChatImageReference>, previous: GalleryManifest? = null): GalleryManifest? {
            val origin = canonicalId(messageId)
            if (origin.isEmpty() || displayed.isEmpty()) return null
            val ids = displayed.map { it.assetId(origin) }
            if (previous != null && previous.messageId == origin && previous.revision > 0) {
                if (previous.orderedAssetIds == ids) return previous
                if (previous.revision == Int.MAX_VALUE) return null
                return GalleryManifest(origin, previous.revision + 1, ids)
            }
            return GalleryManifest(origin, 1, ids)
        }

        internal fun <T> itemAt(position: Int, items: List<T>): T? =
            if (position in 1..items.size) items[position - 1] else null
    }

    fun selectionAt(position: Int): SelectedRef? {
        if (messageId.isEmpty() || revision < 1) return null
        val id = itemAt(position, orderedAssetIds)?.takeIf { it.isNotEmpty() } ?: return null
        return SelectedRef(messageId, revision, position, id)
    }

    fun matches(selected: SelectedRef): Boolean = selectionAt(selected.position) == selected

    internal fun resolve(messageId: String, available: List<ChatImageReference>): List<ChatImageReference>? {
        val origin = canonicalId(messageId)
        if (this.messageId != origin || origin.isEmpty() || revision < 1 || orderedAssetIds.isEmpty()) return null
        val byId = available.associateBy { it.assetId(origin) }
        if (orderedAssetIds.toSet() != byId.keys) return null
        return orderedAssetIds.map { byId.getValue(it) }
    }
}

private val uuid = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
private fun canonicalId(id: String): String = if (uuid.matches(id)) id.lowercase() else id

private fun ChatImageReference.assetId(messageId: String): String = when (this) {
    is ChatImageReference.Attachment -> canonicalId(id)
    is ChatImageReference.Web -> {
        val bytes = (messageId + "\n" + url).toByteArray(Charsets.UTF_8)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
        "web-" + hash.joinToString("") { "%02x".format(it) }
    }
}
