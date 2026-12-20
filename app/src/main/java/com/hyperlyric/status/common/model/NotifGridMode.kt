package com.hyperlyric.status.common.model

enum class NotifGridMode(val id: String, val label: String, val description: String) {
    CLEAN_2X2(
        id = "clean_2x2",
        label = "纯图标 2×2 紧排",
        description = "每 4 个通知直接排成紧凑 2×2 宫格，无底框、最自然融入状态栏"
    ),
    PILL_2X2(
        id = "pill_2x2",
        label = "柔光微底盒分组",
        description = "每 4 个图标包一层极淡半透圆角底盒，随明暗反色，分组更清晰"
    ),
    SMART_HYBRID(
        id = "smart_hybrid",
        label = "智能混合",
        description = "仅 1 条通知时维持正常大图标，2 条及以上自动折叠进 2×2 宫格"
    ),
    SINGLE_BADGE(
        id = "single_badge",
        label = "单宫格 +N 极限省空间",
        description = "无论来多少通知最多只占 1 个宫格位，超过 4 条在第 4 格显示 +N"
    );

    companion object {
        fun fromId(id: String?): NotifGridMode =
            entries.firstOrNull { it.id == id } ?: CLEAN_2X2
    }
}
