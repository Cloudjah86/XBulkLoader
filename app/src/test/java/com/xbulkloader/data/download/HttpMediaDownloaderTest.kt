package com.xbulkloader.data.download

import com.xbulkloader.core.MediaItem
import com.xbulkloader.core.MediaKind
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.time.Instant

class HttpMediaDownloaderTest {
    private lateinit var server: MockWebServer
    private lateinit var gallery: FakeGallerySink
    private lateinit var downloader: HttpMediaDownloader

    private val epoch = Instant.parse("2024-10-10T23:30:00Z").epochSecond

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        gallery = FakeGallerySink()
        downloader = HttpMediaDownloader(OkHttpClient.Builder().build(), gallery)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun savesPhotoInOriginalSizeUnderLowercaseAlbum() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/png")
                .setBody("png-bytes"),
        )
        val task = task(kind = MediaKind.IMAGE, index = 2)

        val outcome = downloader.download(task)

        assertTrue(outcome is DownloadOutcome.Saved)
        assertEquals("content://gallery/2024-10-10_1234567890_2.png", (outcome as DownloadOutcome.Saved).savedUri)
        val write = gallery.writes.single()
        assertEquals("alice", write.first.album)
        assertEquals("2024-10-10_1234567890_2", write.first.baseName)
        assertEquals("png", write.first.extension)
        assertEquals("image/png", write.first.mimeType)
        assertEquals("png-bytes", write.second.decodeToString())
        assertEquals(epoch, write.first.createdAtEpochSeconds)
        val request = server.takeRequest()
        assertEquals("/photo.jpg?name=orig", request.path)
        assertEquals("https://x.com/", request.getHeader("Referer"))
    }

    @Test
    fun skipsFileThatAlreadyExistsWithoutNetworkCall() = runBlocking {
        gallery.existing += "IMAGE:alice:2024-10-10_1234567890_1"
        server.enqueue(MockResponse().setResponseCode(200).setBody("unused"))

        val outcome = downloader.download(task(index = 1))

        assertEquals("content://existing/2024-10-10_1234567890_1", (outcome as DownloadOutcome.Skipped).savedUri)
        assertEquals(0, server.requestCount)
        assertTrue(gallery.writes.isEmpty())
    }

    @Test
    fun savesVideosAsMp4() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody("mp4-bytes"),
        )

        val outcome = downloader.download(task(kind = MediaKind.VIDEO, index = 1))

        assertTrue(outcome is DownloadOutcome.Saved)
        val write = gallery.writes.single()
        assertEquals(MediaKind.VIDEO, write.first.kind)
        assertEquals("mp4", write.first.extension)
        assertEquals("video/mp4", write.first.mimeType)
        assertEquals("mp4-bytes", write.second.decodeToString())
    }

    @Test
    fun classifiesHttpFailuresAsRetryableOrPermanent() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setResponseCode(429))
        server.enqueue(MockResponse().setResponseCode(503))

        val notFound = downloader.download(task(index = 1)) as DownloadOutcome.Failed
        val forbidden = downloader.download(task(index = 2)) as DownloadOutcome.Failed
        val rateLimited = downloader.download(task(index = 3)) as DownloadOutcome.Failed
        val serverError = downloader.download(task(index = 4)) as DownloadOutcome.Failed

        assertFalse(notFound.retryable)
        assertTrue(notFound.message.contains("404"))
        assertFalse(forbidden.retryable)
        assertTrue(rateLimited.retryable)
        assertTrue(serverError.retryable)
        assertTrue(gallery.writes.isEmpty())
    }

    @Test
    fun rejectsNonHttpsRemoteUrls() = runBlocking {
        val task = DownloadTaskInfo(
            runId = 1L,
            itemId = 1L,
            handle = "alice",
            media = MediaItem(
                tweetId = "1234567890",
                mediaIndex = 1,
                kind = MediaKind.IMAGE,
                sourceUrl = "http://example.com/photo.jpg",
                createdAtEpochSeconds = epoch,
            ),
        )

        val outcome = downloader.download(task) as DownloadOutcome.Failed

        assertFalse(outcome.retryable)
        assertTrue(outcome.message.contains("Ungültige"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun reportsStorageFullWithoutRetrying() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/jpeg")
                .setBody("jpeg"),
        )
        gallery.failure = IOException("write failed", IOException("ENOSPC (No space left on device)"))

        val outcome = downloader.download(task(index = 1)) as DownloadOutcome.Failed

        assertFalse(outcome.retryable)
        assertTrue(outcome.message.contains("Speicher voll"))
    }

    @Test
    fun reportsGenericGalleryFailureWithoutRetrying() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/jpeg")
                .setBody("jpeg"),
        )
        gallery.failure = IOException("something broke")

        val outcome = downloader.download(task(index = 1)) as DownloadOutcome.Failed

        assertFalse(outcome.retryable)
        assertEquals("Speichern in der Galerie fehlgeschlagen", outcome.message)
    }

    @Test
    fun resolveFormatUsesContentTypeThenUrlThenFallback() {
        assertEquals("image/jpeg" to "jpg", HttpMediaDownloader.resolveFormat(MediaKind.IMAGE, "image/jpeg; charset=binary", "https://pbs.twimg.com/a.png"))
        assertEquals("image/png" to "png", HttpMediaDownloader.resolveFormat(MediaKind.IMAGE, "image/png", "https://pbs.twimg.com/a.jpg"))
        assertEquals("image/webp" to "webp", HttpMediaDownloader.resolveFormat(MediaKind.IMAGE, null, "https://pbs.twimg.com/a.webp?name=orig"))
        assertEquals("image/jpeg" to "jpg", HttpMediaDownloader.resolveFormat(MediaKind.IMAGE, "application/octet-stream", "https://pbs.twimg.com/a.jpg"))
        assertEquals("image/avif" to "avif", HttpMediaDownloader.resolveFormat(MediaKind.IMAGE, "image/avif", "https://pbs.twimg.com/a"))
        assertEquals("video/mp4" to "mp4", HttpMediaDownloader.resolveFormat(MediaKind.VIDEO, "video/webm", "https://video.twimg.com/a.webm"))
        assertEquals("video/mp4" to "mp4", HttpMediaDownloader.resolveFormat(MediaKind.VIDEO, null, "https://video.twimg.com/a"))
    }

    private fun task(kind: MediaKind = MediaKind.IMAGE, index: Int = 1): DownloadTaskInfo {
        val media = MediaItem(
            tweetId = "1234567890",
            mediaIndex = index,
            kind = kind,
            sourceUrl = server.url("/photo.jpg?name=orig").toString(),
            createdAtEpochSeconds = epoch,
        )
        return DownloadTaskInfo(runId = 7L, itemId = index.toLong(), handle = "@Alice", media = media)
    }

    private class FakeGallerySink : GallerySink {
        val existing = mutableSetOf<String>()
        val writes = mutableListOf<Pair<GalleryWriteRequest, ByteArray>>()
        var failure: Exception? = null

        override suspend fun findExisting(kind: MediaKind, album: String, baseName: String): String? =
            if ("$kind:$album:$baseName" in existing) "content://existing/$baseName" else null

        override suspend fun write(request: GalleryWriteRequest, input: InputStream): String {
            failure?.let { throw it }
            val bytes = input.readBytes()
            writes += request to bytes
            return "content://gallery/${request.baseName}.${request.extension}"
        }
    }
}
