package com.hyperlyric.status.common.model

data class NetworkLabelMapping(
    val label5ga: String = "",
    val label5g: String = "",
    val label4g: String = ""
) {
    val isEmpty: Boolean
        get() = label5ga.isEmpty() && label5g.isEmpty() && label4g.isEmpty()

    fun map(raw: String?): String {
        val source = raw?.trim().orEmpty()
        if (isEmpty || source.isEmpty()) return source
        return when (normalizeNetworkLabelKey(source)) {
            "5GA" -> label5ga.ifEmpty { source }
            "5G", "5G+" -> label5g.ifEmpty { source }
            "4G", "4G+" -> label4g.ifEmpty { source }
            else -> source
        }
    }
}

internal fun normalizeNetworkLabelKey(raw: String): String =
    raw.trim().uppercase().replace("-", "").replace(" ", "")
