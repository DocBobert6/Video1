package app.video1.tv

import android.content.Context
import android.opengl.GLES30
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Build 2 CRT chain. Original GLSL written for Video 1; techniques are
// the standard published ones (analytic slot mask, Gaussian beam,
// chroma lowpass, mip brightpass bloom) as described in the plan.
// No GPL shader code was copied. See NOTICE.
//
// Build 2.2 subtle + structural perf (Robert: mask/scanline grid
// too visible on the 40 inch 1080p set, fps still an issue at 1080).
//   Pass 1 (signal, Clean <=640x360 / Authentic <=512x288):
//     3-tap horizontal chroma lowpass, luma preserved, cheap
//     linearise (c*c, no pow).
//   Pass 2 (tube, internal render capped 720p, compositor upscales
//     to the 1080p panel): ONE tap, analytic scanlines, bloom from
//     the sampled colour (no mip generation, no textureLod),
//     triangle-wave mask (no cos), sqrt gamma (no pow), fract
//     dither (no sin), mediump except mask phase. No framebuffer
//     clears, no per-frame allocations, one glGetIntegerv/frame.
// Tap-pixels at 1080p content: 3x640x360 + 1280x720 = about 1.61M,
// down from 3x854x480 + 1920x1080 = about 3.30M in alpha.2.
// Preset mask/scanline defaults roughly halved, finer pitch,
// higher floors: barely-there texture; sliders still reach strong.

data class CrtParams(
    val authentic: Boolean = false,
    val signal: Float = 0.35f,
    val maskStrength: Float = 0.2f,
    val scanDepth: Float = 0.054f,
    val curvature: Float = 0.0105f,
    val bloom: Float = 0.15f,
    val overscanZoom: Float = 1.05f,
    val whiteGains: FloatArray = floatArrayOf(1.05f, 1.0f, 1.04f),
    // Tube identity (preset): 0 = slot mask, 1 = aperture grille.
    val maskType: Float = 0f,
    val maskPitchPx: Float = 3.4f,
    val maskFloor: Float = 0.80f,
    val curvatureX: Float = 1f,
    val curvatureY: Float = 1f,
    val damper: Float = 0f,
    val exposure: Float = 1.14f,
    val blackLevel: Float = 0.012f,
    val gammaExp: Float = 0.52f,
    val vignette: Float = 0.13f,
    val glass: Boolean = false,
    val sheen: Float = 0f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CrtParams) return false
        return authentic == other.authentic && signal == other.signal &&
            maskStrength == other.maskStrength && scanDepth == other.scanDepth &&
            curvature == other.curvature && bloom == other.bloom &&
            overscanZoom == other.overscanZoom &&
            whiteGains.contentEquals(other.whiteGains) &&
            maskType == other.maskType && maskPitchPx == other.maskPitchPx &&
            maskFloor == other.maskFloor && curvatureX == other.curvatureX &&
            curvatureY == other.curvatureY && damper == other.damper &&
            exposure == other.exposure && blackLevel == other.blackLevel &&
            gammaExp == other.gammaExp && vignette == other.vignette &&
            glass == other.glass && sheen == other.sheen
    }
    override fun hashCode(): Int {
        var r = authentic.hashCode()
        r = 31 * r + signal.hashCode()
        r = 31 * r + maskStrength.hashCode()
        r = 31 * r + scanDepth.hashCode()
        r = 31 * r + curvature.hashCode()
        r = 31 * r + bloom.hashCode()
        r = 31 * r + overscanZoom.hashCode()
        r = 31 * r + whiteGains.contentHashCode()
        r = 31 * r + maskType.hashCode()
        r = 31 * r + maskPitchPx.hashCode()
        r = 31 * r + damper.hashCode()
        r = 31 * r + exposure.hashCode()
        r = 31 * r + glass.hashCode()
        r = 31 * r + sheen.hashCode()
        return r
    }
}

// Slider positions are integers 0..20 (overscan 0..10 percent) so the
// PICTURE panel shows bracket bars, never raw parameters.
data class CrtSliders(
    val signal: Int = 6,
    val mask: Int = 4,
    val scanlines: Int = 3,
    val curvature: Int = 7,
    val bloom: Int = 3,
    val overscan: Int = 5
)

