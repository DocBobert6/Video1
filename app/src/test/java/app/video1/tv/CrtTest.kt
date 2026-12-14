package app.video1.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrtTest {
    @Test fun defaultSlidersMapToPlanDefaults() {
        val p = CrtMapping.params(Settings())
        assertFalse(p.authentic)
        assertEquals(0.35f, p.signal, 0.001f)
        assertEquals(0.5f, p.maskStrength, 0.001f)
        assertEquals(0.18f, p.scanDepth, 0.001f)
        assertEquals(0.015f, p.curvature, 0.0001f)
        assertEquals(0.3f, p.bloom, 0.001f)
        assertEquals(1.05f, p.overscanZoom, 0.001f)
        // Cool factory white with red push.
        assertTrue(p.whiteGains[0] > 1.0f)
        assertTrue(p.whiteGains[2] > p.whiteGains[1])
    }

    @Test fun warmWhiteIsWarmerThanCool() {
        val cool = CrtMapping.params(Settings(whitePointInit = "COOL"))
        val warm = CrtMapping.params(Settings(whitePointInit = "WARM"))
        assertTrue(warm.whiteGains[2] < cool.whiteGains[2])
    }

    @Test fun authenticModeFlag() {
        val p = CrtMapping.params(Settings(pictureModeInit = "AUTHENTIC"))
        assertTrue(p.authentic)
    }

    @Test fun presetsAreSingleWordsAndApply() {
        val s = Settings()
        for (name in CrtPresets.names) {
            assertFalse(name.contains(" "))
            CrtMapping.applyPreset(s, name)
            assertEquals(name, s.crtPreset)
            assertTrue(s.crtSignal in 0..20)
            assertTrue(s.crtMask in 0..20)
            assertTrue(s.crtOverscan in 0..10)
        }
        CrtMapping.applyPreset(s, "HEARTH")
        assertEquals(CrtSliders(), CrtSliders(s.crtSignal, s.crtMask, s.crtScanlines,
            s.crtCurvature, s.crtBloom, s.crtOverscan))
    }

    @Test fun sliderExtremesClamp() {
        val s = Settings(crtSignalInit = 99, crtMaskInit = -3, crtOverscanInit = 42)
        val p = CrtMapping.params(s)
        assertEquals(1.0f, p.signal, 0.001f)
        assertEquals(0.0f, p.maskStrength, 0.001f)
        assertEquals(1.10f, p.overscanZoom, 0.001f)
    }

    @Test fun sizesCapAt1080AndSignalCaps() {
        val out = CrtMapping.outputSize(3840, 2160)
        assertEquals(1920, out.width)
        assertEquals(1080, out.height)
        val clean = CrtMapping.signalSize(3840, 2160, false)
        assertEquals(1280, clean.width)
        assertEquals(720, clean.height)
        val authentic = CrtMapping.signalSize(3840, 2160, true)
        assertEquals(640, authentic.width)
        assertEquals(360, authentic.height)
        val fourThree = CrtMapping.outputSize(1440, 1080)
        assertEquals(1440, fourThree.width)
        assertEquals(1080, fourThree.height)
    }

    @Test fun virtualLines360At1080() {
        assertEquals(360f, CrtMapping.virtualLines(1080), 0.001f)
        assertEquals(240f, CrtMapping.virtualLines(720), 0.001f)
    }

    // Shader source sanity. Robolectric cannot compile GLSL on the
    // Mali driver, so this guards structure only; real compile and
    // frame rate are device-gate items.
    @Test fun shaderSourcesSane() {
        for (src in listOf(CrtShaderProgram.VERTEX,
            CrtShaderProgram.SIGNAL_FRAGMENT, CrtShaderProgram.TUBE_FRAGMENT)) {
            assertTrue(src.startsWith("#version 300 es"))
            assertEquals(src.count { it == '{' }, src.count { it == '}' })
            assertEquals(src.count { it == '(' }, src.count { it == ')' })
            assertFalse(src.contains("2.45"))
        }
        assertTrue(CrtShaderProgram.SIGNAL_FRAGMENT.contains("uChroma"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("textureLod"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("gl_FragCoord"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("1.11 / 2.2"))
    }
}
