package app.video1.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.media3.extractor.DefaultExtractorsFactory
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
    @Test fun headerKindClassifiesContainers() {
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        assertEquals("EBML/MATROSKA",
            Library.headerKind(b(0x1A, 0x45, 0xDF, 0xA3, 0x93, 0x42, 0x82, 0x88)))
        assertEquals("MP4", Library.headerKind(
            b(0, 0, 0, 0x18) + "ftypisom".toByteArray()))
        assertEquals("RIFF/AVI", Library.headerKind("RIFFxxxxAVI ".toByteArray()))
        assertEquals("FLV", Library.headerKind("FLV\u0001".toByteArray()))
        assertEquals("OGG", Library.headerKind("OggS".toByteArray()))
        assertEquals("TS", Library.headerKind(b(0x47, 0x40, 0x00, 0x10)))
        assertEquals("UNKNOWN", Library.headerKind("not a video!!".toByteArray()))
        assertEquals("EMPTY", Library.headerKind(ByteArray(0)))
        assertEquals("1A 45 DF A3", Library.hex(b(0x1A, 0x45, 0xDF, 0xA3)))
    }
    @Test fun defaultExtractorsIncludeMatroskaAndFriends() {
        val names = DefaultExtractorsFactory().createExtractors()
            .map { it.javaClass.simpleName }
        for (expected in listOf("MatroskaExtractor", "Mp4Extractor",
            "FragmentedMp4Extractor", "TsExtractor", "FlvExtractor",
            "OggExtractor", "AviExtractor", "WavExtractor",
            "FlacExtractor", "AdtsExtractor")) {
            assertTrue(expected + " missing from " + names, expected in names)
        }
    }
}
