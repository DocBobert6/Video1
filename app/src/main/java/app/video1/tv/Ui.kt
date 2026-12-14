package app.video1.tv

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sin
import kotlin.random.Random

enum class Screen { HOME, LIBRARY, FOLDERS, BROWSE, SEARCH, URL, SETTINGS, CAT, DIAG, LOG, PATTERNS, PLAYER, PICTURE, ASK }

data class RowItem(val label: String, val value: String = "", val action: () -> Unit = {})

@UnstableApi
class AppState(val context: Context) {
    val store = Store(context)
    val settings get() = store.settings
    var screen by mutableStateOf(Screen.HOME)
    var focus by mutableIntStateOf(0)
    var entries by mutableStateOf<List<MediaEntry>>(emptyList())
    var loading by mutableStateOf(true)
    var query by mutableStateOf("")
    var folder by mutableStateOf<String?>(null)
    var cat by mutableStateOf("DISPLAY")
    var message by mutableStateOf("")
    var updateText by mutableStateOf("CHECK FOR UPDATES")
    var lastKeyAt by mutableLongStateOf(System.currentTimeMillis())
    var warmupDone by mutableStateOf(!settings.warmup)
    var pattern by mutableIntStateOf(0)
    var videoPermission by mutableStateOf(Library.hasVideoPermission(context))
    var onAddFolder: () -> Unit = {}
    var onSystemPicker: () -> Unit = {}
    var onAllFilesAccess: () -> Unit = {}
    var systemPickerAvailable: Boolean = false
    var browsePath by mutableStateOf<String?>(null)
    var browseReturn: Screen = Screen.HOME
    var phantoms by mutableIntStateOf(0)
    var onRequestPermission: () -> Unit = {}
    var pendingEntry: MediaEntry? = null
    var pendingPos: Long = 0
    var returnScreen: Screen = Screen.HOME
    val controller = PlayerController(context)
    val lan = LanServer(context)
    init { controller.applyPicture(settings) }
    fun applyPicture() { controller.applyPicture(settings) }
    private var tone: ToneGenerator? = null

    val osd: Color get() = when (settings.osdColor) {
        "AMBER" -> Color(0xFFFFB000); "WHITE" -> Color(0xFFF2F2F2); else -> Color(0xFF39FF5A)
    }
    val dim: Color get() = osd.copy(alpha = 0.55f)
    val fontScale: Float get() = when (settings.fontSize) { "SMALL" -> 0.8f; "LARGE" -> 1.25f; else -> 1f }

