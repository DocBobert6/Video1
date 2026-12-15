package app.video1.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrtTest {
    @Test fun defaultSlidersMapToPlanDefaults() {
        val p = CrtMapping.params(Settings())
        assertFalse(p.authentic)
        assertEquals(0.3f, p.signal, 0.001f)
        // 2.2 subtle defaults: roughly half the alpha.2 grid.
        assertEquals(0.2f, p.maskStrength, 0.001f)
        assertEquals(0.054f, p.scanDepth, 0.001f)
        assertEquals(0.0105f, p.curvature, 0.0001f)
        assertEquals(0.15f, p.bloom, 0.001f)
        assertTrue(p.maskFloor >= 0.8f)
        assertTrue(p.maskPitchPx < 4f)
        assertEquals(1.05f, p.overscanZoom, 0.001f)
        // Default tube is Toshiba: slot mask, warm red-push white.
        assertEquals(0f, p.maskType, 0.001f)
        assertEquals(0f, p.damper, 0.001f)
        assertTrue(p.whiteGains[0] > 1.0f)
        assertTrue(p.whiteGains[2] < p.whiteGains[1])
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

    @Test fun onlyTwoTubePresets() {
        assertEquals(listOf("TOSHIBA", "TRINITRON"), CrtPresets.names)
        val s = Settings()
        assertEquals("TOSHIBA", s.crtPreset)
        CrtMapping.applyPreset(s, "TRINITRON")
        assertEquals("TRINITRON", s.crtPreset)
        assertEquals("TRINITRON", s.crtTube)
        assertEquals("COOL", s.whitePoint)
        val tri = CrtMapping.params(s)
        assertEquals(1f, tri.maskType, 0.001f)       // aperture grille
        assertEquals(1f, tri.damper, 0.001f)         // damper wires
        assertTrue(tri.maskPitchPx < 3.4f)           // finer pitch
        assertTrue(tri.maskFloor > 0.8f)             // more beam passes
        assertTrue(tri.curvatureY < tri.curvatureX)  // cylindrical face
        assertTrue(tri.exposure > 1.14f)             // brighter
        CrtMapping.applyPreset(s, "TOSHIBA")
        assertEquals("WARM", s.whitePoint)
        val tos = CrtMapping.params(s)
        assertEquals(0f, tos.maskType, 0.001f)       // slot mask
        assertEquals(0f, tos.damper, 0.001f)
        assertTrue(tos.blackLevel > tri.blackLevel)  // FST Black tint
        assertTrue(tos.curvatureY > 0.5f)            // curve both axes
        // Legacy preset names migrate to Toshiba.
        assertEquals("TOSHIBA", CrtPresets.normalise("HEARTH"))
        assertEquals("TOSHIBA", CrtPresets.normalise("CUSTOM"))
    }

    @Test fun sliderExtremesClamp() {
        val s = Settings(crtSignalInit = 99, crtMaskInit = -3, crtOverscanInit = 42)
        val p = CrtMapping.params(s)
        assertEquals(1.0f, p.signal, 0.001f)
        assertEquals(0.0f, p.maskStrength, 0.001f)
        assertEquals(1.10f, p.overscanZoom, 0.001f)
    }

    @Test fun sizesCapAt720AndSignalCaps() {
        val out = CrtMapping.outputSize(3840, 2160)
        assertEquals(1280, out.width); assertEquals(720, out.height)
        val hd = CrtMapping.outputSize(1920, 1080)
        assertEquals(1280, hd.width); assertEquals(720, hd.height)
        val clean = CrtMapping.signalSize(3840, 2160, false)
        assertEquals(960, clean.width); assertEquals(540, clean.height)
        val authentic = CrtMapping.signalSize(3840, 2160, true)
        assertEquals(640, authentic.width); assertEquals(360, authentic.height)
        val fourThree = CrtMapping.outputSize(1440, 1080)
        assertEquals(960, fourThree.width); assertEquals(720, fourThree.height)
    }

    @Test fun virtualLines360At720Internal() {
        assertEquals(360f, CrtMapping.virtualLines(720), 0.001f)
        assertEquals(540f, CrtMapping.virtualLines(1080), 0.001f)
    }

    @Test fun authenticSlightlyStrongerThanClean() {
        val clean = CrtMapping.params(Settings())
        val auth = CrtMapping.params(Settings(pictureModeInit = "AUTHENTIC"))
        assertTrue(auth.maskStrength > clean.maskStrength)
        assertTrue(auth.scanDepth > clean.scanDepth)
        val max = CrtMapping.params(Settings(crtMaskInit = 20, crtScanlinesInit = 20))
        assertEquals(1.0f, max.maskStrength, 0.001f)
        assertEquals(0.36f, max.scanDepth, 0.001f)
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
        assertFalse(CrtShaderProgram.TUBE_FRAGMENT.contains("textureLod"))
        assertFalse(CrtShaderProgram.TUBE_FRAGMENT.contains("pow("))
        assertFalse(CrtShaderProgram.SIGNAL_FRAGMENT.contains("pow("))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("uMaskType"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("uDamper"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("gl_FragCoord"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("sqrt(col)"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("fwidth"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("coverage"))
    }
    @Test fun glassModeAndCycle() {
        assertEquals(listOf("CLEAN", "AUTHENTIC", "GLASS", "OFF"), CrtModes.names)
        assertEquals("CLEAN", CrtModes.normalise("PASSTHROUGH"))
        assertEquals("GLASS", CrtModes.normalise("GLASS"))
        val g = CrtMapping.params(Settings(pictureModeInit = "GLASS",
            crtMaskInit = 20, crtScanlinesInit = 20, crtSignalInit = 20,
            crtBloomInit = 20, crtOverscanInit = 5))
        assertTrue(g.glass)
        assertEquals(0f, g.maskStrength, 0.001f)
        assertEquals(0f, g.scanDepth, 0.001f)
        assertEquals(0f, g.signal, 0.001f)
        assertEquals(0f, g.bloom, 0.001f)
        assertEquals(0f, g.damper, 0.001f)
        assertEquals(1f, g.exposure, 0.001f)
        assertEquals(0f, g.blackLevel, 0.001f)
        assertTrue(g.whiteGains.all { it == 1f })
        assertTrue(g.curvature > 0f)
        assertTrue(g.sheen > 0f)
        assertEquals(1.05f, g.overscanZoom, 0.001f)
        val out = CrtMapping.outputSize(1920, 1080, true)
        assertEquals(1920, out.width); assertEquals(1080, out.height)
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("uGlass"))
        assertTrue(CrtShaderProgram.TUBE_FRAGMENT.contains("uSheen"))
    }

    @Test fun audioSyncShift() {
        assertEquals(1_050_000L, AudioSyncState.shiftUs(1_000_000L, 50))
        assertEquals(800_000L, AudioSyncState.shiftUs(1_000_000L, -200))
        assertEquals(androidx.media3.common.C.TIME_UNSET,
            AudioSyncState.shiftUs(androidx.media3.common.C.TIME_UNSET, 50))
        assertEquals(50, Settings().audioSyncMs)
    }
}
