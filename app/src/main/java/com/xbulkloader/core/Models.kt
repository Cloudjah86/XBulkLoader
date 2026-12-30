package com.xbulkloader.core

enum class MediaSelection {
    IMAGES,
    VIDEOS,
    BOTH;

    fun accepts(kind: MediaKind): Boolean = when (this) {
        IMAGES -> kind == MediaKind.IMAGE
        VIDEOS -> kind == MediaKind.VIDEO
        BOTH -> true
    }
}

enum class MediaKind {
    IMAGE,
    VIDEO,
}

data class MediaItem(
    val tweetId: String,
    val mediaIndex: Int,
    val kind: MediaKind,
    val sourceUrl: String,
    val createdAtEpochSeconds: Long,
    val previewUrl: String? = null,
) {
    val mediaKey: String get() = "${tweetId}_$mediaIndex"
}

data class XAccount(
    val id: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String?,
)

enum class ScanNotice {
    LOGIN_REQUIRED,
    CONFIRMATION_REQUIRED,
    RATE_LIMITED,
    ACCOUNT_UNAVAILABLE,
    NETWORK,
    PAGE_UNRECOGNIZED,
}
