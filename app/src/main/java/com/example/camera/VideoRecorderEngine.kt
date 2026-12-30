package com.example.camera

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.Surface
import com.example.video.VideoPlaybackGuard
import java.io.File
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hardware MediaCodec + AudioRecord + MediaMuxer engine fed directly by CameraGlRenderer's EGL
 * input surface so Video Profiles (including Log Inspired), Video Filters, and 3D LUTs are baked
 * directly into the saved MP4 with synchronized audio and reliable pause/resume.
 */
data class SelectedVideoEncoder(
    val mimeType: String,
    val isHevc: Boolean,
    val codecName: String?,
    val bitrate: Int,
    val supportsVbr: Boolean
)

/**
 * Selects hardware-accelerated HEVC (H.265) when supported by the device's MediaCodecList
 * to cut video file sizes by ~40–50% at matching visual quality, falling back safely to H.264.
 */
object VideoEncodingOptimizer {
    private const val TAG = "LucumVideoOptimizer"
    private const val HEVC_BITRATE_FACTOR = 0.55f

    /**
     * Computes a crisp, storage-efficient VBR bitrate curve scaled by resolution, frame rate,
     * and codec efficiency (HEVC vs H.264).
     */
    fun computeOptimalBitrate(width: Int, height: Int, fps: Int, isHevc: Boolean): Int {
        val pixels = width.coerceAtLeast(1).toLong() * height.coerceAtLeast(1).toLong()
        val base30FpsAvc = when {
            pixels >= 3840L * 2160L -> 28_000_000
            pixels >= 2560L * 1440L -> 16_000_000
            pixels >= 1920L * 1080L -> 10_000_000
            pixels >= 1280L * 720L -> 6_000_000
            else -> 4_000_000
        }
        val fpsClamped = fps.coerceAtLeast(1)
        val fpsScale = when {
            fpsClamped <= 30 -> 1.0f
            fpsClamped <= 60 -> 1.0f + ((fpsClamped - 30) / 30f) * 0.5f
            fpsClamped <= 120 -> 1.5f + ((fpsClamped - 60) / 60f) * 0.7f
            else -> 2.6f
        }
        val codecFactor = if (isHevc) HEVC_BITRATE_FACTOR else 1.0f
        return (base30FpsAvc * fpsScale * codecFactor).toInt().coerceAtLeast(2_000_000)
    }

    internal fun isHardwareCodecNameLegacy(codecName: String): Boolean {
        val lower = codecName.lowercase(Locale.US)
        return !lower.startsWith("omx.google.") &&
            !lower.startsWith("c2.android.") &&
            !lower.contains(".software.") &&
            !lower.contains(".sw.")
    }

    private fun isHardwareEncoder(info: MediaCodecInfo): Boolean {
        if (!info.isEncoder) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated && !info.isSoftwareOnly
        } else {
            isHardwareCodecNameLegacy(info.name)
        }
    }

    fun selectEncoder(width: Int, height: Int, fps: Int): SelectedVideoEncoder {
        return findHardwareEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height, fps)
            ?: findHardwareEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, width, height, fps)
            ?: SelectedVideoEncoder(
                mimeType = MediaFormat.MIMETYPE_VIDEO_AVC,
                isHevc = false,
                codecName = null,
                bitrate = computeOptimalBitrate(width, height, fps, isHevc = false),
                supportsVbr = true
            )
    }

    fun fallbackAvcEncoder(width: Int, height: Int, fps: Int): SelectedVideoEncoder {
        return findHardwareEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, width, height, fps)
            ?: SelectedVideoEncoder(
                mimeType = MediaFormat.MIMETYPE_VIDEO_AVC,
                isHevc = false,
                codecName = null,
                bitrate = computeOptimalBitrate(width, height, fps, isHevc = false),
                supportsVbr = true
            )
    }

    private fun findHardwareEncoder(mimeType: String, width: Int, height: Int, fps: Int): SelectedVideoEncoder? {
        val isHevc = mimeType == MediaFormat.MIMETYPE_VIDEO_HEVC
        val targetBitrate = computeOptimalBitrate(width, height, fps, isHevc = isHevc)
        return try {
            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            for (info in codecInfos) {
                if (!isHardwareEncoder(info)) continue
                if (!info.supportedTypes.any { it.equals(mimeType, ignoreCase = true) }) continue
                val caps = runCatching { info.getCapabilitiesForType(mimeType) }.getOrNull() ?: continue
                if (!caps.colorFormats.contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)) continue
                val vCaps = caps.videoCapabilities ?: continue
                val supported = runCatching {
                    vCaps.areSizeAndRateSupported(width, height, fps.toDouble())
                }.getOrDefault(false)
                if (!supported) continue
                val clampedBitrate = vCaps.bitrateRange?.clamp(targetBitrate) ?: targetBitrate
                val supportsVbr = caps.encoderCapabilities?.isBitrateModeSupported(
                    MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                ) ?: false
                Log.i(TAG, "Selected hardware encoder ${info.name} ($mimeType) @ ${clampedBitrate / 1000} kbps for ${width}x${height}@${fps}fps")
                return SelectedVideoEncoder(
                    mimeType = mimeType,
                    isHevc = isHevc,
                    codecName = info.name,
                    bitrate = clampedBitrate,
                    supportsVbr = supportsVbr
                )
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "MediaCodecList query failed for $mimeType", e)
            null
        }
    }
}

