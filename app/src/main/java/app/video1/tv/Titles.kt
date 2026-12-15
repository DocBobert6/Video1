package app.video1.tv

object Titles {
    private val junk = setOf(
        "1080p","720p","480p","2160p","4k","bluray","blu-ray","bdrip","brrip","webrip","web-dl","webdl",
        "hdtv","dvdrip","x264","x265","h264","h265","hevc","avc","aac","ac3","dts","truehd","atmos",
        "remux","proper","repack","extended","unrated","hdr","hdr10","dv","10bit","yify","rarbg","galaxyrg"
    )
    fun clean(rawName: String): String {
        var name = rawName.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        if (dot > 0) name = name.substring(0, dot)
        name = name.replace('_', ' ').replace('.', ' ').replace('-', ' ')
        val tokens = name.split(Regex("\\s+")).filter { it.isNotBlank() }
        val out = mutableListOf<String>()
        var year: String? = null
        for (t in tokens) {
            val low = t.lowercase().trim('[', ']', '(', ')')
            if (low.matches(Regex("(19|20)\\d\\d")) && out.isNotEmpty()) { year = low; break }
            if (low in junk) break
            if (low.matches(Regex("s\\d\\de\\d\\d"))) { out.add(low.uppercase()); continue }
            out.add(t.trim('[', ']', '(', ')'))
        }
        var title = out.joinToString(" ").trim()
        if (title.isEmpty()) title = rawName.substringBeforeLast('.')
        if (year != null) title = "$title ($year)"
        return title.uppercase()
    }
    fun bracket(fraction: Double, width: Int = 6): String {
        val f = fraction.coerceIn(0.0, 1.0)
        val filled = (f * width).toInt().coerceIn(0, width)
        return "[" + "#".repeat(filled) + "-".repeat(width - filled) + "]"
    }
    fun time(ms: Long): String {
        if (ms < 0) return "0:00"
        val s = ms / 1000
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
    fun resumeDecision(fromContinue: Boolean, posMs: Long, durMs: Long): String {
        if (posMs < 10_000) return "START"
        if (durMs > 0 && posMs > durMs * 0.95) return "START"
        return if (fromContinue) "RESUME" else "ASK"
    }
}
