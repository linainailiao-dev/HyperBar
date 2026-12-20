package com.hyperlyric.status.common.systemui

import android.view.View
import com.hyperlyric.status.common.hook.HookBridge
import java.lang.reflect.Method

/** SystemUI variants declare the same dark-area APIs with different collection types. */
internal object DarkAreaResolver {
    fun find(cls: Class<*>?, name: String, vararg tail: Class<*>): Method? {
        if (cls == null) return null
        for (areas in arrayOf(Collection::class.java, ArrayList::class.java, List::class.java)) {
            HookBridge.findMethodOrNull(cls, name, areas, View::class.java, *tail)?.let { return it }
        }
        return null
    }
}
