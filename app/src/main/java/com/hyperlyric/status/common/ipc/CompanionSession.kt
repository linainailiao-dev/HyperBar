package com.hyperlyric.status.common.ipc

/** Confine to the companion main thread. Ordinary status changes are not heartbeats. */
internal class CompanionSession {
    var status = SystemUiStatus()
        private set
    private var pending = 0L
    private var sentAt = 0L
    private var lastConfig = 0L

    fun begin(id: Long, wallTime: Long) {
        pending = id
        sentAt = wallTime
        status = status.copy(connected = false, probeMessage = "正在确认 SystemUI 连接…")
    }

    fun timeout(id: Long, message: String = "SystemUI 未在时限内回应，连接待确认") {
        if (id != pending || pending == 0L) return
        pending = 0L
        status = status.copy(connected = false, probeMessage = message)
    }

    fun sent(id: Long, success: Boolean, failure: String = "配置未发出") {
        lastConfig = if (success) id else 0L
        status = status.copy(deliveryMessage = if (success) "配置已发送，等待 SystemUI 确认" else failure)
    }

    fun report(incoming: SystemUiStatus) {
        if (!incoming.isSystemUiConnected) return
        // Old modules do not echo probe IDs. Only count a fresh legacy report during the probe.
        val legacyReply = !incoming.supportsClockPosition && incoming.probeId == 0L &&
            pending != 0L && incoming.timestampMs >= sentAt
        if (pending != 0L) {
            if (incoming.probeId != pending && !legacyReply) return
            pending = 0L
        } else {
            if (incoming.probeId != 0L || status.probeMessage.isNotEmpty()) return
            if (status.isSystemUiConnected && incoming.systemUiPid != status.systemUiPid) return
        }
        val message = when {
            lastConfig != 0L && incoming.appliedConfigId == lastConfig -> "SystemUI 已确认接收配置"
            lastConfig != 0L && !incoming.supportsClockPosition -> "配置已发送，旧版模块不回传确认"
            else -> status.deliveryMessage
        }
        status = incoming.copy(probeMessage = "", deliveryMessage = message)
    }
}
