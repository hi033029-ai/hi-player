package com.example.player

import android.app.Activity
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/*
 * HiOne's own picture pipeline.
 *
 * Original playback stays on the decoder's direct path (best quality, the
 * phone's own HDR / Dolby Vision handling). When a picture mode or a brightness
 * boost is active, the decoder renders into a SurfaceTexture instead and this
 * renderer draws every frame itself:
 *
 *   decoded frame -> linear light (nits) -> grade in a perceptual space
 *   -> boost -> HDR (PQ) output when the phone and screen support it,
 *      otherwise a BT.2390 tone map to SDR with SDR white = HDR reference white.
 *
 * It does not depend on Media3's effect pipeline, which tone-mapped HDR to a
 * dark SDR picture on phones without the BT.2020 PQ GL extension and had to
 * rebuild the decoder to switch on or off. Switching here is a plain surface
 * change, so the decoder keeps running.
 */

/** What the selected video track's pixels mean. */
data class VideoColorSpec(
    /** C.COLOR_TRANSFER_SDR, C.COLOR_TRANSFER_ST2084 or C.COLOR_TRANSFER_HLG. */
    val transfer: Int,
    val bt2020: Boolean,
    val fullRange: Boolean,
    /** Content peak in nits (MaxCLL, else mastering peak, else 1000). */
    val peakNits: Float,
    /** The source's HDR10 static metadata, passed on with the picture. Null when it has none. */
    val mastering: HdrMastering? = null,
    /**
     * Dolby Vision profile 5 decoded as plain HEVC on a phone without a Dolby Vision decoder:
     * HiOne turns each frame's IPT colours into PQ BT.2020 itself (see DolbyVisionSoftware).
     */
    val dolbyVision: Boolean = false,
) {
    val isHdr: Boolean get() = transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG

    companion object {
        /**
         * Null when this renderer can't reproduce the colors faithfully: Dolby
         * Vision without an HDR10/HLG base layer needs the phone's own Dolby
         * Vision processing, so it stays on the direct path.
         */
        @OptIn(UnstableApi::class)
        fun from(format: Format?): VideoColorSpec? {
            if (format == null) return null
            if (DolbyVisionSoftware.decodesAsHevc(format)) {
                return VideoColorSpec(C.COLOR_TRANSFER_ST2084, bt2020 = true, fullRange = true,
                    peakNits = 1000f, mastering = null, dolbyVision = true)
            }
            val color = format.colorInfo
            val transfer = color?.colorTransfer ?: Format.NO_VALUE
            if (transfer == C.COLOR_TRANSFER_ST2084 || transfer == C.COLOR_TRANSFER_HLG) {
                return VideoColorSpec(
                    transfer = transfer,
                    bt2020 = color?.colorSpace != C.COLOR_SPACE_BT709 && color?.colorSpace != C.COLOR_SPACE_BT601,
                    fullRange = color?.colorRange == C.COLOR_RANGE_FULL,
                    peakNits = peakNits(color),
                    mastering = mastering(color),
                )
            }
            if (isDolbyVisionFormat(format)) return null
            return VideoColorSpec(C.COLOR_TRANSFER_SDR, color?.colorSpace == C.COLOR_SPACE_BT2020,
                color?.colorRange == C.COLOR_RANGE_FULL, 100f)
        }

        private fun peakNits(color: ColorInfo?): Float {
            // Media3 layout: type, 3 primaries + white point (8 shorts), max/min
            // mastering luminance, MaxCLL, MaxFALL; little endian.
            val info = color?.hdrStaticInfo ?: return 1000f
            if (info.size < 25) return 1000f
            val bytes = ByteBuffer.wrap(info).order(ByteOrder.LITTLE_ENDIAN)
            val mastering = bytes.getShort(17).toInt() and 0xFFFF
            val maxCll = bytes.getShort(21).toInt() and 0xFFFF
            val peak = if (maxCll > 0) maxCll else mastering
            return if (peak > 0) peak.toFloat() else 1000f
        }

        /** Media3's CTA-861.3 layout: R, G, B, white x/y in 0.00002 units, then luminances. */
        private fun mastering(color: ColorInfo?): HdrMastering? {
            val info = color?.hdrStaticInfo ?: return null
            if (info.size < 25) return null
            val bytes = ByteBuffer.wrap(info).order(ByteOrder.LITTLE_ENDIAN)
            fun u16(offset: Int) = bytes.getShort(offset).toInt() and 0xFFFF
            val read = IntArray(8) { u16(1 + it * 2) }
            // No chromaticities: the usual BT.2020 container with a D65 white.
            val xy = if (read.all { it == 0 }) intArrayOf(35400, 14600, 8500, 39850, 6550, 2300, 15635, 16450) else read
            val maxNits = u16(17)
            val maxCll = u16(21)
            if (maxNits == 0 && maxCll == 0) return null
            val minRaw = u16(19)
            return HdrMastering(
                xy[0], xy[1], xy[2], xy[3], xy[4], xy[5], xy[6], xy[7],
                maxNits = maxNits,
                minNits = if (minRaw in 1..9_999) minRaw * 0.0001f else 0.005f,
                maxCll = maxCll,
                maxFall = u16(23),
            )
        }
    }
}

/**
 * HDR10 static metadata. Chromaticities are in 0.00002 units, the same scale as
 * EGL_METADATA_SCALING_EXT, so they pass to EGL unchanged. Luminances are in nits; 0 = unknown.
 */
data class HdrMastering(
    val redX: Int, val redY: Int, val greenX: Int, val greenY: Int,
    val blueX: Int, val blueY: Int, val whiteX: Int, val whiteY: Int,
    val maxNits: Int, val minNits: Float, val maxCll: Int, val maxFall: Int,
)

/** A picture mode plus brightness above 100% (1..2). */
data class PictureGrade(val preset: ColorPreset, val boost: Float)

/** What this phone's GL stack can do for the renderer. Probed once. */
object HdrOutputSupport {
    data class Caps(val es3: Boolean, val tenBit: Boolean, val pqSurface: Boolean)

    @Volatile private var cached: Caps? = null

    /** Cached [screenWithoutHdr] answer for this session; a screen's HDR support doesn't change. */
    @Volatile private var screenWithoutHdrCache: Boolean? = null

    fun caps(): Caps = cached ?: probe().also { cached = it }

    /**
     * Set once this phone's decoder was seen handing HDR frames to the picture pipeline as an
     * SDR version (see HdrVideoRenderer). Kept for this app session only.
     */
    @Volatile var hdrFramesConverted = false
        private set

    private val convertedFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** [hdrFramesConverted] to observe: the player then shows the picture as SDR (see PlayerScreen). */
    val hdrFramesConvertedState: kotlinx.coroutines.flow.StateFlow<Boolean> = convertedFlow

    /** The dataspace the decoder attached to the pipeline's latest frame (Android 13+), for diagnostics. */
    @Volatile var lastFrameDataSpace = 0
        internal set

    internal fun noteHdrFramesConverted() {
        hdrFramesConverted = true
        convertedFlow.value = true
    }

    /** Counts started videos, so the renderer drops what it learned from the previous one. */
    @Volatile var streamGeneration = 0
        private set

    /**
     * A new video starts. What an earlier video's frames showed doesn't carry over: another
     * file can reach the pipeline as real PQ, and without frame labels it would otherwise be
     * read as an SDR version (washed-out or tinted colours).
     */
    @OptIn(UnstableApi::class)
    fun newStream() {
        hdrFramesConverted = false
        convertedFlow.value = false
        streamGeneration++
        // Dolby Vision colour data belongs to its own video.
        DolbyVisionSoftware.clear()
    }

    /**
     * True when graded HDR can reach this screen as real HDR (PQ). A 10-bit surface is
     * preferred; 8-bit PQ (dithered) still keeps the screen's HDR brightness.
     */
    fun canOutputHdr(activity: Activity?): Boolean = canOutputHdr(activity?.applicationContext)

