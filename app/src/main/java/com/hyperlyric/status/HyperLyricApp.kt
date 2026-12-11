package com.hyperlyric.status

import android.app.Application

class HyperLyricApp : Application()

object ModuleStatus {
    /**
     * Self-hooked by XposedEntry to return true if the module package itself is in scope.
     * Note: Primary activation detection uses SystemUI live heartbeat via ContentProvider,
     * so users only need to enable com.android.systemui in Vector/LSPosed scope.
     */
    @JvmStatic
    fun isSelfHooked(): Boolean = false
}