class VideoRecorderEngine(private val context: Context) {

    companion object {
        private const val TAG = "LucumVideoRecorder"
        private const val AUDIO_MIME = MediaFormat.MIMETYPE_AUDIO_AAC
        private const val AUDIO_SAMPLE_RATE = 44100
        private const val AUDIO_BIT_RATE = 128_000
    }

    private var videoEncoder: MediaCodec? = null
    private var audioEncoder: MediaCodec? = null
    private var audioRecord: AudioRecord? = null
    private var mediaMuxer: MediaMuxer? = null

    private var inputSurface: Surface? = null
    private var outputPfd: ParcelFileDescriptor? = null
    private var outputUri: Uri? = null
    private var outputTempFile: File? = null

    private var videoTrackIndex = -1
    private var audioTrackIndex = -1
    private var muxerStarted = false
    private val muxerLock = Any()

    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private var pauseStartNs = 0L
    private var totalPausedNs = 0L

    private var videoThread: Thread? = null
    private var audioThread: Thread? = null
    private var recordAudioEnabled = false

    fun startRecording(
        width: Int,
        height: Int,
        fps: Int,
        orientationHint: Int,
        recordAudio: Boolean,
        renderer: CameraGlRenderer
    ): Result<Unit> {
        return try {
            stopAndReleaseInternal(discard = true)
            recordAudioEnabled = recordAudio

            // Portrait orientation adjustment for encoder dimensions
            val encW = if (orientationHint == 90 || orientationHint == 270) minOf(width, height) else maxOf(width, height)
            val encH = if (orientationHint == 90 || orientationHint == 270) maxOf(width, height) else minOf(width, height)

            // Select hardware HEVC when available (with automatic H.264 fallback on older devices or codec errors)
            val preferredEncoder = VideoEncodingOptimizer.selectEncoder(encW, encH, fps)
            val (vCodec, surface) = try {
                createAndStartVideoEncoder(preferredEncoder, encW, encH, fps)
            } catch (hevcErr: Exception) {
                if (!preferredEncoder.isHevc) throw hevcErr
                Log.w(TAG, "Hardware HEVC encoder failed to start; falling back to H.264", hevcErr)
                val avcEncoder = VideoEncodingOptimizer.fallbackAvcEncoder(encW, encH, fps)
                createAndStartVideoEncoder(avcEncoder, encW, encH, fps)
            }
            videoEncoder = vCodec
            inputSurface = surface

            val (muxer, uri, pfd) = createOutputMuxer()
            mediaMuxer = muxer
            outputUri = uri
            outputPfd = pfd
            videoTrackIndex = -1
            audioTrackIndex = -1
            muxerStarted = false
            totalPausedNs = 0L
            isPaused.set(false)
            isRunning.set(true)

            if (recordAudio) {
                setupAudioPipeline()
            }

            renderer.attachEncoderSurface(surface, encW, encH)

            videoThread = Thread({ drainVideoEncoder() }, "LucumVideoDrain").apply { start() }
            if (recordAudioEnabled && audioEncoder != null && audioRecord != null) {
                audioThread = Thread({ pumpAndDrainAudio() }, "LucumAudioDrain").apply { start() }
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start video recording", e)
            stopAndReleaseInternal(discard = true)
            Result.failure(e)
        }
    }

    private fun createAndStartVideoEncoder(
        encoder: SelectedVideoEncoder,
        width: Int,
        height: Int,
        fps: Int
    ): Pair<MediaCodec, Surface> {
        val videoFormat = MediaFormat.createVideoFormat(encoder.mimeType, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, encoder.bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            if (encoder.supportsVbr) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            }
        }
        val codec = if (encoder.codecName != null) {
            MediaCodec.createByCodecName(encoder.codecName)
        } else {
            MediaCodec.createEncoderByType(encoder.mimeType)
        }
        var surface: Surface? = null
        return try {
            codec.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
            codec to surface
        } catch (e: Exception) {
            runCatching { surface?.release() }
            runCatching { codec.release() }
            throw e
        }
    }

