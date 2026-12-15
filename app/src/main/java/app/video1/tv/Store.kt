package app.video1.tv

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Every field is Compose snapshot state. Alpha.1 used plain vars, so a
// setting changed in adjustRow invalidated nothing and only appeared
// after a focus scroll forced recomposition (Robert's device report).
class Settings(
    osdColorInit: String = "GREEN",
    fontSizeInit: String = "NORMAL",
    heroInit: Boolean = false,
    blipsInit: Boolean = false,
    warmupInit: Boolean = true,
    autoplayInit: Boolean = false,
    subtitleStyleInit: String = "OSD",
    subtitleSizeInit: String = "NORMAL",
    overscanInit: Int = 2,
    pictureModeInit: String = "CLEAN",
    whitePointInit: String = "WARM",
    crtPresetInit: String = "TOSHIBA",
    crtTubeInit: String = "TOSHIBA",
    crtSignalInit: Int = 6,
    crtMaskInit: Int = 4,
    crtScanlinesInit: Int = 3,
    crtCurvatureInit: Int = 7,
    crtBloomInit: Int = 3,
    crtOverscanInit: Int = 5,
    audioSyncMsInit: Int = 50
) {
    var osdColor by mutableStateOf(osdColorInit)
    var fontSize by mutableStateOf(fontSizeInit)
    var hero by mutableStateOf(heroInit)
    var blips by mutableStateOf(blipsInit)
    var warmup by mutableStateOf(warmupInit)
    var autoplay by mutableStateOf(autoplayInit)
    var subtitleStyle by mutableStateOf(subtitleStyleInit)
    var subtitleSize by mutableStateOf(subtitleSizeInit)
    var overscan by mutableIntStateOf(overscanInit)
    var pictureMode by mutableStateOf(pictureModeInit)
    var whitePoint by mutableStateOf(whitePointInit)
    var crtPreset by mutableStateOf(crtPresetInit)
    var crtTube by mutableStateOf(crtTubeInit)
    var crtSignal by mutableIntStateOf(crtSignalInit)
    var crtMask by mutableIntStateOf(crtMaskInit)
    var crtScanlines by mutableIntStateOf(crtScanlinesInit)
    var crtCurvature by mutableIntStateOf(crtCurvatureInit)
    var crtBloom by mutableIntStateOf(crtBloomInit)
    var crtOverscan by mutableIntStateOf(crtOverscanInit)
    // Lip-sync compensation: positive delays audio vs picture.
    var audioSyncMs by mutableIntStateOf(audioSyncMsInit)
}

