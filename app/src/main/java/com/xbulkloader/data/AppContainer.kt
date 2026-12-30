package com.xbulkloader.data

import android.content.Context
import com.xbulkloader.data.db.AppDatabase
import com.xbulkloader.data.db.RunRepository
import com.xbulkloader.data.download.DownloadCoordinator
import com.xbulkloader.data.download.HttpMediaDownloader
import com.xbulkloader.data.download.MediaDownloader
import com.xbulkloader.data.download.MediaStoreGallerySink
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val database = AppDatabase.build(context)
    val repository = RunRepository(database.runDao())

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private val downloader: MediaDownloader = HttpMediaDownloader(
        client = httpClient,
        gallery = MediaStoreGallerySink(context.contentResolver),
    )

    val coordinator = DownloadCoordinator(
        queue = repository,
        downloader = downloader,
        maxConcurrent = 3,
        maxAttempts = 3,
    )
}
