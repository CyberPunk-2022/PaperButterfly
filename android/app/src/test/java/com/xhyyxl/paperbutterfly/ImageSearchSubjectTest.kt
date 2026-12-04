package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ChatWebImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSearchSubjectTest {
    @Test
    fun askingToDisplayImagesSupportsNamedAndPreviousSubjects() = runBlocking {
        val named = requireNotNull(ChatWebImage.lookup("把铃屋什造的图片展示出来"))
        assertEquals("铃屋什造的图片", named.query)
        assertTrue(named.imagesOnly)

        for (text in listOf("把刚才搜到的图展示出来", "展示你找到的图片")) {
            val lookup = requireNotNull(ChatWebImage.lookup(text))
            assertTrue(lookup.imagesOnly)
            assertEquals("铃屋什造 图片", lookup.resolvedQuery({ listOf("铃屋什造是谁") }) { _, _ -> "铃屋什造" })
            assertNull(lookup.resolvedQuery({ emptyList() }) { _, _ -> error("Missing history should not call the model") })
        }
        assertNull(ChatWebImage.lookup("不要把刚才搜到的图片展示出来"))
    }

    @Test
    fun onlyExplicitReferencesUseHistory() = runBlocking {
        val specific = requireNotNull(ChatWebImage.lookup("帮我找两张滕王阁的照片"))
        val unchanged = specific.resolvedQuery({ error("Named search read history") }) { _, _ -> error("Named search called model") }
        assertEquals("滕王阁的照片", unchanged)

        val lookup = requireNotNull(ChatWebImage.lookup("帮我找两张它的夜景照片"))
        val history = listOf("介绍一下滕王阁", "滕王阁位于南昌。")
        val query = lookup.resolvedQuery({ history }) { _, input ->
            assertTrue(input.contains("介绍一下滕王阁"))
            "滕王阁"
        }
        assertEquals("滕王阁的夜景照片", query)
        assertEquals(2, lookup.count)
        for (invalid in listOf("岳阳楼", "NONE", "它")) {
            assertNull(lookup.resolvedQuery({ history }) { _, _ -> invalid })
        }
    }
}