    fun pauseRecording(renderer: CameraGlRenderer) {
        if (!isRunning.get() || isPaused.get()) return
        isPaused.set(true)
        pauseStartNs = System.nanoTime()
        renderer.setRecordingPaused(true, totalPausedNs)
    }

    fun resumeRecording(renderer: CameraGlRenderer) {
        if (!isRunning.get() || !isPaused.get()) return
        totalPausedNs += (System.nanoTime() - pauseStartNs).coerceAtLeast(0L)
        isPaused.set(false)
        renderer.setRecordingPaused(false, totalPausedNs)
    }

    fun stopRecording(renderer: CameraGlRenderer): Uri? {
        if (!isRunning.get()) return null
        if (isPaused.get()) {
            totalPausedNs += (System.nanoTime() - pauseStartNs).coerceAtLeast(0L)
            isPaused.set(false)
        }
        renderer.detachEncoderSurface()
        isRunning.set(false)
        return stopAndReleaseInternal(discard = false)
    }

    @SuppressLint("MissingPermission")
    private fun setupAudioPipeline() {
        try {
            val minBuf = AudioRecord.getMinBufferSize(
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val rec = AudioRecord(
                MediaRecorder.AudioSource.CAMCORDER,
                AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                recordAudioEnabled = false
                return
            }

            val aFormat = MediaFormat.createAudioFormat(AUDIO_MIME, AUDIO_SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf * 2)
            }
            val aCodec = MediaCodec.createEncoderByType(AUDIO_MIME)
            aCodec.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            aCodec.start()
            rec.startRecording()

            audioRecord = rec
            audioEncoder = aCodec
        } catch (e: Exception) {
            Log.w(TAG, "Audio setup failed; continuing video-only recording", e)
            recordAudioEnabled = false
        }
    }

