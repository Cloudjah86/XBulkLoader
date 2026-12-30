package com.xbulkloader.data.db

import com.xbulkloader.core.MediaItem
import com.xbulkloader.core.MediaSelection
import com.xbulkloader.core.XAccount
import com.xbulkloader.data.download.DownloadQueue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

class RunRepository(private val dao: RunDao) : DownloadQueue {
    private val mutex = Mutex()

    suspend fun recoverInterruptedRuns() = mutex.withLock {
        val now = System.currentTimeMillis()
        dao.markActiveRunsInterrupted(now)
        dao.resetDownloadingItems()
    }

    suspend fun createRun(rawHandle: String, selection: MediaSelection): Long = mutex.withLock {
        val now = System.currentTimeMillis()
        dao.supersedeInterruptedRuns(now)
        val display = rawHandle.trim().removePrefix("@")
        val run = RunEntity(
            handle = display.lowercase(Locale.ROOT),
            displayHandle = display,
            selection = selection,
            status = RunStatus.SCANNING,
            createdAt = now,
            updatedAt = now,
        )
        dao.insertRun(run)
    }

    suspend fun updateAccount(runId: Long, account: XAccount) = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock
        if (!run.status.isActive) return@withLock
        dao.updateRun(
            run.copy(
                displayHandle = account.handle,
                displayName = account.displayName.takeIf { it.isNotBlank() },
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    /** Returns the number of newly queued items (duplicates are ignored by the unique index). */
    suspend fun addScannedItems(runId: Long, items: List<MediaItem>): Int = mutex.withLock {
        if (items.isEmpty()) return@withLock 0
        val run = dao.getRun(runId) ?: return@withLock 0
        if (!run.status.isActive || run.scanDone) return@withLock 0
        var inserted = 0
        for (item in items) {
            val rowId = dao.insertItem(item.toRunItem(runId))
            if (rowId != -1L) inserted += 1
        }
        if (inserted > 0) {
            dao.updateRun(recompute(run))
        }
        inserted
    }

    suspend fun markScanDone(runId: Long): RunStatus? = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock null
        if (!run.status.isActive || run.scanDone) return@withLock run.status
        val updated = recompute(run.copy(scanDone = true))
        dao.updateRun(updated)
        updated.status
    }

    suspend fun failRun(runId: Long, notice: String, message: String) = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock
        if (!run.status.isActive) return@withLock
        dao.resetDownloadingItemsForRun(runId)
        dao.updateRun(
            run.copy(
                status = RunStatus.FAILED,
                notice = notice,
                message = message,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun markRunInterrupted(runId: Long) = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock
        if (!run.status.isActive) return@withLock
        dao.resetDownloadingItemsForRun(runId)
        dao.updateRun(
            run.copy(
                status = RunStatus.INTERRUPTED,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun cancelRun(runId: Long) = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock
        if (run.status.isTerminal && run.status != RunStatus.INTERRUPTED) return@withLock
        dao.resetDownloadingItemsForRun(runId)
        dao.updateRun(
            run.copy(
                status = RunStatus.CANCELED,
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    override suspend fun claimNextPending(runId: Long): RunItemEntity? = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock null
        if (!run.status.isActive) return@withLock null
        val item = dao.nextPendingItem(runId) ?: return@withLock null
        val claimed = item.copy(status = ItemStatus.DOWNLOADING)
        dao.updateItem(claimed)
        claimed
    }

    override suspend fun markItemResult(
        runId: Long,
        itemId: Long,
        status: ItemStatus,
        savedUri: String?,
        error: String?,
    ) = mutex.withLock {
        val item = dao.getItem(itemId) ?: return@withLock
        if (item.runId != runId) return@withLock
        dao.updateItem(item.copy(status = status, savedUri = savedUri, error = error))
        val run = dao.getRun(runId) ?: return@withLock
        if (!run.status.isActive) return@withLock
        dao.updateRun(recompute(run))
    }

    override suspend fun getRun(runId: Long): RunEntity? = mutex.withLock {
        dao.getRun(runId)
    }

    override suspend fun finalizeIfReady(runId: Long): RunStatus? = mutex.withLock {
        val run = dao.getRun(runId) ?: return@withLock null
        if (!run.status.isActive || !run.scanDone) return@withLock null
        val updated = recompute(run)
        if (updated.status != run.status) {
            dao.updateRun(updated)
        }
        updated.status.takeIf { it.isTerminal }
    }

    fun observeRun(runId: Long): Flow<RunEntity?> = dao.observeRun(runId)

    fun observeLatestInterrupted(): Flow<RunEntity?> = dao.observeLatestInterrupted()

    fun observeItems(runId: Long): Flow<List<RunItemEntity>> = dao.observeItemsForRun(runId)

    private suspend fun recompute(run: RunEntity): RunEntity {
        val items = dao.itemsForRun(run.id)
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
        return run.copy(
            status = status,
            totalCount = items.size,
            completedCount = done,
            skippedCount = skipped,
            failedCount = failed,
            updatedAt = System.currentTimeMillis(),
        )
    }
}
