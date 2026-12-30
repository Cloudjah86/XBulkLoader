package com.xbulkloader.data.download

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.xbulkloader.core.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

class MediaStoreGallerySink(private val resolver: ContentResolver) : GallerySink {
    override suspend fun findExisting(kind: MediaKind, album: String, baseName: String): String? =
        withContext(Dispatchers.IO) {
            val collection = collection(kind)
            val relative = relativePath(kind, album, trailingSlash = true)
            val withoutSlash = relative.trimEnd('/')
            try {
                resolver.query(
                    collection,
                    arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} IN (?, ?)",
                    arrayOf(relative, withoutSlash),
                    null,
                )?.use { cursor ->
                    val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameColumn) ?: continue
                        if (name == baseName || name.startsWith("$baseName.")) {
                            return@withContext ContentUris.withAppendedId(collection, cursor.getLong(idColumn)).toString()
                        }
                    }
                }
            } catch (_: Exception) {
                // A failed lookup must not block downloading; the write below is still safe.
            }
            null
        }

    override suspend fun write(request: GalleryWriteRequest, input: InputStream): String =
        withContext(Dispatchers.IO) {
            val collection = collection(request.kind)
            val displayName = "${request.baseName}.${request.extension}"
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, request.mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath(request.kind, request.album, trailingSlash = false))
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                val dateSeconds = request.createdAtEpochSeconds.coerceAtLeast(0L)
                if (dateSeconds > 0L) {
                    put(MediaStore.MediaColumns.DATE_ADDED, dateSeconds)
                    put(MediaStore.Images.ImageColumns.DATE_TAKEN, dateSeconds * 1000L)
                }
            }

            val uri: Uri = resolver.insert(collection, values)
                ?: throw IOException("MediaStore hat keinen Eintrag angelegt")
            try {
                val output = resolver.openOutputStream(uri, "w")
                    ?: throw IOException("MediaStore konnte keine Datei öffnen")
                var copied = 0L
                output.use { out ->
                    input.use { source ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = source.read(buffer)
                            if (read < 0) break
                            if (read > 0) {
                                out.write(buffer, 0, read)
                                copied += read
                            }
                        }
                    }
                    out.flush()
                }
                if (copied <= 0L) throw IOException("Leere Datei empfangen")
                val publish = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, publish, null, null)
                uri.toString()
            } catch (t: Throwable) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                    // Best effort cleanup of the pending entry.
                }
                throw t
            }
        }

    private fun collection(kind: MediaKind): Uri = when (kind) {
        MediaKind.IMAGE -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        MediaKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    }

    private fun relativePath(kind: MediaKind, album: String, trailingSlash: Boolean): String {
        val base = when (kind) {
            MediaKind.IMAGE -> Environment.DIRECTORY_PICTURES
            MediaKind.VIDEO -> Environment.DIRECTORY_MOVIES
        }
        val path = "$base/XBulkLoader/$album"
        return if (trailingSlash) "$path/" else path
    }
}
