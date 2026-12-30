package com.example.camera

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import androidx.annotation.RequiresApi
import com.example.domain.model.CubeLut3D
import java.util.WeakHashMap

/**
 * Applies real-time Color, Filter, Video 3D LUT grading and subtle focus-locked Portrait bokeh
 * onto CameraX PreviewView without spawning extra custom EGL14 contexts during standard preview.
 */
object PreviewColorEffectHelper {

    private data class AppliedEffectKey(
        val params: ColorPipelineParams,
        val portraitActive: Boolean,
        val maskRef: Bitmap?,
        val blurStrength: Float,
        val width: Int,
        val height: Int
    )

    private val appliedStateCache = WeakHashMap<View, AppliedEffectKey>()

    private const val AGSL_BASE = """
        uniform shader uContent;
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

        half4 main(float2 fragCoord) {
            half4 src = uContent.eval(fragCoord);
            float3 c = clamp(float3(src.rgb) + float3(uExposure), 0.0, 1.0);

            if (uLogStrength > 0.001) {
                float k = 1.0 + uLogStrength * 7.0;
                float denom = log(1.0 + k);
                float3 lr = log(float3(1.0) + k * c) / denom;
                c = mix(c, lr, uLogStrength);
            }

            if (abs(uShadowLift) > 0.001 || abs(uHighlightRollOff) > 0.001) {
                c = clamp(c * (1.0 - uShadowLift - uHighlightRollOff) + float3(uShadowLift), 0.0, 1.0);
            }

            c.r = clamp(c.r + uWarmth * 0.35 + uTint * 0.15, 0.0, 1.0);
            c.g = clamp(c.g - uTint * 0.20, 0.0, 1.0);
            c.b = clamp(c.b - uWarmth * 0.35 + uTint * 0.15, 0.0, 1.0);

            c = clamp((c - float3(0.5)) * uContrast + float3(0.5), 0.0, 1.0);

            float lum = clamp(dot(c, float3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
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
                c = float3(lum);
            } else if (abs(uSaturation - 1.0) > 0.001) {
                float l2 = dot(c, float3(0.2126, 0.7152, 0.0722));
                c = clamp(mix(float3(l2), c, uSaturation), 0.0, 1.0);
            }

            if (uGlowAmount > 0.001 && lum > 0.55) {
                float boost = (lum - 0.55) * uGlowAmount * 0.4;
                c = clamp(c + float3(boost), 0.0, 1.0);
            }

            return half4(half3(c), src.a);
        }
    """

    private const val AGSL_WITH_LUT = """
        uniform shader uContent;
        uniform shader uLutTex;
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
        uniform float uLutSize;
        uniform float uLutIntensity;

        float3 sample3DLut(float3 rgb, float size) {
            float maxIdx = size - 1.0;
            float rPx = clamp(rgb.r, 0.0, 1.0) * maxIdx + 0.5;
            float gPx = clamp(rgb.g, 0.0, 1.0) * maxIdx + 0.5;
            float bIdx = clamp(rgb.b, 0.0, 1.0) * maxIdx;

            float b0 = floor(bIdx);
            float b1 = min(b0 + 1.0, maxIdx);
            float fb = bIdx - b0;

            float x0 = b0 * size + rPx;
            float x1 = b1 * size + rPx;

            float3 c0 = float3(uLutTex.eval(float2(x0, gPx)).rgb);
            float3 c1 = float3(uLutTex.eval(float2(x1, gPx)).rgb);
            return mix(c0, c1, fb);
        }

        half4 main(float2 fragCoord) {
            half4 src = uContent.eval(fragCoord);
            float3 c = clamp(float3(src.rgb) + float3(uExposure), 0.0, 1.0);

            if (uLogStrength > 0.001) {
                float k = 1.0 + uLogStrength * 7.0;
                float denom = log(1.0 + k);
                float3 lr = log(float3(1.0) + k * c) / denom;
                c = mix(c, lr, uLogStrength);
            }

            if (abs(uShadowLift) > 0.001 || abs(uHighlightRollOff) > 0.001) {
                c = clamp(c * (1.0 - uShadowLift - uHighlightRollOff) + float3(uShadowLift), 0.0, 1.0);
            }

            c.r = clamp(c.r + uWarmth * 0.35 + uTint * 0.15, 0.0, 1.0);
            c.g = clamp(c.g - uTint * 0.20, 0.0, 1.0);
            c.b = clamp(c.b - uWarmth * 0.35 + uTint * 0.15, 0.0, 1.0);

            c = clamp((c - float3(0.5)) * uContrast + float3(0.5), 0.0, 1.0);

            float lum = clamp(dot(c, float3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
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
                c = float3(lum);
            } else if (abs(uSaturation - 1.0) > 0.001) {
                float l2 = dot(c, float3(0.2126, 0.7152, 0.0722));
                c = clamp(mix(float3(l2), c, uSaturation), 0.0, 1.0);
            }

            if (uGlowAmount > 0.001 && lum > 0.55) {
                float boost = (lum - 0.55) * uGlowAmount * 0.4;
                c = clamp(c + float3(boost), 0.0, 1.0);
            }

            if (uLutIntensity > 0.001) {
                float3 graded = sample3DLut(c, uLutSize);
                c = mix(c, graded, uLutIntensity);
            }

            return half4(half3(c), src.a);
        }
    """