    fun blip() {
        if (!settings.blips) return
        try {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 30)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 60)
        } catch (e: Exception) { }
    }
    fun go(s: Screen) { screen = s; focus = 0; blip() }
    fun loadLibrary() {
        loading = true
        val trees = store.trees()
        val folders = store.folders()
        thread {
            val result = Library.scan(context, trees, folders)
            entries = result.entries; phantoms = result.phantoms; loading = false
            if (result.entries.isEmpty() && result.phantoms > 0) {
                message = "FOUND ${result.phantoms} VIDEOS BUT NONE COULD BE OPENED - " +
                    "USE ADD FOLDER OR ALL FILES ACCESS"
            } else if (result.phantoms > 0) {
                message = "${result.entries.size} PLAYABLE VIDEOS " +
                    "(${result.phantoms} FOUND BUT NOT OPENABLE, HIDDEN)"
            }
        }
    }
    fun libraryList(): List<MediaEntry> {
        var list = entries
        if (folder != null) list = list.filter { it.folderKey == folder || it.path.startsWith(folder!!) }
        if (query.isNotEmpty()) list = list.filter { it.title.contains(query, true) || it.rawName.contains(query, true) }
        return list
    }
    fun libraryHeaderRows(): Int = if (videoPermission) 1 else 2
    fun continueEntries(): List<MediaEntry> {
        val byUri = entries.associateBy { it.uri }
        return store.allResume().mapNotNull { (uri, r) ->
            val e = byUri[uri] ?: MediaEntry(uri, uri.substringAfterLast('/'), Titles.clean(uri.substringAfterLast('/')), r[1], 0, "")
            if (r[0] > 10_000 && (r[1] == 0L || r[0] < r[1] * 0.95)) e else null
        }
    }
    fun openEntry(e: MediaEntry, fromContinue: Boolean, from: Screen) {
        returnScreen = from
        val r = store.resume(e.uri)
        val pos = r?.get(0) ?: 0; val dur = r?.get(1) ?: e.durationMs
        when (Titles.resumeDecision(fromContinue, pos, dur)) {
            "RESUME" -> startPlayback(e, pos)
            "ASK" -> { pendingEntry = e; pendingPos = pos; go(Screen.ASK) }
            else -> startPlayback(e, 0)
        }
    }
    fun startPlayback(e: MediaEntry, pos: Long) {
        controller.onEnded = {
            store.markWatched(e.uri, controller.player.duration.coerceAtLeast(0))
            if (settings.autoplay) {
                val idx = entries.indexOfFirst { it.uri == e.uri }
                val next = entries.getOrNull(idx + 1)
                if (next != null) startPlayback(next, 0) else { screen = returnScreen; focus = 0 }
            } else { screen = returnScreen; focus = 0 }
        }
        controller.onError = { message = it }
        controller.play(e, pos)
        screen = Screen.PLAYER; focus = 0
    }
    fun savePosition() {
        val e = controller.current ?: return
        val pos = controller.player.currentPosition
        val dur = controller.player.duration
        if (pos > 0) store.saveResume(e.uri, e.title, pos, if (dur > 0) dur else e.durationMs)
    }
    fun checkUpdates() {
        updateText = "CHECKING..."
        thread {
            try {
                val txt = URL("https://api.github.com/repos/DocBobert6/Video1/releases/latest")
                    .openConnection().apply { setRequestProperty("Accept", "application/vnd.github+json") }
                    .getInputStream().bufferedReader().readText()
                val tag = Regex("\"tag_name\"\\s*:\\s*\"([^\"]+)\"").find(txt)?.groupValues?.get(1) ?: "?"
                updateText = "LATEST: $tag (THIS: v${BuildConfig.VERSION_NAME})"
                LogRing.add("Update check: latest $tag")
            } catch (e: Exception) {
                updateText = "UPDATE CHECK FAILED"
                LogRing.add("Update check failed: ${e.message}")
            }
        }
    }
    fun openReleases() {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/DocBobert6/Video1/releases")))
        } catch (e: Exception) { message = "NO BROWSER FOUND" }
    }
}

fun cycle(current: String, options: List<String>, dir: Int): String {
    val i = options.indexOf(current).coerceAtLeast(0)
    return options[(i + dir + options.size) % options.size]
}

