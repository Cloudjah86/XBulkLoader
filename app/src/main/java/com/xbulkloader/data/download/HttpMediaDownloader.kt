package com.xbulkloader.data.download

import com.xbulkloader.core.FileNames
import com.xbulkloader.core.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.resume
import kotlinx.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.Locale

class HttpMediaDownloader(
    private val client: OkHttpClient,
    private val gallery: GallerySink,
) : MediaDownloader {
    override suspend fun download(task: DownloadTaskInfo): DownloadOutcome = withContext(Dispatchers.IO) {
        val media = task.media
        val album = try {
            FileNames.folder(task.handle)
        } catch (_: IllegalArgumentException) {
            return@withContext DownloadOutcome.Failed("Ungültiger Kontoname", retryable = false)
        }
        val baseName = FileNames.baseName(media.createdAtEpochSeconds, media.tweetId, media.mediaIndex)

        val existing = try {
            gallery.findExisting(media.kind, album, baseName)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
        if (existing != null) return@withContext DownloadOutcome.Skipped(existing)

        val httpUrl = media.sourceUrl.toHttpUrlOrNull()
            ?: return@withContext DownloadOutcome.Failed("Ungültige Medien-URL", retryable = false)
        if (!isAllowed(httpUrl.host, httpUrl.isHttps)) {
            return@withContext DownloadOutcome.Failed("Ungültige Medien-URL", retryable = false)
        }

        val request = Request.Builder()
            .url(httpUrl)
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Referer", "https://x.com/")
            .header("Accept", "*/*")
            .build()

        val response = try {
            client.newCall(request).await()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            return@withContext DownloadOutcome.Failed(
                "Netzwerkfehler: ${e.message ?: e.javaClass.simpleName}",
                retryable = true,
            )
        }

        response.use { resp ->
            val finalUrl = resp.request.url
            if (!isAllowed(finalUrl.host, finalUrl.isHttps)) {
                return@withContext DownloadOutcome.Failed("Unsichere Weiterleitung", retryable = false)
            }
            if (!resp.isSuccessful) {
                return@withContext failureForStatus(resp.code)
            }
            val body = resp.body ?: return@withContext DownloadOutcome.Failed("Leere Antwort", retryable = true)
            val format = resolveFormat(media.kind, resp.header("Content-Type"), media.sourceUrl)
            val writeRequest = GalleryWriteRequest(
                kind = media.kind,
                album = album,
                baseName = baseName,
                extension = format.second,
                mimeType = format.first,
                createdAtEpochSeconds = media.createdAtEpochSeconds,
            )
            try {
                val uri = gallery.write(writeRequest, body.byteStream())
                DownloadOutcome.Saved(uri)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                DownloadOutcome.Failed(galleryErrorMessage(e), retryable = false)
            }
        }
    }

    private fun failureForStatus(code: Int): DownloadOutcome.Failed = when {
        code == 404 || code == 410 -> DownloadOutcome.Failed("Datei nicht mehr verfügbar (HTTP $code)", retryable = false)
        code == 408 -> DownloadOutcome.Failed("Zeitüberschreitung (HTTP 408)", retryable = true)
        code == 429 -> DownloadOutcome.Failed("X begrenzt Downloads (HTTP 429)", retryable = true)
        code in 500..599 -> DownloadOutcome.Failed("Serverfehler (HTTP $code)", retryable = true)
        code == 401 || code == 403 -> DownloadOutcome.Failed("Zugriff verweigert (HTTP $code)", retryable = false)
        else -> DownloadOutcome.Failed("Download fehlgeschlagen (HTTP $code)", retryable = false)
    }

    private fun galleryErrorMessage(error: Exception): String {
        val detail = "${error.message.orEmpty()} ${error.cause?.message.orEmpty()}".lowercase(Locale.ROOT)
        return when {
            "enospc" in detail || "no space" in detail || "disk full" in detail ->
                "Speicher voll – Datei konnte nicht gespeichert werden"
            else -> "Speichern in der Galerie fehlgeschlagen"
        }
    }

    companion object {
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private fun isAllowed(host: String, isHttps: Boolean): Boolean =
            isHttps || host == "localhost" || host == "127.0.0.1"

        /** Chooses MIME type and file extension from Content-Type, with URL/fallbacks. */
        fun resolveFormat(kind: MediaKind, contentTypeHeader: String?, url: String): Pair<String, String> {
            val mime = contentTypeHeader.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
            if (kind == MediaKind.VIDEO) return "video/mp4" to "mp4"

            val byMime = when (mime) {
                "image/jpeg", "image/jpg", "image/pjpeg" -> "image/jpeg" to "jpg"
                "image/png" -> "image/png" to "png"
                "image/webp" -> "image/webp" to "webp"
                "image/gif" -> "image/gif" to "gif"
                "image/avif" -> "image/avif" to "avif"
                else -> null
            }
            if (byMime != null) return byMime

            if (mime.startsWith("image/")) {
                val subtype = mime.removePrefix("image/").filter { it.isLetterOrDigit() }
                if (subtype.isNotEmpty()) {
                    val ext = if (subtype == "jpeg") "jpg" else subtype
                    return mime to ext
                }
            }

            val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
            return when {
                path.endsWith(".png") -> "image/png" to "png"
                path.endsWith(".webp") -> "image/webp" to "webp"
                path.endsWith(".gif") -> "image/gif" to "gif"
                path.endsWith(".avif") -> "image/avif" to "avif"
                else -> "image/jpeg" to "jpg"
            }
        }

    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) {
                continuation.resume(response) { _, _, _ -> response.close() }
            } else {
                response.close()
            }
        }
    })
}
