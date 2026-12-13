package com.r105opencompanion.app.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.documentfile.provider.DocumentFile
import com.r105opencompanion.app.osc.FileKind
import org.json.JSONObject

enum class MediaSyncState(val label: String) {
    UNFETCHED("未下載"),
    RAW_IMPORTED("已匯入原檔"),
    QUEUED("佇列中"),
    STITCHING("縫合中"),
    STITCHED_360("已完成 360°"),
    VERIFIED_SAFE("已安全備份"),
}

data class LocalMediaItem(
    val id: String,
    val name: String,
    val uriString: String,
    val sizeBytes: Long,
    val mtimeMs: Long,
    val kind: FileKind,
    val state: MediaSyncState = MediaSyncState.RAW_IMPORTED,
    val stitchedUri: String? = null,
    val progress: Float = 0f,
    val speedRatio: Float = 0f,
    val errorText: String? = null,
) {
    val fingerprint: String
        get() = "$name|$sizeBytes|$mtimeMs"
}

/**
 * Tracks imported OTG/local dual-fisheye media states and guards disk space before stitching.
 * Never auto-deletes camera SD originals.
 */
class MediaIndexStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("r105_media_index", Context.MODE_PRIVATE)

    var savedTreeUri: String?
        get() = prefs.getString(KEY_TREE_URI, null)
        set(value) = prefs.edit().putString(KEY_TREE_URI, value).apply()

    fun getState(fingerprint: String): MediaSyncState {
        val raw = prefs.getString(PREFIX_STATE + fingerprint, null) ?: return MediaSyncState.RAW_IMPORTED
        return runCatching { MediaSyncState.valueOf(raw) }.getOrDefault(MediaSyncState.RAW_IMPORTED)
    }

    fun getStitchedUri(fingerprint: String): String? =
        prefs.getString(PREFIX_OUT + fingerprint, null)

    fun setState(fingerprint: String, state: MediaSyncState, stitchedUri: String? = null) {
        prefs.edit().apply {
            putString(PREFIX_STATE + fingerprint, state.name)
            if (stitchedUri != null) putString(PREFIX_OUT + fingerprint, stitchedUri)
        }.apply()
    }

    fun saveSnapshot(items: List<LocalMediaItem>) {
        val arr = org.json.JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", item.name)
                    .put("uri", item.uriString)
                    .put("size", item.sizeBytes)
                    .put("mtime", item.mtimeMs)
                    .put("kind", item.kind.name)
                    .put("state", item.state.name)
                    .put("stitchedUri", item.stitchedUri.orEmpty())
            )
        }
        prefs.edit().putString(KEY_ITEMS, arr.toString()).apply()
    }

    fun loadSnapshot(): List<LocalMediaItem> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val fp = "${o.optString("name")}|${o.optLong("size")}|${o.optLong("mtime")}"
                add(
                    LocalMediaItem(
                        id = o.optString("id"),
                        name = o.optString("name"),
                        uriString = o.optString("uri"),
                        sizeBytes = o.optLong("size"),
                        mtimeMs = o.optLong("mtime"),
                        kind = runCatching { FileKind.valueOf(o.optString("kind")) }.getOrDefault(FileKind.VIDEO),
                        state = getState(fp),
                        stitchedUri = getStitchedUri(fp) ?: o.optString("stitchedUri").ifBlank { null },
                    )
                )
            }
        }
    }

    private companion object {
        const val KEY_TREE_URI = "saf_tree_uri"
        const val KEY_ITEMS = "local_items"
        const val PREFIX_STATE = "st:"
        const val PREFIX_OUT = "out:"
    }
}

object SafMediaScanner {
    fun persistTreePermission(context: Context, uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
    }

    /** Scans a SAF directory tree (OTG card reader DCIM or selected folder) for .mp4/.jpg files. */
    fun scanTree(context: Context, treeUri: Uri, index: MediaIndexStore): List<LocalMediaItem> {
        val root = DocumentFile.fromTreeUri(context, treeUri) ?: return emptyList()
        val out = mutableListOf<LocalMediaItem>()
        collectRecursive(root, out, index, depth = 0)
        return out.sortedByDescending { it.mtimeMs }
    }

    fun buildItemFromUri(context: Context, uri: Uri, index: MediaIndexStore): LocalMediaItem? {
        val doc = DocumentFile.fromSingleUri(context, uri) ?: return null
        val name = doc.name ?: uri.lastPathSegment ?: "r105_media.mp4"
        val kind = detectKind(name) ?: return null
        val size = doc.length().coerceAtLeast(0L)
        val mtime = doc.lastModified()
        val fp = "$name|$size|$mtime"
        return LocalMediaItem(
            id = uri.toString(),
            name = name,
            uriString = uri.toString(),
            sizeBytes = size,
            mtimeMs = mtime,
            kind = kind,
            state = index.getState(fp),
            stitchedUri = index.getStitchedUri(fp),
        )
    }

    fun availableDataBytes(context: Context): Long {
        val dir = context.filesDir ?: Environment.getDataDirectory()
        val stat = StatFs(dir.absolutePath)
        return stat.availableBytes
    }

    /** Blueprint rule R18: require >= 2.5x input size free before starting phone stitch. */
    fun hasRequiredSpace(context: Context, sourceBytes: Long, multiplier: Double = 2.5): Boolean {
        val needed = (sourceBytes.coerceAtLeast(50L * 1024L * 1024L) * multiplier).toLong()
        return availableDataBytes(context) >= needed
    }

    private fun collectRecursive(dir: DocumentFile, out: MutableList<LocalMediaItem>, index: MediaIndexStore, depth: Int) {
        if (depth > 4) return
        for (child in dir.listFiles()) {
            if (child.isDirectory) {
                collectRecursive(child, out, index, depth + 1)
            } else if (child.isFile) {
                val name = child.name ?: continue
                val kind = detectKind(name) ?: continue
                val size = child.length().coerceAtLeast(0L)
                val mtime = child.lastModified()
                val fp = "$name|$size|$mtime"
                out.add(
                    LocalMediaItem(
                        id = child.uri.toString(),
                        name = name,
                        uriString = child.uri.toString(),
                        sizeBytes = size,
                        mtimeMs = mtime,
                        kind = kind,
                        state = index.getState(fp),
                        stitchedUri = index.getStitchedUri(fp),
                    )
                )
            }
        }
    }

    private fun detectKind(name: String): FileKind? {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".mp4") || lower.endsWith(".mov") -> FileKind.VIDEO
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> FileKind.PHOTO
            else -> null
        }
    }
}
