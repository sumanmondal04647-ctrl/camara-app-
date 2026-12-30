package com.example.camera

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * TensorFlow Lite AI noise reducer supporting NHWC RGB Float32 denoising models.
 * Attempts GPU delegate acceleration first and gracefully falls back to multi-threaded CPU
 * inference if GPU initialization fails on a device.
 */
class AiNoiseReducer(
    @Suppress("UNUSED_PARAMETER") context: Context,
    modelBuffer: ByteBuffer
) : Closeable {

    companion object {
        private const val TAG = "AiNoiseReducer"
        private const val MIN_DENOISE_ISO = 400
        private const val NUM_CPU_THREADS = 4
        private const val FLOAT_BYTES = 4
        private const val RGB_CHANNELS = 3
    }

    private val inferenceLock = Any()
    private var gpuDelegate: GpuDelegate? = null
    private var interpreter: Interpreter? = null
    @Volatile
    private var isClosed = false

    init {
        val delegate = runCatching { GpuDelegate() }.getOrNull()
        var activeDelegate: GpuDelegate? = null
        val createdInterpreter = try {
            val options = Interpreter.Options().apply {
                if (delegate != null) {
                    addDelegate(delegate)
                }
                setNumThreads(NUM_CPU_THREADS)
            }
            Interpreter(modelBuffer, options).also {
                activeDelegate = delegate
            }
        } catch (gpuError: Throwable) {
            Log.w(TAG, "GPU delegate init failed, falling back to CPU interpreter", gpuError)
            runCatching { delegate?.close() }
            val cpuOptions = Interpreter.Options().apply {
                setNumThreads(NUM_CPU_THREADS)
            }
            Interpreter(modelBuffer, cpuOptions)
        }

        gpuDelegate = activeDelegate
        interpreter = createdInterpreter
    }

    suspend fun denoise(inputBitmap: Bitmap, isoLevel: Int): Bitmap = withContext(Dispatchers.Default) {
        // Skip unnecessary processing at low ISO (sufficient daylight)
        if (isoLevel < MIN_DENOISE_ISO) return@withContext inputBitmap
        if (inputBitmap.isRecycled) return@withContext inputBitmap

        synchronized(inferenceLock) {
            val activeInterpreter = interpreter
            if (isClosed || activeInterpreter == null) {
                return@withContext inputBitmap
            }

            runCatching {
                runFloat32Inference(activeInterpreter, inputBitmap)
            }.onFailure { err ->
                Log.w(TAG, "AI denoise inference failed; returning original frame", err)
            }.getOrDefault(inputBitmap)
        }
    }

    private fun runFloat32Inference(activeInterpreter: Interpreter, inputBitmap: Bitmap): Bitmap {
        val inputTensor = activeInterpreter.getInputTensor(0)
        val outputTensor = activeInterpreter.getOutputTensor(0)
        val inputShape = inputTensor.shape()

        // Expect standard NHWC [1, H, W, 3] Float32 tensor layout.
        if (inputTensor.dataType() != DataType.FLOAT32 ||
            outputTensor.dataType() != DataType.FLOAT32 ||
            inputShape.size != 4 ||
            inputShape[3] != RGB_CHANNELS
        ) {
            return inputBitmap
        }

        val tensorH = if (inputShape[1] > 1) inputShape[1] else inputBitmap.height
        val tensorW = if (inputShape[2] > 1) inputShape[2] else inputBitmap.width

        if (inputShape[1] != tensorH || inputShape[2] != tensorW) {
            activeInterpreter.resizeInput(0, intArrayOf(1, tensorH, tensorW, RGB_CHANNELS))
            activeInterpreter.allocateTensors()
        }

        val origW = inputBitmap.width
        val origH = inputBitmap.height
        val workBitmap = if (origW != tensorW || origH != tensorH) {
            Bitmap.createScaledBitmap(inputBitmap, tensorW, tensorH, true)
        } else {
            inputBitmap
        }

        val pixelCount = tensorW * tensorH
        val tensorBytes = pixelCount * RGB_CHANNELS * FLOAT_BYTES
        val inputBuffer = ByteBuffer.allocateDirect(tensorBytes).order(ByteOrder.nativeOrder())
        val outputBuffer = ByteBuffer.allocateDirect(tensorBytes).order(ByteOrder.nativeOrder())

        try {
            // 1. Bitmap -> Normalized Float32 Tensor [0f..1f]
            val pixels = IntArray(pixelCount)
            workBitmap.getPixels(pixels, 0, tensorW, 0, 0, tensorW, tensorH)
            for (i in 0 until pixelCount) {
                val c = pixels[i]
                inputBuffer.putFloat(((c shr 16) and 0xFF) / 255f)
                inputBuffer.putFloat(((c shr 8) and 0xFF) / 255f)
                inputBuffer.putFloat((c and 0xFF) / 255f)
            }
            inputBuffer.rewind()

            // 2. Run TFLite inference
            activeInterpreter.run(inputBuffer, outputBuffer)
            outputBuffer.rewind()

            // 3. Output Float32 Tensor -> Clean Bitmap
            val outPixels = IntArray(pixelCount)
            for (i in 0 until pixelCount) {
                val r = (outputBuffer.float * 255f).roundToInt().coerceIn(0, 255)
                val g = (outputBuffer.float * 255f).roundToInt().coerceIn(0, 255)
                val b = (outputBuffer.float * 255f).roundToInt().coerceIn(0, 255)
                outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            val denoised = Bitmap.createBitmap(tensorW, tensorH, Bitmap.Config.ARGB_8888)
            denoised.setPixels(outPixels, 0, tensorW, 0, 0, tensorW, tensorH)

            return if (tensorW != origW || tensorH != origH) {
                Bitmap.createScaledBitmap(denoised, origW, origH, true).also {
                    if (it !== denoised && !denoised.isRecycled) denoised.recycle()
                }
            } else {
                denoised
            }
        } finally {
            if (workBitmap !== inputBitmap && !workBitmap.isRecycled) {
                workBitmap.recycle()
            }
        }
    }

    override fun close() {
        synchronized(inferenceLock) {
            if (isClosed) return
            isClosed = true
            runCatching { interpreter?.close() }
            runCatching { gpuDelegate?.close() }
            interpreter = null
            gpuDelegate = null
        }
    }
}
