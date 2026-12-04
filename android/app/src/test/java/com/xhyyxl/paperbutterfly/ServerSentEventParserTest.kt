package com.xhyyxl.paperbutterfly

import com.xhyyxl.paperbutterfly.domain.ServerSentEvent
import com.xhyyxl.paperbutterfly.domain.ServerSentEventParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerSentEventParserTest {

    @Test
    fun testParseSimpleEvent() {
        val parser = ServerSentEventParser()
        assertNull(parser.consume("event: test"))
        assertNull(parser.consume("data: hello world"))
        val event = parser.consume("")

        assertEquals("test", event?.event)
        assertEquals("hello world", event?.data)
        assertNull(event?.id)
    }

    @Test
    fun testParseMultipleDataLines() {
        val parser = ServerSentEventParser()
        assertNull(parser.consume("data: line 1"))
        assertNull(parser.consume("data: line 2"))
        val event = parser.consume("")

        assertEquals("line 1\nline 2", event?.data)
    }

    @Test
    fun testParseWithId() {
        val parser = ServerSentEventParser()
        assertNull(parser.consume("id: 12345"))
        assertNull(parser.consume("data: message"))
        val event = parser.finish()

        assertEquals("12345", event?.id)
        assertEquals("message", event?.data)
    }

    @Test
    fun testIgnoreComment() {
        val parser = ServerSentEventParser()
        assertNull(parser.consume(": this is a comment"))
        assertNull(parser.consume("data: real data"))
        val event = parser.finish()

        assertEquals("real data", event?.data)
    }

    @Test
    fun testNoSpacesAfterColon() {
        val parser = ServerSentEventParser()
        assertNull(parser.consume("data:no_space"))
        val event = parser.finish()

        assertEquals("no_space", event?.data)
    }
}
