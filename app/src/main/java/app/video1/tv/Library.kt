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

data class ScanResult(val entries: List<MediaEntry>, val phantoms: Int,
                      val invalid: Int = 0, val invalidSample: String = "")

// Result of opening an entry and reading its first bytes. Alpha.3
// device evidence: MKV and MP4 both failed container sniffing with
// every extractor present, and sizes read ~1.3 MB with duration 0 -
// the bytes behind those content URIs are not a video container
// header (stub/truncated/encrypted files, or wrong data). Probing
// the header at scan time distinguishes that from a player fault.
data class Probe(val sizeBytes: Long, val header: ByteArray, val kind: String) {
    val valid: Boolean get() = kind != "UNKNOWN" && kind != "EMPTY" && kind != "ASF/WMV"
    fun hex(): String = Library.hex(header)
    fun describe(name: String): String =
        "$name size=$sizeBytes header=$kind [${hex()}]"
}

object Library {
    // Set during scan(); read back into ScanResult. Scan is single
    // threaded (one background thread in Ui.rescan).
    var invalidCount: Int = 0
    var invalidSample: String = ""
    fun noteInvalid(name: String, probe: Probe) {
        invalidCount++
        if (invalidSample.isEmpty()) invalidSample = probe.describe(name)
    }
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
    fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { "%02X".format(it) }
    // Classify a container by its first bytes. Covers plan formats:
    // MKV/WebM EBML, MP4/MOV box, AVI RIFF, FLV, Ogg, TS/M2TS sync,
    // MPEG PS, ASF (WMV, recognised so it can be named, not played).
    fun headerKind(b: ByteArray): String {
        if (b.size < 4) return "EMPTY"
        fun at(i: Int) = b[i].toInt() and 0xFF
        fun ascii(from: Int, len: Int) =
            if (b.size >= from + len) String(b, from, len, Charsets.US_ASCII) else ""
        return when {
            at(0) == 0x1A && at(1) == 0x45 && at(2) == 0xDF && at(3) == 0xA3 -> "EBML/MATROSKA"
            ascii(4, 4) in setOf("ftyp", "styp", "moov", "mdat", "free", "skip", "wide", "pnot") -> "MP4"
            ascii(0, 4) == "RIFF" -> "RIFF/AVI"
            ascii(0, 3) == "FLV" -> "FLV"
            ascii(0, 4) == "OggS" -> "OGG"
            at(0) == 0x47 -> "TS"
            b.size > 4 && at(4) == 0x47 -> "M2TS"
            at(0) == 0 && at(1) == 0 && at(2) == 1 && (at(3) == 0xBA || at(3) == 0xB3) -> "MPEG-PS"
            at(0) == 0x30 && at(1) == 0x26 && at(2) == 0xB2 && at(3) == 0x75 -> "ASF/WMV"
            else -> "UNKNOWN"
        }
    }
    // Open the URI, read first 16 bytes, report real opened length.
    // sizeBytes is the opened stream length (statSize), -1 if the
    // URI cannot be opened at all.
    fun probeUri(context: Context, uri: Uri): Probe {
        var size = -1L
        var header = ByteArray(0)
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { size = it.statSize }
        } catch (e: Exception) { }
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArray(16)
                var read = 0
                while (read < 16) {
                    val n = input.read(buf, read, 16 - read)
                    if (n < 0) break
                    read += n
                }
                header = buf.copyOf(read)
            }
        } catch (e: Exception) { }
        if (size < 0 && header.isEmpty()) return Probe(-1, header, "EMPTY")
        return Probe(size, header, headerKind(header))
    }
    fun probeFile(f: File): Probe {
        var header = ByteArray(0)
        try {
            FileInputStream(f).use { input ->
                val buf = ByteArray(16)
                var read = 0
                while (read < 16) {
                    val n = input.read(buf, read, 16 - read)
                    if (n < 0) break
                    read += n
                }
                header = buf.copyOf(read)
            }
        } catch (e: Exception) { return Probe(-1, header, "EMPTY") }
        return Probe(f.length(), header, headerKind(header))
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
        invalidCount = 0; invalidSample = ""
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
        LogRing.add("Library scan: ${out.size} playable, $phantoms unopenable, " +
            "$invalidCount not-a-video-container " +
            "(permission=${hasVideoPermission(context)}, trees=${trees.size}, folders=${folders.size})")
        if (invalidSample.isNotEmpty()) {
            DiagState.lastProbe = invalidSample
            LogRing.add("Invalid sample: $invalidSample")
        }
        return ScanResult(out.values.sortedBy { it.title }, phantoms,
            invalidCount, invalidSample)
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
                    val probe = probeUri(context, f.uri)
                    if (probe.sizeBytes < 0) { phantoms++; continue }
                    if (!probe.valid) { noteInvalid(name, probe); continue }
                    add(MediaEntry(f.uri.toString(), name, Titles.clean(name), 0,
                        if (probe.sizeBytes > 0) probe.sizeBytes else f.length(),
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
                        val probe = probeUri(context, uri)
                        if (probe.sizeBytes < 0) { phantoms++; continue }
                        if (!probe.valid) { noteInvalid(name, probe); continue }
                        val storedSize = c.getLong(iSize)
                        if (storedSize > 0 && probe.sizeBytes > 0 &&
                            storedSize != probe.sizeBytes) {
                            LogRing.add("Size mismatch $name: MediaStore SIZE=" +
                                "$storedSize opened=${probe.sizeBytes}")
                        }
                        val rel = if (iRel >= 0) (c.getString(iRel) ?: "") else ""
                        val bucket = if (iBucket >= 0) (c.getString(iBucket) ?: "") else ""
                        val folder = rel.trim('/').ifEmpty { bucket }
                        add(MediaEntry(uri.toString(), name, Titles.clean(name),
                            c.getLong(iDur),
                            // Opened length wins; stored SIZE only if
                            // the opened length is unknown. Header was
                            // verified above, so this size is a real
                            // video file's size, never a stub's.
                            if (probe.sizeBytes > 0) probe.sizeBytes else storedSize,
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
                val probe = probeFile(f)
                if (!probe.valid) { noteInvalid(f.name, probe); continue }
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
