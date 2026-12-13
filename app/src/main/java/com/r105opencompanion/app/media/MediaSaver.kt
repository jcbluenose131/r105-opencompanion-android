package com.r105opencompanion.app.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.r105opencompanion.app.osc.FileKind
import java.io.File

/**
 * Publishes downloaded 360° photos and clips atomically into shared MediaStore folders
 * (`Pictures/R105_360`, `Movies/R105_360`, and `Movies/R105_Reframe`) using IS_PENDING
 * so Samsung Gallery indexes GPano photos and stitched videos cleanly.
 */
object MediaSaver {
    const val FOLDER = "R105_360"
    const val REFRAME_FOLDER = "R105_Reframe"

    fun saveBytes(
        context: Context,
        displayName: String,
        kind: FileKind,
        bytes: ByteArray,
        mtimeSec: Long = System.currentTimeMillis() / 1000L,
        subfolder: String = FOLDER,
    ): Uri {
        val (resolver, uri) = createPendingEntry(context, displayName, kind, mtimeSec, subfolder)
        try {
            resolver.openOutputStream(uri)?.use { out -> out.write(bytes) }
                ?: error("Failed to open output stream for $displayName")
            finishPending(resolver, uri)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    /** Streams a temporary file into MediaStore to avoid heap OOM on large videos. */
    fun saveFile(
        context: Context,
        displayName: String,
        kind: FileKind,
        sourceFile: File,
        subfolder: String = FOLDER,
        mtimeSec: Long = System.currentTimeMillis() / 1000L,
    ): Uri {
        val (resolver, uri) = createPendingEntry(context, displayName, kind, mtimeSec, subfolder)
        try {
            sourceFile.inputStream().use { input ->
                resolver.openOutputStream(uri)?.use { out ->
                    input.copyTo(out, bufferSize = 65_536)
                } ?: error("Failed to open output stream for $displayName")
            }
            finishPending(resolver, uri)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        return uri
    }

    private fun createPendingEntry(
        context: Context,
        displayName: String,
        kind: FileKind,
        mtimeSec: Long,
        subfolder: String,
    ): Pair<android.content.ContentResolver, Uri> {
        val resolver = context.contentResolver
        val (collection, directory, mime) = when (kind) {
            FileKind.PHOTO -> Triple(
                MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_PICTURES,
                "image/jpeg",
            )
            FileKind.VIDEO -> Triple(
                MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_MOVIES,
                "video/mp4",
            )
            FileKind.OTHER -> Triple(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                Environment.DIRECTORY_DOWNLOADS,
                "application/octet-stream",
            )
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/$subfolder")
            if (mtimeSec > 0) {
                put(MediaStore.MediaColumns.DATE_MODIFIED, mtimeSec)
                if (kind != FileKind.OTHER) {
                    put(MediaStore.MediaColumns.DATE_TAKEN, mtimeSec * 1000L)
                }
            }
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
            ?: error("MediaStore refused to allocate $displayName")
        return resolver to uri
    }

    private fun finishPending(resolver: android.content.ContentResolver, uri: Uri) {
        resolver.update(
            uri,
            ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
            null,
            null,
        )
    }
}
