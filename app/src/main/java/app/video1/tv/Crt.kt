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
// Two passes inside one GlEffect:
//   Pass 1 (signal, Clean <=1280x720 / Authentic <=640x480):
//     3-tap horizontal chroma lowpass, luma preserved, linearise,
//     brightpass stored in alpha.
//   Pass 2 (tube, output res capped 1080p):
//     curvature + overscan zoom, 2-tap brightness-dependent beam
//     reconstruction, 1 mip bloom tap, analytic slot mask in output
//     pixels, white point / red push, gamma ratio, vignette, dither.
// Tap count: 3 at signal res + 3 at output res. At 1080p output with
// 720p signal that is about 4.3 full-res-equivalent taps per pixel,
// well inside the Mali-G31 budget in the plan.

data class CrtParams(
    val authentic: Boolean = false,
    val signal: Float = 0.35f,
    val maskStrength: Float = 0.5f,
    val scanDepth: Float = 0.18f,
    val curvature: Float = 0.015f,
    val bloom: Float = 0.3f,
    val overscanZoom: Float = 1.05f,
    val whiteGains: FloatArray = floatArrayOf(1.05f, 1.0f, 1.04f)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CrtParams) return false
        return authentic == other.authentic && signal == other.signal &&
            maskStrength == other.maskStrength && scanDepth == other.scanDepth &&
            curvature == other.curvature && bloom == other.bloom &&
            overscanZoom == other.overscanZoom &&
            whiteGains.contentEquals(other.whiteGains)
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
        return r
    }
}

// Slider positions are integers 0..20 (overscan 0..10 percent) so the
// PICTURE panel shows bracket bars, never raw parameters.
data class CrtSliders(
    val signal: Int = 7,
    val mask: Int = 10,
    val scanlines: Int = 10,
    val curvature: Int = 10,
    val bloom: Int = 6,
    val overscan: Int = 5
)

object CrtPresets {
    // Single evocative words; parameters are never shown to the user.
    val names = listOf("HEARTH", "NEON", "COMET", "ZENITH")
    fun sliders(name: String): CrtSliders = when (name) {
        "NEON" -> CrtSliders(signal = 10, mask = 14, scanlines = 14, curvature = 12, bloom = 10, overscan = 5)
        "COMET" -> CrtSliders(signal = 4, mask = 6, scanlines = 6, curvature = 6, bloom = 12, overscan = 3)
        "ZENITH" -> CrtSliders(signal = 2, mask = 8, scanlines = 8, curvature = 4, bloom = 3, overscan = 2)
        else -> CrtSliders()
    }
}

object CrtMapping {
    fun params(s: Settings): CrtParams = CrtParams(
        authentic = s.pictureMode == "AUTHENTIC",
        signal = s.crtSignal.coerceIn(0, 20) / 20f,
        maskStrength = s.crtMask.coerceIn(0, 20) / 20f,
        scanDepth = s.crtScanlines.coerceIn(0, 20) / 20f * 0.36f,
        curvature = s.crtCurvature.coerceIn(0, 20) / 20f * 0.03f,
        bloom = s.crtBloom.coerceIn(0, 20) / 20f,
        overscanZoom = 1f + s.crtOverscan.coerceIn(0, 10) / 100f,
        whiteGains = if (s.whitePoint == "WARM") {
            floatArrayOf(1.06f, 1.0f, 0.86f)
        } else {
            // Cool factory white near 7500K with deliberate red push.
            floatArrayOf(1.05f, 1.0f, 1.04f)
        }
    )

