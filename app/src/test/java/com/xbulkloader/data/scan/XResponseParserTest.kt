package com.xbulkloader.data.scan

import com.xbulkloader.core.MediaKind
import com.xbulkloader.core.ScanNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class XResponseParserTest {
    private val created = "Wed Oct 10 20:19:24 +0000 2018"
    private val createdEpoch = Instant.parse("2018-10-10T20:19:24Z").epochSecond

    @Test
    fun extractsAllPhotosInOriginalQuality() {
        val media = """
            {"type":"photo","media_url_https":"https://pbs.twimg.com/media/A.jpg"},
            {"type":"photo","media_url_https":"https://pbs.twimg.com/media/B.png?format=png"}
        """.trimIndent()
        val result = XResponseParser.parseUserMedia(page(tweet("100", media = media)), "alice")

        val withThumbName = XResponseParser.parseUserMedia(
            page(tweet("109", media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/C.jpg?format=jpg&name=small"}""")),
            "alice",
        )
        assertEquals(2, result.items.size)
        assertEquals("https://pbs.twimg.com/media/A.jpg?name=orig", result.items[0].sourceUrl)
        assertEquals("https://pbs.twimg.com/media/B.png?format=png&name=orig", result.items[1].sourceUrl)
        assertEquals("https://pbs.twimg.com/media/C.jpg?format=jpg&name=orig", withThumbName.items.single().sourceUrl)
        assertEquals(listOf(1, 2), result.items.map { it.mediaIndex })
        assertTrue(result.items.all { it.kind == MediaKind.IMAGE && it.createdAtEpochSeconds == createdEpoch })
        assertNull(result.notice)
    }

    @Test
    fun selectsHighestBitrateMp4ForVideo() {
        val result = XResponseParser.parseUserMedia(page(tweet("101", media = videoMedia())), "alice")

        val item = result.items.single()
        assertEquals(MediaKind.VIDEO, item.kind)
        assertEquals("https://video.twimg.com/high.mp4", item.sourceUrl)
        assertEquals("https://pbs.twimg.com/ext_tw_video_thumb/x.jpg", item.previewUrl)
    }

    @Test
    fun treatsAnimatedGifAsVideo() {
        val gif = """
            {"type":"animated_gif","preview_image_url":"https://pbs.twimg.com/tweet_video_thumb/g.jpg",
             "video_info":{"variants":[{"bitrate":0,"content_type":"video/mp4","url":"https://video.twimg.com/tweet_video/g.mp4"}]}}
        """.trimIndent()
        val result = XResponseParser.parseUserMedia(page(tweet("102", media = gif)), "alice")

        assertEquals(MediaKind.VIDEO, result.items.single().kind)
        assertEquals("https://video.twimg.com/tweet_video/g.mp4", result.items.single().sourceUrl)
    }

    @Test
    fun includesReplies() {
        val reply = tweet(
            "103",
            media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/R.jpg"}""",
            extraLegacy = ""","in_reply_to_status_id_str":"1","in_reply_to_screen_name":"bob"""",
        )
        val result = XResponseParser.parseUserMedia(page(reply), "alice")
        assertEquals(1, result.items.size)
    }

    @Test
    fun excludesRetweets() {
        val retweet = tweet(
            "104",
            media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/RT.jpg"}""",
            extraLegacy = ""","retweeted_status_result":{"result":{"__typename":"Tweet","rest_id":"999"}}""",
        )
        val result = XResponseParser.parseUserMedia(page(retweet), "alice")
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun ignoresForeignAuthorsAndQuotedMedia() {
        val foreign = tweet(
            "105",
            handle = "bob",
            media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/F.jpg"}""",
        )
        val ownPhoto = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/Own.jpg"}"""
        val quoted = """
            "quoted_status_result":{"result":{"__typename":"Tweet","rest_id":"777","legacy":{"extended_entities":{"media":[
              {"type":"photo","media_url_https":"https://pbs.twimg.com/media/Quoted.jpg"}
            ]}}}}
        """.trimIndent()
        val ownWithQuote = tweet("106", media = ownPhoto, extraLegacy = ",\"is_quote_status\":true,$quoted")

        val result = XResponseParser.parseUserMedia(page(foreign, ownWithQuote, sep = true), "alice")
        assertEquals(1, result.items.size)
        assertEquals("https://pbs.twimg.com/media/Own.jpg?name=orig", result.items.single().sourceUrl)
        assertEquals(setOf("105", "106"), result.tweetIds)
    }

    @Test
    fun skipsVideoWithoutMp4VariantButKeepsTweetId() {
        val hlsOnly = """
            {"type":"video","video_info":{"variants":[{"content_type":"application/x-mpegURL","url":"https://video.twimg.com/x.m3u8"}]}}
        """.trimIndent()
        val result = XResponseParser.parseUserMedia(page(tweet("107", media = hlsOnly)), "alice")
        assertTrue(result.items.isEmpty())
        assertEquals(setOf("107"), result.tweetIds)
    }

    @Test
    fun deduplicatesRepeatedTweetsWithinAPage() {
        val body = page(
            tweet("108", media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/D.jpg"}"""),
            tweet("108", media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/D.jpg"}"""),
        )
        val result = XResponseParser.parseUserMedia(body, "alice")
        assertEquals(1, result.items.size)
    }

    @Test
    fun readsAccountProfile() {
        val body = """
            {"data":{"user":{"result":{"__typename":"User","rest_id":"42","legacy":{
              "screen_name":"Alice","name":"Alice A.","profile_image_url_https":"https://pbs.twimg.com/a.jpg"
            }}}}}
        """.trimIndent()
        val result = XResponseParser.parseUserByScreenName(body, "alice")
        assertEquals("42", result.account?.id)
        assertEquals("Alice", result.account?.handle)
        assertEquals("Alice A.", result.account?.displayName)
        assertEquals("https://pbs.twimg.com/a.jpg", result.account?.avatarUrl)
        assertNull(result.notice)
    }

    @Test
    fun reportsUnavailableUserAndAuthErrors() {
        val unavailable = """{"data":{"user":{"result":{"__typename":"UserUnavailable","reason":"Suspended"}}}}"""
        assertEquals(ScanNotice.ACCOUNT_UNAVAILABLE, XResponseParser.parseUserByScreenName(unavailable, "alice").notice)

        val unauthorized = """{"errors":[{"code":32,"message":"Could not authenticate you"}]}"""
        assertEquals(ScanNotice.LOGIN_REQUIRED, XResponseParser.parseUserMedia(unauthorized, "alice").notice)

        val rateLimited = """{"errors":[{"code":88,"message":"Rate limit exceeded"}]}"""
        assertEquals(ScanNotice.RATE_LIMITED, XResponseParser.parseUserMedia(rateLimited, "alice").notice)
    }

    @Test
    fun derivesTimestampFromSnowflakeWhenCreatedAtMissing() {
        val createdMs = Instant.parse("2024-10-10T12:00:00Z").toEpochMilli()
        val snowflake = ((createdMs - 1288834974657L) shl 22) + 1L
        val body = page(tweet(snowflake.toString(), media = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/S.jpg"}""", createdAt = null))
        val result = XResponseParser.parseUserMedia(body, "alice")
        assertEquals(Instant.parse("2024-10-10T12:00:00Z").epochSecond, result.items.single().createdAtEpochSeconds)
    }

    private fun page(vararg tweets: String, sep: Boolean = false): String {
        val joined = if (sep) tweets.joinToString(",") else tweets.joinToString(",")
        return """{"data":{"user":{"result":{"timeline":{"timeline":{"instructions":[{"type":"TimelineAddEntries","entries":[$joined]}]}}}}}}"""
    }

    private fun tweet(
        id: String,
        handle: String = "alice",
        media: String = """{"type":"photo","media_url_https":"https://pbs.twimg.com/media/$id.jpg"}""",
        createdAt: String? = created,
        extraLegacy: String = "",
    ): String {
        val createdField = if (createdAt == null) "" else "\"created_at\":\"$createdAt\","
        return """
            {"entryId":"tweet-$id","content":{"itemContent":{"tweet_results":{"result":{
              "__typename":"Tweet","rest_id":"$id",
              "core":{"user_results":{"result":{"__typename":"User","rest_id":"u1","legacy":{
                "screen_name":"$handle","name":"Alice","profile_image_url_https":"https://pbs.twimg.com/a.jpg"
              }}}},
              "legacy":{$createdField"extended_entities":{"media":[$media]}$extraLegacy}
            }}}}}
        """.trimIndent()
    }

    private fun videoMedia(): String = """
        {"type":"video","media_url_https":"https://pbs.twimg.com/ext_tw_video_thumb/x.jpg",
         "preview_image_url":"https://pbs.twimg.com/ext_tw_video_thumb/x.jpg",
         "video_info":{"variants":[
           {"bitrate":832000,"content_type":"video/mp4","url":"https://video.twimg.com/low.mp4"},
           {"bitrate":2176000,"content_type":"video/mp4","url":"https://video.twimg.com/high.mp4"},
           {"content_type":"application/x-mpegURL","url":"https://video.twimg.com/playlist.m3u8"}
         ]}}
    """.trimIndent()
}
