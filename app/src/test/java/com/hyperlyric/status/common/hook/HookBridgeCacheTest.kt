package com.hyperlyric.status.common.hook

import org.junit.Assert.*
import org.junit.Test

class HookBridgeCacheTest {
    private class Receiver {
        fun read() = "none"
        fun read(input: Int) = input + 1
        fun read(input: String?) = input ?: "null"
        companion object {
            @JvmStatic fun echo(input: String) = input
        }
    }

    @Test fun instanceAndStaticHitsDoNotRescan() {
        val r = Receiver()
        assertEquals(8, HookBridge.callMethod(r, "read", 7))
        assertEquals("first", HookBridge.callStaticMethod(Receiver::class.java, "echo", "first"))
        val warm = HookBridge.methodScans.get()
        repeat(5) {
            assertEquals(it + 1, HookBridge.callMethod(r, "read", it))
            assertEquals("next", HookBridge.callStaticMethod(Receiver::class.java, "echo", "next"))
        }
        assertEquals(warm, HookBridge.methodScans.get())
    }

    @Test fun overloadsSeparateArityNullPrimitiveAndStaticOnly() {
        val r = Receiver()
        assertEquals("none", HookBridge.callMethod(r, "read"))
        assertEquals("text", HookBridge.callMethod(r, "read", "text"))
        assertEquals(3, HookBridge.callMethod(r, "read", 2))
        assertEquals("null", HookBridge.callMethod(r, "read", null))
        assertTrue(runCatching { HookBridge.callStaticMethod(Receiver::class.java, "read", 2) }
            .exceptionOrNull() is NoSuchMethodException)
        assertEquals(4, HookBridge.callMethod(r, "read", 3))
    }

    @Test fun missingLookupsAreNegativeCachedWithoutStackFrames() {
        val r = Receiver()
        fun miss() = runCatching { HookBridge.callMethod(r, "absent", 1) }.exceptionOrNull()
        assertTrue(miss() is NoSuchMethodException)
        assertNull(HookBridge.findMethodOrNull(Receiver::class.java, "alsoAbsent"))
        val warm = HookBridge.methodScans.get()
        repeat(8) {
            val failure = miss()
            assertTrue(failure is NoSuchMethodException)
            assertEquals(0, failure!!.stackTrace.size)
            assertNull(HookBridge.findMethodOrNull(Receiver::class.java, "alsoAbsent"))
        }
        assertEquals(warm, HookBridge.methodScans.get())
    }

    @Test fun featureUnhookIsIsolatedAndIdempotent() {
        val a = HookBridge.Hooks()
        val b = HookBridge.Hooks()
        val events = mutableListOf<Int>()
        a.install {
            HookBridge.trackUnhook { events.add(1) }
            b.install { HookBridge.trackUnhook { events.add(2) } }
            HookBridge.trackUnhook { events.add(3) }
        }
        a.clear()
        a.clear()
        assertEquals(listOf(3, 1), events)
        b.clear()
        assertEquals(listOf(3, 1, 2), events)
    }

    @Test fun incompleteAndThrowingAttemptsRollbackOnlyTheirOwnHandles() {
        val group = HookBridge.Hooks()
        val released = mutableListOf<Int>()
        group.install { HookBridge.trackUnhook { released.add(-1) } }
        repeat(8) { attempt ->
            assertFalse(group.installChecked {
                HookBridge.trackUnhook { released.add(attempt) }
                false
            })
        }
        val error = runCatching {
            group.installChecked {
                HookBridge.trackUnhook { released.add(8) }
                HookBridge.trackUnhook { released.add(9) }
                error("partial")
            }
        }
        assertEquals("partial", error.exceptionOrNull()?.message)
        assertEquals((0..7).toList() + listOf(9, 8), released)
        assertTrue(group.installChecked { HookBridge.trackUnhook { released.add(10) } })
        group.clear()
        group.clear()
        assertEquals(listOf(10, -1), released.takeLast(2))
        assertEquals(12, released.size)
    }
}