@UnstableApi
fun rowsFor(st: AppState): List<RowItem> {
    val s = st.settings
    return when (st.screen) {
        Screen.HOME -> {
            val cont = st.continueEntries()
            val rows = mutableListOf<RowItem>()
            if (cont.isNotEmpty()) {
                val e = cont.first()
                val r = st.store.resume(e.uri)
                val left = if (r != null && r[1] > 0) Titles.time(r[1] - r[0]) + " LEFT" else ""
                rows.add(RowItem("CONTINUE - ${e.title}", left) { st.openEntry(e, true, Screen.HOME) })
            } else {
                rows.add(RowItem("CONTINUE", "NOTHING YET") { st.go(Screen.LIBRARY) })
            }
            rows.add(RowItem("LIBRARY", "ALL VIDEOS") { st.folder = null; st.query = ""; st.go(Screen.LIBRARY) })
            rows.add(RowItem("USB DRIVE", "FOLDERS") { st.go(Screen.FOLDERS) })
            rows.add(RowItem("ADD FOLDER", "USB / DEVICE") { st.onAddFolder() })
            rows.add(RowItem("PICTURE", s.pictureMode + " / " + s.whitePoint) { st.go(Screen.PICTURE) })
            rows.add(RowItem("SETTINGS", "") { st.go(Screen.SETTINGS) })
            rows
        }
        Screen.LIBRARY -> {
            val list = st.libraryList()
            val head = mutableListOf<RowItem>()
            head.add(RowItem("ADD FOLDER", "PICK USB / DEVICE FOLDER") { st.onAddFolder() })
            if (!st.videoPermission) head.add(RowItem("GRANT VIDEO ACCESS", "ALLOW DEVICE VIDEOS") { st.onRequestPermission() })
            if (list.isEmpty()) head + RowItem(if (st.loading) "SCANNING..." else "NO VIDEOS FOUND - USE ADD FOLDER ABOVE", "")
            else head + list.map { e ->
                val r = st.store.resume(e.uri)
                val value = when {
                    r != null && r[1] > 0 && r[0] > r[1] * 0.95 -> "WATCHED [OK]"
                    r != null && r[0] > 10_000 -> Titles.bracket(if (r[1] > 0) r[0].toDouble() / r[1] else 0.0) +
                        if (r[1] > 0) " " + Titles.time(r[1] - r[0]) + " LEFT" else ""
                    e.durationMs > 0 -> Titles.time(e.durationMs)
                    else -> Library.sizeText(e.sizeBytes)
                }
                RowItem(e.title, value) { st.openEntry(e, false, Screen.LIBRARY) }
            }
        }
        Screen.FOLDERS -> {
            val rows = mutableListOf<RowItem>()
            rows.add(RowItem("ADD FOLDER", "PICK USB / DEVICE FOLDER") { st.onAddFolder() })
            if (!st.videoPermission) rows.add(RowItem("GRANT VIDEO ACCESS", "ALLOW DEVICE VIDEOS") { st.onRequestPermission() })
            for (tree in st.store.trees()) {
                val name = Library.treeDisplayName(st.context, tree)
                rows.add(RowItem("FOLDER: " + name.uppercase(), "ADDED") {
                    st.folder = tree; st.query = ""; st.go(Screen.LIBRARY)
                })
                rows.add(RowItem("REMOVE: " + name.uppercase(), "") {
                    st.store.removeTree(tree)
                    try {
                        st.context.contentResolver.releasePersistableUriPermission(
                            android.net.Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (e: Exception) { }
                    st.message = "FOLDER REMOVED"
                    st.loadLibrary()
                })
            }
            for (folder in st.store.folders()) {
                val name = folder.substringAfterLast('/').ifEmpty { folder }
                rows.add(RowItem("FOLDER: " + name.uppercase(), "ADDED") {
                    st.folder = folder; st.query = ""; st.go(Screen.LIBRARY)
                })
                rows.add(RowItem("REMOVE: " + name.uppercase(), "") {
                    st.store.removeFolder(folder)
                    st.message = "FOLDER REMOVED"
                    st.loadLibrary()
                })
            }
            val fs = Library.folders(st.entries.filter { it.folderKey.isEmpty() })
            if (fs.isEmpty() && st.store.trees().isEmpty()) {
                rows.add(RowItem(if (st.loading) "SCANNING..." else "NO FOLDERS YET - ADD FOLDER ABOVE", ""))
            } else {
                fs.forEach { f -> rows.add(RowItem(f.substringAfterLast('/').uppercase().ifEmpty { f }, f) {
                    st.folder = f; st.query = ""; st.go(Screen.LIBRARY)
                }) }
            }
            rows
        }
        Screen.BROWSE -> {
            val rows = mutableListOf<RowItem>()
            val path = st.browsePath
            if (path == null) {
                for (root in Library.storageRoots(st.context)) {
                    val label = if (root.absolutePath.contains("emulated")) "DEVICE STORAGE"
                        else "USB / " + root.name.uppercase()
                    rows.add(RowItem(label, root.absolutePath) {
                        st.browsePath = root.absolutePath; st.focus = 0
                    })
                }
                if (rows.isEmpty()) rows.add(RowItem("NO STORAGE VOLUMES VISIBLE", ""))
            } else {
                val dir = java.io.File(path)
                rows.add(RowItem("ADD THIS FOLDER", Library.videoCountIn(dir).toString() + " VIDEOS HERE") {
                    st.store.addFolder(path)
                    st.message = "FOLDER ADDED - SCANNING"
                    st.folder = path; st.query = ""
                    st.loadLibrary(); st.go(Screen.LIBRARY)
                })
                for (sub in Library.subDirs(dir)) {
                    val n = Library.videoCountIn(sub)
                    rows.add(RowItem(sub.name.uppercase() + "/", if (n > 0) "$n VIDEOS" else "") {
                        st.browsePath = sub.absolutePath; st.focus = 0
                    })
                }
                if (rows.size == 1) rows.add(RowItem("NO SUBFOLDERS VISIBLE HERE", ""))
            }
            rows.add(RowItem("ALL FILES ACCESS", "IF FOLDERS LOOK EMPTY") { st.onAllFilesAccess() })
            if (st.systemPickerAvailable) {
                rows.add(RowItem("SYSTEM FOLDER PICKER", "") { st.onSystemPicker() })
            }
            rows
        }
        Screen.SETTINGS -> listOf(
            RowItem("DISPLAY", "") { st.cat = "DISPLAY"; st.go(Screen.CAT) },
            RowItem("PLAYBACK", "") { st.cat = "PLAYBACK"; st.go(Screen.CAT) },
            RowItem("SYSTEM", "") { st.cat = "SYSTEM"; st.go(Screen.CAT) },
            RowItem("DIAGNOSTICS", "") { st.lan.start(); st.go(Screen.DIAG) },
            RowItem("TEST PATTERNS", "") { st.go(Screen.PATTERNS) },
            RowItem("OPEN URL", "") { st.query = ""; st.go(Screen.URL) },
            RowItem("SEARCH LIBRARY", "") { st.query = ""; st.go(Screen.SEARCH) }
        )
        Screen.CAT -> when (st.cat) {
            "DISPLAY" -> listOf(
                RowItem("OSD COLOUR", s.osdColor),
                RowItem("FONT SIZE", s.fontSize),
                RowItem("CONTINUE HERO", if (s.hero) "ON" else "OFF"),
                RowItem("WARM-UP", if (s.warmup) "ON" else "OFF"),
                RowItem("OVERSCAN INSET", s.overscan.toString() + "%")
            )
            "PLAYBACK" -> listOf(
                RowItem("AUTOPLAY NEXT", if (s.autoplay) "ON" else "OFF"),
                RowItem("UI BLIPS", if (s.blips) "ON" else "OFF"),
                RowItem("SUBTITLE STYLE", s.subtitleStyle),
                RowItem("SUBTITLE SIZE", s.subtitleSize)
            )
            else -> listOf(
                RowItem(st.updateText, "") { st.checkUpdates() },
                RowItem("OPEN RELEASES PAGE", "") { st.openReleases() },
                RowItem("VIEW LOG", "") { st.go(Screen.LOG) },
                RowItem("ABOUT", "VIDEO 1 v" + BuildConfig.VERSION_NAME)
            )
        }
        Screen.PICTURE -> pictureRows(st)
        Screen.ASK -> listOf(
            RowItem("RESUME " + Titles.time(st.pendingPos), "") {
                st.pendingEntry?.let { st.startPlayback(it, st.pendingPos) }
            },
            RowItem("START OVER", "") { st.pendingEntry?.let { st.startPlayback(it, 0) } }
        )
        else -> emptyList()
    }
}

@UnstableApi
fun pictureRows(st: AppState): List<RowItem> {
    val s = st.settings
    fun bar(v: Int, max: Int) = Titles.bracket(v.toDouble() / max, 10)
    return listOf(
        RowItem("MODE", s.pictureMode),
        RowItem("PRESET", s.crtPreset),
        RowItem("SIGNAL", bar(s.crtSignal, 20)),
        RowItem("MASK", bar(s.crtMask, 20)),
        RowItem("SCANLINES", bar(s.crtScanlines, 20)),
        RowItem("CURVATURE", bar(s.crtCurvature, 20)),
        RowItem("BLOOM", bar(s.crtBloom, 20)),
        RowItem("OVERSCAN", bar(s.crtOverscan, 10)),
        RowItem("WHITE POINT", s.whitePoint),
        RowItem("AUDIO SYNC", (if (s.audioSyncMs >= 0) "+" else "") + s.audioSyncMs + " MS"),
        RowItem("OSD COLOUR", s.osdColor),
        RowItem("SUBTITLE STYLE", s.subtitleStyle)
    )
}

// One adjustment path for the PICTURE page and the in-player panel,
// keyed by row label so the two can never drift apart.
fun adjustPictureRow(st: AppState, label: String, dir: Int): Boolean {
    val s = st.settings
    when (label) {
        "MODE" -> s.pictureMode = cycle(s.pictureMode, listOf("CLEAN", "AUTHENTIC", "OFF", "PASSTHROUGH"), dir)
        "PRESET" -> CrtMapping.applyPreset(s, cycle(s.crtPreset, CrtPresets.names, dir))
        "SIGNAL" -> { s.crtSignal = (s.crtSignal + dir).coerceIn(0, 20); s.crtPreset = "CUSTOM" }
        "MASK" -> { s.crtMask = (s.crtMask + dir).coerceIn(0, 20); s.crtPreset = "CUSTOM" }
        "SCANLINES" -> { s.crtScanlines = (s.crtScanlines + dir).coerceIn(0, 20); s.crtPreset = "CUSTOM" }
        "CURVATURE" -> { s.crtCurvature = (s.crtCurvature + dir).coerceIn(0, 20); s.crtPreset = "CUSTOM" }
        "BLOOM" -> { s.crtBloom = (s.crtBloom + dir).coerceIn(0, 20); s.crtPreset = "CUSTOM" }
        "OVERSCAN" -> { s.crtOverscan = (s.crtOverscan + dir).coerceIn(0, 10); s.crtPreset = "CUSTOM" }
        "WHITE POINT" -> { s.whitePoint = cycle(s.whitePoint, listOf("COOL", "WARM"), dir); s.crtPreset = "CUSTOM" }
        "AUDIO SYNC" -> s.audioSyncMs = (s.audioSyncMs + dir * 10).coerceIn(-200, 200)
        "OSD COLOUR" -> s.osdColor = cycle(s.osdColor, listOf("GREEN", "AMBER", "WHITE"), dir)
        "SUBTITLE STYLE" -> s.subtitleStyle = cycle(s.subtitleStyle, listOf("OSD", "CLEAN WHITE"), dir)
        else -> return false
    }
    st.store.saveSettings(); st.applyPicture(); st.blip()
    return true
}

@UnstableApi
fun adjustRow(st: AppState, dir: Int) {
    val s = st.settings
    val rows = rowsFor(st)
    val label = rows.getOrNull(st.focus)?.label ?: return
    when (label) {
        "OSD COLOUR" -> s.osdColor = cycle(s.osdColor, listOf("GREEN", "AMBER", "WHITE"), dir)
        "FONT SIZE" -> s.fontSize = cycle(s.fontSize, listOf("SMALL", "NORMAL", "LARGE"), dir)
        "CONTINUE HERO" -> s.hero = !s.hero
        "WARM-UP" -> s.warmup = !s.warmup
        "AUTOPLAY NEXT" -> s.autoplay = !s.autoplay
        "UI BLIPS" -> s.blips = !s.blips
        "SUBTITLE STYLE" -> s.subtitleStyle = cycle(s.subtitleStyle, listOf("OSD", "CLEAN WHITE"), dir)
        "SUBTITLE SIZE" -> s.subtitleSize = cycle(s.subtitleSize, listOf("SMALL", "NORMAL", "LARGE"), dir)
        "OVERSCAN INSET" -> s.overscan = (s.overscan + dir).coerceIn(0, 5)
        else -> { adjustPictureRow(st, label, dir); return }
    }
    st.store.saveSettings(); st.blip()
}

val OsdFont = FontFamily(Font(R.font.vt323))

@Composable
fun OsdText(text: String, color: Color, size: Float, modifier: Modifier = Modifier) {
    BasicText(text = text, modifier = modifier, style = TextStyle(color = color, fontSize = size.sp, fontFamily = OsdFont))
}

@Composable
fun TubeBackground(osd: Color) {
    // Pure black base, very faint glow fading to black at the edges,
    // very faint scanlines. Alpha.1 drew a hard-edged alpha disc
    // (visible grey/green circle, coloured corners on Robert's set).
    Canvas(Modifier.fillMaxSize().background(Color.Black)) {
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(osd.copy(alpha = 0.045f), Color.Transparent),
                center = center,
                radius = size.maxDimension * 0.72f
            )
        )
        var y = 0f
        while (y < size.height) {
            drawLine(osd.copy(alpha = 0.022f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            y += 4f
        }
    }
}

@UnstableApi
@Composable
fun MenuScreen(st: AppState, title: String) {
    val rows = rowsFor(st)
    val page = 9
    val start = (st.focus - page / 2).coerceIn(0, maxOf(0, rows.size - page))
    val inset = (24 + st.settings.overscan * 10).dp
    Box(Modifier.fillMaxSize()) {
        TubeBackground(st.osd)
        Column(Modifier.fillMaxSize().padding(horizontal = inset, vertical = 28.dp)) {
            Row(Modifier.fillMaxWidth()) {
                OsdText(title, st.osd, 54f * st.fontScale)
                Spacer(Modifier.weight(1f))
                var clock by androidx.compose.runtime.remember { mutableStateOf("") }
                LaunchedEffect(Unit) {
                    while (true) {
                        clock = SimpleDateFormat("h:mm a", Locale.US).format(Date())
                        kotlinx.coroutines.delay(5000)
                    }
                }
                OsdText(clock, st.dim, 30f * st.fontScale)
            }
            if (st.screen == Screen.HOME && st.settings.hero) {
                val cont = st.continueEntries().firstOrNull()
                if (cont != null) {
                    Spacer(Modifier.height(10.dp))
                    OsdText("CONTINUE WATCHING", st.dim, 24f * st.fontScale)
                    OsdText(cont.title, st.osd, 44f * st.fontScale)
                }
            }
            if (st.screen == Screen.PICTURE) {
                OsdText("ADJUSTMENTS APPLY LIVE OVER THE FILM", st.dim, 22f * st.fontScale)
            }
            if ((st.screen == Screen.LIBRARY || st.screen == Screen.FOLDERS) &&
                st.entries.isEmpty() && !st.loading) {
                Spacer(Modifier.height(10.dp))
                OsdText("NO VIDEOS FOUND YET.", st.osd, 26f * st.fontScale)
                OsdText("CHOOSE ADD FOLDER AND BROWSE TO THE FOLDER ON YOUR", st.dim, 22f * st.fontScale)
                OsdText("USB DRIVE OR DEVICE. IT STAYS ADDED.", st.dim, 22f * st.fontScale)
                if (st.phantoms > 0) {
                    OsdText("${st.phantoms} VIDEOS WERE FOUND BUT COULD NOT BE OPENED.", st.osd, 22f * st.fontScale)
                    OsdText("TRY ALL FILES ACCESS INSIDE ADD FOLDER.", st.dim, 22f * st.fontScale)
                }
                if (!st.videoPermission) {
                    OsdText("OR GRANT VIDEO ACCESS TO SHOW VIDEOS ALREADY ON THIS DEVICE.", st.dim, 22f * st.fontScale)
                }
            }
            Spacer(Modifier.height(18.dp))
            rows.drop(start).take(page).forEachIndexed { i, row ->
                val idx = start + i
                val sel = idx == st.focus
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (sel) st.osd else Color.Transparent)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    OsdText((if (sel) "> " else "  ") + row.label, if (sel) Color.Black else st.osd, 32f * st.fontScale, Modifier.weight(1f))
                    if (row.value.isNotEmpty()) OsdText(row.value, if (sel) Color.Black else st.dim, 26f * st.fontScale)
                }
            }
            Spacer(Modifier.weight(1f))
            if (st.screen == Screen.LIBRARY) {
                val cur = st.libraryList().getOrNull(st.focus - st.libraryHeaderRows())
                if (cur != null) {
                    OsdText(
                        cur.rawName + "  " + Library.sizeText(cur.sizeBytes) + "  " + cur.path,
                        st.dim, 20f * st.fontScale
                    )
                }
            }
            if (st.message.isNotEmpty()) OsdText(st.message, st.osd, 22f * st.fontScale)
            OsdText("UP/DN SELECT   OK OPEN   BACK   L/R ADJUST / LETTER JUMP", st.dim, 20f * st.fontScale)
        }
    }
}