    private const val AGSL_PORTRAIT_BLUR = """
        uniform shader uContent;
        uniform shader uMaskTex;
        uniform float2 uViewSize;
        uniform float2 uMaskSize;
        uniform float uBlurRadius;

        float sampleSubjectMask(float2 px) {
            float2 uv = px / max(uViewSize, float2(1.0));
            float viewAspect = uViewSize.x / max(uViewSize.y, 1.0);
            float maskAspect = uMaskSize.x / max(uMaskSize.y, 1.0);
            float2 mUv = uv;
            if (viewAspect > maskAspect) {
                float scale = maskAspect / viewAspect;
                mUv.y = (uv.y - 0.5) * scale + 0.5;
            } else {
                float scale = viewAspect / maskAspect;
                mUv.x = (uv.x - 0.5) * scale + 0.5;
            }
            float2 mCoord = clamp(mUv, 0.0, 1.0) * uMaskSize;
            return float(uMaskTex.eval(mCoord).a);
        }

        half4 main(float2 fragCoord) {
            half4 sharp = uContent.eval(fragCoord);
            if (uBlurRadius <= 0.25) {
                return sharp;
            }

            float maskConf = sampleSubjectMask(fragCoord);
            float subjectAlpha = smoothstep(0.34, 0.80, maskConf);
            if (subjectAlpha >= 0.94) {
                return sharp;
            }

            float rad = uBlurRadius * (1.0 - subjectAlpha);
            float3 acc = float3(sharp.rgb) * 0.35;
            float wSum = 0.35;

            // Inner 6-tap optical ring
            float r1 = rad * 0.55;
            float2 offsets1[6];
            offsets1[0] = float2( 1.000,  0.000);
            offsets1[1] = float2( 0.500,  0.866);
            offsets1[2] = float2(-0.500,  0.866);
            offsets1[3] = float2(-1.000,  0.000);
            offsets1[4] = float2(-0.500, -0.866);
            offsets1[5] = float2( 0.500, -0.866);

            // Outer 6-tap optical ring (30 deg phase offset)
            float2 offsets2[6];
            offsets2[0] = float2( 0.866,  0.500);
            offsets2[1] = float2( 0.000,  1.000);
            offsets2[2] = float2(-0.866,  0.500);
            offsets2[3] = float2(-0.866, -0.500);
            offsets2[4] = float2( 0.000, -1.000);
            offsets2[5] = float2( 0.866, -0.500);

            for (int i = 0; i < 6; i++) {
                float2 p1 = clamp(fragCoord + offsets1[i] * r1, float2(0.0), uViewSize - float2(1.0));
                float n1 = sampleSubjectMask(p1);
                float bgW1 = 1.0 - smoothstep(0.55, 0.88, n1) * 0.88;
                acc += float3(uContent.eval(p1).rgb) * bgW1;
                wSum += bgW1;

                float2 p2 = clamp(fragCoord + offsets2[i] * rad, float2(0.0), uViewSize - float2(1.0));
                float n2 = sampleSubjectMask(p2);
                float bgW2 = 1.0 - smoothstep(0.55, 0.88, n2) * 0.88;
                acc += float3(uContent.eval(p2).rgb) * (bgW2 * 0.85);
                wSum += bgW2 * 0.85;
            }

            float3 blurred = acc / max(wSum, 0.001);
            float3 finalRgb = mix(blurred, float3(sharp.rgb), subjectAlpha);
            return half4(half3(finalRgb), sharp.a);
        }
    """

