package com.hyperlyric.status.common.hook

import org.junit.Assert.assertEquals
import org.junit.Test

class HookBridgeTest {
    private open class BaseSampleTarget {
        @Suppress("unused")
        private var mDarkIntensity: Float = 0.75f

        @Suppress("unused")
        private var mUseTint: Boolean = true

        @Suppress("unused")
        protected fun isIconBlocked(): Boolean = true
    }

    private class ChildSampleTarget : BaseSampleTarget() {
        @Suppress("unused")
        private var mLightColor: Int = 0xFF112233.toInt()

        @Suppress("unused")
        private fun registerListener(cb: Runnable): String = "registered:${cb.javaClass.interfaces.size}"

        companion object {
            @JvmStatic
            @Suppress("unused")
            fun computeTint(items: Collection<String>, color: Int): Int = color + items.size
        }
    }

    @Test
    fun hookBridge_reflectsFieldsAndMethodsAcrossHierarchyAndPrimitives() {
        val target = ChildSampleTarget()
        assertEquals(0.75f, HookBridge.getFloatField(target, "mDarkIntensity", 0f), 0.001f)
        assertEquals(true, HookBridge.getBooleanField(target, "mUseTint", false))
        assertEquals(0xFF112233.toInt(), HookBridge.getIntField(target, "mLightColor", 0))
        assertEquals(42, HookBridge.getIntField(target, "missingField", 42))

        val blocked = HookBridge.callMethod(target, "isIconBlocked")
        assertEquals(true, blocked)

        val proxy = java.lang.reflect.Proxy.newProxyInstance(
            Runnable::class.java.classLoader,
            arrayOf(Runnable::class.java)
        ) { _, _, _ -> null }
        val regRes = HookBridge.callMethod(target, "registerListener", proxy)
        assertEquals("registered:1", regRes)

        val list = arrayListOf("a", "b", "c")
        val staticRes = HookBridge.callStaticMethod(
            ChildSampleTarget::class.java,
            "computeTint",
            list,
            100
        )
        assertEquals(103, staticRes)
    }
}