@UnstableApi
@Composable
fun TextPage(st: AppState, title: String, body: String) {
    var scroll by androidx.compose.runtime.remember { mutableIntStateOf(0) }
    LaunchedEffect(st.focus) { scroll = st.focus }
    Box(Modifier.fillMaxSize()) {
        TubeBackground(st.osd)
        Column(Modifier.fillMaxSize().padding(36.dp)) {
            OsdText(title, st.osd, 44f * st.fontScale)
            Spacer(Modifier.height(12.dp))
            val lines = body.lines()
            lines.drop(scroll).take(22).forEach { OsdText(it.take(110), st.osd, 22f * st.fontScale) }
            Spacer(Modifier.weight(1f))
            OsdText("UP/DN SCROLL   BACK", st.dim, 20f * st.fontScale)
        }
    }
}

@UnstableApi
@Composable
fun KeyboardScreen(st: AppState, title: String) {
    val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .:/-_"
    val cols = 10
    Box(Modifier.fillMaxSize()) {
        TubeBackground(st.osd)
        Column(Modifier.fillMaxSize().padding(40.dp)) {
            OsdText(title, st.osd, 44f * st.fontScale)
            Spacer(Modifier.height(8.dp))
            OsdText("> " + st.query + "_", st.osd, 36f * st.fontScale)
            Spacer(Modifier.height(16.dp))
            chars.chunked(cols).forEachIndexed { r, rowChars ->
                Row {
                    rowChars.forEachIndexed { c, ch ->
                        val idx = r * cols + c
                        val sel = idx == st.focus
                        Box(
                            Modifier.width(64.dp).background(if (sel) st.osd else Color.Transparent)
                                .padding(vertical = 6.dp)
                        ) {
                            OsdText(ch.toString(), if (sel) Color.Black else st.osd, 34f * st.fontScale,
                                Modifier.padding(start = 18.dp))
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row {
                listOf("ENTER", "DELETE").forEachIndexed { i, label ->
                    val idx = chars.length + i
                    val sel = idx == st.focus
                    Box(
                        Modifier.width(180.dp).background(if (sel) st.osd else Color.Transparent)
                            .padding(vertical = 6.dp)
                    ) {
                        OsdText(label, if (sel) Color.Black else st.osd, 34f * st.fontScale,
                            Modifier.padding(start = 18.dp))
                    }
                    Spacer(Modifier.width(16.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            OsdText("OK TYPE   ENTER KEY DONE   BACK DELETE / EXIT", st.dim, 20f * st.fontScale)
        }
    }
}

@UnstableApi
@Composable
fun PatternsScreen(st: AppState) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(Modifier.fillMaxSize()) {
            when (st.pattern % 3) {
                0 -> {
                    val cols = listOf(Color.White, Color.Yellow, Color.Cyan, Color.Green, Color.Magenta, Color.Red, Color.Blue, Color.Black)
                    val w = size.width / cols.size
                    cols.forEachIndexed { i, c -> drawRect(c, Offset(i * w, 0f), androidx.compose.ui.geometry.Size(w, size.height)) }
                }
                1 -> {
                    var x = 0f
                    while (x <= size.width) { drawLine(Color.White, Offset(x, 0f), Offset(x, size.height)); x += size.width / 16 }
                    var y = 0f
                    while (y <= size.height) { drawLine(Color.White, Offset(0f, y), Offset(size.width, y)); y += size.height / 9 }
                    drawRect(Color.Green, Offset(size.width * 0.025f, size.height * 0.025f),
                        androidx.compose.ui.geometry.Size(size.width * 0.95f, size.height * 0.95f), style = Stroke(3f))
                }
                else -> {
                    var y = 0f; var i = 0
                    while (y < size.height) {
                        drawRect(if (i % 2 == 0) Color.White else Color.Black, Offset(0f, y),
                            androidx.compose.ui.geometry.Size(size.width, 2f))
                        y += 4f; i++
                    }
                }
            }
        }
        OsdText("TEST PATTERN ${st.pattern % 3 + 1}/3 - OK NEXT, BACK EXIT", st.osd, 26f,
            Modifier.padding(28.dp))
    }
}

@UnstableApi
@Composable
fun IdleScreen(st: AppState) {
    var tick by androidx.compose.runtime.remember { mutableLongStateOf(0) }
    LaunchedEffect(Unit) { while (true) { tick = System.currentTimeMillis(); kotlinx.coroutines.delay(2000) } }
    val dx = (sin(tick / 9000.0) * 60).toInt()
    val dy = (sin(tick / 13000.0) * 30).toInt()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(Modifier.fillMaxSize()) {
            val rnd = Random(tick / 2000)
            repeat(900) {
                drawCircle(Color.White.copy(alpha = 0.05f), 1.2f,
                    Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height))
            }
        }
        Column(Modifier.offset(x = (120 + dx).dp, y = (120 + dy).dp)) {
            OsdText("VIDEO 1", st.osd.copy(alpha = 0.35f), 54f)
            OsdText(SimpleDateFormat("h:mm a", Locale.US).format(Date()), st.dim.copy(alpha = 0.5f), 30f)
        }
    }
}

@UnstableApi
@Composable
fun WarmupOverlay(st: AppState) {
    var p by androidx.compose.runtime.remember { mutableStateOf(0f) }
    LaunchedEffect(Unit) {
        val t0 = System.currentTimeMillis()
        while (p < 1f) {
            p = ((System.currentTimeMillis() - t0) / 1200f).coerceIn(0f, 1f)
            kotlinx.coroutines.delay(16)
        }
        st.warmupDone = true
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height * p * p
            drawRect(st.osd.copy(alpha = 0.10f), Offset(0f, (size.height - h) / 2),
                androidx.compose.ui.geometry.Size(size.width, h))
            drawLine(st.osd.copy(alpha = 0.8f * (1f - p)), Offset(0f, size.height / 2),
                Offset(size.width, size.height / 2), strokeWidth = 3f)
        }
    }
}
