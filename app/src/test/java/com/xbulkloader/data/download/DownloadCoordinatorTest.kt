package com.xbulkloader.data.download

import com.xbulkloader.core.MediaItem
import com.xbulkloader.core.MediaKind
import com.xbulkloader.core.MediaSelection
import com.xbulkloader.data.db.ItemStatus
import com.xbulkloader.data.db.RunEntity
import com.xbulkloader.data.db.RunItemEntity
import com.xbulkloader.data.db.RunStatus
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DownloadCoordinatorTest {
    @Test
    fun runsAtMostThreeDownloadsInParallel() = runBlocking {
        val queue = FakeQueue().apply {
            addPending(10)
            finishScan()
        }
        val downloader = FakeDownloader { task, _ -> DownloadOutcome.Saved("uri://${task.itemId}") }
        val coordinator = coordinator(queue, downloader, maxConcurrent = 3)

        withTimeout(10_000) { coordinator.run(1L, "alice") }

        assertEquals(3, downloader.maxActive.get())
        assertEquals(10, queue.items.count { it.status == ItemStatus.DONE })
        assertEquals(RunStatus.COMPLETED, queue.run.status)
        assertEquals(10, queue.run.completedCount)
    }

    @Test
    fun retriesOnlyRetryableFailures() = runBlocking {
        val queue = FakeQueue().apply {
            addPending(3)
            finishScan()
        }
        val downloader = FakeDownloader { task, call ->
            when (task.itemId) {
                1L -> if (call < 3) DownloadOutcome.Failed("429", retryable = true) else DownloadOutcome.Saved("ok")
                2L -> DownloadOutcome.Failed("404", retryable = false)
                else -> DownloadOutcome.Failed("503", retryable = true)
            }
        }
        val coordinator = coordinator(queue, downloader, maxConcurrent = 3, maxAttempts = 3)

        withTimeout(10_000) { coordinator.run(1L, "alice") }

        assertEquals(3, downloader.callCount(1L))
        assertEquals(1, downloader.callCount(2L))
        assertEquals(3, downloader.callCount(3L))
        assertEquals(ItemStatus.DONE, queue.item(1L).status)
        assertEquals(ItemStatus.FAILED, queue.item(2L).status)
        assertEquals("404", queue.item(2L).error)
        assertEquals(ItemStatus.FAILED, queue.item(3L).status)
        assertEquals(RunStatus.COMPLETED_WITH_ERRORS, queue.run.status)
        assertEquals(1, queue.run.completedCount)
        assertEquals(2, queue.run.failedCount)
    }

    @Test
    fun countsSkippedFilesSeparately() = runBlocking {
        val queue = FakeQueue().apply {
            addPending(2)
            finishScan()
        }
        val downloader = FakeDownloader { task, _ ->
            if (task.itemId == 1L) DownloadOutcome.Skipped("existing") else DownloadOutcome.Saved("new")
        }

        withTimeout(10_000) { coordinator(queue, downloader).run(1L, "alice") }

        assertEquals(1, queue.run.skippedCount)
        assertEquals(1, queue.run.completedCount)
        assertEquals(0, queue.run.failedCount)
        assertEquals(RunStatus.COMPLETED, queue.run.status)
    }

    @Test
    fun doesNotFinalizeWhileScanIsStillRunning() = runBlocking {
        val queue = FakeQueue().apply { addPending(2) }
        val downloader = FakeDownloader { task, _ -> DownloadOutcome.Saved("uri://${task.itemId}") }
        val coordinator = coordinator(queue, downloader, pollIntervalMs = 10L)

        val job = launch { coordinator.run(1L, "alice") }
        withTimeout(5_000) {
            while (queue.items.count { it.status == ItemStatus.DONE } < 2) delay(5)
        }
        delay(80)
        assertFalse(job.isCompleted)
        assertNull(queue.finalizeIfReady(1L))
        assertEquals(RunStatus.SCANNING, queue.run.status)

        queue.finishScan()
        withTimeout(5_000) { job.join() }
        assertEquals(RunStatus.COMPLETED, queue.run.status)
    }

    @Test
    fun finishesEmptyRunAfterScanDone() = runBlocking {
        val queue = FakeQueue().apply { finishScan() }
        val downloader = FakeDownloader { _, _ -> DownloadOutcome.Saved(null) }

        withTimeout(5_000) { coordinator(queue, downloader).run(1L, "alice") }

        assertEquals(RunStatus.COMPLETED, queue.run.status)
        assertEquals(0, queue.run.totalCount)
        assertTrue(downloader.maxActive.get() == 0)
    }

    @Test
    fun stopsWhenRunIsCanceled() = runBlocking {
        val queue = FakeQueue().apply {
            addPending(5)
            finishScan()
        }
        val downloader = FakeDownloader { task, _ ->
            if (task.itemId == 1L) {
                queue.cancelRun()
                DownloadOutcome.Saved("uri")
            } else {
                DownloadOutcome.Saved("uri")
            }
        }

        withTimeout(5_000) { coordinator(queue, downloader, maxConcurrent = 1).run(1L, "alice") }

        assertEquals(RunStatus.CANCELED, queue.run.status)
        assertEquals(1, queue.items.count { it.status == ItemStatus.DONE })
    }

    private fun coordinator(
        queue: FakeQueue,
        downloader: MediaDownloader,
        maxConcurrent: Int = 3,
        maxAttempts: Int = 3,
        pollIntervalMs: Long = 10L,
    ) = DownloadCoordinator(
        queue = queue,
        downloader = downloader,
        maxConcurrent = maxConcurrent,
        maxAttempts = maxAttempts,
        pollIntervalMs = pollIntervalMs,
        retryBaseDelayMs = 0L,
    )

    private class FakeDownloader(
        private val behavior: (DownloadTaskInfo, Int) -> DownloadOutcome,
    ) : MediaDownloader {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        private val calls = ConcurrentHashMap<Long, AtomicInteger>()

        override suspend fun download(task: DownloadTaskInfo): DownloadOutcome {
            val current = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, current) }
            try {
                val call = calls.computeIfAbsent(task.itemId) { AtomicInteger(0) }.incrementAndGet()
                delay(20)
                return behavior(task, call)
            } finally {
                active.decrementAndGet()
            }
        }

        fun callCount(itemId: Long): Int = calls[itemId]?.get() ?: 0
    }

    private class FakeQueue : DownloadQueue {
        @Volatile
        var run = RunEntity(
            id = 1L,
            handle = "alice",
            displayHandle = "alice",
            selection = MediaSelection.BOTH,
            status = RunStatus.SCANNING,
            createdAt = 0L,
            updatedAt = 0L,
        )

        val items = mutableListOf<RunItemEntity>()
        private var nextId = 1L

        @Synchronized
        fun addPending(count: Int) {
            repeat(count) {
                val id = nextId++
                items += RunItemEntity(
                    id = id,
                    runId = 1L,
                    mediaKey = "tweet_$id" + "_1",
                    tweetId = "tweet_$id",
                    mediaIndex = 1,
                    kind = MediaKind.IMAGE,
                    sourceUrl = "https://pbs.twimg.com/media/$id.jpg",
                    createdAtEpochSeconds = 0L,
                )
            }
            updateCountsLocked()
        }

        @Synchronized
        fun finishScan() {
            run = run.copy(scanDone = true)
            updateCountsLocked()
        }

        @Synchronized
        fun cancelRun() {
            run = run.copy(status = RunStatus.CANCELED, updatedAt = 1L)
        }

        @Synchronized
        fun item(id: Long): RunItemEntity = items.first { it.id == id }

        override suspend fun claimNextPending(runId: Long): RunItemEntity? = synchronized(this) {
            if (!run.status.isActive) return@synchronized null
            val index = items.indexOfFirst { it.runId == runId && it.status == ItemStatus.PENDING }
            if (index < 0) return@synchronized null
            val claimed = items[index].copy(status = ItemStatus.DOWNLOADING)
            items[index] = claimed
            claimed
        }

        override suspend fun markItemResult(
            runId: Long,
            itemId: Long,
            status: ItemStatus,
            savedUri: String?,
            error: String?,
        ) {
            synchronized(this) {
                val index = items.indexOfFirst { it.id == itemId && it.runId == runId }
                if (index < 0) return
                items[index] = items[index].copy(status = status, savedUri = savedUri, error = error)
                updateCountsLocked()
            }
        }

        override suspend fun getRun(runId: Long): RunEntity? =
            synchronized(this) { run.takeIf { it.id == runId } }

        override suspend fun finalizeIfReady(runId: Long): RunStatus? = synchronized(this) {
            if (run.id != runId || !run.status.isActive || !run.scanDone) return@synchronized null
            val outstanding = items.count { it.status == ItemStatus.PENDING || it.status == ItemStatus.DOWNLOADING }
            if (outstanding > 0) return@synchronized null
            val failed = items.count { it.status == ItemStatus.FAILED }
            val final = if (failed > 0) RunStatus.COMPLETED_WITH_ERRORS else RunStatus.COMPLETED
            run = run.copy(status = final, updatedAt = 2L)
            final
        }

        private fun updateCountsLocked() {
            val done = items.count { it.status == ItemStatus.DONE }
            val skipped = items.count { it.status == ItemStatus.SKIPPED }
            val failed = items.count { it.status == ItemStatus.FAILED }
            val outstanding = items.count { it.status == ItemStatus.PENDING || it.status == ItemStatus.DOWNLOADING }
            var status = run.status
            if (run.scanDone && status.isActive) {
                status = when {
                    outstanding > 0 -> RunStatus.DOWNLOADING
                    failed > 0 -> RunStatus.COMPLETED_WITH_ERRORS
                    else -> RunStatus.COMPLETED
                }
            }
            run = run.copy(
                status = status,
                totalCount = items.size,
                completedCount = done,
                skippedCount = skipped,
                failedCount = failed,
            )
        }
    }
}
