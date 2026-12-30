package com.example.video

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.example.config.CameraLabConfig
import java.io.File
import java.util.Locale

/**
 * Guards video recording timestamps, duration resolution, 64-bit playback progress math,
 * seekbar clamping, and start/end seekTo(0) reset behavior.
 *
 * Eliminates 32-bit overflow artifacts (such as 3579:08 and 7158:16-7158:20),
 * unit mismatches (ns / us / ms / s), sentinel leaks (-1 / C.TIME_UNSET),
 * and seekbar jumping to the end on open or replay.
 */
object VideoPlaybackGuard {

    private const val TAG = "VideoPlaybackGuard"

    // ExoPlayer C.TIME_UNSET equals Long.MIN_VALUE + 1; check explicitly without requiring ExoPlayer dependency.
    private const val EXO_TIME_UNSET: Long = Long.MIN_VALUE + 1L

    // Common 32-bit unsigned/signed overflow markers when misinterpreted as ms or scaled ticks.
    private const val MAX_REASONABLE_MS: Long = CameraLabConfig.VideoPlayback.MAX_REASONABLE_DURATION_MS

    /**
     * Immutable sanitized playback snapshot using strict 64-bit Long timestamps.
     */
    data class PlaybackSnapshot(
        val positionMs: Long,
        val durationMs: Long,
        val progress: Float,
        val formattedPosition: String,
        val formattedDuration: String
    )

    /**
     * Converts raw recording duration in nanoseconds (e.g. CameraX VideoRecordEvent.Status
     * recordingStats.recordedDurationNanos) safely into 64-bit milliseconds.
     */
    fun recordingNanosToMs(recordedDurationNanos: Long): Long {
        if (recordedDurationNanos <= 0L) return 0L
        return CameraLabConfig.VideoPlayback.normalizeToMs(
            rawValue = recordedDurationNanos,
            hint = CameraLabConfig.TimeUnitHint.NANOSECONDS
        )
    }

    /**
     * Computes monotonic presentation timestamp in microseconds (for MediaCodec/MediaMuxer
     * if used) using pure 64-bit Long math starting from 0L.
     */
    fun monotonicPresentationTimeUs(
        frameTimestampNanos: Long,
        firstFrameTimestampNanos: Long,
        lastAcceptedPtsUs: Long
    ): Long {
        val deltaNanos = (frameTimestampNanos - firstFrameTimestampNanos).coerceAtLeast(0L)
        val candidateUs = deltaNanos / 1_000L
        return if (lastAcceptedPtsUs >= 0L && candidateUs <= lastAcceptedPtsUs) {
            lastAcceptedPtsUs + 1L
        } else {
            candidateUs
        }
    }

    /**
     * Checks whether a raw millisecond duration/position is valid and free of sentinels or overflow.
     */
    fun isValidDurationMs(rawMs: Long): Boolean {
        if (rawMs <= 0L) return false
        if (rawMs == Long.MIN_VALUE || rawMs == EXO_TIME_UNSET || rawMs == Long.MAX_VALUE) {
            return false
        }
        if (rawMs == Int.MAX_VALUE.toLong() || rawMs == Int.MIN_VALUE.toLong()) {
            return false
        }
        return rawMs <= MAX_REASONABLE_MS
    }

    /**
     * Sanitizes a raw duration value in milliseconds. Returns 0L if invalid or overflowed.
     */
    fun sanitizeDurationMs(rawDurationMs: Long): Long {
        if (!isValidDurationMs(rawDurationMs)) return 0L
        return CameraLabConfig.VideoPlayback.safeDurationMs(rawDurationMs)
    }

    /**
     * Sanitizes a raw Int duration (e.g. MediaPlayer.duration or VideoView.duration).
     */
    fun sanitizeDurationMs(rawDurationMs: Int): Long {
        if (rawDurationMs <= 0 || rawDurationMs == Int.MAX_VALUE) return 0L
        return sanitizeDurationMs(rawDurationMs.toLong())
    }

    /**
     * Resolves the most trustworthy 64-bit duration in milliseconds by validating the
     * player-reported duration first and falling back to MediaMetadataRetriever if needed.
     */
    fun resolveSafeDurationMs(
        context: Context?,
        videoUri: Uri?,
        playerReportedDurationMs: Long,
        fallbackDurationMs: Long = 0L
    ): Long {
        val playerSafe = sanitizeDurationMs(playerReportedDurationMs)
        if (playerSafe > 0L) return playerSafe

        if (context != null && videoUri != null) {
            val retrieverMs = extractDurationFromUriMs(context, videoUri)
            if (retrieverMs > 0L) return retrieverMs
        }

        return sanitizeDurationMs(fallbackDurationMs)
    }

    /**
     * Resolves duration from a file path when Uri is not available.
     */
    fun resolveSafeDurationFromFileMs(
        file: File?,
        playerReportedDurationMs: Long,
        fallbackDurationMs: Long = 0L
    ): Long {
        val playerSafe = sanitizeDurationMs(playerReportedDurationMs)
        if (playerSafe > 0L) return playerSafe

        if (file != null && file.exists() && file.length() > 0L) {
            val retrieverMs = extractDurationFromPathMs(file.absolutePath)
            if (retrieverMs > 0L) return retrieverMs
        }

        return sanitizeDurationMs(fallbackDurationMs)
    }