// The two era tubes Robert asked for, modelled on their real
// construction (see report/NOTICE): Toshiba SuperTUBE FST Black
// (invar slot mask, dark tint) and Sony Trinitron (aperture grille,
// cylindrical face, damper wires). Parameters are never shown.
data class TubeModel(
    val maskType: Float, val maskPitchPx: Float, val maskFloor: Float,
    val curvatureX: Float, val curvatureY: Float, val damper: Float,
    val exposure: Float, val blackLevel: Float, val gammaExp: Float,
    val vignette: Float, val whitePoint: String
)

object CrtPresets {
    val names = listOf("TOSHIBA", "TRINITRON")
    fun normalise(name: String): String =
        if (name == "TRINITRON") "TRINITRON" else "TOSHIBA"
    fun sliders(name: String): CrtSliders = when (normalise(name)) {
        // Grille passes more beam: brighter, crisper, sharper
        // scanlines, less signal softening, flatter face.
        "TRINITRON" -> CrtSliders(signal = 3, mask = 5, scanlines = 3,
            curvature = 6, bloom = 2, overscan = 4)
        // Slot mask, softer textured picture, deeper blacks.
        else -> CrtSliders()
    }
    fun tube(name: String): TubeModel = when (normalise(name)) {
        "TRINITRON" -> TubeModel(
            maskType = 1f,          // aperture grille, continuous stripes
            maskPitchPx = 3f,       // finer grille pitch (display px)
            maskFloor = 0.84f,      // more beam passes the grille
            curvatureX = 1f,        // cylindrical: curved horizontally
            curvatureY = 0.12f,     // ...almost flat vertically
            damper = 1f,            // two faint damper wires
            exposure = 1.24f,       // brighter/punchier
            blackLevel = 0.004f,
            gammaExp = 0.50f,
            vignette = 0.10f,
            whitePoint = "COOL"     // cooler, brighter factory white
        )
        else -> TubeModel(
            maskType = 0f,          // staggered slot mask
            maskPitchPx = 3.4f,
            maskFloor = 0.80f,      // mask blocks more beam, still faint
            curvatureX = 1f,        // FST: gentle curve both axes
            curvatureY = 0.85f,
            damper = 0f,
            exposure = 1.14f,
            blackLevel = 0.012f,    // FST Black dark tint, deep blacks
            gammaExp = 0.52f,       // black-level expander-ish toe
            vignette = 0.13f,
            whitePoint = "WARM"     // warm-leaning factory colour, red push
        )
    }
}

object CrtModes {
    val names = listOf("CLEAN", "AUTHENTIC", "GLASS", "OFF")
    // PASSTHROUGH removed 2.4: saved value migrates to CLEAN.
    fun normalise(name: String): String =
        if (name in names) name else "CLEAN"
}

object CrtMapping {
    fun params(s: Settings): CrtParams {
        if (s.pictureMode == "GLASS") {
            // Modern picture under faint bulb glass: no scanlines,
            // mask, signal softening, white shift or gamma toe.
            // Gentle both-axes curvature (preset axis ignored),
            // rounded corners, subtle vignette, faint sheen.
            // Overscan slider still applies; other CRT sliders inert.
            return CrtParams(
                glass = true, sheen = 0.04f,
                signal = 0f, maskStrength = 0f, scanDepth = 0f,
                curvature = 0.012f, bloom = 0f,
                overscanZoom = 1f + s.crtOverscan.coerceIn(0, 10) / 100f,
                whiteGains = floatArrayOf(1f, 1f, 1f),
                maskType = 0f, damper = 0f,
                curvatureX = 1f, curvatureY = 1f,
                exposure = 1f, blackLevel = 0f,
                gammaExp = 0f, vignette = 0.08f
            )
        }
        val tube = CrtPresets.tube(s.crtTube)
        return CrtParams(
            authentic = s.pictureMode == "AUTHENTIC",
            signal = s.crtSignal.coerceIn(0, 20) / 20f,
            // Authentic keeps slightly more tube presence than Clean;
            // slider maximum still reaches the old strong look.
            maskStrength = (s.crtMask.coerceIn(0, 20) / 20f *
                if (s.pictureMode == "AUTHENTIC") 1.2f else 1f)
                .coerceAtMost(1f),
            scanDepth = s.crtScanlines.coerceIn(0, 20) / 20f * 0.36f *
                if (s.pictureMode == "AUTHENTIC") 1.2f else 1f,
            curvature = s.crtCurvature.coerceIn(0, 20) / 20f * 0.03f,
            bloom = s.crtBloom.coerceIn(0, 20) / 20f,
            overscanZoom = 1f + s.crtOverscan.coerceIn(0, 10) / 100f,
            whiteGains = if (s.whitePoint == "WARM") {
                // Warm-leaning factory colour with deliberate red push.
                floatArrayOf(1.07f, 1.0f, 0.88f)
            } else {
                // Cool factory white near 7500K, slight red push.
                floatArrayOf(1.04f, 1.0f, 1.06f)
            },
            maskType = tube.maskType,
            maskPitchPx = tube.maskPitchPx,
            maskFloor = tube.maskFloor,
            curvatureX = tube.curvatureX,
            curvatureY = tube.curvatureY,
            damper = tube.damper,
            exposure = tube.exposure,
            blackLevel = tube.blackLevel,
            gammaExp = tube.gammaExp,
            vignette = tube.vignette
        )
    }

