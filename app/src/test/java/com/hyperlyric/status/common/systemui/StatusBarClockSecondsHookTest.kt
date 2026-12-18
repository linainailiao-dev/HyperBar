package com.hyperlyric.status.common.systemui

import android.view.View
import com.hyperlyric.status.common.hook.HookBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

@Suppress("unused")
class StatusBarClockSecondsHookTest {
    private class VisibilityOnlyClock {
        fun updateClockVisibility() {}
    }

    private class UpdateOnlyClock {
        fun updateTime() {}
    }

    private class FullClock {
        fun updateTime() {}
        fun updateClockVisibility() {}
    }

    @Test
    fun formatWithSeconds_handles12And24HourAndPadding() {
        assertEquals("0:05:09", StatusBarClockSecondsHook.formatWithSeconds(0, 5, 9, is24Hour = true, padHour = false))
        assertEquals("00:05:09", StatusBarClockSecondsHook.formatWithSeconds(0, 5, 9, is24Hour = true, padHour = true))
        assertEquals("8:05:09", StatusBarClockSecondsHook.formatWithSeconds(8, 5, 9, is24Hour = true, padHour = false))
        assertEquals("18:35:00", StatusBarClockSecondsHook.formatWithSeconds(18, 35, 0, is24Hour = true, padHour = false))
        assertEquals("23:59:59", StatusBarClockSecondsHook.formatWithSeconds(23, 59, 59, is24Hour = true, padHour = true))
        assertEquals("12:05:09", StatusBarClockSecondsHook.formatWithSeconds(0, 5, 9, is24Hour = false, padHour = false))
        assertEquals("12:00:00", StatusBarClockSecondsHook.formatWithSeconds(12, 0, 0, is24Hour = false, padHour = false))
        assertEquals("1:05:09", StatusBarClockSecondsHook.formatWithSeconds(13, 5, 9, is24Hour = false, padHour = false))
        assertEquals("01:05:09", StatusBarClockSecondsHook.formatWithSeconds(13, 5, 9, is24Hour = false, padHour = true))
    }

    @Test
    fun detectPadHour_infersFromSingleDigitHoursOnly() {
        assertEquals(true, StatusBarClockSecondsHook.detectPadHour("08:05"))
        assertEquals(true, StatusBarClockSecondsHook.detectPadHour("00:00"))
        assertEquals(true, StatusBarClockSecondsHook.detectPadHour("01:23:45"))
        assertEquals(false, StatusBarClockSecondsHook.detectPadHour("8:05"))
        assertEquals(false, StatusBarClockSecondsHook.detectPadHour("0:00"))
        assertEquals(false, StatusBarClockSecondsHook.detectPadHour("9:12:34"))
        assertNull(StatusBarClockSecondsHook.detectPadHour("18:05"))
        assertNull(StatusBarClockSecondsHook.detectPadHour("12:00"))
        assertNull(StatusBarClockSecondsHook.detectPadHour("周一 12月17日"))
        assertNull(StatusBarClockSecondsHook.detectPadHour(""))
        assertNull(StatusBarClockSecondsHook.detectPadHour(null))
    }

    @Test
    fun withTabularNums_appendsWithoutDuplicating() {
        assertEquals("tnum", StatusBarClockSecondsHook.withTabularNums(null))
        assertEquals("tnum", StatusBarClockSecondsHook.withTabularNums("  "))
        assertEquals("tnum", StatusBarClockSecondsHook.withTabularNums("tnum"))
        assertEquals("tnum 1", StatusBarClockSecondsHook.withTabularNums("tnum 1"))
        assertEquals("ss01, tnum", StatusBarClockSecondsHook.withTabularNums("ss01, tnum"))
        assertEquals("ss01, tnum", StatusBarClockSecondsHook.withTabularNums("ss01"))
    }