    fun canOutputHdr(context: android.content.Context?): Boolean {
        val caps = caps()
        if (!caps.pqSurface || !caps.es3 || context == null) return false
        return runCatching {
            val displays = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            @Suppress("DEPRECATION")
            displays?.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
        }.getOrDefault(false)
    }

    /**
     * True only when this phone's screen is known to have no HDR at all. Android then shows HDR
     * video as SDR anyway, so HiOne converts it itself (tone mapping on its own pipeline) instead
     * of leaving it to the phone, which can look washed out. Unknown counts as an HDR screen.
     */
    fun screenWithoutHdr(context: android.content.Context?): Boolean {
        if (context == null) return false
        screenWithoutHdrCache?.let { return it }
        // Null means unknown: counts as an HDR screen and isn't cached, a later call may know.
        val result: Boolean? = runCatching {
            val displays = context.getSystemService(android.hardware.display.DisplayManager::class.java)
            val display = displays?.getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return@runCatching null
            if (Build.VERSION.SDK_INT >= 26 && display.isHdr) return@runCatching false
            @Suppress("DEPRECATION")
            val types = display.hdrCapabilities?.supportedHdrTypes ?: return@runCatching null
            if (types.isNotEmpty()) return@runCatching false
            // The current mode alone can report no HDR types on an HDR screen (for example a
            // high-refresh mode), which wrongly forced software tone mapping and flickered.
            // Only a screen with no HDR in any mode counts as without HDR.
            if (Build.VERSION.SDK_INT >= 34) {
                val anyModeHdr = display.supportedModes.any { it.supportedHdrTypes.isNotEmpty() }
                if (anyModeHdr) return@runCatching false
            }
            true
        }.getOrNull()
        // Cache only a definite answer so it can never flip mid-playback.
        if (result != null) screenWithoutHdrCache = result
        return result == true
    }

    /** HDR video may use HiOne's picture pipeline: as real HDR, or converted to SDR on a screen without HDR. */
    fun canGradeHdr(context: android.content.Context?): Boolean = canOutputHdr(context) || screenWithoutHdr(context)

    fun canGradeHdr(activity: Activity?): Boolean = canGradeHdr(activity?.applicationContext)

    private fun probe(): Caps = try {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        if (display == EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display, version, 0, version, 1)) {
            Caps(es3 = false, tenBit = false, pqSurface = false)
        } else {
            // The default display is shared with Media3 and Gecko: never eglTerminate it.
            val es3 = chooseConfig(display, tenBit = false, es3 = true) != null
            val tenBit = es3 && chooseConfig(display, tenBit = true, es3 = true) != null
            val extensions = EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).orEmpty()
            // Below Android 13 the system can't show PQ from GL correctly.
            val pq = Build.VERSION.SDK_INT >= 33 && "EGL_EXT_gl_colorspace_bt2020_pq" in extensions
            Caps(es3, tenBit, pq)
        }
    } catch (error: RuntimeException) {
        Log.w(TAG, "GL capability probe failed: " + error.javaClass.simpleName)
        Caps(es3 = false, tenBit = false, pqSurface = false)
    }

    internal fun chooseConfig(display: EGLDisplay, tenBit: Boolean, es3: Boolean): EGLConfig? {
        val size = if (tenBit) 10 else 8
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, size, EGL14.EGL_GREEN_SIZE, size, EGL14.EGL_BLUE_SIZE, size,
            EGL14.EGL_ALPHA_SIZE, if (tenBit) 2 else 8,
            EGL14.EGL_RENDERABLE_TYPE, if (es3) EGL_OPENGL_ES3_BIT_KHR else EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(16)
        val count = IntArray(1)
        if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, configs.size, count, 0)) return null
        // eglChooseConfig also returns deeper configs; take an exact match.
        val value = IntArray(1)
        for (index in 0 until count[0]) {
            val config = configs[index] ?: continue
            if (EGL14.eglGetConfigAttrib(display, config, EGL14.EGL_RED_SIZE, value, 0) && value[0] == size) return config
        }
        return null
    }

    private const val TAG = "HiOnePicture"
    private const val EGL_OPENGL_ES3_BIT_KHR = 0x40
}

/** Reads the dataspace a decoder attached to a frame (SurfaceTexture.getDataSpace, Android 13+). */
internal object FrameDataSpace {
    private fun transfer(dataSpace: Int) = (dataSpace shr 22) and 0x1F
    // Legacy values without the field bits: JFIF, BT.601 625/525, BT.709, sRGB linear, sRGB.
    private val legacySdr = setOf(0x101, 0x102, 0x103, 0x104, 0x200, 0x201)

    /** True when the frame is labelled SDR, false when labelled PQ or HLG, null when unlabelled. */
    fun isSdr(dataSpace: Int): Boolean? = when (transfer(dataSpace)) {
        7, 8 -> false
        in 1..6 -> true
        else -> if (dataSpace in legacySdr) true else null
    }
}

/**
 * Whether an HDR stream's frames reach the pipeline as SDR versions, from the labels the decoder
 * attaches to them (Android 13+). A frame labelled SDR is one. Once SDR labels show up mixed with
 * HDR or missing ones, every later frame of the stream counts as SDR. Deciding frame by frame left
 * a MediaTek phone's picture flickering between a dark and a bright decode, which fits a decoder
 * labelling only some of its SDR versions so. SDR labels that only open a stream, before it
 * settles on HDR labels, decide nothing beyond their own frames.
 */
internal class StreamLabels {
    /** The SDR label that decided the stream; 0 while undecided. */
    var sdrLabel = 0
        private set
    private var sdrFrames = 0

    fun reset() {
        sdrLabel = 0
        sdrFrames = 0
    }

    /**
     * Notes one decoded frame's label. True when this frame decided the stream.
     * Only steady, consecutive SDR labels decide: a single SDR-labelled frame among HDR
     * labels must never switch the shader, or alternating labels flicker the picture
     * between the raw-HDR and SDR conversions (the 1.0.200 normal-mode flicker).
     */
    fun note(dataSpace: Int): Boolean {
        if (sdrLabel != 0) return false
        if (FrameDataSpace.isSdr(dataSpace) != true) {
            sdrFrames = 0
            return false
        }
        if (++sdrFrames < STEADY_FRAMES) return false
        sdrLabel = dataSpace
        return true
    }

    /** True only once steady SDR labels have decided this stream; never flips back. */
    fun sdr(): Boolean = sdrLabel != 0

    private companion object {
        /** Consecutive SDR labels that decide the stream. */
        const val STEADY_FRAMES = 10
    }
}

/**
 * Draws decoded frames with the current [PictureGrade] onto an output Surface.
 * Public methods are called on the main thread; GL work runs on its own thread.
 */
@OptIn(UnstableApi::class)
class HdrVideoRenderer(private val caps: HdrOutputSupport.Caps) {
    private data class Settings(val grade: PictureGrade, val color: VideoColorSpec, val videoWidth: Int, val videoHeight: Int)

    private val thread = HandlerThread("HiOneVideoGL").also { it.start() }
    private val gl = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var settings: Settings? = null
    @Volatile private var generation = 0
    private var quit = false

