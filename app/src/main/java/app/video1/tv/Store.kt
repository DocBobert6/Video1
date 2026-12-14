package app.video1.tv

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Settings(
    var osdColor: String = "GREEN",
    var fontSize: String = "NORMAL",
    var hero: Boolean = false,
    var blips: Boolean = false,
    var warmup: Boolean = true,
    var autoplay: Boolean = false,
    var subtitleStyle: String = "OSD",
    var subtitleSize: String = "NORMAL",
    var overscan: Int = 2,
    var pictureMode: String = "CLEAN",
    var whitePoint: String = "COOL"
)

class Store(context: Context) {
    private val prefs = context.getSharedPreferences("video1", Context.MODE_PRIVATE)
    val settings = Settings(
        osdColor = prefs.getString("osdColor", "GREEN") ?: "GREEN",
        fontSize = prefs.getString("fontSize", "NORMAL") ?: "NORMAL",
        hero = prefs.getBoolean("hero", false),
        blips = prefs.getBoolean("blips", false),
        warmup = prefs.getBoolean("warmup", true),
        autoplay = prefs.getBoolean("autoplay", false),
        subtitleStyle = prefs.getString("subtitleStyle", "OSD") ?: "OSD",
        subtitleSize = prefs.getString("subtitleSize", "NORMAL") ?: "NORMAL",
        overscan = prefs.getInt("overscan", 2),
        pictureMode = prefs.getString("pictureMode", "CLEAN") ?: "CLEAN",
        whitePoint = prefs.getString("whitePoint", "COOL") ?: "COOL"
    )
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
            .putString("whitePoint", s.whitePoint).apply()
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
