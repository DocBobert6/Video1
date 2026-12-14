package app.video1.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
    @Test fun sizeTextRealUnits() {
        assertEquals("", Library.sizeText(0))
        assertEquals("500 B", Library.sizeText(500))
        assertEquals("512 KB", Library.sizeText(512_000))
        assertEquals("1.0 MB", Library.sizeText(1_000_000))
        assertEquals("1.4 MB", Library.sizeText(1_400_000))
        assertEquals("700 MB", Library.sizeText(700_000_000))
        assertEquals("1.5 GB", Library.sizeText(1_500_000_000))
        assertEquals("8.2 GB", Library.sizeText(8_200_000_000))
    }
    @Test fun dedupeKeyNormalisesName() {
        assertEquals(Library.dedupeKey("Alien.MKV", 10), Library.dedupeKey("alien.mkv", 10))
        assertTrue(Library.dedupeKey("a.mkv", 10) != Library.dedupeKey("a.mkv", 11))
    }
    @Test fun errorTextHasDetail() {
        val t = Library.errorText("ERROR_CODE_IO_FILE_NOT_FOUND",
            "FileNotFoundException", "Permission denied", "alien.mkv", "file")
        assertTrue(t.contains("ERROR_CODE_IO_FILE_NOT_FOUND"))
        assertTrue(t.contains("alien.mkv (file)"))
        assertTrue(t.contains("FileNotFoundException: Permission denied"))
    }
}
