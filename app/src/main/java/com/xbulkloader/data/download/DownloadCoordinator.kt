package com.xbulkloader.data.download

import com.xbulkloader.core.MediaItem
import com.xbulkloader.data.db.ItemStatus
import com.xbulkloader.data.db.RunEntity
import com.xbulkloader.data.db.RunItemEntity
import com.xbulkloader.data.db.RunStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DownloadTaskInfo(
    val runId: Long,
    val itemId: Long,
    val handle: String,
    val media: MediaItem,
)

sealed interface DownloadOutcome {
    data class Saved(val savedUri: String?) : DownloadOutcome
    data class Skipped(val savedUri: String?) : DownloadOutcome
    data class Failed(val message: String, val retryable: Boolean) : DownloadOutcome
}

interface MediaDownloader {
    suspend fun download(task: DownloadTaskInfo): DownloadOutcome
}

/**
 * The persistence surface needed by the coordinator. Implemented by
 * RunRepository and faked in unit tests.
 */
interface DownloadQueue {
    suspend fun claimNextPending(runId: Long): RunItemEntity?
    suspend fun markItemResult(
        runId: Long,
        itemId: Long,
        status: ItemStatus,
        savedUri: String? = null,
        error: String? = null,
    )
    suspend fun getRun(runId: Long): RunEntity?
    suspend fun finalizeIfReady(runId: Long): RunStatus?
}

/**
 * Runs at most [maxConcurrent] downloads for one run, retries retryable
 * failures with exponential backoff and only finalizes the run after the
 * scan is done and every queued item has reached a terminal state.
 */
class DownloadCoordinator(
    private val queue: DownloadQueue,
    private val downloader: MediaDownloader,
    private val maxConcurrent: Int = 3,
    private val maxAttempts: Int = 3,
    private val pollIntervalMs: Long = 250L,
    private val retryBaseDelayMs: Long = 1_000L,
) {
    private val finishLock = Mutex()
    private var finished = false

    suspend fun run(runId: Long, handle: String) {
        finishLock.withLock { finished = false }
        coroutineScope {
            repeat(maxConcurrent.coerceAtLeast(1)) {
                launch(Dispatchers.IO) { worker(runId, handle) }
            }
        }
    }

    private suspend fun worker(runId: Long, handle: String) {
        while (currentCoroutineContext().isActive) {
            if (isFinished()) return
            val item = queue.claimNextPending(runId)
            if (item != null) {
                val outcome = downloadWithRetries(runId, handle, item)
                when (outcome) {
                    is DownloadOutcome.Saved -> queue.markItemResult(
                        runId, item.id, ItemStatus.DONE, savedUri = outcome.savedUri,
                    )
                    is DownloadOutcome.Skipped -> queue.markItemResult(
                        runId, item.id, ItemStatus.SKIPPED, savedUri = outcome.savedUri,
                    )
                    is DownloadOutcome.Failed -> queue.markItemResult(
                        runId, item.id, ItemStatus.FAILED, error = outcome.message,
                    )
                }
                if (queue.finalizeIfReady(runId) != null) {
                    markFinished()
                    return
                }
                continue
            }

            val run = queue.getRun(runId) ?: run {
                markFinished()
                return
            }
            if (run.status.isTerminal) {
                markFinished()
                return
            }
            if (run.scanDone) {
                val finalStatus = queue.finalizeIfReady(runId)
                if (finalStatus != null) {
                    markFinished()
                    return
                }
            }
            delay(pollIntervalMs)
        }
    }

    private suspend fun downloadWithRetries(
        runId: Long,
        handle: String,
        item: RunItemEntity,
    ): DownloadOutcome {
        val task = DownloadTaskInfo(
            runId = runId,
            itemId = item.id,
            handle = handle,
            media = item.toMediaItem(),
        )
        var attempt = 1
        while (true) {
            val outcome = try {
                downloader.download(task)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                DownloadOutcome.Failed(t.message ?: "Unbekannter Fehler", retryable = true)
            }
            if (outcome is DownloadOutcome.Failed && outcome.retryable && attempt < maxAttempts) {
                val waitMs = retryBaseDelayMs * (1L shl (attempt - 1))
                if (waitMs > 0) delay(waitMs)
                attempt += 1
                continue
            }
            return outcome
        }
    }

    private suspend fun isFinished(): Boolean = finishLock.withLock { finished }

    private suspend fun markFinished() {
        finishLock.withLock { finished = true }
    }
}
