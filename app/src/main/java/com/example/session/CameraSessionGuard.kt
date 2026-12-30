package com.example.session

import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import androidx.camera.core.Camera
import androidx.camera.core.CameraState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.example.config.CameraLabConfig
import java.util.Locale

/**
 * Prevents "Surface was abandoned" errors and camera bind race conditions by:
 * 1. Checking Lifecycle state (>= STARTED) before binding.
 * 2. Waiting until PreviewView (when present) is attached and laid out with non-zero bounds.
 * 3. Debouncing and serializing unbindAll() + bindToLifecycle() calls on the main thread.
 * 4. Detecting transient "Surface was abandoned" / recoverable CameraState errors and
 *    performing bounded automatic retries using CameraLabConfig.SessionGuard.
 * 5. Suppressing transient error popups during active retry attempts and surfacing an error
 *    only if all retries fail while the lifecycle is still active.
 */
class CameraSessionGuard(
    private val logTag: String = "CameraSessionGuard"
) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var bindGeneration: Long = 0L
    private var pendingRunnable: Runnable? = null
    private var pendingSurfaceCleanup: (() -> Unit)? = null

    private var observedCamera: Camera? = null
    private var observedCameraStateObserver: Observer<CameraState>? = null
    private var attachedLifecycleOwner: LifecycleOwner? = null
    private var lifecycleCleanupObserver: DefaultLifecycleObserver? = null

    /**
     * Requests a safe, debounced camera bind.
     *
     * @param lifecycleOwner Active LifecycleOwner controlling camera binding.
     * @param cameraProvider CameraX ProcessCameraProvider instance.
     * @param previewView Optional PreviewView; when provided, binding waits until attached
     *                    with non-zero width/height (up to SURFACE_READY_TIMEOUT_MS).
     * @param debounceMs Optional debounce delay to coalesce rapid startup/mode switches.
     * @param bindAction Block that performs `cameraProvider.bindToLifecycle(...)` and returns
     *                   the bound `Camera` (or null if skipped intentionally).
     * @param onBindSuccess Optional callback invoked when binding completes cleanly.
     * @param onUnrecoverableError Optional callback invoked ONLY after all retries fail while
     *                             lifecycle is still active.
     */
    fun requestSafeBind(
        lifecycleOwner: LifecycleOwner,
        cameraProvider: ProcessCameraProvider,
        previewView: PreviewView? = null,
        debounceMs: Long = CameraLabConfig.SessionGuard.REBIND_DEBOUNCE_MS,
        bindAction: () -> Camera?,
        onBindSuccess: ((Camera?) -> Unit)? = null,
        onUnrecoverableError: ((Throwable) -> Unit)? = null
    ) {
        runOnMain {
            ensureLifecycleHook(lifecycleOwner)
            cancelPendingWorkOnly()
            val generation = ++bindGeneration

            val runnable = Runnable {
                executeBindAttempt(
                    generation = generation,
                    attempt = 1,
                    lifecycleOwner = lifecycleOwner,
                    cameraProvider = cameraProvider,
                    previewView = previewView,
                    bindAction = bindAction,
                    onBindSuccess = onBindSuccess,
                    onUnrecoverableError = onUnrecoverableError
                )
            }
            pendingRunnable = runnable
            if (debounceMs > 0L) {
                mainHandler.postDelayed(runnable, debounceMs)
            } else {
                mainHandler.post(runnable)
            }
        }
    }

    /**
     * Cancels queued binds/retries and detaches observers without touching camera state directly.
     */
    fun release() {
        runOnMain {
            bindGeneration++
            cancelPendingWorkOnly()
            detachCameraStateObserver()
            detachLifecycleHook()
        }
    }

    private fun executeBindAttempt(
        generation: Long,
        attempt: Int,
        lifecycleOwner: LifecycleOwner,
        cameraProvider: ProcessCameraProvider,
        previewView: PreviewView?,
        bindAction: () -> Camera?,
        onBindSuccess: ((Camera?) -> Unit)?,
        onUnrecoverableError: ((Throwable) -> Unit)?
    ) {
        if (generation != bindGeneration) return
        if (!isLifecycleActive(lifecycleOwner)) {
            Log.d(logTag, "Skipping camera bind: lifecycle not STARTED.")
            return
        }

        if (previewView != null && !isSurfaceViewReady(previewView)) {
            waitForSurfaceReady(
                generation = generation,
                previewView = previewView,
                lifecycleOwner = lifecycleOwner,
                onReady = {
                    executeBindNow(
                        generation = generation,
                        attempt = attempt,
                        lifecycleOwner = lifecycleOwner,
                        cameraProvider = cameraProvider,
                        previewView = previewView,
                        bindAction = bindAction,
                        onBindSuccess = onBindSuccess,
                        onUnrecoverableError = onUnrecoverableError
                    )
                },
                onTimeout = {
                    if (generation != bindGeneration || !isLifecycleActive(lifecycleOwner)) return@waitForSurfaceReady
                    if (attempt < CameraLabConfig.SessionGuard.MAX_SESSION_RETRY_ATTEMPTS) {
                        scheduleRetry(
                            generation = generation,
                            nextAttempt = attempt + 1,
                            lifecycleOwner = lifecycleOwner,
                            cameraProvider = cameraProvider,
                            previewView = previewView,
                            bindAction = bindAction,
                            onBindSuccess = onBindSuccess,
                            onUnrecoverableError = onUnrecoverableError
                        )
                    } else {
                        Log.w(logTag, "PreviewView surface remained unready after retries.")
                    }
                }
            )
            return
        }

        executeBindNow(
            generation = generation,
            attempt = attempt,
            lifecycleOwner = lifecycleOwner,
            cameraProvider = cameraProvider,
            previewView = previewView,
            bindAction = bindAction,
            onBindSuccess = onBindSuccess,
            onUnrecoverableError = onUnrecoverableError
        )
    }

    private fun executeBindNow(
        generation: Long,
        attempt: Int,
        lifecycleOwner: LifecycleOwner,
        cameraProvider: ProcessCameraProvider,
        previewView: PreviewView?,
        bindAction: () -> Camera?,
        onBindSuccess: ((Camera?) -> Unit)?,
        onUnrecoverableError: ((Throwable) -> Unit)?
    ) {
        if (generation != bindGeneration || !isLifecycleActive(lifecycleOwner)) return

        detachCameraStateObserver()

        // Safely unbind any prior session before creating the new session.
        runCatching { cameraProvider.unbindAll() }
            .onFailure { err ->
                Log.w(logTag, "Non-fatal unbindAll warning before rebind: ${err.message}")
            }

        try {
            val boundCamera = bindAction()
            if (generation != bindGeneration) return

            if (boundCamera != null) {
                observeCameraSessionState(
                    generation = generation,
                    currentAttempt = attempt,
                    lifecycleOwner = lifecycleOwner,
                    cameraProvider = cameraProvider,
                    previewView = previewView,
                    camera = boundCamera,
                    bindAction = bindAction,
                    onBindSuccess = onBindSuccess,
                    onUnrecoverableError = onUnrecoverableError
                )
            }
            onBindSuccess?.invoke(boundCamera)
        } catch (t: Throwable) {
            if (generation != bindGeneration || !isLifecycleActive(lifecycleOwner)) return

            val recoverable = isSurfaceAbandonedError(t) || isTransientSessionError(t)
            if (recoverable && attempt < CameraLabConfig.SessionGuard.MAX_SESSION_RETRY_ATTEMPTS) {
                Log.w(
                    logTag,
                    "Transient camera bind failure on attempt $attempt (${t.message}). Scheduling retry."
                )
                scheduleRetry(
                    generation = generation,
                    nextAttempt = attempt + 1,
                    lifecycleOwner = lifecycleOwner,
                    cameraProvider = cameraProvider,
                    previewView = previewView,
                    bindAction = bindAction,
                    onBindSuccess = onBindSuccess,
                    onUnrecoverableError = onUnrecoverableError
                )
            } else {
                Log.e(logTag, "Camera bind failed after attempt $attempt.", t)
                onUnrecoverableError?.invoke(t)
            }
        }
    }

    private fun observeCameraSessionState(
        generation: Long,
        currentAttempt: Int,
        lifecycleOwner: LifecycleOwner,
        cameraProvider: ProcessCameraProvider,
        previewView: PreviewView?,
        camera: Camera,
        bindAction: () -> Camera?,
        onBindSuccess: ((Camera?) -> Unit)?,
        onUnrecoverableError: ((Throwable) -> Unit)?
    ) {
        detachCameraStateObserver()

        val observer = Observer<CameraState> { state ->
            if (generation != bindGeneration || !isLifecycleActive(lifecycleOwner)) return@Observer
            val stateError = state.error ?: return@Observer

            val shouldRetry = shouldRetryCameraStateError(stateError)
            if (shouldRetry && currentAttempt < CameraLabConfig.SessionGuard.MAX_SESSION_RETRY_ATTEMPTS) {
                Log.w(
                    logTag,
                    "CameraState error code=${stateError.code} type=${stateError.type}. Scheduling recovery retry."
                )
                detachCameraStateObserver()
                scheduleRetry(
                    generation = generation,
                    nextAttempt = currentAttempt + 1,
                    lifecycleOwner = lifecycleOwner,
                    cameraProvider = cameraProvider,
                    previewView = previewView,
                    bindAction = bindAction,
                    onBindSuccess = onBindSuccess,
                    onUnrecoverableError = onUnrecoverableError
                )
            }
        }

        observedCamera = camera
        observedCameraStateObserver = observer
        camera.cameraInfo.cameraState.observe(lifecycleOwner, observer)
    }

    private fun scheduleRetry(
        generation: Long,
        nextAttempt: Int,
        lifecycleOwner: LifecycleOwner,
        cameraProvider: ProcessCameraProvider,
        previewView: PreviewView?,
        bindAction: () -> Camera?,
        onBindSuccess: ((Camera?) -> Unit)?,
        onUnrecoverableError: ((Throwable) -> Unit)?
    ) {
        cancelPendingWorkOnly()
        val delayMs = CameraLabConfig.SessionGuard.retryDelayMs(nextAttempt)
        val retryRunnable = Runnable {
            executeBindAttempt(
                generation = generation,
                attempt = nextAttempt,
                lifecycleOwner = lifecycleOwner,
                cameraProvider = cameraProvider,
                previewView = previewView,
                bindAction = bindAction,
                onBindSuccess = onBindSuccess,
                onUnrecoverableError = onUnrecoverableError
            )
        }
        pendingRunnable = retryRunnable
        mainHandler.postDelayed(retryRunnable, delayMs)
    }

    private fun waitForSurfaceReady(
        generation: Long,
        previewView: PreviewView,
        lifecycleOwner: LifecycleOwner,
        onReady: () -> Unit,
        onTimeout: () -> Unit
    ) {
        clearPendingSurfaceWait()
        var completed = false

        val timeoutRunnable = Runnable {
            if (completed || generation != bindGeneration) return@Runnable
            completed = true
            clearPendingSurfaceWait()
            if (isSurfaceViewReady(previewView) && isLifecycleActive(lifecycleOwner)) {
                onReady()
            } else {
                onTimeout()
            }
        }

        val tryComplete: () -> Unit = {
            if (!completed && generation == bindGeneration && isSurfaceViewReady(previewView)) {
                completed = true
                mainHandler.removeCallbacks(timeoutRunnable)
                clearPendingSurfaceWait()
                if (isLifecycleActive(lifecycleOwner)) {
                    onReady()
                }
            }
        }

        val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            tryComplete()
        }

        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                tryComplete()
            }

            override fun onViewDetachedFromWindow(v: View) {
                // Keep waiting until reattached or timeout/cancel triggers.
            }
        }

        previewView.addOnLayoutChangeListener(layoutListener)
        previewView.addOnAttachStateChangeListener(attachListener)

        pendingSurfaceCleanup = {
            mainHandler.removeCallbacks(timeoutRunnable)
            previewView.removeOnLayoutChangeListener(layoutListener)
            previewView.removeOnAttachStateChangeListener(attachListener)
        }

        mainHandler.postDelayed(
            timeoutRunnable,
            CameraLabConfig.SessionGuard.SURFACE_READY_TIMEOUT_MS
        )

        // Immediate check in case layout completed just before listeners attached.
        tryComplete()
    }

    private fun ensureLifecycleHook(lifecycleOwner: LifecycleOwner) {
        if (attachedLifecycleOwner === lifecycleOwner && lifecycleCleanupObserver != null) return
        detachLifecycleHook()

        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                // Invalidate in-flight delayed binds while backgrounded so abandoned surfaces are never bound.
                bindGeneration++
                cancelPendingWorkOnly()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                release()
            }
        }
        attachedLifecycleOwner = lifecycleOwner
        lifecycleCleanupObserver = observer
        lifecycleOwner.lifecycle.addObserver(observer)
    }

    private fun detachLifecycleHook() {
        val owner = attachedLifecycleOwner
        val observer = lifecycleCleanupObserver
        if (owner != null && observer != null) {
            owner.lifecycle.removeObserver(observer)
        }
        attachedLifecycleOwner = null
        lifecycleCleanupObserver = null
    }

    private fun detachCameraStateObserver() {
        val cam = observedCamera
        val obs = observedCameraStateObserver
        if (cam != null && obs != null) {
            cam.cameraInfo.cameraState.removeObserver(obs)
        }
        observedCamera = null
        observedCameraStateObserver = null
    }

    private fun cancelPendingWorkOnly() {
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRunnable = null
        clearPendingSurfaceWait()
    }

    private fun clearPendingSurfaceWait() {
        pendingSurfaceCleanup?.invoke()
        pendingSurfaceCleanup = null
    }

    private fun isLifecycleActive(lifecycleOwner: LifecycleOwner): Boolean {
        return lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    private fun isSurfaceViewReady(previewView: PreviewView): Boolean {
        return previewView.isAttachedToWindow &&
            previewView.windowToken != null &&
            previewView.width > 0 &&
            previewView.height > 0
    }

    private fun shouldRetryCameraStateError(stateError: CameraState.StateError): Boolean {
        if (stateError.type == CameraState.ErrorType.RECOVERABLE) return true
        val cause = stateError.cause
        if (cause != null && (isSurfaceAbandonedError(cause) || isTransientSessionError(cause))) {
            return true
        }
        return stateError.code == CameraState.ERROR_STREAM_CONFIG ||
            stateError.code == CameraState.ERROR_CAMERA_IN_USE ||
            stateError.code == CameraState.ERROR_OTHER_RECOVERABLE_ERROR
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        fun isSurfaceAbandonedError(throwable: Throwable?): Boolean {
            var current = throwable
            var depth = 0
            while (current != null && depth < 8) {
                val msg = (current.message ?: "").lowercase(Locale.US)
                val cls = current.javaClass.name.lowercase(Locale.US)
                if (msg.contains("surface was abandoned") ||
                    msg.contains("abandoned") ||
                    msg.contains("surface closed") ||
                    cls.contains("surfaceclosedexception") ||
                    cls.contains("outofresourcesexception")
                ) {
                    return true
                }
                current = current.cause
                depth++
            }
            return false
        }

        fun isTransientSessionError(throwable: Throwable?): Boolean {
            var current = throwable
            var depth = 0
            while (current != null && depth < 8) {
                val msg = (current.message ?: "").lowercase(Locale.US)
                if (msg.contains("camera closed") ||
                    msg.contains("camera device was closed") ||
                    msg.contains("capture session") ||
                    msg.contains("configure session") ||
                    msg.contains("already closed") ||
                    msg.contains("deferrablesurface")
                ) {
                    return true
                }
                current = current.cause
                depth++
            }
            return false
        }

        fun isRecoverableSessionMessage(message: String?): Boolean {
            val lower = (message ?: "").lowercase(Locale.US)
            return lower.contains("surface was abandoned") ||
                lower.contains("surface closed") ||
                lower.contains("deferrablesurface") ||
                lower.contains("capture session")
        }
    }
}