    fun applyPreset(s: Settings, name: String) {
        val p = CrtPresets.sliders(name)
        s.crtPreset = name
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

    fun outputSize(inputWidth: Int, inputHeight: Int): Size =
        fitWithin(inputWidth, inputHeight, 1920, 1080)

    fun signalSize(inputWidth: Int, inputHeight: Int, authentic: Boolean): Size =
        if (authentic) fitWithin(inputWidth, inputHeight, 640, 480)
        else fitWithin(inputWidth, inputHeight, 1280, 720)

    // 360 virtual lines at 1080p: exactly 3 output pixels per line.
    fun virtualLines(outputHeight: Int): Float = max(1f, outputHeight / 3f)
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

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        this.inputWidth = inputWidth
        this.inputHeight = inputHeight
        val out = CrtMapping.outputSize(inputWidth, inputHeight)
        outputWidth = out.width
        outputHeight = out.height
        val sig = CrtMapping.signalSize(inputWidth, inputHeight, CrtState.params.authentic)
        DiagState.internalRes = "${out.width}x${out.height} cap1080 signal ${sig.width}x${sig.height}"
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
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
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
        val params = CrtState.params
        ensurePrograms()
        // The base class has focused the output framebuffer and
        // cleared it. Remember it so pass 2 can return to it.
        val binding = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, binding, 0)
        val outputFbo = binding[0]
        val viewport = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, viewport, 0)

        val sig = CrtMapping.signalSize(inputWidth, inputHeight, params.authentic)
        ensureSignalTarget(sig.width, sig.height)

        // Pass 1: signal.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, signalFboId)
        GLES30.glViewport(0, 0, sig.width, sig.height)
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val sp = signalProgram!!
        sp.use()
        sp.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        sp.setSamplerTexIdUniform("uTex", inputTexId, 0)
        sp.setFloatsUniform("uTexel", floatArrayOf(1f / max(1, inputWidth), 1f / max(1, inputHeight)))
        sp.setFloatUniform("uChroma", params.signal)
        sp.setFloatUniform("uBrightThreshold", 0.7f)
        sp.bindAttributesAndUniforms()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)

        // Mip chain for the single bloom tap in pass 2.
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, signalTexId)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)

        // Pass 2: tube, back into the output framebuffer.
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, outputFbo)
        GLES30.glViewport(viewport[0], viewport[1], viewport[2], viewport[3])
        GLES30.glClearColor(0f, 0f, 0f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val tp = tubeProgram!!
        tp.use()
        tp.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), 4)
        tp.setSamplerTexIdUniform("uTex", signalTexId, 0)
        tp.setFloatsUniform(
            "uOutputSize",
            floatArrayOf(max(1, outputWidth).toFloat(), max(1, outputHeight).toFloat())
        )
        tp.setFloatUniform("uLines", CrtMapping.virtualLines(outputHeight))
        tp.setFloatUniform("uMaskStrength", params.maskStrength)
        tp.setFloatUniform("uMaskPitch", 5f * max(1, outputHeight) / 1080f)
        tp.setFloatUniform("uScanDepth", params.scanDepth)
        tp.setFloatUniform("uCurvature", params.curvature)
        tp.setFloatUniform("uBloom", params.bloom)
        tp.setFloatUniform("uOverscanZoom", params.overscanZoom)
        tp.setFloatsUniform("uWhiteGains", params.whiteGains)
        tp.bindAttributesAndUniforms()
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GlUtil.checkGlError()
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
            uniform float uBrightThreshold;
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
              vec3 linear = pow(signal, vec3(2.2));
              float bright = smoothstep(uBrightThreshold, 1.0, y);
              fragColor = vec4(linear, bright);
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
            uniform float uScanDepth;
            uniform float uCurvature;
            uniform float uBloom;
            uniform float uOverscanZoom;
            uniform vec3 uWhiteGains;
            in vec2 vUv;
            out vec4 fragColor;

            float luma(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

            vec3 slotMask(highp vec2 fc) {
              highp float row = floor(fc.y / (uMaskPitch * 1.5));
              highp float shift = mod(row, 2.0) * 0.5;
              highp float phase = fc.x / uMaskPitch + shift;
              vec3 shape;
              shape.r = 0.5 + 0.5 * cos(6.2831853 * (phase - 0.0));
              shape.g = 0.5 + 0.5 * cos(6.2831853 * (phase - 0.3333333));
              shape.b = 0.5 + 0.5 * cos(6.2831853 * (phase - 0.6666667));
              vec3 floored = 0.62 + 0.38 * shape;
              return mix(vec3(1.0), floored, uMaskStrength);
            }

            void main() {
              float aspect = uOutputSize.x / uOutputSize.y;
              vec2 p = vUv * 2.0 - 1.0;
              vec2 pa = vec2(p.x * aspect, p.y);
              float r2 = dot(pa, pa);
              pa *= 1.0 + uCurvature * r2;
              p = vec2(pa.x / aspect, pa.y);
              vec2 suv = p * 0.5 + 0.5;
              suv = 0.5 + (suv - 0.5) / uOverscanZoom;

              vec3 col = vec3(0.0);
              bool inside = suv.x >= 0.0 && suv.x <= 1.0 && suv.y >= 0.0 && suv.y <= 1.0;
              float corner = length(max(abs(p) - vec2(0.96, 0.94), 0.0));
              inside = inside && corner < 0.06;
              if (inside) {
                float linePos = suv.y * uLines;
                float centre0 = floor(linePos) + 0.5;
                float centre1 = centre0 + (linePos >= centre0 ? 1.0 : -1.0);
                vec3 c0 = texture(uTex, vec2(suv.x, centre0 / uLines)).rgb;
                vec3 c1 = texture(uTex, vec2(suv.x, centre1 / uLines)).rgb;
                float d0 = linePos - centre0;
                float d1 = linePos - centre1;
                float sigma0 = (0.55 - uScanDepth) + 0.35 * luma(c0);
                float sigma1 = (0.55 - uScanDepth) + 0.35 * luma(c1);
                float w0 = exp(-(d0 * d0) / (2.0 * sigma0 * sigma0));
                float w1 = exp(-(d1 * d1) / (2.0 * sigma1 * sigma1));
                col = (c0 * w0 + c1 * w1) / max(w0 + w1, 0.0001);
                float beamEnergy = clamp(w0 + w1, 0.0, 1.0);
                col *= mix(1.0 - uScanDepth, 1.0, beamEnergy);

                vec4 bloomSample = textureLod(uTex, suv, 3.0);
                col += bloomSample.rgb * bloomSample.a * uBloom * 0.6;

                col *= uWhiteGains;
                col *= 1.18;
                col *= slotMask(gl_FragCoord.xy);
                float vignette = 1.0 - 0.15 * clamp(r2 * 0.5, 0.0, 1.0);
                col *= vignette;
                col = pow(max(col, vec3(0.0)), vec3(1.11 / 2.2));
              }
              float dither = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
              col += (dither - 0.5) / 255.0;
              fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """.trimIndent()
    }
}
