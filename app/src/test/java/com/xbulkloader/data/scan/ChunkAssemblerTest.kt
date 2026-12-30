package com.xbulkloader.data.scan

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChunkAssemblerTest {
    private val assembler = ChunkAssembler()

    @Test
    fun reassemblesChunksInOrder() {
        assertNull(assembler.accept(message("1", part = 0, total = 3, chunk = "abc")))
        assertNull(assembler.accept(message("1", part = 2, total = 3, chunk = "ghi")))
        val done = assembler.accept(message("1", part = 1, total = 3, chunk = "def"))

        assertEquals("abcdefghi", done?.body)
        assertEquals("https://x.com/i/api/graphql/abc/UserMedia", done?.url)
        assertEquals(200, done?.status)
    }

    @Test
    fun completesSingleChunkResponses() {
        val done = assembler.accept(message("a", part = 0, total = 1, chunk = "{\"ok\":true}", status = 429))
        assertEquals("{\"ok\":true}", done?.body)
        assertEquals(429, done?.status)
    }

    @Test
    fun ignoresDuplicateAndOutOfRangeChunks() {
        assertNull(assembler.accept(message("1", part = 0, total = 2, chunk = "a")))
        assertNull(assembler.accept(message("1", part = 0, total = 2, chunk = "a")))
        assertNull(assembler.accept(message("1", part = 5, total = 2, chunk = "x")))
        assertNull(assembler.accept(message("1", part = 1, total = 3, chunk = "x")))
        val done = assembler.accept(message("1", part = 1, total = 2, chunk = "b"))
        assertEquals("ab", done?.body)
    }

    @Test
    fun rejectsMalformedMessagesAndWrongType() {
        assertNull(assembler.accept("not json"))
        assertNull(assembler.accept("""{"type":"other","id":"1","url":"u","part":0,"totalParts":1,"chunk":""}"""))
        assertNull(assembler.accept("""{"type":"gql","id":"1","url":"u","part":0,"totalParts":0,"chunk":""}"""))
        assertNull(ChunkAssembler(maxMessageChars = 100).accept("x".repeat(1024)))
    }

    @Test
    fun keepsParallelResponsesSeparate() {
        assertNull(assembler.accept(message("a", part = 0, total = 2, chunk = "A1")))
        assertNull(assembler.accept(message("b", part = 0, total = 2, chunk = "B1")))
        val b = assembler.accept(message("b", part = 1, total = 2, chunk = "B2"))
        val a = assembler.accept(message("a", part = 1, total = 2, chunk = "A2"))
        assertEquals("B1B2", b?.body)
        assertEquals("A1A2", a?.body)
    }

    @Test
    fun evictsOldestIncompleteResponseBeyondLimit() {
        val small = ChunkAssembler(maxPendingResponses = 1)
        assertNull(small.accept(message("a", part = 0, total = 2, chunk = "A1")))
        assertNull(small.accept(message("b", part = 0, total = 2, chunk = "B1")))
        assertNull(small.accept(message("a", part = 1, total = 2, chunk = "A2")))
        val b = small.accept(message("b", part = 1, total = 2, chunk = "B2"))
        assertEquals("B1B2", b?.body)
    }

    @Test
    fun rejectsOversizedPayloads() {
        val strict = ChunkAssembler(maxMessageChars = 100)
        assertNull(strict.accept(message("a", part = 0, total = 1, chunk = "x".repeat(200))))
    }

    private fun message(
        id: String,
        part: Int,
        total: Int,
        chunk: String,
        status: Int = 200,
    ): String = buildJsonObject {
        put("type", JsonPrimitive("gql"))
        put("id", JsonPrimitive(id))
        put("url", JsonPrimitive("https://x.com/i/api/graphql/abc/UserMedia"))
        put("status", JsonPrimitive(status))
        put("part", JsonPrimitive(part))
        put("totalParts", JsonPrimitive(total))
        put("chunk", JsonPrimitive(chunk))
    }.toString()
}
