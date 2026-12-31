package com.xbulkloader.data.scan

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

data class CompletedGraphqlResponse(
    val id: String,
    val url: String,
    val status: Int,
    val body: String,
)

/**
 * Reassembles the chunked GraphQL responses sent by scan_bridge.js through the
 * WebView JavaScript interface. Keeps only a bounded number of in-flight
 * responses so a broken page cannot grow memory without limit.
 */
class ChunkAssembler(
    private val maxMessageChars: Int = 512 * 1024,
    private val maxChunksPerResponse: Int = 128,
    private val maxPendingResponses: Int = 8,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private class Partial(
        val url: String,
        val status: Int,
        val totalParts: Int,
        val chunks: Array<String?>,
        var received: Int = 0,
    )

    private val pending = LinkedHashMap<String, Partial>()

    @Synchronized
    fun accept(raw: String): CompletedGraphqlResponse? {
        if (raw.isEmpty() || raw.length > maxMessageChars) return null
        val obj = try {
            json.parseToJsonElement(raw) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        if (obj.string("type") != "gql") return null

        val id = obj.string("id")?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
        val url = obj.string("url")?.takeIf { it.isNotBlank() } ?: return null
        val status = obj.int("status") ?: 0
        val part = obj.int("part") ?: return null
        val totalParts = obj.int("totalParts") ?: return null
        val chunk = obj.string("chunk") ?: ""
        if (totalParts !in 1..maxChunksPerResponse) return null
        if (part !in 0 until totalParts) return null
        if (chunk.length > maxMessageChars) return null

        var partial = pending[id]
        if (partial == null) {
            // Only a response's first chunk (part 0) may create a partial.
            // Late chunks of evicted responses are dropped so they cannot
            // evict newer, still-active responses.
            if (part != 0) return null
            if (pending.size >= maxPendingResponses) {
                pending.remove(pending.keys.first())
            }
            partial = Partial(url, status, totalParts, arrayOfNulls(totalParts))
            pending[id] = partial
        } else if (partial.totalParts != totalParts) {
            // Malformed chunk for a known response: ignore it, keep the partial.
            return null
        }

        if (partial.chunks[part] == null) {
            partial.chunks[part] = chunk
            partial.received += 1
        }
        if (partial.received == partial.totalParts) {
            pending.remove(id)
            val body = partial.chunks.joinToString(separator = "") { it.orEmpty() }
            return CompletedGraphqlResponse(id, partial.url, partial.status, body)
        }
        return null
    }

    @Synchronized
    fun clear() {
        pending.clear()
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }

    private fun JsonObject.int(key: String): Int? =
        this[key]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
}
