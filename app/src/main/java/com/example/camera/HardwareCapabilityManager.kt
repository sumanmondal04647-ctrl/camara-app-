package com.example.camera

import android.content.Context
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.example.domain.model.CameraMode
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cached hardware-level CameraX Extension support flags for a single camera facing direction.
 */
data class CameraExtensionSupport(
    val hdr: Boolean = false,
    val night: Boolean = false,
    val bokeh: Boolean = false,
    val auto: Boolean = false
) {
    fun supports(extensionMode: Int): Boolean = when (extensionMode) {
        ExtensionMode.HDR -> hdr
        ExtensionMode.NIGHT -> night
        ExtensionMode.BOKEH -> bokeh
        ExtensionMode.AUTO -> auto
        ExtensionMode.NONE -> true
        else -> false
    }
}

/**
 * Lightweight, session-cached helper that queries CameraX Extensions API availability
 * (HDR, NIGHT, BOKEH, AUTO) once per session for both back and front cameras, and safely
 * resolves extension-enabled CameraSelectors with seamless fallback to standard CameraX.
 */
class HardwareCapabilityManager(private val context: Context) {

    companion object {
        private const val TAG = "LucumHwCaps"

        /**
         * Pure deterministic mapping from [CameraMode] and cached hardware support to the
         * preferred CameraX [ExtensionMode]. Keeps Video, Slow-Mo, Pro, Astro, and Panorama
         * on standard / Camera2 pipelines.
         */
        fun resolveDesiredExtensionMode(
            cameraMode: CameraMode,
            useHdrWhenSupported: Boolean,
            support: CameraExtensionSupport
        ): Int = when (cameraMode) {
            CameraMode.PORTRAIT -> if (support.bokeh) ExtensionMode.BOKEH else ExtensionMode.NONE
            CameraMode.NIGHT -> if (support.night) ExtensionMode.NIGHT else ExtensionMode.NONE
            CameraMode.PHOTO -> when {
                useHdrWhenSupported && support.hdr -> ExtensionMode.HDR
                support.auto -> ExtensionMode.AUTO
                else -> ExtensionMode.NONE
            }
            CameraMode.VIDEO,
            CameraMode.SLOW_MOTION,
            CameraMode.PRO,
            CameraMode.ASTRO,
            CameraMode.PANORAMA -> ExtensionMode.NONE
        }
    }

    @Volatile
    private var extensionsManager: ExtensionsManager? = null

    @Volatile
    private var cachedBackSupport: CameraExtensionSupport? = null

    @Volatile
    private var cachedFrontSupport: CameraExtensionSupport? = null

    private val detectionStarted = AtomicBoolean(false)
    private val initialized = AtomicBoolean(false)
    private val pendingCallbacks = CopyOnWriteArrayList<() -> Unit>()

    fun isInitialized(): Boolean = initialized.get()

    /**
     * Triggers one-time async detection of CameraX Extensions support for both back and front
     * cameras. Subsequent calls return immediately using the cached session results.
     */
    fun ensureDetectedAsync(
        cameraProvider: ProcessCameraProvider,
        onReady: () -> Unit = {}
    ) {
        if (initialized.get()) {
            onReady()
            return
        }
        pendingCallbacks.add(onReady)
        if (!detectionStarted.compareAndSet(false, true)) {
            return
        }

        try {
            val future = ExtensionsManager.getInstanceAsync(context, cameraProvider)
            future.addListener(
                {
                    try {
                        val manager = future.get()
                        extensionsManager = manager
                        cachedBackSupport = querySupportForSelector(manager, CameraSelector.DEFAULT_BACK_CAMERA)
                        cachedFrontSupport = querySupportForSelector(manager, CameraSelector.DEFAULT_FRONT_CAMERA)
                        Log.i(
                            TAG,
                            "Extensions detected — back=$cachedBackSupport, front=$cachedFrontSupport"
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "CameraX Extensions unavailable on this device; using standard pipeline", t)
                        extensionsManager = null
                        cachedBackSupport = CameraExtensionSupport()
                        cachedFrontSupport = CameraExtensionSupport()
                    } finally {
                        initialized.set(true)
                        val callbacks = pendingCallbacks.toList()
                        pendingCallbacks.clear()
                        callbacks.forEach { cb -> runCatching { cb() } }
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to query ExtensionsManager; using standard pipeline", t)
            cachedBackSupport = CameraExtensionSupport()
            cachedFrontSupport = CameraExtensionSupport()
            initialized.set(true)
            val callbacks = pendingCallbacks.toList()
            pendingCallbacks.clear()
            callbacks.forEach { cb -> runCatching { cb() } }
        }
    }

    private fun querySupportForSelector(
        manager: ExtensionsManager,
        selector: CameraSelector
    ): CameraExtensionSupport {
        fun check(mode: Int): Boolean =
            runCatching { manager.isExtensionAvailable(selector, mode) }.getOrDefault(false)

        return CameraExtensionSupport(
            hdr = check(ExtensionMode.HDR),
            night = check(ExtensionMode.NIGHT),
            bokeh = check(ExtensionMode.BOKEH),
            auto = check(ExtensionMode.AUTO)
        )
    }

    fun getCachedSupport(isFrontFacing: Boolean): CameraExtensionSupport =
        (if (isFrontFacing) cachedFrontSupport else cachedBackSupport) ?: CameraExtensionSupport()

    fun resolveDesiredMode(
        cameraMode: CameraMode,
        isFrontFacing: Boolean,
        useHdrWhenSupported: Boolean
    ): Int = resolveDesiredExtensionMode(
        cameraMode = cameraMode,
        useHdrWhenSupported = useHdrWhenSupported,
        support = getCachedSupport(isFrontFacing)
    )

    /**
     * Resolves an extension-enabled [CameraSelector] when supported on the given camera facing
     * direction and [cameraMode]. Returns `baseSelector to ExtensionMode.NONE` seamlessly if
     * unsupported, not yet initialized, or unavailable.
     */
    fun resolveCameraSelector(
        baseFacingSelector: CameraSelector,
        fallbackSelector: CameraSelector,
        isFrontFacing: Boolean,
        cameraMode: CameraMode,
        useHdrWhenSupported: Boolean
    ): Pair<CameraSelector, Int> {
        val desiredMode = resolveDesiredMode(
            cameraMode = cameraMode,
            isFrontFacing = isFrontFacing,
            useHdrWhenSupported = useHdrWhenSupported
        )
        if (desiredMode == ExtensionMode.NONE) {
            return fallbackSelector to ExtensionMode.NONE
        }
        val manager = extensionsManager ?: return fallbackSelector to ExtensionMode.NONE
        return try {
            if (manager.isExtensionAvailable(baseFacingSelector, desiredMode)) {
                manager.getExtensionEnabledCameraSelector(baseFacingSelector, desiredMode) to desiredMode
            } else {
                fallbackSelector to ExtensionMode.NONE
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Extension mode $desiredMode failed; falling back to standard CameraSelector", t)
            fallbackSelector to ExtensionMode.NONE
        }
    }
}