    private fun drainVideoEncoder() {
        val codec = videoEncoder ?: return
        val bufferInfo = MediaCodec.BufferInfo()
        var eosSent = false
        var firstVideoPtsUs = -1L
        var lastVideoPtsUs = -1L
        while (true) {
            if (!isRunning.get() && !eosSent) {
                try {
                    codec.signalEndOfInputStream()
                } catch (_: Exception) {
                }
                eosSent = true
            }
            val idx = try {
                codec.dequeueOutputBuffer(bufferInfo, 10_000L)
            } catch (_: Exception) {
                break
            }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        videoTrackIndex = mediaMuxer?.addTrack(codec.outputFormat) ?: -1
                        tryStartMuxerLocked()
                    }
                }
                idx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(idx)
                    if (outBuf != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0) {
                        val rawPtsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
                        if (firstVideoPtsUs < 0L) {
                            firstVideoPtsUs = rawPtsUs
                        }
                        val deltaUs = (rawPtsUs - firstVideoPtsUs).coerceAtLeast(0L)
                        val safePtsUs = if (lastVideoPtsUs >= 0L && deltaUs <= lastVideoPtsUs) {
                            lastVideoPtsUs + 1L
                        } else {
                            deltaUs
                        }
                        lastVideoPtsUs = safePtsUs
                        bufferInfo.presentationTimeUs = safePtsUs
                        synchronized(muxerLock) {
                            if (muxerStarted && videoTrackIndex >= 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                mediaMuxer?.writeSampleData(videoTrackIndex, outBuf, bufferInfo)
                            }
                        }
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
                eosSent && idx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    // Wait briefly for EOS
                    Thread.sleep(5)
                }
            }
        }
    }

    private fun pumpAndDrainAudio() {
        val rec = audioRecord ?: return
        val codec = audioEncoder ?: return
        val pcmBuffer = ByteArray(4096)
        val bufferInfo = MediaCodec.BufferInfo()
        var samplesWritten = 0L
        var lastAudioPtsUs = -1L
        var eosQueued = false

        while (true) {
            if (!eosQueued) {
                val inIdx = try { codec.dequeueInputBuffer(5_000L) } catch (_: Exception) { -1 }
                if (inIdx >= 0) {
                    val inBuf = codec.getInputBuffer(inIdx)
                    if (!isRunning.get()) {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eosQueued = true
                    } else {
                        val read = rec.read(pcmBuffer, 0, pcmBuffer.size)
                        if (read > 0 && !isPaused.get() && inBuf != null) {
                            inBuf.clear()
                            inBuf.put(pcmBuffer, 0, read)
                            val ptsUs = (samplesWritten * 1_000_000L) / AUDIO_SAMPLE_RATE.toLong()
                            samplesWritten += (read / 2).toLong()
                            codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                        } else {
                            codec.queueInputBuffer(inIdx, 0, 0, 0L, 0)
                        }
                    }
                }
            }

            val outIdx = try { codec.dequeueOutputBuffer(bufferInfo, 5_000L) } catch (_: Exception) { break }
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    synchronized(muxerLock) {
                        audioTrackIndex = mediaMuxer?.addTrack(codec.outputFormat) ?: -1
                        tryStartMuxerLocked()
                    }
                }
                outIdx >= 0 -> {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bufferInfo.size > 0) {
                        val rawPtsUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L)
                        val safePtsUs = if (lastAudioPtsUs >= 0L && rawPtsUs <= lastAudioPtsUs) {
                            lastAudioPtsUs + 1L
                        } else {
                            rawPtsUs
                        }
                        lastAudioPtsUs = safePtsUs
                        bufferInfo.presentationTimeUs = safePtsUs
                        synchronized(muxerLock) {
                            if (muxerStarted && audioTrackIndex >= 0) {
                                outBuf.position(bufferInfo.offset)
                                outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                mediaMuxer?.writeSampleData(audioTrackIndex, outBuf, bufferInfo)
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun tryStartMuxerLocked() {
        if (muxerStarted) return
        val videoReady = videoTrackIndex >= 0
        val audioReady = !recordAudioEnabled || audioTrackIndex >= 0
        if (videoReady && audioReady) {
            mediaMuxer?.start()
            muxerStarted = true
        }
    }

    private fun stopAndReleaseInternal(discard: Boolean): Uri? {
        try {
            videoThread?.join(2500)
            audioThread?.join(2500)
        } catch (_: Exception) {
        }
        videoThread = null
        audioThread = null

        try { videoEncoder?.stop() } catch (_: Exception) {}
        try { videoEncoder?.release() } catch (_: Exception) {}
        videoEncoder = null

        try { inputSurface?.release() } catch (_: Exception) {}
        inputSurface = null

        try { audioRecord?.stop() } catch (_: Exception) {}
        try { audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null

        try { audioEncoder?.stop() } catch (_: Exception) {}
        try { audioEncoder?.release() } catch (_: Exception) {}
        audioEncoder = null

        var effectiveDiscard = discard
        synchronized(muxerLock) {
            val wasStarted = muxerStarted
            if (!wasStarted) {
                effectiveDiscard = true
            } else {
                try {
                    mediaMuxer?.stop()
                } catch (e: Exception) {
                    Log.w(TAG, "Muxer stop error; discarding incomplete recording", e)
                    effectiveDiscard = true
                }
            }
            try { mediaMuxer?.release() } catch (_: Exception) {}
            mediaMuxer = null
            muxerStarted = false
        }

        val savedUri = outputUri
        outputUri = null
        try { outputPfd?.close() } catch (_: Exception) {}
        outputPfd = null

        val tempFile = outputTempFile
        outputTempFile = null

        if (savedUri != null) {
            if (effectiveDiscard) {
                runCatching { context.contentResolver.delete(savedUri, null, null) }
                if (tempFile != null && tempFile.exists()) runCatching { tempFile.delete() }
                return null
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val safeDurMs = VideoPlaybackGuard.extractDurationFromUriMs(context, savedUri)
                val cv = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                    if (safeDurMs > 0L) {
                        put(MediaStore.Video.Media.DURATION, safeDurMs)
                    }
                }
                runCatching { context.contentResolver.update(savedUri, cv, null, null) }
            }
            return savedUri
        }

        if (tempFile != null) {
            if (effectiveDiscard) {
                if (tempFile.exists()) runCatching { tempFile.delete() }
                return null
            }
            return Uri.fromFile(tempFile)
        }
        return null
    }

    private fun createOutputMuxer(): Triple<MediaMuxer, Uri?, ParcelFileDescriptor?> {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "LUCUM_VID_$ts.mp4"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Lucum")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                var pfd: ParcelFileDescriptor? = null
                try {
                    pfd = context.contentResolver.openFileDescriptor(uri, "rw")
                    if (pfd != null) {
                        val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        return Triple(muxer, uri, pfd)
                    }
                    // Clean up orphaned IS_PENDING row if descriptor could not be opened
                    runCatching { context.contentResolver.delete(uri, null, null) }
                } catch (e: Exception) {
                    runCatching { pfd?.close() }
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    Log.w(TAG, "MediaStore muxer setup failed; falling back to app DCIM file", e)
                }
            }
        }

        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DCIM), "Lucum").apply { mkdirs() }
        val file = File(dir, name)
        outputTempFile = file
        return try {
            val muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            Triple(muxer, null, null)
        } catch (e: Exception) {
            if (file.exists()) runCatching { file.delete() }
            outputTempFile = null
            throw e
        }
    }
}