    fun applyPreset(s: Settings, name: String) {
        val n = CrtPresets.normalise(name)
        val p = CrtPresets.sliders(n)
        s.crtPreset = n
        s.crtTube = n
        s.whitePoint = CrtPresets.tube(n).whitePoint
        s.crtSignal = p.signal
        s.crtMask = p.mask
        s.crtScanlines = p.scanlines
        s.crtCurvature = p.curvature
        s.crtBloom = p.bloom
        s.crtOverscan = p.overscan
    }

    fun fitWithin(width: Int, height: Int, maxWidth: Int, maxHeight: Int): Size {
        if (width <= 0 || height <= 0) return Size(maxWidth, maxHeight)
        val scale = min(maxWidth.toFloat() / width, maxHeight.toFloat() / height)
        val w = max(2, (width * scale).roundToInt() / 2 * 2)
        val h = max(2, (height * scale).roundToInt() / 2 * 2)
        return Size(w, h)
    }

    // Tube pass renders at 720p-class internally; the compositor
    // upscales to the 1080p panel. Halves tube fragment cost vs
    // 1080p and softens the mask grid at couch distance.
    fun outputSize(inputWidth: Int, inputHeight: Int): Size =
        fitWithin(inputWidth, inputHeight, 1280, 720)

    // GLASS is a single tap with no mask, so it can afford 1080p
    // internal: diagonals stay clean (alpha.4 lesson), still
    // cheaper than Clean's two passes.
    fun outputSize(inputWidth: Int, inputHeight: Int, glass: Boolean): Size =
        if (glass) fitWithin(inputWidth, inputHeight, 1920, 1080)
        else outputSize(inputWidth, inputHeight)

    // Clean signal at 960x540: alpha.3's 640x360 downsampled 1080p
    // content 3x with plain bilinear (no mipmaps on the framework
    // input texture), aliasing every diagonal in the picture.
    // 960 wide is near-native, so downscale aliasing mostly
    // vanishes; tube pass then upscales 960 -> 1280 with LINEAR.
    // Authentic stays low by design (signal softness is the point)
    // but rises to 640x360 for the same reason.
    fun signalSize(inputWidth: Int, inputHeight: Int, authentic: Boolean): Size =
        if (authentic) fitWithin(inputWidth, inputHeight, 640, 360)
        else fitWithin(inputWidth, inputHeight, 960, 540)

    // 360 virtual lines: 2 internal px/line at 720p, upscaling to
    // the classic 3 display px/line at 1080p.
    fun virtualLines(outputHeight: Int): Float = max(1f, outputHeight / 2f)
}

// Live parameters read by the GL thread every frame, so PICTURE
// sliders take effect immediately without reconfiguring the player.
object CrtState {
    @Volatile var params: CrtParams = CrtParams()
    @Volatile var mode: String = "CLEAN"
}

@UnstableApi
class CrtEffect : GlEffect {
    override fun toGlShaderProgram(
        context: Context, useHdr: Boolean
    ): GlShaderProgram = CrtShaderProgram()
    override fun isNoOp(inputWidth: Int, inputHeight: Int): Boolean = false
}

