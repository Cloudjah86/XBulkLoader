package com.xbulkloader.data.download

import com.xbulkloader.core.MediaKind
import java.io.InputStream

data class GalleryWriteRequest(
    val kind: MediaKind,
    val album: String,
    val baseName: String,
    val extension: String,
    val mimeType: String,
    val createdAtEpochSeconds: Long,
)

/**
 * Destination for downloaded media. The production implementation writes into
 * MediaStore (Pictures/Movies), tests use an in-memory fake.
 */
interface GallerySink {
    /** Returns the content URI when a file with this base name already exists in the album. */
    suspend fun findExisting(kind: MediaKind, album: String, baseName: String): String?

    /** Streams [input] into the gallery, publishes the entry only on success and returns its URI. */
    suspend fun write(request: GalleryWriteRequest, input: InputStream): String
}