    /**
     * Extracts duration safely via MediaMetadataRetriever using 64-bit Long parsing.
     */
    fun extractDurationFromUriMs(context: Context, uri: Uri): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val parsed = raw?.trim()?.toLongOrNull() ?: 0L
            sanitizeDurationMs(parsed)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read video duration from Uri: ${t.message}")
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Extracts duration safely via MediaMetadataRetriever from a local file path.
     */
    fun extractDurationFromPathMs(filePath: String): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(filePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val parsed = raw?.trim()?.toLongOrNull() ?: 0L
            sanitizeDurationMs(parsed)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to read video duration from path: ${t.message}")
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Sanitizes and clamps current playback position strictly within [0L, safeDurationMs].
     * Prevents negative values, sentinel values, or overflowed timestamps from jumping the seekbar.
     */
    fun sanitizePositionMs(rawPositionMs: Long, safeDurationMs: Long): Long {
        if (rawPositionMs <= 0L ||
            rawPositionMs == Long.MIN_VALUE ||
            rawPositionMs == EXO_TIME_UNSET ||
            rawPositionMs == Long.MAX_VALUE
        ) {
            return 0L
        }
        val validDur = sanitizeDurationMs(safeDurationMs)
        if (validDur <= 0L) {
            return if (rawPositionMs <= MAX_REASONABLE_MS) rawPositionMs else 0L
        }
        return CameraLabConfig.VideoPlayback.clampPositionMs(rawPositionMs, validDur)
    }

    fun sanitizePositionMs(rawPositionMs: Int, safeDurationMs: Long): Long {
        if (rawPositionMs <= 0 || rawPositionMs == Int.MAX_VALUE) return 0L
        return sanitizePositionMs(rawPositionMs.toLong(), safeDurationMs)
    }

    /**
     * Converts clamped 64-bit position and duration into normalized seekbar progress [0f..1f].
     */
    fun toSeekProgress(rawPositionMs: Long, rawDurationMs: Long): Float {
        val safeDur = sanitizeDurationMs(rawDurationMs)
        if (safeDur <= 0L) return 0f
        val safePos = sanitizePositionMs(rawPositionMs, safeDur)
        return CameraLabConfig.VideoPlayback.positionToProgress(safePos, safeDur)
    }

    /**
     * Converts normalized seekbar progress [0f..1f] into a clamped 64-bit seek target in ms.
     */
    fun progressToSeekTargetMs(progress: Float, rawDurationMs: Long): Long {
        val safeDur = sanitizeDurationMs(rawDurationMs)
        if (safeDur <= 0L) return 0L
        return CameraLabConfig.VideoPlayback.progressToPositionMs(progress, safeDur)
    }

    /**
     * Safely converts a 64-bit seek target (ms) into an Int for legacy MediaPlayer/VideoView.seekTo(Int).
     */
    fun toSafeLegacySeekInt(targetMs: Long, rawDurationMs: Long): Int {
        val safeDur = sanitizeDurationMs(rawDurationMs)
        val clamped = if (safeDur > 0L) {
            CameraLabConfig.VideoPlayback.clampPositionMs(targetMs, safeDur)
        } else {
            targetMs.coerceIn(0L, MAX_REASONABLE_MS)
        }
        return clamped.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Returns true when playback should call seekTo(0) before starting/replaying
     * (e.g., at end of stream, near END_EPSILON_MS, or with an out-of-range position).
     */
    fun shouldResetToStart(currentPositionMs: Long, rawDurationMs: Long): Boolean {
        val safeDur = sanitizeDurationMs(rawDurationMs)
        if (currentPositionMs < 0L || currentPositionMs == EXO_TIME_UNSET) return true
        if (safeDur <= 0L) return currentPositionMs != 0L
        return CameraLabConfig.VideoPlayback.shouldResetToStartOnReplay(currentPositionMs, safeDur)
    }

    /**
     * Builds a clean 64-bit snapshot for UI seekbars and time labels without altering any UI layout.
     */
    fun buildSnapshot(rawPositionMs: Long, rawDurationMs: Long): PlaybackSnapshot {
        val safeDur = sanitizeDurationMs(rawDurationMs)
        val safePos = sanitizePositionMs(rawPositionMs, safeDur)
        val progress = if (safeDur > 0L) {
            CameraLabConfig.VideoPlayback.positionToProgress(safePos, safeDur)
        } else {
            0f
        }
        return PlaybackSnapshot(
            positionMs = safePos,
            durationMs = safeDur,
            progress = progress,
            formattedPosition = formatTimeMs(safePos),
            formattedDuration = formatTimeMs(safeDur)
        )
    }

    /**
     * Pure 64-bit MM:SS (or HH:MM:SS if >= 1 hour) formatter.
     * Guards against negative numbers, sentinels, and overflow values so 3579:08 / 7158:16 can never appear.
     */
    fun formatTimeMs(rawMs: Long): String {
        if (rawMs <= 0L ||
            rawMs == Long.MIN_VALUE ||
            rawMs == EXO_TIME_UNSET ||
            rawMs > MAX_REASONABLE_MS
        ) {
            return "00:00"
        }
        val totalSeconds = rawMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