@UnstableApi
class CrtShaderProgram : BaseGlShaderProgram(false, 1) {
    private var inputWidth = 0
    private var inputHeight = 0
    private var outputWidth = 0
    private var outputHeight = 0
    private var signalProgram: GlProgram? = null
    private var tubeProgram: GlProgram? = null
    private var signalTexId = 0
    private var signalFboId = 0
    private var signalWidth = 0
    private var signalHeight = 0
    // Reused every frame: no per-frame array allocations.
    private val bindingBuf = IntArray(1)
    private val texelBuf = FloatArray(2)
    private val outputSizeBuf = FloatArray(2)
    private val curvAxisBuf = FloatArray(2)

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        this.inputWidth = inputWidth
        this.inputHeight = inputHeight
        val out = CrtMapping.outputSize(inputWidth, inputHeight, CrtState.params.glass)
        outputWidth = out.width
        outputHeight = out.height
        val sig = CrtMapping.signalSize(inputWidth, inputHeight, CrtState.params.authentic)
        DiagState.internalRes = if (CrtState.params.glass) "${out.width}x${out.height} glass single-tap"
            else "${out.width}x${out.height} cap720 signal ${sig.width}x${sig.height}"
        LogRing.add("CRT configure in ${inputWidth}x$inputHeight out ${out.width}x${out.height}")
        return out
    }

    private fun ensurePrograms() {
        if (signalProgram == null) signalProgram = GlProgram(VERTEX, SIGNAL_FRAGMENT)
        if (tubeProgram == null) tubeProgram = GlProgram(VERTEX, TUBE_FRAGMENT)
    }

    private fun ensureSignalTarget(width: Int, height: Int) {
        if (signalTexId != 0 && width == signalWidth && height == signalHeight) return
        deleteSignalTarget()
        val tex = IntArray(1)
        GLES30.glGenTextures(1, tex, 0)
        signalTexId = tex[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, signalTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        val fbo = IntArray(1)
        GLES30.glGenFramebuffers(1, fbo, 0)
        signalFboId = fbo[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, signalFboId)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, signalTexId, 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            throw VideoFrameProcessingException("CRT signal framebuffer incomplete: $status")
        }
        signalWidth = width
        signalHeight = height
    }

    private fun deleteSignalTarget() {
        if (signalFboId != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(signalFboId), 0)
            signalFboId = 0
        }
        if (signalTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(signalTexId), 0)
            signalTexId = 0
        }
        signalWidth = 0
        signalHeight = 0
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        val frameStartNs = System.nanoTime()
        val params = CrtState.params
        ensurePrograms()
        // Base class focused the output framebuffer; remember it so
        // pass 2 can return. One state query/frame; viewport is the
        // configured output size.
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, bindingBuf, 0)
        val outputFbo = bindingBuf[0]

        val sig = CrtMapping.signalSize(inputWidth, inputHeight, params.authentic)
        // GLASS skips the signal pass entirely: tube samples the
        // input texture directly (single tap, modern picture).
        if (!params.glass) {
        ensureSignalTarget(sig.width, sig.height)

        // Pass 1: signal.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, signalFboId)
        GLES30.glViewport(0, 0, sig.width, sig.height)
        // No clear: full-screen quad covers every pixel.
        val sp = signalProgram!!
        sp.use()
        sp.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        sp.setSamplerTexIdUniform("uTex", inputTexId, 0)
        // Explicit LINEAR on the input texture: nearest anywhere in
        // the chain stairsteps diagonals. Cheap state, set per frame
        // because the framework owns/recycles this texture.
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, inputTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        texelBuf[0] = 1f / max(1, inputWidth)
        texelBuf[1] = 1f / max(1, inputHeight)
        sp.setFloatsUniform("uTexel", texelBuf)
        sp.setFloatUniform("uChroma", params.signal)
        sp.bindAttributesAndUniforms()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }

        // Pass 2: tube, back into the output framebuffer.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, outputFbo)
        GLES30.glViewport(0, 0, outputWidth, outputHeight)
        val tp = tubeProgram!!
        tp.use()
        tp.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        val tubeTexId = if (params.glass) inputTexId else signalTexId
        tp.setSamplerTexIdUniform("uTex", tubeTexId, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tubeTexId)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D,
            GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        outputSizeBuf[0] = max(1, outputWidth).toFloat()
        outputSizeBuf[1] = max(1, outputHeight).toFloat()
        tp.setFloatsUniform("uOutputSize", outputSizeBuf)
        tp.setFloatUniform("uLines", CrtMapping.virtualLines(outputHeight))
        tp.setFloatUniform("uMaskStrength", params.maskStrength)
        tp.setFloatUniform("uMaskPitch", params.maskPitchPx * max(1, outputHeight) / 1080f)
        tp.setFloatUniform("uScanDepth", params.scanDepth)
        tp.setFloatUniform("uCurvature", params.curvature)
        tp.setFloatUniform("uBloom", params.bloom)
        tp.setFloatUniform("uOverscanZoom", params.overscanZoom)
        tp.setFloatsUniform("uWhiteGains", params.whiteGains)
        tp.setFloatUniform("uMaskType", params.maskType)
        tp.setFloatUniform("uMaskFloor", params.maskFloor)
        curvAxisBuf[0] = params.curvatureX
        curvAxisBuf[1] = params.curvatureY
        tp.setFloatsUniform("uCurvAxis", curvAxisBuf)
        tp.setFloatUniform("uDamper", params.damper)
        tp.setFloatUniform("uExposure", params.exposure)
        tp.setFloatUniform("uBlackLevel", params.blackLevel)
        tp.setFloatUniform("uGammaExp", params.gammaExp)
        tp.setFloatUniform("uVignette", params.vignette)
        tp.setFloatUniform("uGlass", if (params.glass) 1f else 0f)
        tp.setFloatUniform("uSheen", params.sheen)
        tp.bindAttributesAndUniforms()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        // Cheap CPU frame-submit EMA for diagnostics. No allocation.
        val ms = (System.nanoTime() - frameStartNs) / 1_000_000f
        DiagState.frameMs = if (DiagState.frameMs <= 0f) ms
            else DiagState.frameMs * 0.9f + ms * 0.1f
    }

    override fun release() {
        try { signalProgram?.delete() } catch (e: Exception) { }
        try { tubeProgram?.delete() } catch (e: Exception) { }
        signalProgram = null
        tubeProgram = null
        deleteSignalTarget()
        super.release()
    }

    companion object {
        val VERTEX = """
            #version 300 es
            in vec4 aFramePosition;
            out vec2 vUv;
            void main() {
              vUv = aFramePosition.xy * 0.5 + 0.5;
              gl_Position = aFramePosition;
            }
        """.trimIndent()

        val SIGNAL_FRAGMENT = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec2 uTexel;
            uniform float uChroma;
            in vec2 vUv;
            out vec4 fragColor;
            void main() {
              vec3 c = texture(uTex, vUv).rgb;
              float offset = mix(0.75, 4.0, uChroma) * uTexel.x;
              vec3 l = texture(uTex, vUv - vec2(offset, 0.0)).rgb;
              vec3 r = texture(uTex, vUv + vec2(offset, 0.0)).rgb;
              float y = dot(c, vec3(0.299, 0.587, 0.114));
              vec3 chromaHere = c - vec3(y);
              vec3 chromaBlur = (l + r) * 0.5;
              chromaBlur -= vec3(dot(chromaBlur, vec3(0.299, 0.587, 0.114)));
              vec3 signal = vec3(y) + mix(chromaHere, chromaBlur, uChroma * 0.9);
              signal = clamp(signal, 0.0, 1.0);
              // Cheap linearise: c*c instead of a power curve.
              fragColor = vec4(signal * signal, 1.0);
            }
        """.trimIndent()

        val TUBE_FRAGMENT = """
            #version 300 es
            precision mediump float;
            uniform sampler2D uTex;
            uniform vec2 uOutputSize;
            uniform float uLines;
            uniform float uMaskStrength;
            uniform float uMaskPitch;
            uniform float uMaskType;
            uniform float uMaskFloor;
            uniform float uScanDepth;
            uniform float uCurvature;
            uniform vec2 uCurvAxis;
            uniform float uDamper;
            uniform float uBloom;
            uniform float uOverscanZoom;
            uniform vec3 uWhiteGains;
            uniform float uExposure;
            uniform float uBlackLevel;
            uniform float uGammaExp;
            uniform float uVignette;
            uniform float uGlass;
            uniform float uSheen;
            in vec2 vUv;
            out vec4 fragColor;

            // Triangle wave, no cos: cheap mask profile.
            float tri(float x) { return 1.0 - abs(fract(x) * 2.0 - 1.0); }

            vec3 maskPattern(highp vec2 fc) {
              highp float shift = 0.0;
              float slotBreak = 1.0;
              if (uMaskType < 0.5) {
                // Toshiba slot mask: staggered brick slots with
                // horizontal breaks between slot rows.
                highp float row = floor(fc.y / (uMaskPitch * 1.5));
                shift = mod(row, 2.0) * 0.5;
                float rowPhase = fract(fc.y / (uMaskPitch * 1.5));
                slotBreak = 0.94 + 0.06 * smoothstep(0.0, 0.18, rowPhase)
                          * smoothstep(1.0, 0.82, rowPhase);
              }
              // Trinitron aperture grille: shift stays 0, no breaks,
              // continuous vertical RGB stripes.
              highp float phase = fc.x / uMaskPitch + shift;
              vec3 shape = vec3(tri(phase), tri(phase - 0.3333333),
                                tri(phase - 0.6666667));
              vec3 floored = uMaskFloor + (1.0 - uMaskFloor) * shape;
              return mix(vec3(1.0), floored * slotBreak, uMaskStrength);
            }

            void main() {
              float aspect = uOutputSize.x / uOutputSize.y;
              vec2 p = vUv * 2.0 - 1.0;
              vec2 pa = vec2(p.x * aspect, p.y);
              float r2 = dot(pa, pa);
              pa *= 1.0 + uCurvature * r2 * uCurvAxis;
              p = vec2(pa.x / aspect, pa.y);
              vec2 suv = p * 0.5 + 0.5;
              suv = 0.5 + (suv - 0.5) / uOverscanZoom;

              vec3 col = vec3(0.0);
              // Analytic edge AA: coverage from signed distance to
              // the picture edge and rounded corner, faded over
              // about 1.5 display pixels (fwidth). Kills the
              // stairstepped hard clip at 720p internal upscale;
              // straight edges stay straight, corners smooth.
              float aaUv = max(fwidth(suv.x), fwidth(suv.y)) * 1.5 + 0.0005;
              float edgeDist = min(min(suv.x, 1.0 - suv.x),
                                   min(suv.y, 1.0 - suv.y));
              float coverage = smoothstep(-aaUv, aaUv, edgeDist);
              vec2 cq = abs(p) - vec2(0.96, 0.94);
              float cornerDist = length(max(cq, 0.0))
                               + min(max(cq.x, cq.y), 0.0) - 0.06;
              float aaP = max(fwidth(p.x), fwidth(p.y)) * 1.5 + 0.001;
              coverage *= 1.0 - smoothstep(-aaP, aaP, cornerDist);
              if (coverage > 0.001) {
                suv = clamp(suv, 0.0, 1.0);
                // Single tap; hardware bilinear does the beam spread.
                col = texture(uTex, suv).rgb;
                float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
                // Analytic scanline profile: bright lines bloom
                // wider (shallower gaps), dark lines stay deep.
                float linePhase = abs(fract(suv.y * uLines) - 0.5) * 2.0;
                float depth = uScanDepth * (1.0 - 0.55 * clamp(lum * 1.6, 0.0, 1.0));
                col *= 1.0 - depth * linePhase * linePhase;
                // Cheap bloom/halation from the sampled colour:
                // no mip chain, no extra tap.
                vec3 bright = max(col - vec3(0.45), vec3(0.0));
                col += bright * bright * uBloom * 1.4;
                col *= uWhiteGains * uExposure;
                col *= maskPattern(gl_FragCoord.xy);
                if (uDamper > 0.5) {
                  // Trinitron damper wires at 1/3 and 2/3 height.
                  float d = min(abs(suv.y - 0.3333333), abs(suv.y - 0.6666667));
                  col *= 1.0 - 0.05 * (1.0 - smoothstep(0.0, 0.0018, d));
                }
                col *= 1.0 - uVignette * clamp(r2 * 0.5, 0.0, 1.0);
                col = max(col - vec3(uBlackLevel), vec3(0.0));
                // Cheap gamma encode: sqrt-family.
                vec3 enc = sqrt(col); col = mix(enc, enc * enc, (0.5 - uGammaExp) * 2.0);
                if (uGlass > 0.5) {
                  // Very faint curved-glass sheen: one soft diagonal
                  // band plus a whisper of top light. Static, subtle.
                  float band = clamp(1.0 - abs(p.x * 0.55 + p.y - 0.30) * 1.7, 0.0, 1.0);
                  float top = clamp(0.5 - p.y * 0.5, 0.0, 1.0);
                  col += vec3(uSheen * band * band + uSheen * 0.35 * top * top);
                }
                col *= coverage;
              }
              float dither = fract(dot(gl_FragCoord.xy, vec2(0.75487766, 0.56984029)));
              col += (dither - 0.5) / 255.0;
              fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """.trimIndent()
    }
}
