package com.xbulkloader.data.scan

import com.xbulkloader.core.MediaItem
import com.xbulkloader.core.MediaKind
import com.xbulkloader.core.ScanNotice
import com.xbulkloader.core.XAccount
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class UserMediaParseResult(
    val items: List<MediaItem>,
    val tweetIds: Set<String>,
    val notice: ScanNotice? = null,
)

data class UserLookupParseResult(
    val account: XAccount? = null,
    val notice: ScanNotice? = null,
)

object XResponseParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val createdFormatter = DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss Z yyyy", Locale.ENGLISH)

    fun parseUserMedia(body: String, targetHandle: String): UserMediaParseResult {
        val root = parseObject(body) ?: return UserMediaParseResult(emptyList(), emptySet(), ScanNotice.NETWORK)
        val errorNotice = noticeFromErrors(root)
        val tweets = mutableListOf<JsonObject>()
        findTweetEntries(root, tweets)

        val items = LinkedHashMap<String, MediaItem>()
        val tweetIds = LinkedHashSet<String>()
        for (tweet in tweets) {
            val tweetId = tweet.str("rest_id")?.takeIf { it.isNotBlank() } ?: continue
            tweetIds += tweetId
            val legacy = tweet.obj("legacy") ?: continue
            val author = extractAuthor(tweet) ?: continue
            if (!author.handle.equals(targetHandle, ignoreCase = true)) continue
            if (legacy.isRetweet()) continue

            val media = legacy.obj("extended_entities")?.arr("media")
                ?: legacy.obj("entities")?.arr("media")
                ?: continue
            val createdAt = epochSeconds(tweetId, legacy.str("created_at"))
            media.forEachIndexed { index, element ->
                val mediaObject = element as? JsonObject ?: return@forEachIndexed
                val item = parseMedia(mediaObject, tweetId, index + 1, createdAt) ?: return@forEachIndexed
                items.putIfAbsent(item.mediaKey, item)
            }
        }
        return UserMediaParseResult(items.values.toList(), tweetIds, errorNotice)
    }

    fun parseUserByScreenName(body: String, targetHandle: String): UserLookupParseResult {
        val root = parseObject(body) ?: return UserLookupParseResult(notice = ScanNotice.NETWORK)
        val errorNotice = noticeFromErrors(root)
        val user = findUser(root, targetHandle)
        if (user != null) {
            val legacy = user.obj("legacy") ?: return UserLookupParseResult(notice = errorNotice)
            val handle = legacy.str("screen_name") ?: targetHandle
            val account = XAccount(
                id = user.str("rest_id").orEmpty(),
                handle = handle,
                displayName = legacy.str("name").orEmpty().ifBlank { handle },
                avatarUrl = legacy.str("profile_image_url_https"),
            )
            return UserLookupParseResult(account = account)
        }
        if (containsUserUnavailable(root)) {
            return UserLookupParseResult(notice = ScanNotice.ACCOUNT_UNAVAILABLE)
        }
        return UserLookupParseResult(notice = errorNotice)
    }

    fun epochSeconds(tweetId: String?, createdAt: String?): Long {
        if (!createdAt.isNullOrBlank()) {
            try {
                return ZonedDateTime.parse(createdAt, createdFormatter).toEpochSecond()
            } catch (_: Exception) {
                // Fall back to the snowflake id below.
            }
        }
        return snowflakeEpochSeconds(tweetId)
    }

    fun snowflakeEpochSeconds(tweetId: String?): Long {
        val value = tweetId?.toLongOrNull() ?: return 0L
        if (value <= 0L) return 0L
        return ((value ushr 22) + 1288834974657L) / 1000L
    }

    private fun parseObject(body: String): JsonObject? =
        try {
            json.parseToJsonElement(body) as? JsonObject
        } catch (_: Exception) {
            null
        }

    private fun parseMedia(
        media: JsonObject,
        tweetId: String,
        mediaIndex: Int,
        createdAt: Long,
    ): MediaItem? {
        val type = media.str("type") ?: return null
        return when (type) {
            "photo" -> {
                val base = media.str("media_url_https") ?: media.str("media_url") ?: return null
                MediaItem(
                    tweetId = tweetId,
                    mediaIndex = mediaIndex,
                    kind = MediaKind.IMAGE,
                    sourceUrl = originalImageUrl(base),
                    createdAtEpochSeconds = createdAt,
                    previewUrl = base,
                )
            }

            "video", "animated_gif" -> {
                val best = bestMp4Variant(media) ?: return null
                MediaItem(
                    tweetId = tweetId,
                    mediaIndex = mediaIndex,
                    kind = MediaKind.VIDEO,
                    sourceUrl = best,
                    createdAtEpochSeconds = createdAt,
                    previewUrl = media.str("preview_image_url_https") ?: media.str("media_url_https"),
                )
            }

            else -> null
        }
    }

    private fun originalImageUrl(base: String): String {
        val cleaned = base.replace(Regex("([?&])name=[^&]*")) { it.groupValues[1] }.trimEnd('?', '&')
        val separator = if (cleaned.contains("?")) "&" else "?"
        return "$cleaned${separator}name=orig"
    }

    private fun bestMp4Variant(media: JsonObject): String? {
        val variants = media.obj("video_info")?.arr("variants") ?: return null
        return variants
            .mapNotNull { it as? JsonObject }
            .filter { it.str("content_type") == "video/mp4" }
            .mapNotNull { variant ->
                val url = variant.str("url")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val bitrate = variant.str("bitrate")?.toLongOrNull() ?: 0L
                url to bitrate
            }
            .maxByOrNull { it.second }
            ?.first
    }

    private fun findTweetEntries(element: JsonElement, out: MutableList<JsonObject>) {
        when (element) {
            is JsonObject -> {
                val tweetResults = element["tweet_results"] as? JsonObject
                if (tweetResults != null) {
                    val result = tweetResults["result"] as? JsonObject
                    val tweet = unwrapTweet(result)
                    if (tweet != null) out += tweet
                    return
                }
                for ((key, value) in element) {
                    if (key != "tweet_results") findTweetEntries(value, out)
                }
            }

            is JsonArray -> element.forEach { findTweetEntries(it, out) }
            else -> Unit
        }
    }

    private fun unwrapTweet(result: JsonObject?): JsonObject? {
        if (result == null) return null
        val candidate = if (result.str("__typename") == "TweetWithVisibilityResults") {
            result.obj("tweet")
        } else {
            result
        }
        return candidate?.takeIf { it.obj("legacy") != null }
    }

    private fun extractAuthor(tweet: JsonObject): Author? {
        val userResult = tweet.obj("core")?.obj("user_results")?.obj("result")
        val user = unwrapUser(userResult)
        val legacy = user?.obj("legacy")
        val handle = legacy?.str("screen_name")
        if (user != null && handle != null) {
            return Author(
                id = user.str("rest_id").orEmpty(),
                handle = handle,
                displayName = legacy.str("name").orEmpty().ifBlank { handle },
                avatarUrl = legacy.str("profile_image_url_https"),
            )
        }
        val fallback = tweet.obj("legacy")?.obj("user")
        val fallbackHandle = fallback?.str("screen_name") ?: return null
        return Author(
            id = fallback.str("id_str").orEmpty(),
            handle = fallbackHandle,
            displayName = fallback.str("name").orEmpty().ifBlank { fallbackHandle },
            avatarUrl = fallback.str("profile_image_url_https"),
        )
    }

    private fun unwrapUser(result: JsonObject?): JsonObject? {
        if (result == null) return null
        return if (result.str("__typename") == "UserWithVisibilityResults") {
            result.obj("user") ?: result
        } else {
            result
        }
    }

    private fun findUser(element: JsonElement, targetHandle: String): JsonObject? {
        when (element) {
            is JsonObject -> {
                val legacy = element["legacy"] as? JsonObject
                if (legacy != null && element.str("rest_id") != null) {
                    val handle = legacy.str("screen_name")
                    if (handle != null && handle.equals(targetHandle, ignoreCase = true)) {
                        return element
                    }
                }
                for ((key, value) in element) {
                    if (key == "legacy") continue
                    findUser(value, targetHandle)?.let { return it }
                }
            }

            is JsonArray -> element.forEach { child ->
                findUser(child, targetHandle)?.let { return it }
            }

            else -> Unit
        }
        return null
    }

    private fun containsUserUnavailable(element: JsonElement): Boolean {
        when (element) {
            is JsonObject -> {
                if (element.str("__typename") == "UserUnavailable") return true
                if (element.str("reason") != null && element.containsKey("message") && element.containsKey("__typename")) {
                    return true
                }
                return element.values.any(::containsUserUnavailable)
            }

            is JsonArray -> return element.any(::containsUserUnavailable)
            else -> return false
        }
    }

    private fun noticeFromErrors(root: JsonObject): ScanNotice? {
        val errors = root["errors"] as? JsonArray ?: return null
        for (element in errors) {
            val error = element as? JsonObject ?: continue
            val code = error.str("code")?.toIntOrNull()
            when (code) {
                32, 89, 215 -> return ScanNotice.LOGIN_REQUIRED
                88 -> return ScanNotice.RATE_LIMITED
                34, 50 -> return ScanNotice.ACCOUNT_UNAVAILABLE
                326 -> return ScanNotice.CONFIRMATION_REQUIRED
            }
            val message = error.str("message").orEmpty().lowercase(Locale.ROOT)
            when {
                "captcha" in message || "challenge" in message || "locked" in message -> return ScanNotice.CONFIRMATION_REQUIRED
                "rate limit" in message -> return ScanNotice.RATE_LIMITED
                "not found" in message || "suspended" in message || "withheld" in message -> return ScanNotice.ACCOUNT_UNAVAILABLE
                "authenticate" in message || "authorization" in message || "token" in message -> return ScanNotice.LOGIN_REQUIRED
            }
        }
        return null
    }

    private fun JsonObject.isRetweet(): Boolean {
        val retweet = this["retweeted_status_result"]
        return retweet is JsonObject && retweet.isNotEmpty()
    }

    private data class Author(
        val id: String,
        val handle: String,
        val displayName: String,
        val avatarUrl: String?,
    )
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.str(key: String): String? {
    val value = this[key] as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    return value.content
}
