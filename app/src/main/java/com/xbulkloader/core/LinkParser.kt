package com.xbulkloader.core

import java.net.URI

object LinkParser {
    private val HANDLE = Regex("^[A-Za-z0-9_]{1,15}$")
    private val ALLOWED_HOSTS = setOf(
        "x.com",
        "www.x.com",
        "mobile.x.com",
        "twitter.com",
        "www.twitter.com",
        "mobile.twitter.com",
    )
    private val RESERVED = setOf(
        "i", "home", "explore", "search", "settings", "notifications", "messages",
        "intent", "share", "login", "signup", "tos", "privacy", "compose",
        "bookmarks", "lists", "communities", "premium", "verified-choices",
        "account", "jobs", "download", "about",
    )

    /**
     * Accepts x.com/twitter.com profile links, @handles and bare handles.
     * Returns the handle without "@" or null when the input is not an account link.
     */
    fun parseAccountLink(raw: String): String? {
        val input = raw.trim()
        if (input.isEmpty()) return null

        if (input.startsWith("@")) {
            val handle = input.substring(1).trim()
            return handle.takeIf(::validHandle)
        }

        if (!input.contains('/') && !input.contains('.') && !input.contains(':')) {
            return input.takeIf(::validHandle)
        }

        val withScheme = if (input.contains("://")) input else "https://$input"
        val uri = try {
            URI(withScheme)
        } catch (_: Exception) {
            return null
        }
        val host = uri.host?.lowercase() ?: return null
        if (host !in ALLOWED_HOSTS) return null
        val first = uri.path.orEmpty().split('/').firstOrNull { it.isNotBlank() } ?: return null
        return first.takeIf(::validHandle)
    }

    private fun validHandle(value: String): Boolean =
        HANDLE.matches(value) && value.lowercase() !in RESERVED
}
