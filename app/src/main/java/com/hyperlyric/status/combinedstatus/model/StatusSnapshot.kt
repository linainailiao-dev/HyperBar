package com.hyperlyric.status.combinedstatus.model

/** null means absent, zero is a real connected radio with no signal. */
data class RadioState(
    val wifi: Int? = null,
    val first: Int? = null,
    val second: Int? = null,
    val dataOnSecond: Boolean = false,
    val network: String = "–"
) {
    fun rows(mode: SimMode): Pair<Int?, Int?> = when (mode) {
        SimMode.NONE -> null to null
        SimMode.DATA -> (if (dataOnSecond) second ?: first else first ?: second) to null
        SimMode.BOTH -> if (first == null) second to null else first to second
    }
}

data class StatusSnapshot(
    val battery: Int,
    val charging: Boolean = false,
    val saver: Boolean = false,
    val radio: RadioState = RadioState()
) {
    fun batteryTint(config: StyleSettings, normal: Int): Int = when {
        !config.statusColors -> normal
        charging -> config.chargingColor
        battery <= config.lowThreshold -> config.lowColor
        saver -> config.saverColor
        else -> normal
    }
}
