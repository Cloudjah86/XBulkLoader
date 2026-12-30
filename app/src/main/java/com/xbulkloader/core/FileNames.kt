package com.xbulkloader.core

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

object FileNames {
    private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
    private val HANDLE = Regex("^[A-Za-z0-9_]{1,15}$")
    private val DIGITS = Regex("^\\d+$")

    /** UTC date + tweet id + 1-based media index, e.g. 2024-10-10_1234567890_1. */
    fun baseName(createdAtEpochSeconds: Long, tweetId: String, mediaIndex: Int): String {
        require(mediaIndex >= 1) { "mediaIndex must be >= 1" }
        val epoch = createdAtEpochSeconds.coerceAtLeast(0)
        val safeTweetId = if (DIGITS.matches(tweetId)) tweetId else tweetId.filter(Char::isDigit).ifEmpty { "0" }
        return "${DATE.format(Instant.ofEpochSecond(epoch))}_${safeTweetId}_$mediaIndex"
    }

    /** Folder / album name for an account. Always lower case to avoid duplicate albums. */
    fun folder(handle: String): String {
        val clean = handle.trim().removePrefix("@").lowercase(Locale.ROOT)
        require(HANDLE.matches(clean)) { "Invalid account handle" }
        return clean
    }
}
