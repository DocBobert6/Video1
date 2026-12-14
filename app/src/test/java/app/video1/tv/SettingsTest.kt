package app.video1.tv

import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    // Regression for alpha.1: settings were plain vars, so changing one
    // invalidated nothing and the UI only updated after a focus scroll.
    // Snapshot-backed fields must notify apply observers immediately.
    @Test fun settingChangeNotifiesSnapshot() {
        val s = Settings()
        var notified = 0
        val handle = Snapshot.registerApplyObserver { _, _ -> notified++ }
        try {
            Snapshot.withMutableSnapshot { s.fontSize = "LARGE" }
            Snapshot.withMutableSnapshot { s.osdColor = "AMBER" }
            Snapshot.withMutableSnapshot { s.overscan = 4 }
        } finally {
            handle.dispose()
        }
        assertEquals("LARGE", s.fontSize)
        assertEquals("AMBER", s.osdColor)
        assertEquals(4, s.overscan)
        assertTrue("expected snapshot notifications, got $notified", notified >= 3)
    }

    @Test fun videoNameDetection() {
        assertTrue(Library.isVideoName("movie.mkv", null))
        assertTrue(Library.isVideoName("clip", "video/mp4"))
        assertEquals(false, Library.isVideoName("notes.txt", "text/plain"))
        assertEquals(false, Library.isVideoName("cover.jpg", "image/jpeg"))
    }
}
