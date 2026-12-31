package com.xbulkloader.data.scan

import com.xbulkloader.core.MediaKind
import com.xbulkloader.core.MediaSelection
import com.xbulkloader.core.ScanNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanSessionTest {
    private val mediaUrl = "https://x.com/i/api/graphql/abc123/UserMedia?variables=%7B%7D"
    private val profileUrl = "https://x.com/i/api/graphql/xyz/UserByScreenName?variables=%7B%7D"

    @Test
    fun filtersBySelectionAndDeduplicatesAcrossPages() {
        val session = ScanSession("alice", MediaSelection.VIDEOS)
        val page = page(
            mediaTweet("1", "photo", "https://pbs.twimg.com/media/p.jpg"),
            mediaTweet("2", "video", "https://video.twimg.com/v.mp4"),
        )

        val first = session.onGraphqlResponse(mediaUrl, 200, page)
        val second = session.onGraphqlResponse(mediaUrl, 200, page)

        assertTrue(first.recognized)
        assertEquals(listOf(MediaKind.VIDEO), first.newItems.map { it.kind })
        assertTrue(second.newItems.isEmpty())
        assertEquals(1, session.seenItemCount)
    }

    @Test
    fun keepsImagesOutOfVideoMode() {
        val session = ScanSession("alice", MediaSelection.IMAGES)
        val page = page(mediaTweet("1", "photo", "https://pbs.twimg.com/media/p.jpg"))
        val update = session.onGraphqlResponse(mediaUrl, 200, page)
        assertEquals(MediaKind.IMAGE, update.newItems.single().kind)
    }

    @Test
    fun endsAfterFourIdleScrollsAndResetsOnNewContent() {
        val session = ScanSession("alice", MediaSelection.BOTH, maxIdleScrolls = 4)
        val first = page(mediaTweet("1", "photo", "https://pbs.twimg.com/media/p.jpg"))
        val second = page(mediaTweet("2", "photo", "https://pbs.twimg.com/media/p2.jpg"))

        session.onGraphqlResponse(mediaUrl, 200, first)
        repeat(3) { assertFalse(session.onIdleScroll()) }
        session.onGraphqlResponse(mediaUrl, 200, second)
        assertEquals(0, session.idleScrollCount)
        repeat(3) { assertFalse(session.onIdleScroll()) }
        assertTrue(session.onIdleScroll())
    }

    @Test
    fun mapsHttpStatusesToNotices() {
        val session = ScanSession("alice", MediaSelection.BOTH)
        assertEquals(ScanNotice.LOGIN_REQUIRED, session.onGraphqlResponse(mediaUrl, 401, "").notice)
        assertEquals(ScanNotice.RATE_LIMITED, session.onGraphqlResponse(mediaUrl, 429, "").notice)
        assertEquals(ScanNotice.NETWORK, session.onGraphqlResponse(mediaUrl, 503, "").notice)
    }

    @Test
    fun ignoresUnrelatedGraphqlOperations() {
        val session = ScanSession("alice", MediaSelection.BOTH)
        val update = session.onGraphqlResponse(
            "https://x.com/i/api/graphql/abc/HomeTimeline?variables=%7B%7D",
            200,
            page(mediaTweet("1", "photo", "https://pbs.twimg.com/media/p.jpg")),
        )
        assertFalse(update.recognized)
        assertTrue(update.newItems.isEmpty())
    }

    @Test
    fun parsesProfileResponse() {
        val session = ScanSession("alice", MediaSelection.BOTH)
        val body = """{"data":{"user":{"result":{"__typename":"User","rest_id":"42","legacy":{"screen_name":"Alice","name":"Alice A."}}}}}"""
        val update = session.onGraphqlResponse(profileUrl, 200, body)
        assertTrue(update.recognized)
        assertEquals("alice", update.account?.handle?.lowercase())
    }

    private fun mediaTweet(id: String, type: String, url: String): String {
        val media = if (type == "video") {
            """{"type":"video","video_info":{"variants":[{"bitrate":1000,"content_type":"video/mp4","url":"$url"}]}}"""
        } else {
            """{"type":"$type","media_url_https":"$url"}"""
        }
        return """
            {"content":{"itemContent":{"tweet_results":{"result":{
              "__typename":"Tweet","rest_id":"$id",
              "core":{"user_results":{"result":{"__typename":"User","rest_id":"1","legacy":{"screen_name":"alice"}}}},
              "legacy":{"created_at":"Wed Oct 10 20:19:24 +0000 2018","extended_entities":{"media":[$media]}}
            }}}}}
        """.trimIndent()
    }

    private fun page(vararg tweets: String): String =
        """{"data":{"entries":[${tweets.joinToString(",")}]}}"""
}
