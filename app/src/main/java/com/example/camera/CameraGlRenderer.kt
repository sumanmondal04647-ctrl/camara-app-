package com.example.camera

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.example.domain.model.CubeLut3D
import com.example.domain.model.ImageEnhancementSettings
import com.example.video.VideoPlaybackGuard
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * OpenGL ES 2.0 camera renderer driving both the live viewfinder TextureView and optional
 * hardware MediaCodec encoder input Surface simultaneously so preview and recorded video match.
 */
class CameraGlRenderer {

    companion object {
        private const val TAG = "LucumGlRenderer"
        private const val HIST_FBO_WIDTH = 48
        private const val HIST_FBO_HEIGHT = 27

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            uniform mat4 uMvpMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = uMvpMatrix * aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uCameraTex;
            uniform sampler2D uLutTex;

            uniform float uSaturation;
            uniform float uContrast;
            uniform float uWarmth;
            uniform float uTint;
            uniform float uExposure;
            uniform float uShadowTone;
            uniform float uHighlightTone;
            uniform float uLogStrength;
            uniform float uShadowLift;
            uniform float uHighlightRollOff;
            uniform float uGlowAmount;
            uniform float uIsMono;
            uniform float uHasLut;
            uniform float uLutSize;
            uniform float uLutIntensity;
            uniform vec2 uTexelSize;
            uniform float uDenoiseStrength;
            uniform float uClarityStrength;
            uniform float uFilmicStrength;
            uniform vec3 uWbScale;

            void accumBilateralTap(
                vec2 uv,
                float cLum,
                vec3 cChroma,
                float spatialW,
                float invLumaSigmaSq,
                float invChromaSigmaSq,
                inout vec3 sumLumaChroma,
                inout float sumW,
                inout vec3 sumChroma,
                inout float sumChromaW,
                inout float sumLowPassLum,
                inout float sumLowPassW
            ) {
                vec3 n = texture2D(uCameraTex, uv).rgb;
                float nLum = dot(n, vec3(0.2126, 0.7152, 0.0722));
                vec3 nChroma = n - vec3(nLum);

                float dl = nLum - cLum;
                vec3 dc = nChroma - cChroma;
                float dcSq = dot(dc, dc);

                // Fast rational bilateral weights (avoids expensive exp() on older/mid-range GPUs)
                float lumaEdgeW = 1.0 / (1.0 + dl * dl * invLumaSigmaSq);
                float chromaEdgeW = 1.0 / (1.0 + dl * dl * invLumaSigmaSq * 0.45 + dcSq * invChromaSigmaSq);

                float wl = spatialW * lumaEdgeW;
                float wc = spatialW * chromaEdgeW;

                sumLumaChroma += n * wl;
                sumW += wl;
                sumChroma += nChroma * wc;
                sumChromaW += wc;

                // Reuse the exact same edge-aware neighbor taps for zero-extra-fetch clarity
                sumLowPassLum += nLum * wl;
                sumLowPassW += wl;
            }

            vec3 applyFilmicToneCurve(vec3 rgb, float strength) {
                vec3 x = clamp(rgb, 0.0, 1.0);
                vec3 inv = vec3(1.0) - x;
                vec3 shadowLift = vec3(0.036) * inv * inv * inv;
                vec3 smoothS = x * x * (vec3(3.0) - 2.0 * x);
                vec3 sCurve = x + (smoothS - x) * 0.20;
                vec3 hiExcess = clamp((x - vec3(0.55)) / 0.45, 0.0, 1.0);
                vec3 rollOff = vec3(0.030) * hiExcess * hiExcess;
                vec3 curved = clamp(sCurve + shadowLift - rollOff, 0.0, 1.0);
                return mix(x, curved, strength);
            }

            vec3 sample3DLut(vec3 rgb, float size) {
                float maxIdx = size - 1.0;
                float rIdx = clamp(rgb.r, 0.0, 1.0) * maxIdx;
                float gIdx = clamp(rgb.g, 0.0, 1.0) * maxIdx;
                float bIdx = clamp(rgb.b, 0.0, 1.0) * maxIdx;

                float b0 = floor(bIdx);
                float b1 = min(b0 + 1.0, maxIdx);
                float fb = bIdx - b0;

                float g0 = floor(gIdx);
                float g1 = min(g0 + 1.0, maxIdx);
                float fg = gIdx - g0;

                float totalW = size * size;
                float u0 = (b0 * size + rIdx + 0.5) / totalW;
                float u1 = (b1 * size + rIdx + 0.5) / totalW;
                float v0 = (g0 + 0.5) / size;
                float v1 = (g1 + 0.5) / size;

                vec3 c00 = texture2D(uLutTex, vec2(u0, v0)).rgb;
                vec3 c01 = texture2D(uLutTex, vec2(u0, v1)).rgb;
                vec3 c10 = texture2D(uLutTex, vec2(u1, v0)).rgb;
                vec3 c11 = texture2D(uLutTex, vec2(u1, v1)).rgb;

                vec3 c0 = mix(c00, c01, fg);
                vec3 c1 = mix(c10, c11, fg);
                return mix(c0, c1, fb);
            }

            void main() {
                vec3 srcRgb = texture2D(uCameraTex, vTexCoord).rgb;
                vec3 baseRgb = srcRgb;

                // Stage 1: Lightweight 3x3 edge-preserving bilateral denoise + reused unsharp-mask clarity
                if (uDenoiseStrength > 0.01 || uClarityStrength > 0.01) {
                    float cLum = dot(srcRgb, vec3(0.2126, 0.7152, 0.0722));
                    vec3 cChroma = srcRgb - vec3(cLum);

                    float dStr = clamp(uDenoiseStrength, 0.0, 1.0);
                    float invLumaSigmaSq = mix(420.0, 110.0, dStr);
                    float invChromaSigmaSq = mix(240.0, 48.0, dStr);

                    vec3 sumLC = srcRgb;
                    float sumW = 1.0;
                    vec3 sumChroma = cChroma;
                    float sumChromaW = 1.0;
                    float sumLowPassLum = 0.0;
                    float sumLowPassW = 0.0;

                    vec2 dx = vec2(uTexelSize.x, 0.0);
                    vec2 dy = vec2(0.0, uTexelSize.y);

                    accumBilateralTap(vTexCoord - dx, cLum, cChroma, 1.0, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord + dx, cLum, cChroma, 1.0, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord - dy, cLum, cChroma, 1.0, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord + dy, cLum, cChroma, 1.0, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord - dx - dy, cLum, cChroma, 0.707, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord + dx - dy, cLum, cChroma, 0.707, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord - dx + dy, cLum, cChroma, 0.707, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);
                    accumBilateralTap(vTexCoord + dx + dy, cLum, cChroma, 0.707, invLumaSigmaSq, invChromaSigmaSq, sumLC, sumW, sumChroma, sumChromaW, sumLowPassLum, sumLowPassW);

                    if (dStr > 0.01) {
                        vec3 denoisedLumaRgb = sumLC / sumW;
                        float denoisedLum = dot(denoisedLumaRgb, vec3(0.2126, 0.7152, 0.0722));
                        vec3 denoisedChroma = sumChroma / sumChromaW;
                        // Smooth chroma noise slightly more strongly than luma to avoid smearing subject detail
                        float lumaBlend = dStr * 0.55;
                        float chromaBlend = clamp(dStr * 1.15, 0.0, 0.85);
                        float outLum = mix(cLum, denoisedLum, lumaBlend);
                        vec3 outChroma = mix(cChroma, denoisedChroma, chromaBlend);
                        baseRgb = clamp(vec3(outLum) + outChroma, 0.0, 1.0);
                    }

                    if (uClarityStrength > 0.01 && sumLowPassW > 0.001) {
                        float lowPassLum = sumLowPassLum / sumLowPassW;
                        float highPass = cLum - lowPassLum;
                        // Soft noise coring keeps flat low-light shadows clean
                        float coring = smoothstep(0.010, 0.045, abs(highPass));
                        float detail = clamp(highPass * coring, -0.05, 0.05) * (clamp(uClarityStrength, 0.0, 1.0) * 0.22);
                        baseRgb = clamp(baseRgb + vec3(detail), 0.0, 1.0);
                    }
                }

                // Stage 2: Software WB fallback (neutral 1.0 when hardware AWB is active), exposure, Log curve
                vec3 c = clamp(baseRgb * uWbScale + vec3(uExposure), 0.0, 1.0);

                if (uLogStrength > 0.001) {
                    float k = 1.0 + uLogStrength * 7.0;
                    float denom = log(1.0 + k);
                    vec3 lr = log(vec3(1.0) + k * c) / denom;
                    c = mix(c, lr, uLogStrength);
                }

                if (abs(uShadowLift) > 0.001 || abs(uHighlightRollOff) > 0.001) {
                    c = clamp(c * (1.0 - uShadowLift - uHighlightRollOff) + vec3(uShadowLift), 0.0, 1.0);
                }

                c.r = clamp(c.r + uWarmth * 0.35 + uTint * 0.15, 0.0, 1.0);
                c.g = clamp(c.g - uTint * 0.20, 0.0, 1.0);
                c.b = clamp(c.b - uWarmth * 0.35 + uTint * 0.15, 0.0, 1.0);

                c = clamp((c - vec3(0.5)) * uContrast + vec3(0.5), 0.0, 1.0);

                float lum = clamp(dot(c, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
                if (abs(uShadowTone) > 0.001) {
                    float w = 1.0 - lum;
                    c.r = clamp(c.r + uShadowTone * 0.25 * w, 0.0, 1.0);
                    c.b = clamp(c.b - uShadowTone * 0.25 * w, 0.0, 1.0);
                }
                if (abs(uHighlightTone) > 0.001) {
                    c.r = clamp(c.r + uHighlightTone * 0.25 * lum, 0.0, 1.0);
                    c.b = clamp(c.b - uHighlightTone * 0.25 * lum, 0.0, 1.0);
                }

                if (uIsMono > 0.5) {
                    c = vec3(lum);
                } else if (abs(uSaturation - 1.0) > 0.001) {
                    float l2 = dot(c, vec3(0.2126, 0.7152, 0.0722));
                    c = clamp(mix(vec3(l2), c, uSaturation), 0.0, 1.0);
                }

                if (uGlowAmount > 0.001 && lum > 0.55) {
                    float boost = (lum - 0.55) * uGlowAmount * 0.4;
                    c = clamp(c + vec3(boost), 0.0, 1.0);
                }

                // Stage 3: Natural GCam-style filmic tone curve (attenuated for Log profiles) before LUT
                float filmicEff = uFilmicStrength * (1.0 - clamp(uLogStrength, 0.0, 1.0));
                if (filmicEff > 0.001) {
                    c = applyFilmicToneCurve(c, filmicEff);
                }

                // Stage 4: 3D LUT lookup applied last so imported LUTs grade predictably
                if (uHasLut > 0.5 && uLutIntensity > 0.001) {
                    vec3 graded = sample3DLut(c, uLutSize);
                    c = mix(c, graded, uLutIntensity);
                }

                gl_FragColor = vec4(c, 1.0);
            }
        """

        private val QUAD_COORDS = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f
        )

        private val TEX_COORDS = floatArrayOf(
            0f, 0f,
            1f, 0f,
            0f, 1f,
            1f, 1f
        )
    }

    private var glThread: HandlerThread? = null
    private var glHandler: Handler? = null

    private var eglDisplay: EGLDisplay? = null
    private var eglContext: EGLContext? = null
    private var eglConfig: EGLConfig? = null
    private var previewEglSurface: EGLSurface? = null
    private var encoderEglSurface: EGLSurface? = null

    private var program = 0
    private var cameraTexId = 0
    private var lutTexId = 0
    private var cameraSurfaceTexture: SurfaceTexture? = null

    private var previewWidth = 1080
    private var previewHeight = 1440
    private var cameraBufferWidth = 1280
    private var cameraBufferHeight = 720
    private var encoderWidth = 1920
    private var encoderHeight = 1080
    private var isFrontFacing = false
    private var displayRotationDegrees = 0

    @Volatile
    private var currentParams = ColorPipelineParams()
    @Volatile
    private var pendingLutUpload: CubeLut3D? = null
    @Volatile
    private var hasUploadedLut = false
    @Volatile
    private var uploadedLutSize = 17f
    @Volatile
    private var denoiseStrength = 0.35f
    @Volatile
    private var clarityStrength = 0.22f
    @Volatile
    private var filmicStrength = 0.65f
    @Volatile
    private var wbScaleR = 1.0f
    @Volatile
    private var wbScaleG = 1.0f
    @Volatile
    private var wbScaleB = 1.0f
    @Volatile
    private var cameraTexelW = 1f / 1280f
    @Volatile
    private var cameraTexelH = 1f / 720f

    @Volatile
    private var isRecordingPaused = false
    @Volatile
    private var recordingStartOffsetNs = 0L
    @Volatile
    private var firstVideoFrameTsNs = 0L
    @Volatile
    private var lastFramePtsUs = -1L

    private val texMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val vertexBuffer: FloatBuffer = ByteBuffer.allocateDirect(QUAD_COORDS.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(QUAD_COORDS); position(0) }
    private val texCoordBuffer: FloatBuffer = ByteBuffer.allocateDirect(TEX_COORDS.size * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(TEX_COORDS); position(0) }

    // Uniform & attrib locations
    private var aPositionLoc = 0
    private var aTexCoordLoc = 0
    private var uTexMatrixLoc = 0
    private var uMvpMatrixLoc = 0
    private var uCameraTexLoc = 0
    private var uLutTexLoc = 0
    private var uSaturationLoc = 0
    private var uContrastLoc = 0
    private var uWarmthLoc = 0
    private var uTintLoc = 0
    private var uExposureLoc = 0
    private var uShadowToneLoc = 0
    private var uHighlightToneLoc = 0
    private var uLogStrengthLoc = 0
    private var uShadowLiftLoc = 0
    private var uHighlightRollOffLoc = 0
    private var uGlowAmountLoc = 0
    private var uIsMonoLoc = 0
    private var uHasLutLoc = 0
    private var uLutSizeLoc = 0
    private var uLutIntensityLoc = 0
    private var uTexelSizeLoc = 0
    private var uDenoiseStrengthLoc = 0
    private var uClarityStrengthLoc = 0
    private var uFilmicStrengthLoc = 0
    private var uWbScaleLoc = 0

    var onPreviewFrameStats: ((Long) -> Unit)? = null
    var onHistogramRgbaReady: ((ByteBuffer, Int, Int) -> Unit)? = null
    private var frameCount = 0L
    private var lastFpsCheckMs = 0L

    @Volatile
    private var histogramSamplingEnabled = false
    private var lastHistogramSampleMs = 0L
    private var histFboId = 0
    private var histTexId = 0
    private var histReadBuffer: ByteBuffer? = null

    fun setHistogramSamplingEnabled(enabled: Boolean) {
        histogramSamplingEnabled = enabled
        if (!enabled) {
            lastHistogramSampleMs = 0L
        }
    }

    fun start(
        outputSurfaceTexture: SurfaceTexture,
        viewWidth: Int,
        viewHeight: Int,
        bufferWidth: Int,
        bufferHeight: Int,
        onCameraSurfaceReady: (SurfaceTexture) -> Unit
    ) {
        stop()
        previewWidth = viewWidth.coerceAtLeast(1)
        previewHeight = viewHeight.coerceAtLeast(1)
        cameraBufferWidth = bufferWidth.coerceAtLeast(1)
        cameraBufferHeight = bufferHeight.coerceAtLeast(1)
        updateTexelSize(cameraBufferWidth, cameraBufferHeight)

        val thread = HandlerThread("LucumGLThread").apply { start() }
        glThread = thread
        val handler = Handler(thread.looper)
        glHandler = handler

        handler.post {
            try {
                initEgl(outputSurfaceTexture)
                initGlResources()
                val camTex = SurfaceTexture(cameraTexId).apply {
                    setDefaultBufferSize(cameraBufferWidth, cameraBufferHeight)
                    setOnFrameAvailableListener({ st ->
                        drawFrame(st)
                    }, handler)
                }
                cameraSurfaceTexture = camTex
                onCameraSurfaceReady(camTex)
            } catch (e: Exception) {
                Log.e(TAG, "GL renderer startup failed", e)
                cameraSurfaceTexture?.setOnFrameAvailableListener(null)
                cameraSurfaceTexture?.release()
                cameraSurfaceTexture = null
                runCatching { releaseGlResources() }
                runCatching { releaseEgl() }
            }
        }
    }

    fun updatePreviewSize(viewWidth: Int, viewHeight: Int) {
        glHandler?.post {
            previewWidth = viewWidth.coerceAtLeast(1)
            previewHeight = viewHeight.coerceAtLeast(1)
        }
    }

    fun updateCameraBufferSize(width: Int, height: Int, frontFacing: Boolean, rotationDeg: Int) {
        glHandler?.post {
            cameraBufferWidth = width.coerceAtLeast(1)
            cameraBufferHeight = height.coerceAtLeast(1)
            updateTexelSize(cameraBufferWidth, cameraBufferHeight)
            isFrontFacing = frontFacing
            displayRotationDegrees = rotationDeg
            cameraSurfaceTexture?.setDefaultBufferSize(cameraBufferWidth, cameraBufferHeight)
        }
    }

    private fun updateTexelSize(width: Int, height: Int) {
        cameraTexelW = (1f / width.coerceAtLeast(1)).coerceIn(1f / 2048f, 1f / 320f)
        cameraTexelH = (1f / height.coerceAtLeast(1)).coerceIn(1f / 2048f, 1f / 320f)
    }

    fun updateEnhancementSettings(settings: ImageEnhancementSettings) {
        denoiseStrength = settings.noiseReductionIntensity.coerceIn(0f, 1f)
        clarityStrength = (settings.sharpness * 0.55f + settings.detailEnhancement * 0.45f).coerceIn(0f, 1f)
        filmicStrength = 0.65f
    }

    fun updateSoftwareWbScale(red: Float, green: Float, blue: Float) {
        wbScaleR = red.takeIf { it.isFinite() && it > 0f } ?: 1.0f
        wbScaleG = green.takeIf { it.isFinite() && it > 0f } ?: 1.0f
        wbScaleB = blue.takeIf { it.isFinite() && it > 0f } ?: 1.0f
    }

    fun updateColorParams(params: ColorPipelineParams) {
        val prevLut = currentParams.lut
        currentParams = params
        if (params.lut !== prevLut) {
            pendingLutUpload = params.lut
            if (params.lut == null) {
                hasUploadedLut = false
            }
        }
    }

    fun attachEncoderSurface(surface: Surface, width: Int, height: Int) {
        val handler = glHandler ?: return
        val latch = CountDownLatch(1)
        handler.post {
            try {
                detachEncoderSurfaceInternal()
                val disp = eglDisplay
                val cfg = eglConfig
                if (disp != null && cfg != null) {
                    val attribs = intArrayOf(EGL14.EGL_NONE)
                    val surf = EGL14.eglCreateWindowSurface(disp, cfg, surface, attribs, 0)
                    if (surf != null && surf != EGL14.EGL_NO_SURFACE) {
                        encoderEglSurface = surf
                        encoderWidth = width.coerceAtLeast(1)
                        encoderHeight = height.coerceAtLeast(1)
                        isRecordingPaused = false
                        recordingStartOffsetNs = 0L
                        firstVideoFrameTsNs = 0L
                        lastFramePtsUs = -1L
                    } else {
                        encoderEglSurface = null
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to create encoder EGL surface", e)
                encoderEglSurface = null
            } finally {
                latch.countDown()
            }
        }
        latch.await(1500, TimeUnit.MILLISECONDS)
    }

    fun setRecordingPaused(paused: Boolean, totalPausedDurationNs: Long) {
        isRecordingPaused = paused
        recordingStartOffsetNs = totalPausedDurationNs.coerceAtLeast(0L)
    }

    fun detachEncoderSurface() {
        val handler = glHandler ?: return
        val latch = CountDownLatch(1)
        handler.post {
            detachEncoderSurfaceInternal()
            latch.countDown()
        }
        latch.await(1000, TimeUnit.MILLISECONDS)
    }

    private fun detachEncoderSurfaceInternal() {
        val disp = eglDisplay
        val encSurf = encoderEglSurface
        if (encSurf != null && encSurf != EGL14.EGL_NO_SURFACE && disp != null && disp != EGL14.EGL_NO_DISPLAY) {
            val prevSurf = previewEglSurface
            val ctx = eglContext
            if (prevSurf != null && prevSurf != EGL14.EGL_NO_SURFACE && ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglMakeCurrent(disp, prevSurf, prevSurf, ctx)
            }
            EGL14.eglDestroySurface(disp, encSurf)
            encoderEglSurface = null
        }
    }

    fun stop() {
        val thread = glThread ?: return
        val handler = glHandler
        glThread = null
        glHandler = null
        val isOnGlThread = Thread.currentThread() === thread
        if (isOnGlThread) {
            runCatching {
                cameraSurfaceTexture?.setOnFrameAvailableListener(null)
                cameraSurfaceTexture?.release()
                cameraSurfaceTexture = null
                detachEncoderSurfaceInternal()
                releaseGlResources()
                releaseEgl()
            }.onFailure { e -> Log.w(TAG, "Error stopping GL renderer on GL thread", e) }
            thread.quitSafely()
            return
        }
        val latch = CountDownLatch(1)
        val posted = handler?.post {
            try {
                cameraSurfaceTexture?.setOnFrameAvailableListener(null)
                cameraSurfaceTexture?.release()
                cameraSurfaceTexture = null
                detachEncoderSurfaceInternal()
                releaseGlResources()
                releaseEgl()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping GL renderer", e)
            } finally {
                latch.countDown()
            }
        } ?: false
        if (posted) {
            runCatching { latch.await(1500, TimeUnit.MILLISECONDS) }
        }
        thread.quitSafely()
        runCatching { thread.join(500) }
    }

    private fun initEgl(outputSurfaceTexture: SurfaceTexture) {
        val disp = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        check(disp != null && disp != EGL14.EGL_NO_DISPLAY) { "eglGetDisplay failed" }
        val version = IntArray(2)
        check(EGL14.eglInitialize(disp, version, 0, version, 1)) { "eglInitialize failed" }
        eglDisplay = disp

        val configAttribsRecordable = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            0x3142, 1, // EGL_RECORDABLE_ANDROID
            EGL14.EGL_NONE
        )
        val configAttribsFallback = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )

        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        val okRecordable = EGL14.eglChooseConfig(disp, configAttribsRecordable, 0, configs, 0, 1, numConfigs, 0)
        if (!okRecordable || numConfigs[0] <= 0 || configs[0] == null) {
            val okFallback = EGL14.eglChooseConfig(disp, configAttribsFallback, 0, configs, 0, 1, numConfigs, 0)
            check(okFallback && numConfigs[0] > 0 && configs[0] != null) { "eglChooseConfig failed" }
        }
        val chosenConfig = configs[0]!!
        eglConfig = chosenConfig

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val ctx = EGL14.eglCreateContext(disp, chosenConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        check(ctx != null && ctx != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
        eglContext = ctx

        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        val prevSurf = EGL14.eglCreateWindowSurface(disp, chosenConfig, outputSurfaceTexture, surfAttribs, 0)
        check(prevSurf != null && prevSurf != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
        previewEglSurface = prevSurf
        check(EGL14.eglMakeCurrent(disp, prevSurf, prevSurf, ctx)) { "eglMakeCurrent failed" }
    }

    private fun initGlResources() {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vShader == 0 || fShader == 0) {
            if (vShader != 0) GLES20.glDeleteShader(vShader)
            if (fShader != 0) GLES20.glDeleteShader(fShader)
            Log.e(TAG, "Skipping program link due to shader compile failure")
            program = 0
            return
        }
        val linkedProgram = GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, vShader)
            GLES20.glAttachShader(it, fShader)
            GLES20.glLinkProgram(it)
        }
        GLES20.glDeleteShader(vShader)
        GLES20.glDeleteShader(fShader)

        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(linkedProgram, GLES20.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            Log.e(TAG, "Program link failed: ${GLES20.glGetProgramInfoLog(linkedProgram)}")
            GLES20.glDeleteProgram(linkedProgram)
            program = 0
            return
        }
        program = linkedProgram

        aPositionLoc = GLES20.glGetAttribLocation(program, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        uMvpMatrixLoc = GLES20.glGetUniformLocation(program, "uMvpMatrix")
        uCameraTexLoc = GLES20.glGetUniformLocation(program, "uCameraTex")
        uLutTexLoc = GLES20.glGetUniformLocation(program, "uLutTex")
        uSaturationLoc = GLES20.glGetUniformLocation(program, "uSaturation")
        uContrastLoc = GLES20.glGetUniformLocation(program, "uContrast")
        uWarmthLoc = GLES20.glGetUniformLocation(program, "uWarmth")
        uTintLoc = GLES20.glGetUniformLocation(program, "uTint")
        uExposureLoc = GLES20.glGetUniformLocation(program, "uExposure")
        uShadowToneLoc = GLES20.glGetUniformLocation(program, "uShadowTone")
        uHighlightToneLoc = GLES20.glGetUniformLocation(program, "uHighlightTone")
        uLogStrengthLoc = GLES20.glGetUniformLocation(program, "uLogStrength")
        uShadowLiftLoc = GLES20.glGetUniformLocation(program, "uShadowLift")
        uHighlightRollOffLoc = GLES20.glGetUniformLocation(program, "uHighlightRollOff")
        uGlowAmountLoc = GLES20.glGetUniformLocation(program, "uGlowAmount")
        uIsMonoLoc = GLES20.glGetUniformLocation(program, "uIsMono")
        uHasLutLoc = GLES20.glGetUniformLocation(program, "uHasLut")
        uLutSizeLoc = GLES20.glGetUniformLocation(program, "uLutSize")
        uLutIntensityLoc = GLES20.glGetUniformLocation(program, "uLutIntensity")
        uTexelSizeLoc = GLES20.glGetUniformLocation(program, "uTexelSize")
        uDenoiseStrengthLoc = GLES20.glGetUniformLocation(program, "uDenoiseStrength")
        uClarityStrengthLoc = GLES20.glGetUniformLocation(program, "uClarityStrength")
        uFilmicStrengthLoc = GLES20.glGetUniformLocation(program, "uFilmicStrength")
        uWbScaleLoc = GLES20.glGetUniformLocation(program, "uWbScale")

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        cameraTexId = textures[0]
        lutTexId = textures[1]

        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        // Schedule active LUT re-upload after EGLContext recreation on resume
        hasUploadedLut = false
        currentParams.lut?.let { activeLut ->
            pendingLutUpload = activeLut
        }
    }

    private fun drawFrame(st: SurfaceTexture) {
        val disp = eglDisplay
        val prevSurf = previewEglSurface
        val ctx = eglContext
        if (
            disp == null || disp == EGL14.EGL_NO_DISPLAY ||
            prevSurf == null || prevSurf == EGL14.EGL_NO_SURFACE ||
            ctx == null || ctx == EGL14.EGL_NO_CONTEXT
        ) return

        if (!EGL14.eglMakeCurrent(disp, prevSurf, prevSurf, ctx)) {
            return
        }
        try {
            st.updateTexImage()
        } catch (_: Exception) {
            return
        }
        st.getTransformMatrix(texMatrix)

        pendingLutUpload?.let { lut ->
            uploadLutTexture(lut)
            pendingLutUpload = null
        }

        // Draw to live preview TextureView
        GLES20.glViewport(0, 0, previewWidth, previewHeight)
        computePreviewMvpMatrix(previewWidth, previewHeight, isEncoder = false)
        renderQuad()
        EGL14.eglSwapBuffers(disp, prevSurf)

        val nowMs = System.currentTimeMillis()
        if (histogramSamplingEnabled && onHistogramRgbaReady != null &&
            nowMs - lastHistogramSampleMs >= LuminanceHistogramEngine.TARGET_INTERVAL_MS
        ) {
            lastHistogramSampleMs = nowMs
            sampleHistogramOffscreen()
        }

        // Draw to video encoder input surface if active and not paused
        val encSurf = encoderEglSurface
        if (encSurf != null && encSurf != EGL14.EGL_NO_SURFACE && !isRecordingPaused) {
            val rawTs = st.timestamp
            val candidateTs = if (rawTs > 0L) rawTs else System.nanoTime()
            if (firstVideoFrameTsNs == 0L) {
                firstVideoFrameTsNs = candidateTs
            }
            val adjustedTs = (candidateTs - recordingStartOffsetNs).coerceAtLeast(firstVideoFrameTsNs)
            val ptsUs = VideoPlaybackGuard.monotonicPresentationTimeUs(
                frameTimestampNanos = adjustedTs,
                firstFrameTimestampNanos = firstVideoFrameTsNs,
                lastAcceptedPtsUs = lastFramePtsUs
            )
            lastFramePtsUs = ptsUs
            val ptsNs = ptsUs * 1_000L
            if (EGL14.eglMakeCurrent(disp, encSurf, encSurf, ctx)) {
                GLES20.glViewport(0, 0, encoderWidth, encoderHeight)
                computePreviewMvpMatrix(encoderWidth, encoderHeight, isEncoder = true)
                renderQuad()
                runCatching { EGLExt.eglPresentationTimeANDROID(disp, encSurf, ptsNs) }
                    .onFailure { Log.w(TAG, "eglPresentationTimeANDROID unsupported/failed", it) }
                EGL14.eglSwapBuffers(disp, encSurf)
                EGL14.eglMakeCurrent(disp, prevSurf, prevSurf, ctx)
            }
        }

        frameCount++
        if (nowMs - lastFpsCheckMs >= 1000L) {
            onPreviewFrameStats?.invoke(frameCount)
            frameCount = 0L
            lastFpsCheckMs = nowMs
        }
    }

    private fun ensureHistogramFbo(): Boolean {
        if (histFboId != 0 && histTexId != 0 && histReadBuffer != null) return true
        return try {
            val fbos = IntArray(1)
            GLES20.glGenFramebuffers(1, fbos, 0)
            val texs = IntArray(1)
            GLES20.glGenTextures(1, texs, 0)
            val fbo = fbos[0]
            val tex = texs[0]
            if (fbo == 0 || tex == 0) {
                if (fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                if (tex != 0) GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
                return false
            }

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(
                GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                HIST_FBO_WIDTH, HIST_FBO_HEIGHT, 0,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
            )

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,
                tex,
                0
            )
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
                GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
                return false
            }

            histFboId = fbo
            histTexId = tex
            histReadBuffer = ByteBuffer.allocateDirect(HIST_FBO_WIDTH * HIST_FBO_HEIGHT * 4)
                .order(ByteOrder.nativeOrder())
            true
        } catch (e: Exception) {
            Log.w(TAG, "Histogram FBO init failed; skipping GL histogram sampling", e)
            releaseHistogramResources()
            false
        }
    }

    private fun sampleHistogramOffscreen() {
        val callback = onHistogramRgbaReady ?: return
        if (program == 0 || !ensureHistogramFbo()) return
        val readBuf = histReadBuffer ?: return
        try {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, histFboId)
            GLES20.glViewport(0, 0, HIST_FBO_WIDTH, HIST_FBO_HEIGHT)
            computePreviewMvpMatrix(HIST_FBO_WIDTH, HIST_FBO_HEIGHT, isEncoder = false)
            renderQuad()
            readBuf.position(0)
            GLES20.glReadPixels(
                0, 0, HIST_FBO_WIDTH, HIST_FBO_HEIGHT,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readBuf
            )
            readBuf.position(0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            callback(readBuf, HIST_FBO_WIDTH, HIST_FBO_HEIGHT)
        } catch (e: Exception) {
            runCatching { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0) }
            Log.w(TAG, "Offscreen histogram sampling skipped", e)
        }
    }

    private fun releaseHistogramResources() {
        if (histFboId != 0) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(histFboId), 0)
            histFboId = 0
        }
        if (histTexId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(histTexId), 0)
            histTexId = 0
        }
        histReadBuffer = null
        lastHistogramSampleMs = 0L
    }

    private fun computePreviewMvpMatrix(targetW: Int, targetH: Int, isEncoder: Boolean) {
        Matrix.setIdentityM(mvpMatrix, 0)
        // Camera2 SurfaceTexture delivers rotated buffer dimensions in portrait; match aspect via center-crop
        val bufPortrait = targetH >= targetW
        val camAspect = if (bufPortrait) {
            cameraBufferHeight.toFloat() / cameraBufferWidth.toFloat()
        } else {
            cameraBufferWidth.toFloat() / cameraBufferHeight.toFloat()
        }
        val viewAspect = targetW.toFloat() / targetH.toFloat()
        val scaleX = if (camAspect > viewAspect) camAspect / viewAspect else 1f
        val scaleY = if (camAspect < viewAspect) viewAspect / camAspect else 1f
        val mirrorX = if (isFrontFacing && isEncoder) -1f else 1f
        Matrix.scaleM(mvpMatrix, 0, scaleX * mirrorX, scaleY, 1f)
    }

    private fun renderQuad() {
        if (program == 0) return
        val params = currentParams
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(program)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexId)
        GLES20.glUniform1i(uCameraTexLoc, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glUniform1i(uLutTexLoc, 1)

        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniformMatrix4fv(uMvpMatrixLoc, 1, false, mvpMatrix, 0)

        GLES20.glUniform1f(uSaturationLoc, params.saturation)
        GLES20.glUniform1f(uContrastLoc, params.contrast)
        GLES20.glUniform1f(uWarmthLoc, params.warmth)
        GLES20.glUniform1f(uTintLoc, params.tint)
        GLES20.glUniform1f(uExposureLoc, params.exposureOffset)
        GLES20.glUniform1f(uShadowToneLoc, params.shadowTone)
        GLES20.glUniform1f(uHighlightToneLoc, params.highlightTone)
        GLES20.glUniform1f(uLogStrengthLoc, params.logStrength)
        GLES20.glUniform1f(uShadowLiftLoc, params.shadowLift)
        GLES20.glUniform1f(uHighlightRollOffLoc, params.highlightRollOff)
        GLES20.glUniform1f(uGlowAmountLoc, params.glowAmount)
        GLES20.glUniform1f(uIsMonoLoc, if (params.isMonochrome) 1f else 0f)
        GLES20.glUniform1f(uHasLutLoc, if (hasUploadedLut && params.lut != null) 1f else 0f)
        GLES20.glUniform1f(uLutSizeLoc, uploadedLutSize)
        GLES20.glUniform1f(uLutIntensityLoc, params.lutIntensity)
        GLES20.glUniform2f(uTexelSizeLoc, cameraTexelW, cameraTexelH)
        GLES20.glUniform1f(uDenoiseStrengthLoc, denoiseStrength)
        GLES20.glUniform1f(uClarityStrengthLoc, clarityStrength)
        GLES20.glUniform1f(uFilmicStrengthLoc, filmicStrength)
        GLES20.glUniform3f(uWbScaleLoc, wbScaleR, wbScaleG, wbScaleB)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aPositionLoc)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 0, vertexBuffer)

        texCoordBuffer.position(0)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 0, texCoordBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionLoc)
        GLES20.glDisableVertexAttribArray(aTexCoordLoc)
    }

    private fun uploadLutTexture(lut: CubeLut3D) {
        val buf = LutParser.packTo2DTiledRgba(lut)
        val w = lut.size * lut.size
        val h = lut.size
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, lutTexId)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf
        )
        uploadedLutSize = lut.size.toFloat()
        hasUploadedLut = true
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            Log.e(TAG, "Shader compilation failed: ${GLES20.glGetShaderInfoLog(shader)}")
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun releaseGlResources() {
        releaseHistogramResources()
        val validTextures = intArrayOf(cameraTexId, lutTexId).filter { it != 0 }.toIntArray()
        if (validTextures.isNotEmpty()) {
            GLES20.glDeleteTextures(validTextures.size, validTextures, 0)
        }
        cameraTexId = 0
        lutTexId = 0
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        hasUploadedLut = false
    }

    private fun releaseEgl() {
        val disp = eglDisplay
        if (disp != null && disp != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(disp, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            val encSurf = encoderEglSurface
            if (encSurf != null && encSurf != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(disp, encSurf) }
                encoderEglSurface = null
            }
            val prevSurf = previewEglSurface
            if (prevSurf != null && prevSurf != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(disp, prevSurf) }
                previewEglSurface = null
            }
            val ctx = eglContext
            if (ctx != null && ctx != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(disp, ctx) }
                eglContext = null
            }
            runCatching { EGL14.eglReleaseThread() }
            eglDisplay = null
        }
    }
}
