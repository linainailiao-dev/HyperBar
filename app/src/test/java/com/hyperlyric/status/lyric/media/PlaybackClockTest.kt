package com.hyperlyric.status.lyric.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackClockTest {
    private val clock = PlaybackClock()

    @Test fun switchingIgnoresOldTailBeforeNewPlaybackStateButAcceptsNewIntro() {
        clock.adoptTrack(100_000L, previousPositionMs = 218_000L)
        // Reusing the old state would immediately clamp the new song to its very last line.
        assertEquals(0L, clock.positionMs(215_000L, 97_000L, 1f, 100_010L, 180_000L))
        // MediaSessionService may re-stamp the projected tail during the synchronous read.
        assertEquals(0L, clock.positionMs(218_350L, 100_350L, 1f, 100_355L, 180_000L))
        assertEquals(120L, clock.positionMs(0L, 100_580L, 1f, 100_700L, 180_000L))
        assertEquals(64_020L, clock.positionMs(64_000L, 100_800L, 1f, 100_820L, 180_000L))
    }

    @Test fun quarantineOfUntimestampedPositionsExpiresAfterTheHandover() {
        clock.adoptTrack(100_000L, previousPositionMs = 140_000L)
        assertEquals(0L, clock.positionMs(90_000L, 0L, 1f, 101_199L, 230_000L))
        assertEquals(90_000L, clock.positionMs(90_000L, 0L, 1f, 101_200L, 230_000L))
    }

    @Test fun initialAttachAndControllerSwitchDoNotZeroRealMidSongPlayback() {
        clock.adoptTrack(100_000L, previousPositionMs = 0L)
        assertEquals(89_000L, clock.positionMs(85_000L, 96_000L, 1f, 100_000L, 230_000L))
        clock.adoptTrack(101_000L, previousPositionMs = 90_000L)
        clock.reset()
        assertEquals(90_000L, clock.positionMs(85_000L, 96_000L, 1f, 101_000L, 230_000L))
        assertEquals(0L, clock.untilPollMs(101_000L, true))
    }

    @Test fun activeReadDeadlineSwitchesAtThreeAndAHalfSecondsAndRestartsOnResumeOrSeek() {
        clock.adoptTrack(10_000L, previousPositionMs = 0L)
        clock.pollFinished(10_010L)
        assertEquals(1L, clock.untilPollMs(10_359L, true))
        assertEquals(0L, clock.untilPollMs(10_360L, true))
        clock.pollFinished(13_300L)
        assertEquals(151L, clock.untilPollMs(13_499L, true))
        assertEquals(1_300L, clock.untilPollMs(13_500L, true))
        assertEquals(0L, clock.untilPollMs(14_800L, true))
        clock.pollFinished(14_800L)
        // A passive resume or seek starts convergence but does not consume a read.
        clock.beginConvergence(15_000L)
        assertEquals(150L, clock.untilPollMs(15_000L, true))
        assertEquals(0L, clock.untilPollMs(15_150L, true))
        assertEquals(Long.MAX_VALUE, clock.untilPollMs(15_150L, false))
        assertEquals(Long.MAX_VALUE, clock.untilPollMs(35_000L, false))
    }

    @Test fun missingTimestampsDoNotKeepFastPollingAlive() {
        clock.adoptTrack(10_000L, previousPositionMs = 0L)
        clock.pollFinished(13_500L)
        // Both passive callbacks and active reads may arrive without a timestamp. They still
        // need a UI update, but cannot prove a seek or consume another active-read budget.
        assertNull(clock.observeProgress(5_000L, 0L, 1f, 5_100L, 0L, 13_600L, true))
        assertNull(clock.observeProgress(5_100L, 0L, 1f, 5_200L, 0L, 13_700L, false))
        assertNull(clock.observeProgress(5_200L, 0L, 1f, 5_200L, 13_800L, 13_800L, true))
        assertEquals(1_150L, clock.untilPollMs(13_850L, true))
    }

    @Test fun projectionNoiseDoesNotRestartFastPollingButRealSeeksDo() {
        clock.pollFinished(10_000L)
        assertEquals(3L, requireNotNull(clock.observeProgress(1_000L, 10_000L, 1f, 1_103L, 10_100L, 10_105L, true)))
        assertEquals(1_300L, clock.untilPollMs(10_200L, true))
        clock.observeProgress(1_103L, 10_100L, 1f, 1_405L, 10_200L, 10_205L, true)
        assertEquals(145L, clock.untilPollMs(10_205L, true))
        clock.pollFinished(14_000L)
        clock.observeProgress(1_405L, 10_200L, 1f, 78_000L, 14_000L, 14_000L, false)
        assertEquals(350L, clock.untilPollMs(14_000L, true))
    }

    @Test fun confirmedIntroReleasesQuarantineEvenForASeekToThePreviousTail() {
        clock.pollFinished(399_990L)
        clock.adoptTrack(400_000L, previousPositionMs = 219_000L)
        assertEquals(Long.MAX_VALUE, clock.untilPollMs(400_001L, false))
        assertEquals(0L, clock.untilPollMs(400_010L, true))
        // The raw anchor can be zero even though its stale projection is at the old song's end.
        assertEquals(0L, clock.positionMs(0L, 180_000L, 1f, 400_010L, 240_000L))
        assertEquals(50L, clock.positionMs(0L, 400_100L, 1f, 400_150L, 240_000L))
        assertEquals(219_025L, clock.positionMs(219_000L, 400_200L, 1f, 400_225L, 240_000L))
    }

    @Test fun projectionUsesPostReadTimeAndDoesNotAdvanceInvalidOrPausedAnchors() {
        // Request began at 1,000, service updated at 1,010, response came back at 1,030.
        assertEquals(5_030L, clock.positionMs(5_000L, 1_010L, 1.5f, 1_030L, 0L))
        assertEquals(5_000L, clock.positionMs(5_000L, 1_040L, 1f, 1_030L, 0L))
        assertEquals(5_000L, clock.positionMs(5_000L, 1_010L, 0f, 1_030L, 0L))
        assertEquals(5_000L, clock.positionMs(5_000L, 0L, 1f, 1_030L, 0L))
        assertEquals(0L, clock.positionMs(-1L, 1_010L, 1f, 1_030L, 0L))
        assertEquals(5_010L, clock.positionMs(5_000L, 1_010L, 1f, 1_030L, 5_010L))
    }
}