// Subtle preset value until the 2.2 migration flag is saved;
// afterwards the user's own slider values stand.
private fun subtle(
    prefs: android.content.SharedPreferences, key: String, def: Int,
    pick: (CrtSliders) -> Int
): Int {
    if (prefs.getBoolean("crtSubtle22", false)) return prefs.getInt(key, def)
    val tube = CrtPresets.normalise(
        prefs.getString("crtTube", prefs.getString("crtPreset", "TOSHIBA"))
            ?: "TOSHIBA")
    return pick(CrtPresets.sliders(tube))
}

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("video1", Context.MODE_PRIVATE)
    val settings = Settings(
        osdColorInit = prefs.getString("osdColor", "GREEN") ?: "GREEN",
        fontSizeInit = prefs.getString("fontSize", "NORMAL") ?: "NORMAL",
        heroInit = prefs.getBoolean("hero", false),
        blipsInit = prefs.getBoolean("blips", false),
        warmupInit = prefs.getBoolean("warmup", true),
        autoplayInit = prefs.getBoolean("autoplay", false),
        subtitleStyleInit = prefs.getString("subtitleStyle", "OSD") ?: "OSD",
        subtitleSizeInit = prefs.getString("subtitleSize", "NORMAL") ?: "NORMAL",
        overscanInit = prefs.getInt("overscan", 2),
        pictureModeInit = CrtModes.normalise(prefs.getString("pictureMode", "CLEAN") ?: "CLEAN"),
        whitePointInit = prefs.getString("whitePoint", "WARM") ?: "WARM",
        // Pre-2.1 preset names migrate to TOSHIBA (slot-mask continuity).
        crtPresetInit = CrtPresets.normalise(
            prefs.getString("crtPreset", "TOSHIBA") ?: "TOSHIBA"),
        crtTubeInit = CrtPresets.normalise(
            prefs.getString("crtTube", prefs.getString("crtPreset", "TOSHIBA"))
                ?: "TOSHIBA"),
        // 2.2 one-time migration: saved alpha.2 values were the
        // too-visible grid, so reset sliders to subtle preset once.
        crtSignalInit = subtle(prefs, "crtSignal", 6) { it.signal },
        crtMaskInit = subtle(prefs, "crtMask", 4) { it.mask },
        // 2.3: scanlines still slightly too noticeable by default;
        // reset only that slider once to the softer preset value.
        crtScanlinesInit = if (prefs.getBoolean("crtSubtle23", false))
            prefs.getInt("crtScanlines", 3)
            else subtle(prefs, "crtScanlines", 3) { it.scanlines },
        crtCurvatureInit = subtle(prefs, "crtCurvature", 7) { it.curvature },
        crtBloomInit = subtle(prefs, "crtBloom", 3) { it.bloom },
        crtOverscanInit = prefs.getInt("crtOverscan", 5),
        audioSyncMsInit = prefs.getInt("audioSyncMs", 50)
    )
    // SAF document-tree URIs the user added via ADD FOLDER, persisted
    // across restarts (persistable URI permission taken at pick time).
    fun trees(): List<String> =
        (prefs.getString("trees", "") ?: "").split("\n").filter { it.isNotEmpty() }
    fun addTree(uri: String) {
        val cur = trees()
        if (uri !in cur) prefs.edit().putString("trees", (cur + uri).joinToString("\n")).apply()
    }
    fun removeTree(uri: String) {
        prefs.edit().putString("trees", trees().filter { it != uri }.joinToString("\n")).apply()
    }
    // Folders added via the in-app browser (no SAF picker on Robert's
    // Google TV build), persisted as absolute paths.
    fun folders(): List<String> =
        (prefs.getString("folders", "") ?: "").split("\n").filter { it.isNotEmpty() }
    fun addFolder(path: String) {
        val cur = folders()
        if (path !in cur) prefs.edit().putString("folders", (cur + path).joinToString("\n")).apply()
    }
    fun removeFolder(path: String) {
        prefs.edit().putString("folders", folders().filter { it != path }.joinToString("\n")).apply()
    }
    fun saveSettings() {
        val s = settings
        prefs.edit()
            .putString("osdColor", s.osdColor).putString("fontSize", s.fontSize)
            .putBoolean("hero", s.hero).putBoolean("blips", s.blips)
            .putBoolean("warmup", s.warmup).putBoolean("autoplay", s.autoplay)
            .putString("subtitleStyle", s.subtitleStyle)
            .putString("subtitleSize", s.subtitleSize)
            .putInt("overscan", s.overscan)
            .putString("pictureMode", s.pictureMode)
            .putString("whitePoint", s.whitePoint)
            .putString("crtPreset", s.crtPreset)
            .putString("crtTube", s.crtTube)
            .putInt("crtSignal", s.crtSignal)
            .putInt("crtMask", s.crtMask)
            .putInt("crtScanlines", s.crtScanlines)
            .putInt("crtCurvature", s.crtCurvature)
            .putInt("crtBloom", s.crtBloom)
            .putInt("crtOverscan", s.crtOverscan)
            .putInt("audioSyncMs", s.audioSyncMs)
            .putBoolean("crtSubtle22", true)
            .putBoolean("crtSubtle23", true).apply()
    }
    fun saveResume(uri: String, title: String, pos: Long, dur: Long) {
        prefs.edit().putString("r:$uri", "$pos|$dur|${System.currentTimeMillis()}|$title").apply()
    }
    fun resume(uri: String): LongArray? {
        val v = prefs.getString("r:$uri", null) ?: return null
        val p = v.split("|")
        if (p.size < 3) return null
        return longArrayOf(p[0].toLongOrNull() ?: 0, p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0)
    }
    fun resumeTitle(uri: String): String {
        val v = prefs.getString("r:$uri", null) ?: return ""
        return v.split("|").getOrElse(3) { "" }
    }
    fun allResume(): List<Pair<String, LongArray>> {
        return prefs.all.entries.filter { it.key.startsWith("r:") }
            .mapNotNull { e -> resume(e.key.removePrefix("r:"))?.let { e.key.removePrefix("r:") to it } }
            .sortedByDescending { it.second[2] }
    }
    fun markWatched(uri: String, dur: Long) = saveResume(uri, resumeTitle(uri), dur, dur)
}

object LogRing {
    private val lines = ArrayDeque<String>()
    @Synchronized fun add(msg: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        lines.addLast("$ts $msg")
        while (lines.size > 400) lines.removeFirst()
    }
    @Synchronized fun text(): String = lines.joinToString("\n")
    fun writeCrash(context: Context, t: Throwable) {
        try {
            val f = File(context.filesDir, "crash.log")
            f.appendText(Date().toString() + "\n" + t.stackTraceToString() + "\n---\n")
            val txt = f.readText()
            if (txt.length > 60000) f.writeText(txt.takeLast(60000))
        } catch (e: Exception) { }
    }
    fun crashText(context: Context): String {
        val f = File(context.filesDir, "crash.log")
        return if (f.exists()) f.readText().takeLast(8000) else "(no crashes recorded)"
    }
}
