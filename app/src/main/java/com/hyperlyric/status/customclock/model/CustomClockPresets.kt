package com.hyperlyric.status.customclock.model

data class CustomClockPreset(
    val id: String,
    val name: String,
    val accentHex: String,
    val previewDark: Boolean,
    val graph: CustomClockGraph
)

object CustomClockPresets {
    const val DEFAULT_ID = "first-dual"

    val all: List<CustomClockPreset> = listOf(
        CustomClockPreset(
            id = "first-dual",
            name = "首字撞色·双行",
            accentHex = "#FF5B6E",
            previewDark = true,
            graph = CustomClockGraph(
                nodes = listOf(
                    ClockNode(id = "c_sys", type = ClockNodeType.SYSTEM_COLOR, x = 24f, y = 28f),
                    ClockNode(id = "c_red", type = ClockNodeType.COLOR, x = 24f, y = 148f, colorHex = "#FF5B6E"),
                    ClockNode(id = "c_sky", type = ClockNodeType.COLOR, x = 24f, y = 280f, colorHex = "#76C7FF"),
                    ClockNode(
                        id = "s_time", type = ClockNodeType.TIME, x = 244f, y = 24f,
                        format = "HH:mm", sizeDp = 13.5f, weight = 700, oxDp = 0f, oyDp = -4.5f,
                        colorHex = "#FFFFFF"
                    ),
                    ClockNode(
                        id = "s_date", type = ClockNodeType.DATE, x = 244f, y = 228f,
                        format = "MM/dd", sizeDp = 8f, weight = 600, oxDp = 0.5f, oyDp = 7f,
                        opacity = 0.9f, colorHex = "#CFD9F0"
                    ),
                    ClockNode(
                        id = "s_week", type = ClockNodeType.WEEKDAY, x = 244f, y = 416f,
                        format = "EEE", locale = WeekdayLocale.ZH, sizeDp = 8f, weight = 650,
                        oxDp = 26f, oyDp = 7f, colorHex = "#76C7FF"
                    ),
                    ClockNode(
                        id = "m_fc", type = ClockNodeType.FIRST_CHAR, x = 468f, y = 38f,
                        firstCharCount = 1, firstCharScale = 1.06f, firstCharWeight = 850, colorHex = "#FF5B6E"
                    ),
                    ClockNode(
                        id = "out", type = ClockNodeType.OUTPUT, x = 696f, y = 188f,
                        align = ClockAnchor.LEFT, widthDp = 66f, scale = 1f
                    )
                ),
                edges = listOf(
                    ClockEdge("c_sys", "color", "s_time", "color"),
                    ClockEdge("c_sys", "color", "s_date", "color"),
                    ClockEdge("c_red", "color", "m_fc", "color"),
                    ClockEdge("c_sky", "color", "s_week", "color"),
                    ClockEdge("s_time", "layer", "m_fc", "in"),
                    ClockEdge("m_fc", "out", "out", "layers"),
                    ClockEdge("s_date", "layer", "out", "layers"),
                    ClockEdge("s_week", "layer", "out", "layers")
                )
            )
        ),
        CustomClockPreset(
            id = "red-pill",
            name = "一色联动·红日胶囊",
            accentHex = "#FF4D4F",
            previewDark = false,
            graph = CustomClockGraph(
                nodes = listOf(
                    ClockNode(id = "c_sys", type = ClockNodeType.SYSTEM_COLOR, x = 24f, y = 28f),
                    ClockNode(id = "c_red", type = ClockNodeType.COLOR, x = 24f, y = 152f, colorHex = "#FF4D4F"),
                    ClockNode(id = "c_white", type = ClockNodeType.COLOR, x = 24f, y = 286f, colorHex = "#FFFFFF"),
                    ClockNode(
                        id = "s_time", type = ClockNodeType.TIME, x = 244f, y = 20f,
                        format = "HH:mm", sizeDp = 13f, weight = 700, oxDp = 0f, oyDp = -4.5f,
                        colorHex = "#151922"
                    ),
                    ClockNode(
                        id = "s_date", type = ClockNodeType.DATE, x = 244f, y = 216f,
                        format = "M月d日", sizeDp = 8f, weight = 600, oxDp = 0.5f, oyDp = 7f,
                        colorHex = "#4B5568"
                    ),
                    ClockNode(
                        id = "s_week", type = ClockNodeType.WEEKDAY, x = 244f, y = 398f,
                        format = "EEE", locale = WeekdayLocale.ZH, sizeDp = 7f, weight = 700,
                        oxDp = 40f, oyDp = -4f, colorHex = "#FFFFFF"
                    ),
                    ClockNode(
                        id = "m_fc", type = ClockNodeType.FIRST_CHAR, x = 468f, y = 32f,
                        firstCharCount = 1, firstCharScale = 1.06f, firstCharWeight = 850, colorHex = "#FF4D4F"
                    ),
                    ClockNode(
                        id = "m_pill", type = ClockNodeType.PILL, x = 468f, y = 356f,
                        pillRadiusDp = 4f, pillPadXDp = 3.2f, pillPadYDp = 1.2f, colorHex = "#FF4D4F"
                    ),
                    ClockNode(
                        id = "out", type = ClockNodeType.OUTPUT, x = 696f, y = 186f,
                        align = ClockAnchor.LEFT, widthDp = 78f, scale = 1f
                    )
                ),
                edges = listOf(
                    ClockEdge("c_sys", "color", "s_time", "color"),
                    ClockEdge("c_sys", "color", "s_date", "color"),
                    ClockEdge("c_white", "color", "s_week", "color"),
                    ClockEdge("c_red", "color", "m_fc", "color"),
                    ClockEdge("c_red", "color", "m_pill", "bg"),
                    ClockEdge("s_time", "layer", "m_fc", "in"),
                    ClockEdge("s_week", "layer", "m_pill", "in"),
                    ClockEdge("m_fc", "out", "out", "layers"),
                    ClockEdge("s_date", "layer", "out", "layers"),
                    ClockEdge("m_pill", "out", "out", "layers")
                )
            )
        ),
        CustomClockPreset(
            id = "charge-link",
            name = "充电变绿·状态联动",
            accentHex = "#34D399",
            previewDark = true,
            graph = CustomClockGraph(
                nodes = listOf(
                    ClockNode(id = "c_norm", type = ClockNodeType.COLOR, x = 20f, y = 120f, colorHex = "#38BDF8"),
                    ClockNode(id = "c_chg", type = ClockNodeType.COLOR, x = 20f, y = 248f, colorHex = "#34D399"),
                    ClockNode(
                        id = "c_sw", type = ClockNodeType.CHARGE_COLOR, x = 236f, y = 172f,
                        colorHex = "#38BDF8", chargeHex = "#34D399"
                    ),
                    ClockNode(
                        id = "s_time", type = ClockNodeType.TIME, x = 456f, y = 16f,
                        format = "HH:mm", sizeDp = 13.5f, weight = 700, oxDp = 0f, oyDp = -4.5f,
                        colorHex = "#FFFFFF"
                    ),
                    ClockNode(
                        id = "s_date", type = ClockNodeType.DATE, x = 456f, y = 232f,
                        format = "MM/dd", sizeDp = 8f, weight = 600, oxDp = 0.5f, oyDp = 7f,
                        colorHex = "#B7C4DC"
                    ),
                    ClockNode(
                        id = "s_week", type = ClockNodeType.WEEKDAY, x = 456f, y = 416f,
                        format = "EEE", locale = WeekdayLocale.ZH, sizeDp = 8f, weight = 700,
                        oxDp = 26f, oyDp = 7f, colorHex = "#34D399"
                    ),
                    ClockNode(
                        id = "m_fc", type = ClockNodeType.FIRST_CHAR, x = 676f, y = 28f,
                        firstCharCount = 1, firstCharScale = 1.06f, firstCharWeight = 850, colorHex = "#34D399"
                    ),
                    ClockNode(
                        id = "m_colon", type = ClockNodeType.CHAR_TINT, x = 896f, y = 52f,
                        tintTarget = CharTintTarget.COLON, colorHex = "#34D399"
                    ),
                    ClockNode(
                        id = "out", type = ClockNodeType.OUTPUT, x = 1112f, y = 196f,
                        align = ClockAnchor.LEFT, widthDp = 68f, scale = 1f
                    )
                ),
                edges = listOf(
                    ClockEdge("c_norm", "color", "c_sw", "normal"),
                    ClockEdge("c_chg", "color", "c_sw", "charging"),
                    ClockEdge("c_sw", "color", "m_fc", "color"),
                    ClockEdge("c_sw", "color", "m_colon", "color"),
                    ClockEdge("c_sw", "color", "s_week", "color"),
                    ClockEdge("s_time", "layer", "m_fc", "in"),
                    ClockEdge("m_fc", "out", "m_colon", "in"),
                    ClockEdge("m_colon", "out", "out", "layers"),
                    ClockEdge("s_date", "layer", "out", "layers"),
                    ClockEdge("s_week", "layer", "out", "layers")
                )
            )
        ),
        CustomClockPreset(
            id = "grad-seconds",
            name = "渐变显秒·末2位",
            accentHex = "#7AF0C5",
            previewDark = true,
            graph = CustomClockGraph(
                nodes = listOf(
                    ClockNode(
                        id = "c_grad", type = ClockNodeType.GRADIENT, x = 20f, y = 24f,
                        colorHex = "#7AF0C5", colorHex2 = "#72C4FF"
                    ),
                    ClockNode(id = "c_yel", type = ClockNodeType.COLOR, x = 20f, y = 176f, colorHex = "#FFE066"),
                    ClockNode(id = "c_pink", type = ClockNodeType.COLOR, x = 20f, y = 304f, colorHex = "#FF8FA3"),
                    ClockNode(
                        id = "s_time", type = ClockNodeType.TIME, x = 242f, y = 20f,
                        format = "HH:mm:ss", sizeDp = 12f, weight = 700, oxDp = 0f, oyDp = -4.5f,
                        colorHex = "#FFFFFF"
                    ),
                    ClockNode(
                        id = "s_date", type = ClockNodeType.DATE, x = 242f, y = 220f,
                        format = "MM-dd", sizeDp = 7.5f, weight = 600, oxDp = 0.5f, oyDp = 6.5f,
                        colorHex = "#F2F5FF"
                    ),
                    ClockNode(
                        id = "s_dot", type = ClockNodeType.TEXT, x = 242f, y = 398f,
                        text = "·", sizeDp = 9.5f, weight = 800, oxDp = 25f, oyDp = 6.5f,
                        colorHex = "#FFE066"
                    ),
                    ClockNode(
                        id = "s_week", type = ClockNodeType.WEEKDAY, x = 468f, y = 398f,
                        format = "EEEE", locale = WeekdayLocale.ZH, sizeDp = 7.5f, weight = 650,
                        oxDp = 31f, oyDp = 6.5f, colorHex = "#FFFFFF"
                    ),
                    ClockNode(
                        id = "m_fc", type = ClockNodeType.FIRST_CHAR, x = 468f, y = 26f,
                        firstCharCount = 1, firstCharScale = 1.06f, firstCharWeight = 850, colorHex = "#FFE066"
                    ),
                    ClockNode(
                        id = "m_last", type = ClockNodeType.CHAR_TINT, x = 690f, y = 52f,
                        tintTarget = CharTintTarget.LAST2, colorHex = "#FF8FA3"
                    ),
                    ClockNode(
                        id = "out", type = ClockNodeType.OUTPUT, x = 910f, y = 192f,
                        align = ClockAnchor.LEFT, widthDp = 82f, scale = 1f
                    )
                ),
                edges = listOf(
                    ClockEdge("c_grad", "color", "s_time", "color"),
                    ClockEdge("c_yel", "color", "m_fc", "color"),
                    ClockEdge("c_yel", "color", "s_dot", "color"),
                    ClockEdge("c_pink", "color", "m_last", "color"),
                    ClockEdge("s_time", "layer", "m_fc", "in"),
                    ClockEdge("m_fc", "out", "m_last", "in"),
                    ClockEdge("m_last", "out", "out", "layers"),
                    ClockEdge("s_date", "layer", "out", "layers"),
                    ClockEdge("s_dot", "layer", "out", "layers"),
                    ClockEdge("s_week", "layer", "out", "layers")
                )
            )
        ),
        CustomClockPreset(
            id = "right-stack",
            name = "窄区竖排·简洁",
            accentHex = "#38BDF8",
            previewDark = true,
            graph = CustomClockGraph(
                nodes = listOf(
                    ClockNode(id = "c_blue", type = ClockNodeType.COLOR, x = 24f, y = 40f, colorHex = "#38BDF8"),
                    ClockNode(id = "c_sys", type = ClockNodeType.SYSTEM_COLOR, x = 24f, y = 166f),
                    ClockNode(
                        id = "s_hour", type = ClockNodeType.TIME, x = 244f, y = 20f,
                        format = "HH", sizeDp = 12.5f, weight = 800, oxDp = 0f, oyDp = -5.5f,
                        colorHex = "#38BDF8"
                    ),
                    ClockNode(
                        id = "s_min", type = ClockNodeType.TIME, x = 244f, y = 206f,
                        format = "mm", sizeDp = 12.5f, weight = 650, oxDp = 0f, oyDp = 6f,
                        opacity = 0.88f, colorHex = "#FFFFFF"
                    ),
                    ClockNode(
                        id = "s_week", type = ClockNodeType.WEEKDAY, x = 244f, y = 392f,
                        format = "EEE", locale = WeekdayLocale.EN_UPPER, sizeDp = 7f, weight = 750,
                        oxDp = 19f, oyDp = -4.5f, letterSpacing = 0.4f, colorHex = "#38BDF8"
                    ),
                    ClockNode(
                        id = "s_date", type = ClockNodeType.DATE, x = 468f, y = 392f,
                        format = "MM.dd", sizeDp = 7.5f, weight = 600, oxDp = 19f, oyDp = 5.5f,
                        opacity = 0.78f, colorHex = "#AEB9CF"
                    ),
                    ClockNode(
                        id = "out", type = ClockNodeType.OUTPUT, x = 700f, y = 186f,
                        align = ClockAnchor.LEFT, widthDp = 54f, scale = 1f
                    )
                ),
                edges = listOf(
                    ClockEdge("c_blue", "color", "s_hour", "color"),
                    ClockEdge("c_blue", "color", "s_week", "color"),
                    ClockEdge("c_sys", "color", "s_min", "color"),
                    ClockEdge("s_hour", "layer", "out", "layers"),
                    ClockEdge("s_min", "layer", "out", "layers"),
                    ClockEdge("s_week", "layer", "out", "layers"),
                    ClockEdge("s_date", "layer", "out", "layers")
                )
            )
        ),
        CustomClockPreset(
            id = "spring-countdown",
            name = "春节倒计时",
            accentHex = "#FF754F",
            previewDark = true,
            graph = CustomClockGraph(
                nodes = listOf(
                    ClockNode(id = "sys", type = ClockNodeType.SYSTEM_COLOR, x = 24f, y = 28f),
                    ClockNode(id = "red", type = ClockNodeType.COLOR, x = 24f, y = 220f, colorHex = "#FF754F"),
                    ClockNode(
                        id = "time", type = ClockNodeType.TIME, x = 260f, y = 28f,
                        format = "HH:mm", sizeDp = 13.5f, weight = 700, oyDp = -4.5f
                    ),
                    ClockNode(
                        id = "festival", type = ClockNodeType.COUNTDOWN, x = 260f, y = 220f,
                        sizeDp = 8f, weight = 650, oyDp = 7f
                    ),
                    ClockNode(id = "out", type = ClockNodeType.OUTPUT, x = 502f, y = 116f)
                ),
                edges = listOf(
                    ClockEdge("sys", "color", "time", "color"),
                    ClockEdge("red", "color", "festival", "color"),
                    ClockEdge("time", "layer", "out", "layers"),
                    ClockEdge("festival", "layer", "out", "layers")
                )
            )
        )
    )

    fun byId(id: String?): CustomClockPreset = all.firstOrNull { it.id == id } ?: all.first()

    fun defaultGraph(): CustomClockGraph = all.first().graph
}
