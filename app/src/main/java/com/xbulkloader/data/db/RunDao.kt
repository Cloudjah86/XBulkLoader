package com.xbulkloader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RunDao {
    @Insert
    suspend fun insertRun(run: RunEntity): Long

    @Update
    suspend fun updateRun(run: RunEntity)

    @Query("SELECT * FROM runs WHERE id = :id")
    suspend fun getRun(id: Long): RunEntity?

    @Query("SELECT * FROM runs WHERE id = :id")
    fun observeRun(id: Long): Flow<RunEntity?>

    @Query("SELECT * FROM runs WHERE status = 'INTERRUPTED' ORDER BY id DESC LIMIT 1")
    fun observeLatestInterrupted(): Flow<RunEntity?>

    @Query("UPDATE runs SET status = 'INTERRUPTED', updatedAt = :now WHERE status IN ('SCANNING', 'DOWNLOADING')")
    suspend fun markActiveRunsInterrupted(now: Long): Int

    @Query("UPDATE runs SET status = 'CANCELED', updatedAt = :now WHERE status = 'INTERRUPTED'")
    suspend fun supersedeInterruptedRuns(now: Long): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertItem(item: RunItemEntity): Long

    @Update
    suspend fun updateItem(item: RunItemEntity)

    @Query("SELECT * FROM run_items WHERE id = :id")
    suspend fun getItem(id: Long): RunItemEntity?

    @Query("SELECT * FROM run_items WHERE runId = :runId AND status = 'PENDING' ORDER BY id ASC LIMIT 1")
    suspend fun nextPendingItem(runId: Long): RunItemEntity?

    @Query("SELECT * FROM run_items WHERE runId = :runId ORDER BY id ASC")
    suspend fun itemsForRun(runId: Long): List<RunItemEntity>

    @Query("SELECT * FROM run_items WHERE runId = :runId ORDER BY id ASC")
    fun observeItemsForRun(runId: Long): Flow<List<RunItemEntity>>

    @Query("UPDATE run_items SET status = 'PENDING' WHERE status = 'DOWNLOADING'")
    suspend fun resetDownloadingItems()

    @Query("UPDATE run_items SET status = 'PENDING' WHERE runId = :runId AND status = 'DOWNLOADING'")
    suspend fun resetDownloadingItemsForRun(runId: Long)
}
