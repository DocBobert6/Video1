package app.video1.tv

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.io.File

data class MediaEntry(
    val uri: String,
    val rawName: String,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val path: String
)

object Library {
    val exts = setOf("mp4","mkv","webm","ts","m2ts","avi","mov","flv","ogv","mpg","mpeg","m4v","3gp","wmv")
    fun scan(context: Context): List<MediaEntry> {
        val out = LinkedHashMap<String, MediaEntry>()
        try { scanMediaStore(context, out) } catch (e: Exception) { LogRing.add("MediaStore scan: ${e.message}") }
        try { scanVolumes(context, out) } catch (e: Exception) { LogRing.add("Volume scan: ${e.message}") }
        LogRing.add("Library scan: ${out.size} videos")
        return out.values.sortedBy { it.title }
    }
    private fun scanMediaStore(context: Context, out: MutableMap<String, MediaEntry>) {
        val cols = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATA
        )
        context.contentResolver.query(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, null, null,
            MediaStore.Video.Media.DISPLAY_NAME + " ASC"
        )?.use { c ->
            val iId = c.getColumnIndexOrThrow(cols[0]); val iName = c.getColumnIndexOrThrow(cols[1])
            val iDur = c.getColumnIndexOrThrow(cols[2]); val iSize = c.getColumnIndexOrThrow(cols[3])
            val iData = c.getColumnIndex(cols[4])
            while (c.moveToNext()) {
                val name = c.getString(iName) ?: continue
                val uri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(iId).toString()).toString()
                val path = if (iData >= 0) (c.getString(iData) ?: "") else ""
                out[path.ifEmpty { uri }] = MediaEntry(uri, name, Titles.clean(name), c.getLong(iDur), c.getLong(iSize), path)
            }
        }
    }
    private fun scanVolumes(context: Context, out: MutableMap<String, MediaEntry>) {
        val roots = mutableListOf<File>()
        val sm = context.getSystemService(StorageManager::class.java)
        sm?.storageVolumes?.forEach { v ->
            try { v.directory?.let { roots.add(it) } } catch (e: Exception) { }
        }
        @Suppress("DEPRECATION")
        roots.add(Environment.getExternalStorageDirectory())
        for (root in roots.distinctBy { it.absolutePath }) {
            if (!root.exists()) continue
            LogRing.add("Scanning ${root.absolutePath}")
            walk(root, 0, out)
        }
    }
    private fun walk(dir: File, depth: Int, out: MutableMap<String, MediaEntry>) {
        if (depth > 6 || out.size > 3000) return
        val kids = try { dir.listFiles() } catch (e: Exception) { null } ?: return
        for (f in kids) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".")) walk(f, depth + 1, out)
            } else {
                val ext = f.extension.lowercase()
                if (ext in exts && !out.containsKey(f.absolutePath)) {
                    out[f.absolutePath] = MediaEntry(
                        Uri.fromFile(f).toString(), f.name, Titles.clean(f.name), 0, f.length(), f.absolutePath
                    )
                }
            }
        }
    }
    fun folders(entries: List<MediaEntry>): List<String> =
        entries.mapNotNull { e -> e.path.substringBeforeLast('/', "").ifEmpty { null } }
            .distinct().sorted()
    fun sizeText(bytes: Long): String {
        if (bytes <= 0) return ""
        val gb = bytes / 1_000_000_000.0
        return if (gb >= 1) "%.1f GB".format(gb) else "%.0f MB".format(bytes / 1_000_000.0)
    }
}