    @Test
    fun nextSecondDelayMs_alignsToNextExactSecond() {
        assertEquals(1000L, StatusBarClockSecondsHook.nextSecondDelayMs(0L))
        assertEquals(999L, StatusBarClockSecondsHook.nextSecondDelayMs(1L))
        assertEquals(500L, StatusBarClockSecondsHook.nextSecondDelayMs(12_500L))
        assertEquals(1L, StatusBarClockSecondsHook.nextSecondDelayMs(999L))
        assertEquals(1L, StatusBarClockSecondsHook.nextSecondDelayMs(-1L))
    }

    @Test
    fun isEligibleClock_filtersStrictStatusBarAndKeyguardModeZero() {
        assertTrue(StatusBarClockSecondsHook.isEligibleClock(100, clockId = 100, keyguardClockId = 200, clockMode = 0))
        assertTrue(StatusBarClockSecondsHook.isEligibleClock(200, clockId = 100, keyguardClockId = 200, clockMode = 0))
        assertFalse(StatusBarClockSecondsHook.isEligibleClock(100, clockId = 100, keyguardClockId = 200, clockMode = 1))
        assertFalse(StatusBarClockSecondsHook.isEligibleClock(100, clockId = 100, keyguardClockId = 200, clockMode = 4))
        assertFalse(StatusBarClockSecondsHook.isEligibleClock(300, clockId = 100, keyguardClockId = 200, clockMode = 0))
        assertFalse(StatusBarClockSecondsHook.isEligibleClock(View.NO_ID, clockId = 100, keyguardClockId = 200, clockMode = 0))
        assertFalse(StatusBarClockSecondsHook.isEligibleClock(0, clockId = 0, keyguardClockId = 0, clockMode = 0))
    }

    @Test
    fun hookLifecycle_requiresUpdateTimeAndRollsBackOnFailure() {
        val field = HookBridge.javaClass.getDeclaredField("backend").apply { isAccessible = true }
        val original = field.get(HookBridge)
        val loader = javaClass.classLoader!!
        var allowUpdate = false
        var installed = 0
        var removed = 0
        val proxy = Proxy.newProxyInstance(loader, arrayOf(HookBridge.HookBackend::class.java)) { _, method, args ->
            when {
                method.name.startsWith("hook") -> {
                    val name = (args?.firstOrNull() as? java.lang.reflect.Method)?.name.orEmpty()
                    if (name == "updateTime" && !allowUpdate) return@newProxyInstance false
                    installed++
                    HookBridge.trackUnhook { removed++ }
                    true
                }
                method.name == "getFrameworkInfo" -> "test"
                else -> null
            }
        }
        try {
            field.set(HookBridge, proxy)
            val hook = StatusBarClockSecondsHook()
            assertFalse(hook.needsInstallRetry)

            hook.clockClass = VisibilityOnlyClock::class.java
            repeat(4) {
                hook.update(loader, true)
                assertTrue(hook.needsInstallRetry)
                assertFalse(hook.hooked)
                assertEquals(0, installed - removed)
            }

            hook.clockClass = FullClock::class.java
            hook.update(loader, true)
            assertTrue(hook.needsInstallRetry)
            assertEquals(0, installed - removed)

            allowUpdate = true
            hook.update(loader, true)
            assertFalse(hook.needsInstallRetry)
            assertTrue(hook.hooked)
            val bound = installed
            assertEquals(2, bound - removed)

            repeat(4) { hook.update(loader, true) }
            assertEquals(bound, installed)

            hook.update(loader, false)
            assertFalse(hook.hooked)
            assertFalse(hook.needsInstallRetry)
            assertEquals(installed, removed)

            hook.clockClass = UpdateOnlyClock::class.java
            hook.update(loader, true)
            assertTrue(hook.hooked)
            assertEquals(1, installed - removed)
            hook.update(loader, false)
            assertEquals(installed, removed)
        } finally {
            field.set(HookBridge, original)
        }
    }
}
