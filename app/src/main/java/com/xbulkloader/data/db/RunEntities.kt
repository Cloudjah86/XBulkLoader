package com.xbulkloader.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.xbulkloader.core.MediaItem
import com.xbulkloader.core.MediaKind
import com.xbulkloader.core.MediaSelection

enum class RunStatus {
    SCANNING,
    DOWNLOADING,
    COMPLETED,
    COMPLETED_WITH_ERRORS,
    INTERRUPTED,
    FAILED,
    CANCELED;

    val isActive: Boolean get() = this == SCANNING || this == DOWNLOADING
    val isTerminal: Boolean get() = !isActive
    val isSuccess: Boolean get() = this == COMPLETED || this == COMPLETED_WITH_ERRORS
}

enum class ItemStatus {
    PENDING,
    DOWNLOADING,
    DONE,
    SKIPPED,
    FAILED,
}

@Entity(tableName = "runs")
data class RunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val handle: String,
    val displayHandle: String,
    val displayName: String? = null,
    val selection: MediaSelection,
    val status: RunStatus,
    val scanDone: Boolean = false,
    val totalCount: Int = 0,
    val completedCount: Int = 0,
    val skippedCount: Int = 0,
    val failedCount: Int = 0,
    val notice: String? = null,
    val message: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "run_items",
    foreignKeys = [
        ForeignKey(
            entity = RunEntity::class,
            parentColumns = ["id"],
            childColumns = ["runId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index("runId"),
        Index(value = ["runId", "mediaKey"], unique = true),
    ],
)
data class RunItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: Long,
    val mediaKey: String,
    val tweetId: String,
    val mediaIndex: Int,
    val kind: MediaKind,
    val sourceUrl: String,
    val previewUrl: String? = null,
    val createdAtEpochSeconds: Long,
    val status: ItemStatus = ItemStatus.PENDING,
    val savedUri: String? = null,
    val error: String? = null,
) {
    fun toMediaItem(): MediaItem = MediaItem(
        tweetId = tweetId,
        mediaIndex = mediaIndex,
        kind = kind,
        sourceUrl = sourceUrl,
        createdAtEpochSeconds = createdAtEpochSeconds,
        previewUrl = previewUrl,
    )
}

fun MediaItem.toRunItem(runId: Long): RunItemEntity = RunItemEntity(
    runId = runId,
    mediaKey = mediaKey,
    tweetId = tweetId,
    mediaIndex = mediaIndex,
    kind = kind,
    sourceUrl = sourceUrl,
    previewUrl = previewUrl,
    createdAtEpochSeconds = createdAtEpochSeconds,
)
