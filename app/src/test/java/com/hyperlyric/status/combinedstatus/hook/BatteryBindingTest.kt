package com.hyperlyric.status.combinedstatus.hook

import com.hyperlyric.status.combinedstatus.model.CombinedStatusConfig
import java.lang.ref.WeakReference
import org.junit.Assert.*
import org.junit.Test

class BatteryBindingTest {
    @Test fun disabledLocationsCannotBindIncludingMirrorAndAod() {
        val base = CombinedStatusConfig(enabled = true)
        val phoneOnly = base.edit(base.style) { it.copy(inShade = false, onLock = false, onAod = false) }
        for (location in BarLocation.entries) {
            assertFalse(location.canBind(base.copy(enabled = false), false))
            assertFalse(location.canBind(phoneOnly, true))
            assertEquals(location == BarLocation.PHONE, location.canBind(phoneOnly, false))
            assertFalse(location.allows(base.copy(enabled = false), false))
            assertFalse(location.allows(phoneOnly, true))
            assertEquals(location == BarLocation.PHONE, location.allows(phoneOnly, false))
        }
        val lock = phoneOnly.edit(phoneOnly.style) { it.copy(onLock = true) }
        assertFalse(BarLocation.MIRROR.allows(lock, false))
        assertTrue(BarLocation.MIRROR.allows(lock, false, mirrorOnLock = true))
        assertFalse(BarLocation.LOCK.allows(lock, true))
    }

    @Test fun mirrorSurvivesDisabledSideAndRestoresOnReturn() {
        val base = CombinedStatusConfig(enabled = true)
        val mirror = BarLocation.MIRROR
        for (lockOnly in listOf(false, true)) {
            val split = base.edit(base.style) { it.copy(inShade = !lockOnly, onLock = lockOnly, onAod = false) }
            assertTrue(mirror.canBind(split, toAod = false))
            assertFalse(mirror.canBind(split, toAod = true))
            // First measurement on the disabled side must retain a path back without a system layout.
            var allowed = mirror.allows(split, toAod = false, mirrorOnLock = !lockOnly)
            assertFalse(allowed)
            fun draw(onLock: Boolean): BarFrame {
                val frame = mirror.frame(split, false, onLock, allowed)
                allowed = mirror.allows(split, false, onLock)
                return frame
            }
            assertEquals(BarFrame.KEEP_NATIVE, draw(!lockOnly))
            assertEquals(BarFrame.REQUEST_MERGE, draw(lockOnly))
            assertEquals(BarFrame.DRAW, draw(lockOnly))
            assertEquals(BarFrame.RESTORE_NATIVE, draw(!lockOnly))
            assertEquals(BarFrame.KEEP_NATIVE, draw(!lockOnly))
            assertEquals(BarFrame.REQUEST_MERGE, draw(lockOnly))
            assertEquals(BarFrame.DETACH, mirror.frame(split, true, lockOnly, allowed))
        }
        val neither = base.edit(base.style) { it.copy(inShade = false, onLock = false, onAod = true) }
        assertFalse(mirror.canBind(neither, false))
        assertEquals(BarFrame.DETACH, mirror.frame(neither, false, false, true))
        assertTrue(mirror.canBind(neither, true))
        assertEquals(BarFrame.DRAW, mirror.frame(neither, true, true, true))
    }

    @Test fun detachUsesOriginalTreeWithoutCreatingFloatingObserver() {
        val original = Any()
        var removed: Any? = null
        removeFromRegisteredTree(WeakReference(original), { error("already detached") }, { true }) { removed = it }
        assertSame(original, removed)
    }

    @Test fun deadOrCollectedTreeFallsBackOnlyToLiveReplacement() {
        val old = Any()
        val replacement = Any()
        val ref = WeakReference(old)
        val removed = mutableListOf<Any>()
        repeat(2) {
            removeFromRegisteredTree(ref, { replacement }, { it === replacement }) { removed.add(it) }
            ref.clear()
        }
        removeFromRegisteredTree(ref, { replacement }, { false }) { removed.add(it) }
        assertEquals(listOf(replacement, replacement), removed)
    }
}
