package app.video1.tv

import org.junit.Assert.assertEquals
import org.junit.Test

class TitlesTest {
    @Test fun cleansSceneName() {
        assertEquals("ALIEN (1979)", Titles.clean("Alien.1979.1080p.BluRay.x264.mkv"))
    }
    @Test fun keepsEpisode() {
        assertEquals("SHOW S01E02", Titles.clean("Show.S01E02.720p.WEB-DL.mkv"))
    }
    @Test fun plainName() {
        assertEquals("HOME VIDEO 98", Titles.clean("Home Video 98.mp4"))
    }
    @Test fun bracketBar() {
        assertEquals("[###---]", Titles.bracket(0.5))
        assertEquals("[------]", Titles.bracket(0.0))
    }
    @Test fun resumeRules() {
        assertEquals("RESUME", Titles.resumeDecision(true, 60_000, 3_600_000))
        assertEquals("ASK", Titles.resumeDecision(false, 60_000, 3_600_000))
        assertEquals("START", Titles.resumeDecision(true, 5_000, 3_600_000))
        assertEquals("START", Titles.resumeDecision(true, 3_500_000, 3_600_000))
    }
    @Test fun timeFormat() {
        assertEquals("1:12:44", Titles.time(4_364_000))
        assertEquals("44:12", Titles.time(2_652_000))
    }
}