    private var cachedLutRef: CubeLut3D? = null
    private var cachedLutBitmap: Bitmap? = null
    private var cachedLutShader: BitmapShader? = null

    private var cachedMaskRef: Bitmap? = null
    private var cachedMaskShader: BitmapShader? = null

    fun applyToPreviewView(
        previewView: View,
        params: ColorPipelineParams,
        portraitState: PortraitBlurLiveState = PortraitBlurLiveState(),
        portraitBlurStrength: Float = 0.55f
    ) {
        val portraitActive = portraitState.isBlurActive &&
            portraitState.maskBitmap != null &&
            portraitBlurStrength > 0.05f

        val newKey = AppliedEffectKey(
            params = params,
            portraitActive = portraitActive,
            maskRef = if (portraitActive) portraitState.maskBitmap else null,
            blurStrength = if (portraitActive) portraitBlurStrength else 0f,
            width = if (portraitActive) previewView.width else 0,
            height = if (portraitActive) previewView.height else 0
        )
        val previousKey = appliedStateCache[previewView]
        if (previousKey == newKey) {
            return
        }

        if (params.isIdentity && !portraitActive) {
            if (previousKey != null && (!previousKey.params.isIdentity || previousKey.portraitActive)) {
                clearEffects(previewView)
            }
            appliedStateCache[previewView] = newKey
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val appliedRuntime = tryApplyRuntimeShaders(
                previewView = previewView,
                params = params,
                portraitMask = if (portraitActive) portraitState.maskBitmap else null,
                portraitBlurStrength = portraitBlurStrength
            )
            if (appliedRuntime) {
                findChildTextureView(previewView)?.setLayerPaint(null)
                appliedStateCache[previewView] = newKey
                return
            }
        }

        if (params.isIdentity) {
            if (previousKey != null && (!previousKey.params.isIdentity || previousKey.portraitActive)) {
                clearEffects(previewView)
            }
            appliedStateCache[previewView] = newKey
            return
        }

        // Fallback for API 24-32 or environments without RuntimeShader support (color grading only; avoids preview lag)
        val cm = ColorMath.buildPreviewColorMatrix(params)
        val filter = ColorMatrixColorFilter(cm)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                previewView.setRenderEffect(RenderEffect.createColorFilterEffect(filter))
                findChildTextureView(previewView)?.setLayerPaint(null)
                appliedStateCache[previewView] = newKey
                return
            } catch (_: Throwable) {
                // Continue to TextureView layer paint fallback
            }
        }

        val textureView = findChildTextureView(previewView)
        if (textureView != null) {
            val paint = Paint().apply { colorFilter = filter }
            textureView.setLayerPaint(paint)
            appliedStateCache[previewView] = newKey
        }
    }

    private fun clearEffects(previewView: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                previewView.setRenderEffect(null)
            } catch (_: Throwable) {
            }
        }
        findChildTextureView(previewView)?.setLayerPaint(null)
        cachedMaskRef = null
        cachedMaskShader = null
    }

    /**
     * Releases cached RuntimeShader/BitmapShader instances and View state entries when the camera
     * is backgrounded or torn down. Owned LUT bitmap is recycled after detaching its shader.
     */
    fun clearCaches() {
        appliedStateCache.clear()
        cachedLutShader = null
        cachedLutRef = null
        cachedLutBitmap?.let { bmp ->
            if (!bmp.isRecycled) runCatching { bmp.recycle() }
        }
        cachedLutBitmap = null
        cachedMaskShader = null
        cachedMaskRef = null
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun tryApplyRuntimeShaders(
        previewView: View,
        params: ColorPipelineParams,
        portraitMask: Bitmap?,
        portraitBlurStrength: Float
    ): Boolean {
        return try {
            val colorEffect: RenderEffect? = if (!params.isIdentity) {
                buildColorRenderEffect(params)
            } else null

            val portraitEffect: RenderEffect? = if (portraitMask != null && !portraitMask.isRecycled && previewView.width > 0 && previewView.height > 0) {
                buildPortraitBlurEffect(previewView, portraitMask, portraitBlurStrength)
            } else null

            val combined: RenderEffect? = when {
                colorEffect != null && portraitEffect != null ->
                    RenderEffect.createChainEffect(colorEffect, portraitEffect)
                portraitEffect != null -> portraitEffect
                colorEffect != null -> colorEffect
                else -> null
            }
            previewView.setRenderEffect(combined)
            true
        } catch (_: Throwable) {
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildColorRenderEffect(params: ColorPipelineParams): RenderEffect {
        val lut = params.lut
        val useLut = lut != null && params.lutIntensity > 0.001f
        val shader = RuntimeShader(if (useLut) AGSL_WITH_LUT else AGSL_BASE)

        shader.setFloatUniform("uSaturation", params.saturation)
        shader.setFloatUniform("uContrast", params.contrast)
        shader.setFloatUniform("uWarmth", params.warmth)
        shader.setFloatUniform("uTint", params.tint)
        shader.setFloatUniform("uExposure", params.exposureOffset)
        shader.setFloatUniform("uShadowTone", params.shadowTone)
        shader.setFloatUniform("uHighlightTone", params.highlightTone)
        shader.setFloatUniform("uLogStrength", params.logStrength)
        shader.setFloatUniform("uShadowLift", params.shadowLift)
        shader.setFloatUniform("uHighlightRollOff", params.highlightRollOff)
        shader.setFloatUniform("uGlowAmount", params.glowAmount)
        shader.setFloatUniform("uIsMono", if (params.isMonochrome) 1.0f else 0.0f)

        if (useLut && lut != null) {
            val lutShader = getOrCreateLutShader(lut)
            shader.setInputShader("uLutTex", lutShader)
            shader.setFloatUniform("uLutSize", lut.size.toFloat())
            shader.setFloatUniform("uLutIntensity", params.lutIntensity.coerceIn(0f, 1f))
        }

        return RenderEffect.createRuntimeShaderEffect(shader, "uContent")
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun buildPortraitBlurEffect(
        previewView: View,
        maskBmp: Bitmap,
        blurStrength: Float
    ): RenderEffect {
        val maskShader = getOrCreateMaskShader(maskBmp)
        val shader = RuntimeShader(AGSL_PORTRAIT_BLUR)
        shader.setInputShader("uMaskTex", maskShader)
        shader.setFloatUniform(
            "uViewSize",
            previewView.width.coerceAtLeast(1).toFloat(),
            previewView.height.coerceAtLeast(1).toFloat()
        )
        shader.setFloatUniform(
            "uMaskSize",
            maskBmp.width.coerceAtLeast(1).toFloat(),
            maskBmp.height.coerceAtLeast(1).toFloat()
        )
        // Subtle, low-intensity optical background blur
        val radiusPx = 1.8f + blurStrength.coerceIn(0f, 1f) * 3.2f
        shader.setFloatUniform("uBlurRadius", radiusPx)
        return RenderEffect.createRuntimeShaderEffect(shader, "uContent")
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun getOrCreateLutShader(lut: CubeLut3D): BitmapShader {
        val existing = cachedLutShader
        if (existing != null && cachedLutRef === lut) {
            return existing
        }
        val rgbaBuffer = LutParser.packTo2DTiledRgba(lut)
        val bmp = Bitmap.createBitmap(lut.size * lut.size, lut.size, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(rgbaBuffer)
        val bs = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        }
        cachedLutRef = lut
        cachedLutBitmap = bmp
        cachedLutShader = bs
        return bs
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun getOrCreateMaskShader(maskBmp: Bitmap): BitmapShader {
        val existing = cachedMaskShader
        if (existing != null && cachedMaskRef === maskBmp) {
            return existing
        }
        val bs = BitmapShader(maskBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        }
        cachedMaskRef = maskBmp
        cachedMaskShader = bs
        return bs
    }

    private fun findChildTextureView(view: View): TextureView? {
        if (view is TextureView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findChildTextureView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
