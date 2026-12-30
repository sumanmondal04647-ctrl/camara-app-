package com.example.video

import com.example.config.CameraLabConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlaybackGuardTest {

    @Test
    fun recordingNanosToMs_handlesLarge64BitValuesWithoutIntOverflow() {
        // 30 minutes in nanoseconds exceeds Int.MAX_VALUE (~2.14 seconds in ns)
        val thirtyMinutesNs = 30L * 60L * 1_000_000_000L
        assertEquals(1_800_000L, VideoPlaybackGuard.recordingNanosToMs(thirtyMinutesNs))

        // 2 hours in nanoseconds
        val twoHoursNs = 2L * 60L * 60L * 1_000_000_000L
        assertEquals(7_200_000L, VideoPlaybackGuard.recordingNanosToMs(twoHoursNs))

        // Zero and negative inputs clamp to 0L
        assertEquals(0L, VideoPlaybackGuard.recordingNanosToMs(0L))
        assertEquals(0L, VideoPlaybackGuard.recordingNanosToMs(-5_000_000L))
    }

    @Test
    fun monotonicPresentationTimeUs_startsAtZeroAndNeverRegresses() {
        val baseNs = 900_000_000_000L
        val firstUs = VideoPlaybackGuard.monotonicPresentationTimeUs(
            frameTimestampNanos = baseNs,
            firstFrameTimestampNanos = baseNs,
            lastAcceptedPtsUs = -1L
        )
        assertEquals(0L, firstUs)

        val secondUs = VideoPlaybackGuard.monotonicPresentationTimeUs(
            frameTimestampNanos = baseNs + 33_333_000L,
            firstFrameTimestampNanos = baseNs,
            lastAcceptedPtsUs = firstUs
        )
        assertEquals(33_333L, secondUs)

        // Duplicate or regressed timestamp advances strictly by +1us
        val regressedUs = VideoPlaybackGuard.monotonicPresentationTimeUs(
            frameTimestampNanos = baseNs + 10_000_000L,
            firstFrameTimestampNanos = baseNs,
            lastAcceptedPtsUs = secondUs
        )
        assertEquals(secondUs + 1L, regressedUs)
    }

    @Test
    fun sanitizeDurationMs_rejectsSentinelsOverflowAndAbove24Hours() {
        val exoTimeUnset = Long.MIN_VALUE + 1L
        val over24HoursMs = CameraLabConfig.VideoPlayback.MAX_REASONABLE_DURATION_MS + 1L
        // Common 32-bit overflow artifacts (3579:08 and 7158:16 in ms)
        val overflow3579Ms = (3579L * 60L + 8L) * 1000L
        val overflow7158Ms = (7158L * 60L + 16L) * 1000L

        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(-1L))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(0L))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(-1))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(Int.MAX_VALUE))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(Int.MAX_VALUE.toLong()))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(Int.MIN_VALUE.toLong()))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(Long.MIN_VALUE))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(exoTimeUnset))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(Long.MAX_VALUE))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(over24HoursMs))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(overflow3579Ms))
        assertEquals(0L, VideoPlaybackGuard.sanitizeDurationMs(overflow7158Ms))

        assertEquals(45_200L, VideoPlaybackGuard.sanitizeDurationMs(45_200L))
        assertEquals(45_200L, VideoPlaybackGuard.sanitizeDurationMs(45_200))
    }

    @Test
    fun buildSnapshot_clampsPositionAndProgressWithinBounds() {
        val durMs = 60_000L

        val negative = VideoPlaybackGuard.buildSnapshot(-5_000L, durMs)
        assertEquals(0L, negative.positionMs)
        assertEquals(0f, negative.progress, 0.0001f)
        assertEquals("00:00", negative.formattedPosition)
        assertEquals("01:00", negative.formattedDuration)

        val pastEnd = VideoPlaybackGuard.buildSnapshot(120_000L, durMs)
        assertEquals(durMs, pastEnd.positionMs)
        assertEquals(1f, pastEnd.progress, 0.0001f)
        assertEquals("01:00", pastEnd.formattedPosition)

        val mid = VideoPlaybackGuard.buildSnapshot(30_000L, durMs)
        assertEquals(30_000L, mid.positionMs)
        assertEquals(0.5f, mid.progress, 0.0001f)
        assertEquals("00:30", mid.formattedPosition)
        assertEquals("01:00", mid.formattedDuration)

        val invalidDur = VideoPlaybackGuard.buildSnapshot(15_000L, -1L)
        assertEquals(0L, invalidDur.durationMs)
        assertEquals(0f, invalidDur.progress, 0.0001f)
        assertEquals("00:00", invalidDur.formattedDuration)
    }

    @Test
    fun shouldResetToStart_returnsTrueAtOrNearEndAndFalseMidVideo() {
        val durMs = 10_000L

        assertFalse(VideoPlaybackGuard.shouldResetToStart(0L, durMs))
        assertFalse(VideoPlaybackGuard.shouldResetToStart(5_000L, durMs))
        assertFalse(
            VideoPlaybackGuard.shouldResetToStart(
                durMs - CameraLabConfig.VideoPlayback.END_EPSILON_MS - 1L,
                durMs
            )
        )

        assertTrue(
            VideoPlaybackGuard.shouldResetToStart(
                durMs - CameraLabConfig.VideoPlayback.END_EPSILON_MS,
                durMs
            )
        )
        assertTrue(VideoPlaybackGuard.shouldResetToStart(durMs, durMs))
        assertTrue(VideoPlaybackGuard.shouldResetToStart(durMs + 500L, durMs))
        assertTrue(VideoPlaybackGuard.shouldResetToStart(-1L, durMs))
        assertTrue(VideoPlaybackGuard.shouldResetToStart(Long.MIN_VALUE + 1L, durMs))
    }

    @Test
    fun formatTimeMs_formatsValidValuesAndGuardsOverflow() {
        assertEquals("00:00", VideoPlaybackGuard.formatTimeMs(0L))
        assertEquals("00:00", VideoPlaybackGuard.formatTimeMs(-1L))
        assertEquals("00:00", VideoPlaybackGuard.formatTimeMs(Long.MIN_VALUE + 1L))
        assertEquals("00:00", VideoPlaybackGuard.formatTimeMs((3579L * 60L + 8L) * 1000L))
        assertEquals("00:00", VideoPlaybackGuard.formatTimeMs((7158L * 60L + 16L) * 1000L))
        assertEquals("00:05", VideoPlaybackGuard.formatTimeMs(5_400L))
        assertEquals("01:23", VideoPlaybackGuard.formatTimeMs(83_000L))
        assertEquals("01:02:03", VideoPlaybackGuard.formatTimeMs(3_723_000L))
    }

    @Test
    fun progressAndLegacySeekConversions_clampSafely() {
        val durMs = 120_000L
        assertEquals(0L, VideoPlaybackGuard.progressToSeekTargetMs(-0.5f, durMs))
        assertEquals(60_000L, VideoPlaybackGuard.progressToSeekTargetMs(0.5f, durMs))
        assertEquals(durMs, VideoPlaybackGuard.progressToSeekTargetMs(2.0f, durMs))
        assertEquals(60_000, VideoPlaybackGuard.toSafeLegacySeekInt(60_000L, durMs))
        assertEquals(durMs.toInt(), VideoPlaybackGuard.toSafeLegacySeekInt(999_999L, durMs))
        assertEquals(0, VideoPlaybackGuard.toSafeLegacySeekInt(-500L, durMs))
    }
}
