package com.hyperlyric.status.common.systemui

import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIconVisibilityTest {
    private val area = NotificationAreaVisibility()
    private val mask = NativeNotificationMask()

    @Test fun outgoingLyricDoesNotHideTheAreaAgainOnLayout() {
        val hidden = area.resolve(View.VISIBLE, lyricTargetVisible = true, hideWithLyrics = true)
        assertEquals(View.GONE, hidden)
        assertTrue(area.hiddenByLyrics)
        val released = area.resolve(hidden, lyricTargetVisible = false, hideWithLyrics = true)
        assertEquals(View.VISIBLE, released)
        assertFalse(area.hiddenByLyrics)
        // A layout can occur before either the 180 ms or 190 ms exit animation finishes.
        assertEquals(View.VISIBLE, area.resolve(released, lyricTargetVisible = false, hideWithLyrics = true))
        assertFalse(area.hiddenByLyrics)
    }

    @Test fun switchingToCoexistenceReleasesIconsWithoutStoppingPlayback() {
        assertEquals(View.GONE, area.resolve(View.VISIBLE, true, true))
        assertEquals(View.VISIBLE, area.resolve(View.GONE, true, false))
        assertFalse(area.hiddenByLyrics)
        assertEquals(View.GONE, area.resolve(View.VISIBLE, true, true))
        // A system layout while the lyric still owns the slot must keep it hidden.
        assertEquals(View.GONE, area.resolve(View.VISIBLE, true, true))
        assertEquals(View.VISIBLE, area.resolve(View.GONE, false, true))
    }

    @Test fun neverForcesAnAreaHiddenBySystemUiToBecomeVisible() {
        for (visibility in listOf(View.GONE, View.INVISIBLE)) {
            assertEquals(visibility, area.resolve(visibility, true, true))
            assertFalse(area.hiddenByLyrics)
            assertEquals(visibility, area.resolve(visibility, false, true))
        }
        assertEquals(View.GONE, area.resolve(View.VISIBLE, true, true))
        assertEquals(View.INVISIBLE, area.resolve(View.INVISIBLE, false, true))
        assertFalse(area.hiddenByLyrics)
        assertEquals(View.GONE, area.resolve(View.GONE, false, true))
    }

    @Test fun lyricReleaseAndUnlockShowOnlyTheGridUntilItIsDisabled() {
        assertEquals(0f, mask.resolveTransitionAlpha(1f, showingGrid = true), 0f)
        assertEquals(View.GONE, area.resolve(View.VISIBLE, true, true))
        assertEquals(View.VISIBLE, area.resolve(View.GONE, false, true))
        // Keyguard has reset the native layer, without an applyIconStates call or a shade pull.
        assertEquals(0f, mask.resolveTransitionAlpha(1f, showingGrid = true), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(0f, showingGrid = true), 0f)
        assertEquals(1f, mask.resolveTransitionAlpha(0f, showingGrid = false), 0f)
    }

    @Test fun lastIconRemovalReleasesOnlyTheValueMaskedByThisGrid() {
        assertEquals(0f, mask.resolveTransitionAlpha(0.6f, true), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(0f, true), 0f)
        assertEquals(0.6f, mask.resolveTransitionAlpha(0f, false), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(0f, false), 0f)
    }

    @Test fun disabledGridLeavesSystemTransitionsUntouched() {
        assertEquals(0f, mask.resolveTransitionAlpha(0f, true), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(0f, false), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(1f, true), 0f)
        // The native view has since been updated by the system, not by our mask.
        assertEquals(0.4f, mask.resolveTransitionAlpha(0.4f, false), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(0f, false), 0f)
    }

    @Test fun unlockFinishingAfterAnIntermediateFadeRestoresTheLatestValue() {
        assertEquals(0f, mask.resolveTransitionAlpha(0.2f, true), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(0.7f, true), 0f)
        assertEquals(0f, mask.resolveTransitionAlpha(1f, true), 0f)
        assertEquals(1f, mask.resolveTransitionAlpha(0f, false), 0f)
    }
}
