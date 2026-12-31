package com.xbulkloader.data.scan

import com.xbulkloader.core.MediaItem
import com.xbulkloader.core.MediaSelection
import com.xbulkloader.core.ScanNotice
import com.xbulkloader.core.XAccount

data class ScanUpdate(
    val recognized: Boolean = false,
    val account: XAccount? = null,
    val newItems: List<MediaItem> = emptyList(),
    val notice: ScanNotice? = null,
    val hasNewContent: Boolean = false,
)

/**
 * Pure scan state: consumes GraphQL responses captured from the X web page,
 * filters by the selected media kinds, deduplicates across pages and tracks
 * how many scroll attempts passed without new content.
 */
class ScanSession(
    targetHandle: String,
    private val selection: MediaSelection,
    private val maxIdleScrolls: Int = 4,
) {
    val targetHandle: String = targetHandle.removePrefix("@")
    private val seenMediaKeys = HashSet<String>()
    private val seenTweetIds = HashSet<String>()
    private var idleScrolls = 0

    val seenItemCount: Int get() = seenMediaKeys.size
    val idleScrollCount: Int get() = idleScrolls

    fun onGraphqlResponse(url: String, httpStatus: Int, body: String): ScanUpdate {
        val operation = operationOf(url) ?: return ScanUpdate()
        if (httpStatus == 401 || httpStatus == 403) {
            return ScanUpdate(recognized = true, notice = ScanNotice.LOGIN_REQUIRED)
        }
        if (httpStatus == 429) {
            return ScanUpdate(recognized = true, notice = ScanNotice.RATE_LIMITED)
        }
        if (httpStatus !in 200..299) {
            return ScanUpdate(recognized = true, notice = ScanNotice.NETWORK)
        }
        return when (operation) {
            "UserMedia" -> handleUserMedia(body)
            "UserByScreenName" -> handleUserLookup(body)
            else -> ScanUpdate()
        }
    }

    /**
     * Call once per scroll interval. Returns true when [maxIdleScrolls]
     * consecutive scroll attempts produced no new content.
     */
    fun onIdleScroll(): Boolean {
        idleScrolls += 1
        return idleScrolls >= maxIdleScrolls
    }

    /** Gives the timeline another full idle budget, e.g. after returning from the X page. */
    fun resetIdle() {
        idleScrolls = 0
    }

    private fun handleUserMedia(body: String): ScanUpdate {
        val parsed = XResponseParser.parseUserMedia(body, targetHandle)
        val newTweets = parsed.tweetIds.filter { seenTweetIds.add(it) }
        // Only selected kinds enter the dedup set, so seenItemCount tracks
        // exactly what this run will download.
        val selected = parsed.items
            .filter { selection.accepts(it.kind) }
            .filter { seenMediaKeys.add(it.mediaKey) }
        val hasNewContent = newTweets.isNotEmpty() || selected.isNotEmpty()
        if (hasNewContent) {
            idleScrolls = 0
        }
        return ScanUpdate(
            recognized = true,
            newItems = selected,
            notice = parsed.notice,
            hasNewContent = hasNewContent,
        )
    }

    private fun handleUserLookup(body: String): ScanUpdate {
        val parsed = XResponseParser.parseUserByScreenName(body, targetHandle)
        return ScanUpdate(
            recognized = true,
            account = parsed.account,
            notice = parsed.notice,
        )
    }

    companion object {
        private val OPERATION = Regex("/i/api/graphql/[^/]+/(UserMedia|UserByScreenName)(?:\\?|$)")

        fun operationOf(url: String): String? = OPERATION.find(url)?.groupValues?.getOrNull(1)
    }
}
