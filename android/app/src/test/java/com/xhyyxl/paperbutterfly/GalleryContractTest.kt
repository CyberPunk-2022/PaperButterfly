package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ChatCreationPlan
import com.xhyyxl.paperbutterfly.domain.ChatCreationTools
import com.xhyyxl.paperbutterfly.domain.ChatImageCards
import com.xhyyxl.paperbutterfly.domain.ChatImageReference
import com.xhyyxl.paperbutterfly.domain.ChatResponseDetails
import com.xhyyxl.paperbutterfly.domain.ChatTurnPlanner
import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import com.xhyyxl.paperbutterfly.domain.gateway.GalleryManifest
import com.xhyyxl.paperbutterfly.domain.gateway.SelectedRef
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class GalleryContractTest {
    @Serializable private data class Turn(val text: String, val galleryManifests: List<GalleryManifest>, val selectedRefs: List<SelectedRef>)
    @Serializable private data class Fixture(val searchResults: List<ChatWebImage>, val cards: List<ChatImageCards>, val turn: Turn,
                                              val invalidSelections: List<SelectedRef>)
    private val json = Json { ignoreUnknownKeys = true }

    private fun fixture(): Fixture = requireNotNull(javaClass.getResourceAsStream("/gallery-selection.json")).bufferedReader().use {
        json.decodeFromString(it.readText())
    }

    @Test
    fun wireSelectionMatchesRenderedGalleryAndActualVideoInput() {
        val example = fixture()
        val expected = example.turn.galleryManifests.single()
        val choice = example.turn.selectedRefs.single()
        val (remaining, inline) = ChatImageCards.galleryOrder(example.searchResults, example.cards)
        val displayed = (remaining + inline).map { ChatImageReference.Web(it.url) }
        val manifest = requireNotNull(GalleryManifest.capture(choice.messageId.uppercase(), displayed))
        assertEquals(expected, manifest)
        assertEquals(choice, manifest.selectionAt(6))
        assertEquals(choice.assetId, manifest.selectionAt(7)?.assetId)
        for (invalid in example.invalidSelections) assertFalse(manifest.matches(invalid))

        val details = ChatResponseDetails(galleryManifest = manifest)
        val stored = json.decodeFromString<ChatResponseDetails>(json.encodeToString(details))
        val candidates = example.searchResults.map { ChatImageReference.Web(it.url) }
        val restored = requireNotNull(stored.galleryManifest?.resolve(choice.messageId, candidates))
        assertEquals(displayed, restored)
        val route = ChatTurnPlanner.plan(example.turn.text, latestImages = { restored }) as ChatTurnPlanner.Route.Creation
        assertEquals(listOf(ChatCreationPlan.Step.ImageToVideo(ChatCreationPlan.ImageInput.Assets(listOf(candidates[1])))), route.plan.steps)
        val toolPlan = ChatTurnPlanner.planTool(ChatCreationTools.Tool.ANIMATE_IMAGE, example.turn.text, emptyList()) { restored }
        assertEquals(route.plan.steps, toolPlan.steps)
    }

    @Test
    fun changedOrderAdvancesRevisionAndForeignOrMissingAssetsAreRejected() {
        val example = fixture()
        val messageId = example.turn.selectedRefs.single().messageId
        val image = ChatImageReference.Web(example.searchResults.first().url)
        val id = "c2a6487e-ddef-4113-9e46-0038ecfebf5b"
        val local = ChatImageReference.Attachment(id)
        val original = requireNotNull(GalleryManifest.capture(messageId, listOf(image, local)))
        assertEquals(id, original.orderedAssetIds[1])
        assertEquals(original, GalleryManifest.capture(messageId, listOf(image, local), original))
        val changed = requireNotNull(GalleryManifest.capture(messageId, listOf(local, image), original))
        assertEquals(2, changed.revision)
        assertFalse(changed.matches(requireNotNull(original.selectionAt(1))))
        assertNull(original.resolve(messageId, listOf(local)))
        assertNull(original.resolve("another-message", listOf(image, local)))
        assertNull(original.selectionAt(Int.MIN_VALUE))
        assertNull(json.decodeFromString<ChatResponseDetails>("{}").galleryManifest)
    }
}
