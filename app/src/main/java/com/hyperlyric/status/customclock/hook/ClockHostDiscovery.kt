package com.hyperlyric.status.customclock.hook

/** State is tied to successful installation, independent of the last requested config. */
internal class ClockHostDiscovery {
    var installed = false
        private set
    var needsScan = false
        private set

    fun ensureInstalled(install: () -> Boolean): Boolean {
        if (!installed) {
            installed = install()
            needsScan = installed
        }
        return installed
    }

    fun invalidateHost() {
        needsScan = installed
    }

    fun discover(scan: () -> Unit) {
        if (!needsScan) return
        needsScan = false
        scan()
    }

    fun reset() {
        installed = false
        needsScan = false
    }
}
