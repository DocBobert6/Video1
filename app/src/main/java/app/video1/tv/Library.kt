package app.video1.tv

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.FileInputStream

data class MediaEntry(
    val uri: String,
    val rawName: String,
    val title: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val path: String,
    val folderKey: String = ""
)

data class ScanResult(val entries: List<MediaEntry>, val phantoms: Int)

object Library {
    val exts = setOf("mp4","mkv","webm","ts","m2ts","avi","mov","flv","ogv","mpg","mpeg","m4v","3gp","wmv")
    // Alpha.2 device evidence (Robert, 2026-12-14): videos "found
    // automatically" all showed 1MB and failed with source error, and
    // ADD FOLDER had no handler (no DocumentsUI on his Google TV).
    // Code diagnosis: rows showing a size instead of a duration came
    // from the raw volume File walk (durationMs=0), not MediaStore.
    // Scoped storage lets that walk list names it cannot open, and
    // sizeText rounded everything small to "1 MB". Alpha.3 therefore
    // (a) queries MediaStore per volume for content:// URIs, (b) only
    // lists entries verified openable, counting the rest as phantoms,
    // (c) replaces the SAF-only ADD FOLDER with an in-app browser.
    fun videoPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO
        else Manifest.permission.READ_EXTERNAL_STORAGE
    fun allFilesAccess(): Boolean =
        try { Environment.isExternalStorageManager() } catch (e: Exception) { false }
    fun hasVideoPermission(context: Context): Boolean =
        context.checkSelfPermission(videoPermission()) == PackageManager.PERMISSION_GRANTED
    fun isVideoName(name: String, mime: String?): Boolean {
        if (mime != null && mime.startsWith("video/")) return true
        return name.substringAfterLast('.', "").lowercase() in exts
    }
    fun dedupeKey(name: String, sizeBytes: Long): String =
        name.lowercase() + "|" + sizeBytes
    // Returns real size if the URI can actually be opened, else -1.
    fun openableSize(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1
        } catch (e: Exception) { -1 }
    }
    fun fileReadable(f: File): Boolean {
        if (!f.canRead() || f.length() <= 0) return false
        return try { FileInputStream(f).use { it.read() >= 0 } }
        catch (e: Exception) { false }
    }
    fun scan(context: Context, trees: List<String> = emptyList(),
             folders: List<String> = emptyList()): ScanResult {
        val out = LinkedHashMap<String, MediaEntry>()
        val seen = HashSet<String>()
        var phantoms = 0
        fun add(e: MediaEntry) {
            val k = dedupeKey(e.rawName, e.sizeBytes)
            if (k in seen || out.containsKey(e.uri)) return
            seen.add(k); out[e.uri] = e
        }
        for (tree in trees) {
            try { phantoms += scanTree(context, tree, ::add) }
            catch (e: Exception) { LogRing.add("Tree scan: ${e.message}") }
        }
        try { phantoms += scanMediaStore(context, ::add) }
        catch (e: Exception) { LogRing.add("MediaStore scan: ${e.message}") }
        for (folder in folders) {
            try { phantoms += walk(File(folder), 0, ::add) }
            catch (e: Exception) { LogRing.add("Folder scan: ${e.message}") }
        }
        try { phantoms += scanVolumes(context, ::add) }
        catch (e: Exception) { LogRing.add("Volume scan: ${e.message}") }
        LogRing.add("Library scan: ${out.size} playable, $phantoms unopenable " +
            "(permission=${hasVideoPermission(context)}, trees=${trees.size}, folders=${folders.size})")
        return ScanResult(out.values.sortedBy { it.title }, phantoms)
    }
    fun treeDisplayName(context: Context, treeUri: String): String {
        return try {
            DocumentFile.fromTreeUri(context, Uri.parse(treeUri))?.name ?: treeUri
        } catch (e: Exception) { treeUri }
    }
    private fun scanTree(context: Context, treeUri: String,
                         add: (MediaEntry) -> Unit): Int {
        var phantoms = 0
        val root = DocumentFile.fromTreeUri(context, Uri.parse(treeUri)) ?: return 0
        val rootName = root.name ?: "FOLDER"
        fun walk(dir: DocumentFile, rel: String, depth: Int) {
            if (depth > 8) return
            val kids = try { dir.listFiles() } catch (e: Exception) { emptyArray() }
            for (f in kids) {
                val name = f.name ?: continue
                if (f.isDirectory) {
                    if (!name.startsWith(".")) walk(f, if (rel.isEmpty()) name else "$rel/$name", depth + 1)
                } else if (isVideoName(name, f.type)) {
                    val real = openableSize(context, f.uri)
                    if (real < 0) { phantoms++; continue }
                    add(MediaEntry(f.uri.toString(), name, Titles.clean(name), 0,
                        if (real > 0) real else f.length(),
                        if (rel.isEmpty()) rootName else "$rootName/$rel", treeUri))
                }
            }
        }
        walk(root, "", 0)
        LogRing.add("Tree $rootName scanned")
        return phantoms
    }
    private fun scanMediaStore(context: Context, add: (MediaEntry) -> Unit): Int {
        var phantoms = 0
        val volumes = try {
            MediaStore.getExternalVolumeNames(context)
        } catch (e: Exception) { setOf(MediaStore.VOLUME_EXTERNAL) }
        LogRing.add("MediaStore volumes: $volumes")
        for (volume in volumes) {
            val base = MediaStore.Video.Media.getContentUri(volume)
            val cols = arrayOf(
                MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.RELATIVE_PATH, MediaStore.Video.Media.BUCKET_DISPLAY_NAME
            )
            try {
                context.contentResolver.query(base, cols, null, null,
                    MediaStore.Video.Media.DISPLAY_NAME + " ASC")?.use { c ->
                    val iId = c.getColumnIndexOrThrow(cols[0])
                    val iName = c.getColumnIndexOrThrow(cols[1])
                    val iDur = c.getColumnIndexOrThrow(cols[2])
                    val iSize = c.getColumnIndexOrThrow(cols[3])
                    val iRel = c.getColumnIndex(cols[4])
                    val iBucket = c.getColumnIndex(cols[5])
                    while (c.moveToNext()) {
                        val name = c.getString(iName) ?: continue
                        val uri = Uri.withAppendedPath(base, c.getLong(iId).toString())
                        val real = openableSize(context, uri)
                        if (real < 0) { phantoms++; continue }
                        val rel = if (iRel >= 0) (c.getString(iRel) ?: "") else ""
                        val bucket = if (iBucket >= 0) (c.getString(iBucket) ?: "") else ""
                        val folder = rel.trim('/').ifEmpty { bucket }
                        add(MediaEntry(uri.toString(), name, Titles.clean(name),
                            c.getLong(iDur),
                            if (real > 0) real else c.getLong(iSize),
                            if (folder.isEmpty()) "$volume/$name" else "$volume/$folder/$name",
                            "bucket:$volume:$folder"))
                    }
                }
            } catch (e: Exception) {
                LogRing.add("MediaStore volume $volume: ${e.message}")
            }
        }
        return phantoms
    }
    fun storageRoots(context: Context): List<File> {
        val roots = mutableListOf<File>()
        val sm = context.getSystemService(StorageManager::class.java)
        sm?.storageVolumes?.forEach { v ->
            try { v.directory?.let { roots.add(it) } } catch (e: Exception) { }
        }
        @Suppress("DEPRECATION")
        roots.add(Environment.getExternalStorageDirectory())
        return roots.distinctBy { it.absolutePath }.filter { it.exists() }
    }
    private fun scanVolumes(context: Context, add: (MediaEntry) -> Unit): Int {
        var phantoms = 0
        for (root in storageRoots(context)) {
            LogRing.add("Scanning ${root.absolutePath}")
            phantoms += walk(root, 0, add)
        }
        return phantoms
    }
    private fun walk(dir: File, depth: Int, add: (MediaEntry) -> Unit): Int {
        if (depth > 6) return 0
        var phantoms = 0
        val kids = try { dir.listFiles() } catch (e: Exception) { null } ?: return 0
        for (f in kids) {
            if (f.isDirectory) {
                if (!f.name.startsWith(".")) phantoms += walk(f, depth + 1, add)
            } else if (f.extension.lowercase() in exts) {
                if (!fileReadable(f)) { phantoms++; continue }
                add(MediaEntry(Uri.fromFile(f).toString(), f.name,
                    Titles.clean(f.name), 0, f.length(), f.absolutePath))
            }
        }
        return phantoms
    }
    fun subDirs(dir: File): List<File> =
        (try { dir.listFiles() } catch (e: Exception) { null } ?: emptyArray())
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .sortedBy { it.name.lowercase() }
    fun videoCountIn(dir: File): Int =
        (try { dir.listFiles() } catch (e: Exception) { null } ?: emptyArray())
            .count { it.isFile && it.extension.lowercase() in exts }
    fun folders(entries: List<MediaEntry>): List<String> =
        entries.mapNotNull { e -> e.path.substringBeforeLast('/', "").ifEmpty { null } }
            .distinct().sorted()
    fun sizeText(bytes: Long): String {
        if (bytes <= 0) return ""
        return when {
            bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
            bytes >= 10_000_000 -> "%.0f MB".format(bytes / 1_000_000.0)
            bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
            bytes >= 1_000 -> "%.0f KB".format(bytes / 1_000.0)
            else -> "$bytes B"
        }
    }
    fun errorText(codeName: String, causeClass: String?, causeMsg: String?,
                  fileName: String, scheme: String?): String {
        val cause = listOfNotNull(causeClass, causeMsg).joinToString(": ")
        return "PLAYBACK ERROR $codeName\n$fileName (${scheme ?: "?"})\n$cause"
    }
}