    // GL thread state.
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var es3 = false
    private var yuvTarget = false
    private var outputPq = false
    private var tenBitOutput = false
    private var appliedMetadata: List<Int>? = null
    private var metadataRefused = false
    private var texture = 0
    private var input: SurfaceTexture? = null
    private var inputSurface: Surface? = null
    private var hasFrame = false
    /** Runs once, after the first decoded frame of this connection reaches the screen. */
    private var firstFrame: (() -> Unit)? = null
    /** Dataspace of the latest decoded frame; 0 when unknown (before Android 13). */
    private var frameDataSpace = 0
    private val labels = StreamLabels()
    private var frameCount = 0
    private var probeHits = 0
    private var seenGeneration = -1
    private var probeFbo = 0
    private var probeTexture = 0
    private var probeUnavailable = false
    private var probeProgram: ProbeProgram? = null
    private val probePixels: ByteBuffer = ByteBuffer.allocateDirect(PROBE_W * PROBE_H * 4).order(ByteOrder.nativeOrder())
    private val texMatrix = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val programs = HashMap<Boolean, Program>()
    private var dolbyVisionProgram: Program? = null
    /** Frames in a row that arrived without Dolby Vision colour data. */
    private var dolbyVisionMisses = 0
    private var lastDolbyVisionRpu: DolbyVisionRpu? = null
    /** Smoothed Dolby Vision peak, so per-frame peak changes don't pump the tone mapping. */
    private var smoothedPeakNits = 0f
    /**
     * Latched converted-input decision for this stream: true when the decoder hands HDR
     * frames over as SDR versions, false when they arrive as real HDR, null while the
     * first frames are still deciding. Once set it never flips within the stream.
     */
    private var convertedLatched: Boolean? = null
    private var decisionFrames = 0
    private var decisionStartNanos = 0L
    /** Reports a failure found while drawing, like [start]'s onFailed. */
    private var drawFailed: (() -> Unit)? = null
    private val quad: FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
        put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)); position(0)
    }

    fun update(grade: PictureGrade, color: VideoColorSpec, videoWidth: Int, videoHeight: Int) {
        val next = Settings(grade, color, videoWidth, videoHeight)
        if (next == settings) return
        settings = next
        // Redraw the last frame so a paused picture follows the controls.
        gl.post { draw(updateFrame = false) }
    }

    /**
     * Connects to [output]. [onInput] receives the decoder's surface and whether the
     * picture leaves as HDR; [onFailed] runs when this phone can't run the renderer.
     */
    fun start(
        output: Surface,
        wantHdr: Boolean,
        onInput: (Surface, Boolean) -> Unit,
        onFailed: () -> Unit,
        onFirstFrame: () -> Unit = {},
    ) {
        val token = ++generation
        gl.post {
            try {
                val decoderSurface = connect(output, wantHdr)
                val hdr = outputPq
                firstFrame = { main.post { if (token == generation && !quit) onFirstFrame() } }
                drawFailed = { main.post { if (token == generation && !quit) onFailed() } }
                main.post { if (token == generation && !quit) onInput(decoderSurface, hdr) }
            } catch (error: RuntimeException) {
                Log.w(TAG, "Picture pipeline unavailable: " + error.javaClass.simpleName)
                disconnect()
                main.post { if (token == generation && !quit) onFailed() }
            }
        }
    }

    fun redraw() { gl.post { draw(updateFrame = false) } }

    /** The output surface is going away; the decoder must already be detached. */
    fun stop() {
        generation++
        gl.post { disconnect() }
    }

    fun release() {
        if (quit) return
        quit = true
        generation++
        gl.post { disconnect() }
        thread.quitSafely()
    }

    private fun connect(output: Surface, wantHdr: Boolean): Surface {
        disconnect()
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(display != EGL14.EGL_NO_DISPLAY) { "display" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "initialize" }
        // Only PQ output needs a 10-bit surface. SDR output uses the plain 8-bit surface every
        // phone's compositor handles the same way, so the picture is not treated differently
        // from the direct path.
        val deep = if (wantHdr && caps.pqSurface && caps.es3 && caps.tenBit) {
            HdrOutputSupport.chooseConfig(display, tenBit = true, es3 = true)
        } else null
        val es3Config = if (deep == null && caps.es3) HdrOutputSupport.chooseConfig(display, tenBit = false, es3 = true) else null
        val config = deep ?: es3Config
            ?: HdrOutputSupport.chooseConfig(display, tenBit = false, es3 = false)
            ?: error("config")
        es3 = deep != null || es3Config != null
        tenBitOutput = deep != null
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL_CONTEXT_CLIENT_VERSION, if (es3) 3 else 2, EGL14.EGL_NONE), 0)
        check(context != EGL14.EGL_NO_CONTEXT) { "context" }
        outputPq = false
        appliedMetadata = null
        if (wantHdr && caps.pqSurface && es3) {
            window = EGL14.eglCreateWindowSurface(display, config, output,
                intArrayOf(EGL_GL_COLORSPACE_KHR, EGL_GL_COLORSPACE_BT2020_PQ_EXT, EGL14.EGL_NONE), 0)
            outputPq = window != EGL14.EGL_NO_SURFACE
        }
        if (!outputPq) window = EGL14.eglCreateWindowSurface(display, config, output, intArrayOf(EGL14.EGL_NONE), 0)
        check(window != EGL14.EGL_NO_SURFACE) { "window" }
        check(EGL14.eglMakeCurrent(display, window, window, context)) { "current" }
        // A requested HDR grade must never silently become an SDR picture. Let the caller
        // restore the native decoder surface instead of showing a flat SDR fallback.
        check(!wantHdr || outputPq) { "PQ output unavailable" }
        yuvTarget = es3 && GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().contains("GL_EXT_YUV_target")
        frameDataSpace = 0
        labels.reset()
        frameCount = 0
        probeHits = 0
        convertedLatched = null
        decisionFrames = 0
        decisionStartNanos = 0L
        smoothedPeakNits = 0f
        seenGeneration = HdrOutputSupport.streamGeneration
        probeUnavailable = false
        // Compile before the decoder is attached: the first frame then draws at once instead of
        // after a shader build, which showed as a dark flash when the picture pipeline started.
        // An HDR source also gets the program for its decoder's SDR versions (see draw()).
        dolbyVisionMisses = 0
        lastDolbyVisionRpu = null
        settings?.let {
            if (it.color.dolbyVision) {
                // The conversion needs raw Y'CbCr sampling; without it the phone's handling takes over.
                check(dolbyVisionProgramFor() != null) { "dolby vision" }
            } else {
                programFor(it.color.isHdr)
                if (it.color.isHdr) programFor(false)
            }
        }

        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        texture = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val surfaceTexture = SurfaceTexture(texture)
        surfaceTexture.setOnFrameAvailableListener({ draw(updateFrame = true) }, gl)
        input = surfaceTexture
        hasFrame = false
        // Do not queue an artificial black frame before the decoder's first frame arrives.
        return Surface(surfaceTexture).also { inputSurface = it }
    }

    private fun disconnect() {
        firstFrame = null
        drawFailed = null
        inputSurface?.release(); inputSurface = null
        input?.setOnFrameAvailableListener(null)
        input?.release(); input = null
        hasFrame = false
        if (display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT && window != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, window, window, context)
            programs.values.forEach { GLES20.glDeleteProgram(it.id) }
            dolbyVisionProgram?.let { GLES20.glDeleteProgram(it.id) }
            probeProgram?.let { GLES20.glDeleteProgram(it.id) }
            if (texture != 0) GLES20.glDeleteTextures(1, intArrayOf(texture), 0)
            if (probeFbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(probeFbo), 0)
            if (probeTexture != 0) GLES20.glDeleteTextures(1, intArrayOf(probeTexture), 0)
        }
        programs.clear()
        dolbyVisionProgram = null
        probeProgram = null
        texture = 0
        probeFbo = 0
        probeTexture = 0
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
        window = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        display = EGL14.EGL_NO_DISPLAY
    }

    private fun draw(updateFrame: Boolean) {
        val surfaceTexture = input ?: return
        if (window == EGL14.EGL_NO_SURFACE) return
        if (updateFrame) {
            try {
                surfaceTexture.updateTexImage()
                surfaceTexture.getTransformMatrix(texMatrix)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    frameDataSpace = surfaceTexture.dataSpace
                    HdrOutputSupport.lastFrameDataSpace = frameDataSpace
                }
                hasFrame = true
            } catch (error: RuntimeException) {
                Log.w(TAG, "Frame update failed: " + error.javaClass.simpleName)
                return
            }
        }
        val stored = settings ?: return
        if (!hasFrame) return
        val dolbyVision = stored.color.dolbyVision
        var rpu: DolbyVisionRpu? = null
        if (dolbyVision) {
            // A redraw of a paused picture keeps the colour data of the frame on screen.
            rpu = if (updateFrame) DolbyVisionSoftware.forFrame(surfaceTexture.timestamp) else lastDolbyVisionRpu
            if (updateFrame) dolbyVisionMisses = if (rpu == null) dolbyVisionMisses + 1 else 0
            if (rpu != null) lastDolbyVisionRpu = rpu
            val program = dolbyVisionProgramFor()
            if (program == null || dolbyVisionMisses > DOLBY_VISION_MAX_MISSES) {
                Log.w(TAG, "Dolby Vision conversion unavailable")
                drawFailed?.let { drawFailed = null; it() }
                return
            }
            // A frame without colour data draws with the last known data instead of holding
            // the previous frame, which stuttered. Only before the first RPU is there
            // nothing safe to draw, so the cover/previous picture stays.
            if (rpu == null) rpu = lastDolbyVisionRpu ?: return
        }
        val current = if (rpu != null && rpu.peakNits > 0f) {
            // Ease the peak towards each frame's value: applying it raw made the tone
            // mapping pump brighter and darker from frame to frame.
            smoothedPeakNits = if (smoothedPeakNits <= 0f) rpu.peakNits
                else smoothedPeakNits + (rpu.peakNits - smoothedPeakNits) * PEAK_SMOOTHING
            stored.copy(color = stored.color.copy(peakNits = smoothedPeakNits))
        } else stored
        if (seenGeneration != HdrOutputSupport.streamGeneration) {
            // Another video in the same picture surface: decide its frames afresh.
            seenGeneration = HdrOutputSupport.streamGeneration
            labels.reset()
            frameCount = 0
            probeHits = 0
            convertedLatched = null
            decisionFrames = 0
            decisionStartNanos = 0L
            smoothedPeakNits = 0f
        }
        if (updateFrame && !dolbyVision && current.color.isHdr && convertedLatched != true) {
            // Decide from steady evidence, then latch. Checking every frame let alternating
            // dataspace labels flip the shader between the raw-HDR and SDR conversions:
            // the 1.0.200 flicker, even in normal mode. The latch only ever moves one way
            // (to converted, on steady labels or probe hits) and never back, so a dark
            // opening scene can still be recognised later without any flicker.
            if (labels.note(frameDataSpace)) {
                Log.i(TAG, "HDR frames reach the pipeline labelled SDR on this phone")
                HdrOutputSupport.noteHdrFramesConverted()
            }
            val probeApplies = current.color.transfer == C.COLOR_TRANSFER_ST2084
            if (probeApplies && !labels.sdr()) {
                // Probe every frame while deciding, then at the usual cadence.
                probe(current.color, everyFrame = convertedLatched == null)
            }
            if (labels.sdr() || (probeApplies && HdrOutputSupport.hdrFramesConverted)) {
                convertedLatched = true
            } else if (convertedLatched == null) {
                if (decisionStartNanos == 0L) decisionStartNanos = System.nanoTime()
                val waitedMs = (System.nanoTime() - decisionStartNanos) / 1_000_000L
                if (++decisionFrames >= DECIDE_FRAMES || waitedMs >= DECIDE_TIMEOUT_MS) {
                    convertedLatched = false
                } else {
                    // Hold under the cover/handover until the decision is made, so the
                    // first shown frame already uses the right conversion. A paused
                    // redraw (updateFrame = false) still draws straight away.
                    return
                }
            }
        }
        val converted = convertedInput(current.color)
        // A decoder's SDR versions are 8-bit frames, which the driver's own conversion reads
        // right. The raw Y'CbCr program assumes 10-bit levels: on them it left a purple-grey
        // haze over dark scenes.
        val program = (if (dolbyVision) dolbyVisionProgramFor() else programFor(current.color.isHdr && !converted)) ?: return
        val size = IntArray(2)
        EGL14.eglQuerySurface(display, window, EGL14.EGL_WIDTH, size, 0)
        EGL14.eglQuerySurface(display, window, EGL14.EGL_HEIGHT, size, 1)
        GLES20.glViewport(0, 0, size[0], size[1])
        GLES20.glUseProgram(program.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        program.uniforms(current, converted)
        rpu?.let(program::dolbyVisionUniforms)
        quad.position(0)
        GLES20.glVertexAttribPointer(program.position, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(program.position)
        quad.position(2)
        GLES20.glVertexAttribPointer(program.texCoord, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(program.texCoord)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        applyHdrMetadata(current)
        if (EGL14.eglSwapBuffers(display, window)) {
            firstFrame?.let { firstFrame = null; it() }
        }
    }

    /**
     * The decoder hands the movie's HDR10 brightness info to the screen with every frame on the
     * direct path. Without it the screen has to guess how bright the PQ picture is meant to be
     * and can dim it, so HDR output carries the same info, adjusted when a boost raises the
     * content level. A source without the info sends none here either, as on the direct path.
     */
    private fun applyHdrMetadata(s: Settings) {
        val m = s.color.mastering
        if (!outputPq || !s.color.isHdr || m == null || metadataRefused) return
        val boost = s.grade.boost.coerceIn(1f, 2f)
        // The shader compresses a boosted picture back under this peak (see uniforms()).
        val peak = s.color.peakNits.coerceIn(600f, 1500f)
        val boosted = boost > 1.0005f
        val cll = when {
            m.maxCll <= 0 -> 0
            boosted -> (m.maxCll * boost).coerceAtMost(peak).toInt()
            else -> m.maxCll
        }
        val fall = when {
            m.maxFall <= 0 -> 0
            boosted -> (m.maxFall * boost).toInt().let { if (cll > 0) it.coerceAtMost(cll) else it }
            else -> m.maxFall
        }
        val values = buildList {
            fun put(attribute: Int, value: Int) { add(attribute); add(value) }
            put(EGL_SMPTE2086_DISPLAY_PRIMARY_RX_EXT, m.redX); put(EGL_SMPTE2086_DISPLAY_PRIMARY_RY_EXT, m.redY)
            put(EGL_SMPTE2086_DISPLAY_PRIMARY_GX_EXT, m.greenX); put(EGL_SMPTE2086_DISPLAY_PRIMARY_GY_EXT, m.greenY)
            put(EGL_SMPTE2086_DISPLAY_PRIMARY_BX_EXT, m.blueX); put(EGL_SMPTE2086_DISPLAY_PRIMARY_BY_EXT, m.blueY)
            put(EGL_SMPTE2086_WHITE_POINT_X_EXT, m.whiteX); put(EGL_SMPTE2086_WHITE_POINT_Y_EXT, m.whiteY)
            // Capped at 10,000 nits (the PQ maximum), which also keeps the scaled values in an Int.
            if (m.maxNits > 0) put(EGL_SMPTE2086_MAX_LUMINANCE_EXT, m.maxNits.coerceAtMost(10_000) * EGL_METADATA_SCALING_EXT)
            put(EGL_SMPTE2086_MIN_LUMINANCE_EXT, (m.minNits * EGL_METADATA_SCALING_EXT).toInt())
            if (cll > 0) put(EGL_CTA861_3_MAX_CONTENT_LIGHT_LEVEL_EXT, cll.coerceAtMost(10_000) * EGL_METADATA_SCALING_EXT)
            if (fall > 0) put(EGL_CTA861_3_MAX_FRAME_AVERAGE_LEVEL_EXT, fall.coerceAtMost(10_000) * EGL_METADATA_SCALING_EXT)
        }
        if (values == appliedMetadata) return
        appliedMetadata = values
        var accepted = true
        for (index in values.indices step 2) {
            accepted = EGL14.eglSurfaceAttrib(display, window, values[index], values[index + 1]) && accepted
        }
        if (!accepted) {
            // The EGL here doesn't take HDR metadata: same picture as before, without it.
            metadataRefused = true
            Log.w(TAG, "HDR metadata not supported by this EGL")
        }
    }

    /**
     * True when an HDR source reaches this pipeline as an SDR picture. Some phones' decoders keep
     * HDR for the screen's own video path but hand a GPU surface like this one an SDR version
     * (seen on a MediaTek phone: decoding that version as PQ made the picture dark and too
     * saturated). The frames' labels say so on Android 13+ (see [StreamLabels]); when no label
     * does, probe() looks for pixels a PQ picture with this source's info can't have.
     */
    private fun convertedInput(color: VideoColorSpec): Boolean =
        color.isHdr && !color.dolbyVision && convertedLatched == true

    /**
     * A PQ value is absolute: a source mastered for B nits has no pixels far above PQ(B). An SDR
     * version puts its whites near full scale instead. Every PROBE_EVERY frames the frame is
     * reduced to PROBE_W x PROBE_H brightest values; PROBE_HITS probes with bright areas above
     * PQ(3 x B) (or above 0.97 without the info) mean the frames are SDR.
     */
    private fun probe(color: VideoColorSpec, everyFrame: Boolean = false) {
        if (color.transfer != C.COLOR_TRANSFER_ST2084 || probeUnavailable) return
        if (!everyFrame && ++frameCount % PROBE_EVERY != 0) return
        val threshold = probeThreshold(color)
        val program = probeProgramFor() ?: run { probeUnavailable = true; return }
        if (!ensureProbeTarget()) return
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, probeFbo)
        GLES20.glViewport(0, 0, PROBE_W, PROBE_H)
        GLES20.glUseProgram(program.id)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texture)
        program.uniforms(color)
        quad.position(0)
        GLES20.glVertexAttribPointer(program.position, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(program.position)
        quad.position(2)
        GLES20.glVertexAttribPointer(program.texCoord, 2, GLES20.GL_FLOAT, false, 16, quad)
        GLES20.glEnableVertexAttribArray(program.texCoord)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        probePixels.position(0)
        GLES20.glReadPixels(0, 0, PROBE_W, PROBE_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, probePixels)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        var bright = 0
        for (index in 0 until PROBE_W * PROBE_H) {
            if ((probePixels.get(index * 4).toInt() and 0xFF) >= threshold) bright++
        }
        if (bright >= PROBE_MIN_AREAS && ++probeHits >= PROBE_HITS && !HdrOutputSupport.hdrFramesConverted) {
            HdrOutputSupport.noteHdrFramesConverted()
            Log.i(TAG, "HDR frames reach the pipeline as SDR on this phone")
        }
    }

    /**
     * 8-bit code value above which a PQ pixel would break the source's own brightness info.
     * The info is taken as at least 1000 nits, so a wrongly small MaxCLL can't trigger it.
     */
    private fun probeThreshold(color: VideoColorSpec): Int {
        val m = color.mastering
        val bound = maxOf(m?.maxNits ?: 0, m?.maxCll ?: 0)
        val code = if (bound <= 0) 0.97f else minOf(pqEncode(minOf(maxOf(bound, 1000) * 3f, 10_000f)), 0.97f)
        return Math.ceil(code * 255.0).toInt()
    }

    private fun ensureProbeTarget(): Boolean {
        if (probeFbo != 0) return true
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        probeTexture = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, probeTexture)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, PROBE_W, PROBE_H, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_NEAREST)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_NEAREST)
        GLES20.glGenFramebuffers(1, ids, 0)
        probeFbo = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, probeFbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_2D, probeTexture, 0)
        val complete = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        if (!complete) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(probeFbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(probeTexture), 0)
            probeFbo = 0
            probeTexture = 0
            probeUnavailable = true
        }
        return complete
    }

    /** Same sampling as the HDR picture program, reduced to the brightest channel. */
    private fun probeProgramFor(): ProbeProgram? {
        probeProgram?.let { return it }
        val candidates = buildList {
            if (yuvTarget) add(VERTEX_300 to FRAGMENT_300_YUV + PROBE_BODY + PROBE_MAIN_300)
            if (es3) add(VERTEX_300 to FRAGMENT_300_RGB + PROBE_BODY + PROBE_MAIN_300)
            add(VERTEX_100 to FRAGMENT_100_RGB + PROBE_BODY + PROBE_MAIN_100)
        }
        for ((vertex, fragment) in candidates) {
            val id = link(vertex, fragment)
            if (id != 0) return ProbeProgram(id, yuv = fragment.contains("GL_EXT_YUV_target")).also { probeProgram = it }
        }
        return null
    }

    private inner class ProbeProgram(val id: Int, val yuv: Boolean) {
        val position = GLES20.glGetAttribLocation(id, "aPosition")
        val texCoord = GLES20.glGetAttribLocation(id, "aTexCoord")
        private val tex = GLES20.glGetUniformLocation(id, "uTex")
        private val matrix = GLES20.glGetUniformLocation(id, "uTexMatrix")
        private val axisX = GLES20.glGetUniformLocation(id, "uAxisX")
        private val axisY = GLES20.glGetUniformLocation(id, "uAxisY")
        private val yuvToRgb = GLES20.glGetUniformLocation(id, "uYuvToRgb")
        private val fullRange = GLES20.glGetUniformLocation(id, "uFullRange")

        fun uniforms(color: VideoColorSpec) {
            GLES20.glUniform1i(tex, 0)
            GLES20.glUniformMatrix4fv(matrix, 1, false, texMatrix, 0)
            // 4 x 4 samples spread over each probe cell, along the frame's own axes.
            GLES20.glUniform2f(axisX, texMatrix[0] / (PROBE_W * 4f), texMatrix[1] / (PROBE_W * 4f))
            GLES20.glUniform2f(axisY, texMatrix[4] / (PROBE_H * 4f), texMatrix[5] / (PROBE_H * 4f))
            if (yuv) {
                GLES20.glUniformMatrix3fv(yuvToRgb, 1, false, if (color.fullRange) BT2020_FULL else BT2020_LIMITED, 0)
                GLES20.glUniform1f(fullRange, if (color.fullRange) 1f else 0f)
            }
        }
    }

    /** HDR sources use raw Y'CbCr sampling when the driver offers it, for an exact BT.2020 matrix. */
    private fun programFor(hdrSource: Boolean): Program? {
        programs[hdrSource]?.let { return it }
        val candidates = buildList {
            if (hdrSource && yuvTarget) add(VERTEX_300 to FRAGMENT_300_YUV + FRAGMENT_BODY + MAIN_300)
            if (es3) add(VERTEX_300 to FRAGMENT_300_RGB + FRAGMENT_BODY + MAIN_300)
            add(VERTEX_100 to FRAGMENT_100_RGB + FRAGMENT_BODY + MAIN_100)
        }
        for ((vertex, fragment) in candidates) {
            val id = link(vertex, fragment)
            if (id != 0) return Program(id, yuv = fragment.contains("GL_EXT_YUV_target")).also { programs[hdrSource] = it }
        }
        Log.w(TAG, "No picture shader compiled")
        return null
    }

    /** Dolby Vision profile 5: raw Y'CbCr sampling with the frame's own colour conversion. */
    private fun dolbyVisionProgramFor(): Program? {
        dolbyVisionProgram?.let { return it }
        if (!yuvTarget) return null
        val id = link(VERTEX_300, FRAGMENT_300_DV + FRAGMENT_BODY + MAIN_300)
        if (id == 0) return null
        return Program(id, yuv = false).also { dolbyVisionProgram = it }
    }

    private inner class Program(val id: Int, val yuv: Boolean) {
        val position = GLES20.glGetAttribLocation(id, "aPosition")
        val texCoord = GLES20.glGetAttribLocation(id, "aTexCoord")
        private val loc = HashMap<String, Int>()
        private fun at(name: String) = loc.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }

        fun dolbyVisionUniforms(rpu: DolbyVisionRpu) {
            GLES20.glUniform1f(at("uDvScale"), rpu.inputScale)
            GLES20.glUniform3fv(at("uDvLo"), 1, rpu.pivotLow, 0)
            GLES20.glUniform3fv(at("uDvHi"), 1, rpu.pivotHigh, 0)
            GLES20.glUniform4fv(at("uDvPivots"), 6, rpu.pivots, 0)
            GLES20.glUniform4fv(at("uDvCoeffs"), 24, rpu.coefficients, 0)
            GLES20.glUniform4fv(at("uDvMmr"), DolbyVisionRpu.MMR_SLOTS, rpu.mmr, 0)
            GLES20.glUniformMatrix3fv(at("uDvNonlinear"), 1, false, rpu.yccToRgb, 0)
            GLES20.glUniform3fv(at("uDvOffset"), 1, rpu.yccOffset, 0)
            GLES20.glUniformMatrix3fv(at("uDvLms2Rgb"), 1, false, rpu.lmsToRgb, 0)
        }

        /** [converted]: an HDR source whose frames arrived as SDR versions (see convertedInput). */
        fun uniforms(s: Settings, converted: Boolean) {
            val preset = s.grade.preset
            val color = s.color
            val boost = s.grade.boost.coerceIn(1f, 2f)
            GLES20.glUniform1i(at("uTex"), 0)
            GLES20.glUniformMatrix4fv(at("uTexMatrix"), 1, false, texMatrix, 0)
            GLES20.glUniform2f(at("uTexel"), 1f / s.videoWidth.coerceAtLeast(1), 1f / s.videoHeight.coerceAtLeast(1))
            GLES20.glUniform1f(at("uTransfer"), when {
                converted -> 3f
                color.transfer == C.COLOR_TRANSFER_ST2084 -> 1f
                color.transfer == C.COLOR_TRANSFER_HLG -> 2f
                else -> 0f
            })
            // SDR video is decoded with the sRGB curve, the same one the output is encoded with,
            // so a neutral picture leaves the pipeline unchanged. Phones show SDR video on the
            // direct path as sRGB (the display hardware, and SurfaceFlinger's
            // treat_170m_as_sRGB). The BT.709 curve (uSdrCurve = 1) matched only an emulator's
            // GPU composition; on a phone it lifted shadows and mid-tones into a white haze.
            GLES20.glUniform1f(at("uSdrCurve"), 0f)
            val pq = outputPq && color.isHdr
            GLES20.glUniform1f(at("uOutputPq"), if (pq) 1f else 0f)
            // Full scale of a converted frame: SDR white at HDR reference white (ITU BT.2408,
            // 203 nits) on PQ output too. The decoder already tone mapped the movie for SDR;
            // stretching that copy brighter only greys its blacks.
            val inputWhite = REF_WHITE
            GLES20.glUniform1f(at("uInputWhite"), inputWhite)
            // An SDR version keeps the source's primaries: Android's decoder tone mapping changes
            // only the transfer (MediaFormat.KEY_COLOR_TRANSFER_REQUEST), and a MediaTek phone's
            // SDR versions measured as BT.2020 colours. Read as BT.709 they lost saturation.
            val sourceBt2020 = color.bt2020
            // Grade in output primaries: BT.2020 for PQ output, BT.709 for SDR output.
            GLES20.glUniform1f(at("uToOutput"), when {
                sourceBt2020 && !pq -> 1f   // 2020 -> 709
                !sourceBt2020 && pq -> 2f   // 709 -> 2020
                else -> 0f
            })
            if (pq) GLES20.glUniform3f(at("uLuma"), .2627f, .6780f, .0593f)
            else GLES20.glUniform3f(at("uLuma"), .2126f, .7152f, .0722f)
            if (yuv) {
                GLES20.glUniformMatrix3fv(at("uYuvToRgb"), 1, false,
                    if (color.fullRange) BT2020_FULL else BT2020_LIMITED, 0)
                GLES20.glUniform1f(at("uFullRange"), if (color.fullRange) 1f else 0f)
            }
            // Tone map: SDR output keeps SDR white at the HDR reference white (203 nits);
            // HDR output only compresses what a boost pushes past the content peak.
            val peak = if (color.isHdr) color.peakNits.coerceIn(600f, 1500f) else REF_WHITE
            // A converted frame is no brighter than its full scale.
            val sourceMax = (if (converted) inputWhite else peak) * boost
            val targetMax = if (pq) peak else REF_WHITE
            // An SDR picture can't get brighter than the screen's white. Boost then lifts the
            // shadows and mid-tones while black and white stay where they are, so highlights
            // keep their detail and nothing is darker than the unboosted picture.
            val softBoost = !color.isHdr && !pq && boost > 1.0005f
            val toneMap = !softBoost && sourceMax > targetMax + 0.5f
            GLES20.glUniform1f(at("uSoftBoost"), if (softBoost) Math.pow(boost.toDouble(), 1.5).toFloat() else 0f)
            GLES20.glUniform1f(at("uTmEnabled"), if (toneMap) 1f else 0f)
            val sourcePq = pqEncode(sourceMax)
            GLES20.glUniform1f(at("uTmSourcePq"), sourcePq)
            GLES20.glUniform1f(at("uTmMaxLum"), pqEncode(targetMax) / sourcePq)
            GLES20.glUniform1f(at("uBoost"), boost)
            GLES20.glUniform3f(at("uGain"), preset.red, preset.green, preset.blue)
            GLES20.glUniform1f(at("uBrightness"), preset.brightness)
            GLES20.glUniform1f(at("uContrast"), preset.contrast.coerceAtLeast(0.01f))
            GLES20.glUniform1f(at("uSaturation"), preset.saturation * preset.vibrance)
            GLES20.glUniform1f(at("uSharpness"), preset.sharpness)
            val targets = preset.targetAdjustments.take(8).toMutableList()
            if (targets.isEmpty() && preset.targetHue >= 0) {
                targets.add(ColorTargetAdjustment(preset.targetHue, preset.red, preset.green, preset.blue))
            }
            GLES20.glUniform1f(at("uTargetCount"), targets.size.toFloat())
            val packed = FloatArray(32)
            val sats = FloatArray(8) { 1f }
            for (i in 0 until 8) {
                val t = targets.getOrNull(i)
                packed[i * 4] = t?.hue ?: -1f
                packed[i * 4 + 1] = t?.red ?: 1f
                packed[i * 4 + 2] = t?.green ?: 1f
                packed[i * 4 + 3] = t?.blue ?: 1f
                sats[i] = t?.saturation ?: 1f
            }
            GLES20.glUniform4fv(at("uTargets"), 8, packed, 0)
            GLES20.glUniform1fv(at("uTargetSats"), 8, sats, 0)
            GLES20.glUniform1f(at("uDither"), if (pq || tenBitOutput) 1f / 1023f else 1f / 255f)
        }
    }

    private fun link(vertexSource: String, fragmentSource: String): Int {
        val vertex = compile(GLES20.GL_VERTEX_SHADER, vertexSource)
        val fragment = compile(GLES20.GL_FRAGMENT_SHADER, fragmentSource)
        if (vertex == 0 || fragment == 0) {
            if (vertex != 0) GLES20.glDeleteShader(vertex)
            if (fragment != 0) GLES20.glDeleteShader(fragment)
            return 0
        }
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Log.w(TAG, "Picture shader link failed")
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.w(TAG, "Picture shader variant not supported here")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private companion object {
        const val TAG = "HiOnePicture"
        const val REF_WHITE = 203f
        // A decoder's SDR version of an HDR frame is shown with its white at REF_WHITE. An earlier
        // 700 nits was estimated from screen recordings, which don't capture HDR as the screen
        // shows it; on the phone it laid a milky white veil over the picture.
        const val PROBE_W = 64
        const val PROBE_H = 36
        const val PROBE_EVERY = 12
        const val PROBE_MIN_AREAS = 4
        const val PROBE_HITS = 3
        /** Frames without Dolby Vision colour data before the phone's own handling takes over. */
        const val DOLBY_VISION_MAX_MISSES = 90
        /** First frames held while the converted-input decision is made (see draw()). */
        const val DECIDE_FRAMES = 15
        const val DECIDE_TIMEOUT_MS = 700L
        /** How fast the Dolby Vision peak eases towards each frame's value. */
        const val PEAK_SMOOTHING = 0.08f
        const val EGL_CONTEXT_CLIENT_VERSION = 0x3098
        const val EGL_GL_COLORSPACE_KHR = 0x309D
        const val EGL_GL_COLORSPACE_BT2020_PQ_EXT = 0x3340
        // EGL_EXT_surface_SMPTE2086_metadata / EGL_EXT_surface_CTA861_3_metadata, set with
        // eglSurfaceAttrib in units of 1 / EGL_METADATA_SCALING_EXT.
        const val EGL_SMPTE2086_DISPLAY_PRIMARY_RX_EXT = 0x3341
        const val EGL_SMPTE2086_DISPLAY_PRIMARY_RY_EXT = 0x3342
        const val EGL_SMPTE2086_DISPLAY_PRIMARY_GX_EXT = 0x3343
        const val EGL_SMPTE2086_DISPLAY_PRIMARY_GY_EXT = 0x3344
        const val EGL_SMPTE2086_DISPLAY_PRIMARY_BX_EXT = 0x3345
        const val EGL_SMPTE2086_DISPLAY_PRIMARY_BY_EXT = 0x3346
        const val EGL_SMPTE2086_WHITE_POINT_X_EXT = 0x3347
        const val EGL_SMPTE2086_WHITE_POINT_Y_EXT = 0x3348
        const val EGL_SMPTE2086_MAX_LUMINANCE_EXT = 0x3349
        const val EGL_SMPTE2086_MIN_LUMINANCE_EXT = 0x334A
        const val EGL_CTA861_3_MAX_CONTENT_LIGHT_LEVEL_EXT = 0x3360
        const val EGL_CTA861_3_MAX_FRAME_AVERAGE_LEVEL_EXT = 0x3361
        const val EGL_METADATA_SCALING_EXT = 50000

        // Column-major Y'CbCr -> R'G'B' (BT.2020), as Media3 uses.
        val BT2020_LIMITED = floatArrayOf(1.1689f, 1.1689f, 1.1689f, 0f, -0.1881f, 2.1502f, 1.6853f, -0.6530f, 0f)
        val BT2020_FULL = floatArrayOf(1f, 1f, 1f, 0f, -0.1646f, 1.8814f, 1.4746f, -0.5714f, 0f)

        fun pqEncode(nits: Float): Float {
            val y = Math.pow((nits / 10000f).coerceIn(0f, 1f).toDouble(), 0.1593017578125)
            return Math.pow((0.8359375 + 18.8515625 * y) / (1 + 18.6875 * y), 78.84375).toFloat()
        }

        const val VERTEX_100 = """
attribute vec4 aPosition;
attribute vec4 aTexCoord;
uniform mat4 uTexMatrix;
varying vec2 vTex;
void main() { gl_Position = aPosition; vTex = (uTexMatrix * aTexCoord).xy; }
"""
        const val VERTEX_300 = """#version 300 es
in vec4 aPosition;
in vec4 aTexCoord;
uniform mat4 uTexMatrix;
out vec2 vTex;
void main() { gl_Position = aPosition; vTex = (uTexMatrix * aTexCoord).xy; }
"""
        const val FRAGMENT_100_RGB = """#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform samplerExternalOES uTex;
varying vec2 vTex;
vec3 source(vec2 uv) { return texture2D(uTex, uv).rgb; }
"""
        const val FRAGMENT_300_RGB = """#version 300 es
#extension GL_OES_EGL_image_external_essl3 : require
precision highp float;
uniform samplerExternalOES uTex;
in vec2 vTex;
out vec4 outColor;
vec3 source(vec2 uv) { return texture(uTex, uv).rgb; }
"""
        const val FRAGMENT_300_YUV = """#version 300 es
#extension GL_EXT_YUV_target : require
precision highp float;
uniform __samplerExternal2DY2YEXT uTex;
uniform mat3 uYuvToRgb;
uniform float uFullRange;
in vec2 vTex;
out vec4 outColor;
vec3 source(vec2 uv) {
    vec3 yuv = texture(uTex, uv).xyz;
    vec3 offset = vec3(yuv.x - mix(0.0625, 0.0, uFullRange), yuv.y - 0.5, yuv.z - 0.5);
    return clamp(uYuvToRgb * offset, 0.0, 1.0);
}
"""
        // Dolby Vision profile 5 (as libplacebo and FFmpeg decode it): reshape the base layer with
        // the frame's curves, then IPT -> L'M'S' -> LMS -> BT.2020 RGB, returned PQ encoded.
        const val FRAGMENT_300_DV = """#version 300 es
#extension GL_EXT_YUV_target : require
precision highp float;
uniform __samplerExternal2DY2YEXT uTex;
uniform float uDvScale;
uniform vec3 uDvLo;
uniform vec3 uDvHi;
uniform vec4 uDvPivots[6];
uniform vec4 uDvCoeffs[24];
uniform vec4 uDvMmr[48];
uniform mat3 uDvNonlinear;
uniform vec3 uDvOffset;
uniform mat3 uDvLms2Rgb;
in vec2 vTex;
out vec4 outColor;
float dvEotf(float e) {
    float p = pow(clamp(e, 0.0, 1.0), 1.0 / 78.84375);
    return pow(max(p - 0.8359375, 0.0) / (18.8515625 - 18.6875 * p), 1.0 / 0.1593017578125);
}
float dvOetf(float l) {
    float y = pow(clamp(l, 0.0, 1.0), 0.1593017578125);
    return pow((0.8359375 + 18.8515625 * y) / (1.0 + 18.6875 * y), 78.84375);
}
float dvReshape(int c, vec3 sig) {
    float s = sig[c];
    int piece = 0;
    for (int i = 0; i < 7; i++) {
        if (s >= uDvPivots[c * 2 + i / 4][i % 4]) piece = i + 1;
    }
    vec4 co = uDvCoeffs[c * 8 + piece];
    float r;
    if (co.w < 0.5) {
        r = (co.z * s + co.y) * s + co.x;
    } else {
        int idx = int(co.y + 0.5);
        vec4 sigX = vec4(sig.xxy * sig.yzz, sig.x * sig.y * sig.z);
        r = co.x + dot(uDvMmr[idx].xyz, sig) + dot(uDvMmr[idx + 1], sigX);
        if (co.w > 1.5) {
            vec3 sig2 = sig * sig;
            vec4 sigX2 = sigX * sigX;
            r += dot(uDvMmr[idx + 2].xyz, sig2) + dot(uDvMmr[idx + 3], sigX2);
            if (co.w > 2.5) r += dot(uDvMmr[idx + 4].xyz, sig2 * sig) + dot(uDvMmr[idx + 5], sigX2 * sigX);
        }
    }
    return clamp(r, 0.0, 1.0);
}
vec3 source(vec2 uv) {
    vec3 sig = clamp(texture(uTex, uv).xyz * uDvScale, uDvLo, uDvHi);
    vec3 v = vec3(dvReshape(0, sig), dvReshape(1, sig), dvReshape(2, sig));
    vec3 lms = uDvNonlinear * (v - uDvOffset);
    lms = vec3(dvEotf(lms.x), dvEotf(lms.y), dvEotf(lms.z));
    vec3 rgb = uDvLms2Rgb * lms;
    return vec3(dvOetf(rgb.r), dvOetf(rgb.g), dvOetf(rgb.b));
}
"""
        // Shared by every variant. Grading happens on (nits / 203)^(1/2.2) so a preset
        // looks the same on SDR and HDR sources; black stays at zero throughout.
        const val FRAGMENT_BODY = """
uniform vec2 uTexel;
uniform float uTransfer;
uniform float uSdrCurve;
uniform float uInputWhite;
uniform float uOutputPq;
uniform float uToOutput;
uniform vec3 uLuma;
uniform float uTmEnabled;
uniform float uTmSourcePq;
uniform float uTmMaxLum;
uniform float uBoost;
uniform float uSoftBoost;
uniform vec3 uGain;
uniform float uBrightness;
uniform float uContrast;
uniform float uSaturation;
uniform float uSharpness;
uniform float uTargetCount;
uniform vec4 uTargets[8];
uniform float uTargetSats[8];
uniform float uDither;

const float REF_WHITE = 203.0;

float pqEncode(float nits) {
    float y = pow(clamp(nits / 10000.0, 0.0, 1.0), 0.1593017578125);
    return pow((0.8359375 + 18.8515625 * y) / (1.0 + 18.6875 * y), 78.84375);
}
float pqDecode(float e) {
    float p = pow(clamp(e, 0.0, 1.0), 1.0 / 78.84375);
    return 10000.0 * pow(max(p - 0.8359375, 0.0) / (18.8515625 - 18.6875 * p), 1.0 / 0.1593017578125);
}
// SDR video is BT.709/SMPTE 170M. Phones show it as sRGB (uSdrCurve = 0), so that is how it is
// decoded. The BT.709 inverse curve below (uSdrCurve = 1) is what an emulator's GPU composition
// uses; on a phone it lifts shadows into a grey haze, so it is not used.
vec3 rec709Decode(vec3 c) {
    vec3 linear = c * 0.222222;
    vec3 curve = pow(c * 0.909672 + 0.0903276, vec3(2.22222));
    return mix(linear, curve, step(vec3(0.0812429), c));
}
vec3 srgbDecode(vec3 c) {
    return mix(c / 12.92, pow((c + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), c));
}
vec3 bt709Decode(vec3 e) {
    vec3 c = clamp(e, 0.0, 1.0);
    if (uSdrCurve < 0.5) return srgbDecode(c);
    return rec709Decode(c);
}
// SDR output leaves on an ordinary surface, which the compositor reads as sRGB.
vec3 srgbEncode(vec3 l) {
    vec3 c = clamp(l, 0.0, 1.0);
    vec3 linear = c * 12.92;
    vec3 curve = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
    return mix(linear, curve, step(vec3(0.0031308), c));
}
float hlgInverse(float e) {
    return e <= 0.5 ? e * e / 3.0 : (exp((e - 0.55991073) / 0.17883277) + 0.28466892) / 12.0;
}
vec3 toNits(vec3 e) {
    // An HDR source the decoder handed over as an SDR version (sRGB curve), uInputWhite at full scale.
    if (uTransfer > 2.5) return srgbDecode(clamp(e, 0.0, 1.0)) * uInputWhite;
    if (uTransfer > 1.5) {
        vec3 s = vec3(hlgInverse(e.r), hlgInverse(e.g), hlgInverse(e.b));
        float ys = max(dot(s, vec3(0.2627, 0.6780, 0.0593)), 0.000001);
        return 1000.0 * pow(ys, 0.2) * s;
    }
    if (uTransfer > 0.5) return vec3(pqDecode(e.r), pqDecode(e.g), pqDecode(e.b));
    return bt709Decode(e) * REF_WHITE;
}
vec3 toOutputPrimaries(vec3 c) {
    if (uToOutput > 1.5) return mat3(0.6274, 0.0691, 0.0164, 0.3293, 0.9195, 0.0880, 0.0433, 0.0114, 0.8956) * c;
    if (uToOutput > 0.5) return max(mat3(1.6605, -0.1246, -0.0182, -0.5876, 1.1329, -0.1006, -0.0728, -0.0083, 1.1187) * c, vec3(0.0));
    return c;
}
// BT.2390 EETF on the brightest channel, so hue and saturation are kept.
vec3 toneMap(vec3 nits) {
    if (uTmEnabled < 0.5) return nits;
    float m = max(max(nits.r, nits.g), nits.b);
    if (m <= 0.0) return nits;
    float e1 = min(pqEncode(m) / uTmSourcePq, 1.0);
    float ks = max(1.5 * uTmMaxLum - 0.5, 0.0);
    float e2 = e1;
    if (e1 >= ks) {
        float t = (e1 - ks) / max(1.0 - ks, 0.0001);
        float t2 = t * t;
        float t3 = t2 * t;
        e2 = (2.0 * t3 - 3.0 * t2 + 1.0) * ks + (t3 - 2.0 * t2 + t) * (1.0 - ks) + (-2.0 * t3 + 3.0 * t2) * uTmMaxLum;
    }
    return nits * (pqDecode(e2 * uTmSourcePq) / m);
}
// SDR brightness boost in linear light (1.0 = screen white): slope uSoftBoost at black, exactly
// 1.0 at white, rising smoothly in between. Scaling by the brightest channel keeps the hue.
vec3 softBoost(vec3 lin) {
    float m = max(max(lin.r, lin.g), lin.b);
    if (m <= 0.0) return lin;
    float f = uSoftBoost * m / (1.0 + (uSoftBoost - 1.0) * min(m, 1.0));
    return lin * (f / m);
}
vec3 target(vec3 c, vec4 t, float targetSat) {
    float hi = max(c.r, max(c.g, c.b));
    float lo = min(c.r, min(c.g, c.b));
    float d = hi - lo;
    if (d < 0.00001 || hi < 0.00001) return c;
    float h = hi == c.r ? mod((c.g - c.b) / d, 6.0) : (hi == c.g ? (c.b - c.r) / d + 2.0 : (c.r - c.g) / d + 4.0);
    h = fract(h / 6.0 + 1.0);
    float distance = abs(h - t.x);
    distance = min(distance, 1.0 - distance);
    float w = (1.0 - smoothstep(0.025, 0.075, distance)) * smoothstep(0.14, 0.32, d / hi) * smoothstep(0.03, 0.10, hi);
    vec3 adj = c * mix(vec3(1.0), t.yzw, w);
    float l = dot(adj, uLuma);
    return max(vec3(0.0), mix(vec3(l), adj, mix(1.0, targetSat, w)));
}
vec3 graded(vec2 uv) {
    vec3 e = source(uv);
    if (uSharpness > 0.0001) {
        vec3 mean = (source(uv + vec2(uTexel.x, 0.0)) + source(uv - vec2(uTexel.x, 0.0))
            + source(uv + vec2(0.0, uTexel.y)) + source(uv - vec2(0.0, uTexel.y))) * 0.25;
        e = clamp(e + (e - mean) * uSharpness, 0.0, 1.0);
    }
    vec3 nits = toOutputPrimaries(toNits(e));
    vec3 c = pow(nits / REF_WHITE, vec3(1.0 / 2.2));
    for (int i = 0; i < 8; i++) {
        if (float(i) >= uTargetCount) break;
        c = target(c, uTargets[i], uTargetSats[i]);
    }
    if (uTargetCount < 0.5) c *= uGain;
    c *= uBrightness;
    float l = max(dot(c, uLuma), 0.00001);
    c *= (0.46 * pow(l / 0.46, uContrast)) / l;
    c = max(mix(vec3(dot(c, uLuma)), c, uSaturation), vec3(0.0));
    if (uSoftBoost > 1.0) {
        nits = softBoost(pow(c, vec3(2.2))) * REF_WHITE;
    } else {
        nits = toneMap(pow(c, vec3(2.2)) * REF_WHITE * uBoost);
    }
    vec3 outRgb;
    if (uOutputPq > 0.5) {
        outRgb = vec3(pqEncode(nits.r), pqEncode(nits.g), pqEncode(nits.b));
    } else {
        outRgb = srgbEncode(nits / REF_WHITE);
    }
    float noise = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453) - 0.5;
    return clamp(outRgb + noise * uDither, 0.0, 1.0);
}
"""
        const val MAIN_100 = """
void main() { gl_FragColor = vec4(graded(vTex), 1.0); }
"""
        const val MAIN_300 = """
void main() { outColor = vec4(graded(vTex), 1.0); }
"""
        // Brightest channel over a 4 x 4 grid of samples in each probe cell.
        const val PROBE_BODY = """
uniform vec2 uAxisX;
uniform vec2 uAxisY;
float brightest(vec2 uv) {
    float m = 0.0;
    for (int i = 0; i < 4; i++) {
        for (int j = 0; j < 4; j++) {
            vec3 c = source(uv + uAxisX * (float(i) - 1.5) + uAxisY * (float(j) - 1.5));
            m = max(m, max(c.r, max(c.g, c.b)));
        }
    }
    return m;
}
"""
        const val PROBE_MAIN_100 = """
void main() { float m = brightest(vTex); gl_FragColor = vec4(m, m, m, 1.0); }
"""
        const val PROBE_MAIN_300 = """
void main() { float m = brightest(vTex); outColor = vec4(m, m, m, 1.0); }
"""
    }
}
